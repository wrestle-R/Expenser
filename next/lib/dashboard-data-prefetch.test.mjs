import test from "node:test";
import assert from "node:assert/strict";
import {
  clearDashboardDataPrefetch,
  clearOtherRoutePrefetches,
  consumePrefetchedAnalysisReconcile,
  consumePrefetchedAnalysisTransactions,
  consumePrefetchedRecentTransactions,
  consumePrefetchedTransactionPage,
  peekPrefetchedAnalysisTransactions,
  peekPrefetchedAnalysisReconcile,
  prewarmDashboardRouteData,
} from "./dashboard-data-prefetch.js";
import { getAuthSessionGeneration } from "./auth-session-cookie.js";

process.env.NEXT_PUBLIC_SUPABASE_URL ??= "http://127.0.0.1:54321";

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

test("resolved analysis snapshots stay peekable until the one-time effects consume them", async () => {
  clearDashboardDataPrefetch();
  const fetcher = async (url) => ({
    ok: true,
    status: 200,
    json: async () => url.includes("reconcile")
      ? { history: [{ _id: "history-1" }], stats: { totalCount: 1 } }
      : { transactions: [{ _id: "analysis-tx-1" }] },
  });
  const now = () => 1000;

  prewarmDashboardRouteData("/dashboard/analysis", fetcher, ORIGIN, now);
  await new Promise((r) => setTimeout(r, 0));
  const transactions = peekPrefetchedAnalysisTransactions(now);
  const reconcile = peekPrefetchedAnalysisReconcile(now);
  assert.equal(transactions.value.transactions[0]._id, "analysis-tx-1");
  assert.equal(reconcile.value.history[0]._id, "history-1");
  assert.equal(consumePrefetchedAnalysisTransactions(now), transactions.promise);
  assert.equal(consumePrefetchedAnalysisReconcile(now), reconcile.promise);
  assert.equal(peekPrefetchedAnalysisTransactions(now), null);
  assert.equal(peekPrefetchedAnalysisReconcile(now), null);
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
  assert.equal(peekPrefetchedAnalysisTransactions(now), null, "pending data is not exposed as ready");
  assert.equal(peekPrefetchedAnalysisReconcile(now), null, "pending reconciliation is not exposed as ready");
  await new Promise((r) => setTimeout(r, 10));
  assert.equal(consumePrefetchedAnalysisReconcile(now), null);
  assert.equal(consumePrefetchedAnalysisTransactions(now), null);
  assert.equal(peekPrefetchedAnalysisTransactions(now), null, "failed reconciliation invalidates the ready snapshot");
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

test("a stale 401 cannot invalidate dashboard prefetches for the new session", async () => {
  const previousDocument = globalThis.document;
  const encode = (token, userId) =>
    `sb-127-auth-token=base64-${Buffer.from(JSON.stringify({
      access_token: token,
      user: { id: userId },
    })).toString("base64url")}`;
  let cookie = encode("a-token", "user-a");
  globalThis.document = { get cookie() { return cookie; } };
  clearDashboardDataPrefetch();
  let releaseA;
  try {
    prewarmDashboardRouteData(
      "/dashboard/transactions",
      () => new Promise((resolve) => { releaseA = resolve; }),
      ORIGIN,
      () => 1000
    );
    const pendingA = consumePrefetchedTransactionPage(() => 1000);
    assert.ok(pendingA);

    cookie = encode("b-token", "user-b");
    const generationB = getAuthSessionGeneration();
    prewarmDashboardRouteData(
      "/dashboard/transactions",
      async () => ({
        ok: true,
        status: 200,
        json: async () => ({
          transactions: [{ _id: "b-row" }],
          nextCursor: null,
          linkedExpenses: [],
        }),
      }),
      ORIGIN,
      () => 1001
    );
    const pendingB = consumePrefetchedTransactionPage(() => 1001);
    assert.ok(pendingB);

    releaseA({
      ok: false,
      status: 401,
      json: async () => ({ error: "Unauthorized" }),
    });
    await assert.rejects(pendingA, { name: "AbortError" });
    assert.equal((await pendingB).transactions[0]._id, "b-row");
    assert.equal(getAuthSessionGeneration().id, generationB.id);
  } finally {
    clearDashboardDataPrefetch();
    if (previousDocument === undefined) delete globalThis.document;
    else globalThis.document = previousDocument;
  }
});

test("analysis loaded before hydration is discarded if the cookie changes accounts", async () => {
  const previousDocument = globalThis.document;
  const cookie = (id) =>
    `sb-127-auth-token=${encodeURIComponent(JSON.stringify({ user: { id } }))}`;
  globalThis.document = { cookie: cookie("user-a") };
  clearDashboardDataPrefetch();
  try {
    const fetcher = async (url) => ({
      ok: true,
      status: 200,
      json: async () => url.includes("reconcile")
        ? { history: [{ _id: "a-balance" }] }
        : { transactions: [{ _id: "a-row" }], nextCursor: null },
    });
    prewarmDashboardRouteData("/dashboard/analysis", fetcher, ORIGIN);
    await new Promise((resolve) => setImmediate(resolve));
    assert.ok(peekPrefetchedAnalysisTransactions());
    assert.ok(peekPrefetchedAnalysisReconcile());

    document.cookie = cookie("user-b");
    assert.equal(peekPrefetchedAnalysisTransactions(), null);
    assert.equal(peekPrefetchedAnalysisReconcile(), null);
    assert.equal(consumePrefetchedAnalysisTransactions(), null);
    assert.equal(consumePrefetchedAnalysisReconcile(), null);
  } finally {
    clearDashboardDataPrefetch();
    if (previousDocument === undefined) delete globalThis.document;
    else globalThis.document = previousDocument;
  }
});
