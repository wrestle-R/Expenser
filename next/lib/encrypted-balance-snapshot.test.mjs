import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { readFileSync } from "node:fs";
import test from "node:test";
import postgres from "postgres";
import { calculateEncryptedBalanceSnapshot, roundMoney } from "./encrypted-balance-snapshot.mjs";
import { createFinancialCipher } from "./financial-encryption.mjs";
import { markEncryptedWriter, storeFinancialRows } from "./financial-records.mjs";

const key = () => randomBytes(32).toString("base64url");
const cipher = createFinancialCipher({ activeKeyId: "k1", keys: { k1: key() }, lookupKey: key() });

function makeMockTx(accounts, rows) {
  let call = 0;
  return async () => (++call === 1 ? accounts : rows);
}

test("snapshot rejects corrupted ordering and ignores non-method prototype keys", async () => {
  const owner = "00000000-0000-4000-8000-000000000001";
  const accounts = ["bank", "cash", "splitwise"].map((method) => ({
    record_id: method,
    opening_at: "-infinity",
    min_opening_at: "-infinity",
    envelope: cipher.seal({ kind: "balances", ownerId: owner, recordId: method }, { opening_balance: 10 }),
  }));
  const badOrdTx = makeMockTx(accounts, [
    { record_id: "tx-1", after_bank: true, after_cash: true, after_splitwise: true, ord: "1", envelope: {} },
    { record_id: "tx-2", after_bank: true, after_cash: true, after_splitwise: true, ord: "1", envelope: {} },
  ]);
  await assert.rejects(() => calculateEncryptedBalanceSnapshot(badOrdTx, cipher, owner), /Invalid balance snapshot ordering/);

  const protoTx = makeMockTx(accounts, [
    {
      record_id: "tx-proto",
      after_bank: true,
      after_cash: true,
      after_splitwise: true,
      ord: "1",
      envelope: cipher.seal(
        { kind: "transactions", ownerId: owner, recordId: "tx-proto" },
        { type: "income", payment_method: "toString", amount: 50, split_amount: 0 },
      ),
    },
  ]);
  assert.deepEqual(await calculateEncryptedBalanceSnapshot(protoTx, cipher, owner), {
    bank: 10, cash: 10, splitwise: 10,
  });
});

test("snapshot handles all-infinity opening timestamps without querying transactions", async () => {
  const owner = "00000000-0000-4000-8000-000000000001";
  let calls = 0;
  const accounts = [
    ["bank", 1.005],
    ["cash", -0.1 - 0.2],
    ["splitwise", 25],
  ].map(([method, opening_balance]) => ({
    record_id: method,
    opening_at: "infinity",
    min_opening_at: "infinity",
    envelope: cipher.seal({ kind: "balances", ownerId: owner, recordId: method }, { opening_balance }),
  }));
  const tx = async () => {
    calls++;
    if (calls > 1) throw new Error("Transactions query should not run for all-infinity opening_at");
    return accounts;
  };
  assert.deepEqual(await calculateEncryptedBalanceSnapshot(tx, cipher, owner), {
    bank: 1.01, cash: -0.3, splitwise: 25,
  });
  assert.equal(calls, 1);
});

const testUrl = process.env.EXPENSER_EPHEMERAL_ENCRYPTION_TEST_URL;

