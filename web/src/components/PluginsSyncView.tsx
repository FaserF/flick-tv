import React, { useCallback, useEffect, useState } from "react";
import {
  ArrowUpCircle,
  CheckCircle2,
  CloudOff,
  Download,
  RefreshCw,
  SlidersHorizontal,
  Trash2,
} from "lucide-react";
import { useI18n } from "../i18n";
import { AgyShowcaseCard } from "./AgyShowcaseCard";
import { HandoffActionButton } from "./handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";
import {
  checkExtensionUpdates,
  fetchPluginSyncState,
  installExtensionFromUrl,
  pushPluginSync,
  saveExtensionOptions,
  toggleExtensionState,
  uninstallExtensionWithTombstone,
  updateAllExtensions,
  upgradeExtension,
  type PluginCategory,
  type SyncedPluginItem,
} from "../lib/pluginsApi";

type FilterId = "all" | PluginCategory;

const FILTERS: Array<{ id: FilterId; key: string }> = [
  { id: "all", key: "plugins.filter_all" },
  { id: "builtin", key: "plugins.filter_builtin" },
  { id: "github", key: "plugins.filter_github" },
  { id: "ai", key: "plugins.filter_ai" },
  { id: "audio", key: "plugins.filter_audio" },
];

export function PluginsSyncView({ onHandoff }: { onHandoff?: (payload: UniversalHandoffPayload) => void } = {}) {
  const { t } = useI18n();
  const [plugins, setPlugins] = useState<SyncedPluginItem[]>([]);
  const [synced, setSynced] = useState(false);
  const [lastSyncedAt, setLastSyncedAt] = useState<string | null>(null);
  const [tombstones, setTombstones] = useState<string[]>([]);
  const [filter, setFilter] = useState<FilterId>("all");
  const [repoUrl, setRepoUrl] = useState("");
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [editing, setEditing] = useState<SyncedPluginItem | null>(null);
  const [draftOptions, setDraftOptions] = useState<Record<string, string>>({});

  const loadSync = useCallback(async () => {
    const st = await fetchPluginSyncState();
    setPlugins(st.plugins);
    setSynced(st.synced);
    setLastSyncedAt(st.lastSyncedAt);
    setTombstones(st.tombstones);
  }, []);

  useEffect(() => {
    void loadSync();
  }, [loadSync]);

  const handleSyncNow = async () => {
    setBusy(true);
    try {
      const next = await pushPluginSync(tombstones, plugins);
      setSynced(next.synced);
      setLastSyncedAt(next.lastSyncedAt);
      setTombstones(next.tombstones);
      if (next.plugins.length > 0) setPlugins(next.plugins);
      setNotice(t("plugins.sync_badge_synced"));
    } catch {
      setSynced(false);
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleToggle = async (plugin: SyncedPluginItem) => {
    const nextEnabled = !plugin.enabled;
    setPlugins((prev) => prev.map((p) => (p.id === plugin.id ? { ...p, enabled: nextEnabled } : p)));
    try {
      await toggleExtensionState(plugin.id, nextEnabled);
    } catch {
      setNotice(t("common.error"));
    }
  };

  const handleInstall = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!repoUrl.trim()) return;
    setBusy(true);
    try {
      const res = await installExtensionFromUrl(repoUrl.trim());
      setRepoUrl("");
      setNotice(`${res.installed} v${res.version}`);
      await loadSync();
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleUninstall = async (id: string) => {
    setPlugins((prev) => prev.filter((p) => p.id !== id));
    const nextTombstones = await uninstallExtensionWithTombstone(id);
    setTombstones(nextTombstones);
    setNotice(t("plugins.uninstall_done"));
  };

  const handleCheckUpdates = async () => {
    setBusy(true);
    try {
      const count = await checkExtensionUpdates();
      setNotice(t("plugins.updates_count", { count }));
      await loadSync();
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleUpgrade = async (plugin: SyncedPluginItem) => {
    setBusy(true);
    try {
      const res = await upgradeExtension(plugin.id);
      setPlugins((prev) =>
        prev.map((p) => (p.id === plugin.id ? { ...p, version: res.version, pending_update: null } : p)),
      );
      setNotice(t("common.action_done"));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleUpdateAll = async () => {
    setBusy(true);
    try {
      await updateAllExtensions();
      await loadSync();
      setNotice(t("common.action_done"));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const openOptions = (plugin: SyncedPluginItem) => {
    const initial: Record<string, string> = {};
    for (const field of plugin.schema ?? []) {
      const val = plugin.settings?.[field.key] ?? field.default ?? "";
      initial[field.key] = String(val);
    }
    setDraftOptions(initial);
    setEditing(plugin);
  };

  const saveOptions = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!editing) return;
    try {
      const updated = await saveExtensionOptions(editing.id, draftOptions);
      setPlugins((prev) => prev.map((p) => (p.id === editing.id ? { ...p, settings: updated } : p)));
      setEditing(null);
      setNotice(t("common.saved"));
    } catch {
      setNotice(t("common.error"));
    }
  };

  const visible = filter === "all" ? plugins : plugins.filter((p) => p.category === filter);
  const enabledCount = plugins.filter((p) => p.enabled).length;
  const pendingUpdatesCount = plugins.filter((p) => p.pending_update).length;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold text-text">{t("plugins.title")}</h1>
          <p className="text-sm text-text-muted">{t("plugins.subtitle")}</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: "virtual_app",
              title: t("plugins.title"),
              virtual_app_id: "plugins",
              virtual_app_route: "plugins",
              virtual_app_state_json: JSON.stringify({ filter, enabled_count: enabledCount, total: plugins.length }),
            }}
          />
          <span
            className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1.5 text-xs font-medium ${
              synced
                ? "bg-emerald-500/15 text-ok ring-1 ring-emerald-400/30"
                : "bg-surface-2 text-text-muted ring-1 ring-border"
            }`}
          >
            {synced ? <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" /> : <CloudOff className="h-3.5 w-3.5" aria-hidden="true" />}
            {synced ? t("plugins.sync_badge_synced") : t("plugins.sync_badge_offline")}
          </span>
          <button
            type="button"
            disabled={busy}
            onClick={() => void handleSyncNow()}
            className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500 px-3 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${busy ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
            {busy ? t("plugins.syncing") : t("plugins.sync_now")}
          </button>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-3 rounded-2xl border border-border bg-surface/50 px-4 py-3 text-xs text-text-muted">
        <span>{t("plugins.installed_count", { enabled: enabledCount, total: plugins.length })}</span>
        <span className="text-text-subtle">·</span>
        <span>
          {lastSyncedAt
            ? t("plugins.last_synced", { time: lastSyncedAt.slice(0, 16).replace("T", " ") })
            : t("plugins.never_synced")}
        </span>
        {tombstones.length > 0 && (
          <>
            <span className="text-text-subtle">·</span>
            <span className="text-warn">{t("plugins.tombstones_pending", { count: tombstones.length })}</span>
          </>
        )}
        {notice && <span className="ml-auto font-medium text-accent-text">{notice}</span>}
      </div>

      <form onSubmit={(e) => void handleInstall(e)} className="flex flex-wrap gap-2 rounded-2xl border border-border bg-surface/50 p-4">
        <input
          value={repoUrl}
          onChange={(e) => setRepoUrl(e.target.value)}
          placeholder={t("plugins.install_placeholder")}
          aria-label={t("plugins.install_title")}
          className="min-w-[220px] flex-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text placeholder-zinc-500"
        />
        <button type="submit" disabled={busy || !repoUrl.trim()} className="inline-flex items-center gap-1.5 rounded-xl bg-emerald-500 px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-emerald-400 disabled:opacity-50">
          <Download className="h-3.5 w-3.5" aria-hidden="true" />
          {t("plugins.install_button")}
        </button>
        <button type="button" disabled={busy} onClick={() => void handleCheckUpdates()} className="rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2">
          {t("plugins.check_updates")}
        </button>
        {pendingUpdatesCount > 0 && (
          <button type="button" disabled={busy} onClick={() => void handleUpdateAll()} className="rounded-xl bg-amber-500 px-3 py-2 text-xs font-semibold text-on-accent hover:bg-amber-400">
            {t("plugins.update_all")}
          </button>
        )}
      </form>

      <div className="flex flex-wrap gap-2">
        {FILTERS.map((f) => (
          <button
            key={f.id}
            type="button"
            aria-pressed={filter === f.id}
            onClick={() => setFilter(f.id)}
            className={`rounded-xl px-3 py-1.5 text-xs font-medium transition ${
              filter === f.id ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-surface/60 text-text-muted hover:text-text"
            }`}
          >
            {t(f.key)}
          </button>
        ))}
      </div>

      {visible.length === 0 ? (
        <div className="rounded-2xl border border-dashed border-border bg-surface/30 p-8 text-center text-xs text-text-muted">
          {t("plugins.empty")}
        </div>
      ) : (
        <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
          {visible.map((p) => (
            <div key={p.id} className="rounded-2xl border border-border bg-surface/50 p-4 space-y-3">
              <div className="flex items-start justify-between gap-2">
                <div className="min-w-0">
                  <div className="flex items-center gap-2">
                    <span className="truncate text-sm font-semibold text-text">{p.name}</span>
                    <span className="rounded bg-surface-2 px-1.5 py-0.5 font-mono text-[10px] text-text-muted">v{p.version}</span>
                    <span className="rounded bg-sky-500/15 px-1.5 py-0.5 text-[10px] uppercase text-accent-text">{p.category}</span>
                  </div>
                  {p.description && <p className="mt-1 text-xs text-text-muted">{p.description}</p>}
                </div>
                <button
                  type="button"
                  onClick={() => void handleToggle(p)}
                  aria-pressed={p.enabled}
                  className={`shrink-0 rounded-xl px-3 py-1.5 text-xs font-semibold transition ${
                    p.enabled ? "bg-emerald-500/20 text-ok ring-1 ring-emerald-400/30" : "bg-surface-2 text-text-muted"
                  }`}
                >
                  {p.enabled ? t("common.enabled") : t("common.disabled")}
                </button>
              </div>
              <div className="flex flex-wrap gap-2">
                {p.pending_update?.version && (
                  <button type="button" onClick={() => void handleUpgrade(p)} className="inline-flex items-center gap-1 rounded-xl bg-amber-500 px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-amber-400">
                    <ArrowUpCircle className="h-3.5 w-3.5" aria-hidden="true" />
                    {t("plugins.upgrade", { version: p.pending_update.version })}
                  </button>
                )}
                <button type="button" onClick={() => openOptions(p)} className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2">
                  <SlidersHorizontal className="h-3.5 w-3.5" aria-hidden="true" />
                  {t("plugins.options")}
                </button>
                <button type="button" onClick={() => void handleUninstall(p.id)} className="inline-flex items-center gap-1 rounded-xl border border-rose-500/25 bg-rose-950/40 px-3 py-1.5 text-xs text-err hover:bg-rose-900/50">
                  <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                  {t("plugins.uninstall")}
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      {editing && (
        <form onSubmit={(e) => void saveOptions(e)} className="rounded-2xl border border-sky-400/30 bg-bg/90 p-5 space-y-3">
          <h2 className="text-sm font-semibold text-text">{editing.name} · {t("plugins.options")}</h2>
          {(editing.schema?.length ?? 0) === 0 ? (
            <p className="text-xs text-text-muted">{t("plugins.options_empty")}</p>
          ) : (
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              {editing.schema!.map((field) => (
                <label key={field.key} className="space-y-1 text-xs text-text-muted">
                  <span>{field.label}</span>
                  <input
                    value={draftOptions[field.key] ?? ""}
                    placeholder={field.placeholder}
                    onChange={(e) => setDraftOptions((prev) => ({ ...prev, [field.key]: e.target.value }))}
                    className="w-full rounded-xl border border-border bg-surface px-3 py-2 text-xs text-text"
                  />
                </label>
              ))}
            </div>
          )}
          <div className="flex gap-2">
            <button type="submit" className="rounded-xl bg-sky-500 px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400">{t("plugins.options_save")}</button>
            <button type="button" onClick={() => setEditing(null)} className="rounded-xl border border-border bg-surface px-3.5 py-2 text-xs text-text hover:bg-surface-2">{t("plugins.options_cancel")}</button>
          </div>
        </form>
      )}

      <AgyShowcaseCard />
    </div>
  );
}
