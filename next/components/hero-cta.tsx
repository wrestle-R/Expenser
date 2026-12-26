"use client";

import Link from "next/link";
import { ArrowRight } from "lucide-react";
import { buttonVariants } from "@/components/ui/button";
import { useUserContext } from "@/context/UserContext";
import { cn } from "@/lib/utils";

export function HeroCta() {
  const { isSignedIn } = useUserContext();

  return (
    <div className="flex flex-wrap items-center gap-3 pt-1">
      <Link
        href={isSignedIn ? "/dashboard" : "/sign-up"}
        className={cn(
          buttonVariants({ size: "lg" }),
          "h-11 gap-3 rounded-full px-6 motion-safe:hover:-translate-y-0.5",
        )}
      >
        {isSignedIn ? "Go to Dashboard" : "Get Started Free"}
        <ArrowRight data-icon="inline-end" aria-hidden="true" />
      </Link>
      {!isSignedIn && (
        <Link
          href="/sign-in"
          className={cn(buttonVariants({ size: "lg", variant: "outline" }), "h-11 rounded-full px-6")}
        >
          Sign In
        </Link>
      )}
    </div>
  );
}
