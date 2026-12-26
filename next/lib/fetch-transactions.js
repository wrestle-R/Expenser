import {
  getAuthSessionGeneration,
  isAuthSessionGenerationCurrent,
  notifyAuthUnauthorized,
} from './auth-session-cookie.js';

function sessionChangedError() {
  const error = new Error('The signed-in session changed while loading transactions');
  error.name = 'AbortError';
  return error;
}

export async function fetchTransactionPage({
  limit = 250,
  cursor,
  range,
  signal,
  includeExchange,
  authSessionGeneration = getAuthSessionGeneration(),
  retryOnCredentialRefresh = true,
} = {}, fetcher = fetch) {
  if (!isAuthSessionGenerationCurrent(authSessionGeneration)) {
    throw sessionChangedError();
  }
  const requestGeneration = getAuthSessionGeneration();
  if (requestGeneration.id !== authSessionGeneration.id) {
    throw sessionChangedError();
  }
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
    if (!notifyAuthUnauthorized(requestGeneration)) {
      const refreshedGeneration = getAuthSessionGeneration();
      if (
        retryOnCredentialRefresh &&
        isAuthSessionGenerationCurrent(authSessionGeneration) &&
        requestGeneration.signature !== refreshedGeneration.signature
      ) {
        return fetchTransactionPage(
          {
            limit,
            cursor,
            range,
            signal,
            includeExchange,
            authSessionGeneration: refreshedGeneration,
            retryOnCredentialRefresh: false,
          },
          fetcher
        );
      }
      throw sessionChangedError();
    }
  } else if (!isAuthSessionGenerationCurrent(authSessionGeneration)) {
    throw sessionChangedError();
  }
  const data = await response.json().catch(() => null);
  if (response.status !== 401 && !isAuthSessionGenerationCurrent(authSessionGeneration)) {
    throw sessionChangedError();
  }
  if (!response.ok) {
    const err = new Error(data?.error || 'Could not load transactions');
    err.status = response.status;
    if (response.status === 401) err.authUnauthorized = true;
    throw err;
  }
  if (!Array.isArray(data?.transactions)) throw new Error('Invalid transaction history response');
  return { transactions: data.transactions, nextCursor: data.nextCursor ?? null, linkedExpenses: data.linkedExpenses ?? [] };
}

export async function fetchRecentTransactions(
  limit,
  fetcher = fetch,
  authSessionGeneration = getAuthSessionGeneration()
) {
  return (
    await fetchTransactionPage({ limit, authSessionGeneration }, fetcher)
  ).transactions;
}

export async function fetchTransactionHistory(fetcher = fetch, options = {}) {
  const authSessionGeneration =
    options.authSessionGeneration ?? getAuthSessionGeneration();
  const rows = new Map();
  const cursors = new Set();
  let cursor = null;
  do {
    const page = await fetchTransactionPage(
      { ...options, cursor, authSessionGeneration },
      fetcher
    );
    for (const row of page.transactions) rows.set(row._id, row);
    cursor = page.nextCursor;
    if (cursor && cursors.has(cursor)) throw new Error('The server repeated a history page. Please retry.');
    if (cursor) cursors.add(cursor);
  } while (cursor);
  return { transactions: [...rows.values()] };
}
