// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { Download, HardDrive, PackageCheck, Play, RefreshCw, Rocket, SearchCheck } from "lucide-react";
import { useI18n } from "../i18n";
import {
  checkMorpheUpdates,
  fetchMorpheCatalog,
  fetchMorpheRuns,
  fetchMorpheStatus,
  triggerMorpheDeploy,
  triggerMorpheRebuild,
  type MorpheBuildRun,
  type MorpheCatalogApp,
  type MorpheRunStatus,
  type MorpheStatus,
  type MorpheStorageMode,
  type MorpheUpdateItem,
} from "../lib/morpheApi";

export interface MorpheAppsPanelProps {
  active?: boolean;
  installed?: boolean;
  optIn?: boolean;
  onEnableOrReinstall?: () => void;
}

const STORAGE_BADGE: Record<MorpheStorageMode, string> = {
  local: "bg-surface-2 text-text-muted ring-1 ring-border",
  r2: "bg-sky-500/15 text-accent-text ring-1 ring-sky-400/30",
  private_github: "bg-violet-500/15 text-violet-300 ring-1 ring-violet-400/30",
};

const RUN_STATUS_STYLE: Record<MorpheRunStatus, string> = {
  queued: "bg-surface-2 text-text-muted",
  running: "bg-sky-500/15 text-accent-text",
  success: "bg-emerald-500/15 text-ok",
  succeeded: "bg-emerald-500/15 text-ok",
  failed: "bg-rose-500/15 text-err",
};

