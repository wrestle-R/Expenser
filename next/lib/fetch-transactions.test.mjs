import test from 'node:test';
import assert from 'node:assert/strict';
import { fetchRecentTransactions, fetchTransactionHistory } from './fetch-transactions.js';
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
