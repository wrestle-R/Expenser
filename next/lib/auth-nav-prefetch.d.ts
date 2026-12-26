import type { UrlObject } from "url";

export declare const DEFAULT_AUTH_PREFETCH_TTL_MS: number;
export declare const MAX_AUTH_PREFETCH_CACHE_ENTRIES: number;

export declare function normalizeAuthPrefetchHref(
  href: string | UrlObject | null | undefined,
  origin?: string
): string | null;

export declare function shouldPrefetchAuthRoute(options: {
  href: string | UrlObject | null | undefined;
  currentUrl?: string;
  now?: number;
  ttlMs?: number;
  cache?: Map<string, number>;
  origin?: string;
}): {
  prefetch: boolean;
  href: string | null;
  reason: "intent" | "current" | "deduped" | "invalid";
};

export declare function clearAuthPrefetchCache(
  cache?: Map<string, number>
): void;
