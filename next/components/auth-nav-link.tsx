"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import React, { useCallback, useEffect, useRef } from "react";
import { AUTH_CHANGE_EVENT } from "@/context/UserContext";
import {
  clearAuthPrefetchCache,
  shouldPrefetchAuthRoute,
} from "@/lib/auth-nav-prefetch.js";

const INTENT_DWELL_MS = 60;
const intentPrefetchCache = new Map<string, number>();

type AuthNavLinkProps = React.ComponentPropsWithoutRef<typeof Link>;

/**
 * Authenticated navigation Link that disables Next.js speculative viewport
 * prefetching (preventing per-link proxy auth fanout on mount) and performs
 * dwell-debounced, deduplicated intent prefetching on pointer/keyboard/touch.
 */
export const AuthNavLink = React.forwardRef<HTMLAnchorElement, AuthNavLinkProps>(
  function AuthNavLink(
    {
      href,
      prefetch = false,
      onClick,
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

    const cancelPendingPrefetch = useCallback(() => {
      if (dwellTimerRef.current !== null) {
        clearTimeout(dwellTimerRef.current);
        dwellTimerRef.current = null;
      }
    }, []);

    useEffect(() => {
      const clear = () => {
        cancelPendingPrefetch();
        clearAuthPrefetchCache(intentPrefetchCache);
      };
      window.addEventListener(AUTH_CHANGE_EVENT, clear);
      return () => {
        cancelPendingPrefetch();
        window.removeEventListener(AUTH_CHANGE_EVENT, clear);
      };
    }, [cancelPendingPrefetch]);

    const triggerIntentPrefetch = useCallback(() => {
      if (prefetch === true || typeof window === "undefined") {
        return;
      }
      const currentUrl = `${pathname ?? ""}${window.location.search}`;
      const decision = shouldPrefetchAuthRoute({
        href,
        currentUrl,
        origin: window.location.origin,
        cache: intentPrefetchCache,
      });
      if (!decision.prefetch || !decision.href) {
        return;
      }
      try {
        router.prefetch(decision.href);
      } catch {
        // Ignore router prefetch errors if navigation/unmount races.
      }
    }, [href, pathname, prefetch, router]);

    const scheduleIntentPrefetch = useCallback(() => {
      if (prefetch === true) {
        return;
      }
      cancelPendingPrefetch();
      dwellTimerRef.current = setTimeout(() => {
        dwellTimerRef.current = null;
        triggerIntentPrefetch();
      }, INTENT_DWELL_MS);
    }, [cancelPendingPrefetch, prefetch, triggerIntentPrefetch]);

    const handleClick: React.MouseEventHandler<HTMLAnchorElement> = (event) => {
      cancelPendingPrefetch();
      onClick?.(event);
    };

    const handleMouseEnter: React.MouseEventHandler<HTMLAnchorElement> = (
      event
    ) => {
      onMouseEnter?.(event);
      scheduleIntentPrefetch();
    };

    const handleMouseLeave: React.MouseEventHandler<HTMLAnchorElement> = (
      event
    ) => {
      cancelPendingPrefetch();
      onMouseLeave?.(event);
    };

    const handleTouchStart: React.TouchEventHandler<HTMLAnchorElement> = (
      event
    ) => {
      onTouchStart?.(event);
      scheduleIntentPrefetch();
    };

    const handleTouchCancel: React.TouchEventHandler<HTMLAnchorElement> = (
      event
    ) => {
      cancelPendingPrefetch();
      onTouchCancel?.(event);
    };

    const handleFocus: React.FocusEventHandler<HTMLAnchorElement> = (event) => {
      onFocus?.(event);
      let isKeyboardFocus = true;
      try {
        isKeyboardFocus = event.currentTarget.matches(":focus-visible");
      } catch {
        isKeyboardFocus = true;
      }
      if (isKeyboardFocus) {
        scheduleIntentPrefetch();
      }
    };

    const handleBlur: React.FocusEventHandler<HTMLAnchorElement> = (event) => {
      cancelPendingPrefetch();
      onBlur?.(event);
    };

    return (
      <Link
        ref={ref}
        href={href}
        prefetch={prefetch}
        onClick={handleClick}
        onMouseEnter={handleMouseEnter}
        onMouseLeave={handleMouseLeave}
        onTouchStart={handleTouchStart}
        onTouchCancel={handleTouchCancel}
        onFocus={handleFocus}
        onBlur={handleBlur}
        {...props}
      />
    );
  }
);
