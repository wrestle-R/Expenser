"use client";

import React, { createContext, useContext, useEffect, useMemo, useRef, useState, useCallback } from "react";
import type { Session } from "@supabase/supabase-js";
import { getSupabaseAnonKey, getSupabaseUrl } from "@/lib/supabase/config";
import { withDefaultPaymentMethod } from "@/lib/payment-methods.js";
import {
  clearDashboardDataPrefetch,
  prewarmDashboardRouteData,
} from "@/lib/dashboard-data-prefetch";

export const AUTH_CHANGE_EVENT = "expenser-auth-changed";

const SUPABASE_AUTH_COOKIE_PATTERN = /(?:^|;\s*)sb-[^=;]*-auth-token(?:\.\d+)?=/;

function hasSupabaseSessionCookie() {
  if (typeof document === "undefined") {
    return false;
  }
  return SUPABASE_AUTH_COOKIE_PATTERN.test(document.cookie);
}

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
  const authSubscriptionRef = useRef<(() => void) | null>(null);
  const sessionUserIdRef = useRef<string | undefined>(undefined);
  const inFlightProfileRef = useRef<Promise<void> | null>(null);
  const initialPrewarmedRef = useRef(false);
  const lastAuthSessionRef = useRef(false);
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

  const fetchProfileNow = useCallback(async () => {
    if (inFlightProfileRef.current) {
      return inFlightProfileRef.current;
    }

    const request = (async () => {
      try {
        setLoading(true);
        setError(null);

        const res = await fetch("/api/user/profile");
        if (res.ok) {
          const data = await res.json();
          const normalizedProfile = {
            ...data.profile,
            paymentMethods: withDefaultPaymentMethod(data.profile?.paymentMethods),
          };
          setProfile(normalizedProfile);
          localStorage.setItem("expenser-user-profile", JSON.stringify(normalizedProfile));
        } else if (res.status === 401) {
          setSession(null);
          setCookieSignedIn(false);
          setProfile(null);
          clearDashboardDataPrefetch();
          localStorage.removeItem("expenser-user-profile");
        } else if (res.status === 404) {
          setProfile(null);
        } else {
          throw new Error(await readErrorMessage(res));
        }
      } catch (err) {
        console.error("[UserContext] Error fetching profile:", err);
        const cached = localStorage.getItem("expenser-user-profile");
        if (cached) {
          try {
            const cachedProfile = JSON.parse(cached);
            if (!sessionUserIdRef.current || cachedProfile.userId === sessionUserIdRef.current) {
              setProfile({ ...cachedProfile, paymentMethods: withDefaultPaymentMethod(cachedProfile.paymentMethods) });
            }
          } catch { /* An unreadable saved profile cannot help this request. */ }
        }
        setError("Could not load your profile. Try again in a moment.");
      } finally {
        setLoading(false);
        inFlightProfileRef.current = null;
      }
    })();

    inFlightProfileRef.current = request;
    return request;
  }, [readErrorMessage]);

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
    try {
      const res = await fetch("/api/user/profile", {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(data),
      });

      if (res.ok) {
        const result = await res.json();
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
      setError("Failed to update profile");
      throw err;
    }
  }, [readErrorMessage]);

  useEffect(() => {
    if (!getSupabaseUrl() || !getSupabaseAnonKey()) {
      setAuthLoaded(true);
      setLoading(false);
      return;
    }

    let mounted = true;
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

    const ensureSupabaseAuth = () => {
      clearDeferredAuth();
      if (loadingClient) {
        return;
      }
      loadingClient = true;
      void import("@/lib/supabase/client")
        .then(({ createClient }) => {
          if (!mounted) {
            return;
          }
          const supabase = createClient();
          void supabase.auth.getSession().then(({ data }) => {
            if (!mounted) {
              return;
            }
            setSession(data.session);
            setCookieSignedIn(Boolean(data.session));
            setAuthLoaded(true);
            if (!data.session) {
              setProfile(null);
              setLoading(false);
              clearDashboardDataPrefetch();
              localStorage.removeItem("expenser-user-profile");
            }
          });

          if (!authSubscriptionRef.current) {
            const {
              data: { subscription },
            } = supabase.auth.onAuthStateChange((_event, nextSession) => {
              if (!mounted) {
                return;
              }
              setSession(nextSession);
              setCookieSignedIn(Boolean(nextSession));
              setAuthLoaded(true);
              if (!nextSession) {
                setProfile(null);
                setLoading(false);
                clearDashboardDataPrefetch();
                localStorage.removeItem("expenser-user-profile");
              }
            });
            authSubscriptionRef.current = () => subscription.unsubscribe();
          }
        })
        .catch((err) => {
          console.error("[UserContext] Error loading auth client:", err);
          if (mounted) {
            setAuthLoaded(true);
          }
        })
        .finally(() => {
          loadingClient = false;
        });
    };

    const scheduleSupabaseAuth = () => {
      if (idleHandle !== null || idleTimer !== null || authSubscriptionRef.current) {
        return;
      }
      const enqueue = () => {
        if (!mounted || authSubscriptionRef.current) {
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
      if (!hasSupabaseSessionCookie()) {
        clearDeferredAuth();
        clearDashboardDataPrefetch();
        setSession(null);
        setCookieSignedIn(false);
        setProfile(null);
        setAuthLoaded(true);
        setLoading(false);
        return;
      }
      setCookieSignedIn(true);
      setAuthLoaded(true);
      if (!initialPrewarmedRef.current) {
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

    const onAuthChanged = () => {
      initialPrewarmedRef.current = false;
      clearDashboardDataPrefetch();
      syncFromCookie(true);
    };

    syncFromCookie(false);
    window.addEventListener(AUTH_CHANGE_EVENT, onAuthChanged);

    return () => {
      mounted = false;
      clearDeferredAuth();
      window.removeEventListener(AUTH_CHANGE_EVENT, onAuthChanged);
      authSubscriptionRef.current?.();
      authSubscriptionRef.current = null;
    };
  }, [fetchProfileNow]);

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
      error,
      refreshProfile: fetchProfile,
      updateProfile,
    }),
    [profile, loading, authLoaded, isSignedIn, session, error, fetchProfile, updateProfile]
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
      error: null,
      refreshProfile: async () => {},
      updateProfile: async () => {},
    } as UserContextType;
  }
  return context;
}
