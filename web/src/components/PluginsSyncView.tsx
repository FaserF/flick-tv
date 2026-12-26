import React, { useCallback, useEffect, useState } from "react";
import {
  CheckCircle2,
  CloudOff,
  Download,
  RefreshCw,
} from "lucide-react";
import { useI18n } from "../i18n";
import { AgyShowcaseCard } from "./AgyShowcaseCard";
import { MorpheAppsPanel } from "./MorpheAppsPanel";
import { PluginDetailModal } from "./PluginDetailModal";
import { PluginSyncCard } from "./PluginSyncCard";
import { PwaAppsPanel } from "./PwaAppsPanel";
import { HandoffActionButton } from "./handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";
import {
  PUBLIC_STORE_BASE,
  buildPwaConnectUrl,
  checkExtensionUpdates,
  fetchPluginCatalog,
  fetchPluginSyncState,
  installExtensionFromUrl,
  isOptInPlugin,
  isPluginCoreProtected,
  matchesStoreFilter,
  pushPluginSync,
  reinstallPlugin,
  saveExtensionOptions,
  softUninstallPlugin,
  toggleExtensionState,
  uninstallExtensionWithTombstone,
  updateAllExtensions,
  upgradeExtension,
  type PluginStoreFilter,
  type PwaAppEntry,
  type SyncedPluginItem,
} from "../lib/pluginsApi";

const FILTERS: Array<{ id: PluginStoreFilter; key: string }> = [
  { id: "all", key: "plugins.filter_all" },
  { id: "virtual_apps", key: "plugins.filter_virtual_apps" },
  { id: "interfaces", key: "plugins.filter_interfaces" },
  { id: "system", key: "plugins.filter_system" },
  { id: "media_audio", key: "plugins.filter_media_audio" },
  { id: "community_ai", key: "plugins.filter_community_ai" },
];

