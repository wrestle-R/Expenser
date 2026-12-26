"use client";

import React from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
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
} from "@/components/ui/alert-dialog";
import { Switch } from "@/components/ui/switch";
import {
  ArrowRightLeft,
  CreditCard,
  IndianRupee,
  PiggyBank,
  TrendingDown,
  TrendingUp,
  Zap,
} from "lucide-react";
import { cn } from "@/lib/utils";
import type { ExchangeAwareTransaction } from "@/lib/transaction-analysis";
import { getTransactionDisplayFields } from "@/lib/transaction-review.js";

export interface DialogTransaction {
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

export interface DialogWorkflow {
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

export interface DialogCategoryOption {
  id: string;
  label: string;
  icon: React.ComponentType<{ className?: string }>;
  color: string;
}

export interface OffsettableExpenseOption {
  transaction: ExchangeAwareTransaction;
  remainingAmount: number;
}

const methodConfig = {
  bank: { label: "Bank (UPI)", icon: CreditCard, color: "text-blue-500" },
  cash: { label: "Cash", icon: PiggyBank, color: "text-emerald-500" },
  splitwise: { label: "Splitwise", icon: ArrowRightLeft, color: "text-orange-500" },
};

const expenseOptionDateFormatter = new Intl.DateTimeFormat("en-IN", {
  day: "numeric",
  month: "short",
});

function formatExpenseOptionLabel(
  transaction: Pick<ExchangeAwareTransaction, "_id" | "description" | "category" | "date">,
  remainingAmount: number
) {
  const display = getTransactionDisplayFields({
    description: transaction.description,
    category: transaction.category,
    reviewStatus: "active",
  });
  return `${display.description} • ${display.category} • ${expenseOptionDateFormatter.format(
    new Date(transaction.date || 0)
  )} • ₹${remainingAmount.toFixed(2)} left`;
}

export function AddTransactionDialog(props: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  workflows: DialogWorkflow[];
  applyWorkflow: (wf: DialogWorkflow) => void;
  newType: "income" | "expense";
  setNewType: (t: "income" | "expense") => void;
  newAmount: string;
  setNewAmount: (v: string) => void;
  newDescription: string;
  setNewDescription: (v: string) => void;
  categoryOptions: DialogCategoryOption[];
  newCategory: string;
  setNewCategory: (v: string) => void;
  customCategory: string;
  setCustomCategory: (v: string) => void;
  newExchangeExpenseId: string;
  setNewExchangeExpenseId: (v: string) => void;
  exchangeMessage: string;
  exchangeExpenseOptions: OffsettableExpenseOption[];
  paymentMethods: string[];
  newMethod: string;
  setNewMethod: (v: string) => void;
  canSplit: boolean;
  isSplit: boolean;
  setIsSplit: (v: boolean) => void;
  splitAmount: string;
  setSplitAmount: (v: string) => void;
  numberClassName: string;
  saving: boolean;
  loading: boolean;
  loadingMore: boolean;
  showExchangeOptions: boolean;
  onSubmit: () => void;
}) {
  return (
    <Dialog open={props.open} onOpenChange={props.onOpenChange}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>Add Transaction</DialogTitle>
          <DialogDescription>
            Record a new income or expense transaction.
          </DialogDescription>
        </DialogHeader>

        <div className="space-y-4 pt-2">
          {props.workflows.length > 0 && (
            <div className="pb-3 border-b">
              <Label className="text-xs text-muted-foreground mb-2 block">Quick Select from Workflows</Label>
              <div className="flex gap-2 flex-wrap">
                {props.workflows.slice(0, 3).map((wf) => (
                  <button
                    key={wf._id}
                    type="button"
                    onClick={() => props.applyWorkflow(wf)}
                    className="flex items-center gap-1.5 rounded-lg border px-2.5 py-1.5 text-xs transition-all hover:border-primary hover:bg-primary/5"
                  >
                    <Zap className="size-3 text-primary" />
                    {wf.name}
                  </button>
                ))}
                {props.workflows.length > 3 && (
                  <a
                    href="/dashboard/workflows"
                    className="flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground"
                  >
                    +{props.workflows.length - 3} more
                  </a>
                )}
              </div>
            </div>
          )}

          <div className="flex gap-2 p-1 bg-muted rounded-lg">
            <button
              onClick={() => props.setNewType("expense")}
              className={cn(
                "flex-1 flex items-center justify-center gap-2 py-2 rounded-md text-sm font-medium transition-all",
                props.newType === "expense" ? "bg-background shadow-sm text-foreground" : "text-muted-foreground hover:bg-background/50"
              )}
            >
              <TrendingDown className="size-4 text-red-500" />
              Expense
            </button>
            <button
              onClick={() => props.setNewType("income")}
              className={cn(
                "flex-1 flex items-center justify-center gap-2 py-2 rounded-md text-sm font-medium transition-all",
                props.newType === "income" ? "bg-background shadow-sm text-foreground" : "text-muted-foreground hover:bg-background/50"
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
                value={props.newAmount}
                onChange={(e) => {
                  const val = e.target.value;
                  if (val === "" || (!isNaN(Number(val)) && Number(val) >= 0)) props.setNewAmount(val);
                }}
              />
            </div>
          </div>

          <div className="space-y-2">
            <Label>Description (optional)</Label>
            <Input
              placeholder="What was this for?"
              value={props.newDescription}
              onChange={(e) => props.setNewDescription(e.target.value)}
            />
          </div>

          <div className="space-y-2">
            <Label>Category</Label>
            <div className="grid grid-cols-2 gap-2">
              {props.categoryOptions.map((cat) => {
                const Icon = cat.icon;
                return (
                  <button
                    key={cat.id}
                    type="button"
                    onClick={() => props.setNewCategory(cat.id)}
                    className={cn(
                      "flex items-center gap-2 rounded-lg border-2 px-3 py-2.5 text-sm transition-all",
                      props.newCategory === cat.id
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
            {props.newCategory === "other" && (
              <Input
                placeholder="Enter custom category"
                value={props.customCategory}
                onChange={(e) => props.setCustomCategory(e.target.value)}
                className="mt-2"
              />
            )}
          </div>

          {props.newType === "income" && props.newCategory === "exchange" && (
            <div className="space-y-2">
              <Label>Offsets Expense</Label>
              <select
                className="w-full rounded-md border bg-background px-3 py-2 text-sm"
                value={props.newExchangeExpenseId}
                onChange={(event) => props.setNewExchangeExpenseId(event.target.value)}
              >
                <option value="">{props.exchangeMessage || "Select an expense transaction"}</option>
                {props.exchangeExpenseOptions.map(({ transaction, remainingAmount }) => (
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
              {props.paymentMethods.map((method) => {
                const config = methodConfig[method as keyof typeof methodConfig];
                const Icon = config.icon;
                return (
                  <button
                    key={method}
                    type="button"
                    onClick={() => props.setNewMethod(method)}
                    className={cn(
                      "flex items-center gap-2 rounded-lg border-2 px-3 py-2 text-sm transition-all",
                      props.newMethod === method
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

          {props.canSplit && props.newType === "expense" && (
            <div className="pt-3 border-t space-y-3">
              <div className="flex items-center justify-between">
                <Label className="flex items-center gap-2 cursor-pointer">
                  <ArrowRightLeft className="size-4 text-orange-500" />
                  Split transaction?
                </Label>
                <Switch aria-label="Split transaction" checked={props.isSplit} onCheckedChange={props.setIsSplit} />
              </div>

              {props.isSplit && (
                <div className="bg-orange-500/5 p-3 rounded-lg space-y-3 border border-orange-200/20">
                  <p className="text-xs text-muted-foreground">
                    You paid <span className="font-bold">₹{props.newAmount || "0"}</span> total.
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
                          value={props.splitAmount}
                          onChange={(e) => {
                            const val = e.target.value;
                            if (val === "" || (!isNaN(Number(val)) && Number(val) >= 0)) props.setSplitAmount(val);
                          }}
                        />
                      </div>
                    </div>
                    <div className="space-y-1.5">
                      <Label className="text-xs">Net expense</Label>
                      <div className="h-10 px-3 flex items-center font-bold text-sm bg-background/50 rounded-md border">
                        <span className={props.numberClassName}>₹{(Number(props.newAmount || 0) - Number(props.splitAmount || 0)).toFixed(2)}</span>
                      </div>
                    </div>
                  </div>
                </div>
              )}
            </div>
          )}

          <Button
            className="w-full"
            onClick={props.onSubmit}
            disabled={!props.newAmount || !props.newMethod || props.saving || props.loading || props.loadingMore || Boolean(props.showExchangeOptions && props.exchangeMessage)}
          >
            {props.saving ? "Adding..." : "Add Transaction"}
          </Button>
        </div>
      </DialogContent>
    </Dialog>
  );
}

export function EditTransactionDialog(props: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  isPendingReviewEdit: boolean;
  editType: "income" | "expense";
  setEditType: (t: "income" | "expense") => void;
  editAmount: string;
  setEditAmount: (v: string) => void;
  editDescription: string;
  setEditDescription: (v: string) => void;
  categoryOptions: DialogCategoryOption[];
  editCategory: string;
  setEditCategory: (v: string) => void;
  editCustomCategory: string;
  setEditCustomCategory: (v: string) => void;
  editExchangeExpenseId: string;
  setEditExchangeExpenseId: (v: string) => void;
  exchangeMessage: string;
  editExchangeExpenseOptions: OffsettableExpenseOption[];
  paymentMethods: string[];
  editMethod: string;
  setEditMethod: (v: string) => void;
  canSplit: boolean;
  editIsSplit: boolean;
  setEditIsSplit: (v: boolean) => void;
  editSplitAmount: string;
  setEditSplitAmount: (v: string) => void;
  numberClassName: string;
  editSaving: boolean;
  loading: boolean;
  loadingMore: boolean;
  showEditExchangeOptions: boolean;
  onSubmit: () => void;
}) {
  return (
    <Dialog open={props.open} onOpenChange={props.onOpenChange}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-2xl">
        <DialogHeader>
          <DialogTitle>{props.isPendingReviewEdit ? "Review Transaction" : "Edit Transaction"}</DialogTitle>
          <DialogDescription>
            {props.isPendingReviewEdit
              ? "Choose a category. The description is optional."
              : "Update the transaction details."}
          </DialogDescription>
        </DialogHeader>

        <div className="space-y-4 pt-2">
          {!props.isPendingReviewEdit && (
            <>
              <div className="flex gap-2 p-1 bg-muted rounded-lg">
                <button
                  onClick={() => props.setEditType("expense")}
                  className={cn(
                    "flex-1 flex items-center justify-center gap-2 py-2 rounded-md text-sm font-medium transition-all",
                    props.editType === "expense" ? "bg-background shadow-sm text-foreground" : "text-muted-foreground hover:bg-background/50"
                  )}
                >
                  <TrendingDown className="size-4 text-red-500" />
                  Expense
                </button>
                <button
                  onClick={() => props.setEditType("income")}
                  className={cn(
                    "flex-1 flex items-center justify-center gap-2 py-2 rounded-md text-sm font-medium transition-all",
                    props.editType === "income" ? "bg-background shadow-sm text-foreground" : "text-muted-foreground hover:bg-background/50"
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
                    value={props.editAmount}
                    onChange={(e) => {
                      const val = e.target.value;
                      if (val === "" || (!isNaN(Number(val)) && Number(val) >= 0)) props.setEditAmount(val);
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
              value={props.editDescription}
              onChange={(e) => props.setEditDescription(e.target.value)}
            />
          </div>

          <div className="space-y-2">
            <Label>Category</Label>
            <div className="grid grid-cols-2 gap-2">
              {props.categoryOptions.map((cat) => {
                const Icon = cat.icon;
                return (
                  <button
                    key={cat.id}
                    type="button"
                    onClick={() => props.setEditCategory(cat.id)}
                    className={cn(
                      "flex items-center gap-2 rounded-lg border-2 px-3 py-2.5 text-sm transition-all",
                      props.editCategory === cat.id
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
            {props.editCategory === "other" && (
              <Input
                placeholder="Enter custom category"
                value={props.editCustomCategory}
                onChange={(e) => props.setEditCustomCategory(e.target.value)}
                className="mt-2"
              />
            )}
          </div>

          {!props.isPendingReviewEdit && props.editType === "income" && props.editCategory === "exchange" && (
            <div className="space-y-2">
              <Label>Offsets Expense</Label>
              <select
                className="w-full rounded-md border bg-background px-3 py-2 text-sm"
                value={props.editExchangeExpenseId}
                onChange={(event) => props.setEditExchangeExpenseId(event.target.value)}
              >
                <option value="">{props.exchangeMessage || "Select an expense transaction"}</option>
                {props.editExchangeExpenseOptions.map(({ transaction, remainingAmount }) => (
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

          {!props.isPendingReviewEdit && (
            <div className="space-y-2">
              <Label>Payment Method</Label>
              <div className="flex gap-2 flex-wrap">
                {props.paymentMethods.map((method) => {
                  const config = methodConfig[method as keyof typeof methodConfig];
                  const Icon = config.icon;
                  return (
                    <button
                      key={method}
                      type="button"
                      onClick={() => props.setEditMethod(method)}
                      className={cn(
                        "flex items-center gap-2 rounded-lg border-2 px-3 py-2 text-sm transition-all",
                        props.editMethod === method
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

          {props.canSplit && !props.isPendingReviewEdit && props.editType === "expense" && (
            <div className="pt-3 border-t space-y-3">
              <div className="flex items-center justify-between">
                <Label className="flex items-center gap-2 cursor-pointer">
                  <ArrowRightLeft className="size-4 text-orange-500" />
                  Split transaction?
                </Label>
                <Switch aria-label="Split transaction" checked={props.editIsSplit} onCheckedChange={props.setEditIsSplit} />
              </div>

              {props.editIsSplit && (
                <div className="bg-orange-500/5 p-3 rounded-lg space-y-3 border border-orange-200/20">
                  <p className="text-xs text-muted-foreground">
                    You paid <span className="font-bold">₹{props.editAmount || "0"}</span> total.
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
                          value={props.editSplitAmount}
                          onChange={(e) => {
                            const val = e.target.value;
                            if (val === "" || (!isNaN(Number(val)) && Number(val) >= 0)) props.setEditSplitAmount(val);
                          }}
                        />
                      </div>
                    </div>
                    <div className="space-y-1.5">
                      <Label className="text-xs">Net expense</Label>
                      <div className="h-10 px-3 flex items-center font-bold text-sm bg-background/50 rounded-md border">
                        <span className={props.numberClassName}>₹{(Number(props.editAmount || 0) - Number(props.editSplitAmount || 0)).toFixed(2)}</span>
                      </div>
                    </div>
                  </div>
                </div>
              )}
            </div>
          )}

          <Button
            className="w-full"
            onClick={props.onSubmit}
            disabled={
              props.editSaving || props.loading || props.loadingMore || Boolean(props.showEditExchangeOptions && props.exchangeMessage) ||
              !props.editCategory.trim() ||
              (!props.isPendingReviewEdit && (!props.editAmount || !props.editMethod))
            }
          >
            {props.editSaving ? "Saving..." : props.isPendingReviewEdit ? "Save Review" : "Save Changes"}
          </Button>
        </div>
      </DialogContent>
    </Dialog>
  );
}

export function DeleteTransactionDialog(props: {
  open: boolean;
  onCancel: () => void;
  onConfirm: () => void;
  description: string;
  deleting: boolean;
}) {
  return (
    <AlertDialog open={props.open} onOpenChange={(open) => !open && props.onCancel()}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>Delete Transaction</AlertDialogTitle>
          <AlertDialogDescription>
            Are you sure you want to delete &quot;{props.description}&quot;? This action cannot be undone.
          </AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel onClick={props.onCancel}>Cancel</AlertDialogCancel>
          <AlertDialogAction
            variant="destructive"
            onClick={props.onConfirm}
            disabled={props.deleting}
          >
            {props.deleting ? "Deleting..." : "Delete"}
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
