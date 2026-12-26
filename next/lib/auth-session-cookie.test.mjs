import test from "node:test";
import assert from "node:assert/strict";
import {
  advanceAuthSessionGeneration,
  clearSupabaseSessionCookies,
  getAuthSessionGeneration,
  getSupabaseSessionCookieState,
  isAuthSessionGenerationCurrent,
  notifyAuthUnauthorized,
} from "./auth-session-cookie.js";

process.env.NEXT_PUBLIC_SUPABASE_URL ??= "http://127.0.0.1:54321";

function encodeCookie(payload) {
  return `base64-${Buffer.from(JSON.stringify(payload)).toString("base64url")}`;
}

test("getSupabaseSessionCookieState detects missing, single, and chunked cookies", () => {
  assert.deepEqual(getSupabaseSessionCookieState(""), {
    present: false,
    signature: null,
    userId: null,
  });

  const valA = encodeCookie({ access_token: "a", user: { id: "user-a" } });
  const stateA = getSupabaseSessionCookieState(`foo=bar; sb-127-auth-token=${valA}`);
  assert.equal(stateA.present, true);
  assert.equal(stateA.userId, "user-a");
  assert.ok(stateA.signature?.includes("sb-127-auth-token="));

  const valB = encodeCookie({ access_token: "b", user: { id: "user-b" } });
  const mid = Math.floor(valB.length / 2);
  const chunked = `sb-127-auth-token.1=${valB.slice(mid)}; sb-127-auth-token.0=${valB.slice(0, mid)}`;
  const stateB = getSupabaseSessionCookieState(chunked);
  assert.equal(stateB.present, true);
  assert.equal(stateB.userId, "user-b");
  assert.notEqual(stateA.signature, stateB.signature);
});

test("mutating one session snapshot cannot change later reads of the same cookie", () => {
  const value = encodeCookie({ user: { id: "original" } });
  const cookie = `sb-127-auth-token=${value}`;
  const expected = { present: true, signature: cookie, userId: "original" };
  for (let i = 0; i < 2; i++) {
    const snapshot = getSupabaseSessionCookieState(cookie);
    assert.deepEqual(snapshot, expected);
    snapshot.userId = "different";
    snapshot.signature = null;
    snapshot.present = false;
  }
  assert.deepEqual(getSupabaseSessionCookieState(cookie), expected);
});

test("getSupabaseSessionCookieState ignores cookies from other Supabase projects", () => {
  const previousUrl = process.env.NEXT_PUBLIC_SUPABASE_URL;
  process.env.NEXT_PUBLIC_SUPABASE_URL = "https://configured-project.supabase.co";
  try {
    const ownValue = encodeCookie({ access_token: "own", user: { id: "user-a" } });
    const otherValue = encodeCookie({ access_token: "other", user: { id: "user-b" } });
    const split = Math.floor(otherValue.length / 2);
    const mixedCookies = [
      `sb-configured-project-auth-token=${ownValue}`,
      `sb-another-project-auth-token.0=${otherValue.slice(0, split)}`,
      `sb-another-project-auth-token.1=${otherValue.slice(split)}`,
    ].join("; ");

    assert.deepEqual(getSupabaseSessionCookieState(mixedCookies), {
      present: true,
      signature: `sb-configured-project-auth-token=${ownValue}`,
      userId: "user-a",
    });
  } finally {
    if (previousUrl === undefined) delete process.env.NEXT_PUBLIC_SUPABASE_URL;
    else process.env.NEXT_PUBLIC_SUPABASE_URL = previousUrl;
  }
});

test("missing Supabase config does not identify or clear session cookies", () => {
  const previousUrl = process.env.NEXT_PUBLIC_SUPABASE_URL;
  delete process.env.NEXT_PUBLIC_SUPABASE_URL;
  const writes = [];
  globalThis.document = {
    get cookie() {
      return "sb-configured-project-auth-token=synthetic-session";
    },
    set cookie(value) {
      writes.push(value);
    },
  };
  try {
    assert.deepEqual(
      getSupabaseSessionCookieState("sb-configured-project-auth-token=synthetic-session"),
      { present: false, signature: null, userId: null }
    );
    clearSupabaseSessionCookies();
    assert.deepEqual(writes, []);
  } finally {
    delete globalThis.document;
    if (previousUrl === undefined) delete process.env.NEXT_PUBLIC_SUPABASE_URL;
    else process.env.NEXT_PUBLIC_SUPABASE_URL = previousUrl;
  }
});

