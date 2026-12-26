const paymentMethods = ["bank", "cash", "splitwise"];

export function roundMoney(value) {
  if (!Number.isFinite(value)) throw new Error("Invalid balance calculation");
  const [coefficient, exponent = "0"] = Math.abs(value).toPrecision(15).split("e");
  const [integer, fraction = ""] = coefficient.split(".");
  const units = BigInt(integer + fraction);
  const scale = Number(exponent) - fraction.length + 2;

  let cents;
  if (scale >= 0) {
    cents = units * 10n ** BigInt(scale);
  } else {
    const divisor = 10n ** BigInt(-scale);
    cents = units / divisor + (units % divisor * 2n >= divisor ? 1n : 0n);
  }
  if (cents > BigInt(Number.MAX_SAFE_INTEGER)) throw new Error("Balance is outside the supported range");
  return Math.sign(value) * Number(cents) / 100;
}

function readEncryptedRow(cipher, ownerId, kind, row) {
  if (!row?.envelope) throw new Error(`Missing encrypted ${kind} record`);
  return cipher.open({ ownerId, kind, recordId: row.record_id }, row.envelope);
}

function isAfterOpening(row, paymentMethod) {
  if (paymentMethod === "bank") return row.after_bank === true;
  if (paymentMethod === "cash") return row.after_cash === true;
  if (paymentMethod === "splitwise") return row.after_splitwise === true;
  return false;
}

// Dates and the balance opening timestamps are queryable metadata. Monetary
// values are authenticated and calculated in the application process.
export async function calculateEncryptedBalanceSnapshot(tx, cipher, ownerId) {
  const accounts = await tx`
    select balance.payment_method as record_id, encrypted.envelope,
      balance.opening_at::text as opening_at,
      (min(balance.opening_at) over ())::text as min_opening_at
    from public.balances balance
    left join expenser_private.financial_payloads encrypted on
      encrypted.record_kind = 'balances' and
      encrypted.owner_id = balance.user_id and encrypted.record_id = balance.payment_method
    where balance.user_id = ${ownerId}
  `;
  const accountByMethod = new Map(accounts.map((account) => [account.record_id, account]));
  const starts = Object.fromEntries(paymentMethods.map((method) => {
    const { opening_balance } = readEncryptedRow(cipher, ownerId, "balances", accountByMethod.get(method));
    return [method, Number(opening_balance)];
  }));
  const openingAt = Object.fromEntries(paymentMethods.map((method) => [method, accountByMethod.get(method).opening_at]));
  const minOpeningAt = accounts[0].min_opening_at;
  if (minOpeningAt === "infinity") {
    return {
      bank: roundMoney(starts.bank),
      cash: roundMoney(starts.cash),
      splitwise: roundMoney(starts.splitwise),
    };
  }

  // Hoist opening timestamps as parameters to eliminate the per-row balances
  // subquery and InitPlan selectivity guess. Materialize row_number() over the
  // narrow (date, id) projection before joining envelopes so PostgreSQL avoids
  // spilling envelopes to disk and locale-collated merge joins while preserving
  // exact (date, id) accumulation order.
  const rows = await tx`
    with ordered as materialized (
      select entry.id::text as record_id,
        entry.date > ${openingAt.bank}::text::timestamptz as after_bank,
        entry.date > ${openingAt.cash}::text::timestamptz as after_cash,
        entry.date > ${openingAt.splitwise}::text::timestamptz as after_splitwise,
        row_number() over (order by entry.date, entry.id) as ord
      from public.transactions entry
      where entry.user_id = ${ownerId} and entry.deleted_at is null
        and entry.date > ${minOpeningAt}::text::timestamptz
    )
    select ordered.record_id, ordered.after_bank, ordered.after_cash, ordered.after_splitwise,
      ordered.ord, encrypted.envelope
    from ordered
    left join expenser_private.financial_payloads encrypted on
      encrypted.record_kind = 'transactions' and
      encrypted.owner_id = ${ownerId} and encrypted.record_id = ordered.record_id
  `;

  const orderedRows = new Array(rows.length);
  for (const row of rows) {
    const index = Number(row.ord) - 1;
    if (!Number.isSafeInteger(index) || index < 0 || index >= rows.length || orderedRows[index] !== undefined) {
      throw new Error("Invalid balance snapshot ordering");
    }
    orderedRows[index] = row;
  }

  const totals = { bank: 0, cash: 0, splitwise: 0 };
  let linkedExpenses = 0;
  for (const row of orderedRows) {
    const entry = readEncryptedRow(cipher, ownerId, "transactions", row);
    if (isAfterOpening(row, entry.payment_method)) {
      const signedAmount = (entry.type === "income" ? 1 : -1) * Number(entry.amount);
      totals[entry.payment_method] += signedAmount;
    }
    if (entry.type === "expense" && row.after_splitwise === true) {
      linkedExpenses += Number(entry.split_amount);
    }
  }
  return {
    bank: roundMoney(starts.bank + totals.bank),
    cash: roundMoney(starts.cash + totals.cash),
    splitwise: roundMoney(starts.splitwise + totals.splitwise + linkedExpenses),
  };
}
