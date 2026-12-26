// SPDX-License-Identifier: GPL-3.0-only
/**
 * Standalone-safe Web PWA bridge mirroring `@faserf/ui-core/config-backup` (v11.3+).
 * Keeps CI builds green while `web/package.json` pins published `@faserf/ui-core@^11.0.0`.
 */

export type ConfigPlatform = "android_tv" | "android_phone" | "windows_desktop" | "web_pwa";
export type ConfigSection = "layout" | "settings" | "services" | "plugins" | "wallpaper";

export const ALL_CONFIG_SECTIONS: ConfigSection[] = [
  "layout",
  "settings",
  "services",
  "plugins",
  "wallpaper",
];

export interface EncryptedSecretsEnvelope {
  alg: "AES-256-GCM";
  kdf: "PBKDF2-HMAC-SHA256";
  iterations: number;
  saltB64: string;
  ivB64: string;
  ciphertextB64: string;
}

export interface LauncherConfigMeta {
  format: "faserf.launcher.config";
  schemaVersion: 2;
  exportedAtEpochMs: number;
  appVersion: string;
  deviceId: string;
  deviceName: string;
  platform: ConfigPlatform;
  contentSha256: string;
  redactedSecrets: boolean;
  includedSections: ConfigSection[];
}

export interface LauncherConfigDocument {
  meta: LauncherConfigMeta;
  sections: {
    common?: Record<string, unknown>;
    tv?: Record<string, unknown>;
    phone?: Record<string, unknown>;
    desktop?: Record<string, unknown>;
    web?: Record<string, unknown>;
    plugins?: Record<string, unknown>;
  };
  secretsEnc?: EncryptedSecretsEnvelope;
  assets: string[];
  notices: string[];
}

export interface ConfigDiffSummary {
  platform: ConfigPlatform;
  incomingDeviceId: string;
  incomingAppVersion: string;
  hasEncryptedSecrets: boolean;
  sectionSummaries: { section: ConfigSection; label: string; changedKeys: number }[];
}

const SECRET_KEYS = new Set([
  "pin", "pinsalt", "pinhash", "token", "apikey", "api_key", "password", "secret",
  "hatoken", "ha_token", "mediahubtoken", "media_hub_token", "hermestoken", "hermes_token",
]);

function isSecretKey(key: string): boolean {
  const n = key.trim().toLowerCase();
  if (SECRET_KEYS.has(n)) return true;
  if (n.endsWith("enabled") || n.endsWith("url") || n.endsWith("host")) return false;
  return ["token", "apikey", "api_key", "password", "secret", "pinsalt", "pinhash"].some((s) => n.endsWith(s));
}

function isPlaceholder(v: unknown): boolean {
  return typeof v === "string" && v.trim().startsWith("${") && v.trim().endsWith("}");
}

export function extractAndScrubSecrets(input: Record<string, unknown>): {
  clean: Record<string, unknown>;
  secrets: Record<string, unknown>;
} {
  const secrets: Record<string, unknown> = {};
  const walk = (val: unknown, path: string): unknown => {
    if (Array.isArray(val)) return val.map((x, i) => walk(x, `${path}[${i}]`));
    if (val && typeof val === "object") {
      const out: Record<string, unknown> = {};
      for (const [k, v] of Object.entries(val as Record<string, unknown>)) {
        const next = path ? `${path}.${k}` : k;
        if (isSecretKey(k)) {
          if (v !== null && v !== undefined && String(v).trim() && !isPlaceholder(v)) secrets[next] = v;
          continue;
        }
        out[k] = walk(v, next);
      }
      return out;
    }
    return val;
  };
  return { clean: walk(input, "") as Record<string, unknown>, secrets };
}

function canonicalStringify(value: unknown): string {
  if (value === null || value === undefined) return "null";
  if (Array.isArray(value)) return `[${value.map(canonicalStringify).join(",")}]`;
  if (typeof value === "object") {
    const keys = Object.keys(value as Record<string, unknown>).sort();
    return `{${keys.map((k) => `${JSON.stringify(k)}:${canonicalStringify((value as Record<string, unknown>)[k])}`).join(",")}}`;
  }
  return JSON.stringify(value);
}

export async function canonicalConfigSha256(
  platform: ConfigPlatform,
  sections: Record<string, unknown>,
  assets: string[] = [],
): Promise<string> {
  const payload = `${platform}|${canonicalStringify(sections)}|${[...new Set(assets.map((a) => a.toLowerCase()))].sort().join(",")}`;
  const digest = await globalThis.crypto.subtle.digest("SHA-256", new TextEncoder().encode(payload));
  return Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, "0")).join("");
}

function toB64(bytes: Uint8Array): string {
  let s = "";
  for (let i = 0; i < bytes.length; i += 1) s += String.fromCharCode(bytes[i]);
  return btoa(s);
}

function fromB64(b64: string): Uint8Array {
  const s = atob(b64);
  const out = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i += 1) out[i] = s.charCodeAt(i);
  return out;
}

