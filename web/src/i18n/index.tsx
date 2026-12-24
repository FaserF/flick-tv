import React, { createContext, useContext, useEffect, useMemo, useState } from "react";
import en from "./en.json";
import de from "./de.json";

export type LangMode = "system" | "en" | "de";
export type ResolvedLang = "en" | "de";

const STORAGE_KEY = "smarthome_launcher_lang";
const DICTS: Record<ResolvedLang, Record<string, unknown>> = { en, de };

export function resolveLang(mode: LangMode, navigatorLang?: string): ResolvedLang {
  if (mode === "en" || mode === "de") return mode;
  const nav = (navigatorLang ?? (typeof navigator !== "undefined" ? navigator.language : "")).toLowerCase();
  return nav.startsWith("de") ? "de" : "en";
}

function lookup(dict: Record<string, unknown>, path: string): string | undefined {
  let cur: unknown = dict;
  for (const part of path.split(".")) {
    if (cur && typeof cur === "object" && part in (cur as Record<string, unknown>)) {
      cur = (cur as Record<string, unknown>)[part];
    } else {
      return undefined;
    }
  }
  return typeof cur === "string" ? cur : undefined;
}

function interpolate(template: string, vars?: Record<string, string | number>): string {
  if (!vars) return template;
  return template.replace(/\{(\w+)\}/g, (_match, k: string) =>
    k in vars ? String(vars[k]) : `{${k}}`,
  );
}

interface I18nCtx {
  mode: LangMode;
  lang: ResolvedLang;
  setMode: (m: LangMode) => void;
  t: (key: string, vars?: Record<string, string | number>) => string;
}

const Context = createContext<I18nCtx | null>(null);

export function I18nProvider({ children }: { children: React.ReactNode }) {
  const [mode, setModeState] = useState<LangMode>(() => {
    try {
      const saved = localStorage.getItem(STORAGE_KEY);
      if (saved === "en" || saved === "de" || saved === "system") return saved;
    } catch {
      // Storage unavailable
    }
    return "system";
  });

  const lang = useMemo(() => resolveLang(mode), [mode]);

  useEffect(() => {
    document.documentElement.lang = lang;
  }, [lang]);

  const setMode = (next: LangMode) => {
    setModeState(next);
    try {
      localStorage.setItem(STORAGE_KEY, next);
    } catch {
      // Storage unavailable
    }
  };

  const t = (key: string, vars?: Record<string, string | number>) =>
    interpolate(lookup(DICTS[lang], key) ?? lookup(DICTS.en, key) ?? key, vars);

  return <Context.Provider value={{ mode, lang, setMode, t }}>{children}</Context.Provider>;
}

export function useI18n(): I18nCtx {
  const ctx = useContext(Context);
  if (!ctx) throw new Error("useI18n must be used inside I18nProvider");
  return ctx;
}
