"use client";

import { formatTransactionAmount, formatTransactionDate } from "@/lib/transaction-format.js";
import { fetchTransactionHistory, fetchTransactionPage } from "@/lib/fetch-transactions.js";
import {
  clearDashboardDataPrefetch,
  consumePrefetchedTransactionPage,
} from "@/lib/dashboard-data-prefetch";
import {
  getAuthSessionGeneration,
  isAuthSessionGenerationCurrent,
  notifyAuthUnauthorized,
} from "@/lib/auth-session-cookie";

import React, { useEffect, useState, useCallback, useMemo, useRef } from "react";
import { useUserContext } from "@/context/UserContext";
import { useStealthMode } from "@/context/StealthContext";
import { useSearchParams } from "next/navigation";
import { Card } from "@/components/ui/card";
import { Button, buttonVariants } from "@/components/ui/button";
import { badgeVariants } from "@/components/ui/badge";
import {
  CreditCard,
  PiggyBank,
  ArrowRightLeft,
  TrendingUp,
  TrendingDown,
  Plus,
  Trash2,
  ShoppingBag,
  Utensils,
  Car,
  MoreHorizontal,
  Briefcase,
  Gift,
  Pencil,
  RotateCcw,
} from "lucide-react";
import { cn } from "@/lib/utils";
import { IGNORED_CATEGORY } from "@/lib/transaction-category.js";
import {
  getPendingReviewUpdate,
  getTransactionDisplayFields,
} from "@/lib/transaction-review.js";
import {
  getExpenseOffsetSummary,
  getOffsettableExpenses,
} from "@/lib/transaction-analysis";
import type {
  DialogCategoryOption,
  DialogTransaction,
  DialogWorkflow,
} from "@/components/transactions/transaction-dialogs";

const loadTransactionDialogs = () =>
  import("@/components/transactions/transaction-dialogs");

type TransactionDialogs = Awaited<ReturnType<typeof loadTransactionDialogs>>;

type Transaction = DialogTransaction;
type IWorkflow = DialogWorkflow;
type CategoryOption = DialogCategoryOption;

const TRANSACTIONS_PER_BATCH = 50;

const methodConfig = {
  bank: {
    label: "Bank (UPI)",
    icon: CreditCard,
    color: "text-blue-500",
    bg: "bg-blue-500/10",
  },
  cash: {
    label: "Cash",
    icon: PiggyBank,
    color: "text-emerald-500",
    bg: "bg-emerald-500/10",
  },
  splitwise: {
    label: "Splitwise",
    icon: ArrowRightLeft,
    color: "text-orange-500",
    bg: "bg-orange-500/10",
  },
};

const EXPENSE_CATEGORIES: CategoryOption[] = [
  { id: "food", label: "Food", icon: Utensils, color: "text-orange-600" },
  { id: "transport", label: "Transport", icon: Car, color: "text-blue-600" },
  { id: "shopping", label: "Shopping", icon: ShoppingBag, color: "text-pink-600" },
  { id: "other", label: "Other", icon: MoreHorizontal, color: "text-gray-600" },
  { id: IGNORED_CATEGORY, label: IGNORED_CATEGORY, icon: MoreHorizontal, color: "text-gray-600" },
];

const INCOME_CATEGORIES: CategoryOption[] = [
  { id: "salary", label: "Salary", icon: Briefcase, color: "text-emerald-600" },
  { id: "gift", label: "Gift", icon: Gift, color: "text-violet-600" },
  { id: "exchange", label: "Exchange", icon: ArrowRightLeft, color: "text-sky-600" },
  { id: "other", label: "Other", icon: MoreHorizontal, color: "text-gray-600" },
  { id: IGNORED_CATEGORY, label: IGNORED_CATEGORY, icon: MoreHorizontal, color: "text-gray-600" },
];

type UserCategory = {
  _id: string;
  type: "income" | "expense";
  name: string;
  color: string;
};

function getCategoriesForType(
  type: "income" | "expense",
  userCategories: UserCategory[]
): CategoryOption[] {
  const builtIns = type === "income" ? INCOME_CATEGORIES : EXPENSE_CATEGORIES;
  const builtInIds = new Set(builtIns.map((category) => category.id));
  const customCategories = userCategories
    .filter((category) => category.type === type && !builtInIds.has(category.name))
    .map((category) => ({
      id: category.name,
      label: category.name,
      icon: MoreHorizontal,
      color: "text-gray-600",
    }));

  return [...builtIns, ...customCategories];
}

