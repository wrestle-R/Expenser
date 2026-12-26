"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import React, { useCallback, useEffect, useRef } from "react";
import { AUTH_CHANGE_EVENT } from "@/context/UserContext";
import {
  clearDashboardDataPrefetch,
  prewarmDashboardRouteData,
} from "@/lib/dashboard-data-prefetch";

const INTENT_DWELL_MS = 60;
const INTENT_PREFETCH_TTL_MS = 30_000;
const MAX_CACHE_ENTRIES = 64;
const intentPrefetchCache = new Map<string, number>();

type AuthNavLinkProps = React.ComponentPropsWithoutRef<typeof Link>;

function normalizeInternalTarget(
  href: AuthNavLinkProps["href"]
): string | null {
  if (typeof window === "undefined" || !href) return null;
  let raw = "";
  if (typeof href === "string") {
    raw = href.trim();
  } else if (typeof href.pathname === "string") {
    const params = new URLSearchParams();
    if (href.query && typeof href.query === "object") {
      for (const [k, v] of Object.entries(href.query)) {
        if (v !== undefined && v !== null) params.set(k, String(v));
      }
    }
    const qs = params.toString();
    raw = qs ? `${href.pathname}?${qs}` : href.pathname;
  }
  if (!raw || raw.startsWith("#")) return null;
  try {
    const url = new URL(raw, window.location.origin);
    if (url.origin !== window.location.origin) return null;
    return `${url.pathname}${url.search}`;
  } catch {
    return null;
  }
}

/**
 * Authenticated navigation Link that disables speculative viewport prefetch
 * by default, triggers dwell-debounced deduplicated intent prefetch (mouse
 * hover, touch, keyboard focus), and prewarms committed route API requests
 * immediately on click/Enter without adding extra auth calls.
 */
export const AuthNavLink = React.forwardRef<HTMLAnchorElement, AuthNavLinkProps>(
  function AuthNavLink(
    {
      href,
      prefetch = false,
      onClick,
      onKeyDown,
      onMouseEnter,
      onMouseLeave,
      onFocus,
      onBlur,
      onTouchStart,
      onTouchCancel,
      ...props
    },
    ref
  ) {
    const router = useRouter();
    const pathname = usePathname();
    const dwellTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

    const cancelPending = useCallback(() => {
      if (dwellTimerRef.current !== null) {
        clearTimeout(dwellTimerRef.current);
        dwellTimerRef.current = null;
      }
    }, []);

    useEffect(() => {
      const clear = () => {
        cancelPending();
        intentPrefetchCache.clear();
        clearDashboardDataPrefetch();
      };
      window.addEventListener(AUTH_CHANGE_EVENT, clear);
      return () => {
        cancelPending();
        window.removeEventListener(AUTH_CHANGE_EVENT, clear);
      };
    }, [cancelPending]);

    const scheduleIntentPrefetch = useCallback(() => {
      if (prefetch !== false) return;
      cancelPending();
      dwellTimerRef.current = setTimeout(() => {
        dwellTimerRef.current = null;
        const target = normalizeInternalTarget(href);
        if (!target) return;
        const current = `${pathname ?? ""}${window.location.search}`;
        if (target === current) return;
        const now = Date.now();
        const prev = intentPrefetchCache.get(target);
        if (typeof prev === "number" && now - prev < INTENT_PREFETCH_TTL_MS) {
          return;
        }
        if (
          intentPrefetchCache.size >= MAX_CACHE_ENTRIES &&
          !intentPrefetchCache.has(target)
        ) {
          intentPrefetchCache.clear();
        }
        intentPrefetchCache.set(target, now);
        try {
          router.prefetch(target);
        } catch {
          // Ignore prefetch race during unmount or navigation.
        }
      }, INTENT_DWELL_MS);
    }, [cancelPending, href, pathname, prefetch, router]);

    const prewarmTargetData = useCallback(() => {
      const target = normalizeInternalTarget(href);
      if (!target) return;
      const current = `${pathname ?? ""}${window.location.search}`;
      if (target === current) return;
      prewarmDashboardRouteData(target);
    }, [href, pathname]);

    return (
      <Link
        ref={ref}
        href={href}
        prefetch={prefetch}
        onKeyDown={(event) => {
          onKeyDown?.(event);
          if (
            event.key === "Enter" &&
            !event.defaultPrevented &&
            !event.metaKey &&
            !event.ctrlKey &&
            !event.shiftKey &&
            !event.altKey
          ) {
            cancelPending();
            prewarmTargetData();
          }
        }}
        onClick={(event) => {
          cancelPending();
          onClick?.(event);
          if (
            event.button === 0 &&
            !event.defaultPrevented &&
            !event.metaKey &&
            !event.ctrlKey &&
            !event.shiftKey &&
            !event.altKey
          ) {
            prewarmTargetData();
          }
        }}
        onMouseEnter={(event) => {
          onMouseEnter?.(event);
          scheduleIntentPrefetch();
        }}
        onMouseLeave={(event) => {
          cancelPending();
          onMouseLeave?.(event);
        }}
        onTouchStart={(event) => {
          onTouchStart?.(event);
          scheduleIntentPrefetch();
        }}
        onTouchCancel={(event) => {
          cancelPending();
          onTouchCancel?.(event);
        }}
        onFocus={(event) => {
          onFocus?.(event);
          let keyboardFocus = true;
          try {
            keyboardFocus = event.currentTarget.matches(":focus-visible");
          } catch {
            keyboardFocus = true;
          }
          if (keyboardFocus) scheduleIntentPrefetch();
        }}
        onBlur={(event) => {
          cancelPending();
          onBlur?.(event);
        }}
        {...props}
      />
    );
  }
);
