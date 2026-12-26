import test from "node:test";
import assert from "node:assert/strict";
import {
  clearDashboardDataPrefetch,
  clearOtherRoutePrefetches,
  consumePrefetchedAnalysisReconcile,
  consumePrefetchedAnalysisTransactions,
  consumePrefetchedRecentTransactions,
  consumePrefetchedTransactionPage,
  prewarmDashboardRouteData,
} from "./dashboard-data-prefetch.js";

const ORIGIN = "http://127.0.0.1:4417";

test("prewarmDashboardRouteData dedupes in-flight handoff and consumes once", async () => {
  clearDashboardDataPrefetch();
  const urls = [];
  const fetcher = async (url) => {
    urls.push(url);
    return {
      ok: true,
      status: 200,
      json: async () => ({ transactions: [{ _id: "tx-1" }], nextCursor: null, linkedExpenses: [] }),
    };
  };

  let clock = 1000;
  const now = () => clock;
  prewarmDashboardRouteData("/dashboard/transactions?new=true", fetcher, ORIGIN, now);
  prewarmDashboardRouteData("/dashboard/transactions", fetcher, ORIGIN, now);

  assert.deepEqual(urls, ["/api/transactions?limit=50&include=exchange"]);
  const first = await consumePrefetchedTransactionPage(now);
  assert.equal(first.transactions.length, 1);
  assert.equal(consumePrefetchedTransactionPage(now), null);
});

test("handoff entries expire after TTL and ignore external origins", async () => {
  clearDashboardDataPrefetch();
  let calls = 0;
  const fetcher = async () => {
    calls += 1;
    return {
      ok: true,
      status: 200,
      json: async () => ({ transactions: [{ _id: "tx-2" }], nextCursor: null }),
    };
  };

  let clock = 5000;
  const now = () => clock;
  prewarmDashboardRouteData("https://evil.example/dashboard", fetcher, ORIGIN, now);
  assert.equal(calls, 0);

  prewarmDashboardRouteData("/dashboard", fetcher, ORIGIN, now);
  assert.equal(calls, 1);
  clock += 5001;
  assert.equal(consumePrefetchedRecentTransactions(now), null);
});

test("401 reconcile response clears all prefetched entries and failed requests evict themselves", async () => {
  clearDashboardDataPrefetch();
  const fetcher = async (url) => {
    if (url.includes("reconcile")) {
      return { ok: false, status: 401, json: async () => ({ error: "Unauthorized" }) };
    }
    return { ok: true, status: 200, json: async () => ({ transactions: [{ _id: "tx-3" }], nextCursor: null }) };
  };

  let clock = 1000;
  const now = () => clock;
  prewarmDashboardRouteData("/dashboard/analysis", fetcher, ORIGIN, now);
  await new Promise((r) => setTimeout(r, 10));
  assert.equal(consumePrefetchedAnalysisReconcile(now), null);
  assert.equal(consumePrefetchedAnalysisTransactions(now), null);
});

test("clearDashboardDataPrefetch drops all pending entries", () => {
  clearDashboardDataPrefetch();
  const fetcher = async () => ({
    ok: true,
    status: 200,
    json: async () => ({ transactions: [], nextCursor: null, linkedExpenses: [] }),
  });
  prewarmDashboardRouteData("/dashboard/transactions", fetcher, ORIGIN, () => 1000);
  clearDashboardDataPrefetch();
  assert.equal(consumePrefetchedTransactionPage(() => 1000), null);
});

test("clearDashboardDataPrefetch rejects already-consumed in-flight prewarm and prewarming another route clears interrupted route", async () => {
  clearDashboardDataPrefetch();
  let release;
  const pendingFetcher = () =>
    new Promise((resolve) => {
      release = () =>
        resolve({
          ok: true,
          status: 200,
          json: async () => ({ transactions: [{ _id: "stale-tx" }], nextCursor: null, linkedExpenses: [] }),
        });
    });

  prewarmDashboardRouteData("/dashboard/transactions", pendingFetcher, ORIGIN, () => 1000);
  const consumed = consumePrefetchedTransactionPage(() => 1000);
  assert.ok(consumed);
  clearDashboardDataPrefetch();
  release();
  await assert.rejects(consumed, { name: "AbortError" });

  // Interrupted navigation: prewarm tx, then prewarm analysis -> tx entry dropped
  const okFetcher = async (url) => ({
    ok: true,
    status: 200,
    json: async () =>
      url.includes("reconcile")
        ? { history: [], stats: null }
        : { transactions: [], nextCursor: null, linkedExpenses: [] },
  });
  prewarmDashboardRouteData("/dashboard/transactions", okFetcher, ORIGIN, () => 2000);
  prewarmDashboardRouteData("/dashboard/analysis", okFetcher, ORIGIN, () => 2010);
  assert.equal(consumePrefetchedTransactionPage(() => 2010), null);
  clearOtherRoutePrefetches("/dashboard");
  assert.equal(consumePrefetchedAnalysisTransactions(() => 2010), null);
  assert.equal(consumePrefetchedAnalysisReconcile(() => 2010), null);
});