async function referenceSnapshot(tx, ownerId) {
  const accounts = await tx`
    select balance.payment_method as record_id, encrypted.envelope
    from public.balances balance
    left join expenser_private.financial_payloads encrypted on
      encrypted.record_kind = 'balances' and
      encrypted.owner_id = balance.user_id and encrypted.record_id = balance.payment_method
    where balance.user_id = ${ownerId}
  `;
  const rows = await tx`
    select entry.id::text as record_id, encrypted.envelope,
      array(
        select balance.payment_method from public.balances balance
        where balance.user_id = entry.user_id and entry.date > balance.opening_at
      ) as methods_after_opening
    from public.transactions entry
    left join expenser_private.financial_payloads encrypted on
      encrypted.record_kind = 'transactions' and
      encrypted.owner_id = entry.user_id and encrypted.record_id = entry.id::text
    where entry.user_id = ${ownerId} and entry.deleted_at is null
      and entry.date > (select min(opening_at) from public.balances where user_id = ${ownerId})
    order by entry.date, entry.id
  `;
  const accountByMethod = new Map(accounts.map((account) => [account.record_id, account]));
  const open = (kind, row) => cipher.open({ ownerId, kind, recordId: row.record_id }, row.envelope);
  const starts = Object.fromEntries(["bank", "cash", "splitwise"].map((m) => [m, Number(open("balances", accountByMethod.get(m)).opening_balance)]));
  const totals = { bank: 0, cash: 0, splitwise: 0 };
  let linked = 0;
  for (const row of rows) {
    const entry = open("transactions", row);
    if (row.methods_after_opening.includes(entry.payment_method)) {
      totals[entry.payment_method] += (entry.type === "income" ? 1 : -1) * Number(entry.amount);
    }
    if (entry.type === "expense" && row.methods_after_opening.includes("splitwise")) {
      linked += Number(entry.split_amount);
    }
  }
  return {
    bank: roundMoney(starts.bank + totals.bank),
    cash: roundMoney(starts.cash + totals.cash),
    splitwise: roundMoney(starts.splitwise + totals.splitwise + linked),
  };
}

