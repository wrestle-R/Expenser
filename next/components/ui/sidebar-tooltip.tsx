"use client"

import * as React from "react"
import {
  Tooltip,
  TooltipContent,
  TooltipProvider,
  TooltipTrigger,
} from "@/components/ui/tooltip"

export function SidebarTooltip({
  children,
  tooltip,
}: {
  children: React.ReactNode
  tooltip: React.ComponentProps<typeof TooltipContent>
}) {
  return (
    <TooltipProvider>
      <Tooltip>
        <TooltipTrigger render={children as React.ReactElement} />
        <TooltipContent side="right" align="center" {...tooltip} />
      </Tooltip>
    </TooltipProvider>
  )
}
