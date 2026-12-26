"use client";

import React, { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";

interface StealthContextType {
  isStealthMode: boolean;
  toggleStealthMode: () => void;
  setStealthMode: (enabled: boolean) => void;
}

const STEALTH_STORAGE_KEY = "expenser-stealth-mode";

const StealthContext = createContext<StealthContextType | undefined>(undefined);

export function StealthProvider({ children }: { children: React.ReactNode }) {
  const [isStealthMode, setIsStealthMode] = useState(true);

  useEffect(() => {
    const stored = localStorage.getItem(STEALTH_STORAGE_KEY);
    if (stored != null) {
      setTimeout(() => {
        setIsStealthMode(stored === "true");
      }, 0);
    }
  }, []);

  const setStealthMode = useCallback((enabled: boolean) => {
    setIsStealthMode(enabled);
    localStorage.setItem(STEALTH_STORAGE_KEY, String(enabled));
  }, []);

  const toggleStealthMode = useCallback(() => {
    setIsStealthMode((current) => {
      const next = !current;
      localStorage.setItem(STEALTH_STORAGE_KEY, String(next));
      return next;
    });
  }, []);

  const value = useMemo(
    () => ({ isStealthMode, toggleStealthMode, setStealthMode }),
    [isStealthMode, toggleStealthMode, setStealthMode]
  );

  return (
    <StealthContext.Provider value={value}>
      {children}
    </StealthContext.Provider>
  );
}

export function useStealthMode() {
  const context = useContext(StealthContext);
  if (!context) {
    return {
      isStealthMode: true,
      toggleStealthMode: () => {},
      setStealthMode: () => {},
    };
  }
  return context;
}
