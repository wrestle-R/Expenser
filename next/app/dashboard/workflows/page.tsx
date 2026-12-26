"use client";

import React, { useState, useEffect, useCallback, useRef } from "react";
import dynamic from "next/dynamic";
import { useUserContext } from "@/context/UserContext";
import { useStealthMode } from "@/context/StealthContext";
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
  Workflow,
  Zap,
  ShoppingBag,
  Utensils,
  Car,
  MoreHorizontal,
  Briefcase,
  Gift,
} from "lucide-react";
import { cn } from "@/lib/utils";
import { IGNORED_CATEGORY } from "@/lib/transaction-category.js";
import { clearDashboardDataPrefetch } from "@/lib/dashboard-data-prefetch";
import {
  getAuthSessionGeneration,
  isAuthSessionGenerationCurrent,
  notifyAuthUnauthorized,
} from "@/lib/auth-session-cookie";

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

function getCategoriesForType(type: "income" | "expense") {
  return type === "income" ? INCOME_CATEGORIES : EXPENSE_CATEGORIES;
}

import { describeWorkflowSchedule, parseWorkflowSchedule, type WorkflowSchedule } from "@/lib/workflow-schedule";

const ScheduleEditor = dynamic(
  () => import("@/components/workflows/schedule-editor").then((m) => m.ScheduleEditor),
  { ssr: false }
);