async function deriveKey(passphrase: string, salt: Uint8Array, iterations: number): Promise<CryptoKey> {
  const base = await globalThis.crypto.subtle.importKey("raw", new TextEncoder().encode(passphrase), "PBKDF2", false, ["deriveKey"]);
  return globalThis.crypto.subtle.deriveKey(
    { name: "PBKDF2", salt: salt as BufferSource, iterations, hash: "SHA-256" },
    base,
    { name: "AES-GCM", length: 256 },
    false,
    ["encrypt", "decrypt"],
  );
}

export async function encryptSecretsWebCrypto(
  secrets: Record<string, unknown>,
  passphrase: string,
  iterations = 210_000,
): Promise<EncryptedSecretsEnvelope> {
  if (passphrase.length < 6) throw new Error("Passphrase must be at least 6 characters");
  const salt = globalThis.crypto.getRandomValues(new Uint8Array(16));
  const iv = globalThis.crypto.getRandomValues(new Uint8Array(12));
  const key = await deriveKey(passphrase, salt, iterations);
  const ct = await globalThis.crypto.subtle.encrypt(
    { name: "AES-GCM", iv: iv as BufferSource },
    key,
    new TextEncoder().encode(JSON.stringify(secrets)),
  );
  return {
    alg: "AES-256-GCM",
    kdf: "PBKDF2-HMAC-SHA256",
    iterations,
    saltB64: toB64(salt),
    ivB64: toB64(iv),
    ciphertextB64: toB64(new Uint8Array(ct)),
  };
}

export async function decryptSecretsWebCrypto(
  envelope: EncryptedSecretsEnvelope,
  passphrase: string,
): Promise<Record<string, unknown>> {
  const key = await deriveKey(passphrase, fromB64(envelope.saltB64), envelope.iterations);
  const plain = await globalThis.crypto.subtle.decrypt(
    { name: "AES-GCM", iv: fromB64(envelope.ivB64) as BufferSource },
    key,
    fromB64(envelope.ciphertextB64) as BufferSource,
  );
  return JSON.parse(new TextDecoder().decode(plain)) as Record<string, unknown>;
}

export async function createLauncherConfigDocument(params: {
  platform: ConfigPlatform;
  deviceId: string;
  deviceName: string;
  appVersion: string;
  sections: LauncherConfigDocument["sections"];
  passphrase?: string;
}): Promise<LauncherConfigDocument> {
  const { clean, secrets } = extractAndScrubSecrets(params.sections as Record<string, unknown>);
  const sha = await canonicalConfigSha256(params.platform, clean, []);
  const doc: LauncherConfigDocument = {
    meta: {
      format: "faserf.launcher.config",
      schemaVersion: 2,
      exportedAtEpochMs: Date.now(),
      appVersion: params.appVersion,
      deviceId: params.deviceId.replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 64) || "web_local",
      deviceName: params.deviceName,
      platform: params.platform,
      contentSha256: sha,
      redactedSecrets: true,
      includedSections: [...ALL_CONFIG_SECTIONS],
    },
    sections: clean as LauncherConfigDocument["sections"],
    assets: [],
    notices: [],
  };
  if (params.passphrase && Object.keys(secrets).length > 0) {
    doc.secretsEnc = await encryptSecretsWebCrypto(secrets, params.passphrase);
  }
  return doc;
}

export function filterConfigSections(
  doc: LauncherConfigDocument,
  selected: ConfigSection[],
): LauncherConfigDocument["sections"] {
  const pick = new Set(selected);
  if (ALL_CONFIG_SECTIONS.every((s) => pick.has(s))) return structuredClone(doc.sections);
  const out: LauncherConfigDocument["sections"] = {};
  if (doc.sections.web) {
    const w: Record<string, unknown> = {};
    if (pick.has("settings")) {
      for (const k of ["theme", "spatialDepth", "language", "activePreset", "hideUnavailableFeatures", "autoBackupEnabled"]) {
        if (k in doc.sections.web) w[k] = doc.sections.web[k];
      }
    }
    if (pick.has("layout") && "pinnedNavRoutes" in doc.sections.web) w.pinnedNavRoutes = doc.sections.web.pinnedNavRoutes;
    if (pick.has("services")) {
      if ("featureOverrides" in doc.sections.web) w.featureOverrides = doc.sections.web.featureOverrides;
      if ("haExclusions" in doc.sections.web) w.haExclusions = doc.sections.web.haExclusions;
    }
    if (Object.keys(w).length > 0) out.web = w;
  }
  if (pick.has("plugins") && doc.sections.plugins) out.plugins = doc.sections.plugins;
  return out;
}

function countDiffKeys(cur: Record<string, unknown>, inc: Record<string, unknown>): number {
  let changed = 0;
  for (const [k, v] of Object.entries(inc)) {
    const cv = cur[k];
    if (v && typeof v === "object" && !Array.isArray(v) && cv && typeof cv === "object" && !Array.isArray(cv)) {
      changed += countDiffKeys(cv as Record<string, unknown>, v as Record<string, unknown>);
    } else if (canonicalStringify(v) !== canonicalStringify(cv)) {
      changed += 1;
    }
  }
  return changed;
}

