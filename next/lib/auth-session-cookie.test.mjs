import test from "node:test";
import assert from "node:assert/strict";
import { clearSupabaseSessionCookies, getSupabaseSessionCookieState } from "./auth-session-cookie.js";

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

test("clearSupabaseSessionCookies expires all sb auth token cookies in document", () => {
  const writes = [];
  globalThis.document = {
    get cookie() {
      return "theme=dark; sb-127-auth-token.0=abc; sb-127-auth-token.1=def";
    },
    set cookie(val) {
      writes.push(val);
    },
  };
  try {
    clearSupabaseSessionCookies();
    assert.deepEqual(writes, [
      "sb-127-auth-token.0=; path=/; max-age=0",
      "sb-127-auth-token.1=; path=/; max-age=0",
    ]);
  } finally {
    delete globalThis.document;
  }
});
