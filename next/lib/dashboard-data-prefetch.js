import {
  getAuthSessionGeneration,
  isAuthSessionGenerationCurrent,
  notifyAuthUnauthorized,
} from "./auth-session-cookie.js";
import {
  fetchRecentTransactions,
  fetchTransactionHistory,
  fetchTransactionPage,
} from "./fetch-transactions.js";

const HANDOFF_TTL_MS = 5_000;

const cache = new Map();
let prefetchEpoch = 0;

const TX_LIST_KEY = "tx-list-50-exchange";
const ANALYSIS_TX_KEY = "analysis-tx-history";
const ANALYSIS_RECONCILE_KEY = "analysis-reconcile-history";
const DASHBOARD_RECENT_KEY = "dashboard-recent-5";

const ROUTE_KEYS = new Map([
  ["/dashboard/transactions", [TX_LIST_KEY]],
  ["/dashboard/analysis", [ANALYSIS_TX_KEY, ANALYSIS_RECONCILE_KEY]],
  ["/dashboard", [DASHBOARD_RECENT_KEY]],
]);

function normalizeTarget(rawHref, origin = typeof window !== "undefined" ? window.location.origin : "") {
  if (!origin || !rawHref) return null;
  try {
    const url = new URL(rawHref, origin);
    if (url.origin !== origin) return null;
    return `${url.pathname}${url.search}`;
  } catch {
    return null;
  }
}

function sessionChangedError() {
  const error = new Error("The signed-in session changed while preloading dashboard data");
  error.name = "AbortError";
  return error;
}

function getOrStart(key, loader, generation, now = Date.now) {
  const existing = cache.get(key);
  const ts = now();
  if (
    existing &&
    existing.epoch === prefetchEpoch &&
    existing.generation.id === generation.id &&
    ts - existing.at <= HANDOFF_TTL_MS
  ) {
    return existing.promise;
  }
  const startEpoch = prefetchEpoch;
  const entry = {
    at: ts,
    epoch: startEpoch,
    generation,
    promise: null,
    status: "pending",
    value: undefined,
  };
  const promise = loader()
    .then((result) => {
      if (
        prefetchEpoch !== startEpoch ||
        !isAuthSessionGenerationCurrent(generation)
      ) {
        throw sessionChangedError();
      }
      entry.status = "fulfilled";
      entry.value = result;
      return result;
    })
    .catch((err) => {
      if (err?.status === 401 && err?.authUnauthorized) {
        clearDashboardDataPrefetch();
      } else {
        const current = cache.get(key);
        if (current?.promise === promise) {
          cache.delete(key);
        }
      }
      throw err;
    });
  entry.promise = promise;
  cache.set(key, entry);
  return promise;
}

export function clearDashboardDataPrefetch() {
  prefetchEpoch += 1;
  cache.clear();
}

export function clearOtherRoutePrefetches(activePathname) {
  const keep = new Set(ROUTE_KEYS.get(activePathname) ?? []);
  for (const key of cache.keys()) {
    if (!keep.has(key)) {
      cache.delete(key);
    }
  }
}

export function consumePrefetched(key, now = Date.now) {
  const entry = cache.get(key);
  if (!entry) return null;
  cache.delete(key);
  if (
    entry.epoch !== prefetchEpoch ||
    entry.generation.id !== getAuthSessionGeneration().id ||
    now() - entry.at > HANDOFF_TTL_MS
  ) {
    return null;
  }
  return entry.promise;
}

export function peekPrefetched(key, now = Date.now) {
  const entry = cache.get(key);
  if (
    !entry ||
    entry.status !== "fulfilled" ||
    entry.epoch !== prefetchEpoch ||
    entry.generation.id !== getAuthSessionGeneration().id ||
    now() - entry.at > HANDOFF_TTL_MS
  ) {
    return null;
  }
  return { promise: entry.promise, value: entry.value };
}

export function prewarmDashboardRouteData(
  rawHref,
  fetcher = fetch,
  origin = typeof window !== "undefined" ? window.location.origin : "",
  now = Date.now
) {
  const normalized = normalizeTarget(rawHref, origin);
  if (!normalized) return;
  const generation = getAuthSessionGeneration();
  const pathname = normalized.split("?")[0];
  clearOtherRoutePrefetches(pathname);

  if (pathname === "/dashboard/transactions") {
    void getOrStart(
      TX_LIST_KEY,
      () => fetchTransactionPage({
        limit: 50,
        includeExchange: true,
        authSessionGeneration: generation,
      }, fetcher),
      generation,
      now
    ).catch(() => {});
    return;
  }

  if (pathname === "/dashboard/analysis") {
    void getOrStart(
      ANALYSIS_TX_KEY,
      () => fetchTransactionHistory(fetcher, {
        authSessionGeneration: generation,
      }),
      generation,
      now
    ).catch(() => {});
    void getOrStart(
      ANALYSIS_RECONCILE_KEY,
      async () => {
        if (!isAuthSessionGenerationCurrent(generation)) {
          throw sessionChangedError();
        }
        const requestGeneration = getAuthSessionGeneration();
        if (requestGeneration.id !== generation.id) {
          throw sessionChangedError();
        }
        const response = await fetcher("/api/bank-imports/reconcile?includeHistory=true");
        if (response.status === 401) {
          if (!notifyAuthUnauthorized(requestGeneration)) {
            throw sessionChangedError();
          }
        } else if (!isAuthSessionGenerationCurrent(generation)) {
          throw sessionChangedError();
        }
        if (!response.ok) {
          const err = new Error("Could not load bank balance changes");
          err.status = response.status;
          if (response.status === 401) err.authUnauthorized = true;
          throw err;
        }
        const result = await response.json();
        if (response.status !== 401 && !isAuthSessionGenerationCurrent(generation)) {
          throw sessionChangedError();
        }
        return result;
      },
      generation,
      now
    ).catch(() => {});
    return;
  }

  if (pathname === "/dashboard") {
    void getOrStart(
      DASHBOARD_RECENT_KEY,
      () => fetchRecentTransactions(5, fetcher, generation),
      generation,
      now
    ).catch(() => {});
  }
}

export function consumePrefetchedTransactionPage(now = Date.now) {
  return consumePrefetched(TX_LIST_KEY, now);
}

export function peekPrefetchedTransactionPage(now = Date.now) {
  return peekPrefetched(TX_LIST_KEY, now);
}

export function consumePrefetchedAnalysisTransactions(now = Date.now) {
  return consumePrefetched(ANALYSIS_TX_KEY, now);
}

export function peekPrefetchedAnalysisTransactions(now = Date.now) {
  return peekPrefetched(ANALYSIS_TX_KEY, now);
}

export function consumePrefetchedAnalysisReconcile(now = Date.now) {
  return consumePrefetched(ANALYSIS_RECONCILE_KEY, now);
}

export function peekPrefetchedAnalysisReconcile(now = Date.now) {
  return peekPrefetched(ANALYSIS_RECONCILE_KEY, now);
}

export function consumePrefetchedRecentTransactions(now = Date.now) {
  return consumePrefetched(DASHBOARD_RECENT_KEY, now);
}
