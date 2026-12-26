// SPDX-License-Identifier: GPL-3.0-only
import { ArrowUpCircle, ExternalLink, Info, Lock, RotateCcw, SlidersHorizontal, Trash2 } from "lucide-react";
import { useI18n } from "../i18n";
import {
  ALL_PLATFORMS,
  buildPluginDocsUrl,
  formatPluginKindLabel,
  getWebCapability,
  isOptInPlugin,
  isPluginCoreProtected,
  type PluginPlatformCapability,
  type PluginPlatformId,
  type SyncedPluginItem,
} from "../lib/pluginsApi";

const PLATFORM_LABELS: Record<PluginPlatformId, string> = {
  android_tv: "TV",
  android_phone: "Phone",
  windows: "Win",
  web: "Web",
};

const CAP_STYLES: Record<PluginPlatformCapability, string> = {
  native: "bg-ok-soft text-ok ring-1 ring-ok/30",
  remote_relay: "bg-accent-soft text-accent-text ring-1 ring-accent/30",
  unsupported: "bg-surface-2 text-text-subtle ring-1 ring-border",
};

export interface PluginSyncCardProps {
  plugin: SyncedPluginItem;
  onToggle: (plugin: SyncedPluginItem) => void;
  onUpgrade: (plugin: SyncedPluginItem) => void;
  onOpenOptions: (plugin: SyncedPluginItem) => void;
  onOpenDetails?: (plugin: SyncedPluginItem) => void;
  onUninstall: (plugin: SyncedPluginItem) => void;
  onReinstall: (id: string) => void;
  onOpenSwitchCraft?: () => void;
  onOpenNexScore?: () => void;
}

