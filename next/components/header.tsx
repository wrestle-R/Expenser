'use client'
import Link from 'next/link'
import { Menu, X } from 'lucide-react'
import { buttonVariants } from '@/components/ui/button'
import { ThemeToggle } from '@/components/theme-toggle'
import React from 'react'
import { useUserContext } from '@/context/UserContext'
import { LogoIcon } from '@/components/logo'

export const HeroHeader = () => {
    const [menuState, setMenuState] = React.useState(false)
    const menuId = React.useId()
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
                                aria-label="home"
                                className="flex items-center space-x-2">
                                <LogoIcon className="h-6 w-auto text-primary" />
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
                                    <Link href="/sign-in" className={buttonVariants({ variant: 'ghost', size: 'sm' })}>Login</Link>
                                    <Link href="/sign-up" className={buttonVariants({ size: 'sm' })}>Sign Up</Link>
                                  </>
                                ) : (
                                    <Link href="/dashboard" className={buttonVariants({ size: 'sm' })}>Dashboard</Link>
                                )}
                            </div>
                        </div>
                    </div>
                </div>
            </nav>
        </header>
    )
}
