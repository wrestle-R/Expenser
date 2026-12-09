export function fetchTransactionHistory<T>(fetcher?: typeof fetch): Promise<{ transactions: T[] }>;
export function fetchRecentTransactions<T>(limit: number, fetcher?: typeof fetch): Promise<T[]>;