interface IWorkflow {
  schedule?: WorkflowSchedule | null;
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

export default function WorkflowsPage() {
  const { profile } = useUserContext();
  const canSplit = profile?.paymentMethods.includes("splitwise") ?? false;
  const { isStealthMode } = useStealthMode();
  const [workflows, setWorkflows] = useState<IWorkflow[]>([]);
  const [loading, setLoading] = useState(true);
  const [dialogOpen, setDialogOpen] = useState(false);

  // Workflow form
  const [workflowName, setWorkflowName] = useState("");
  const [newType, setNewType] = useState<"income" | "expense">("expense");
  const [newAmount, setNewAmount] = useState("");
  const [newDescription, setNewDescription] = useState("");
  const [newCategory, setNewCategory] = useState("");
  const [customCategory, setCustomCategory] = useState("");
  const [newMethod, setNewMethod] = useState("");
  const [isSplit, setIsSplit] = useState(false);
  const [splitAmount, setSplitAmount] = useState("");
  const [saving, setSaving] = useState(false);
  const savingRef = useRef(false);
  const requestId = useRef("");
  const [editingId,setEditingId] = useState<string|null>(null);
  const [schedule, setSchedule] = useState<WorkflowSchedule | null>(null);
  const [saveError, setSaveError] = useState("");

  const numberClassName = cn(
    "transition-all duration-200",
    isStealthMode && "blur-sm select-none"
  );

  const fetchWorkflows = useCallback(async (
    generation = getAuthSessionGeneration()
  ) => {
    if (!isAuthSessionGenerationCurrent(generation)) return;
    try {
      const requestGeneration = getAuthSessionGeneration();
      if (requestGeneration.id !== generation.id) return;
      const res = await fetch("/api/workflows");
      if (!isAuthSessionGenerationCurrent(generation)) return;
      if (res.status === 401) {
        if (notifyAuthUnauthorized(requestGeneration)) clearDashboardDataPrefetch();
        return;
      }
      if (res.ok) {
        const data = await res.json();
        if (!isAuthSessionGenerationCurrent(generation)) return;
        setWorkflows(data.workflows);
      } else {
        const data = await res.json().catch(() => null);
        throw new Error(data?.error || `Failed to fetch workflows (${res.status})`);
      }
    } catch (err) {
      if (!isAuthSessionGenerationCurrent(generation)) return;
      console.error("[Workflows] Error fetching:", err);
    } finally {
      if (isAuthSessionGenerationCurrent(generation)) setLoading(false);
    }
  }, []);

  useEffect(() => {
    fetchWorkflows();
  }, [fetchWorkflows]);

  useEffect(() => {
    if (profile?.paymentMethods.length && !newMethod) {
      setNewMethod(profile.paymentMethods[0]);
    }
  }, [profile, newMethod]);

  useEffect(() => {
    const validIds = getCategoriesForType(newType).map((category) => category.id);
    if (newCategory && !validIds.includes(newCategory)) {
      setNewCategory("other");
    }
  }, [newType, newCategory]);

  const resetForm = () => {
    requestId.current = "";
    setEditingId(null);
    setSchedule(null);
    setSaveError("");
    setWorkflowName("");
    setNewType("expense");
    setNewAmount("");
    setNewDescription("");
    setNewCategory("");
    setCustomCategory("");
    setNewMethod("");
    setIsSplit(false);
    setSplitAmount("");
  };

  const handleSaveWorkflow = async () => {
    if (!workflowName.trim() || !newMethod || savingRef.current) return;
    const generation = getAuthSessionGeneration();
    savingRef.current = true;
    requestId.current ||= crypto.randomUUID();
    setSaving(true);

    const finalCategory = newCategory === "other" && customCategory ? customCategory : newCategory;

    const workflowData = {
      clientRequestId: requestId.current,
      name: workflowName.trim(),
      type: newType,
      amount: newAmount ? Number(newAmount) : 0,
      description: newDescription.trim(),
      category: finalCategory || "General",
      paymentMethod: newMethod,
      splitAmount: newType === "income" ? 0 : canSplit ? (isSplit ? Number(splitAmount) : 0) : (workflows.find(item=>item._id===editingId)?.splitAmount ?? 0),
    };

    try {
      setSaveError("");
      parseWorkflowSchedule(schedule, workflowData.amount);
      const requestGeneration = getAuthSessionGeneration();
      if (requestGeneration.id !== generation.id) return;
      const res = await fetch(editingId ? `/api/workflows?id=${editingId}` : "/api/workflows", {
        method: editingId ? "PUT" : "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({...workflowData, schedule}),
      });

      if (!isAuthSessionGenerationCurrent(generation)) return;
      if (res.status === 401) {
        if (notifyAuthUnauthorized(requestGeneration)) clearDashboardDataPrefetch();
        return;
      }
      if (!res.ok) {
        const data = await res.json();
        if (!isAuthSessionGenerationCurrent(generation)) return;
        throw new Error(data.error || "Could not save workflow");
      }
      if (res.ok) {
        clearDashboardDataPrefetch();
        resetForm();
        setDialogOpen(false);
        await fetchWorkflows(generation);
      }
    } catch (err) {
      if (!isAuthSessionGenerationCurrent(generation)) return;
      setSaveError(err instanceof Error ? err.message : "Could not save workflow");
    } finally {
      savingRef.current = false;
      setSaving(false);
    }
  };

  const handleDeleteWorkflow = async (id: string) => {
    const generation = getAuthSessionGeneration();
    try {
      const requestGeneration = getAuthSessionGeneration();
      if (requestGeneration.id !== generation.id) return;
      const res = await fetch(`/api/workflows?id=${id}`, {
        method: "DELETE",
      });

      if (!isAuthSessionGenerationCurrent(generation)) return;
      if (res.status === 401) {
        if (notifyAuthUnauthorized(requestGeneration)) clearDashboardDataPrefetch();
        return;
      }
      if (res.ok) {
        clearDashboardDataPrefetch();
        await fetchWorkflows(generation);
      }
    } catch (err) {
      if (!isAuthSessionGenerationCurrent(generation)) return;
      console.error("[Workflows] Error deleting workflow:", err);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold">Workflows</h1>
          <p className="text-muted-foreground">
            Create and manage transaction templates
          </p>
        </div>
        <Dialog open={dialogOpen} onOpenChange={setDialogOpen}>
          <DialogTrigger
            render={
              <Button onClick={resetForm}>
                <Plus className="size-4 mr-1" />
                Create Workflow
              </Button>
            }
          />
          <DialogContent className="max-h-[calc(100dvh-2rem)] overflow-y-auto sm:max-w-xl">
            <DialogHeader>
              <DialogTitle>{editingId ? "Edit Workflow" : "Create Workflow"}</DialogTitle>
              <DialogDescription>
                Save a shortcut, or set it to repeat on your schedule.
              </DialogDescription>
            </DialogHeader>

            <div className="space-y-4 pt-2">
              <div className="space-y-2">
                <Label>Workflow Name</Label>
                <Input
                  placeholder="e.g., Daily Rickshaw, Lunch"
                  value={workflowName}
                  onChange={(e) => setWorkflowName(e.target.value)}
                />
              </div>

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
                <Label>{schedule ? "Amount" : "Amount (optional)"}</Label>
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
                      if (val === "" || (!isNaN(Number(val)) && Number(val) >= 0)) setNewAmount(val);
                    }}
                  />
                </div>
              </div>

              <div className="space-y-2">
                <Label>Description (optional)</Label>
                <Input
                  placeholder="What is this for?"
                  value={newDescription}
                  onChange={(e) => setNewDescription(e.target.value)}
                />
              </div>

              <div className="space-y-2">
                <Label>Category</Label>
                <div className="grid grid-cols-2 gap-2">
                  {getCategoriesForType(newType).map((cat) => {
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
                        Set split amount (Optional)
                      </p>
                      <div className="space-y-1.5">
                        <Label className="text-xs">Owed back amount</Label>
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
                    </div>
                  )}
                </div>
              )}

