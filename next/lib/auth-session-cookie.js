export const AUTH_UNAUTHORIZED_EVENT = "expenser-auth-unauthorized";

let observedCookieSignature;
let observedUserId;
let sessionGeneration = 0;
let hasObservedCookieSignature = false;

function getSupabaseAuthCookieName() {
  if (typeof process === "undefined") return null;
  const supabaseUrl = process.env.NEXT_PUBLIC_SUPABASE_URL;
  if (!supabaseUrl) return null;

  try {
    const projectRef = new URL(supabaseUrl).hostname.split(".")[0];
    return projectRef ? `sb-${projectRef}-auth-token` : null;
  } catch {
    return null;
  }
}

function getAuthCookieEntries(cookieString) {
  const cookieName = getSupabaseAuthCookieName();
  if (!cookieName || typeof cookieString !== "string" || !cookieString) {
    return [];
  }

  const escapedName = cookieName.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const entryPattern = new RegExp(
    `(?:^|;\\s*)(${escapedName}(?:\\.\\d+)?)=([^;]*)`,
    "g"
  );
  const entries = [];
  let match;
  while ((match = entryPattern.exec(cookieString)) !== null) {
    entries.push({ name: match[1], value: match[2] });
  }
  return entries;
}

function decodeBase64Url(input) {
  if (typeof atob === "function") {
    const padded = input.replace(/-/g, "+").replace(/_/g, "/");
    const padLen = (4 - (padded.length % 4)) % 4;
    const base64 = padded + "=".repeat(padLen);
    const binary = atob(base64);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i += 1) {
      bytes[i] = binary.charCodeAt(i);
    }
    return new TextDecoder().decode(bytes);
  }
  return Buffer.from(input, "base64url").toString("utf8");
}

function tryExtractSessionUserId(rawCookieValue) {
  if (!rawCookieValue) return null;
  try {
    let decoded = decodeURIComponent(rawCookieValue);
    if (decoded.startsWith("base64-")) {
      decoded = decodeBase64Url(decoded.slice(7));
    }
    const parsed = JSON.parse(decoded);
    return typeof parsed?.user?.id === "string" && parsed.user.id
      ? parsed.user.id
      : null;
  } catch {
    return null;
  }
}

let cachedCookieName = null;
let cachedCookieString = null;
let cachedCookieState = null;

export function getSupabaseSessionCookieState(
  cookieString = typeof document !== "undefined" ? document.cookie : ""
) {
  const cookieName = getSupabaseAuthCookieName();
  if (
    typeof cookieString === "string" &&
    cookieString === cachedCookieString &&
    cookieName === cachedCookieName &&
    cachedCookieState !== null
  ) {
    return cachedCookieState;
  }
  const parts = getAuthCookieEntries(cookieString);
  let state;
  if (parts.length === 0) {
    state = { present: false, signature: null, userId: null };
  } else {
    parts.sort((a, b) => a.name.localeCompare(b.name, undefined, { numeric: true }));
    const signature = parts.map((part) => `${part.name}=${part.value}`).join(";");
    const combinedValue = parts.map((part) => part.value).join("");
    const userId = tryExtractSessionUserId(combinedValue);
    state = { present: true, signature, userId };
  }
  if (typeof cookieString === "string") {
    cachedCookieName = cookieName;
    cachedCookieString = cookieString;
    cachedCookieState = state;
  }
  return state;
}

function observeCookieState(state) {
  if (typeof document === "undefined") {
    return { id: 0, signature: null, userId: null };
  }
  if (!hasObservedCookieSignature) {
    sessionGeneration += 1;
  } else if (observedCookieSignature !== state.signature) {
    if (
      !state.userId ||
      !observedUserId ||
      observedUserId !== state.userId
    ) {
      sessionGeneration += 1;
    }
  }
  observedCookieSignature = state.signature;
  observedUserId = state.userId;
  hasObservedCookieSignature = true;
  return {
    id: sessionGeneration,
    signature: state.signature,
    userId: state.userId,
  };
}

export function getAuthSessionGeneration() {
  return observeCookieState(getSupabaseSessionCookieState());
}

export function isAuthSessionGenerationCurrent(generation) {
  return (
    typeof generation?.id === "number" &&
    generation.id === getAuthSessionGeneration().id
  );
}

export function advanceAuthSessionGeneration() {
  if (typeof document === "undefined") return 0;
  const state = getSupabaseSessionCookieState();
  observedCookieSignature = state.signature;
  observedUserId = state.userId;
  hasObservedCookieSignature = true;
  sessionGeneration += 1;
  return sessionGeneration;
}

export function clearSupabaseSessionCookies() {
  if (typeof document === "undefined" || typeof document.cookie !== "string") {
    return;
  }
  const names = new Set(
    getAuthCookieEntries(document.cookie).map((entry) => entry.name)
  );
  for (const name of names) {
    document.cookie = `${name}=; path=/; max-age=0`;
  }
}

export function notifyAuthUnauthorized(generation) {
  const current = getAuthSessionGeneration();
  if (
    !isAuthSessionGenerationCurrent(generation) ||
    generation.signature !== current.signature
  ) {
    return false;
  }
  if (typeof window !== "undefined") {
    window.dispatchEvent(
      new CustomEvent(AUTH_UNAUTHORIZED_EVENT, {
        detail: { generationId: current.id },
      })
    );
  }
  return true;
}