export default function TransactionsPage() {
  const { profile } = useUserContext();
  const canSplit = profile?.paymentMethods.includes("splitwise") ?? false;
  const { isStealthMode } = useStealthMode();
  const searchParams = useSearchParams();
  const [transactions, setTransactions] = useState<Transaction[]>([]);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [linkedExpenses, setLinkedExpenses] = useState<Transaction[]>([]);
  const [loadingMore, setLoadingMore] = useState(false);
  const [listError, setListError] = useState("");
  const readRequest = useRef<AbortController | null>(null);
  const workflowsLoadedRef = useRef(false);
  const categoriesLoadedRef = useRef(false);
  const [exchangeSnapshot, setExchangeSnapshot] = useState<{ rows: Transaction[]; error?: string } | null>(null);
  const [workflows, setWorkflows] = useState<IWorkflow[]>([]);
  const [userCategories, setUserCategories] = useState<UserCategory[]>([]);
  const [loading, setLoading] = useState(true);
  const [dialogs, setDialogs] = useState<TransactionDialogs | null>(null);
  const [dialogLoadFailed, setDialogLoadFailed] = useState(false);
  const dialogsRequested = useRef(false);
  const [activeDialog, setActiveDialog] = useState<"add" | "edit" | { deleteId: string } | null>(null);
  const dialogOpen = activeDialog === "add";
  const editDialogOpen = activeDialog === "edit";
  const deleteId = activeDialog && typeof activeDialog === "object" ? activeDialog.deleteId : null;

  // Edit dialog state
  const [editingTransaction, setEditingTransaction] = useState<Transaction | null>(null);

  // Delete confirmation state
  const [deleteDescription, setDeleteDescription] = useState("");
  const [deleting, setDeleting] = useState(false);

  // New transaction form
  const [newType, setNewType] = useState<"income" | "expense">("expense");
  const [newAmount, setNewAmount] = useState("");
  const [newDescription, setNewDescription] = useState("");
  const [newCategory, setNewCategory] = useState("");
  const [customCategory, setCustomCategory] = useState("");
  const [newMethod, setNewMethod] = useState("");
  const [isSplit, setIsSplit] = useState(false);
  const [splitAmount, setSplitAmount] = useState("");
  const [newExchangeExpenseId, setNewExchangeExpenseId] = useState("");
  const [saving, setSaving] = useState(false);

  // Edit transaction form (mirrors the add form)
  const [editType, setEditType] = useState<"income" | "expense">("expense");
  const [editAmount, setEditAmount] = useState("");
  const [editDescription, setEditDescription] = useState("");
  const [editCategory, setEditCategory] = useState("");
  const [editCustomCategory, setEditCustomCategory] = useState("");
  const [editMethod, setEditMethod] = useState("");
  const [editIsSplit, setEditIsSplit] = useState(false);
  const [editSplitAmount, setEditSplitAmount] = useState("");
  const [editExchangeExpenseId, setEditExchangeExpenseId] = useState("");
  const [editSaving, setEditSaving] = useState(false);

  const numberClassName = cn(
    "transition-[filter] duration-200",
    isStealthMode && "blur-sm select-none"
  );
  const isPendingReviewEdit =
    editingTransaction?.reviewStatus === "needs_category";
  const newCategoryOptions = useMemo(
    () => getCategoriesForType(newType, userCategories),
    [newType, userCategories]
  );
  const editCategoryOptions = useMemo(
    () =>
      getCategoriesForType(editType, userCategories).filter(
        (category) => !isPendingReviewEdit || category.id !== "exchange"
      ),
    [editType, userCategories, isPendingReviewEdit]
  );
  const transactionMap = useMemo(
    () => new Map([...linkedExpenses, ...transactions].map((transaction) => [transaction._id, transaction])),
    [linkedExpenses, transactions]
  );
  const showExchangeOptions = dialogOpen && newType === "income" && newCategory === "exchange";
  const showEditExchangeOptions = editDialogOpen && editType === "income" && editCategory === "exchange";
  const needsExchangeHistory = showExchangeOptions || showEditExchangeOptions;
  const exchangeRows = exchangeSnapshot?.rows;
  useEffect(() => {
    if (!needsExchangeHistory) return;
    const controller = new AbortController();
    const generation = getAuthSessionGeneration();
    void fetchTransactionHistory<Transaction>(fetch, { signal: controller.signal })
      .then(({ transactions: rows }) => {
        if (
          !controller.signal.aborted &&
          isAuthSessionGenerationCurrent(generation)
        ) {
          setExchangeSnapshot({ rows });
        }
      })
      .catch(() => {
        if (
          !controller.signal.aborted &&
          isAuthSessionGenerationCurrent(generation)
        ) {
          setExchangeSnapshot({ rows: [], error: "Could not load expenses. Reopen this form to try again." });
        }
      });
    return () => {
      controller.abort();
      setExchangeSnapshot(null);
    };
  }, [needsExchangeHistory]);

  const exchangeExpenseOptions = useMemo(
    () => (showExchangeOptions && exchangeRows ? getOffsettableExpenses(exchangeRows) : []),
    [exchangeRows, showExchangeOptions]
  );
  const editExchangeExpenseOptions = useMemo(
    () =>
      showEditExchangeOptions && exchangeRows
        ? getOffsettableExpenses(exchangeRows, {
            includeExpenseId: editExchangeExpenseId,
            excludeExchangeId: editingTransaction?._id,
          })
        : [],
    [exchangeRows, showEditExchangeOptions, editExchangeExpenseId, editingTransaction?._id]
  );
  const exchangeMessage = exchangeSnapshot?.error ?? (exchangeRows ? "" : "Loading expenses…");

  const fetchTransactions = useCallback(async (cursor: string | null = null, usePrefetch = false) => {
    readRequest.current?.abort();
    const controller = new AbortController();
    const generation = getAuthSessionGeneration();
    readRequest.current = controller;
    setListError("");
    if (cursor) setLoadingMore(true);
    else {
      setLoading(true);
      setLoadingMore(false);
    }
    try {
      const pagePromise =
        !cursor && usePrefetch
          ? (consumePrefetchedTransactionPage<Transaction>() ??
            fetchTransactionPage<Transaction>({
              limit: TRANSACTIONS_PER_BATCH,
              cursor,
              signal: controller.signal,
              includeExchange: true,
              authSessionGeneration: generation,
            }))
          : fetchTransactionPage<Transaction>({
              limit: TRANSACTIONS_PER_BATCH,
              cursor,
              signal: controller.signal,
              includeExchange: true,
              authSessionGeneration: generation,
            });
      const page = await pagePromise;
      if (
        controller.signal.aborted ||
        !isAuthSessionGenerationCurrent(generation)
      ) return;
      setTransactions((current) => {
        if (!cursor) return page.transactions;
        const known = new Set(current.map(({ _id }) => _id));
        return [...current, ...page.transactions.filter(({ _id }) => !known.has(_id))];
      });
      setLinkedExpenses((current) => (cursor ? [...current, ...page.linkedExpenses] : page.linkedExpenses));
      setNextCursor(page.nextCursor);
    } catch {
      if (
        !controller.signal.aborted &&
        isAuthSessionGenerationCurrent(generation)
      ) {
        setListError(cursor ? "Could not load older transactions." : "Could not load transactions.");
      }
    } finally {
      if (readRequest.current === controller && !controller.signal.aborted) {
        setLoading(false);
        setLoadingMore(false);
      }
    }
  }, []);

  const ensureWorkflowsLoaded = useCallback(async () => {
    if (workflowsLoadedRef.current) return;
    workflowsLoadedRef.current = true;
    const generation = getAuthSessionGeneration();
    try {
      const requestGeneration = getAuthSessionGeneration();
      if (requestGeneration.id !== generation.id) {
        workflowsLoadedRef.current = false;
        return;
      }
      const res = await fetch("/api/workflows");
      if (!isAuthSessionGenerationCurrent(generation)) {
        workflowsLoadedRef.current = false;
        return;
      }
      if (res.status === 401) {
        if (notifyAuthUnauthorized(requestGeneration)) clearDashboardDataPrefetch();
        workflowsLoadedRef.current = false;
        return;
      }
      if (res.ok) {
        const data = await res.json();
        if (!isAuthSessionGenerationCurrent(generation)) {
          workflowsLoadedRef.current = false;
          return;
        }
        setWorkflows(data.workflows);
      } else {
        workflowsLoadedRef.current = false;
        const data = await res.json().catch(() => null);
        throw new Error(data?.error || `Failed to fetch workflows (${res.status})`);
      }
    } catch (err) {
      workflowsLoadedRef.current = false;
      console.error("[Transactions] Error fetching workflows:", err);
    }
  }, []);

  const ensureCategoriesLoaded = useCallback(async () => {
    if (categoriesLoadedRef.current) return;
    categoriesLoadedRef.current = true;
    const generation = getAuthSessionGeneration();
    try {
      const requestGeneration = getAuthSessionGeneration();
      if (requestGeneration.id !== generation.id) {
        categoriesLoadedRef.current = false;
        return;
      }
      const res = await fetch("/api/categories");
      if (!isAuthSessionGenerationCurrent(generation)) {
        categoriesLoadedRef.current = false;
        return;
      }
      if (res.status === 401) {
        if (notifyAuthUnauthorized(requestGeneration)) clearDashboardDataPrefetch();
        categoriesLoadedRef.current = false;
        return;
      }
      if (res.ok) {
        const data = await res.json();
        if (!isAuthSessionGenerationCurrent(generation)) {
          categoriesLoadedRef.current = false;
          return;
        }
        setUserCategories(data.categories ?? []);
      } else {
        categoriesLoadedRef.current = false;
      }
    } catch (err) {
      categoriesLoadedRef.current = false;
      console.error("[Transactions] Error fetching categories:", err);
    }
  }, []);

  // Reuse the module loaded on hover or focus when the user opens a form.
  const prepareDialogs = useCallback(() => {
    if (dialogsRequested.current) return;
    dialogsRequested.current = true;
    setDialogLoadFailed(false);
    void loadTransactionDialogs().then(setDialogs, () => {
      dialogsRequested.current = false;
      setDialogLoadFailed(true);
    });
  }, []);

  // A failed form should only retry on an explicit action.
  const preloadDialogs = activeDialog ? undefined : prepareDialogs;

  const warmDialogAssets = useCallback(() => {
    preloadDialogs?.();
    void ensureCategoriesLoaded();
  }, [ensureCategoriesLoaded, preloadDialogs]);

  const warmAddDialog = useCallback(() => {
    preloadDialogs?.();
    void ensureWorkflowsLoaded();
    void ensureCategoriesLoaded();
  }, [ensureCategoriesLoaded, ensureWorkflowsLoaded, preloadDialogs]);

  const refreshTransactionPage = useCallback(async () => {
    clearDashboardDataPrefetch();
    await fetchTransactions(null, false);
  }, [fetchTransactions]);

  useEffect(() => {
    void fetchTransactions(null, true);
    return () => readRequest.current?.abort();
  }, [fetchTransactions]);

  useEffect(() => {
    if (dialogOpen) {
      void ensureWorkflowsLoaded();
      void ensureCategoriesLoaded();
    }
  }, [dialogOpen, ensureCategoriesLoaded, ensureWorkflowsLoaded]);

  useEffect(() => {
    if (editDialogOpen) {
      void ensureCategoriesLoaded();
    }
  }, [editDialogOpen, ensureCategoriesLoaded]);

  useEffect(() => {
    if (searchParams.get("new") === "true") {
      prepareDialogs();
      setActiveDialog("add");
    }
  }, [searchParams, prepareDialogs]);

  useEffect(() => {
    if (profile?.paymentMethods.length && !newMethod) {
      setNewMethod(profile.paymentMethods[0]);
    }
  }, [profile, newMethod]);

  useEffect(() => {
    const validIds = getCategoriesForType(newType, userCategories).map((cat) => cat.id);
    if (newCategory && !validIds.includes(newCategory)) {
      setNewCategory("other");
    }
  }, [newType, newCategory, userCategories]);

  useEffect(() => {
    if (!(newType === "income" && newCategory === "exchange")) {
      setNewExchangeExpenseId("");
    }
  }, [newType, newCategory]);

  useEffect(() => {
    const validIds = getCategoriesForType(editType, userCategories).map((cat) => cat.id);
    if (editCategory && !validIds.includes(editCategory)) {
      setEditCategory("other");
    }
  }, [editType, editCategory, userCategories]);

  useEffect(() => {
    if (!editDialogOpen || !editingTransaction || editCategory !== "other") {
      return;
    }
    const candidate = editCustomCategory.trim().toLowerCase();
    if (!candidate) return;
    const matched = getCategoriesForType(editType, userCategories).find(
      (cat) => cat.id.toLowerCase() === candidate
    );
    if (matched && matched.id !== "other") {
      setEditCategory(matched.id);
      setEditCustomCategory("");
    }
  }, [editCategory, editCustomCategory, editDialogOpen, editType, editingTransaction, userCategories]);

  useEffect(() => {
    if (!(editType === "income" && editCategory === "exchange")) {
      setEditExchangeExpenseId("");
    }
  }, [editType, editCategory]);

  const resetForm = () => {
    setNewAmount("");
    setNewDescription("");
    setNewCategory("");
    setCustomCategory("");
    setIsSplit(false);
    setSplitAmount("");
    setNewExchangeExpenseId("");
  };

  const applyWorkflow = (workflow: IWorkflow) => {
    setNewType(workflow.type);
    setNewAmount(workflow.amount ? workflow.amount.toString() : "");
    setNewDescription(workflow.description);

    const normalizedCategory = workflow.category.trim().toLowerCase();
    const matchedCategory = getCategoriesForType(workflow.type, userCategories).find(
      (c) => c.id.toLowerCase() === normalizedCategory
    );
    if (matchedCategory) {
      setNewCategory(matchedCategory.id);
      setCustomCategory("");
    } else {
      setNewCategory("other");
      setCustomCategory(workflow.category);
    }

    setNewMethod(workflow.paymentMethod);
    if (workflow.splitAmount && workflow.splitAmount > 0) {
      setIsSplit(true);
      setSplitAmount(workflow.splitAmount.toString());
    } else {
      setIsSplit(false);
      setSplitAmount("");
    }
    setNewExchangeExpenseId("");
  };

  // Open edit dialog with transaction data
  const handleEditClick = (txn: Transaction) => {
    if (txn._id.startsWith("optimistic-")) return;
    prepareDialogs();
    setEditingTransaction(txn);
    setEditType(txn.type);
    setEditAmount(txn.amount.toString());
    setEditDescription(txn.description);

    const normalizedCategory = txn.category.trim().toLowerCase();
    if (!normalizedCategory && txn.reviewStatus === "needs_category") {
      setEditCategory("");
      setEditCustomCategory("");
    } else {
      const matchedCategory = getCategoriesForType(txn.type, userCategories).find(
        (c) => c.id.toLowerCase() === normalizedCategory
      );
      if (matchedCategory) {
        setEditCategory(matchedCategory.id);
        setEditCustomCategory("");
      } else {
        setEditCategory("other");
        setEditCustomCategory(txn.category);
      }
    }

    setEditMethod(txn.paymentMethod);
    setEditExchangeExpenseId(txn.exchangeExpenseId || "");
    if (txn.splitAmount && txn.splitAmount > 0) {
      setEditIsSplit(true);
      setEditSplitAmount(txn.splitAmount.toString());
    } else {
      setEditIsSplit(false);
      setEditSplitAmount("");
    }
    setActiveDialog("edit");
  };

  const handleUpdateTransaction = async () => {
    if (!editingTransaction || loading || loadingMore || (showEditExchangeOptions && exchangeMessage)) return;
    const finalCategory = editCategory === "other" && editCustomCategory ? editCustomCategory : editCategory;
    const allowsCategoryReview = Boolean(editingTransaction.importSource);
    const nextDescription = editDescription.trim();
    const nextCategory = allowsCategoryReview
      ? finalCategory?.trim() || ""
      : finalCategory || "General";

    if (isPendingReviewEdit && !nextCategory) {
      alert("Choose a category to complete this review");
      return;
    }

    const generation = getAuthSessionGeneration();
    let payload: Record<string, unknown>;
    if (isPendingReviewEdit) {
      payload = getPendingReviewUpdate({
        description: nextDescription,
        category: nextCategory,
      });
    } else {
      if (!editAmount || !editMethod) return;

      if (editIsSplit && Number(editSplitAmount) >= Number(editAmount)) {
        alert("Split amount must be less than total amount");
        return;
      }

      if (editType === "income" && editCategory === "exchange" && !editExchangeExpenseId) {
        alert("Select the expense transaction this exchange offsets");
        return;
      }

      if (editType === "income" && editCategory === "exchange") {
        const summary = getExpenseOffsetSummary(
          exchangeRows ?? [],
          editExchangeExpenseId,
          editingTransaction._id
        );

        if (!summary) {
          alert("Selected expense is no longer available");
          return;
        }

        if (Number(editAmount) > summary.remainingAmount) {
          alert(
            `Exchange amount cannot exceed ₹${summary.remainingAmount.toFixed(2)}`
          );
          return;
        }
      }

      payload = {
        type: editType,
        amount: Number(editAmount),
        description: nextDescription,
        category: nextCategory,
        paymentMethod: editMethod,
        splitAmount: editType === "income" ? 0 : canSplit ? (editIsSplit ? Number(editSplitAmount) : 0) : (editingTransaction?.splitAmount ?? 0),
        exchangeExpenseId:
          editType === "income" && finalCategory === "exchange"
            ? editExchangeExpenseId
            : undefined,
      };
    }

    setEditSaving(true);
    const linkedExpense = exchangeRows?.find(({ _id }) => _id === editExchangeExpenseId);
    setTransactions((current) =>
      current.map((transaction) =>
        transaction._id === editingTransaction._id
          ? ({ ...transaction, ...payload } as Transaction)
          : transaction
      )
    );
    setActiveDialog(null);
    setEditingTransaction(null);
    clearDashboardDataPrefetch();

    try {
      const requestGeneration = getAuthSessionGeneration();
      if (requestGeneration.id !== generation.id) return;
      const res = await fetch(`/api/transactions?id=${editingTransaction._id}`, {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
      });

      if (!isAuthSessionGenerationCurrent(generation)) return;
      if (res.status === 401) {
        if (notifyAuthUnauthorized(requestGeneration)) clearDashboardDataPrefetch();
        setTransactions((current) => current.map((transaction) =>
          transaction._id === editingTransaction._id ? editingTransaction : transaction
        ));
        return;
      }
      if (res.ok) {
        const data = await res.json();
        if (!isAuthSessionGenerationCurrent(generation)) return;
        if (linkedExpense && data.transaction.exchangeExpenseId === linkedExpense._id) {
          setLinkedExpenses((current) => [...current.filter(({ _id }) => _id !== linkedExpense._id), linkedExpense]);
        }
        setTransactions((current) =>
          current.map((transaction) =>
            transaction._id === data.transaction._id
              ? data.transaction
              : transaction
          )
        );
      } else {
        const data = await res.json().catch(() => null);
        throw new Error(data?.error || "Failed to update transaction");
      }
    } catch (err) {
      if (!isAuthSessionGenerationCurrent(generation)) return;
      setTransactions((current) => current.map((transaction) =>
        transaction._id === editingTransaction._id ? editingTransaction : transaction
      ));
      console.error("[Transactions] Error updating:", err);
      alert(err instanceof Error ? err.message : "Failed to update transaction");
    } finally {
      setEditSaving(false);
    }
  };

  const handleAddTransaction = async () => {
    if (!newAmount || !newMethod || loading || loadingMore || (showExchangeOptions && exchangeMessage)) return;

    if (isSplit && Number(splitAmount) >= Number(newAmount)) {
      alert("Split amount must be less than total amount");
      return;
    }

    if (newType === "income" && newCategory === "exchange" && !newExchangeExpenseId) {
      alert("Select the expense transaction this exchange offsets");
      return;
    }

    if (newType === "income" && newCategory === "exchange") {
      const summary = getExpenseOffsetSummary(exchangeRows ?? [], newExchangeExpenseId);

      if (!summary) {
        alert("Selected expense is no longer available");
        return;
      }

      if (Number(newAmount) > summary.remainingAmount) {
        alert(
          `Exchange amount cannot exceed ₹${summary.remainingAmount.toFixed(2)}`
        );
        return;
      }
    }

    const generation = getAuthSessionGeneration();
    setSaving(true);
    const finalCategory = newCategory === "other" && customCategory ? customCategory : newCategory;

    const requestId = crypto.randomUUID();
    const linkedExpense = exchangeRows?.find(({ _id }) => _id === newExchangeExpenseId);
    const payload = {
      clientRequestId: requestId,
      type: newType,
      amount: Number(newAmount),
      description: newDescription.trim(),
      category: finalCategory || "General",
      paymentMethod: newMethod,
      splitAmount: canSplit && isSplit ? Number(splitAmount) : 0,
      exchangeExpenseId:
        newType === "income" && finalCategory === "exchange"
          ? newExchangeExpenseId
          : undefined,
    };

    const optimisticId = `optimistic-${requestId}`;
    const optimisticTransaction: Transaction = {
      _id: optimisticId,
      ...payload,
      reviewStatus: "active",
      date: new Date().toISOString(),
    } as Transaction;
    setTransactions((current) => [optimisticTransaction, ...current]);
    resetForm();
    setActiveDialog(null);
    clearDashboardDataPrefetch();

    try {
      const requestGeneration = getAuthSessionGeneration();
      if (requestGeneration.id !== generation.id) return;
      const res = await fetch("/api/transactions", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
      });

      if (!isAuthSessionGenerationCurrent(generation)) return;
      if (res.status === 401) {
        if (notifyAuthUnauthorized(requestGeneration)) clearDashboardDataPrefetch();
        setTransactions((current) => current.filter((transaction) => transaction._id !== optimisticId));
        return;
      }

      if (res.ok) {
        const data = await res.json();
        if (!isAuthSessionGenerationCurrent(generation)) return;
        if (linkedExpense && data.transaction.exchangeExpenseId === linkedExpense._id) {
          setLinkedExpenses((current) => [...current.filter(({ _id }) => _id !== linkedExpense._id), linkedExpense]);
        }
        setTransactions((current) => [
          data.transaction,
          ...current.filter((transaction) => transaction._id !== optimisticId && transaction._id !== data.transaction._id),
        ]);
      } else {
        const data = await res.json().catch(() => null);
        throw new Error(data?.error || "Failed to add transaction");
      }
    } catch (err) {
      if (!isAuthSessionGenerationCurrent(generation)) return;
      setTransactions((current) => current.filter((transaction) => transaction._id !== optimisticId));
      console.error("[Transactions] Error adding:", err);
      alert(err instanceof Error ? err.message : "Failed to add transaction");
    } finally {
      setSaving(false);
    }
  };

  const handleConfirmDelete = async () => {
    if (!deleteId || loading || loadingMore) return;
    const generation = getAuthSessionGeneration();
    setDeleting(true);
    const targetId = deleteId;
    const index = transactions.findIndex((transaction) => transaction._id === targetId);
    const removed = transactions[index];
    setTransactions((current) =>
      current.filter((transaction) => transaction._id !== targetId)
    );
    setActiveDialog(null);
    clearDashboardDataPrefetch();
    try {
      const requestGeneration = getAuthSessionGeneration();
      if (requestGeneration.id !== generation.id) return;
      const res = await fetch(`/api/transactions?id=${targetId}`, {
        method: "DELETE",
      });
      if (!isAuthSessionGenerationCurrent(generation)) return;
      if (res.status === 401) {
        if (notifyAuthUnauthorized(requestGeneration)) clearDashboardDataPrefetch();
        if (removed) setTransactions((current) => current.some(({ _id }) => _id === targetId) ? current : [
          ...current.slice(0, index), removed, ...current.slice(index),
        ]);
        return;
      }
      if (!res.ok) {
        const data = await res.json().catch(() => null);
        throw new Error(data?.error || "Failed to delete transaction");
      }
    } catch (err) {
      if (!isAuthSessionGenerationCurrent(generation)) return;
      if (removed) setTransactions((current) => current.some(({ _id }) => _id === targetId) ? current : [
        ...current.slice(0, index), removed, ...current.slice(index),
      ]);
      console.error("[Transactions] Error deleting:", err);
      alert(err instanceof Error ? err.message : "Failed to delete transaction");
    } finally {
      setDeleting(false);
    }
  };

  return (
    <div className="space-y-6 overflow-hidden">
      <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
        <div className="min-w-0">
          <h1 className="text-2xl font-bold">Transactions</h1>
          <p className="text-muted-foreground">
            View and manage all your transactions
          </p>
        </div>
        <div className="flex w-full flex-col gap-2 sm:w-auto sm:flex-row sm:items-center">
          <Button className="w-full sm:w-auto" variant="outline" disabled={loading || loadingMore || saving || editSaving || deleting} onClick={() => void refreshTransactionPage()}>
            <RotateCcw className="mr-2 size-4" />
            Refresh
          </Button>
          <Button
            className="w-full sm:w-auto"
            onMouseEnter={warmAddDialog}
            onFocus={warmAddDialog}
            onClick={() => {
              prepareDialogs();
              resetForm();
              setActiveDialog("add");
            }}
          >
            <Plus className="size-4 mr-1" />
            Add Transaction
          </Button>
        </div>
      </div>

      {/* Transactions list */}
      <Card>
        {loading ? (
          <div className="p-6 space-y-3">
            {[1, 2, 3, 4, 5].map((i) => (
              <div key={i} className="h-14 animate-pulse rounded bg-muted" />
            ))}
          </div>
        ) : listError && !transactions.length ? (
          <div className="flex flex-wrap items-center justify-between gap-3 p-4">
            <p role="alert">{listError}</p>
            <Button variant="outline" onClick={() => void fetchTransactions()}>Try again</Button>
          </div>
        ) : transactions.length === 0 ? (
          <div className="p-12 text-center text-muted-foreground">
            <p className="text-lg">No transactions yet</p>
            <p className="text-sm mt-1">
              Click &quot;Add Transaction&quot; to get started.
            </p>
          </div>
        ) : (
          <div className="divide-y">
            {transactions.map((txn) => {
              const config = methodConfig[txn.paymentMethod as keyof typeof methodConfig] || methodConfig.bank;
              const display = getTransactionDisplayFields(txn);
              const linkedExpense = txn.exchangeExpenseId
                ? transactionMap.get(txn.exchangeExpenseId)
                : null;
              const linkedExpenseDisplay = linkedExpense
                ? getTransactionDisplayFields(linkedExpense as Transaction)
                : null;
              const formattedDate = formatTransactionDate(new Date(txn.date), true);
              const isOptimistic = txn._id.startsWith("optimistic-");
              return (
                <div
                  key={txn._id}
                  className="flex items-start gap-3 p-4 transition-colors hover:bg-muted/30 [content-visibility:auto] [contain-intrinsic-size:auto_72px] sm:items-center sm:justify-between"
                >
                  <div className="flex min-w-0 flex-1 items-start gap-3 sm:items-center">
                    <div
                      className={`shrink-0 rounded-lg p-2 ${
                        txn.type === "income"
                          ? "bg-emerald-500/10"
                          : "bg-red-500/10"
                      }`}
                    >
                      {txn.type === "income" ? (
                        <TrendingUp className="size-4 text-emerald-500" />
                      ) : (
                        <TrendingDown className="size-4 text-red-500" />
                      )}
                    </div>
                    <div className="min-w-0 flex-1">
                      <p className="break-words text-sm font-medium leading-5">
                        {display.description}
                        {(txn.splitAmount || 0) > 0 && (
                           <span className="ml-2 inline-flex items-center rounded-full bg-orange-500/10 px-1.5 py-0.5 text-[10px] font-medium text-orange-500 ring-1 ring-inset ring-orange-500/20">
                             Split
                           </span>
                        )}
                        {txn.reviewStatus === "needs_category" && (
                          <span className="ml-2 inline-flex items-center rounded-full bg-amber-500/10 px-1.5 py-0.5 text-[10px] font-medium text-amber-600 ring-1 ring-inset ring-amber-500/20">
                            Choose category
                          </span>
                        )}
                      </p>
                      <div className="mt-1 flex flex-wrap items-center gap-2 pr-1">
                        <span data-slot="badge" className={cn(badgeVariants({ variant: "secondary" }), "text-xs")}>
                          {config.label}
                        </span>
                        {display.category && display.category !== "General" && (
                          <span data-slot="badge" className={cn(badgeVariants({ variant: "outline" }), "max-w-full text-xs")} title={display.category}>
                            <span className="truncate">{display.category}</span>
                          </span>
                        )}
                        {linkedExpenseDisplay && (
                          <span data-slot="badge" className={cn(badgeVariants({ variant: "outline" }), "max-w-full text-xs")} title={`Offsets ${linkedExpenseDisplay.category}`}>
                            <span className="truncate">Offsets {linkedExpenseDisplay.category}</span>
                          </span>
                        )}
                        <span className="hidden text-xs text-muted-foreground sm:inline">
                          {formattedDate}
                        </span>
                      </div>
                    </div>
                  </div>
                  <div className="flex shrink-0 items-start gap-2 sm:items-center">
                    <div className="min-w-[4.5rem] text-right sm:min-w-0">
                        <p className="text-[11px] text-muted-foreground sm:hidden">
                          {formattedDate}
                        </p>
                        <p
                          className={`flex items-center justify-end gap-0.5 font-semibold tabular-nums ${
                            txn.type === "income"
                              ? "text-emerald-500"
                              : "text-red-500"
                          }`}
                        >
                          {txn.type === "income" ? "+" : "-"}₹
                          <span className={numberClassName}>{formatTransactionAmount(txn.amount)}</span>
                        </p>
                        {(txn.splitAmount || 0) > 0 && (
                            <p className="flex items-center justify-end gap-1 text-[10px] text-orange-500">
                                <ArrowRightLeft className="size-2.5" />
                                Gets back <span className={numberClassName}>₹{txn.splitAmount}</span>
                            </p>
                        )}
                    </div>
                    <div className="flex shrink-0 items-center gap-1 self-stretch">
                      <button
                        type="button"
                        data-slot="button"
                        aria-label="Edit transaction"
                        disabled={isOptimistic}
                        className={cn(buttonVariants({ variant: "ghost", size: "icon" }), "size-8 text-muted-foreground hover:text-primary")}
                        onMouseEnter={warmDialogAssets}
                        onFocus={warmDialogAssets}
                        onClick={() => handleEditClick(txn)}
                      >
                        <Pencil className="size-3.5" />
                      </button>
                      <button
                        type="button"
                        data-slot="button"
                        aria-label="Delete transaction"
                        disabled={isOptimistic}
                        className={cn(buttonVariants({ variant: "ghost", size: "icon" }), "size-8 text-muted-foreground hover:text-destructive")}
                        onMouseEnter={preloadDialogs}
                        onFocus={preloadDialogs}
                        onClick={() => {
                          if (isOptimistic) return;
                          prepareDialogs();
                          setActiveDialog({ deleteId: txn._id });
                          setDeleteDescription(display.description);
                        }}
                      >
                        <Trash2 className="size-3.5" />
                      </button>
                    </div>
                  </div>
                </div>
              );
            })}
            {(nextCursor || listError) && (
              <div className="flex flex-wrap items-center justify-between gap-3 p-4">
                {listError ? <p role="alert">{listError}</p> : (
                  <p className="text-sm text-muted-foreground">Showing {transactions.length} transactions</p>
                )}
                <Button variant="outline" disabled={loadingMore || saving || editSaving || deleting}
                  onClick={() => void fetchTransactions(nextCursor)}>
                  {loadingMore ? "Loading…" : listError ? "Try again" : "Show older transactions"}
                </Button>
              </div>
            )}
          </div>
        )}
      </Card>

      {!dialogs && activeDialog && (
        dialogLoadFailed ? (
          <div role="alert" className="fixed inset-x-4 bottom-4 z-50 mx-auto flex max-w-sm flex-wrap items-center justify-center gap-2 rounded-lg border bg-background p-3 shadow-md">
            Couldn’t open the transaction form.
            <Button variant="outline" onClick={prepareDialogs}>Try again</Button>
            <Button variant="ghost" onClick={() => setActiveDialog(null)}>Cancel</Button>
          </div>
        ) : (
          <p role="status" className="sr-only">Loading transaction form…</p>
        )
      )}

      {dialogs && dialogOpen && (
        <dialogs.AddTransactionDialog
          open={dialogOpen}
          onOpenChange={(open) => { if (!open) setActiveDialog(null); }}
          workflows={workflows}
          applyWorkflow={applyWorkflow}
          newType={newType}
          setNewType={setNewType}
          newAmount={newAmount}
          setNewAmount={setNewAmount}
          newDescription={newDescription}
          setNewDescription={setNewDescription}
          categoryOptions={newCategoryOptions}
          newCategory={newCategory}
          setNewCategory={setNewCategory}
          customCategory={customCategory}
          setCustomCategory={setCustomCategory}
          newExchangeExpenseId={newExchangeExpenseId}
          setNewExchangeExpenseId={setNewExchangeExpenseId}
          exchangeMessage={exchangeMessage}
          exchangeExpenseOptions={exchangeExpenseOptions}
          paymentMethods={profile?.paymentMethods ?? []}
          newMethod={newMethod}
          setNewMethod={setNewMethod}
          canSplit={canSplit}
          isSplit={isSplit}
          setIsSplit={setIsSplit}
          splitAmount={splitAmount}
          setSplitAmount={setSplitAmount}
          numberClassName={numberClassName}
          saving={saving}
          loading={loading}
          loadingMore={loadingMore}
          showExchangeOptions={showExchangeOptions}
          onSubmit={handleAddTransaction}
        />
      )}

      {dialogs && Boolean(deleteId) && (
        <dialogs.DeleteTransactionDialog
          open={Boolean(deleteId)}
          onCancel={() => setActiveDialog(null)}
          onConfirm={handleConfirmDelete}
          description={deleteDescription}
          deleting={deleting}
        />
      )}

      {dialogs && editDialogOpen && (
        <dialogs.EditTransactionDialog
          open={editDialogOpen}
          onOpenChange={(open) => {
            if (!open) {
              setActiveDialog(null);
              setEditingTransaction(null);
            }
          }}
          isPendingReviewEdit={isPendingReviewEdit}
          editType={editType}
          setEditType={setEditType}
          editAmount={editAmount}
          setEditAmount={setEditAmount}
          editDescription={editDescription}
          setEditDescription={setEditDescription}
          categoryOptions={editCategoryOptions}
          editCategory={editCategory}
          setEditCategory={setEditCategory}
          editCustomCategory={editCustomCategory}
          setEditCustomCategory={setEditCustomCategory}
          editExchangeExpenseId={editExchangeExpenseId}
          setEditExchangeExpenseId={setEditExchangeExpenseId}
          exchangeMessage={exchangeMessage}
          editExchangeExpenseOptions={editExchangeExpenseOptions}
          paymentMethods={profile?.paymentMethods ?? []}
          editMethod={editMethod}
          setEditMethod={setEditMethod}
          canSplit={canSplit}
          editIsSplit={editIsSplit}
          setEditIsSplit={setEditIsSplit}
          editSplitAmount={editSplitAmount}
          setEditSplitAmount={setEditSplitAmount}
          numberClassName={numberClassName}
          editSaving={editSaving}
          loading={loading}
          loadingMore={loadingMore}
          showEditExchangeOptions={showEditExchangeOptions}
          onSubmit={handleUpdateTransaction}
        />
      )}
    </div>
  );
}
