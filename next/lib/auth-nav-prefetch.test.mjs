import test from "node:test";
import assert from "node:assert/strict";
import {
  clearAuthPrefetchCache,
  DEFAULT_AUTH_PREFETCH_TTL_MS,
  MAX_AUTH_PREFETCH_CACHE_ENTRIES,
  normalizeAuthPrefetchHref,
  shouldPrefetchAuthRoute,
} from "./auth-nav-prefetch.js";

test("normalizeAuthPrefetchHref normalizes internal paths and rejects external or hash targets", () => {
  assert.equal(normalizeAuthPrefetchHref("/dashboard/transactions"), "/dashboard/transactions");
  assert.equal(
    normalizeAuthPrefetchHref("/dashboard/transactions?new=true#form"),
    "/dashboard/transactions?new=true"
  );
  assert.equal(
    normalizeAuthPrefetchHref({ pathname: "/dashboard/analysis", query: { month: "2026-12" } }),
    "/dashboard/analysis?month=2026-12"
  );
  assert.equal(normalizeAuthPrefetchHref("#section"), null);
  assert.equal(normalizeAuthPrefetchHref("https://example.com/phish"), null);
  assert.equal(normalizeAuthPrefetchHref("javascript:alert(1)"), null);
});

test("shouldPrefetchAuthRoute skips current route and deduplicates within TTL", () => {
  const cache = new Map();

  assert.deepEqual(
    shouldPrefetchAuthRoute({
      href: "/dashboard",
      currentUrl: "/dashboard",
      now: 1000,
      cache,
    }),
    { prefetch: false, href: "/dashboard", reason: "current" }
  );

  assert.deepEqual(
    shouldPrefetchAuthRoute({
      href: "/dashboard/transactions",
      currentUrl: "/dashboard",
      now: 1000,
      cache,
    }),
    { prefetch: true, href: "/dashboard/transactions", reason: "intent" }
  );

  // Repeated hover/focus/touch within TTL is deduplicated
  assert.deepEqual(
    shouldPrefetchAuthRoute({
      href: "/dashboard/transactions",
      currentUrl: "/dashboard",
      now: 1000 + DEFAULT_AUTH_PREFETCH_TTL_MS - 1,
      cache,
    }),
    { prefetch: false, href: "/dashboard/transactions", reason: "deduped" }
  );

  // Re-allows after TTL expires
  assert.deepEqual(
    shouldPrefetchAuthRoute({
      href: "/dashboard/transactions",
      currentUrl: "/dashboard",
      now: 1000 + DEFAULT_AUTH_PREFETCH_TTL_MS,
      cache,
    }),
    { prefetch: true, href: "/dashboard/transactions", reason: "intent" }
  );

  // Clearing on auth change allows fresh intent prefetch immediately
  clearAuthPrefetchCache(cache);
  assert.deepEqual(
    shouldPrefetchAuthRoute({
      href: "/dashboard/transactions",
      currentUrl: "/dashboard",
      now: 1000 + DEFAULT_AUTH_PREFETCH_TTL_MS + 10,
      cache,
    }),
    { prefetch: true, href: "/dashboard/transactions", reason: "intent" }
  );
});

test("shouldPrefetchAuthRoute separates distinct query routes and caps cache size", () => {
  const cache = new Map();
  for (let i = 0; i < MAX_AUTH_PREFETCH_CACHE_ENTRIES; i += 1) {
    const res = shouldPrefetchAuthRoute({
      href: `/dashboard/route-${i}`,
      currentUrl: "/dashboard",
      now: 5000,
      cache,
    });
    assert.equal(res.prefetch, true);
  }
  assert.equal(cache.size, MAX_AUTH_PREFETCH_CACHE_ENTRIES);

  const overflow = shouldPrefetchAuthRoute({
    href: "/dashboard/transactions?new=true",
    currentUrl: "/dashboard/transactions",
    now: 5000,
    cache,
  });
  assert.deepEqual(overflow, {
    prefetch: true,
    href: "/dashboard/transactions?new=true",
    reason: "intent",
  });
  assert.equal(cache.size, 1);
});
