import { apiJson } from "./api";
import {
  loadPwaApps,
  mergePwaApps,
  normalizePwaApp,
  savePwaApps,
  type PwaAppEntry,
} from "./pwaAppsApi";

export {
  PWA_STARTER_TEMPLATES,
  isValidPwaUrl,
  loadPwaApps,
  mergePwaApps,
  removePwaApp,
  savePwaApps,
  upsertPwaApp,
  visiblePwaApps,
  type PwaAppEntry,
  type PwaStarterTemplate,
} from "./pwaAppsApi";

export type PluginCategory = "builtin" | "github" | "ai" | "audio";
export type PluginKind =
  | "virtual_app"
  | "interface"
  | "system_feature"
  | "media_provider"
  | "audio_provider"
  | "autonomous_assistant"
  | "notification_source"
  | "official"
  | "community";

export const PLUGIN_KIND_LABELS: Record<PluginKind, string> = {
  virtual_app: "Virtual App",
  interface: "Interface",
  system_feature: "System Feature",
  media_provider: "Media Provider",
  audio_provider: "Audio Provider",
  autonomous_assistant: "Autonomous Assistant",
  notification_source: "Notification Source",
  official: "Official",
  community: "Community",
};

export function formatPluginKindLabel(kind?: string): string | undefined {
  if (!kind) return undefined;
  const key = kind.trim().toLowerCase() as PluginKind;
  return PLUGIN_KIND_LABELS[key] ?? kind;
}

export type PluginPlatformId = "android_tv" | "android_phone" | "windows" | "web";
export type PluginAvailability = "default_on" | "opt_in";
export type PluginPlatformCapability = "native" | "remote_relay" | "unsupported";
export type PluginStoreFilter =
  | "all"
  | "virtual_apps"
  | "interfaces"
  | "system"
  | "media_audio"
  | "community_ai";

export const ALL_PLATFORMS: PluginPlatformId[] = ["android_tv", "android_phone", "windows", "web"];

export interface PluginSchemaField {
  key: string;
  label: string;
  type: string;
  default?: unknown;
  placeholder?: string;
}

export interface PluginChangelogEntry {
  date: string;
  sha: string;
  short_sha: string;
  subject: string;
  type: string;
  commit_url?: string;
}

export interface PluginCatalogMeta {
  updated_at?: string;
  created_at?: string;
  commit_count?: number;
  changelog?: PluginChangelogEntry[];
  docs_markdown?: string;
  store_url?: string;
  docs_url?: string;
  source_url?: string;
  issues_url?: string;
  my_url?: string;
  app_link?: string;
}

export const PUBLIC_STORE_BASE = "https://faserf.github.io/smarthome-launcher";
export const PUBLIC_REPO_BASE = "https://github.com/FaserF/smarthome-launcher";

export function buildPluginStoreUrl(slug: string): string {
  return `${PUBLIC_STORE_BASE}/store/${encodeURIComponent(slug)}/`;
}
export function buildPluginDocsUrl(slug: string): string {
  return `${PUBLIC_STORE_BASE}/docs/plugins/${encodeURIComponent(slug)}/`;
}
export function buildPluginSourceUrl(slug: string): string {
  return `${PUBLIC_REPO_BASE}/tree/main/plugins/${encodeURIComponent(slug)}`;
}
export function buildPluginMyLink(slug: string): string {
  return `${PUBLIC_STORE_BASE}/my/?redirect=plugin&slug=${encodeURIComponent(slug)}`;
}
export function buildPluginAppLink(slug: string): string {
  return `faserf-app://store/plugin/${encodeURIComponent(slug)}`;
}
export function buildPwaConnectUrl(origin?: string): string {
  const base = origin ?? (typeof window !== "undefined" ? window.location.origin : "");
  return `${PUBLIC_STORE_BASE}/my/?set_instance=${encodeURIComponent(base)}`;
}

export interface SyncedPluginItem {
  id: string;
  name: string;
  version: string;
  enabled: boolean;
  installed: boolean;
  category: PluginCategory;
  kind?: PluginKind | string;
  schema_version?: string;
  platforms?: PluginPlatformId[];
  platform_overrides?: Record<string, boolean>;
  availability?: PluginAvailability;
  preset_defaults?: Record<string, boolean>;
  platform_capabilities?: Record<string, PluginPlatformCapability>;
  companion_requirements?: string[];
  facets?: string[];
  core_protected?: boolean;
  removable?: boolean;
  virtual_app_id?: string;
  raw_category?: string;
  description?: string;
  repo_url?: string;
  catalog_meta?: PluginCatalogMeta;
  pending_update?: { version: string } | null;
  settings?: Record<string, unknown>;
  schema?: PluginSchemaField[];
  tombstone?: boolean;
}