export function PluginSyncCard({
  plugin: p,
  onToggle,
  onUpgrade,
  onOpenOptions,
  onOpenDetails,
  onUninstall,
  onReinstall,
  onOpenSwitchCraft,
  onOpenNexScore,
}: PluginSyncCardProps) {
  const { t } = useI18n();
  const coreProtected = isPluginCoreProtected(p);
  const webCap = getWebCapability(p);
  const webSupported = webCap !== "unsupported";
  const optIn = isOptInPlugin(p);
  const platforms = p.platforms && p.platforms.length > 0 ? p.platforms : ALL_PLATFORMS;
  const companionHint =
    !webSupported && p.companion_requirements?.length
      ? t("plugins.requires_companion", { items: p.companion_requirements.join(", ") })
      : null;

  const capLabel =
    webCap === "native"
      ? t("plugins.cap_native")
      : webCap === "remote_relay"
        ? t("plugins.cap_remote_relay")
        : t("plugins.cap_unsupported");

  return (
    <div
      data-plugin-id={p.id}
      data-web-supported={webSupported ? "true" : "false"}
      data-web-capability={webCap}
      className={`rounded-2xl border border-border bg-surface/50 p-4 space-y-3 ${
        webSupported ? "" : "opacity-60"
      }`}
    >
      <div className="flex items-start justify-between gap-2">
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-1.5">
            <span className="truncate text-sm font-semibold text-text">{p.name}</span>
            <span className="rounded bg-surface-2 px-1.5 py-0.5 font-mono text-[10px] text-text-muted">v{p.version}</span>
            {p.catalog_meta?.updated_at && (
              <span className="rounded bg-surface-2 px-1.5 py-0.5 font-mono text-[10px] text-text-subtle">
                {p.catalog_meta.updated_at}
              </span>
            )}
            <span className="rounded bg-accent-soft px-1.5 py-0.5 text-[10px] uppercase text-accent-text">
              {formatPluginKindLabel(p.kind) ?? p.category}
            </span>
            {optIn && (
              <span className="rounded bg-info-soft px-1.5 py-0.5 text-[10px] font-medium text-info ring-1 ring-info/30">
                {t("plugins.opt_in_badge")}
              </span>
            )}
            {(p.platform_capabilities?.web || !webSupported) && (
              <span className={`rounded px-1.5 py-0.5 text-[10px] font-medium ${CAP_STYLES[webCap]}`}>
                {capLabel}
              </span>
            )}
            {coreProtected && (
              <span className="inline-flex items-center gap-1 rounded bg-warn-soft px-1.5 py-0.5 text-[10px] font-medium text-warn ring-1 ring-warn/30">
                <Lock className="h-3 w-3" aria-hidden="true" />
                {t("plugins.core_os_badge")}
              </span>
            )}
          </div>
          {p.description && <p className="mt-1 text-xs text-text-muted">{p.description}</p>}
          <div className="mt-2 flex flex-wrap items-center gap-1">
            {ALL_PLATFORMS.map((plat) => {
              const supported = platforms.includes(plat) && p.platform_capabilities?.[plat] !== "unsupported";
              const relay = p.platform_capabilities?.[plat] === "remote_relay";
              return (
                <span
                  key={plat}
                  className={`rounded px-1.5 py-0.5 text-[10px] font-medium ${
                    relay
                      ? "bg-accent-soft text-accent-text ring-1 ring-accent/20"
                      : supported
                        ? "bg-ok-soft text-ok ring-1 ring-ok/20"
                        : "bg-surface-2 text-text-subtle line-through"
                  }`}
                >
                  {PLATFORM_LABELS[plat]}
                </span>
              );
            })}
            {!webSupported && (
              <span className="ml-1 text-[10px] text-text-subtle">
                {companionHint ?? t("plugins.platform_unavailable_web")}
              </span>
            )}
          </div>
        </div>
        {p.installed && (
          <button
            type="button"
            disabled={coreProtected && p.enabled}
            onClick={() => onToggle(p)}
            aria-pressed={p.enabled}
            className={`shrink-0 rounded-xl px-3 py-1.5 text-xs font-semibold transition disabled:cursor-not-allowed disabled:opacity-60 ${
              p.enabled ? "bg-ok-soft text-ok ring-1 ring-ok/30" : "bg-surface-2 text-text-muted"
            }`}
          >
            {p.enabled ? t("common.enabled") : t("common.disabled")}
          </button>
        )}
      </div>
      <div className="flex flex-wrap gap-2">
        {p.id === "switchcraft" && onOpenSwitchCraft && (
          <button
            type="button"
            onClick={onOpenSwitchCraft}
            className="inline-flex items-center gap-1 rounded-xl bg-accent-soft px-3 py-1.5 text-xs font-semibold text-accent-text ring-1 ring-accent/30 hover:bg-accent/30"
          >
            <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
            {t("plugins.open_switchcraft")}
          </button>
        )}
        {p.id === "nexscore" && onOpenNexScore && (
          <button
            type="button"
            onClick={onOpenNexScore}
            className="inline-flex items-center gap-1 rounded-xl bg-accent-soft px-3 py-1.5 text-xs font-semibold text-accent-text ring-1 ring-accent/30 hover:bg-accent/30"
          >
            <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
            {t("plugins.open_nexscore")}
          </button>
        )}
        {p.pending_update?.version && (
          <button
            type="button"
            onClick={() => onUpgrade(p)}
            className="inline-flex items-center gap-1 rounded-xl bg-warn px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-warn/90"
          >
            <ArrowUpCircle className="h-3.5 w-3.5" aria-hidden="true" />
            {t("plugins.upgrade", { version: p.pending_update.version })}
          </button>
        )}
        {onOpenDetails && (
          <button
            type="button"
            onClick={() => onOpenDetails(p)}
            className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2"
          >
            <Info className="h-3.5 w-3.5" aria-hidden="true" />
            Details
          </button>
        )}
        <a
          href={p.catalog_meta?.docs_url || buildPluginDocsUrl(p.id)}
          target="_blank"
          rel="noopener noreferrer"
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2"
        >
          <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
          Docs
        </a>
        <button
          type="button"
          onClick={() => onOpenOptions(p)}
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2"
        >
          <SlidersHorizontal className="h-3.5 w-3.5" aria-hidden="true" />
          {t("plugins.options")}
        </button>
        {!coreProtected && p.installed && (
          <button
            type="button"
            onClick={() => onUninstall(p)}
            className="inline-flex items-center gap-1 rounded-xl border border-err/25 bg-err-soft px-3 py-1.5 text-xs text-err hover:bg-err/25"
          >
            <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
            {t("plugins.uninstall")}
          </button>
        )}
        {!coreProtected && !p.installed && (
          <button
            type="button"
            onClick={() => onReinstall(p.id)}
            className="inline-flex items-center gap-1 rounded-xl bg-accent-soft px-3 py-1.5 text-xs font-semibold text-accent-text ring-1 ring-accent/30 hover:bg-accent/30"
          >
            <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
            {t("plugins.reinstall")}
          </button>
        )}
      </div>
    </div>
  );
}
