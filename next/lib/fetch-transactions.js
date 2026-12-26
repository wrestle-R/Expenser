import { notifyAuthUnauthorized } from './auth-session-cookie.js';

export async function fetchTransactionPage({ limit = 250, cursor, range, signal, includeExchange } = {}, fetcher = fetch) {
  const params = new URLSearchParams({ limit: String(limit) });
  if (cursor) params.set('cursor', cursor);
  if (includeExchange) params.set('include', 'exchange');
  if (range) {
    params.set('from', range.from);
    params.set('before', range.before);
  }
  const timeout = AbortSignal.timeout(10000);
  const response = await fetcher(`/api/transactions?${params}`, {
    signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
  });
  if (response.status === 401) {
    notifyAuthUnauthorized();
  }
  const data = await response.json().catch(() => null);
  if (!response.ok) {
    const err = new Error(data?.error || 'Could not load transactions');
    err.status = response.status;
    throw err;
  }
  if (!Array.isArray(data?.transactions)) throw new Error('Invalid transaction history response');
  return { transactions: data.transactions, nextCursor: data.nextCursor ?? null, linkedExpenses: data.linkedExpenses ?? [] };
}

export async function fetchRecentTransactions(limit, fetcher = fetch) {
  return (await fetchTransactionPage({ limit }, fetcher)).transactions;
}

export async function fetchTransactionHistory(fetcher = fetch, options = {}) {
  const rows = new Map();
  const cursors = new Set();
  let cursor = null;
  do {
    const page = await fetchTransactionPage({ ...options, cursor }, fetcher);
    for (const row of page.transactions) rows.set(row._id, row);
    cursor = page.nextCursor;
    if (cursor && cursors.has(cursor)) throw new Error('The server repeated a history page. Please retry.');
    if (cursor) cursors.add(cursor);
  } while (cursor);
  return { transactions: [...rows.values()] };
}