export function PluginsSyncView({
  onHandoff,
  onOpenSwitchCraft,
  onOpenNexScore,
  initialPluginSlug,
}: {
  onHandoff?: (payload: UniversalHandoffPayload) => void;
  onOpenSwitchCraft?: () => void;
  onOpenNexScore?: () => void;
  initialPluginSlug?: string | null;
} = {}) {
  const { t } = useI18n();
  const [plugins, setPlugins] = useState<SyncedPluginItem[]>([]);
  const [detailPlugin, setDetailPlugin] = useState<SyncedPluginItem | null>(null);
  const [pwaApps, setPwaApps] = useState<PwaAppEntry[]>([]);
  const [synced, setSynced] = useState(false);
  const [lastSyncedAt, setLastSyncedAt] = useState<string | null>(null);
  const [tombstones, setTombstones] = useState<string[]>([]);
  const [filter, setFilter] = useState<PluginStoreFilter>("all");
  const [repoUrl, setRepoUrl] = useState("");
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [editing, setEditing] = useState<SyncedPluginItem | null>(null);
  const [draftOptions, setDraftOptions] = useState<Record<string, string>>({});

  const loadSync = useCallback(async () => {
    const [st, catalogMap] = await Promise.all([fetchPluginSyncState(), fetchPluginCatalog()]);
    const merged = st.plugins.map((p) => (catalogMap[p.id] ? { ...p, catalog_meta: catalogMap[p.id] } : p));
    setPlugins(merged);
    setPwaApps(st.pwaApps);
    setSynced(st.synced);
    setLastSyncedAt(st.lastSyncedAt);
    setTombstones(st.tombstones);
    if (initialPluginSlug) {
      const target = merged.find((p) => p.id === initialPluginSlug);
      if (target) setDetailPlugin(target);
      else if (catalogMap[initialPluginSlug]) {
        setDetailPlugin({
          id: initialPluginSlug,
          name: initialPluginSlug,
          version: "1.0.0",
          enabled: true,
          installed: true,
          category: "builtin",
          catalog_meta: catalogMap[initialPluginSlug],
        });
      }
    }
  }, [initialPluginSlug]);

  useEffect(() => {
    void loadSync();
  }, [loadSync]);

  const handleSyncNow = async () => {
    setBusy(true);
    try {
      const next = await pushPluginSync(tombstones, plugins, pwaApps);
      setSynced(next.synced);
      setLastSyncedAt(next.lastSyncedAt);
      setTombstones(next.tombstones);
      if (next.plugins.length > 0) setPlugins(next.plugins);
      setPwaApps(next.pwaApps);
      setNotice(t("plugins.sync_badge_synced"));
    } catch {
      setSynced(false);
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleToggle = async (plugin: SyncedPluginItem) => {
    if (isPluginCoreProtected(plugin) && plugin.enabled) return;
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

  const handleUninstall = async (plugin: SyncedPluginItem) => {
    if (isPluginCoreProtected(plugin)) return;
    if (plugin.kind && plugin.category === "builtin") {
      const next = await softUninstallPlugin(plugin.id, plugins);
      setPlugins(next);
      setNotice(t("plugins.soft_uninstall_done"));
      return;
    }
    setPlugins((prev) => prev.filter((p) => p.id !== plugin.id));
    const nextTombstones = await uninstallExtensionWithTombstone(plugin.id);
    setTombstones(nextTombstones);
    setNotice(t("plugins.uninstall_done"));
  };

  const handleReinstall = async (id: string) => {
    const next = await reinstallPlugin(id, plugins);
    setPlugins(next);
    setNotice(t("plugins.reinstall_done"));
  };

  const handlePwaAppsChange = (nextApps: PwaAppEntry[]) => {
    setPwaApps(nextApps);
    void pushPluginSync(tombstones, plugins, nextApps).catch(() => {
      // Local state preserved for next manual sync
    });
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

  const visible = plugins.filter((p) => matchesStoreFilter(p, filter));
  const enabledCount = plugins.filter((p) => p.installed && p.enabled).length;
  const pendingUpdatesCount = plugins.filter((p) => p.pending_update).length;
  const pwaPlugin = plugins.find((p) => p.id === "pwa-apps");
  const pwaInstalled = pwaPlugin ? pwaPlugin.installed : true;
  const pwaActive = pwaPlugin ? pwaPlugin.installed && pwaPlugin.enabled : true;
  const morphePlugin = plugins.find((p) => p.id === "morphe");
  const morpheInstalled = morphePlugin ? morphePlugin.installed : false;
  const morpheActive = morphePlugin ? morphePlugin.installed && morphePlugin.enabled : false;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold text-text">{t("plugins.title")}</h1>
          <p className="text-sm text-text-muted">{t("plugins.subtitle")}</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <a
            href={`${PUBLIC_STORE_BASE}/store/`}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-surface-2 px-3 py-2 text-xs font-semibold text-text hover:border-accent"
          >
            Live Web Store
          </a>
          <a
            href={buildPwaConnectUrl()}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-1.5 rounded-xl border border-accent/40 bg-accent-soft px-3 py-2 text-xs font-semibold text-accent-text hover:bg-accent/20"
          >
            Connect PWA to /my/
          </a>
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
                ? "bg-ok-soft text-ok ring-1 ring-ok/30"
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
            className="inline-flex items-center gap-1.5 rounded-xl bg-accent px-3 py-2 text-xs font-semibold text-on-accent hover:bg-accent-hover disabled:opacity-50"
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
          className="min-w-[220px] flex-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text placeholder-text-subtle"
        />
        <button type="submit" disabled={busy || !repoUrl.trim()} className="inline-flex items-center gap-1.5 rounded-xl bg-ok px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-ok/90 disabled:opacity-50">
          <Download className="h-3.5 w-3.5" aria-hidden="true" />
          {t("plugins.install_button")}
        </button>
        <button type="button" disabled={busy} onClick={() => void handleCheckUpdates()} className="rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2">
          {t("plugins.check_updates")}
        </button>
        {pendingUpdatesCount > 0 && (
          <button type="button" disabled={busy} onClick={() => void handleUpdateAll()} className="rounded-xl bg-warn px-3 py-2 text-xs font-semibold text-on-accent hover:bg-warn/90">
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
              filter === f.id ? "bg-accent-soft text-accent-text ring-1 ring-accent/40" : "border border-border bg-surface/60 text-text-muted hover:text-text"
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
            <PluginSyncCard
              key={p.id}
              plugin={p}
              onToggle={(item) => void handleToggle(item)}
              onUpgrade={(item) => void handleUpgrade(item)}
              onOpenOptions={openOptions}
              onOpenDetails={setDetailPlugin}
              onUninstall={(item) => void handleUninstall(item)}
              onReinstall={(id) => void handleReinstall(id)}
              onOpenSwitchCraft={p.id === "switchcraft" ? onOpenSwitchCraft : undefined}
              onOpenNexScore={p.id === "nexscore" ? onOpenNexScore : undefined}
            />
          ))}
        </div>
      )}

      {morphePlugin && (
        <MorpheAppsPanel
          active={morpheActive}
          installed={morpheInstalled}
          optIn={isOptInPlugin(morphePlugin)}
          onEnableOrReinstall={() => {
            if (!morphePlugin.installed) {
              void handleReinstall(morphePlugin.id);
            } else {
              void handleToggle(morphePlugin);
            }
          }}
        />
      )}

      <PwaAppsPanel
        active={pwaActive}
        installed={pwaInstalled}
        apps={pwaApps}
        onAppsChange={handlePwaAppsChange}
        onEnableOrReinstall={
          pwaPlugin
            ? () => {
                if (!pwaPlugin.installed) {
                  void handleReinstall(pwaPlugin.id);
                } else {
                  void handleToggle(pwaPlugin);
                }
              }
            : undefined
        }
      />

      {editing && (
        <form onSubmit={(e) => void saveOptions(e)} className="rounded-2xl border border-accent/30 bg-bg/90 p-5 space-y-3">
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
            <button type="submit" className="rounded-xl bg-accent px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-accent-hover">{t("plugins.options_save")}</button>
            <button type="button" onClick={() => setEditing(null)} className="rounded-xl border border-border bg-surface px-3.5 py-2 text-xs text-text hover:bg-surface-2">{t("plugins.options_cancel")}</button>
          </div>
        </form>
      )}

      {detailPlugin && (
        <PluginDetailModal plugin={detailPlugin} onClose={() => setDetailPlugin(null)} />
      )}

      <AgyShowcaseCard />
    </div>
  );
}