              {dialogOpen ? <ScheduleEditor value={schedule} onChange={setSchedule} /> : null}
              {saveError && <p role="alert" className="text-sm text-destructive">{saveError}</p>}
              <Button
                className="w-full"
                onClick={handleSaveWorkflow}
                disabled={!workflowName.trim() || !newMethod || saving}
              >
                {saving ? "Saving..." : "Save Workflow"}
              </Button>
            </div>
          </DialogContent>
        </Dialog>
      </div>

      {/* Workflows list */}
      <Card>
        {loading ? (
          <div className="p-6 space-y-3">
            {[1, 2, 3, 4, 5].map((i) => (
              <div key={i} className="h-14 animate-pulse rounded bg-muted" />
            ))}
          </div>
        ) : workflows.length === 0 ? (
          <div className="p-12 text-center text-muted-foreground">
            <Workflow className="size-16 mx-auto opacity-20 mb-4" />
            <p className="text-lg font-medium">No workflows yet</p>
            <p className="text-sm mt-1">
              Create templates for frequently used transactions.
            </p>
          </div>
        ) : (
          <div className="divide-y">
            {workflows.map((wf) => {
              const config = methodConfig[wf.paymentMethod as keyof typeof methodConfig];
              const Icon = config?.icon || CreditCard;
              return (
                <div
                  key={wf._id}
                  className="flex items-center justify-between p-4 hover:bg-muted/30 transition-colors"
                >
                  <div className="flex items-center gap-3">
                    <div className="rounded-lg p-2.5 bg-primary/10">
                      <Zap className="size-5 text-primary" />
                    </div>
                    <div>
                      <p className="font-medium text-sm">{wf.name}</p>
                      <div className="flex items-center gap-2 mt-0.5">
                        <Badge variant="secondary" className="text-xs">
                          <Icon className="size-3 mr-1" />
                          {config?.label || wf.paymentMethod}
                        </Badge>
                        {!!wf.amount && wf.amount > 0 && (
                          <Badge variant="outline" className="text-xs">
                            <span className={numberClassName}>₹{wf.amount}</span>
                          </Badge>
                        )}
                        {!!wf.splitAmount && wf.splitAmount > 0 && (
                          <Badge variant="outline" className="text-xs text-orange-500">
                            Split <span className={numberClassName}>₹{wf.splitAmount}</span>
                          </Badge>
                        )}
                        <span className="text-xs text-muted-foreground">
                          {wf.category}
                        </span>
                      </div>
                      {wf.schedule && <p className="text-xs text-muted-foreground mt-1">{describeWorkflowSchedule(wf.schedule)}</p>}
                      <p className="text-xs text-muted-foreground mt-1">
                        {wf.description}
                      </p>
                    </div>
                  </div>
                  <Button size="sm" variant="ghost" onClick={()=>{
                    setEditingId(wf._id);setWorkflowName(wf.name);setNewType(wf.type);setNewAmount(wf.amount?.toString()??"");
                    setNewDescription(wf.description);
                    const knownCategory=getCategoriesForType(wf.type).some(item=>item.id===wf.category);
                    setNewCategory(knownCategory?wf.category:"other");setCustomCategory(knownCategory?"":wf.category);setNewMethod(wf.paymentMethod);
                    setSplitAmount(wf.splitAmount?.toString()??"");setIsSplit(!!wf.splitAmount);setSchedule(wf.schedule??null);setSaveError("");setDialogOpen(true);
                  }}>Edit</Button>
                  {wf.schedule && <Button size="sm" variant="outline" onClick={async()=>{
                    const res = await fetch(`/api/workflows?id=${wf._id}`,{method:"PUT",headers:{"Content-Type":"application/json"},body:JSON.stringify({...wf,schedule:{...wf.schedule!,enabled:!wf.schedule!.enabled}})});
                    if(res.ok) await fetchWorkflows(); else window.alert("Could not update schedule. Please retry.");
                  }}>{wf.schedule.enabled?"Pause":"Resume"}</Button>}
                  <Button
                    onClick={() => handleDeleteWorkflow(wf._id)}
                    size="icon"
                    variant="ghost"
                    className="size-8 text-muted-foreground hover:text-red-500 hover:bg-red-500/10"
                  >
                    <Trash2 className="size-3.5" />
                  </Button>
                </div>
              );
            })}
          </div>
        )}
      </Card>
    </div>
  );
}