export interface PluginSyncState {
  synced: boolean;
  lastSyncedAt: string | null;
  tombstones: string[];
  plugins: SyncedPluginItem[];
  pwaApps: PwaAppEntry[];
}

const TOMBSTONES_KEY = "smarthome_plugin_tombstones";

export function readLocalTombstones(): string[] {
  try {
    const raw = localStorage.getItem(TOMBSTONES_KEY);
    const parsed = raw ? (JSON.parse(raw) as unknown) : [];
    return Array.isArray(parsed) ? parsed.map((x) => String(x)) : [];
  } catch {
    return [];
  }
}

export function writeLocalTombstones(ids: string[]): void {
  try {
    localStorage.setItem(TOMBSTONES_KEY, JSON.stringify(Array.from(new Set(ids))));
  } catch {
    // Storage unavailable
  }
}

export function isPluginCoreProtected(plugin: SyncedPluginItem): boolean {
  return Boolean(plugin.core_protected || plugin.removable === false || plugin.id === "app-store");
}

export function getWebCapability(plugin: SyncedPluginItem): PluginPlatformCapability {
  const explicit = plugin.platform_capabilities?.web;
  if (explicit === "native" || explicit === "remote_relay" || explicit === "unsupported") return explicit;
  return supportsWebPlatform(plugin) ? "native" : "unsupported";
}

export function isOptInPlugin(plugin: SyncedPluginItem): boolean {
  return plugin.availability === "opt_in";
}

export function supportsWebPlatform(plugin: SyncedPluginItem): boolean {
  if (plugin.platform_capabilities?.web === "unsupported") return false;
  if (!plugin.platforms || plugin.platforms.length === 0) return true;
  return plugin.platforms.includes("web");
}

export function matchesStoreFilter(plugin: SyncedPluginItem, filter: PluginStoreFilter): boolean {
  if (filter === "all") return true;
  const kind = (plugin.kind ?? "").toLowerCase();
  const rawCat = (plugin.raw_category ?? "").toLowerCase();
  const facets = (plugin.facets ?? []).map((f) => f.toLowerCase());
  switch (filter) {
    case "virtual_apps":
      return kind === "virtual_app" || Boolean(plugin.virtual_app_id) || facets.includes("virtual_app");
    case "interfaces":
      return kind === "interface" || facets.includes("connector_interface");
    case "system":
      return kind === "system_feature" || rawCat === "system" || rawCat === "wellbeing" || rawCat === "peripherals";
    case "media_audio":
      return (
        plugin.category === "audio" ||
        rawCat === "media" ||
        kind === "media_provider" ||
        kind === "audio_provider" ||
        facets.includes("media_provider") ||
        facets.includes("audio_provider")
      );
    case "community_ai":
      return (
        plugin.category === "github" ||
        plugin.category === "ai" ||
        rawCat === "ai" ||
        kind === "autonomous_assistant"
      );
    default:
      return true;
  }
}

function classifyPlugin(raw: Record<string, unknown>): PluginCategory {
  const explicit = String(raw.category ?? "").toLowerCase();
  if (explicit === "builtin" || explicit === "github" || explicit === "ai" || explicit === "audio") {
    return explicit;
  }
  const id = String(raw.id ?? raw.slug ?? "").toLowerCase();
  const repo = String(raw.repo_url ?? "").toLowerCase();
  if (id.includes("audio") || id.includes("music") || id.includes("lyric") || id.includes("stream")) return "audio";
  if (id.includes("ai") || id.includes("hermes") || id.includes("agy") || id.includes("llm")) return "ai";
  if (repo.includes("github.com") || repo.startsWith("http")) return "github";
  return "builtin";
}

function parsePlatforms(raw: unknown): PluginPlatformId[] | undefined {
  if (!Array.isArray(raw)) return undefined;
  const out = raw
    .map((p) => String(p).trim().toLowerCase())
    .filter((p): p is PluginPlatformId => ALL_PLATFORMS.includes(p as PluginPlatformId));
  return out.length > 0 ? out : undefined;
}

