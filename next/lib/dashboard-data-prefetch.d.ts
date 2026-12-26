export function clearDashboardDataPrefetch(): void;
export function clearOtherRoutePrefetches(activePathname: string): void;
export function consumePrefetched<T>(key: string, now?: () => number): Promise<T> | null;
export function peekPrefetched<T>(
  key: string,
  now?: () => number
): { promise: Promise<T>; value: T } | null;
export function prewarmDashboardRouteData(
  rawHref: string,
  fetcher?: typeof fetch,
  origin?: string,
  now?: () => number
): void;
export function consumePrefetchedTransactionPage<T>(now?: () => number): Promise<{
  transactions: T[];
  nextCursor: string | null;
  linkedExpenses: T[];
}> | null;
export function peekPrefetchedTransactionPage<T>(now?: () => number): {
  promise: Promise<{ transactions: T[]; nextCursor: string | null; linkedExpenses: T[] }>;
  value: { transactions: T[]; nextCursor: string | null; linkedExpenses: T[] };
} | null;
export function consumePrefetchedAnalysisTransactions<T>(now?: () => number): Promise<{
  transactions: T[];
}> | null;
export function peekPrefetchedAnalysisTransactions<T>(now?: () => number): {
  promise: Promise<{ transactions: T[] }>;
  value: { transactions: T[] };
} | null;
export function consumePrefetchedAnalysisReconcile(now?: () => number): Promise<{
  history?: Array<{
    _id: string;
    expectedBalance: number;
    bankBalance: number;
    difference: number;
    status: "pending" | "applied" | "kept";
    createdAt: string;
  }>;
  stats?: {
    totalCount: number;
    pendingCount: number;
    appliedCount: number;
    keptCount: number;
    totalAbsoluteDifference: number;
    latestDifference: number;
    latestCreatedAt: string | null;
  } | null;
}> | null;
export function peekPrefetchedAnalysisReconcile(now?: () => number): {
  promise: Promise<{
    history?: Array<{
      _id: string;
      expectedBalance: number;
      bankBalance: number;
      difference: number;
      status: "pending" | "applied" | "kept";
      createdAt: string;
    }>;
    stats?: {
      totalCount: number;
      pendingCount: number;
      appliedCount: number;
      keptCount: number;
      totalAbsoluteDifference: number;
      latestDifference: number;
      latestCreatedAt: string | null;
    } | null;
  }>;
  value: {
    history?: Array<{
      _id: string;
      expectedBalance: number;
      bankBalance: number;
      difference: number;
      status: "pending" | "applied" | "kept";
      createdAt: string;
    }>;
    stats?: {
      totalCount: number;
      pendingCount: number;
      appliedCount: number;
      keptCount: number;
      totalAbsoluteDifference: number;
      latestDifference: number;
      latestCreatedAt: string | null;
    } | null;
  };
} | null;
export function consumePrefetchedRecentTransactions<T>(now?: () => number): Promise<T[]> | null;
