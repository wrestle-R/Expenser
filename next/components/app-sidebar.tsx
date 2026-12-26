"use client";

import { LogoIcon } from "@/components/logo";
import {
  Sidebar,
  SidebarContent,
  SidebarFooter,
  SidebarGroup,
  SidebarGroupContent,
  SidebarHeader,
  SidebarMenu,
  SidebarMenuButton,
  SidebarMenuItem,
  useSidebar,
} from "@/components/ui/sidebar";
import { LayoutDashboard, ArrowRightLeft, CalendarDays, ChartPie, LogOut, Moon, Sun, UserRound, Workflow } from "lucide-react";
import { useTheme } from "@/context/ThemeContext";
import { useRouter, usePathname } from "next/navigation";
import { useEffect } from "react";
import { Avatar, AvatarFallback } from "@/components/ui/avatar";
import { Separator } from "@/components/ui/separator";
import { AUTH_CHANGE_EVENT, useUserContext } from "@/context/UserContext";
import { cn } from "@/lib/utils";
import { AuthNavLink } from "@/components/auth-nav-link";
import { clearDashboardDataPrefetch } from "@/lib/dashboard-data-prefetch";

const navItems = [
  {
    title: "Dashboard",
    url: "/dashboard",
    icon: LayoutDashboard,
    tutorialTarget: "tutorial-nav-dashboard",
  },
  {
    title: "Transactions",
    url: "/dashboard/transactions",
    icon: ArrowRightLeft,
    tutorialTarget: "tutorial-nav-transactions",
  },
  {
    title: "Workflows",
    url: "/dashboard/workflows",
    icon: Workflow,
    tutorialTarget: "tutorial-nav-workflows",
  },
  {
    title: "Calendar",
    url: "/dashboard/calendar",
    icon: CalendarDays,
    tutorialTarget: "tutorial-nav-calendar",
  },
  {
    title: "Analysis",
    url: "/dashboard/analysis",
    icon: ChartPie,
    tutorialTarget: "tutorial-nav-analysis",
  },
];

