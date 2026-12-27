import assert from "node:assert/strict";
import test from "node:test";
import { readFileSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir, userInfo } from "node:os";
import { join } from "node:path";
import { randomBytes, randomUUID } from "node:crypto";
import { execFileSync, spawnSync } from "node:child_process";
import postgres from "postgres";
import { financialRouteFixture } from "./financial-route-fixture.mjs";
import { createFinancialCipher } from "./financial-encryption.mjs";
import { prepareEncryptedStorage, cutOverEncryptedStorage } from "./financial-encryption-cutover.mjs";

const available = process.getuid?.() !== 0 && ["initdb", "pg_ctl"].every((cmd) => spawnSync(cmd, ["--version"]).status === 0);

test("concurrent duplicate POST requests recover in PostgreSQL", { skip: !available, timeout: 20000 }, async (t) => {
  const directory = mkdtempSync(join(tmpdir(), "expenser-db-test-"));
  const data = join(directory, "data");
  let database;
  let started = false;
  try {
    execFileSync("initdb", ["-D", data, "-A", "trust", "--no-locale"], { stdio: "pipe" });
    execFileSync("pg_ctl", ["-D", data, "-l", join(directory, "postgres.log"), "-o", `-k ${directory} -h '' -p 55439`, "-w", "start"], { stdio: "pipe" });
    started = true;
    database = postgres({ host: directory, port: 55439, database: "postgres", username: userInfo().username, max: 4 });
    const owner = randomUUID(), historyOwner = randomUUID(), other = randomUUID();
    const exchangeOwner = randomUUID(), expenseId = randomUUID();
    const balanceOwners = { apply: randomUUID(), keep: randomUUID() };
    const key = () => randomBytes(32).toString("base64url");
    const cipher = createFinancialCipher({ activeKeyId: "test", keys: { test: key() }, lookupKey: key() });
    await database.unsafe("create role anon; create role authenticated; create schema auth; create table auth.users(id uuid primary key); create function auth.uid() returns uuid language sql as 'select null::uuid'");
    for (const file of ["001_reset_expenser_supabase_auth.sql", "004_reconciliation_uses_opening_balances.sql", "005_scheduled_workflows.sql"]) {
      const migration = await database.reserve();
      try { await migration.unsafe(readFileSync(new URL(`../../supabase/${file}`, import.meta.url), "utf8")); } finally { migration.release(); }
    }
    for (const user of [owner, historyOwner, exchangeOwner, other, ...Object.values(balanceOwners)]) {
      await database`insert into auth.users (id) values (${user})`;
      await database`insert into users (user_id,name) values (${user},'Fixture')`;
    }
    await database`insert into transactions (user_id,type,amount,payment_method,category,date,created_at)
      select ${historyOwner},'expense',10,'cash','food','2026-10-23 12:00:00.123456+00','2026-10-23 12:00:00.654321+00' from generate_series(1,1001)`;
    await database`insert into transactions (id,user_id,type,amount,payment_method,category,date)
      values (${expenseId},${exchangeOwner},'expense',90,'cash','food','2026-10-01')`;
    await database`insert into transactions (user_id,type,amount,payment_method,category,date,exchange_expense_id)
      values (${exchangeOwner},'income',20,'bank','exchange','2026-10-02',${expenseId})`;
    const alertIds = {};
    for (const [action,user] of Object.entries(balanceOwners)) {
      await database`update balances set opening_at='2026-10-01' where user_id=${user}`;
      const ids = [];
      for (const [day, id, deleted] of [[3,user,false],[1,user,false],[2,user,false],[5,other,false],[6,user,true]]) {
        const [entry] = await database`insert into transactions(user_id,type,amount,payment_method,imported_bank_balance,date,deleted_at)
          values (${id},'expense',10,'bank',750,${`2026-10-0${day}T12:00:00.123456Z`}::text::timestamptz,${deleted ? new Date() : null}) returning id`;
        const [alert] = await database`insert into balance_reconciliation_alerts(user_id,transaction_id,payment_method,expected_balance,bank_balance,difference)
          values (${id},${entry.id},'bank',800,750,-50) returning id`;
        ids.push(alert.id);
      }
      alertIds[action] = ids;
    }
    await prepareEncryptedStorage(database);
    await cutOverEncryptedStorage(database, cipher);
    await t.test("ignored categories seed once and both kinds of ignored entry still move the balance", async () => {
      const categories = financialRouteFixture(database, cipher, other, "categories");
      const responses = await Promise.all([categories("GET"), categories("GET")]);
      for (const response of responses) {
        assert.equal(response.status, 200);
        const body = await response.json();
        assert.deepEqual(body.categories.filter(({ name }) => name === "[ignore]").map(({ type }) => type), ["expense", "income"]);
      }
      const ledger = financialRouteFixture(database, cipher, other, "transactions");
      for (const [type, amount] of [["expense", 30], ["income", 50]]) {
        assert.equal((await ledger("POST", { type, amount, paymentMethod: "cash", category: "[ignore]" })).status, 201);
      }
      const history = await (await ledger("GET")).json();
      assert.equal(history.transactions.filter(({ category }) => category === "[ignore]").length, 2);
      const profile = financialRouteFixture(database, cipher, other, "user/profile");
      assert.equal((await (await profile("GET")).json()).profile.balances.cash, 20);
    });
    await t.test("concurrent default setup preserves custom categories and edited colors", async () => {
      const categories = financialRouteFixture(database, cipher, owner, "categories");
      const save = async (name, color) => {
        const response = await categories("POST", { name, type: "expense", color });
        assert.equal(response.status, 201);
        return (await response.json()).category;
      };
      const food = await save("Food", "#010203");
      const custom = await save("Gym", "#123456");
      const load = async () => {
        const response = await categories("GET");
        assert.equal(response.status, 200);
        return (await response.json()).categories;
      };
      const [first, second] = await Promise.all([load(), load()]);
      assert.deepEqual(first, second);
      assert.deepEqual(await load(), first);
      assert.equal(first.length, 11);
      assert.deepEqual(first.find(row => row.name === "food"), food);
      assert.deepEqual(first.find(row => row.name === "gym"), custom);
      assert.equal(first.find(row => row.name === "salary").color, "#22c55e");
      assert.ok(first.every(row => row.userId === owner));
      const rows = await database`select name, color from user_categories where user_id = ${owner}`;
      assert.equal(rows.length, 11);
      assert.ok(rows.every(row => row.name === "" && row.color === "#6b7280"));
      assert.equal((await categories("DELETE", undefined, "?id=" + food._id)).status, 200);
      const restored = await load();
      assert.equal(restored.length, 11);
      assert.equal(restored.find(row => row.name === "food").color, "#f97316");
      assert.deepEqual(restored.find(row => row.name === "gym"), custom);
    });
    for (const [name, identity] of [
      ["transactions", { clientRequestId: "transaction-request" }],
      ["transactions", { importSource: "bank_sms", importSourceKey: "canonical:123" }],
      ["workflows", { clientRequestId: "workflow-request" }],
    ]) {
      await t.test(`${name}: ${Object.keys(identity)[0]}`, async () => {
        const route = financialRouteFixture(database, cipher, owner, name);
        const body = { type: "expense", amount: 20, paymentMethod: "cash", category: "Food", name: "Lunch", ...identity };
        const responses = await Promise.all([route("POST", body), route("POST", body)]);
        assert.ok(responses.every((response) => response.ok));
        const bodies = await Promise.all(responses.map((response) => response.json()));
        const field = name === "transactions" ? "transaction" : "workflow";
        assert.equal(bodies[0][field]._id, bodies[1][field]._id);
        const rows = await database`select count(*)::int as count from ${database(name)} where user_id=${owner} and id=${bodies[0][field]._id}`;
        assert.equal(rows[0].count, 1);
      });
    }
    await t.test("history pagination does not skip equal timestamps or expose another user's rows", async () => {
      const route = financialRouteFixture(database, cipher, historyOwner, "transactions");
      const ids = new Set(); let cursor = null, pages = 0;
      do {
        const response = await route("GET", undefined, `?limit=250${cursor ? `&cursor=${cursor}` : ''}`);
        assert.equal(response.status, 200);
        const body = await response.json();
        assert.ok(body.transactions.length <= 250);
        for (const row of body.transactions) { assert.ok(!ids.has(row._id)); ids.add(row._id); }
        cursor = body.nextCursor; pages++;
      } while (cursor);
      assert.equal(ids.size, 1001); assert.equal(pages, 5);
      assert.equal((await route('GET', undefined, '?limit=10000')).status, 400);
      const from = '2026-10-23T12:00:00.000Z';
      const before = '2026-10-23T12:00:00.124Z';
      const window = `?limit=2&from=${from}&before=${before}`;
      const bounded = await (await route('GET', undefined, window)).json();
      assert.equal(bounded.transactions.length, 2);
      assert.ok(bounded.nextCursor);
      const excluded = await (await route('GET', undefined, `?limit=2&from=2026-10-01T00:00:00Z&before=${from}`)).json();
      assert.deepEqual(excluded, { transactions: [], nextCursor: null });
      assert.equal((await route('GET', undefined, '?from=2026-02-30T00:00:00Z&before=2026-03-12T00:00:00Z')).status, 400);
    });

    await t.test("paged exchanges require the linked payload without consuming the next page", async () => {
      const route = financialRouteFixture(database, cipher, exchangeOwner, "transactions");
      const first = await (await route("GET", undefined, "?limit=1&include=exchange")).json();
      assert.equal(first.transactions.length, 1);
      assert.equal(first.transactions[0].exchangeExpenseId, expenseId);
      assert.equal(first.transactions[0].amount, 20);
      assert.equal(first.linkedExpenses.length, 1);
      assert.equal(first.linkedExpenses[0]._id, expenseId);
      assert.equal(first.linkedExpenses[0].amount, 90);
      assert.equal("envelope" in first.linkedExpenses[0], false);
      const next = `?limit=1&cursor=${first.nextCursor}`;
      const second = await (await route("GET", undefined, next)).json();
      assert.deepEqual(second.transactions, first.linkedExpenses);
      assert.equal(second.nextCursor, null);

      // A left join must not silently hide a missing encrypted record.
      await database`delete from expenser_private.financial_payloads
        where owner_id = ${exchangeOwner} and record_kind = 'transactions' and record_id = ${expenseId}`;
      assert.equal((await route("GET", undefined, "?limit=1")).status, 200);
      assert.equal((await route("GET", undefined, "?limit=1&include=exchange")).status, 500);
      assert.equal((await route("GET", undefined, next)).status, 500);
    });

    await t.test("latest balance choice resolves the batch across clients", async () => {
      for (const [action,user] of Object.entries(balanceOwners)) {
        const route = financialRouteFixture(database, cipher, user, "bank-imports/reconcile");
        const get = (history = false) => route("GET", undefined, `?includeHistory=${history}`);
        const post = (id, choice) => route("POST", { id, action: choice });
        const ids = alertIds[action];
        for (const history of [false,true]) {
          const body = await (await get(history)).json();
          assert.equal(body.alerts.length,1);
          assert.equal(body.alerts[0]._id,ids[0]);
        }
        assert.equal((await post(ids[1],action)).status,409);
        assert.equal((await database`select count(*)::int as n from balance_reconciliation_alerts where status='pending' and user_id=${user}`)[0].n,4);
        const results = await Promise.all([post(ids[0],action),post(ids[0],action)]);
        assert.deepEqual(results.map(r => r.status).sort(),[200,409]);
        assert.equal((await results.find(r => r.status===200).json()).alert._id,ids[0]);
        const [balance] = await database`select opening_balance, (opening_at at time zone 'UTC')::text as opening_at from balances where user_id=${user} and payment_method='bank'`;
        assert.equal((await (await financialRouteFixture(database, cipher, user, "user/profile")("GET")).json()).profile.balances.bank, action==='apply' ? 750 : 800);
        assert.match(balance.opening_at,/2026-10-03 12:00:00.123456/);
        assert.equal((await (await get()).json()).alerts.length,0);
        const rows = await database`select * from balance_reconciliation_alerts`;
        assert.ok(rows.filter(r=>r.user_id===user).every(r=>r.status===(action==='apply'?'applied':'kept')));
        assert.equal(rows.find(r=>r.user_id===other).status,'pending');
      }
    });

  } finally {
    await database?.end({ timeout: 2 });
    if (started) execFileSync("pg_ctl", ["-D", data, "-m", "immediate", "-w", "stop"], { stdio: "pipe" });
    rmSync(directory, { recursive: true, force: true });
  }
});