test("hoisted encrypted balance snapshot preserves semantics and ordering in PostgreSQL", { skip: !testUrl }, async () => {
  const url = new URL(testUrl);
  assert.ok(["localhost", "127.0.0.1"].includes(url.hostname));
  assert.match(url.pathname, /^\/expenser_.*test$/);

  const db = postgres(testUrl, { max: 1, prepare: false, onnotice: () => {} });
  const owner = "00000000-0000-4000-8000-000000000011";
  const other = "00000000-0000-4000-8000-000000000012";
  const tieOwner = "00000000-0000-4000-8000-000000000013";
  const infOwner = "00000000-0000-4000-8000-000000000014";
  const missingOwner = "00000000-0000-4000-8000-000000000015";

  try {
    await db.unsafe(`
      do $$ begin
        if not exists (select 1 from pg_roles where rolname = 'anon') then create role anon; end if;
        if not exists (select 1 from pg_roles where rolname = 'authenticated') then create role authenticated; end if;
      end $$;
      create schema auth;
      create table auth.users(id uuid primary key);
      create function auth.uid() returns uuid language sql as 'select null::uuid';
    `);
    for (const name of [
      "001_reset_expenser_supabase_auth.sql",
      "004_reconciliation_uses_opening_balances.sql",
      "005_canonical_import_key_uniqueness.sql",
      "005_scheduled_workflows.sql",
      "006_isolate_scheduled_workflow_failures.sql",
      "007_limit_bank_cloud_parsing.sql",
      "008_prepare_financial_encryption.sql",
    ]) {
      await db.unsafe(readFileSync(new URL(`../../supabase/${name}`, import.meta.url), "utf8"));
    }
    await db.begin(async (tx) => {
      await tx`select set_config('expenser.verified_cutover', 'yes', true)`;
      await tx.unsafe(readFileSync(new URL("../../supabase/009_financial_encryption_cutover.sql", import.meta.url), "utf8"));
    });
    await db.unsafe(readFileSync(new URL("../../supabase/010_add_query_performance_indexes.sql", import.meta.url), "utf8"));

    const seedBalance = async (tx, userId, method, openingBalance, openingAt) => {
      await tx`insert into public.balances (user_id, payment_method, opening_at) values (${userId}, ${method}, ${openingAt}::text::timestamptz)`;
      await storeFinancialRows(tx, cipher, "balances", [{
        user_id: userId, payment_method: method, opening_balance: openingBalance, current_balance: openingBalance,
      }]);
    };
    const seedTx = async (tx, userId, id, date, deletedAt, fields) => {
      await tx`
        insert into public.transactions (id, user_id, type, payment_method, date, deleted_at)
        values (${id}, ${userId}, 'expense', 'bank', ${date}::text::timestamptz, ${deletedAt})
      `;
      await storeFinancialRows(tx, cipher, "transactions", [{
        id, user_id: userId, amount: 0, split_amount: 0, description: "", category: "food",
        payment_method: "bank", type: "expense", imported_bank_balance: null, imported_bank_reference: null,
        imported_account_suffix: null, import_source: null, import_source_key: null,
        imported_bank_confidence: null, client_request_id: null, ...fields,
      }]);
    };

    await db.begin(async (tx) => {
      await markEncryptedWriter(tx);
      for (const u of [owner, other, tieOwner, infOwner, missingOwner]) {
        await tx`insert into auth.users (id) values (${u})`;
      }
      // Strict per-method opening_at boundary including microsecond timestamps and -infinity.
      await seedBalance(tx, owner, "bank", 100.00, "2026-11-26 12:00:00.123456+00");
      await seedBalance(tx, owner, "cash", 50.00, "-infinity");
      await seedBalance(tx, owner, "splitwise", 20.00, "2026-11-20 00:00:00.000000+00");

      // Excluded: equal to bank.opening_at (strict >); included for splitwise because after splitwise.opening_at.
      await seedTx(tx, owner, "10000000-0000-4000-8000-000000000001", "2026-11-26 12:00:00.123456+00", null,
        { type: "expense", payment_method: "bank", amount: 40.00, split_amount: 12.50 });
      // Included for bank (1 microsecond after bank.opening_at) and splitwise.
      await seedTx(tx, owner, "10000000-0000-4000-8000-000000000002", "2026-11-26 12:00:00.123457+00", null,
        { type: "expense", payment_method: "bank", amount: 15.10, split_amount: 3.25 });
      // Excluded from bank (soft-deleted).
      await seedTx(tx, owner, "10000000-0000-4000-8000-000000000003", "2026-11-27 00:00:00+00", "2026-11-28T00:00:00Z",
        { type: "income", payment_method: "bank", amount: 999.00, split_amount: 0 });
      // Included for cash (-infinity < finite), excluded from splitwise (< splitwise.opening_at).
      await seedTx(tx, owner, "10000000-0000-4000-8000-000000000004", "2026-11-01 00:00:00+00", null,
        { type: "expense", payment_method: "cash", amount: 10.00, split_amount: 7.00 });
      // Excluded for cash (equal to -infinity).
      await seedTx(tx, owner, "10000000-0000-4000-8000-000000000005", "-infinity", null,
        { type: "income", payment_method: "cash", amount: 500.00, split_amount: 0 });
      // Included for splitwise direct income and rounding test (0.1 + 0.2).
      await seedTx(tx, owner, "10000000-0000-4000-8000-000000000006", "2026-11-27 00:00:00+00", null,
        { type: "income", payment_method: "splitwise", amount: 0.1, split_amount: 0 });
      await seedTx(tx, owner, "10000000-0000-4000-8000-000000000007", "2026-11-27 00:00:01+00", null,
        { type: "income", payment_method: "splitwise", amount: 0.2, split_amount: 0 });
      // Cross-owner row must never leak into owner's snapshot.
      await seedBalance(tx, other, "bank", 0, "-infinity");
      await seedBalance(tx, other, "cash", 0, "-infinity");
      await seedBalance(tx, other, "splitwise", 0, "-infinity");
      await seedTx(tx, other, "20000000-0000-4000-8000-000000000001", "2026-11-27 00:00:00+00", null,
        { type: "income", payment_method: "bank", amount: 12345, split_amount: 0 });

      // Same-timestamp floating-point cancellation order test inserted in reverse UUID order.
      // In (date, id) order: (9e15 + 0.05) - 9e15 === 0. Reverse order would give 0.05.
      await seedBalance(tx, tieOwner, "bank", 0, "-infinity");
      await seedBalance(tx, tieOwner, "cash", 0, "-infinity");
      await seedBalance(tx, tieOwner, "splitwise", 0, "-infinity");
      const tieDate = "2026-11-27 12:00:00.123456+00";
      await seedTx(tx, tieOwner, "30000000-0000-4000-8000-000000000003", tieDate, null,
        { type: "expense", payment_method: "bank", amount: 9e15, split_amount: 0 });
      await seedTx(tx, tieOwner, "30000000-0000-4000-8000-000000000002", tieDate, null,
        { type: "income", payment_method: "bank", amount: 0.05, split_amount: 0 });
      await seedTx(tx, tieOwner, "30000000-0000-4000-8000-000000000001", tieDate, null,
        { type: "income", payment_method: "bank", amount: 9e15, split_amount: 0 });

      // All-infinity opening_at owner.
      await seedBalance(tx, infOwner, "bank", 12.345, "infinity");
      await seedBalance(tx, infOwner, "cash", 0, "infinity");
      await seedBalance(tx, infOwner, "splitwise", -1.005, "infinity");
      await seedTx(tx, infOwner, "40000000-0000-4000-8000-000000000001", "2026-11-27 00:00:00+00", null,
        { type: "income", payment_method: "bank", amount: 500, split_amount: 0 });
    });

    await db.begin(async (tx) => {
      const actual = await calculateEncryptedBalanceSnapshot(tx, cipher, owner);
      const expected = await referenceSnapshot(tx, owner);
      assert.deepEqual(actual, { bank: 84.9, cash: 40, splitwise: 36.05 });
      assert.deepEqual(actual, expected);

      const tieActual = await calculateEncryptedBalanceSnapshot(tx, cipher, tieOwner);
      const tieExpected = await referenceSnapshot(tx, tieOwner);
      assert.deepEqual(tieActual, { bank: 0, cash: 0, splitwise: 0 });
      assert.deepEqual(tieActual, tieExpected);

      const infActual = await calculateEncryptedBalanceSnapshot(tx, cipher, infOwner);
      const infExpected = await referenceSnapshot(tx, infOwner);
      assert.deepEqual(infActual, { bank: 12.35, cash: 0, splitwise: -1.01 });
      assert.deepEqual(infActual, infExpected);

      await assert.rejects(() => calculateEncryptedBalanceSnapshot(tx, cipher, missingOwner), /Missing encrypted balances record/);
    });

    await db.begin(async (tx) => {
      await markEncryptedWriter(tx);
      // Missing balance envelope (row exists without matching payload).
      await tx`insert into public.balances (user_id, payment_method, opening_at) values (${missingOwner}, 'bank', '-infinity'), (${missingOwner}, 'cash', '-infinity'), (${missingOwner}, 'splitwise', '-infinity')`;
      await storeFinancialRows(tx, cipher, "balances", [
        { user_id: missingOwner, payment_method: "bank", opening_balance: 0, current_balance: 0 },
        { user_id: missingOwner, payment_method: "cash", opening_balance: 0, current_balance: 0 },
      ]);
      await assert.rejects(() => calculateEncryptedBalanceSnapshot(tx, cipher, missingOwner), /Missing encrypted balances record/);

      await storeFinancialRows(tx, cipher, "balances", [
        { user_id: missingOwner, payment_method: "splitwise", opening_balance: 0, current_balance: 0 },
      ]);
      // Insert a transaction with a payload owned by `other` (wrong owner_id) -> missing payload error.
      const orphanId = "50000000-0000-4000-8000-000000000001";
      await tx`insert into public.transactions (id, user_id, type, payment_method, date) values (${orphanId}, ${missingOwner}, 'expense', 'bank', '2026-11-27 00:00:00+00')`;
      await tx`
        insert into expenser_private.financial_payloads (record_kind, owner_id, record_id, envelope, payload_fingerprint)
        values ('transactions', ${other}, ${orphanId}, ${tx.json(cipher.seal({ kind: "transactions", ownerId: other, recordId: orphanId }, { amount: 1 }))}, 'fp-wrong-owner')
      `;
      await assert.rejects(() => calculateEncryptedBalanceSnapshot(tx, cipher, missingOwner), /Missing encrypted transactions record/);
      await tx`
        insert into expenser_private.financial_payloads (record_kind, owner_id, record_id, envelope, payload_fingerprint)
        values ('transactions', ${missingOwner}, ${orphanId}, ${tx.json(cipher.seal({ kind: "transactions", ownerId: missingOwner, recordId: orphanId }, { amount: 1 }))}, 'fp-tampered')
      `;
      await tx`
        update expenser_private.financial_payloads set envelope = jsonb_set(envelope, '{tag}', '"AAAAAAAAAAAAAAAAAAAAAA"')
        where record_kind = 'transactions' and owner_id = ${missingOwner} and record_id = ${orphanId}
      `;
      await assert.rejects(() => calculateEncryptedBalanceSnapshot(tx, cipher, missingOwner), /authentication failed/);
      throw new Error("rollback");
    }).catch((err) => {
      if (err.message !== "rollback") throw err;
    });
  } finally {
    await db.end({ timeout: 2 });
  }
});
