export const AUTH_UNAUTHORIZED_EVENT = "expenser-auth-unauthorized";

const SUPABASE_AUTH_COOKIE_ENTRY =
  /(?:^|;\s*)(sb-[^=;]*-auth-token(?:\.\d+)?)=([^;]*)/g;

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

export function getSupabaseSessionCookieState(
  cookieString = typeof document !== "undefined" ? document.cookie : ""
) {
  if (typeof cookieString !== "string" || !cookieString) {
    return { present: false, signature: null, userId: null };
  }

  const parts = [];
  SUPABASE_AUTH_COOKIE_ENTRY.lastIndex = 0;
  let match;
  while ((match = SUPABASE_AUTH_COOKIE_ENTRY.exec(cookieString)) !== null) {
    parts.push({ name: match[1], value: match[2] });
  }

  if (parts.length === 0) {
    return { present: false, signature: null, userId: null };
  }

  parts.sort((a, b) => a.name.localeCompare(b.name, undefined, { numeric: true }));
  const signature = parts.map((part) => `${part.name}=${part.value}`).join(";");
  const combinedValue = parts.map((part) => part.value).join("");
  const userId = tryExtractSessionUserId(combinedValue);

  return { present: true, signature, userId };
}

export function clearSupabaseSessionCookies() {
  if (typeof document === "undefined" || typeof document.cookie !== "string") {
    return;
  }
  const names = new Set();
  SUPABASE_AUTH_COOKIE_ENTRY.lastIndex = 0;
  let match;
  while ((match = SUPABASE_AUTH_COOKIE_ENTRY.exec(document.cookie)) !== null) {
    names.add(match[1]);
  }
  for (const name of names) {
    document.cookie = `${name}=; path=/; max-age=0`;
  }
}

export function notifyAuthUnauthorized() {
  if (typeof window !== "undefined") {
    window.dispatchEvent(new Event(AUTH_UNAUTHORIZED_EVENT));
  }
}
