export const DEFAULT_AUTH_PREFETCH_TTL_MS = 30_000;
export const MAX_AUTH_PREFETCH_CACHE_ENTRIES = 64;

/**
 * Normalize an internal authenticated link target into pathname + search,
 * returning null for external or non-navigable targets.
 */
export function normalizeAuthPrefetchHref(href, origin = "http://127.0.0.1") {
  if (!href) return null;

  let raw = "";
  if (typeof href === "string") {
    raw = href.trim();
  } else if (typeof href === "object" && typeof href.pathname === "string") {
    const params = new URLSearchParams();
    if (href.query && typeof href.query === "object") {
      for (const [key, value] of Object.entries(href.query)) {
        if (value !== undefined && value !== null) {
          params.set(key, String(value));
        }
      }
    }
    const qs = params.toString();
    raw = qs ? `${href.pathname}?${qs}` : href.pathname;
  }

  if (!raw || raw.startsWith("#")) return null;

  try {
    const base = new URL(origin);
    const parsed = new URL(raw, base);
    if (parsed.origin !== base.origin) return null;
    if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return null;
    return `${parsed.pathname}${parsed.search}`;
  } catch {
    return null;
  }
}

/**
 * Decide whether an intent-based prefetch should fire for an authenticated route,
 * skipping the current route and deduplicating repeated events within ttlMs.
 */
export function shouldPrefetchAuthRoute({
  href,
  currentUrl = "",
  now = Date.now(),
  ttlMs = DEFAULT_AUTH_PREFETCH_TTL_MS,
  cache,
  origin = "http://127.0.0.1",
}) {
  const target = normalizeAuthPrefetchHref(href, origin);
  if (!target) {
    return { prefetch: false, href: null, reason: "invalid" };
  }

  const normalizedCurrent = currentUrl
    ? normalizeAuthPrefetchHref(currentUrl, origin)
    : null;
  if (normalizedCurrent && target === normalizedCurrent) {
    return { prefetch: false, href: target, reason: "current" };
  }

  if (cache instanceof Map) {
    const lastPrefetchedAt = cache.get(target);
    if (
      typeof lastPrefetchedAt === "number" &&
      now - lastPrefetchedAt < ttlMs
    ) {
      return { prefetch: false, href: target, reason: "deduped" };
    }
    if (cache.size >= MAX_AUTH_PREFETCH_CACHE_ENTRIES && !cache.has(target)) {
      cache.clear();
    }
    cache.set(target, now);
  }

  return { prefetch: true, href: target, reason: "intent" };
}

export function clearAuthPrefetchCache(cache) {
  if (cache instanceof Map) {
    cache.clear();
  }
}