export function computeConfigDiff(
  incoming: LauncherConfigDocument,
  current?: LauncherConfigDocument,
): ConfigDiffSummary {
  const sectionSummaries = ALL_CONFIG_SECTIONS.flatMap((section) => {
    const filtered = filterConfigSections(incoming, [section]);
    if (Object.keys(filtered).length === 0) return [];
    const curFiltered = current ? filterConfigSections(current, [section]) : {};
    const changed = countDiffKeys(curFiltered as Record<string, unknown>, filtered as Record<string, unknown>);
    return [{ section, label: `${section} (${changed} changed)`, changedKeys: changed }];
  });
  return {
    platform: incoming.meta.platform,
    incomingDeviceId: incoming.meta.deviceId,
    incomingAppVersion: incoming.meta.appVersion,
    hasEncryptedSecrets: Boolean(incoming.secretsEnc),
    sectionSummaries,
  };
}

export function parseConfigJsonText(raw: string): LauncherConfigDocument {
  const parsed = JSON.parse(raw) as Partial<LauncherConfigDocument>;
  if (!parsed || parsed.meta?.format !== "faserf.launcher.config" || parsed.meta?.schemaVersion !== 2) {
    throw new Error("Unsupported launcher config format (expected faserf.launcher.config v2)");
  }
  if (!parsed.sections || typeof parsed.sections !== "object") {
    throw new Error("Missing sections object");
  }
  return {
    meta: parsed.meta as LauncherConfigMeta,
    sections: parsed.sections,
    secretsEnc: parsed.secretsEnc,
    assets: Array.isArray(parsed.assets) ? parsed.assets : [],
    notices: Array.isArray(parsed.notices) ? parsed.notices : [],
  };
}

export function downloadConfigJson(doc: LauncherConfigDocument, filename?: string): void {
  const blob = new Blob([JSON.stringify(doc, null, 2)], { type: "application/json;charset=utf-8" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = filename ?? `launcher-config-${doc.meta.platform}-${doc.meta.deviceId}.json`;
  document.body.appendChild(a);
  a.click();
  a.remove();
  URL.revokeObjectURL(url);
}

const DAY_MS = 24 * 60 * 60 * 1000;

export class AutoBackup24hController {
  private readonly storageKey: string;
  private timerId: ReturnType<typeof setInterval> | null = null;

  constructor(
    deviceId: string,
    private readonly buildDoc: () => Promise<LauncherConfigDocument>,
    private readonly uploadDoc: (doc: LauncherConfigDocument) => Promise<{ unchanged?: boolean }>,
    private readonly isEnabled: () => boolean,
    private readonly now: () => number = () => Date.now(),
  ) {
    this.storageKey = `faserf_autobackup_${deviceId}`;
  }

  getState(): { lastBackupAt: number; lastSha256: string } {
    try {
      const raw = globalThis.localStorage?.getItem(this.storageKey);
      if (!raw) return { lastBackupAt: 0, lastSha256: "" };
      const parsed = JSON.parse(raw) as { lastBackupAt?: number; lastSha256?: string };
      return {
        lastBackupAt: Number(parsed.lastBackupAt) || 0,
        lastSha256: typeof parsed.lastSha256 === "string" ? parsed.lastSha256 : "",
      };
    } catch {
      return { lastBackupAt: 0, lastSha256: "" };
    }
  }

  private saveState(lastBackupAt: number, lastSha256: string): void {
    try {
      globalThis.localStorage?.setItem(this.storageKey, JSON.stringify({ lastBackupAt, lastSha256 }));
    } catch {
      // Ignore restricted storage contexts.
    }
  }

  async runIfDue(force = false): Promise<{ ran: boolean; skipped?: string; sha256?: string }> {
    if (!force && !this.isEnabled()) return { ran: false, skipped: "disabled" };
    const st = this.getState();
    const ts = this.now();
    if (!force && st.lastBackupAt > 0 && ts - st.lastBackupAt < DAY_MS) {
      return { ran: false, skipped: "not_due" };
    }
    const doc = await this.buildDoc();
    if (!force && st.lastSha256 && st.lastSha256 === doc.meta.contentSha256) {
      this.saveState(ts, doc.meta.contentSha256);
      return { ran: false, skipped: "unchanged", sha256: doc.meta.contentSha256 };
    }
    await this.uploadDoc(doc);
    this.saveState(ts, doc.meta.contentSha256);
    return { ran: true, sha256: doc.meta.contentSha256 };
  }

  start(): void {
    this.stop();
    void this.runIfDue(false);
    this.timerId = setInterval(() => {
      void this.runIfDue(false);
    }, 60 * 60 * 1000);
  }

  stop(): void {
    if (this.timerId !== null) {
      clearInterval(this.timerId);
      this.timerId = null;
    }
  }
}
