export type ThemeMode = "system" | "dark" | "light" | "oled";
export type ResolvedTheme = "dark" | "light" | "oled";

const THEME_STORAGE_KEY = "smarthome_launcher_theme";

export function readStoredTheme(): ThemeMode {
  try {
    const saved = localStorage.getItem(THEME_STORAGE_KEY);
    if (saved === "dark" || saved === "light" || saved === "oled" || saved === "system") {
      return saved;
    }
  } catch {
    // Storage unavailable
  }
  return "dark";
}

export function resolveTheme(mode: ThemeMode): ResolvedTheme {
  if (mode === "light" || mode === "dark" || mode === "oled") return mode;
  if (typeof window !== "undefined" && typeof window.matchMedia === "function") {
    return window.matchMedia("(prefers-color-scheme: light)").matches ? "light" : "dark";
  }
  return "dark";
}

export function applyTheme(mode: ThemeMode): ResolvedTheme {
  const resolved = resolveTheme(mode);
  if (typeof document !== "undefined") {
    document.documentElement.dataset.theme = resolved;
    document.documentElement.dataset.faserfTheme = resolved;
    document.documentElement.style.colorScheme = resolved === "light" ? "light" : "dark";
  }
  try {
    localStorage.setItem(THEME_STORAGE_KEY, mode);
  } catch {
    // Storage unavailable
  }
  return resolved;
}
