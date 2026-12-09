"use client";

import { fetchTransactionHistory, fetchTransactionPage } from "@/lib/fetch-transactions.js";

import React, { useEffect, useState, useCallback, useMemo, useRef } from "react";
import { useUserContext } from "@/context/UserContext";
import { useStealthMode } from "@/context/StealthContext";
import { useSearchParams } from "next/navigation";
import { Card } from "@/components/ui/card";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Badge } from "@/components/ui/badge";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Switch } from "@/components/ui/switch";
import {
  CreditCard,
  PiggyBank,
  ArrowRightLeft,
  IndianRupee,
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
  Zap,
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
  type ExchangeAwareTransaction,
  getExpenseOffsetSummary,
  getOffsettableExpenses,
  isExchangeTransaction,
} from "@/lib/transaction-analysis";

interface Transaction {
  _id: string;
  exchangeExpenseId?: string;
  importSource?: string;
  type: "income" | "expense";
  amount: number;
  description: string;
  category: string;
  reviewStatus: "needs_category" | "active";
  paymentMethod: "bank" | "cash" | "splitwise";
  splitAmount?: number;
  date: string;
}

const TRANSACTIONS_PER_BATCH = 50;

interface IWorkflow {
  _id: string;
  userId: string;
  name: string;
  type: "income" | "expense";
  amount?: number;
  description: string;
  category: string;
  paymentMethod: "bank" | "cash" | "splitwise";
  splitAmount?: number;
  createdAt: string;
  updatedAt: string;
}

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

const EXPENSE_CATEGORIES = [
  { id: "food", label: "Food", icon: Utensils, color: "text-orange-600" },
  { id: "transport", label: "Transport", icon: Car, color: "text-blue-600" },
  { id: "shopping", label: "Shopping", icon: ShoppingBag, color: "text-pink-600" },
  { id: "other", label: "Other", icon: MoreHorizontal, color: "text-gray-600" },
  { id: IGNORED_CATEGORY, label: IGNORED_CATEGORY, icon: MoreHorizontal, color: "text-gray-600" },
];

const INCOME_CATEGORIES = [
  { id: "salary", label: "Salary", icon: Briefcase, color: "text-emerald-600" },
  { id: "gift", label: "Gift", icon: Gift, color: "text-violet-600" },
  { id: "exchange", label: "Exchange", icon: ArrowRightLeft, color: "text-sky-600" },
  { id: "other", label: "Other", icon: MoreHorizontal, color: "text-gray-600" },
  { id: IGNORED_CATEGORY, label: IGNORED_CATEGORY, icon: MoreHorizontal, color: "text-gray-600" },
];

