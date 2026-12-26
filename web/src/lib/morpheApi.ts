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
  name: string;
  package_name?: string;
  version: string;
  patched_at?: string;
  size_bytes?: number;
  download_url?: string;
  patches?: string[];
}

export interface MorpheBuildRun {
  id: string;
  app_id?: string;
  status: "queued" | "running" | "success" | "failed";
  started_at?: string;
  finished_at?: string;
  message?: string;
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
  const res = await apiJson<MorpheCatalogApp[] | { apps?: MorpheCatalogApp[]; catalog?: MorpheCatalogApp[] }>(
    "/api/v1/morphe/catalog.json",
  );
  if (Array.isArray(res)) return res;
  if (Array.isArray(res.apps)) return res.apps;
  if (Array.isArray(res.catalog)) return res.catalog;
  return [];
}

export async function fetchMorpheRuns(): Promise<MorpheBuildRun[]> {
  const res = await apiJson<MorpheBuildRun[] | { runs?: MorpheBuildRun[] }>("/api/v1/morphe/runs");
  if (Array.isArray(res)) return res;
  return Array.isArray(res.runs) ? res.runs : [];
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
