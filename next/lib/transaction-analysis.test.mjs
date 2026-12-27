import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { test } from "node:test";
import { runInNewContext } from "node:vm";
import ts from "typescript";

const require = createRequire(import.meta.url);
const exports = {};
const source = readFileSync(new URL("./transaction-analysis.ts", import.meta.url), "utf8");
runInNewContext(ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 },
}).outputText, { exports, require });
const { getExpenseMonthOptions, getNetExpenseAnalysis, getNetExpenseByCategory, getOffsettableExpenses } = exports;

test("ignored expenses stay out of net spending, its breakdown, and month filters", () => {
  const rows = [
    { _id: "meal", type: "expense", amount: 500, splitAmount: 100, category: "Food", date: "2026-11-15" },
    { _id: "refund", type: "income", amount: 50, category: "Exchange", exchangeExpenseId: "meal" },
    { _id: "transfer", type: "expense", amount: 900, category: " [IGNORE] ", date: "2026-12-15" },
    { _id: "receipt", type: "income", amount: 800, category: "[ignore]", exchangeExpenseId: "meal" },
  ];

  const analysis = getNetExpenseAnalysis(rows);
  assert.equal(analysis.expenseCount, 1);
  assert.equal(analysis.breakdown[0].amount, 350);
  assert.equal(JSON.stringify(getNetExpenseByCategory(rows)), JSON.stringify([{ category: "Food", amount: 350 }]));
  assert.equal(getExpenseMonthOptions(rows).join(","), "2026-11");
});

test("offset choices respect splits, other refunds and the currently edited link", () => {
  const rows = [
    { _id: "meal", type: "expense", amount: 500, splitAmount: 100, category: "Food", date: "2026-11-15" },
    { _id: "cab", type: "expense", amount: 80, category: "Transport", date: "2026-11-16" },
    { _id: "earlier", type: "income", amount: 100, category: "Exchange", exchangeExpenseId: "meal" },
    { _id: "editing", type: "income", amount: 300, category: "Exchange", exchangeExpenseId: "meal" },
  ];

  assert.equal(getOffsettableExpenses(rows).map(({ transaction }) => transaction._id).join(","), "cab");
  assert.equal(getOffsettableExpenses(rows, { excludeExchangeId: "editing" })[1].remainingAmount, 300);
  assert.equal(getOffsettableExpenses(rows, { includeExpenseId: "meal" })[1].remainingAmount, 0);
});

test("analysis filters and spending use the same eligible expenses", () => {
  const rows = [
    { _id: "a", type: "expense", category: "Travel", paymentMethod: "cash", amount: 40, date: "2025-12-14" },
    { _id: "b", type: "expense", category: "Food", paymentMethod: "bank", amount: 30, date: "2026-02-14" },
    { _id: "c", type: "expense", category: "Food", paymentMethod: "cash", amount: 10, date: "invalid" },
    { _id: "d", type: "expense", category: "[ignore]", paymentMethod: "splitwise", amount: 90, date: "2026-03-12" },
    { _id: "e", type: "income", category: "Exchange", amount: 5, exchangeExpenseId: "b" },
  ];
  const prepared = exports.prepareExpenseAnalysis(rows);
  assert.deepEqual([...prepared.monthOptions], ["2026-02", "2025-12"]);
  assert.deepEqual([...prepared.categoryOptions], ["Food", "Travel"]);
  assert.deepEqual([...prepared.paymentMethodOptions], ["cash", "bank"]);
  assert.equal(prepared.analyzeExpenses({ monthKey: "2026-02" }).netExpenseTotal, 25);
  assert.equal(prepared.analyzeExpenses({ paymentMethod: "cash" }).netExpenseTotal, 50);
  assert.equal(exports.formatMonthKey("2026-02"), "February 2026");
  assert.equal(exports.formatMonthKey("2025-12"), "December 2025");
  assert.equal(exports.formatMonthKey("invalid"), "Unknown");
});

test("offset choices sort by instant, preserve ties and leave the history untouched", () => {
  const expense = { type: "expense", category: "Food", amount: 100 };
  const rows = Object.freeze([
    { ...expense, _id: "undated" },
    { ...expense, _id: "first", date: "2026-10-01T00:30:00+05:30" },
    { ...expense, _id: "newest", date: "2026-09-30T19:00:00.001Z" },
    { ...expense, _id: "second", date: "2026-09-30T19:00:00Z" },
    { ...expense, _id: "old", date: "1969-12-31" },
  ]);
  const options = getOffsettableExpenses(rows);
  assert.deepEqual(Array.from(options, (item) => item.transaction._id),
    ["newest", "first", "second", "undated", "old"]);
  assert.equal(options[1].transaction, rows[1]);
  assert.equal(options[1].remainingAmount, 100);
});
