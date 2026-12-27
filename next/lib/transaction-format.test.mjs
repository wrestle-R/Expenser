import assert from "node:assert/strict";
import { test } from "node:test";
import { calendarDateKey, formatTransactionAmount, formatTransactionDate } from "./transaction-format.js";

test("transaction amounts retain en-IN grouping, rounding, and signs", () => {
  const numbers = new Intl.NumberFormat("en-IN");
  const amounts = [
    0, 1, 10, 100, 999, 1000, 9999, 10000, 99999, 100000, 123456789,
    0.0004, 0.0005, 1.2345, 99999.9995, 100000.01, Number.MIN_VALUE,
    Number.MAX_SAFE_INTEGER, Number.MAX_SAFE_INTEGER + 1, Number.MAX_VALUE,
    NaN, Infinity,
  ];
  for (const amount of amounts) {
    for (const value of [amount, -amount]) {
      assert.equal(formatTransactionAmount(value), numbers.format(value));
    }
  }
});

test("recent and full transaction dates follow the local calendar in en-IN", () => {
  const dates = [
    ...Array.from({ length: 12 }, (_, month) => new Date(2026, month, 3)),
    new Date("2026-09-01T00:00:00Z"),
    new Date("2026-09-30T18:30:00Z"),
    new Date("2026-09-01T06:59:59Z"),
    new Date("2026-03-08T10:00:00Z"),
    new Date("2026-11-01T09:00:00Z"),
    new Date("2024-02-29T23:59:59Z"),
    new Date("0001-01-01T00:00:00Z"),
    new Date("0000-01-01T00:00:00Z"),
    new Date(8640000000000000),
  ];
  for (const includeYear of [true, false]) {
    const formatter = new Intl.DateTimeFormat("en-IN", {
      day: "numeric",
      month: "short",
      year: includeYear ? "numeric" : undefined,
    });
    for (const date of dates) {
      assert.equal(formatTransactionDate(date, includeYear), formatter.format(date));
    }
    assert.throws(() => formatTransactionDate(new Date(NaN), includeYear), RangeError);
  }
});

test("calendar keys group transactions by local day across midnight", () => {
  const lastMinute = new Date(2024, 1, 29, 23, 59);
  assert.equal(calendarDateKey(new Date(lastMinute.toISOString())), "2024-02-29");
  assert.equal(calendarDateKey(new Date(lastMinute.getTime() + 60000)), "2024-03-01");
  assert.equal(calendarDateKey(new Date(2026, 11, 31)), "2026-12-31");
  const early = new Date(2026, 0, 1);
  early.setFullYear(7);
  assert.equal(calendarDateKey(early), "0007-01-01");
  early.setFullYear(0);
  assert.equal(calendarDateKey(early), "0001-01-01");
  assert.throws(() => calendarDateKey(new Date(NaN)), RangeError);
});
