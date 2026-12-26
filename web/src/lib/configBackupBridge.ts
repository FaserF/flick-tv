// SPDX-License-Identifier: GPL-3.0-only
import { APP_IDENTITY } from "../config/appIdentity";
import { uploadLauncherConfigBackup } from "./ecosystemApi";
import {
  AutoBackup24hController,
  createLauncherConfigDocument,
  filterConfigSections,
  type ConfigSection,
  type LauncherConfigDocument,
} from "./faserfConfigBackupBridge";
import {
  applySpatialDepth,
  applyTheme,
  readStoredSpatialDepth,
  readStoredTheme,
  type SpatialDepthMode,
  type ThemeMode,
} from "./theme";

const WEB_DEVICE_ID_KEY = "faserf_web_device_id";
const AUTO_BACKUP_ENABLED_KEY = "faserf_web_auto_backup_enabled";

export function getWebDeviceId(): string {
  try {
    const existing = localStorage.getItem(WEB_DEVICE_ID_KEY);
    if (existing && /^[a-zA-Z0-9._-]{1,64}$/.test(existing)) return existing;
    const created = `web_${Math.random().toString(36).slice(2, 10)}`;
    localStorage.setItem(WEB_DEVICE_ID_KEY, created);
    return created;
  } catch {
    return "web_local";
  }
}

export function isWebAutoBackupEnabled(): boolean {
  try {
    const raw = localStorage.getItem(AUTO_BACKUP_ENABLED_KEY);
    return raw === null ? true : raw === "true";
  } catch {
    return true;
  }
}

export function setWebAutoBackupEnabled(enabled: boolean): void {
  try {
    localStorage.setItem(AUTO_BACKUP_ENABLED_KEY, enabled ? "true" : "false");
  } catch {
    // Ignore storage quota errors.
  }
}

export async function exportWebPwaConfigDocument(options?: {
  language?: string;
  activePreset?: string;
  hideUnavailableFeatures?: boolean;
  featureOverrides?: Record<string, boolean>;
  passphrase?: string;
}): Promise<LauncherConfigDocument> {
  let haExclusions: Record<string, unknown> = {};
  try {
    const rawEx = localStorage.getItem("ha_exclusions");
    if (rawEx) haExclusions = JSON.parse(rawEx) as Record<string, unknown>;
  } catch {
    haExclusions = {};
  }
  return createLauncherConfigDocument({
    platform: "web_pwa",
    deviceId: getWebDeviceId(),
    deviceName: APP_IDENTITY.displayName || "Smart Home Web PWA",
    appVersion: "1.0.0",
    passphrase: options?.passphrase,
    sections: {
      web: {
        theme: readStoredTheme(),
        spatialDepth: readStoredSpatialDepth(),
        language: options?.language ?? localStorage.getItem("lang") ?? "system",
        activePreset: options?.activePreset ?? "default",
        hideUnavailableFeatures: options?.hideUnavailableFeatures ?? false,
        featureOverrides: options?.featureOverrides ?? {},
        haExclusions,
        autoBackupEnabled: isWebAutoBackupEnabled(),
      },
    },
  });
}

export function applyWebPwaConfigDocument(
  doc: LauncherConfigDocument,
  selectedSections: ConfigSection[],
  callbacks?: {
    onLanguage?: (lang: string) => void;
    onPreset?: (preset: string) => void;
    onHideUnavailable?: (hide: boolean) => void;
    onFeatureChange?: (featureId: string, enabled: boolean) => void;
  },
): number {
  const filtered = filterConfigSections(doc, selectedSections);
  const w = filtered.web;
  if (!w) return 0;
  let applied = 0;
  if (typeof w.theme === "string") {
    applyTheme(w.theme as ThemeMode);
    applied += 1;
  }
  if (typeof w.spatialDepth === "string") {
    applySpatialDepth(w.spatialDepth as SpatialDepthMode);
    applied += 1;
  }
  if (typeof w.language === "string" && callbacks?.onLanguage) {
    callbacks.onLanguage(w.language);
    applied += 1;
  }
  if (typeof w.activePreset === "string" && callbacks?.onPreset) {
    callbacks.onPreset(w.activePreset);
    applied += 1;
  }
  if (typeof w.hideUnavailableFeatures === "boolean" && callbacks?.onHideUnavailable) {
    callbacks.onHideUnavailable(w.hideUnavailableFeatures);
    applied += 1;
  }
  if (typeof w.autoBackupEnabled === "boolean") {
    setWebAutoBackupEnabled(w.autoBackupEnabled);
    applied += 1;
  }
  if (w.featureOverrides && typeof w.featureOverrides === "object" && callbacks?.onFeatureChange) {
    for (const [k, v] of Object.entries(w.featureOverrides as Record<string, unknown>)) {
      if (typeof v === "boolean") {
        callbacks.onFeatureChange(k, v);
        applied += 1;
      }
    }
  }
  if (w.haExclusions && typeof w.haExclusions === "object") {
    try {
      localStorage.setItem("ha_exclusions", JSON.stringify(w.haExclusions));
      applied += 1;
    } catch {
      // Ignore storage errors.
    }
  }
  return applied;
}

export function createWebAutoBackupController(): AutoBackup24hController {
  return new AutoBackup24hController(
    getWebDeviceId(),
    () => exportWebPwaConfigDocument(),
    (doc) => uploadLauncherConfigBackup(doc, { auto: true, note: "web-auto-24h" }),
    () => isWebAutoBackupEnabled(),
  );
}
