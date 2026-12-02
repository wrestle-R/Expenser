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
