import type { AuthSessionGeneration } from "./auth-session-cookie.js";

interface TransactionReadOptions {
  limit?: number;
  range?: { from: string; before: string };
  signal?: AbortSignal;
  authSessionGeneration?: AuthSessionGeneration;
}

export function fetchTransactionPage<T>(options?: TransactionReadOptions & { cursor?: string | null; includeExchange?: boolean }, fetcher?: typeof fetch): Promise<{ transactions: T[]; nextCursor: string | null; linkedExpenses: T[] }>;
export function fetchTransactionHistory<T>(fetcher?: typeof fetch, options?: TransactionReadOptions): Promise<{ transactions: T[] }>;
export function fetchRecentTransactions<T>(limit: number, fetcher?: typeof fetch, authSessionGeneration?: AuthSessionGeneration): Promise<T[]>;