function parseCapabilities(raw: unknown): Record<string, PluginPlatformCapability> | undefined {
  if (!raw || typeof raw !== "object") return undefined;
  const out: Record<string, PluginPlatformCapability> = {};
  for (const [k, v] of Object.entries(raw as Record<string, unknown>)) {
    const norm = String(v).trim().toLowerCase();
    if (norm === "native" || norm === "remote_relay" || norm === "unsupported") {
      out[k.toLowerCase()] = norm;
    }
  }
  return Object.keys(out).length > 0 ? out : undefined;
}

function normalizePlugin(raw: Record<string, unknown>): SyncedPluginItem {
  const id = String(raw.id ?? raw.slug ?? "");
  const pending = raw.pending_update as { version?: string } | null | undefined;
  const coreProtected = Boolean(raw.core_protected ?? id === "app-store");
  const removable = raw.removable !== undefined ? Boolean(raw.removable) : !coreProtected;
  const avail = raw.availability === "opt_in" || raw.availability === "default_on" ? raw.availability : undefined;
  return {
    id,
    name: String(raw.name ?? (id || "Plugin")),
    version: String(raw.version ?? "1.0.0"),
    enabled: Boolean(raw.enabled ?? true),
    installed: raw.installed !== undefined ? Boolean(raw.installed) : true,
    category: classifyPlugin(raw),
    kind: typeof raw.kind === "string" && raw.kind.trim() ? raw.kind.trim().toLowerCase() : undefined,
    schema_version: typeof raw.schema_version === "string" ? raw.schema_version : undefined,
    platforms: parsePlatforms(raw.platforms),
    platform_overrides:
      raw.platform_overrides && typeof raw.platform_overrides === "object"
        ? (raw.platform_overrides as Record<string, boolean>)
        : undefined,
    availability: avail,
    preset_defaults:
      raw.preset_defaults && typeof raw.preset_defaults === "object"
        ? (raw.preset_defaults as Record<string, boolean>)
        : undefined,
    platform_capabilities: parseCapabilities(raw.platform_capabilities),
    companion_requirements: Array.isArray(raw.companion_requirements)
      ? raw.companion_requirements.map(String).filter(Boolean)
      : undefined,
    facets: Array.isArray(raw.facets) ? raw.facets.map(String) : undefined,
    core_protected: coreProtected,
    removable,
    virtual_app_id: typeof raw.virtual_app_id === "string" ? raw.virtual_app_id : undefined,
    raw_category: typeof raw.category === "string" ? raw.category : undefined,
    description: typeof raw.description === "string" ? raw.description : undefined,
    repo_url: typeof raw.repo_url === "string" ? raw.repo_url : undefined,
    pending_update: pending?.version ? { version: String(pending.version) } : null,
    settings: (raw.settings as Record<string, unknown>) ?? (raw.options as Record<string, unknown>) ?? {},
    schema: Array.isArray(raw.schema) ? (raw.schema as PluginSchemaField[]) : [],
  };
}

interface SyncResponseShape {
  synced?: boolean;
  last_synced_at?: string;
  updated_at_ms?: number;
  tombstones?: string[] | Record<string, number>;
  plugins?: Array<Record<string, unknown>>;
  entries?: Record<string, Record<string, unknown>>;
  pwa_apps?: Array<Record<string, unknown>>;
}

function extractRawItems(res: SyncResponseShape): Array<Record<string, unknown>> {
  if (Array.isArray(res.plugins)) return res.plugins;
  if (res.entries && typeof res.entries === "object") {
    return Object.entries(res.entries).map(([slug, entry]) => ({ id: slug, slug, ...entry }));
  }
  return [];
}

function extractPwaApps(res: SyncResponseShape): PwaAppEntry[] {
  const remote = Array.isArray(res.pwa_apps)
    ? res.pwa_apps
        .map((item) => (item && typeof item === "object" ? normalizePwaApp(item) : null))
        .filter((x): x is PwaAppEntry => x !== null)
    : [];
  const merged = mergePwaApps(loadPwaApps(), remote);
  savePwaApps(merged);
  return merged;
}

