"use client";

import React, { createContext, useContext, useEffect, useMemo, useRef, useState, useCallback } from "react";
import type { Session } from "@supabase/supabase-js";
import { getSupabaseAnonKey, getSupabaseUrl } from "@/lib/supabase/config";
import { withDefaultPaymentMethod } from "@/lib/payment-methods.js";
import {
  clearDashboardDataPrefetch,
  prewarmDashboardRouteData,
} from "@/lib/dashboard-data-prefetch";
import {
  type AuthSessionGeneration,
  advanceAuthSessionGeneration,
  AUTH_UNAUTHORIZED_EVENT,
  clearSupabaseSessionCookies,
  getAuthSessionGeneration,
  getSupabaseSessionCookieState,
  isAuthSessionGenerationCurrent,
  notifyAuthUnauthorized,
} from "@/lib/auth-session-cookie";

export const AUTH_CHANGE_EVENT = "expenser-auth-changed";

export interface UserProfile {
  userId: string;
  name: string;
  email: string;
  occupation: string;
  paymentMethods: string[]; // ["bank", "cash", "splitwise"]
  balances: {
    bank: number;
    cash: number;
    splitwise: number;
  };
  balanceAccounts: {
    paymentMethod: "bank" | "cash" | "splitwise";
    openingBalance: number;
    openingAt: string | null;
    currentBalance: number;
  }[];
  onboarded: boolean;
  dashboardTutorialCompleted: boolean;
  workflows?: {
    _id: string;
    name: string;
    type: "income" | "expense";
    amount: number;
    description: string;
    category: string;
    paymentMethod: "bank" | "cash" | "splitwise";
    splitAmount: number;
  }[];
}

interface UserContextType {
  profile: UserProfile | null;
  loading: boolean;
  authLoaded: boolean;
  isSignedIn: boolean;
  session: Session | null;
  sessionEpoch: number;
  error: string | null;
  refreshProfile: () => Promise<void>;
  updateProfile: (data: Partial<UserProfile>) => Promise<void>;
}

const UserContext = createContext<UserContextType | undefined>(undefined);