export function AppSidebar() {
  const { profile } = useUserContext();
  const router = useRouter();
  const pathname = usePathname();
  const { theme, toggleTheme } = useTheme();
  const { isMobile, openMobile, setOpenMobile } = useSidebar();

  useEffect(() => {
    if (isMobile) {
      setOpenMobile(false);
    }
  }, [isMobile, pathname, setOpenMobile]);

  const handleSignOut = async () => {
    clearDashboardDataPrefetch();
    localStorage.removeItem("expenser-user-profile");
    try {
      const { createClient } = await import("@/lib/supabase/client");
      await createClient().auth.signOut();
    } finally {
      window.dispatchEvent(new Event(AUTH_CHANGE_EVENT));
      router.push("/");
    }
  };

  const isProfileActive = pathname === "/dashboard/profile";

  return (
    <Sidebar collapsible="icon" className="border-r shadow-sm">
      {/* Header - Left aligned, no subtitle */}
      <SidebarHeader className="px-4 py-4">
        <div className="flex items-center gap-3 transition-colors duration-150 group-data-[collapsible=icon]:justify-center group-data-[collapsible=icon]:px-0">
          <div className="flex aspect-square size-9 items-center justify-center rounded-xl bg-primary text-primary-foreground shadow-lg shadow-primary/20 flex-shrink-0">
            <LogoIcon className="size-5" />
          </div>
          <span className="font-bold text-xl tracking-tight group-data-[collapsible=icon]:hidden">
            Expenser
          </span>
        </div>
      </SidebarHeader>

      {/* Main Navigation */}
      <SidebarContent className="py-1">
        <SidebarGroup>
          <SidebarGroupContent>
            <SidebarMenu className="gap-1.5 px-3 group-data-[collapsible=icon]:px-2">
              {navItems.map((item) => {
                const isActive = pathname === item.url || (item.url === "/dashboard" && pathname === "/dashboard");
                const Icon = item.icon;
                const itemStateClasses = isActive
                  ? "bg-primary text-primary-foreground hover:bg-primary/90 hover:text-primary-foreground font-semibold shadow-lg shadow-primary/20 translate-x-1 ring-1 ring-primary/25 dark:bg-accent dark:text-foreground dark:hover:bg-secondary dark:hover:text-foreground dark:ring-border dark:shadow-[0_12px_24px_-16px_rgba(0,0,0,0.8)]"
                  : "text-muted-foreground hover:text-foreground hover:bg-accent/50";
                const retainMobileTxPrefetch =
                  isMobile &&
                  openMobile &&
                  item.url === "/dashboard/transactions" &&
                  pathname !== "/dashboard/transactions";
                return (
                  <SidebarMenuItem key={item.title}>
                    <SidebarMenuButton
                      tooltip={item.title}
                      isActive={isActive}
                      data-tutorial-target={item.tutorialTarget}
                      render={
                        <AuthNavLink
                          href={item.url}
                          prefetch={retainMobileTxPrefetch ? "auto" : false}
                          aria-current={isActive ? "page" : undefined}
                        />
                      }
                      className={cn(
                        "w-full transition-colors duration-150 group-data-[collapsible=icon]:justify-center",
                        itemStateClasses
                      )}
                    >
                      <div className="flex items-center justify-center w-5">
                        <Icon className="size-5 transition-transform duration-300 group-hover/menu-button:scale-110" />
                      </div>
                      <span className="group-data-[collapsible=icon]:hidden ml-3">{item.title}</span>
                      {isActive && !pathname.includes("profile") && (
                         <div className="absolute left-0 w-1 h-2/3 bg-white rounded-r-full group-data-[collapsible=icon]:hidden" />
                      )}
                    </SidebarMenuButton>
                  </SidebarMenuItem>
                );
              })}
            </SidebarMenu>
          </SidebarGroupContent>
        </SidebarGroup>
      </SidebarContent>

      {/* Footer */}
      <SidebarFooter className="border-t bg-muted/40 p-2">
        <SidebarMenu className="gap-1 px-1">
          <SidebarMenuItem>
            <SidebarMenuButton
              onClick={toggleTheme}
              tooltip={theme === "light" ? "Dark Mode" : "Light Mode"}
              data-tutorial-target="tutorial-theme-toggle"
              className="w-full group-data-[collapsible=icon]:justify-center transition-colors duration-150 hover:bg-accent hover:text-foreground"
            >
              <div className="flex items-center justify-center w-5">
                {theme === "light" ? <Moon className="size-5" /> : <Sun className="size-5" />}
              </div>
              <span className="group-data-[collapsible=icon]:hidden ml-3 font-medium">{theme === "light" ? "Dark Mode" : "Light Mode"}</span>
            </SidebarMenuButton>
          </SidebarMenuItem>

          <Separator className="my-1 opacity-50" />

          {/* Profile */}
          <SidebarMenuItem>
            <SidebarMenuButton
              tooltip="Profile"
              isActive={isProfileActive}
              data-tutorial-target="tutorial-nav-profile"
              render={
                <AuthNavLink
                  href="/dashboard/profile"
                  aria-current={isProfileActive ? "page" : undefined}
                />
              }
              className={cn(
                "w-full group-data-[collapsible=icon]:justify-center transition-colors duration-150",
                isProfileActive
                  ? "bg-primary text-primary-foreground font-semibold shadow-lg shadow-primary/20 translate-x-1 ring-1 ring-primary/25 dark:bg-accent dark:text-foreground dark:hover:bg-secondary dark:ring-border dark:shadow-[0_12px_24px_-16px_rgba(0,0,0,0.8)]"
                  : "text-muted-foreground hover:text-foreground hover:bg-accent"
              )}
            >
              <div className="flex items-center justify-center w-5">
                <Avatar className={cn("size-6 shadow-sm ring-1", isProfileActive ? "ring-white/20" : "ring-border/50")}>
                  <AvatarFallback className={cn("bg-primary/10", isProfileActive ? "bg-white/20 text-white" : "text-primary")}>
                    <UserRound className="size-3.5" />
                  </AvatarFallback>
                </Avatar>
              </div>
              <span className="truncate group-data-[collapsible=icon]:hidden ml-3">
                {profile?.name || "Profile"}
              </span>
            </SidebarMenuButton>
          </SidebarMenuItem>

          {/* Sign Out */}
          <SidebarMenuItem>
            <SidebarMenuButton
              onClick={handleSignOut}
              tooltip="Sign Out"
              className="w-full text-destructive hover:text-destructive hover:bg-destructive/10 group-data-[collapsible=icon]:justify-center transition-colors duration-150"
            >
              <div className="flex items-center justify-center w-5">
                <LogOut className="size-5" />
              </div>
              <span className="group-data-[collapsible=icon]:hidden ml-3 font-medium">Sign Out</span>
            </SidebarMenuButton>
          </SidebarMenuItem>
        </SidebarMenu>
      </SidebarFooter>
    </Sidebar>
  );
}
