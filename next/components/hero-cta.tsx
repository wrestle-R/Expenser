"use client";

import Link from "next/link";
import { ArrowRight } from "lucide-react";
import { useUserContext } from "@/context/UserContext";

const BASE_LINK_CLASS =
  "group/button inline-flex shrink-0 items-center justify-center border bg-clip-padding text-sm font-medium whitespace-nowrap transition-all outline-none select-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 active:not-aria-[haspopup]:translate-y-px disabled:pointer-events-none disabled:opacity-50 aria-invalid:border-destructive aria-invalid:ring-3 aria-invalid:ring-destructive/20 dark:aria-invalid:border-destructive/50 dark:aria-invalid:ring-destructive/40 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4 has-data-[icon=inline-end]:pr-3 has-data-[icon=inline-start]:pl-3 h-11 rounded-full px-6";

const PRIMARY_LINK_CLASS = `${BASE_LINK_CLASS} border-transparent bg-primary text-primary-foreground [a]:hover:bg-primary/80 gap-3 motion-safe:hover:-translate-y-0.5`;

const OUTLINE_LINK_CLASS = `${BASE_LINK_CLASS} border-border bg-background hover:bg-muted hover:text-foreground aria-expanded:bg-muted aria-expanded:text-foreground dark:border-input dark:bg-input/30 dark:hover:bg-input/50 gap-1.5`;

export function HeroCta() {
  const { isSignedIn } = useUserContext();

  return (
    <div className="flex flex-wrap items-center gap-3 pt-1">
      <Link prefetch={false} href={isSignedIn ? "/dashboard" : "/sign-up"} className={PRIMARY_LINK_CLASS}>
        {isSignedIn ? "Go to Dashboard" : "Get Started Free"}
        <ArrowRight data-icon="inline-end" aria-hidden="true" />
      </Link>
      {!isSignedIn && (
        <Link prefetch={false} href="/sign-in" className={OUTLINE_LINK_CLASS}>
          Sign In
        </Link>
      )}
    </div>
  );
}
