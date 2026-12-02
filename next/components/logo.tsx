import Image from "next/image";
import { cn } from "@/lib/utils";

export function LogoIcon({ className }: { className?: string }) {
  return <Image src="/expenser-icon.png" alt="" width={48} height={48} className={cn("size-5 object-contain", className)} />;
}
