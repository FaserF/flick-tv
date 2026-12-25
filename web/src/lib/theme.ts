import {
  FASERF_GLASS_TIERS,
  FASERF_SPRING_LINEAR,
  applyTheme as applyFaserfTheme,
  getStoredThemeState,
  resolveTheme as resolveFaserfTheme,
  runFaserfViewTransition,
  type FaserfThemePreference,
} from "@faserf/ui-core";

export type ThemeMode = "system" | "dark" | "light" | "oled";
export type ResolvedTheme = "dark" | "light" | "oled";
export type SpatialDepthMode = "off" | "subtle" | "cinema";

export const OLED_ZERO_BLUR = FASERF_GLASS_TIERS.OLED_ZERO_BLUR;
export const SPRING_CURVES = FASERF_SPRING_LINEAR;

const THEME_STORAGE_KEY = "smarthome_launcher_theme";
const SPATIAL_DEPTH_STORAGE_KEY = "smarthome_launcher_spatial_depth";

export function readStoredSpatialDepth(): SpatialDepthMode {
  try {
    const raw = localStorage.getItem(SPATIAL_DEPTH_STORAGE_KEY);
    if (raw === "off" || raw === "subtle" || raw === "cinema") return raw;
  } catch {
    // Storage unavailable
  }
  return "subtle";
}

export function applySpatialDepth(mode: SpatialDepthMode): SpatialDepthMode {
  const safe: SpatialDepthMode = mode === "off" || mode === "cinema" ? mode : "subtle";
  if (typeof document !== "undefined") {
    document.documentElement.dataset.spatialDepth = safe;
  }
  try {
    localStorage.setItem(SPATIAL_DEPTH_STORAGE_KEY, safe);
  } catch {
    // Storage unavailable
  }
  return safe;
}

function toFaserfPref(mode: ThemeMode): { theme: FaserfThemePreference; oled: boolean } {
  if (mode === "system") return { theme: "auto", oled: false };
  if (mode === "oled") return { theme: "dark", oled: true };
  return { theme: mode, oled: false };
}

export function readStoredTheme(): ThemeMode {
  try {
    const saved = localStorage.getItem(THEME_STORAGE_KEY);
    if (saved === "dark" || saved === "light" || saved === "oled" || saved === "system") {
      return saved;
    }
  } catch {
    // Storage unavailable
  }
  const canonical = getStoredThemeState();
  if (canonical.oled && canonical.theme !== "light") return "oled";
  return canonical.theme === "auto" ? "system" : canonical.theme;
}

export function resolveTheme(mode: ThemeMode): ResolvedTheme {
  if (mode === "oled") return "oled";
  const pref = toFaserfPref(mode);
  return resolveFaserfTheme(pref.theme);
}

export function applyTheme(mode: ThemeMode): ResolvedTheme {
  const resolved = resolveTheme(mode);
  const { theme, oled } = toFaserfPref(mode);
  if (typeof document !== "undefined") {
    void runFaserfViewTransition(() => {
      applyFaserfTheme(theme, oled, {
        root: document.documentElement,
        eco: "app",
        persist: true,
      });
      document.documentElement.dataset.theme = resolved;
      if (resolved === "oled") {
        document.documentElement.dataset.faserfOled = "";
        document.documentElement.style.setProperty("--faserf-glass-blur", "0px");
        document.documentElement.style.setProperty("--faserf-glass-blur-heavy", "0px");
      } else {
        delete document.documentElement.dataset.faserfOled;
        document.documentElement.style.removeProperty("--faserf-glass-blur");
        document.documentElement.style.removeProperty("--faserf-glass-blur-heavy");
      }
      document.documentElement.style.colorScheme = resolved === "light" ? "light" : "dark";
    });
  }
  try {
    localStorage.setItem(THEME_STORAGE_KEY, mode);
  } catch {
    // Storage unavailable
  }
  return resolved;
}