export function MorpheAppsPanel({
  active = true,
  installed = true,
  optIn = true,
  onEnableOrReinstall,
}: MorpheAppsPanelProps) {
  const { t } = useI18n();
  const [status, setStatus] = useState<MorpheStatus | null>(null);
  const [catalog, setCatalog] = useState<MorpheCatalogApp[]>([]);
  const [runs, setRuns] = useState<MorpheBuildRun[]>([]);
  const [updates, setUpdates] = useState<MorpheUpdateItem[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  const loadAll = useCallback(async () => {
    setBusy(true);
    try {
      const [st, cat, rn] = await Promise.all([
        fetchMorpheStatus(),
        fetchMorpheCatalog(),
        fetchMorpheRuns(),
      ]);
      setStatus(st);
      setCatalog(cat);
      setRuns(rn);
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  }, [t]);

  useEffect(() => {
    if (!active || !installed) return;
    void loadAll();
  }, [active, installed, loadAll]);

  if (!active || !installed) {
    return (
      <section
        data-morphe-state={installed ? "disabled" : "uninstalled"}
        className="rounded-2xl border border-dashed border-border bg-surface/40 p-5 space-y-2"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <div className="flex items-center gap-2">
              <h2 className="text-sm font-semibold text-text">{t("morphe.title")}</h2>
              {optIn && (
                <span className="rounded bg-violet-500/15 px-1.5 py-0.5 text-[10px] font-medium text-violet-300 ring-1 ring-violet-400/30">
                  {t("plugins.opt_in_badge")}
                </span>
              )}
            </div>
            <p className="text-xs text-text-muted">
              {installed ? t("morphe.disabled_hint") : t("morphe.uninstalled_hint")}
            </p>
          </div>
          {onEnableOrReinstall && (
            <button
              type="button"
              onClick={onEnableOrReinstall}
              className="rounded-xl bg-sky-500 px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-sky-400"
            >
              {installed ? t("plugins.toggle_enable") : t("plugins.reinstall")}
            </button>
          )}
        </div>
      </section>
    );
  }

  const handleRebuild = async (appId?: string) => {
    setBusy(true);
    try {
      await triggerMorpheRebuild(appId);
      setNotice(t("morphe.rebuild_triggered"));
      await loadAll();
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleCheckUpdates = async () => {
    setBusy(true);
    try {
      const res = await checkMorpheUpdates();
      setUpdates(res.updates);
      const count = res.updates.filter((u) => u.update_available).length;
      setNotice(res.message ?? (count > 0 ? `${count} update(s) available.` : "All patched apps up to date."));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleDeploy = async (appId?: string) => {
    setBusy(true);
    try {
      const res = await triggerMorpheDeploy(appId);
      setNotice(res.message ?? t("morphe.deploy_triggered"));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const storageMode: MorpheStorageMode = status?.storage_mode ?? "local";

  return (
    <section className="rounded-2xl border border-border bg-surface/50 p-4 space-y-4">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <h2 className="text-sm font-semibold text-text flex items-center gap-1.5">
              <PackageCheck className="h-4 w-4 text-accent-text" aria-hidden="true" />
              {t("morphe.title")}
            </h2>
            <span
              data-storage-mode={storageMode}
              className={`inline-flex items-center gap-1 rounded px-2 py-0.5 text-[10px] font-medium ${STORAGE_BADGE[storageMode]}`}
            >
              <HardDrive className="h-3 w-3" aria-hidden="true" />
              {t(`morphe.storage_${storageMode}`)}
            </span>
            {status?.patcher_version && (
              <span className="rounded bg-surface-2 px-1.5 py-0.5 font-mono text-[10px] text-text-muted">
                v{status.patcher_version}
              </span>
            )}
          </div>
          <p className="text-xs text-text-muted">{t("morphe.subtitle")}</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            disabled={busy}
            onClick={() => void handleCheckUpdates()}
            className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2 disabled:opacity-50"
          >
            <SearchCheck className="h-3.5 w-3.5" aria-hidden="true" />
            Check Updates
          </button>
          <button
            type="button"
            disabled={busy}
            onClick={() => void handleRebuild()}
            className="inline-flex items-center gap-1 rounded-xl bg-sky-500 px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50"
          >
            <Play className="h-3.5 w-3.5" aria-hidden="true" />
            {t("morphe.trigger_rebuild")}
          </button>
          <button
            type="button"
            disabled={busy}
            onClick={() => void handleDeploy()}
            className="inline-flex items-center gap-1 rounded-xl bg-emerald-500/20 px-3 py-1.5 text-xs font-semibold text-ok ring-1 ring-emerald-400/30 hover:bg-emerald-500/30 disabled:opacity-50"
          >
            <Rocket className="h-3.5 w-3.5" aria-hidden="true" />
            {t("morphe.deploy_fleet")}
          </button>
          <button
            type="button"
            disabled={busy}
            onClick={() => void loadAll()}
            aria-label={t("smarthome.refresh")}
            className="rounded-xl border border-border bg-bg/70 p-1.5 text-text-muted hover:text-text"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${busy ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
          </button>
        </div>
      </div>

      {notice && <p className="text-xs font-medium text-accent-text">{notice}</p>}

      {updates && updates.length > 0 && (
        <ul className="space-y-1 rounded-xl border border-border bg-bg/50 p-2.5 text-xs">
          {updates.map((u) => (
            <li key={u.app_id} className="flex items-center justify-between gap-2">
              <span className="font-medium text-text">{u.name}</span>
              <span className="font-mono text-[10px] text-text-muted">
                {u.current_version ?? "?"} → {u.latest_version ?? "?"}{" "}
                {u.update_available ? <span className="text-ok">(update)</span> : null}
              </span>
            </li>
          ))}
        </ul>
      )}

      {catalog.length === 0 ? (
        <p className="text-xs text-text-muted">{t("morphe.catalog_empty")}</p>
      ) : (
        <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
          {catalog.map((app) => {
            const appId = app.app_id ?? app.id;
            const dl = app.download_url ?? app.url;
            return (
              <div key={appId} className="rounded-xl border border-border bg-bg/60 p-3 space-y-2">
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="truncate text-xs font-semibold text-text">{app.app_name ?? app.name}</div>
                    {app.package_name && (
                      <div className="truncate font-mono text-[10px] text-text-muted">{app.package_name}</div>
                    )}
                  </div>
                  <span className="rounded bg-surface-2 px-1.5 py-0.5 font-mono text-[10px] text-text-muted">
                    v{app.version}
                  </span>
                </div>
                {app.patches && app.patches.length > 0 && (
                  <div className="flex flex-wrap gap-1">
                    {app.patches.map((patch) => (
                      <span key={patch} className="rounded bg-surface-2 px-1.5 py-0.5 text-[10px] text-text-muted">
                        {patch}
                      </span>
                    ))}
                  </div>
                )}
                <div className="flex flex-wrap gap-1.5">
                  <button
                    type="button"
                    disabled={busy}
                    onClick={() => void handleRebuild(appId)}
                    className="rounded-lg border border-border bg-surface px-2.5 py-1 text-[11px] text-text hover:bg-surface-2 disabled:opacity-50"
                  >
                    {t("morphe.rebuild_app")}
                  </button>
                  <button
                    type="button"
                    disabled={busy}
                    onClick={() => void handleDeploy(appId)}
                    className="rounded-lg bg-sky-500/20 px-2.5 py-1 text-[11px] font-medium text-accent-text hover:bg-sky-500/30 disabled:opacity-50"
                  >
                    {t("morphe.deploy_app")}
                  </button>
                  {dl && (
                    <a
                      href={dl}
                      download
                      className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg/70 px-2.5 py-1 text-[11px] text-text hover:bg-surface-2"
                    >
                      <Download className="h-3 w-3" aria-hidden="true" />
                      APK
                    </a>
                  )}
                </div>
              </div>
            );
          })}
        </div>
      )}

      <div className="space-y-2 border-t border-border pt-3">
        <h3 className="text-xs font-semibold text-text">{t("morphe.runs_title")}</h3>
        {runs.length === 0 ? (
          <p className="text-xs text-text-muted">{t("morphe.runs_empty")}</p>
        ) : (
          <ul className="space-y-1.5">
            {runs.slice(0, 8).map((run) => {
              const stamp = run.started_at ?? run.created_at;
              return (
                <li
                  key={run.run_id ?? run.id}
                  className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border bg-bg/50 px-3 py-1.5 text-xs"
                >
                  <div className="flex items-center gap-2">
                    <span className={`rounded px-1.5 py-0.5 text-[10px] font-semibold uppercase ${RUN_STATUS_STYLE[run.status]}`}>
                      {run.status}
                    </span>
                    <span className="font-mono text-[11px] text-text">{run.app_id ?? "all"}</span>
                    {run.message && <span className="text-text-muted">{run.message}</span>}
                  </div>
                  {stamp && (
                    <span className="font-mono text-[10px] text-text-subtle">
                      {stamp.slice(0, 16).replace("T", " ")}
                    </span>
                  )}
                </li>
              );
            })}
          </ul>
        )}
      </div>
    </section>
  );
}
