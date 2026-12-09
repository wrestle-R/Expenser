interface TransactionReadOptions {
  limit?: number;
  range?: { from: string; before: string };
  signal?: AbortSignal;
}

export function fetchTransactionPage<T>(options?: TransactionReadOptions & { cursor?: string | null }, fetcher?: typeof fetch): Promise<{ transactions: T[]; nextCursor: string | null }>;
export function fetchTransactionHistory<T>(fetcher?: typeof fetch, options?: TransactionReadOptions): Promise<{ transactions: T[] }>;
export function fetchRecentTransactions<T>(limit: number, fetcher?: typeof fetch): Promise<T[]>;