type CategoryOption = {
  id: string;
  label: string;
  icon: typeof MoreHorizontal;
  color: string;
};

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
  const [exchangeSnapshot, setExchangeSnapshot] = useState<{ rows: Transaction[]; error?: string } | null>(null);
  const [workflows, setWorkflows] = useState<IWorkflow[]>([]);
  const [userCategories, setUserCategories] = useState<UserCategory[]>([]);
  const [loading, setLoading] = useState(true);
  const [dialogOpen, setDialogOpen] = useState(false);
  
  // Edit dialog state
  const [editDialogOpen, setEditDialogOpen] = useState(false);
  const [editingTransaction, setEditingTransaction] = useState<Transaction | null>(null);
  
  // Delete confirmation state
  const [deleteId, setDeleteId] = useState<string | null>(null);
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
    "transition-all duration-200",
    isStealthMode && "blur-sm select-none"
  );
  const isPendingReviewEdit =
    editingTransaction?.reviewStatus === "needs_category";
  const editCategoryOptions = getCategoriesForType(
    editType,
    userCategories
  ).filter(
    (category) => !isPendingReviewEdit || category.id !== "exchange"
  );
  const transactionMap = useMemo(
    () => new Map([...linkedExpenses, ...transactions].map((transaction) => [transaction._id, transaction])),
    [linkedExpenses, transactions],
  );
  const showExchangeOptions = dialogOpen && newType === "income" && newCategory === "exchange";
  const showEditExchangeOptions = editDialogOpen && editType === "income" && editCategory === "exchange";
  const needsExchangeHistory = showExchangeOptions || showEditExchangeOptions;
  const exchangeRows = exchangeSnapshot?.rows;
  useEffect(() => {
    if (!needsExchangeHistory) return;
    const controller = new AbortController();
    void fetchTransactionHistory<Transaction>(fetch, { signal: controller.signal })
      .then(({ transactions: rows }) => {
        if (!controller.signal.aborted) setExchangeSnapshot({ rows });
      })
      .catch(() => {
        if (!controller.signal.aborted) setExchangeSnapshot({ rows: [], error: "Could not load expenses. Reopen this form to try again." });
      });
    return () => {
      controller.abort();
      setExchangeSnapshot(null);
    };
  }, [needsExchangeHistory]);

  const exchangeExpenseOptions = useMemo(
    () => showExchangeOptions && exchangeRows ? getOffsettableExpenses(exchangeRows) : [],
    [exchangeRows, showExchangeOptions],
  );
  const editExchangeExpenseOptions = useMemo(
    () => showEditExchangeOptions && exchangeRows ? getOffsettableExpenses(exchangeRows, {
      includeExpenseId: editExchangeExpenseId,
      excludeExchangeId: editingTransaction?._id,
    }) : [],
    [exchangeRows, showEditExchangeOptions, editExchangeExpenseId, editingTransaction?._id],
  );
  const exchangeMessage = exchangeSnapshot?.error ?? (exchangeRows ? "" : "Loading expenses…");

  const fetchTransactions = useCallback(async (cursor: string | null = null) => {
    readRequest.current?.abort();
    const controller = new AbortController();
    readRequest.current = controller;
    setListError("");
    if (cursor) setLoadingMore(true);
    else {
      setLoading(true);
      setLoadingMore(false);
    }
    try {
      const page = await fetchTransactionPage<Transaction>({
        limit: TRANSACTIONS_PER_BATCH, cursor, signal: controller.signal, includeExchange: true,
      });
      if (controller.signal.aborted) return;
      setTransactions((current) => {
        if (!cursor) return page.transactions;
        const known = new Set(current.map(({ _id }) => _id));
        return [...current, ...page.transactions.filter(({ _id }) => !known.has(_id))];
      });
      setLinkedExpenses((current) => cursor ? [...current, ...page.linkedExpenses] : page.linkedExpenses);
      setNextCursor(page.nextCursor);
    } catch {
      if (!controller.signal.aborted) setListError(cursor ? "Could not load older transactions." : "Could not load transactions.");
    } finally {
      if (readRequest.current === controller && !controller.signal.aborted) {
        setLoading(false);
        setLoadingMore(false);
      }
    }
  }, []);

  const fetchWorkflows = useCallback(async () => {
    try {
      const res = await fetch("/api/workflows");
      if (res.ok) {
        const data = await res.json();
        setWorkflows(data.workflows);
        console.log("[Transactions] Fetched", data.workflows.length, "workflows");
      } else {
        const data = await res.json().catch(() => null);
        throw new Error(data?.error || `Failed to fetch workflows (${res.status})`);
      }
    } catch (err) {
      console.error("[Transactions] Error fetching workflows:", err);
    }
  }, []);

  const fetchCategories = useCallback(async () => {
    try {
      const res = await fetch("/api/categories");
      if (res.ok) {
        const data = await res.json();
        setUserCategories(data.categories ?? []);
      }
    } catch (err) {
      console.error("[Transactions] Error fetching categories:", err);
    }
  }, []);

  const refreshTransactionPage = useCallback(async () => {
    await fetchTransactions();
  }, [fetchTransactions]);

  useEffect(() => {
    void fetchTransactions();
    void fetchWorkflows();
    void fetchCategories();
    return () => readRequest.current?.abort();
  }, [fetchCategories, fetchTransactions, fetchWorkflows]);

  useEffect(() => {
    if (searchParams.get("new") === "true") {
      setDialogOpen(true);
    }
  }, [searchParams]);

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
    
    const categoryIdsForType = getCategoriesForType(workflow.type, userCategories).map((c) => c.id);
    if (categoryIdsForType.includes(workflow.category.toLowerCase())) {
      setNewCategory(workflow.category.toLowerCase());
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
    setEditingTransaction(txn);
    setEditType(txn.type);
    setEditAmount(txn.amount.toString());
    setEditDescription(txn.description);

    const normalizedCategory = txn.category.trim().toLowerCase();
    if (!normalizedCategory && txn.reviewStatus === "needs_category") {
      setEditCategory("");
      setEditCustomCategory("");
    } else {
      const categoryIdsForType = getCategoriesForType(txn.type, userCategories).map((c) => c.id);
      if (categoryIdsForType.includes(normalizedCategory)) {
        setEditCategory(normalizedCategory);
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
    setEditDialogOpen(true);
  };

  const formatExpenseOptionLabel = (
    transaction: Pick<
      ExchangeAwareTransaction,
      "_id" | "description" | "category" | "date"
    >,
    remainingAmount: number
  ) => {
    const display = getTransactionDisplayFields({
      description: transaction.description,
      category: transaction.category,
      reviewStatus: "active",
    });
    return `${display.description} • ${display.category} • ${new Date(
      transaction.date || 0
    ).toLocaleDateString("en-IN", {
      day: "numeric",
      month: "short",
    })} • ₹${remainingAmount.toFixed(2)} left`;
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
          ? { ...transaction, ...payload } as Transaction
          : transaction
      )
    );
    setEditDialogOpen(false);
    setEditingTransaction(null);

    try {
      const res = await fetch(`/api/transactions?id=${editingTransaction._id}`, {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
      });

      if (res.ok) {
        const data = await res.json();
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
    
    // Validate split amount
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
    setDialogOpen(false);

    try {
      const res = await fetch("/api/transactions", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
      });

      if (res.ok) {
        const data = await res.json();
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
      setTransactions((current) => current.filter((transaction) => transaction._id !== optimisticId));
      console.error("[Transactions] Error adding:", err);
      alert(err instanceof Error ? err.message : "Failed to add transaction");
    } finally {
      setSaving(false);
    }
  };

  const handleConfirmDelete = async () => {
    if (!deleteId || loading || loadingMore) return;
    setDeleting(true);
    const targetId = deleteId;
    const index = transactions.findIndex((transaction) => transaction._id === targetId);
    const removed = transactions[index];
    setTransactions((current) =>
      current.filter((transaction) => transaction._id !== targetId)
    );
    setDeleteId(null);
    try {
      const res = await fetch(`/api/transactions?id=${targetId}`, {
        method: "DELETE",
      });
      if (!res.ok) {
        const data = await res.json().catch(() => null);
        throw new Error(data?.error || "Failed to delete transaction");
      }
    } catch (err) {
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
          <Dialog open={dialogOpen} onOpenChange={setDialogOpen}>
            <DialogTrigger
              render={
                <Button className="w-full sm:w-auto" onClick={resetForm}>
                  <Plus className="size-4 mr-1" />
                  Add Transaction
                </Button>
              }
            />
          <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-2xl">
            <DialogHeader>
              <DialogTitle>Add Transaction</DialogTitle>
              <DialogDescription>
                Record a new income or expense transaction.
              </DialogDescription>
            </DialogHeader>
            
            <div className="space-y-4 pt-2">
              {/* Quick Workflows */}
              {workflows.length > 0 && (
                <div className="pb-3 border-b">
                  <Label className="text-xs text-muted-foreground mb-2 block">Quick Select from Workflows</Label>
                  <div className="flex gap-2 flex-wrap">
                    {workflows.slice(0, 3).map((wf) => (
                      <button
                        key={wf._id}
                        type="button"
                        onClick={() => applyWorkflow(wf)}
                        className="flex items-center gap-1.5 rounded-lg border px-2.5 py-1.5 text-xs transition-all hover:border-primary hover:bg-primary/5"
                      >
                        <Zap className="size-3 text-primary" />
                        {wf.name}
                      </button>
                    ))}
                    {workflows.length > 3 && (
                      <a
                        href="/dashboard/workflows"
                        className="flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground"
                      >
                        +{workflows.length - 3} more
                      </a>
                    )}
                  </div>
                </div>
              )}

              {/* Type toggle */}
              <div className="flex gap-2 p-1 bg-muted rounded-lg">
                <button
                  onClick={() => setNewType("expense")}
                  className={cn(
                    "flex-1 flex items-center justify-center gap-2 py-2 rounded-md text-sm font-medium transition-all",
                    newType === "expense" ? "bg-background shadow-sm text-foreground" : "text-muted-foreground hover:bg-background/50"
                  )}
                >
                  <TrendingDown className="size-4 text-red-500" />
                  Expense
                </button>
                <button
                  onClick={() => setNewType("income")}
                  className={cn(
                    "flex-1 flex items-center justify-center gap-2 py-2 rounded-md text-sm font-medium transition-all",
                    newType === "income" ? "bg-background shadow-sm text-foreground" : "text-muted-foreground hover:bg-background/50"
                  )}
                >
                  <TrendingUp className="size-4 text-green-500" />
                  Income
                </button>
              </div>

              <div className="space-y-2">
                <Label>Amount</Label>
                <div className="relative">
                  <IndianRupee className="absolute left-3 top-2.5 size-4 text-muted-foreground" />
                  <Input
                    placeholder="0.00"
                    type="number"
                    min="0"
                    step="any"
                    className="pl-9 [appearance:textfield] [&::-webkit-outer-spin-button]:appearance-none [&::-webkit-inner-spin-button]:appearance-none"
                    value={newAmount}
                    onChange={(e) => {
                      const val = e.target.value;
                      if (val === "" || !isNaN(Number(val)) && Number(val) >= 0) setNewAmount(val);
                    }}
                  />
                </div>
              </div>

              <div className="space-y-2">
                <Label>Description (optional)</Label>
                <Input
                  placeholder="What was this for?"
                  value={newDescription}
                  onChange={(e) => setNewDescription(e.target.value)}
                />
              </div>

              <div className="space-y-2">
                <Label>Category</Label>
                <div className="grid grid-cols-2 gap-2">
                  {getCategoriesForType(newType, userCategories).map((cat) => {
                    const Icon = cat.icon;
                    return (
                      <button
                        key={cat.id}
                        type="button"
                        onClick={() => setNewCategory(cat.id)}
                        className={cn(
                          "flex items-center gap-2 rounded-lg border-2 px-3 py-2.5 text-sm transition-all",
                          newCategory === cat.id
                            ? "border-primary bg-primary/5"
                            : "border-border hover:border-primary/50"
                        )}
                      >
                        <Icon className={`size-4 ${cat.color}`} />
                        {cat.label}
                      </button>
                    );
                  })}
                </div>
                {newCategory === "other" && (
                  <Input
                    placeholder="Enter custom category"
                    value={customCategory}
                    onChange={(e) => setCustomCategory(e.target.value)}
                    className="mt-2"
                  />
                )}
              </div>

              {newType === "income" && newCategory === "exchange" && (
                <div className="space-y-2">
                  <Label>Offsets Expense</Label>
                  <select
                    className="w-full rounded-md border bg-background px-3 py-2 text-sm"
                    value={newExchangeExpenseId}
                    onChange={(event) => setNewExchangeExpenseId(event.target.value)}
                  >
                    <option value="">{exchangeMessage || "Select an expense transaction"}</option>
                    {exchangeExpenseOptions.map(({ transaction, remainingAmount }) => (
                      <option key={transaction._id} value={transaction._id}>
                        {formatExpenseOptionLabel(transaction, remainingAmount)}
                      </option>
                    ))}
                  </select>
                  <p className="text-xs text-muted-foreground">
                    Exchange income reduces the selected expense in analysis only.
                  </p>
                </div>
              )}

              <div className="space-y-2">
                <Label>Payment Method</Label>
                <div className="flex gap-2 flex-wrap">
                  {profile?.paymentMethods.map((method) => {
                    const config = methodConfig[method as keyof typeof methodConfig];
                    const Icon = config.icon;
                    return (
                      <button
                        key={method}
                        type="button"
                        onClick={() => setNewMethod(method)}
                        className={cn(
                          "flex items-center gap-2 rounded-lg border-2 px-3 py-2 text-sm transition-all",
                          newMethod === method
                            ? "border-primary bg-primary/5"
                            : "border-border hover:border-primary/50"
                        )}
                      >
                        <Icon className={`size-4 ${config.color}`} />
                        {config.label}
                      </button>
                    );
                  })}
                </div>
              </div>

              {canSplit && newType === "expense" && (
                <div className="pt-3 border-t space-y-3">
                  <div className="flex items-center justify-between">
                    <Label className="flex items-center gap-2 cursor-pointer">
                      <ArrowRightLeft className="size-4 text-orange-500" />
                      Split transaction?
                    </Label>
                    <Switch aria-label="Split transaction" checked={isSplit} onCheckedChange={setIsSplit} />
                  </div>

                  {isSplit && (
                    <div className="bg-orange-500/5 p-3 rounded-lg space-y-3 border border-orange-200/20">
                      <p className="text-xs text-muted-foreground">
                        You paid <span className="font-bold">₹{newAmount || "0"}</span> total.
                        How much is owed back to you?
                      </p>
                      <div className="grid grid-cols-2 gap-3">
                        <div className="space-y-1.5">
                          <Label className="text-xs">Owed to you</Label>
                          <div className="relative">
                            <IndianRupee className="absolute left-3 top-2.5 size-4 text-orange-500" />
                            <Input
                              className="pl-9 border-orange-200/30 [appearance:textfield] [&::-webkit-outer-spin-button]:appearance-none [&::-webkit-inner-spin-button]:appearance-none"
                              placeholder="0.00"
                              type="number"
                              min="0"
                              step="any"
                              value={splitAmount}
                              onChange={(e) => {
                                const val = e.target.value;
                                if (val === "" || (!isNaN(Number(val)) && Number(val) >= 0)) setSplitAmount(val);
                              }}
                            />
                          </div>
                        </div>
                        <div className="space-y-1.5">
                          <Label className="text-xs">Net expense</Label>
                          <div className="h-10 px-3 flex items-center font-bold text-sm bg-background/50 rounded-md border">
                            <span className={numberClassName}>₹{(Number(newAmount || 0) - Number(splitAmount || 0)).toFixed(2)}</span>
                          </div>
                        </div>
                      </div>
                    </div>
                  )}
                </div>
              )}

              <Button
                className="w-full"
                onClick={handleAddTransaction}
                disabled={!newAmount || !newMethod || saving || loading || loadingMore || Boolean(showExchangeOptions && exchangeMessage)}
              >
                {saving ? "Adding..." : "Add Transaction"}
              </Button>
            </div>
          </DialogContent>
          </Dialog>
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
              return (
                <div
                  key={txn._id}
                  className="flex items-start gap-3 p-4 transition-colors hover:bg-muted/30 sm:items-center sm:justify-between"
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
                        <Badge variant="secondary" className="text-xs">
                          {config.label}
                        </Badge>
                        {display.category && display.category !== "General" && (
                          <Badge variant="outline" className="max-w-full text-xs" title={display.category}>
                            <span className="truncate">{display.category}</span>
                          </Badge>
                        )}
                        {linkedExpenseDisplay && (
                          <Badge variant="outline" className="max-w-full text-xs" title={`Offsets ${linkedExpenseDisplay.category}`}>
                            <span className="truncate">Offsets {linkedExpenseDisplay.category}</span>
                          </Badge>
                        )}
                        <span className="hidden text-xs text-muted-foreground sm:inline">
                          {new Date(txn.date).toLocaleDateString("en-IN", {
                            day: "numeric",
                            month: "short",
                            year: "numeric",
                          })}
                        </span>
                      </div>
                    </div>
                  </div>
                  <div className="flex shrink-0 items-start gap-2 sm:items-center">
                    <div className="min-w-[4.5rem] text-right sm:min-w-0">
                        <p className="text-[11px] text-muted-foreground sm:hidden">
                          {new Date(txn.date).toLocaleDateString("en-IN", {
                            day: "numeric",
                            month: "short",
                            year: "numeric",
                          })}
                        </p>
                        <p
                          className={`flex items-center justify-end gap-0.5 font-semibold ${
                            txn.type === "income"
                              ? "text-emerald-500"
                              : "text-red-500"
                          }`}
                        >
                          {txn.type === "income" ? "+" : "-"}
                          <IndianRupee className="size-3.5" />
                          <span className={numberClassName}>{txn.amount.toLocaleString("en-IN")}</span>
                        </p>
                        {(txn.splitAmount || 0) > 0 && (
                            <p className="flex items-center justify-end gap-1 text-[10px] text-orange-500">
                                <ArrowRightLeft className="size-2.5" />
                                Gets back <span className={numberClassName}>₹{txn.splitAmount}</span>
                            </p>
                        )}
                    </div>
                    <div className="flex shrink-0 items-center gap-1 self-stretch">
                      {/* Edit Button */}
                      <Button
                        variant="ghost"
                        size="icon"
                        aria-label="Edit transaction"
                        className="size-8 text-muted-foreground hover:text-primary"
                        onClick={() => handleEditClick(txn)}
                      >
                        <Pencil className="size-3.5" />
                      </Button>
                      {/* Delete Button with Confirmation */}
                      <AlertDialog open={deleteId === txn._id} onOpenChange={(open) => !open && setDeleteId(null)}>
                        <AlertDialogTrigger render={
                          <Button
                            variant="ghost"
                            size="icon"
                            aria-label="Delete transaction"
                            className="size-8 text-muted-foreground hover:text-destructive"
                            onClick={() => setDeleteId(txn._id)}
                          >
                            <Trash2 className="size-3.5" />
                          </Button>
                        } />
                        <AlertDialogContent>
                          <AlertDialogHeader>
                            <AlertDialogTitle>Delete Transaction</AlertDialogTitle>
                            <AlertDialogDescription>
                              Are you sure you want to delete &quot;{display.description}&quot;? This action cannot be undone.
                            </AlertDialogDescription>
                          </AlertDialogHeader>
                          <AlertDialogFooter>
                            <AlertDialogCancel onClick={() => setDeleteId(null)}>Cancel</AlertDialogCancel>
                            <AlertDialogAction 
                              variant="destructive" 
                              onClick={handleConfirmDelete}
                              disabled={deleting}
                            >
                              {deleting ? "Deleting..." : "Delete"}
                            </AlertDialogAction>
                          </AlertDialogFooter>
                        </AlertDialogContent>
                      </AlertDialog>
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

      {/* Edit Transaction Dialog */}
      <Dialog open={editDialogOpen} onOpenChange={(open) => {
        setEditDialogOpen(open);
        if (!open) setEditingTransaction(null);
      }}>
        <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-2xl">
          <DialogHeader>
            <DialogTitle>{isPendingReviewEdit ? "Review Transaction" : "Edit Transaction"}</DialogTitle>
            <DialogDescription>
              {isPendingReviewEdit
                ? "Choose a category. The description is optional."
                : "Update the transaction details."}
            </DialogDescription>
          </DialogHeader>
          
          <div className="space-y-4 pt-2">
            {!isPendingReviewEdit && (
              <>
                {/* Type toggle */}
                <div className="flex gap-2 p-1 bg-muted rounded-lg">
              <button
                onClick={() => setEditType("expense")}
                className={cn(
                  "flex-1 flex items-center justify-center gap-2 py-2 rounded-md text-sm font-medium transition-all",
                  editType === "expense" ? "bg-background shadow-sm text-foreground" : "text-muted-foreground hover:bg-background/50"
                )}
              >
                <TrendingDown className="size-4 text-red-500" />
                Expense
              </button>
              <button
                onClick={() => setEditType("income")}
                className={cn(
                  "flex-1 flex items-center justify-center gap-2 py-2 rounded-md text-sm font-medium transition-all",
                  editType === "income" ? "bg-background shadow-sm text-foreground" : "text-muted-foreground hover:bg-background/50"
                )}
              >
                <TrendingUp className="size-4 text-green-500" />
                Income
              </button>
                </div>

                <div className="space-y-2">
                  <Label>Amount</Label>
                  <div className="relative">
                <IndianRupee className="absolute left-3 top-2.5 size-4 text-muted-foreground" />
                <Input
                  placeholder="0.00"
                  type="number"
                  min="0"
                  step="any"
                  className="pl-9 [appearance:textfield] [&::-webkit-outer-spin-button]:appearance-none [&::-webkit-inner-spin-button]:appearance-none"
                  value={editAmount}
                  onChange={(e) => {
                    const val = e.target.value;
                    if (val === "" || (!isNaN(Number(val)) && Number(val) >= 0)) setEditAmount(val);
                  }}
                />
                  </div>
                </div>
              </>
            )}

            <div className="space-y-2">
              <Label>Description (optional)</Label>
              <Input
                placeholder="What was this for?"
                value={editDescription}
                onChange={(e) => setEditDescription(e.target.value)}
              />
            </div>

            <div className="space-y-2">
              <Label>Category</Label>
              <div className="grid grid-cols-2 gap-2">
                {editCategoryOptions.map((cat) => {
                  const Icon = cat.icon;
                  return (
                    <button
                      key={cat.id}
                      type="button"
                      onClick={() => setEditCategory(cat.id)}
                      className={cn(
                        "flex items-center gap-2 rounded-lg border-2 px-3 py-2.5 text-sm transition-all",
                        editCategory === cat.id
                          ? "border-primary bg-primary/5"
                          : "border-border hover:border-primary/50"
                      )}
                    >
                      <Icon className={`size-4 ${cat.color}`} />
                      {cat.label}
                    </button>
                  );
                })}
              </div>
              {editCategory === "other" && (
                <Input
                  placeholder="Enter custom category"
                  value={editCustomCategory}
                  onChange={(e) => setEditCustomCategory(e.target.value)}
                  className="mt-2"
                />
              )}
            </div>

            {!isPendingReviewEdit && editType === "income" && editCategory === "exchange" && (
              <div className="space-y-2">
                <Label>Offsets Expense</Label>
                <select
                  className="w-full rounded-md border bg-background px-3 py-2 text-sm"
                  value={editExchangeExpenseId}
                  onChange={(event) => setEditExchangeExpenseId(event.target.value)}
                >
                  <option value="">{exchangeMessage || "Select an expense transaction"}</option>
                  {editExchangeExpenseOptions.map(({ transaction, remainingAmount }) => (
                    <option key={transaction._id} value={transaction._id}>
                      {formatExpenseOptionLabel(transaction, remainingAmount)}
                    </option>
                  ))}
                </select>
                <p className="text-xs text-muted-foreground">
                  Choose which expense this exchange income should offset in analysis.
                </p>
              </div>
            )}

            {!isPendingReviewEdit && (
              <div className="space-y-2">
              <Label>Payment Method</Label>
              <div className="flex gap-2 flex-wrap">
                {profile?.paymentMethods.map((method) => {
                  const config = methodConfig[method as keyof typeof methodConfig];
                  const Icon = config.icon;
                  return (
                    <button
                      key={method}
                      type="button"
                      onClick={() => setEditMethod(method)}
                      className={cn(
                        "flex items-center gap-2 rounded-lg border-2 px-3 py-2 text-sm transition-all",
                        editMethod === method
                          ? "border-primary bg-primary/5"
                          : "border-border hover:border-primary/50"
                      )}
                    >
                      <Icon className={`size-4 ${config.color}`} />
                      {config.label}
                    </button>
                  );
                })}
              </div>
              </div>
            )}

            {canSplit && !isPendingReviewEdit && editType === "expense" && (
              <div className="pt-3 border-t space-y-3">
                <div className="flex items-center justify-between">
                  <Label className="flex items-center gap-2 cursor-pointer">
                    <ArrowRightLeft className="size-4 text-orange-500" />
                    Split transaction?
                  </Label>
                  <Switch aria-label="Split transaction" checked={editIsSplit} onCheckedChange={setEditIsSplit} />
                </div>

                {editIsSplit && (
                  <div className="bg-orange-500/5 p-3 rounded-lg space-y-3 border border-orange-200/20">
                    <p className="text-xs text-muted-foreground">
                      You paid <span className="font-bold">₹{editAmount || "0"}</span> total.
                      How much is owed back to you?
                    </p>
                    <div className="grid grid-cols-2 gap-3">
                      <div className="space-y-1.5">
                        <Label className="text-xs">Owed to you</Label>
                        <div className="relative">
                          <IndianRupee className="absolute left-3 top-2.5 size-4 text-orange-500" />
                          <Input
                            className="pl-9 border-orange-200/30 [appearance:textfield] [&::-webkit-outer-spin-button]:appearance-none [&::-webkit-inner-spin-button]:appearance-none"
                            placeholder="0.00"
                            type="number"
                            min="0"
                            step="any"
                            value={editSplitAmount}
                            onChange={(e) => {
                              const val = e.target.value;
                              if (val === "" || (!isNaN(Number(val)) && Number(val) >= 0)) setEditSplitAmount(val);
                            }}
                          />
                        </div>
                      </div>
                      <div className="space-y-1.5">
                        <Label className="text-xs">Net expense</Label>
                        <div className="h-10 px-3 flex items-center font-bold text-sm bg-background/50 rounded-md border">
                          <span className={numberClassName}>₹{(Number(editAmount || 0) - Number(editSplitAmount || 0)).toFixed(2)}</span>
                        </div>
                      </div>
                    </div>
                  </div>
                )}
              </div>
            )}

            <Button
              className="w-full"
              onClick={handleUpdateTransaction}
              disabled={
                editSaving || loading || loadingMore || Boolean(showEditExchangeOptions && exchangeMessage) ||
                !editCategory.trim() ||
                (!isPendingReviewEdit && (!editAmount || !editMethod))
              }
            >
              {editSaving ? "Saving..." : isPendingReviewEdit ? "Save Review" : "Save Changes"}
            </Button>
          </div>
        </DialogContent>
      </Dialog>
    </div>
  );
}
