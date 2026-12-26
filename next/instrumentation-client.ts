import { getSupabaseSessionCookieState } from "@/lib/auth-session-cookie";
import { prewarmDashboardRouteData } from "@/lib/dashboard-data-prefetch";

// Start Analysis history during hydration. UserProvider joins the same
// session-scoped requests once it has reconciled the cookie.
const { pathname } = window.location;
if (pathname === "/dashboard/analysis" && getSupabaseSessionCookieState().present) {
  prewarmDashboardRouteData(pathname);
}
