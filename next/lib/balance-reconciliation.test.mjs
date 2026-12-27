import assert from "node:assert/strict";
import { test } from "node:test";

import {
  getBalanceReconciliationStats,
  sortBalanceReconciliationHistory,
  summarizeSortedBalanceHistory,
} from "./balance-reconciliation.js";

const alerts = [
  {
    _id: "older-kept",
    expectedBalance: 1200,
    bankBalance: 1180,
    difference: -20,
    status: "kept",
    createdAt: "2026-06-25T08:00:00.000Z",
  },
  {
    _id: "latest-pending",
    expectedBalance: 400,
    bankBalance: 455.5,
    difference: 55.5,
    status: "pending",
    createdAt: "2026-06-27T08:00:00.000Z",
  },
  {
    _id: "middle-applied",
    expectedBalance: 800,
    bankBalance: 810,
    difference: 10,
    status: "applied",
    createdAt: "2026-06-26T08:00:00.000Z",
  },
];

test("sorts balance reconciliation history newest first", () => {
  assert.deepEqual(
    sortBalanceReconciliationHistory(alerts).map((alert) => alert._id),
    ["latest-pending", "middle-applied", "older-kept"]
  );
});

test("summarizes balance reconciliation history counts and differences", () => {
  assert.deepEqual(getBalanceReconciliationStats(alerts), {
    totalCount: 3,
    pendingCount: 1,
    appliedCount: 1,
    keptCount: 1,
    totalAbsoluteDifference: 85.5,
    latestDifference: 55.5,
    latestCreatedAt: "2026-06-27T08:00:00.000Z",
  });
});

test("handles empty history, ties, pre-epoch and invalid dates without mutating input", () => {
  assert.deepEqual(getBalanceReconciliationStats([]), {
    totalCount: 0,
    pendingCount: 0,
    appliedCount: 0,
    keptCount: 0,
    totalAbsoluteDifference: 0,
    latestDifference: 0,
    latestCreatedAt: null,
  });

  const tied = Object.freeze([
    { _id: "old", expectedBalance: 0, bankBalance: 1, difference: 1, status: "kept", createdAt: "1969-12-31T00:00:00.000Z" },
    { _id: "first", expectedBalance: 10, bankBalance: 12.25, difference: 2.25, status: "pending", createdAt: "2026-10-01T00:30:00+05:30" },
    { _id: "newest", expectedBalance: 10, bankBalance: 9, difference: -1, status: "applied", createdAt: "2026-09-30T19:00:00.001Z" },
    { _id: "second", expectedBalance: 10, bankBalance: 15, difference: 5, status: "other", createdAt: "2026-09-30T19:00:00.000Z" },
  ]);

  const sorted = sortBalanceReconciliationHistory(tied);
  assert.deepEqual(sorted.map((alert) => alert._id), ["newest", "first", "second", "old"]);
  assert.equal(sorted[1], tied[1]);
  assert.deepEqual(summarizeSortedBalanceHistory(Object.freeze(sorted)), getBalanceReconciliationStats(tied));
  assert.deepEqual(getBalanceReconciliationStats([tied[0], { ...tied[1], createdAt: "invalid" }, tied[2]]).latestDifference, 1);
  assert.deepEqual(getBalanceReconciliationStats(tied), {
    totalCount: 4,
    pendingCount: 1,
    appliedCount: 1,
    keptCount: 1,
    totalAbsoluteDifference: 9.25,
    latestDifference: -1,
    latestCreatedAt: "2026-09-30T19:00:00.001Z",
  });

  const leadingInvalid = [
    { _id: "bad", expectedBalance: 0, bankBalance: 3, difference: 3, status: "pending", createdAt: "invalid" },
    { _id: "valid", expectedBalance: 0, bankBalance: 4, difference: 4, status: "kept", createdAt: "2026-06-27T08:00:00.000Z" },
  ];
  assert.equal(sortBalanceReconciliationHistory(leadingInvalid)[0]._id, "bad");
  assert.equal(getBalanceReconciliationStats(leadingInvalid).latestDifference, 3);
  assert.equal(getBalanceReconciliationStats(leadingInvalid).latestCreatedAt, "invalid");

  const trailingInvalid = [leadingInvalid[1], leadingInvalid[0]];
  assert.equal(sortBalanceReconciliationHistory(trailingInvalid)[0]._id, "valid");
  assert.equal(getBalanceReconciliationStats(trailingInvalid).latestDifference, 4);
  assert.equal(getBalanceReconciliationStats(trailingInvalid).latestCreatedAt, "2026-06-27T08:00:00.000Z");
});