export async function fetchPluginSyncState(): Promise<PluginSyncState> {
  const localTombstones = readLocalTombstones();
  let synced = false;
  let lastSyncedAt: string | null = null;
  let tombstones = [...localTombstones];
  let pwaApps = loadPwaApps();
  const byId = new Map<string, SyncedPluginItem>();

  try {
    const syncRes = await apiJson<SyncResponseShape>("/api/v1/launcher/plugins/sync");
    synced = Boolean(syncRes.synced ?? true);
    lastSyncedAt =
      syncRes.last_synced_at ??
      (typeof syncRes.updated_at_ms === "number" && syncRes.updated_at_ms > 0
        ? new Date(syncRes.updated_at_ms).toISOString()
        : new Date().toISOString());
    if (Array.isArray(syncRes.tombstones)) {
      tombstones = Array.from(new Set([...localTombstones, ...syncRes.tombstones.map(String)]));
      writeLocalTombstones(tombstones);
    } else if (syncRes.tombstones && typeof syncRes.tombstones === "object") {
      tombstones = Array.from(new Set([...localTombstones, ...Object.keys(syncRes.tombstones)]));
      writeLocalTombstones(tombstones);
    }
    for (const p of extractRawItems(syncRes)) {
      const item = normalizePlugin(p);
      if (item.id && !tombstones.includes(item.id)) byId.set(item.id, item);
    }
    pwaApps = extractPwaApps(syncRes);
  } catch {
    // Backend sync endpoint unavailable; merge from extensions API below
  }

  try {
    const extRes = await apiJson<{ extensions?: Array<Record<string, unknown>> }>("/api/v1/extensions");
    for (const e of extRes.extensions ?? []) {
      const item = normalizePlugin(e);
      if (item.id && !tombstones.includes(item.id)) byId.set(item.id, item);
    }
    if (!synced && byId.size > 0) lastSyncedAt = null;
  } catch {
    // Offline or unauthorized
  }

  return { synced, lastSyncedAt, tombstones, plugins: Array.from(byId.values()), pwaApps };
}

export async function pushPluginSync(
  tombstones: string[],
  plugins?: SyncedPluginItem[],
  pwaApps?: PwaAppEntry[],
): Promise<PluginSyncState> {
  const nowMs = Date.now();
  const cleanTombstones = Array.from(new Set([...readLocalTombstones(), ...tombstones]));
  writeLocalTombstones(cleanTombstones);
  const tombstonesMap: Record<string, number> = {};
  for (const id of cleanTombstones) tombstonesMap[id] = nowMs;
  const entriesMap: Record<string, Record<string, unknown>> = {};
  for (const p of plugins ?? []) {
    entriesMap[p.id] = {
      slug: p.id,
      schema_version: p.schema_version ?? "2.0",
      kind: p.kind ?? (p.category === "audio" ? "AUDIO_EXTENSION" : "OFFICIAL"),
      version: p.version,
      repo_url: p.repo_url ?? "",
      installed: p.installed,
      enabled: p.enabled,
      platforms: p.platforms ?? [],
      platform_overrides: p.platform_overrides ?? {},
      options: p.settings ?? {},
      updated_at_ms: nowMs,
    };
  }
  const outgoingPwaApps = pwaApps ?? loadPwaApps();
  const res = await apiJson<SyncResponseShape>("/api/v1/launcher/plugins/sync", {
    method: "POST",
    body: JSON.stringify({
      custom_repos: [],
      entries: entriesMap,
      tombstones: tombstonesMap,
      pwa_apps: outgoingPwaApps,
      updated_at_ms: nowMs,
    }),
  });
  const serverTombstones = Array.isArray(res.tombstones)
    ? res.tombstones.map(String)
    : res.tombstones && typeof res.tombstones === "object"
      ? Object.keys(res.tombstones)
      : [];
  const mergedTombstones = Array.from(new Set([...cleanTombstones, ...serverTombstones]));
  writeLocalTombstones(mergedTombstones);
  return {
    synced: Boolean(res.synced ?? true),
    lastSyncedAt:
      res.last_synced_at ??
      (typeof res.updated_at_ms === "number" && res.updated_at_ms > 0
        ? new Date(res.updated_at_ms).toISOString()
        : new Date().toISOString()),
    tombstones: mergedTombstones,
    plugins: extractRawItems(res).map(normalizePlugin).filter((p) => p.id && !mergedTombstones.includes(p.id)),
    pwaApps: extractPwaApps(res),
  };
}

export async function softUninstallPlugin(id: string, plugins: SyncedPluginItem[]): Promise<SyncedPluginItem[]> {
  const updated = plugins.map((p) => (p.id === id && !isPluginCoreProtected(p) ? { ...p, installed: false, enabled: false } : p));
  try {
    await pushPluginSync(readLocalTombstones(), updated);
  } catch {
    // Keep local soft-uninstall state until next sync
  }
  return updated;
}