export function UserProvider({ children }: { children: React.ReactNode }) {
  const [session, setSession] = useState<Session | null>(null);
  const [cookieSignedIn, setCookieSignedIn] = useState(false);
  const [authLoaded, setAuthLoaded] = useState(false);
  const [profile, setProfile] = useState<UserProfile | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [sessionEpoch, setSessionEpoch] = useState(0);

  const mountedRef = useRef(true);
  const authSubscriptionRef = useRef<(() => void) | null>(null);
  const sessionUserIdRef = useRef<string | undefined>(undefined);
  const activeUserIdRef = useRef<string | null>(null);
  const lastCookieSigRef = useRef<string | null>(null);
  const cookieSignedInRef = useRef(false);
  const authEpochRef = useRef(0);
  const profileAbortRef = useRef<AbortController | null>(null);
  const inFlightProfileRef = useRef<{
    epoch: number;
    generation: AuthSessionGeneration;
    controller: AbortController;
    promise: Promise<void>;
  } | null>(null);
  const fetchProfileNowRef = useRef<
    ((retryAfterCredentialRefresh?: boolean) => Promise<void>) | null
  >(null);
  const initialPrewarmedRef = useRef(false);
  const lastAuthSessionRef = useRef(false);
  const ensureSupabaseAuthRef = useRef<(() => void) | null>(null);
  const clearDeferredAuthRef = useRef<(() => void) | null>(null);

  sessionUserIdRef.current = session?.user.id;
  const isSignedIn = Boolean(session?.user) || cookieSignedIn;

  const readErrorMessage = useCallback(async (res: Response) => {
    const fallback = `Request failed with status ${res.status}`;

    try {
      const data = await res.json();
      return data?.error || fallback;
    } catch {
      return fallback;
    }
  }, []);

  const invalidateSessionState = useCallback(() => {
    advanceAuthSessionGeneration();
    authEpochRef.current += 1;
    profileAbortRef.current?.abort();
    profileAbortRef.current = null;
    inFlightProfileRef.current = null;
    initialPrewarmedRef.current = false;
    activeUserIdRef.current = null;
    lastCookieSigRef.current = null;
    cookieSignedInRef.current = false;
    clearDeferredAuthRef.current?.();
    clearDashboardDataPrefetch();
    clearSupabaseSessionCookies();
    localStorage.removeItem("expenser-user-profile");
    if (!mountedRef.current) return;
    setSession(null);
    setCookieSignedIn(false);
    setProfile(null);
    setError(null);
    setAuthLoaded(true);
    setLoading(false);
    setSessionEpoch((prev) => prev + 1);
  }, []);

  const fetchProfileNow = useCallback(async (
    retryAfterCredentialRefresh = true
  ) => {
    const requestEpoch = authEpochRef.current;
    const requestGeneration = getAuthSessionGeneration();
    if (
      inFlightProfileRef.current &&
      inFlightProfileRef.current.epoch === requestEpoch &&
      inFlightProfileRef.current.generation.id === requestGeneration.id &&
      inFlightProfileRef.current.generation.signature === requestGeneration.signature
    ) {
      return inFlightProfileRef.current.promise;
    }

    profileAbortRef.current?.abort();
    const controller = new AbortController();
    profileAbortRef.current = controller;
    const requestCookieUserId = getSupabaseSessionCookieState().userId;

    const request = (async () => {
      try {
        setLoading(true);
        setError(null);

        const res = await fetch("/api/user/profile", { signal: controller.signal });
        if (
          !mountedRef.current ||
          controller.signal.aborted ||
          authEpochRef.current !== requestEpoch ||
          !isAuthSessionGenerationCurrent(requestGeneration)
        ) {
          return;
        }

        const latestCookie = getSupabaseSessionCookieState();
        if (!latestCookie.present && !sessionUserIdRef.current) {
          invalidateSessionState();
          return;
        }
        if (requestCookieUserId && latestCookie.userId && latestCookie.userId !== requestCookieUserId) {
          return;
        }

        if (res.ok) {
          const data = await res.json();
          if (
            !mountedRef.current ||
            controller.signal.aborted ||
            authEpochRef.current !== requestEpoch ||
            !isAuthSessionGenerationCurrent(requestGeneration)
          ) {
            return;
          }
          const postCookie = getSupabaseSessionCookieState();
          if (!postCookie.present && !sessionUserIdRef.current) {
            invalidateSessionState();
            return;
          }
          const expectedUserId = sessionUserIdRef.current ?? activeUserIdRef.current;
          if (expectedUserId && data.profile?.userId && data.profile.userId !== expectedUserId) {
            return;
          }
          const normalizedProfile = {
            ...data.profile,
            paymentMethods: withDefaultPaymentMethod(data.profile?.paymentMethods),
          };
          if (normalizedProfile.userId) {
            activeUserIdRef.current = normalizedProfile.userId;
          }
          setProfile(normalizedProfile);
          localStorage.setItem("expenser-user-profile", JSON.stringify(normalizedProfile));
        } else if (res.status === 401) {
          const unauthorizedHandled =
            notifyAuthUnauthorized(requestGeneration);
          if (
            !unauthorizedHandled &&
            retryAfterCredentialRefresh &&
            isAuthSessionGenerationCurrent(requestGeneration)
          ) {
            inFlightProfileRef.current = null;
            profileAbortRef.current = null;
            void fetchProfileNowRef.current?.(false);
          }
        } else if (res.status === 404) {
          setProfile(null);
        } else {
          throw new Error(await readErrorMessage(res));
        }
      } catch (err) {
        if (
          controller.signal.aborted ||
          !mountedRef.current ||
          authEpochRef.current !== requestEpoch ||
          !isAuthSessionGenerationCurrent(requestGeneration)
        ) {
          return;
        }
        console.error("[UserContext] Error fetching profile:", err);
        const expectedUserId = sessionUserIdRef.current ?? activeUserIdRef.current;
        const cached = localStorage.getItem("expenser-user-profile");
        if (cached && expectedUserId) {
          try {
            const cachedProfile = JSON.parse(cached);
            if (cachedProfile.userId === expectedUserId) {
              setProfile({ ...cachedProfile, paymentMethods: withDefaultPaymentMethod(cachedProfile.paymentMethods) });
            }
          } catch { /* An unreadable saved profile cannot help this request. */ }
        }
        setError("Could not load your profile. Try again in a moment.");
      } finally {
        if (profileAbortRef.current === controller) {
          profileAbortRef.current = null;
        }
        if (inFlightProfileRef.current?.controller === controller) {
          inFlightProfileRef.current = null;
        }
        if (
          mountedRef.current &&
          authEpochRef.current === requestEpoch &&
          inFlightProfileRef.current === null
        ) {
          setLoading(false);
        }
      }
    })();

    inFlightProfileRef.current = {
      epoch: requestEpoch,
      generation: requestGeneration,
      controller,
      promise: request,
    };
    return request;
  }, [invalidateSessionState, readErrorMessage]);
  fetchProfileNowRef.current = fetchProfileNow;

  const fetchProfile = useCallback(async () => {
    if (!authLoaded) {
      return;
    }

    if (!isSignedIn) {
      setProfile(null);
      setLoading(false);
      return;
    }

    return fetchProfileNow();
  }, [authLoaded, isSignedIn, fetchProfileNow]);

  const updateProfile = useCallback(async (data: Partial<UserProfile>) => {
    const requestEpoch = authEpochRef.current;
    const requestGeneration = getAuthSessionGeneration();
    try {
      const res = await fetch("/api/user/profile", {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(data),
      });

      if (!isAuthSessionGenerationCurrent(requestGeneration)) {
        return;
      }

      if (res.status === 401) {
        if (!notifyAuthUnauthorized(requestGeneration)) return;
        clearDashboardDataPrefetch();
        throw new Error("Unauthorized");
      }

      if (res.ok) {
        const result = await res.json();
        if (
          !mountedRef.current ||
          authEpochRef.current !== requestEpoch ||
          !isAuthSessionGenerationCurrent(requestGeneration)
        ) {
          return;
        }
        const normalizedProfile = {
          ...result.profile,
          paymentMethods: withDefaultPaymentMethod(result.profile?.paymentMethods),
        };
        setProfile(normalizedProfile);
        localStorage.setItem("expenser-user-profile", JSON.stringify(normalizedProfile));
      } else {
        throw new Error(await readErrorMessage(res));
      }
    } catch (err) {
      console.error("[UserContext] Error updating profile:", err);
      if (
        mountedRef.current &&
        authEpochRef.current === requestEpoch &&
        isAuthSessionGenerationCurrent(requestGeneration)
      ) {
        setError("Failed to update profile");
      }
      throw err;
    }
  }, [readErrorMessage]);

  useEffect(() => {
    mountedRef.current = true;
    if (!getSupabaseUrl() || !getSupabaseAnonKey()) {
      setAuthLoaded(true);
      setLoading(false);
      return;
    }

    let loadingClient = false;
    let idleTimer: number | null = null;
    let idleHandle: number | null = null;
    let pendingLoadListener: (() => void) | null = null;

    const clearDeferredAuth = () => {
      if (pendingLoadListener) {
        window.removeEventListener("load", pendingLoadListener);
        pendingLoadListener = null;
      }
      if (idleTimer !== null) {
        window.clearTimeout(idleTimer);
        idleTimer = null;
      }
      if (idleHandle !== null && "cancelIdleCallback" in window) {
        window.cancelIdleCallback(idleHandle);
        idleHandle = null;
      }
    };
    clearDeferredAuthRef.current = clearDeferredAuth;

    const applySessionFromAuthClient = (nextSession: Session | null) => {
      if (!mountedRef.current) return;
      if (!nextSession) {
        invalidateSessionState();
        return;
      }
      const nextUserId = nextSession.user.id;
      const prevUserId = activeUserIdRef.current;
      const cookieState = getSupabaseSessionCookieState();
      const switchedAccount =
        !cookieSignedInRef.current ||
        Boolean(prevUserId && prevUserId !== nextUserId);

      activeUserIdRef.current = nextUserId;
      lastCookieSigRef.current = cookieState.signature;
      cookieSignedInRef.current = true;

      if (switchedAccount) {
        advanceAuthSessionGeneration();
        authEpochRef.current += 1;
        profileAbortRef.current?.abort();
        profileAbortRef.current = null;
        inFlightProfileRef.current = null;
        initialPrewarmedRef.current = true;
        clearDashboardDataPrefetch();
        localStorage.removeItem("expenser-user-profile");
        setSession(nextSession);
        setCookieSignedIn(true);
        setProfile(null);
        setError(null);
        setAuthLoaded(true);
        setSessionEpoch((prev) => prev + 1);
        void fetchProfileNow();
      } else {
        setSession(nextSession);
        setCookieSignedIn(true);
        setAuthLoaded(true);
      }
    };

    const ensureSupabaseAuth = () => {
      clearDeferredAuth();
      if (loadingClient) {
        return;
      }
      loadingClient = true;
      void import("@/lib/supabase/client")
        .then(({ createClient }) => {
          if (!mountedRef.current) {
            return;
          }
          const supabase = createClient();
          void supabase.auth.getSession().then(({ data }) => {
            applySessionFromAuthClient(data.session);
          });

          if (!authSubscriptionRef.current) {
            const {
              data: { subscription },
            } = supabase.auth.onAuthStateChange((_event, nextSession) => {
              applySessionFromAuthClient(nextSession);
            });
            authSubscriptionRef.current = () => subscription.unsubscribe();
          }
        })
        .catch((err) => {
          console.error("[UserContext] Error loading auth client:", err);
          if (mountedRef.current) {
            setAuthLoaded(true);
          }
        })
        .finally(() => {
          loadingClient = false;
        });
    };
    ensureSupabaseAuthRef.current = ensureSupabaseAuth;

    const scheduleSupabaseAuth = () => {
      if (idleHandle !== null || idleTimer !== null || authSubscriptionRef.current) {
        return;
      }
      const enqueue = () => {
        if (!mountedRef.current || authSubscriptionRef.current) {
          return;
        }
        if (typeof window.requestIdleCallback === "function") {
          idleHandle = window.requestIdleCallback(() => {
            idleHandle = null;
            ensureSupabaseAuth();
          }, { timeout: 2500 });
        } else {
          idleTimer = globalThis.setTimeout(() => {
            idleTimer = null;
            ensureSupabaseAuth();
          }, 1500) as unknown as number;
        }
      };

      if (document.readyState === "complete") {
        idleTimer = globalThis.setTimeout(() => {
          idleTimer = null;
          enqueue();
        }, 1000) as unknown as number;
      } else {
        const onLoad = () => {
          pendingLoadListener = null;
          idleTimer = globalThis.setTimeout(() => {
            idleTimer = null;
            enqueue();
          }, 1000) as unknown as number;
        };
        pendingLoadListener = onLoad;
        window.addEventListener("load", onLoad, { once: true });
      }
    };

    const syncFromCookie = (immediate = false) => {
      const cookieState = getSupabaseSessionCookieState();
      if (!cookieState.present) {
        if (cookieSignedInRef.current || activeUserIdRef.current !== null || sessionUserIdRef.current) {
          invalidateSessionState();
        } else {
          clearDeferredAuth();
          clearDashboardDataPrefetch();
          setSession(null);
          setCookieSignedIn(false);
          setProfile(null);
          setAuthLoaded(true);
          setLoading(false);
        }
        return;
      }

      const prevUserId = activeUserIdRef.current;
      const userChanged = Boolean(prevUserId && cookieState.userId && prevUserId !== cookieState.userId);
      const signedInTransition = !cookieSignedInRef.current && initialPrewarmedRef.current === false && prevUserId === null;

      if (userChanged) {
        advanceAuthSessionGeneration();
        authEpochRef.current += 1;
        profileAbortRef.current?.abort();
        profileAbortRef.current = null;
        inFlightProfileRef.current = null;
        initialPrewarmedRef.current = false;
        clearDashboardDataPrefetch();
        localStorage.removeItem("expenser-user-profile");
        setSession(null);
        setProfile(null);
        setError(null);
        setSessionEpoch((prev) => prev + 1);
      }

      activeUserIdRef.current = cookieState.userId ?? (userChanged ? null : prevUserId);
      lastCookieSigRef.current = cookieState.signature;
      cookieSignedInRef.current = true;
      setCookieSignedIn(true);
      setAuthLoaded(true);

      if (!initialPrewarmedRef.current || userChanged || signedInTransition) {
        initialPrewarmedRef.current = true;
        // Start profile and active dashboard route data immediately without
        // waiting for a second React commit cycle to mount the page.
        void fetchProfileNow();
        prewarmDashboardRouteData(window.location.pathname);
      }
      if (immediate) {
        ensureSupabaseAuth();
      } else {
        scheduleSupabaseAuth();
      }
    };

    const reconcileCookieSession = () => {
      const cookieState = getSupabaseSessionCookieState();
      if (!cookieState.present) {
        if (cookieSignedInRef.current || activeUserIdRef.current !== null || sessionUserIdRef.current) {
          invalidateSessionState();
        }
        return;
      }

      const userChanged = Boolean(
        cookieState.userId &&
        activeUserIdRef.current &&
        cookieState.userId !== activeUserIdRef.current
      );
      const opaqueSignatureChanged =
        !cookieState.userId && cookieState.signature !== lastCookieSigRef.current;

      if (!cookieSignedInRef.current || userChanged || opaqueSignatureChanged) {
        advanceAuthSessionGeneration();
        authEpochRef.current += 1;
        profileAbortRef.current?.abort();
        profileAbortRef.current = null;
        inFlightProfileRef.current = null;
        initialPrewarmedRef.current = false;
        clearDashboardDataPrefetch();
        localStorage.removeItem("expenser-user-profile");
        setSession(null);
        setProfile(null);
        setError(null);
        setSessionEpoch((prev) => prev + 1);
        syncFromCookie(true);
      } else {
        lastCookieSigRef.current = cookieState.signature;
      }
    };

    const onAuthChanged = () => {
      advanceAuthSessionGeneration();
      authEpochRef.current += 1;
      profileAbortRef.current?.abort();
      profileAbortRef.current = null;
      inFlightProfileRef.current = null;
      initialPrewarmedRef.current = false;
      clearDashboardDataPrefetch();
      const cookieState = getSupabaseSessionCookieState();
      if (cookieState.present) {
        setSessionEpoch((prev) => prev + 1);
      }
      syncFromCookie(true);
    };

    const onAuthUnauthorized = (event: Event) => {
      const generation = (
        event as CustomEvent<{ generation?: AuthSessionGeneration }>
      ).detail
        ?.generation;
      if (generation && isAuthSessionGenerationCurrent(generation)) {
        invalidateSessionState();
      }
    };

    const onVisibilityChange = () => {
      if (document.visibilityState === "visible") {
        reconcileCookieSession();
      }
    };

    const onStorage = (event: StorageEvent) => {
      if (event.key === null || event.key === "expenser-user-profile") {
        reconcileCookieSession();
      }
    };

    syncFromCookie(false);
    window.addEventListener(AUTH_CHANGE_EVENT, onAuthChanged);
    window.addEventListener(AUTH_UNAUTHORIZED_EVENT, onAuthUnauthorized);
    window.addEventListener("focus", reconcileCookieSession);
    window.addEventListener("storage", onStorage);
    document.addEventListener("visibilitychange", onVisibilityChange);

    return () => {
      mountedRef.current = false;
      authEpochRef.current += 1;
      profileAbortRef.current?.abort();
      profileAbortRef.current = null;
      clearDeferredAuth();
      clearDeferredAuthRef.current = null;
      ensureSupabaseAuthRef.current = null;
      window.removeEventListener(AUTH_CHANGE_EVENT, onAuthChanged);
      window.removeEventListener(AUTH_UNAUTHORIZED_EVENT, onAuthUnauthorized);
      window.removeEventListener("focus", reconcileCookieSession);
      window.removeEventListener("storage", onStorage);
      document.removeEventListener("visibilitychange", onVisibilityChange);
      authSubscriptionRef.current?.();
      authSubscriptionRef.current = null;
    };
  }, [fetchProfileNow, invalidateSessionState]);

  useEffect(() => {
    const wasSignedIn = lastAuthSessionRef.current;
    lastAuthSessionRef.current = authLoaded && isSignedIn;
    if (!authLoaded) return;
    if (!isSignedIn) {
      setProfile(null);
      setLoading(false);
      return;
    }
    if (!wasSignedIn && initialPrewarmedRef.current) {
      return;
    }
    void fetchProfile();
  }, [authLoaded, isSignedIn, fetchProfile]);

  const value = useMemo<UserContextType>(
    () => ({
      profile,
      loading,
      authLoaded,
      isSignedIn,
      session,
      sessionEpoch,
      error,
      refreshProfile: fetchProfile,
      updateProfile,
    }),
    [profile, loading, authLoaded, isSignedIn, session, sessionEpoch, error, fetchProfile, updateProfile]
  );

  return (
    <UserContext.Provider value={value}>
      {children}
    </UserContext.Provider>
  );
}

export function useUserContext() {
  const context = useContext(UserContext);
  if (!context) {
    return {
      profile: null,
      loading: true,
      authLoaded: false,
      isSignedIn: false,
      session: null,
      sessionEpoch: 0,
      error: null,
      refreshProfile: async () => {},
      updateProfile: async () => {},
    } as UserContextType;
  }
  return context;
}
