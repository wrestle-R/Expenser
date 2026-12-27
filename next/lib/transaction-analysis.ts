import { isIgnoredCategory } from "./transaction-category.js";

export interface ExchangeAwareTransaction {
  _id: string;
  type: "income" | "expense";
  amount: number;
  category: string;
  paymentMethod?: "bank" | "cash" | "splitwise";
  splitAmount?: number;
  exchangeExpenseId?: string;
  description?: string;
  date?: string;
}

export interface ExpenseOffsetSummary {
  expenseId: string;
  baseAmount: number;
  appliedExchangeAmount: number;
  remainingAmount: number;
}

export function isExchangeTransaction(
  transaction: Pick<ExchangeAwareTransaction, "type" | "category">
) {
  return transaction.type === "income" && transaction.category.toLowerCase() === "exchange";
}

export function getExpenseBaseAmount(
  transaction: Pick<ExchangeAwareTransaction, "type" | "amount" | "splitAmount">
) {
  if (transaction.type !== "expense") {
    return 0;
  }

  return Math.max(0, Number(transaction.amount) - Number(transaction.splitAmount ?? 0));
}

export function getExpenseOffsetSummary(
  transactions: ExchangeAwareTransaction[],
  expenseId: string,
  excludeExchangeId?: string
): ExpenseOffsetSummary | null {
  const expense = transactions.find(
    (transaction) => transaction._id === expenseId && transaction.type === "expense"
  );

  if (!expense) {
    return null;
  }

  const baseAmount = getExpenseBaseAmount(expense);
  const appliedExchangeAmount = transactions.reduce((sum, transaction) => {
    if (
      transaction._id === excludeExchangeId ||
      !isExchangeTransaction(transaction) ||
      transaction.exchangeExpenseId !== expenseId
    ) {
      return sum;
    }

    return sum + Number(transaction.amount);
  }, 0);

  return {
    expenseId,
    baseAmount,
    appliedExchangeAmount,
    remainingAmount: Math.max(0, baseAmount - appliedExchangeAmount),
  };
}

export function getOffsettableExpenses(
  transactions: ExchangeAwareTransaction[],
  { includeExpenseId, excludeExchangeId }: { includeExpenseId?: string; excludeExchangeId?: string } = {},
) {
  const exchangeByExpenseId = new Map<string, number>();
  for (const transaction of transactions) {
    if (transaction._id === excludeExchangeId || !isExchangeTransaction(transaction) || !transaction.exchangeExpenseId) continue;
    const expenseId = transaction.exchangeExpenseId;
    exchangeByExpenseId.set(expenseId, (exchangeByExpenseId.get(expenseId) ?? 0) + Number(transaction.amount));
  }

  // History normally arrives newest first. Parse each eligible date once,
  // and keep the original order for expenses with matching timestamps.
  const choices = [];
  for (const transaction of transactions) {
    if (transaction.type !== "expense") continue;
    const baseAmount = getExpenseBaseAmount(transaction);
    const appliedExchangeAmount = exchangeByExpenseId.get(transaction._id) ?? 0;
    const remainingAmount = Math.max(0, baseAmount - appliedExchangeAmount);
    if (!(remainingAmount > 0 || transaction._id === includeExpenseId)) continue;

    choices.push({
      time: new Date(transaction.date ?? 0).getTime(),
      option: { transaction, remainingAmount, baseAmount, appliedExchangeAmount },
    });
  }
  return choices.sort((left, right) => right.time - left.time).map(({ option }) => option);
}

export function getNetExpenseByCategory(transactions: ExchangeAwareTransaction[]) {
  const expenseById = new Map<string, ExchangeAwareTransaction>();
  const exchangeByExpenseId = new Map<string, number>();

  for (const transaction of transactions) {
    if (isAnalysisExpense(transaction)) {
      expenseById.set(transaction._id, transaction);
      continue;
    }

    if (isExchangeTransaction(transaction) && transaction.exchangeExpenseId) {
      exchangeByExpenseId.set(
        transaction.exchangeExpenseId,
        (exchangeByExpenseId.get(transaction.exchangeExpenseId) ?? 0) +
          Number(transaction.amount)
      );
    }
  }

  const totals = new Map<string, number>();

  for (const expense of expenseById.values()) {
    const category = expense.category || "General";
    const baseAmount = getExpenseBaseAmount(expense);
    const exchangeAmount = exchangeByExpenseId.get(expense._id) ?? 0;
    const netAmount = Math.max(0, baseAmount - exchangeAmount);

    if (netAmount <= 0) {
      continue;
    }

    totals.set(category, (totals.get(category) ?? 0) + netAmount);
  }

  return Array.from(totals.entries())
    .map(([category, amount]) => ({ category, amount }))
    .sort((left, right) => right.amount - left.amount);
}

export function getMonthKey(date?: string) {
  if (!date) {
    return "unknown";
  }

  const parsed = new Date(date);
  if (Number.isNaN(parsed.getTime())) {
    return "unknown";
  }

  return `${parsed.getFullYear()}-${String(parsed.getMonth() + 1).padStart(2, "0")}`;
}

let monthFormatter: Intl.DateTimeFormat | undefined;

