import { cn } from "@/lib/utils";

export function LogoIcon({ className }: { className?: string }) {
  return (
    // Static vector SVG; next/image cannot optimize it and adds client runtime JS.
    // eslint-disable-next-line @next/next/no-img-element
    <img src="/logo.svg" alt="" width={180} height={220} className={cn("size-5 object-contain", className)} />
  );
}
