// SPDX-License-Identifier: GPL-3.0-only
import { apiJson } from "./api";

export type MorpheStorageMode = "local" | "r2" | "private_github";

export interface MorpheStatus {
  enabled?: boolean;
  installed?: boolean;
  availability?: "default_on" | "opt_in";
  storage_mode: MorpheStorageMode;
  patcher_version?: string;
  last_run_at?: string;
  private_only?: boolean;
}

export interface MorpheCatalogApp {
  id: string;
  app_id?: string;
  name: string;
  app_name?: string;
  package_name?: string;
  version: string;
  patched_at?: string;
  size_bytes?: number;
  download_url?: string;
  url?: string;
  patches?: string[];
}

export type MorpheRunStatus = "queued" | "running" | "success" | "succeeded" | "failed";

export interface MorpheBuildRun {
  id: string;
  run_id?: string;
  app_id?: string;
  status: MorpheRunStatus;
  started_at?: string;
  created_at?: string;
  finished_at?: string;
  message?: string;
}

export interface MorpheUpdateItem {
  app_id: string;
  name: string;
  current_version?: string;
  latest_version?: string;
  update_available?: boolean;
}

export interface MorpheUpdatesResult {
  ok?: boolean;
  updates: MorpheUpdateItem[];
  checked_at?: string;
  message?: string;
}

function toIsoString(val: unknown): string | undefined {
  if (val === undefined || val === null || val === "") return undefined;
  if (typeof val === "number" && Number.isFinite(val)) {
    return new Date(val).toISOString();
  }
  return String(val);
}

function normalizeApp(raw: Record<string, unknown>): MorpheCatalogApp {
  const id = String(raw.app_id ?? raw.id ?? raw.package_name ?? raw.app_name ?? raw.name ?? "");
  const name = String(raw.app_name ?? raw.name ?? id);
  const downloadUrl =
    typeof raw.download_url === "string"
      ? raw.download_url
      : typeof raw.url === "string"
        ? raw.url
        : undefined;
  return {
    id,
    app_id: id,
    name,
    app_name: name,
    package_name: typeof raw.package_name === "string" ? raw.package_name : undefined,
    version: String(raw.version ?? raw.built_version ?? "0.0.0"),
    patched_at: toIsoString(raw.patched_at),
    size_bytes: typeof raw.size_bytes === "number" ? raw.size_bytes : undefined,
    download_url: downloadUrl,
    url: downloadUrl,
    patches: Array.isArray(raw.patches) ? raw.patches.map(String) : undefined,
  };
}

function normalizeRun(raw: Record<string, unknown>): MorpheBuildRun {
  const id = String(raw.run_id ?? raw.id ?? "");
  const rawStatus = String(raw.status ?? "queued").toLowerCase();
  const status: MorpheRunStatus =
    rawStatus === "succeeded" || rawStatus === "success" || rawStatus === "running" || rawStatus === "failed"
      ? (rawStatus as MorpheRunStatus)
      : "queued";
  const startedAt = toIsoString(raw.started_at ?? raw.created_at ?? raw.updated_at);
  return {
    id,
    run_id: id,
    app_id: typeof raw.app_id === "string" ? raw.app_id : typeof raw.app_name === "string" ? raw.app_name : undefined,
    status,
    started_at: startedAt,
    created_at: toIsoString(raw.created_at) ?? startedAt,
    finished_at: toIsoString(raw.finished_at),
    message: typeof raw.message === "string" ? raw.message : typeof raw.error === "string" ? raw.error : undefined,
  };
}

export async function fetchMorpheStatus(): Promise<MorpheStatus> {
  const res = await apiJson<Partial<MorpheStatus>>("/api/v1/morphe/status");
  const mode = res.storage_mode;
  const storageMode: MorpheStorageMode =
    mode === "r2" || mode === "private_github" || mode === "local" ? mode : "local";
  return {
    ...res,
    storage_mode: storageMode,
  };
}

export async function fetchMorpheCatalog(): Promise<MorpheCatalogApp[]> {
  const res = await apiJson<
    Array<Record<string, unknown>> | { apps?: Array<Record<string, unknown>>; catalog?: Array<Record<string, unknown>> }
  >("/api/v1/morphe/catalog.json");
  const list = Array.isArray(res)
    ? res
    : Array.isArray(res.apps)
      ? res.apps
      : Array.isArray(res.catalog)
        ? res.catalog
        : [];
  return list.map(normalizeApp);
}

export async function fetchMorpheRuns(): Promise<MorpheBuildRun[]> {
  const res = await apiJson<Array<Record<string, unknown>> | { runs?: Array<Record<string, unknown>> }>(
    "/api/v1/morphe/runs",
  );
  const list = Array.isArray(res) ? res : Array.isArray(res.runs) ? res.runs : [];
  return list.map(normalizeRun);
}

export async function checkMorpheUpdates(): Promise<MorpheUpdatesResult> {
  const res = await apiJson<Record<string, unknown>>("/api/v1/morphe/check-updates");
  const rawList = Array.isArray(res.updates) ? res.updates : Array.isArray(res.items) ? res.items : [];
  const updates: MorpheUpdateItem[] = rawList.map((item) => {
    const r = item as Record<string, unknown>;
    const appId = String(r.app_id ?? r.id ?? r.app_name ?? r.name ?? "");
    return {
      app_id: appId,
      name: String(r.app_name ?? r.name ?? appId),
      current_version: typeof r.current_version === "string" ? r.current_version : undefined,
      latest_version: typeof r.latest_version === "string" ? r.latest_version : undefined,
      update_available: Boolean(r.update_available ?? (r.latest_version && r.latest_version !== r.current_version)),
    };
  });
  return {
    ok: res.ok !== false,
    updates,
    checked_at: toIsoString(res.checked_at),
    message: typeof res.message === "string" ? res.message : undefined,
  };
}

export async function triggerMorpheRebuild(appId?: string): Promise<{ ok: boolean; run_id?: string }> {
  return apiJson<{ ok: boolean; run_id?: string }>("/api/v1/morphe/run", {
    method: "POST",
    body: JSON.stringify(appId ? { app_id: appId } : {}),
  });
}

export async function triggerMorpheDeploy(appId?: string, target?: string): Promise<{ ok: boolean; message?: string }> {
  return apiJson<{ ok: boolean; message?: string }>("/api/v1/morphe/deploy", {
    method: "POST",
    body: JSON.stringify({
      ...(appId ? { app_id: appId } : {}),
      ...(target ? { target } : {}),
    }),
  });
}
