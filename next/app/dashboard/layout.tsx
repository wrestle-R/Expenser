"use client";

import React, { useEffect, useState } from "react";
import dynamic from "next/dynamic";
import { usePathname, useRouter } from "next/navigation";
import { StealthProvider } from "@/context/StealthContext";
import { ShortcutProvider } from "@/context/ShortcutContext";
import { useUserContext } from "@/context/UserContext";
import { clearOtherRoutePrefetches } from "@/lib/dashboard-data-prefetch";
import { DASHBOARD_TUTORIAL_REPLAY_EVENT } from "@/lib/dashboard-tutorial";
import {
  SidebarProvider,
  SidebarInset,
} from "@/components/ui/sidebar";
import { AppSidebar } from "../../components/app-sidebar";
import { DashboardTopbar } from "../../components/dashboard-topbar";
import { Skeleton } from "@/components/ui/skeleton";

const BalanceReconciliationPopup = dynamic(
  () => import("../../components/balance-reconciliation-popup").then((m) => m.BalanceReconciliationPopup),
  { ssr: false }
);
const DashboardTutorial = dynamic(
  () => import("../../components/dashboard-tutorial").then((m) => m.DashboardTutorial),
  { ssr: false }
);

export default function DashboardLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  const { profile, loading, authLoaded, isSignedIn, sessionEpoch } = useUserContext();
  const pathname = usePathname();
  const router = useRouter();
  const [tutorialRequested, setTutorialRequested] = useState(false);

  useEffect(() => {
    clearOtherRoutePrefetches(pathname);
  }, [pathname]);

  useEffect(() => {
    const onReplay = () => setTutorialRequested(true);
    window.addEventListener(DASHBOARD_TUTORIAL_REPLAY_EVENT, onReplay);
    return () => window.removeEventListener(DASHBOARD_TUTORIAL_REPLAY_EVENT, onReplay);
  }, []);

  useEffect(() => {
    if (authLoaded && !isSignedIn) {
      router.push("/sign-in");
    }
  }, [authLoaded, isSignedIn, router]);

  useEffect(() => {
    if (authLoaded && isSignedIn && !loading && profile && !profile.onboarded) {
      router.push("/onboarding");
    }
  }, [authLoaded, isSignedIn, loading, profile, router]);

  const shouldMountTutorial =
    tutorialRequested || Boolean(profile && !profile.dashboardTutorialCompleted);

  if (!authLoaded || !isSignedIn) {
    return (
      <div className="flex h-screen bg-background">
        <div className="hidden w-64 border-r p-4 md:block">
          <Skeleton className="mb-8 h-10 w-36" />
          <div className="space-y-3">
            {Array.from({ length: 5 }).map((_, index) => (
              <Skeleton key={index} className="h-10 w-full" />
            ))}
          </div>
        </div>
        <div className="flex-1 p-6">
          <Skeleton className="mb-6 h-12 w-full" />
          <div className="grid gap-4 md:grid-cols-3">
            {Array.from({ length: 3 }).map((_, index) => (
              <Skeleton key={index} className="h-32 rounded-xl" />
            ))}
          </div>
        </div>
      </div>
    );
  }

  return (
    <StealthProvider>
      <ShortcutProvider>
        <SidebarProvider>
          <AppSidebar />
          <SidebarInset>
            <DashboardTopbar />
            <main className="flex-1 p-4 md:p-6">
              <React.Fragment key={sessionEpoch}>{children}</React.Fragment>
            </main>
            {profile ? <BalanceReconciliationPopup key={`reconcile-${sessionEpoch}`} /> : null}
            {shouldMountTutorial ? <DashboardTutorial key={`tutorial-${sessionEpoch}`} /> : null}
          </SidebarInset>
        </SidebarProvider>
      </ShortcutProvider>
    </StealthProvider>
  );
}
