import { notifyAuthUnauthorized } from "./auth-session-cookie.js";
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

function getOrStart(key, loader, now = Date.now) {
  const existing = cache.get(key);
  const ts = now();
  if (existing && existing.epoch === prefetchEpoch && ts - existing.at <= HANDOFF_TTL_MS) {
    return existing.promise;
  }
  const startEpoch = prefetchEpoch;
  const promise = loader()
    .then((result) => {
      if (prefetchEpoch !== startEpoch) {
        const err = new Error("Prefetch invalidated");
        err.name = "AbortError";
        throw err;
      }
      return result;
    })
    .catch((err) => {
      if (err?.status === 401) {
        clearDashboardDataPrefetch();
      } else {
        const current = cache.get(key);
        if (current?.promise === promise) {
          cache.delete(key);
        }
      }
      throw err;
    });
  cache.set(key, { at: ts, epoch: startEpoch, promise });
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
  if (entry.epoch !== prefetchEpoch || now() - entry.at > HANDOFF_TTL_MS) {
    return null;
  }
  return entry.promise;
}

export function prewarmDashboardRouteData(
  rawHref,
  fetcher = fetch,
  origin = typeof window !== "undefined" ? window.location.origin : "",
  now = Date.now
) {
  const normalized = normalizeTarget(rawHref, origin);
  if (!normalized) return;
  const pathname = normalized.split("?")[0];
  clearOtherRoutePrefetches(pathname);

  if (pathname === "/dashboard/transactions") {
    void getOrStart(
      TX_LIST_KEY,
      () => fetchTransactionPage({ limit: 50, includeExchange: true }, fetcher),
      now
    ).catch(() => {});
    return;
  }

  if (pathname === "/dashboard/analysis") {
    void getOrStart(
      ANALYSIS_TX_KEY,
      () => fetchTransactionHistory(fetcher),
      now
    ).catch(() => {});
    void getOrStart(
      ANALYSIS_RECONCILE_KEY,
      async () => {
        const response = await fetcher("/api/bank-imports/reconcile?includeHistory=true");
        if (response.status === 401) {
          clearDashboardDataPrefetch();
          notifyAuthUnauthorized();
        }
        if (!response.ok) {
          const err = new Error("Could not load bank balance changes");
          err.status = response.status;
          throw err;
        }
        return response.json();
      },
      now
    ).catch(() => {});
    return;
  }

  if (pathname === "/dashboard") {
    void getOrStart(
      DASHBOARD_RECENT_KEY,
      () => fetchRecentTransactions(5, fetcher),
      now
    ).catch(() => {});
  }
}

export function consumePrefetchedTransactionPage(now = Date.now) {
  return consumePrefetched(TX_LIST_KEY, now);
}

export function consumePrefetchedAnalysisTransactions(now = Date.now) {
  return consumePrefetched(ANALYSIS_TX_KEY, now);
}

export function consumePrefetchedAnalysisReconcile(now = Date.now) {
  return consumePrefetched(ANALYSIS_RECONCILE_KEY, now);
}

export function consumePrefetchedRecentTransactions(now = Date.now) {
  return consumePrefetched(DASHBOARD_RECENT_KEY, now);
}
