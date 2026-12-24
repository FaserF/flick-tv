import { apiJson } from "./api";

export type PluginCategory = "builtin" | "github" | "ai" | "audio";

export interface PluginSchemaField {
  key: string;
  label: string;
  type: string;
  default?: unknown;
  placeholder?: string;
}

export interface SyncedPluginItem {
  id: string;
  name: string;
  version: string;
  enabled: boolean;
  category: PluginCategory;
  description?: string;
  repo_url?: string;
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

function classifyPlugin(raw: Record<string, unknown>): PluginCategory {
  const explicit = String(raw.category ?? "").toLowerCase();
  if (explicit === "builtin" || explicit === "github" || explicit === "ai" || explicit === "audio") {
    return explicit;
  }
  const id = String(raw.id ?? "").toLowerCase();
  const repo = String(raw.repo_url ?? "").toLowerCase();
  if (id.includes("audio") || id.includes("music") || id.includes("lyric") || id.includes("stream")) return "audio";
  if (id.includes("ai") || id.includes("hermes") || id.includes("agy") || id.includes("llm")) return "ai";
  if (repo.includes("github.com") || repo.startsWith("http")) return "github";
  return "builtin";
}

function normalizePlugin(raw: Record<string, unknown>): SyncedPluginItem {
  const pending = raw.pending_update as { version?: string } | null | undefined;
  return {
    id: String(raw.id ?? ""),
    name: String(raw.name ?? raw.id ?? "Plugin"),
    version: String(raw.version ?? "1.0.0"),
    enabled: Boolean(raw.enabled ?? true),
    category: classifyPlugin(raw),
    description: typeof raw.description === "string" ? raw.description : undefined,
    repo_url: typeof raw.repo_url === "string" ? raw.repo_url : undefined,
    pending_update: pending?.version ? { version: String(pending.version) } : null,
    settings: (raw.settings as Record<string, unknown>) ?? {},
    schema: Array.isArray(raw.schema) ? (raw.schema as PluginSchemaField[]) : [],
  };
}

export async function fetchPluginSyncState(): Promise<PluginSyncState> {
  const localTombstones = readLocalTombstones();
  let synced = false;
  let lastSyncedAt: string | null = null;
  let tombstones = [...localTombstones];
  const byId = new Map<string, SyncedPluginItem>();

  try {
    const syncRes = await apiJson<{
      synced?: boolean;
      last_synced_at?: string;
      updated_at_ms?: number;
      tombstones?: string[] | Record<string, number>;
      plugins?: Array<Record<string, unknown>>;
      entries?: Record<string, Record<string, unknown>>;
    }>("/api/v1/launcher/plugins/sync");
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
    const rawItems = Array.isArray(syncRes.plugins)
      ? syncRes.plugins
      : syncRes.entries && typeof syncRes.entries === "object"
        ? Object.entries(syncRes.entries).map(([slug, entry]) => ({ id: slug, slug, ...entry }))
        : [];
    for (const p of rawItems) {
      const item = normalizePlugin(p);
      if (item.id && !tombstones.includes(item.id)) byId.set(item.id, item);
    }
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

  return { synced, lastSyncedAt, tombstones, plugins: Array.from(byId.values()) };
}

export async function pushPluginSync(tombstones: string[], plugins?: SyncedPluginItem[]): Promise<PluginSyncState> {
  const nowMs = Date.now();
  const cleanTombstones = Array.from(new Set([...readLocalTombstones(), ...tombstones]));
  writeLocalTombstones(cleanTombstones);
  const tombstonesMap: Record<string, number> = {};
  for (const id of cleanTombstones) {
    tombstonesMap[id] = nowMs;
  }
  const entriesMap: Record<string, Record<string, unknown>> = {};
  for (const p of plugins ?? []) {
    entriesMap[p.id] = {
      slug: p.id,
      kind: p.category === "audio" ? "AUDIO_EXTENSION" : "OFFICIAL",
      version: p.version,
      repo_url: p.repo_url ?? "",
      enabled: p.enabled,
      options: p.settings ?? {},
      secrets_enc: "",
      updated_at_ms: nowMs,
      permission_approval_token: "",
    };
  }
  const res = await apiJson<{
    synced?: boolean;
    last_synced_at?: string;
    updated_at_ms?: number;
    tombstones?: string[] | Record<string, number>;
    plugins?: Array<Record<string, unknown>>;
    entries?: Record<string, Record<string, unknown>>;
  }>("/api/v1/launcher/plugins/sync", {
    method: "POST",
    body: JSON.stringify({
      custom_repos: [],
      entries: entriesMap,
      tombstones: tombstonesMap,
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
  const rawItems = Array.isArray(res.plugins)
    ? res.plugins
    : res.entries && typeof res.entries === "object"
      ? Object.entries(res.entries).map(([slug, entry]) => ({ id: slug, slug, ...entry }))
      : [];
  return {
    synced: Boolean(res.synced ?? true),
    lastSyncedAt:
      res.last_synced_at ??
      (typeof res.updated_at_ms === "number" && res.updated_at_ms > 0
        ? new Date(res.updated_at_ms).toISOString()
        : new Date().toISOString()),
    tombstones: mergedTombstones,
    plugins: rawItems.map(normalizePlugin).filter((p) => p.id && !mergedTombstones.includes(p.id)),
  };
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
