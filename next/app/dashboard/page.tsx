"use client";

import { fetchTransactionPage } from "@/lib/fetch-transactions.js";
import { consumePrefetchedRecentTransactions } from "@/lib/dashboard-data-prefetch";

import { ScheduledReminders } from "@/components/workflows/scheduled-reminders";
import React, { useCallback, useEffect, useRef, useState } from "react";
import { useUserContext } from "@/context/UserContext";
import { useStealthMode } from "@/context/StealthContext";
import { Card } from "@/components/ui/card";
import { Button } from "@/components/ui/button";
import {
  CreditCard,
  PiggyBank,
  ArrowRightLeft,
  IndianRupee,
  TrendingUp,
  TrendingDown,
  Plus,
} from "lucide-react";
import { AuthNavLink } from "@/components/auth-nav-link";
import { cn } from "@/lib/utils";
import { getTransactionDisplayFields } from "@/lib/transaction-review.js";

const recentDateFormatter = new Intl.DateTimeFormat("en-IN", {
  day: "numeric",
  month: "short",
});
const numberFormatter = new Intl.NumberFormat("en-IN");

interface Transaction {
  _id: string;
  type: "income" | "expense";
  amount: number;
  description: string;
  category: string;
  reviewStatus: "needs_category" | "active";
  paymentMethod: "bank" | "cash" | "splitwise";
  date: string;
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

export default function DashboardPage() {
  const { profile, error, refreshProfile } = useUserContext();
  const { isStealthMode } = useStealthMode();
  const [transactions, setTransactions] = useState<Transaction[]>([]);
  const [loadingTxns, setLoadingTxns] = useState(true);
  const fetchAbortRef = useRef<AbortController | null>(null);

  const fetchTransactions = useCallback(async (usePrefetch = false) => {
    fetchAbortRef.current?.abort();
    const controller = new AbortController();
    fetchAbortRef.current = controller;
    try {
      const promise = usePrefetch
        ? (consumePrefetchedRecentTransactions<Transaction>() ??
            fetchTransactionPage<Transaction>({ limit: 5, signal: controller.signal }).then((p) => p.transactions))
        : fetchTransactionPage<Transaction>({ limit: 5, signal: controller.signal }).then((p) => p.transactions);
      const rows = await promise;
      if (!controller.signal.aborted) {
        setTransactions(rows);
      }
    }
    catch (error) {
      if (!controller.signal.aborted) {
        console.error("[Dashboard] Error fetching transactions:", error);
      }
    }
    finally {
      if (fetchAbortRef.current === controller && !controller.signal.aborted) {
        setLoadingTxns(false);
      }
    }
  }, []);
  useEffect(() => {
    void fetchTransactions(true);
    return () => fetchAbortRef.current?.abort();
  }, [fetchTransactions]);
  const refreshScheduled = useCallback(() => { void fetchTransactions(false); void refreshProfile(); }, [fetchTransactions,refreshProfile]);


  if (!profile && error) {
    return (
      <Card className="items-start gap-3 p-6">
        <p role="alert">{error}</p>
        <Button variant="outline" onClick={() => void refreshProfile()}>Try again</Button>
      </Card>
    );
  }
  if (!profile) {
    return (
      <div className="space-y-6">
        <div className="h-8 w-48 animate-pulse rounded bg-muted" />
        <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
          {[1, 2, 3].map((i) => (
            <div key={i} className="h-32 animate-pulse rounded-xl bg-muted" />
          ))}
        </div>
      </div>
    );
  }

  const totalBalance =
    (profile.paymentMethods.includes("bank") ? profile.balances.bank : 0) +
    (profile.paymentMethods.includes("cash") ? profile.balances.cash : 0) +
    (profile.paymentMethods.includes("splitwise") ? profile.balances.splitwise : 0);

  const recentTransactions = transactions;

  const numberClassName = cn(
    "transition-all duration-200",
    isStealthMode && "blur-sm select-none"
  );

  return (
    <div className="space-y-6">
      {/* Greeting */}
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div data-tutorial-target="dashboard-welcome">
          <h1 className="break-words text-2xl font-bold">
            Welcome back, {profile.name.split(" ")[0]}!
          </h1>
          <p className="text-muted-foreground">
            Here&apos;s your financial overview
          </p>
        </div>
        <Button render={<AuthNavLink href="/dashboard/transactions?new=true" />} nativeButton={false}>
            <Plus className="size-4 mr-1" />
            Add Transaction
        </Button>
      </div>

      <ScheduledReminders onChange={refreshScheduled} />

      {/* Total Balance Card */}
      <Card className="rounded-[1.4rem] p-6">
        <div className="flex items-center justify-between">
          <div>
            <p className="text-sm text-muted-foreground font-medium">
              Total Balance
            </p>
            <p className="text-4xl font-bold mt-1 flex items-center gap-1">
              <IndianRupee className="size-8" />
              <span className={numberClassName}>{numberFormatter.format(totalBalance)}</span>
            </p>
          </div>
          <div className="text-right">
            <p className="text-xs text-muted-foreground">
              Across {profile.paymentMethods.length} method
              {profile.paymentMethods.length !== 1 ? "s" : ""}
            </p>
          </div>
        </div>
      </Card>

      {/* Balance Cards - only show selected methods */}
      <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
        {profile.paymentMethods.map((method) => {
          const config = methodConfig[method as keyof typeof methodConfig];
          const balance = profile.balances[method as keyof typeof profile.balances] || 0;
          return (
            <Card key={method} className="rounded-[1.4rem] p-5">
              <div className="flex items-center gap-3 mb-3">
                <div className={`rounded-lg p-2.5 ${config.bg}`}>
                  <config.icon className={`size-5 ${config.color}`} />
                </div>
                <span className="font-medium">{config.label}</span>
              </div>
              <p className="text-2xl font-bold flex items-center gap-0.5">
                <IndianRupee className="size-5" />
                <span className={numberClassName}>{numberFormatter.format(balance)}</span>
              </p>
            </Card>
          );
        })}
      </div>

      {/* Recent Transactions */}
      <div>
        <div className="flex items-center justify-between mb-4">
          <h2 className="text-lg font-semibold">Recent Transactions</h2>
          <Button variant="ghost" size="sm" render={<AuthNavLink href="/dashboard/transactions" />} nativeButton={false}>View All</Button>
        </div>
        <Card className="rounded-[1.4rem]">
          {loadingTxns ? (
            <div className="p-6 space-y-3">
              {[1, 2, 3].map((i) => (
                <div key={i} className="h-12 animate-pulse rounded bg-muted" />
              ))}
            </div>
          ) : recentTransactions.length === 0 ? (
            <div className="p-6 text-center text-muted-foreground">
              <p>No transactions yet.</p>
              <Button className="mt-3" size="sm" render={<AuthNavLink href="/dashboard/transactions?new=true" />} nativeButton={false}>
                  Add your first transaction
              </Button>
            </div>
          ) : (
            <div className="divide-y">
              {recentTransactions.map((txn) => {
                const config = methodConfig[txn.paymentMethod];
                const display = getTransactionDisplayFields(txn);
                return (
                  <div
                    key={txn._id}
                    className="flex items-center justify-between gap-3 p-4"
                  >
                    <div className="flex min-w-0 items-center gap-3">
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
                      <div className="min-w-0">
                        <p className="break-words text-sm font-medium">
                          {display.description}
                        </p>
                        <p className="text-xs text-muted-foreground">
                          {config.label} &middot;{" "}
                          {recentDateFormatter.format(new Date(txn.date))}
                        </p>
                        {txn.reviewStatus === "needs_category" && (
                          <p className="text-xs text-amber-600">Choose category</p>
                        )}
                      </div>
                    </div>
                    <p
                      className={`flex shrink-0 items-center gap-0.5 font-semibold ${
                        txn.type === "income"
                          ? "text-emerald-500"
                          : "text-red-500"
                      }`}
                    >
                      {txn.type === "income" ? "+" : "-"}
                      <IndianRupee className="size-3.5" />
                      <span className={numberClassName}>{numberFormatter.format(txn.amount)}</span>
                    </p>
                  </div>
                );
              })}
            </div>
          )}
        </Card>
      </div>
    </div>
  );
}
