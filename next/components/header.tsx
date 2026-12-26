'use client'
import Link from 'next/link'
import { Menu, X } from 'lucide-react'
import { ThemeToggle } from '@/components/theme-toggle'
import React from 'react'
import { useUserContext } from '@/context/UserContext'

const NAV_LINK_BASE =
    "group/button inline-flex shrink-0 items-center justify-center rounded-xl border border-transparent bg-clip-padding font-medium whitespace-nowrap transition-all outline-none select-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 active:not-aria-[haspopup]:translate-y-px disabled:pointer-events-none disabled:opacity-50 aria-invalid:border-destructive aria-invalid:ring-3 aria-invalid:ring-destructive/20 dark:aria-invalid:border-destructive/50 dark:aria-invalid:ring-destructive/40 [&_svg]:pointer-events-none [&_svg]:shrink-0 h-7 gap-1 px-2.5 text-[0.8rem] in-data-[slot=button-group]:rounded-xl has-data-[icon=inline-end]:pr-1.5 has-data-[icon=inline-start]:pl-1.5 [&_svg:not([class*='size-'])]:size-3.5"

const NAV_GHOST_SM = `${NAV_LINK_BASE} hover:bg-muted hover:text-foreground aria-expanded:bg-muted aria-expanded:text-foreground dark:hover:bg-muted/50`
const NAV_DEFAULT_SM = `${NAV_LINK_BASE} bg-primary text-primary-foreground [a]:hover:bg-primary/80`

export const HeroHeader = () => {
    const [menuState, setMenuState] = React.useState(false)
    const menuId = React.useId()
    const logoGradId = `${menuId.replace(/[^a-zA-Z0-9_-]/g, '')}-logo-grad`
    const { isSignedIn } = useUserContext()

    return (
        <header>
            <nav
                data-state={menuState && 'active'}
                className="fixed z-20 w-full bg-background/75 border-b border-border/40 backdrop-blur-lg">
                <div className="mx-auto max-w-6xl px-6">
                    <div className="relative flex flex-wrap items-center justify-between gap-6 py-4 lg:gap-0">
                        <div className="flex w-full justify-between gap-6 lg:w-auto">
                            <Link
                                href="/"
                                prefetch={false}
                                aria-label="home"
                                className="flex items-center space-x-2">
                                <svg
                                    aria-hidden="true"
                                    width={180}
                                    height={220}
                                    viewBox="0 0 180 220"
                                    fill="none"
                                    className="h-6 w-auto shrink-0 text-primary">
                                    <path
                                        fillRule="evenodd"
                                        clipRule="evenodd"
                                        d="M80 100H28C12.536 100 0 87.464 0 72V28C0 12.536 12.536 0 28 0H72C87.464 0 100 12.536 100 28V80H160C171.046 80 180 88.9543 180 100V167.639C180 175.215 175.72 182.14 168.944 185.528L103.416 218.292C101.17 219.415 98.6923 220 96.1803 220C87.2442 220 80 212.756 80 203.82V100ZM28 20C23.5817 20 20 23.5817 20 28V72C20 76.4183 23.5817 80 28 80H80V28C80 23.5817 76.4183 20 72 20H28ZM100 100H152C156.418 100 160 103.582 160 108V165.092C160 168.103 158.309 170.859 155.625 172.224L111.625 194.591C106.303 197.296 100 193.429 100 187.459V100Z"
                                        fill={`url(#${logoGradId})`}
                                    />
                                    <defs>
                                        <linearGradient
                                            id={logoGradId}
                                            x1="90"
                                            y1="0"
                                            x2="90"
                                            y2="220"
                                            gradientUnits="userSpaceOnUse">
                                            <stop stopColor="#9B99FE" />
                                            <stop offset="1" stopColor="#2BC8B7" />
                                        </linearGradient>
                                    </defs>
                                </svg>
                                <span className="text-xl font-bold">Expenser</span>
                            </Link>

                            <div className="flex items-center gap-2 lg:hidden">
                                <ThemeToggle />
                                <button
                                    type="button"
                                    onClick={() => setMenuState(open => !open)}
                                    aria-label={menuState ? 'Close Menu' : 'Open Menu'}
                                    aria-expanded={menuState}
                                    aria-controls={menuId}
                                    className="relative z-20 -m-2.5 -mr-4 block cursor-pointer p-2.5">
                                    <Menu aria-hidden="true" className={`m-auto size-6 duration-200 ${menuState ? 'rotate-180 scale-0 opacity-0' : ''}`} />
                                    <X aria-hidden="true" className={`absolute inset-0 m-auto size-6 duration-200 ${menuState ? 'rotate-0 scale-100 opacity-100' : '-rotate-180 scale-0 opacity-0'}`} />
                                </button>
                            </div>
                        </div>

                        <div id={menuId} className={`bg-background mb-6 w-full flex-wrap items-center justify-end space-y-8 rounded-3xl border p-6 shadow-2xl shadow-zinc-300/20 md:flex-nowrap lg:m-0 lg:flex lg:w-fit lg:gap-4 lg:space-y-0 lg:border-transparent lg:bg-transparent lg:p-0 lg:shadow-none dark:shadow-none dark:lg:bg-transparent ${menuState ? 'block' : 'hidden'}`}>
                            <div className="hidden lg:block">
                                <ThemeToggle />
                            </div>
                            <div className="flex w-full flex-col space-y-3 sm:flex-row sm:gap-3 sm:space-y-0 md:w-fit">
                                {!isSignedIn ? (
                                  <>
                                    <Link prefetch={false} href="/sign-in" className={NAV_GHOST_SM}>Login</Link>
                                    <Link prefetch={false} href="/sign-up" className={NAV_DEFAULT_SM}>Sign Up</Link>
                                  </>
                                ) : (
                                    <Link prefetch={false} href="/dashboard" className={NAV_DEFAULT_SM}>Dashboard</Link>
                                )}
                            </div>
                        </div>
                    </div>
                </div>
            </nav>
        </header>
    )
}
