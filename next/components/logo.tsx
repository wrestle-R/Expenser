import Image from "next/image";
import { cn } from "@/lib/utils";

export function LogoIcon({ className }: { className?: string }) {
  return <Image src="/logo.svg" alt="" width={180} height={220} className={cn("size-5 object-contain", className)} />;
}
