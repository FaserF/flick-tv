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
export type EcosystemLook =
  | "liquid_glass"
  | "immersive_mesh"
  | "oled_blackout"
  | "classic_expressive";

export interface EcosystemLookMeta {
  id: EcosystemLook;
  label: string;
  supportsLiveBlur: boolean;
  usesAmbientMesh: boolean;
  isOledPure: boolean;
}

export const ECOSYSTEM_LOOKS: Record<EcosystemLook, EcosystemLookMeta> = {
  liquid_glass: {
    id: "liquid_glass",
    label: "Liquid Glass",
    supportsLiveBlur: true,
    usesAmbientMesh: false,
    isOledPure: false,
  },
  immersive_mesh: {
    id: "immersive_mesh",
    label: "Immersive Mesh",
    supportsLiveBlur: true,
    usesAmbientMesh: true,
    isOledPure: false,
  },
  oled_blackout: {
    id: "oled_blackout",
    label: "OLED Blackout",
    supportsLiveBlur: false,
    usesAmbientMesh: false,
    isOledPure: true,
  },
  classic_expressive: {
    id: "classic_expressive",
    label: "Classic Expressive",
    supportsLiveBlur: false,
    usesAmbientMesh: false,
    isOledPure: false,
  },
};

export const OLED_ZERO_BLUR = FASERF_GLASS_TIERS.OLED_ZERO_BLUR;
export const SPRING_CURVES = FASERF_SPRING_LINEAR;

const THEME_STORAGE_KEY = "smarthome_launcher_theme";
const SPATIAL_DEPTH_STORAGE_KEY = "smarthome_launcher_spatial_depth";
const ECOSYSTEM_LOOK_STORAGE_KEY = "smarthome_launcher_ecosystem_look";

export function readStoredEcosystemLook(): EcosystemLook {
  try {
    const raw = localStorage.getItem(ECOSYSTEM_LOOK_STORAGE_KEY);
    if (
      raw === "liquid_glass" ||
      raw === "immersive_mesh" ||
      raw === "oled_blackout" ||
      raw === "classic_expressive"
    ) {
      return raw;
    }
  } catch {
    // Storage unavailable
  }
  return "liquid_glass";
}

export function applyEcosystemLook(look: EcosystemLook): EcosystemLook {
  const safe: EcosystemLook =
    look === "immersive_mesh" ||
    look === "oled_blackout" ||
    look === "classic_expressive"
      ? look
      : "liquid_glass";
  const meta = ECOSYSTEM_LOOKS[safe];
  if (typeof document !== "undefined") {
    document.documentElement.dataset.ecosystemLook = safe;
    document.documentElement.dataset.ambientMesh = meta.usesAmbientMesh ? "on" : "off";
    if (!meta.supportsLiveBlur) {
      document.documentElement.style.setProperty("--faserf-glass-blur", "0px");
      document.documentElement.style.setProperty("--faserf-glass-blur-heavy", "0px");
    } else {
      document.documentElement.style.removeProperty("--faserf-glass-blur");
      document.documentElement.style.removeProperty("--faserf-glass-blur-heavy");
    }
    if (meta.isOledPure) {
      applyTheme("oled");
    }
  }
  try {
    localStorage.setItem(ECOSYSTEM_LOOK_STORAGE_KEY, safe);
  } catch {
    // Storage unavailable
  }
  return safe;
}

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