test("clearSupabaseSessionCookies expires only the configured project's cookie chunks", () => {
  const previousUrl = process.env.NEXT_PUBLIC_SUPABASE_URL;
  process.env.NEXT_PUBLIC_SUPABASE_URL = "https://configured-project.supabase.co";
  const writes = [];
  globalThis.document = {
    get cookie() {
      return [
        "theme=dark",
        "sb-configured-project-auth-token.0=abc",
        "sb-configured-project-auth-token.1=def",
        "sb-another-project-auth-token.0=ghi",
        "sb-another-project-auth-token.1=jkl",
      ].join("; ");
    },
    set cookie(val) {
      writes.push(val);
    },
  };
  try {
    clearSupabaseSessionCookies();
    assert.deepEqual(writes, [
      "sb-configured-project-auth-token.0=; path=/; max-age=0",
      "sb-configured-project-auth-token.1=; path=/; max-age=0",
    ]);
  } finally {
    delete globalThis.document;
    if (previousUrl === undefined) delete process.env.NEXT_PUBLIC_SUPABASE_URL;
    else process.env.NEXT_PUBLIC_SUPABASE_URL = previousUrl;
  }
});

test("request session generations reject stale sessions and token refresh responses", () => {
  const previousCookie = globalThis.document;
  let cookie = `sb-127-auth-token=${encodeCookie({ access_token: "a", user: { id: "user-a" } })}`;
  globalThis.document = {
    get cookie() {
      return cookie;
    },
  };
  try {
    const userAGeneration = getAuthSessionGeneration();
    cookie = `sb-127-auth-token=${encodeCookie({ access_token: "b", user: { id: "user-b" } })}`;
    assert.equal(isAuthSessionGenerationCurrent(userAGeneration), false);

    const userBGeneration = getAuthSessionGeneration();
    cookie = `sb-127-auth-token=${encodeCookie({ access_token: "b-refreshed", user: { id: "user-b" } })}`;
    assert.equal(isAuthSessionGenerationCurrent(userBGeneration), true);

    const refreshedGeneration = getAuthSessionGeneration();
    assert.equal(notifyAuthUnauthorized(userBGeneration), false);
    advanceAuthSessionGeneration();
    assert.equal(isAuthSessionGenerationCurrent(refreshedGeneration), false);
  } finally {
    if (previousCookie === undefined) delete globalThis.document;
    else globalThis.document = previousCookie;
  }
});

test("notifyAuthUnauthorized dispatches only for the initiating active generation", () => {
  const previousCookie = globalThis.document;
  const previousWindow = globalThis.window;
  let cookie = `sb-127-auth-token=${encodeCookie({ access_token: "a", user: { id: "user-a" } })}`;
  const events = [];
  globalThis.document = { get cookie() { return cookie; } };
  globalThis.window = { dispatchEvent(event) { events.push(event); } };
  try {
    const userAGeneration = getAuthSessionGeneration();
    cookie = `sb-127-auth-token=${encodeCookie({ access_token: "b", user: { id: "user-b" } })}`;
    assert.equal(notifyAuthUnauthorized(userAGeneration), false);
    assert.equal(events.length, 0);

    const userBGeneration = getAuthSessionGeneration();
    assert.equal(notifyAuthUnauthorized(userBGeneration), true);
    assert.equal(events.length, 1);
    assert.deepEqual(events[0].detail, {
      generationId: userBGeneration.id,
    });
    const eventPayload = JSON.stringify(events[0].detail);
    assert.equal(eventPayload.includes(userBGeneration.signature), false);
    assert.equal(eventPayload.includes(userBGeneration.userId), false);
  } finally {
    if (previousCookie === undefined) delete globalThis.document;
    else globalThis.document = previousCookie;
    if (previousWindow === undefined) delete globalThis.window;
    else globalThis.window = previousWindow;
  }
});