export async function reinstallPlugin(id: string, plugins: SyncedPluginItem[]): Promise<SyncedPluginItem[]> {
  const updated = plugins.map((p) => (p.id === id ? { ...p, installed: true, enabled: true } : p));
  const nextTombstones = readLocalTombstones().filter((t) => t !== id);
  writeLocalTombstones(nextTombstones);
  try {
    await pushPluginSync(nextTombstones, updated);
  } catch {
    // Keep local reinstall state until next sync
  }
  return updated;
}

export async function toggleExtensionState(extId: string, enabled: boolean): Promise<boolean> {
  const res = await apiJson<{ enabled?: boolean }>(
    `/api/v1/extensions/${encodeURIComponent(extId)}/toggle?enabled=${enabled ? "true" : "false"}`,
    { method: "POST" },
  );
  return Boolean(res.enabled ?? enabled);
}

export async function installExtensionFromUrl(url: string): Promise<{ installed: string; version: string }> {
  return apiJson<{ installed: string; version: string }>("/api/v1/extensions/install", {
    method: "POST",
    body: JSON.stringify({ url: url.trim(), approve_escalations: true }),
  });
}

export async function uninstallExtensionWithTombstone(extId: string): Promise<string[]> {
  try {
    await apiJson(`/api/v1/extensions/${encodeURIComponent(extId)}`, { method: "DELETE" });
  } catch {
    // Still record tombstone for Launcher fleet propagation
  }
  const next = Array.from(new Set([...readLocalTombstones(), extId]));
  writeLocalTombstones(next);
  try {
    await pushPluginSync(next);
  } catch {
    // Will propagate on next manual sync
  }
  return next;
}

export async function checkExtensionUpdates(): Promise<number> {
  const res = await apiJson<{ updates_available?: number }>("/api/v1/extensions/check-updates", { method: "POST" });
  return Number(res.updates_available ?? 0);
}

export async function upgradeExtension(extId: string): Promise<{ id: string; version: string }> {
  return apiJson<{ id: string; version: string }>(
    `/api/v1/extensions/${encodeURIComponent(extId)}/approve-update`,
    { method: "POST" },
  );
}

export async function updateAllExtensions(): Promise<number> {
  const res = await apiJson<{ updated?: unknown[] }>("/api/v1/extensions/update-all", { method: "POST" });
  return Array.isArray(res.updated) ? res.updated.length : 0;
}

export async function saveExtensionOptions(extId: string, settings: Record<string, unknown>): Promise<Record<string, unknown>> {
  const res = await apiJson<{ settings?: Record<string, unknown> }>(
    `/api/v1/extensions/${encodeURIComponent(extId)}/settings`,
    { method: "POST", body: JSON.stringify({ settings }) },
  );
  return res.settings ?? settings;
}

export async function fetchPluginCatalog(): Promise<Record<string, PluginCatalogMeta>> {
  try {
    const res = await apiJson<{ plugins?: Array<Record<string, unknown>> }>("/api/v1/launcher/plugins/catalog");
    const map: Record<string, PluginCatalogMeta> = {};
    for (const item of res.plugins ?? []) {
      const slug = String(item.slug ?? "").trim();
      if (!slug) continue;
      map[slug] = {
        updated_at: typeof item.updated_at === "string" ? item.updated_at : undefined,
        created_at: typeof item.created_at === "string" ? item.created_at : undefined,
        commit_count: typeof item.commit_count === "number" ? item.commit_count : undefined,
        changelog: Array.isArray(item.changelog) ? (item.changelog as PluginChangelogEntry[]) : undefined,
        docs_markdown: typeof item.docs_markdown === "string" ? item.docs_markdown : undefined,
        store_url: typeof item.store_url === "string" ? item.store_url : undefined,
        docs_url: typeof item.docs_url === "string" ? item.docs_url : undefined,
        source_url: typeof item.source_url === "string" ? item.source_url : undefined,
        issues_url: typeof item.issues_url === "string" ? item.issues_url : undefined,
        my_url: typeof item.my_url === "string" ? item.my_url : undefined,
        app_link: typeof item.app_link === "string" ? item.app_link : undefined,
      };
    }
    return map;
  } catch {
    return {};
  }
}