export function formatMonthKey(monthKey: string) {
  if (!/^\d{4}-\d{2}$/.test(monthKey)) {
    return "Unknown";
  }

  const [year, month] = monthKey.split("-").map(Number);
  monthFormatter ??= new Intl.DateTimeFormat("en-IN", {
    timeZone: "UTC",
    month: "long",
    year: "numeric",
  });
  return monthFormatter.format(Date.UTC(year, month - 1, 1));
}

export function isAnalysisExpense(transaction: Pick<ExchangeAwareTransaction, "type" | "category">) {
  return transaction.type === "expense" && !isIgnoredCategory(transaction.category);
}

function sortedMonths(keys: Iterable<string>) {
  return [...keys].filter(key => key !== "unknown").sort((a, b) => b.localeCompare(a));
}

export function getExpenseMonthOptions(transactions: ExchangeAwareTransaction[]) {
  const keys = new Set<string>();
  for (const transaction of transactions) {
    if (isAnalysisExpense(transaction)) keys.add(getMonthKey(transaction.date));
  }
  return sortedMonths(keys);
}

export interface AnalysisFilters {
  monthKey?: string | null;
  paymentMethod?: string | null;
  category?: string | null;
  search?: string | null;
}

export function prepareExpenseAnalysis(transactions: ExchangeAwareTransaction[]) {
  const categories = new Set<string>();
  const methods = new Set<string>();
  const allExpenses: AnalysisExpense[] = [];
  const byMonth = new Map<string, AnalysisExpense[]>();
  const exchangeTotals = new Map<string, number>();

  for (const transaction of transactions) {
    if (isAnalysisExpense(transaction)) {
      const category = transaction.category || "General";
      categories.add(category);
      if (transaction.paymentMethod) methods.add(transaction.paymentMethod);
      const expense = {
        id: transaction._id,
        category,
        categoryKey: transaction.category.toLowerCase(),
        paymentMethod: transaction.paymentMethod,
        text: `${transaction.description ?? ""} ${transaction.category ?? ""}`.toLowerCase(),
        baseAmount: getExpenseBaseAmount(transaction),
      };
      allExpenses.push(expense);
      const month = getMonthKey(transaction.date);
      const rows = byMonth.get(month);
      if (rows) rows.push(expense);
      else byMonth.set(month, [expense]);
    } else if (isExchangeTransaction(transaction) && transaction.exchangeExpenseId) {
      const id = transaction.exchangeExpenseId;
      exchangeTotals.set(id, (exchangeTotals.get(id) ?? 0) + Number(transaction.amount));
    }
  }

  const analyzeExpenses = (filters: AnalysisFilters = {}) => summarizeExpenses(
    filters.monthKey ? byMonth.get(filters.monthKey) ?? [] : allExpenses,
    exchangeTotals,
    filters,
  );
  return {
    analyzeExpenses,
    monthOptions: sortedMonths(byMonth.keys()),
    categoryOptions: [...categories].sort((a, b) => a.localeCompare(b)),
    paymentMethodOptions: [...methods],
  };
}

export function createNetExpenseAnalyzer(transactions: ExchangeAwareTransaction[]) {
  return prepareExpenseAnalysis(transactions).analyzeExpenses;
}

interface AnalysisExpense {
  id: string;
  category: string;
  categoryKey: string;
  paymentMethod?: string;
  text: string;
  baseAmount: number;
}

function summarizeExpenses(
  expenses: AnalysisExpense[],
  exchangeTotals: Map<string, number>,
  filters: AnalysisFilters,
) {
  const search = filters.search?.trim().toLowerCase();
  const categoryKey = filters.category?.toLowerCase();
  let expenseCount = 0;
  const categoryTotals = new Map<string, number>();
  let rawExpenseTotal = 0;
  let recoveredExchangeTotal = 0;

  for (const expense of expenses) {
    if (filters.paymentMethod && expense.paymentMethod !== filters.paymentMethod) continue;
    if (categoryKey && expense.categoryKey !== categoryKey) continue;
    if (search && !expense.text.includes(search)) continue;
    expenseCount++;
    const baseAmount = expense.baseAmount;
    const recoveredAmount = Math.min(baseAmount, exchangeTotals.get(expense.id) ?? 0);
    const netAmount = Math.max(0, baseAmount - recoveredAmount);

    rawExpenseTotal += baseAmount;
    recoveredExchangeTotal += recoveredAmount;

    if (netAmount <= 0) {
      continue;
    }

    const category = expense.category || "General";
    categoryTotals.set(category, (categoryTotals.get(category) ?? 0) + netAmount);
  }

  const breakdown = Array.from(categoryTotals.entries())
    .map(([category, amount]) => ({ category, amount }))
    .sort((left, right) => right.amount - left.amount);

  return {
    breakdown,
    rawExpenseTotal,
    recoveredExchangeTotal,
    netExpenseTotal: Math.max(0, rawExpenseTotal - recoveredExchangeTotal),
    expenseCount,
  };
}

export function getNetExpenseAnalysis(transactions: ExchangeAwareTransaction[], filters: AnalysisFilters = {}) {
  return createNetExpenseAnalyzer(transactions)(filters);
}
