import assert from "node:assert/strict";
import { test } from "node:test";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { runInNewContext } from "node:vm";
import * as parser from "./bank-import-parser.js";
const require = createRequire(import.meta.url);
const ts = require("typescript");
function harness({ authorized = true } = {}) {
  let calls = 0;
  const exports = {};
  const source = ts.transpileModule(readFileSync(new URL("../app/api/bank-imports/parse/route.ts", import.meta.url), "utf8"), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 },
  }).outputText;
  runInNewContext(source, {
    exports, require: (name) => {
      if (name === "next/server") return { NextResponse: { json: (value, init) => Response.json(value, init) } };
      if (name === "@/lib/auth") return { getAuthenticatedUser: async () => authorized ? { userId: "synthetic-test" } : null };
      if (name === "@/lib/bank-import-parser") return parser;
      throw new Error(`Unexpected import ${name}`);
    },
    console: { info() {}, error() {} }, setTimeout, clearTimeout, AbortController,
    fetch: async () => {
      calls++;
      throw new Error("Unexpected external network call");
    },
  });
  return { post: exports.POST, calls: () => calls };
}
const envelope = { message: "UPI payment INR 321.00 is done from your account ending 1234.", sender: "VM-HDFCBK", sourceKey: "synthetic", sourcePackage: "sms.test", capturedAt: "2026-10-23T12:00:00.000Z" };
const request = (body) => new Request("https://api.test", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });

test("local transactions and exclusions bypass the cloud even without its credentials", async () => {
  const { post, calls } = harness();
  for (const [message, kind] of [["Rs 100 debited from A/c XX1234", "transaction"], ["OTP is 123456 for INR 500 payment", "non_transaction"]]) {
    const response = await post(request({ ...envelope, message }));
    assert.equal(response.status, 200);
    const body = await response.json();
    assert.equal(body.kind, kind);
    assert.equal(body.parser, "regex");
  }
  assert.equal(calls(), 0);
});

test("unresolved SMS stays in review without sharing the message with a provider", async () => {
  const { post, calls } = harness();
  assert.equal((await (await post(request(envelope))).json()).kind, "unparsed");
  assert.equal(calls(), 0);
});

test("requires authentication and rejects malformed envelopes without calling cloud", async () => {
  assert.equal((await harness({ authorized: false }).post(request(envelope))).status, 401);
  const { post, calls } = harness();
  for (const body of [null, [], {}, { ...envelope, capturedAt: "invalid" }, { ...envelope, message: "x".repeat(4001) }]) {
    assert.equal((await post(request(body))).status, 400);
  }
  assert.equal(calls(), 0);
});

test("compact mobile banking SMS use the movement amount, IST time and stable reference", async () => {
  const { post } = harness();
  for (const [amount, time, utc, ref, payee, balance] of [
    [5000, "10:27", "04:57", "111111111111", "A TEST", 320.54],
    [200, "11:41", "06:11", "222222222222", "SHOP", 250.54],
  ]) {
    const message = "Union Bank of India A/c*1234 Dr Rs" + amount + ".00 on 12-12-26 " + time +
      " by MB " + ref + " Fv." + payee + ", Bal Rs" + balance + " Not U?Call 18000000/SMS BLOCK 1234 to 0000000000";
    const result = await (await post(request({ ...envelope, message, sender: "AD-UNIONB-S" }))).json();
    assert.equal(result.kind, "transaction");
    assert.equal(result.importSourceKey, "bank:union-bank-of-india:1234:ref:" + ref);
    assert.equal(result.parsed.type, "expense");
    assert.equal(result.parsed.amount, amount);
    assert.equal(result.parsed.payee, payee);
    assert.equal(result.parsed.availableBalance, balance);
    assert.equal(result.parsed.occurredAt, "2026-12-12T" + utc + ":00.000Z");
  }
});

test("cashback solicitations skip review while completed cashback stays income", async () => {
  const { post } = harness();
  for (const message of [
    "Get up to Rs.1,680 cashback* on recharges, bill payments & online transactions with an Airtel Payments Bank Account. Open Account Now",
    "You have Rs.100 Cashback* waiting on mobile no. ending 1234.Open an Airtel Payments Bank A/c to activate your offer",
  ]) {
    const result = await (await post(request({ ...envelope, message }))).json();
    assert.equal(result.kind, "non_transaction");
    assert.equal(result.reason, "promotion");
  }
  const result = await (await post(request({ ...envelope, message: "Cashback Rs.100 credited to account *1234." }))).json();
  assert.equal(result.parsed.type, "income");
});

test("Bank of Baroda available amount is not another withdrawal", async () => {
  const { post } = harness();
  const message = "Rs.12000 withdrawn from A/c ...1234. Total Bal:Rs.8900.00CR. Avlbl Amt:Rs.8800.00(06-12-2026 10:14:11). If discrepancies contact Branch/Call 18000000 - Bank of Baroda";
  const parse = async message => (await post(request({ ...envelope, message, sender: "JK-BOBTXN-S" }))).json();
  const result = await parse(message);
  assert.equal(result.kind, "transaction");
  assert.equal(result.parsed.type, "expense");
  assert.equal(result.parsed.bankName, "Bank of Baroda");
  assert.equal(result.parsed.amount, 12000);
  assert.equal(result.parsed.accountSuffix, "1234");
  assert.equal(result.parsed.availableBalance, 8900);
  assert.equal(result.parsed.occurredAt, "2026-12-06T04:44:11.000Z");
  assert.equal((await parse(message.replace("Avlbl Amt:", "Also paid "))).kind, "unparsed");
  assert.equal((await parse("Withdrawal completed. Avlbl Amt:Rs.8800.00")).kind, "unparsed");
});

test("course invitations are excluded even when a URL contains a financial keyword", async () => {
  const { post } = harness();
  const message = "A guest offered Rs 20L to a startup on our campus. Book your SSB UG info session: https://example.test/ac/learn";
  const result = await (await post(request({ ...envelope, message }))).json();
  assert.equal(result.kind, "non_transaction");
  assert.equal(result.reason, "promotion");
});
