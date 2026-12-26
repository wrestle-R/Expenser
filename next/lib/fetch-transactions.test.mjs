import test from 'node:test';
import assert from 'node:assert/strict';
import { fetchRecentTransactions, fetchTransactionHistory, fetchTransactionPage } from './fetch-transactions.js';
import { getAuthSessionGeneration } from './auth-session-cookie.js';

process.env.NEXT_PUBLIC_SUPABASE_URL ??= 'http://127.0.0.1:54321';

function authCookie(token, userId) {
  return `sb-127-auth-token=base64-${Buffer.from(JSON.stringify({
    access_token: token,
    user: { id: userId },
  })).toString('base64url')}`;
}

test('web history assembles complete pages and rejects a failed partial download', async () => {
  let count = 0;
  const result = await fetchTransactionHistory(async () => ({ ok: true, json: async () => ++count === 1 ? { transactions: [{ _id: 'one' }], nextCursor: 'next' } : { transactions: [{ _id: 'two' }], nextCursor: null } }));
  assert.equal(result.transactions.length, 2);
  count = 0;
  await assert.rejects(fetchTransactionHistory(async () => ({ ok: ++count === 1, json: async () => count === 1 ? { transactions: [{ _id: 'partial' }], nextCursor: 'next' } : { error: 'Unavailable' } })), /Unavailable/);
});

test('the recent list requests only its page even when more history is available', async () => {
  const paths = [];
  const rows = await fetchRecentTransactions(5, async (path) => {
    paths.push(path);
    return { ok: true, json: async () => ({ transactions: [{ _id: 'recent' }], nextCursor: 'older' }) };
  });
  assert.deepEqual(paths, ['/api/transactions?limit=5']);
  assert.deepEqual(rows, [{ _id: 'recent' }]);
});

test('fetchTransactionPage attaches HTTP status on 401 errors', async () => {
  await assert.rejects(
    fetchTransactionPage({ limit: 5 }, async () => ({
      ok: false,
      status: 401,
      json: async () => ({ error: 'Unauthorized' }),
    })),
    (err) => err instanceof Error && err.message === 'Unauthorized' && err.status === 401
  );
});

test('a delayed transaction 401 from an earlier session is ignored', async () => {
  const previousDocument = globalThis.document;
  const previousWindow = globalThis.window;
  let cookie = authCookie('a-token', 'user-a');
  const events = [];
  globalThis.document = { get cookie() { return cookie; } };
  globalThis.window = { dispatchEvent(event) { events.push(event); } };
  let release;
  try {
    const response = fetchTransactionPage({ limit: 5 }, () =>
      new Promise((resolve) => {
        release = () => resolve({
          ok: false,
          status: 401,
          json: async () => ({ error: 'Unauthorized' }),
        });
      })
    );
    const userAGeneration = getAuthSessionGeneration();
    cookie = authCookie('b-token', 'user-b');
    release();
    await assert.rejects(response, { name: 'AbortError' });
    assert.deepEqual(events, []);
    assert.notEqual(getAuthSessionGeneration().id, userAGeneration.id);
  } finally {
    if (previousDocument === undefined) delete globalThis.document;
    else globalThis.document = previousDocument;
    if (previousWindow === undefined) delete globalThis.window;
    else globalThis.window = previousWindow;
  }
});

test('transaction history does not start later pages under a switched session', async () => {
  const previousDocument = globalThis.document;
  let cookie = authCookie('a-token', 'user-a');
  globalThis.document = { get cookie() { return cookie; } };
  let calls = 0;
  try {
    await assert.rejects(
      fetchTransactionHistory(async () => {
        calls += 1;
        cookie = authCookie('b-token', 'user-b');
        return {
          ok: true,
          status: 200,
          json: async () => ({
            transactions: [{ _id: 'a-row' }],
            nextCursor: 'next',
          }),
        };
      }),
      { name: 'AbortError' }
    );
    assert.equal(calls, 1);
  } finally {
    if (previousDocument === undefined) delete globalThis.document;
    else globalThis.document = previousDocument;
  }
});

test('a 401 for a refreshed token retries once without signing out the user', async () => {
  const previousDocument = globalThis.document;
  const previousWindow = globalThis.window;
  let cookie = authCookie('b-token', 'user-b');
  const events = [];
  let calls = 0;
  globalThis.document = { get cookie() { return cookie; } };
  globalThis.window = { dispatchEvent(event) { events.push(event); } };
  try {
    const page = await fetchTransactionPage({ limit: 5 }, async () => {
      calls += 1;
      if (calls === 1) {
        cookie = authCookie('b-refreshed', 'user-b');
        return {
          ok: false,
          status: 401,
          json: async () => ({ error: 'Expired token' }),
        };
      }
      return {
        ok: true,
        status: 200,
        json: async () => ({ transactions: [{ _id: 'b-row' }] }),
      };
    });
    assert.equal(calls, 2);
    assert.equal(page.transactions[0]._id, 'b-row');
    assert.deepEqual(events, []);
  } finally {
    if (previousDocument === undefined) delete globalThis.document;
    else globalThis.document = previousDocument;
    if (previousWindow === undefined) delete globalThis.window;
    else globalThis.window = previousWindow;
  }
});
