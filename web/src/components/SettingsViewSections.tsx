import { ArrowUpCircle, BookOpen, CheckCircle2, CloudOff, ExternalLink, Info, Puzzle, RefreshCw } from "lucide-react";
import { APP_IDENTITY } from "../config/appIdentity";

export const SETTINGS_FEATURE_LIST = [
  ["media", "settings.plugin_media"],
  ["hermes", "settings.plugin_hermes"],
  ["webhooks", "settings.plugin_webhooks"],
  ["calls", "settings.plugin_calls"],
  ["finance", "settings.plugin_finance"],
  ["ocr", "settings.plugin_ocr"],
  ["shop", "settings.plugin_shop"],
] as const;

export function SettingsPluginCards({
  syncSummary,
  syncing,
  onSyncNow,
  onOpenPlugins,
  features,
  onToggleFeature,
  t,
}: {
  syncSummary: { synced: boolean; count: number; lastSyncedAt: string | null };
  syncing: boolean;
  onSyncNow: () => void;
  onOpenPlugins?: () => void;
  features: Record<string, boolean>;
  onToggleFeature: (featureId: string) => void;
  t: (key: string, params?: Record<string, string | number>) => string;
}) {
  return (
    <>
      <section className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
            <Puzzle className="h-4 w-4 text-sky-400" aria-hidden="true" />
            {t("settings.plugin_sync_title")}
          </h2>
          <span
            className={`inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-xs font-medium ${
              syncSummary.synced ? "bg-emerald-500/15 text-ok" : "bg-surface-2 text-text-muted"
            }`}
          >
            {syncSummary.synced ? <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" /> : <CloudOff className="h-3.5 w-3.5" aria-hidden="true" />}
            {syncSummary.synced ? t("plugins.sync_badge_synced") : t("plugins.sync_badge_offline")}
          </span>
        </div>
        <p className="text-xs text-text-muted">
          {t("plugins.installed_count", { enabled: syncSummary.count, total: syncSummary.count })} ·{" "}
          {syncSummary.lastSyncedAt
            ? t("plugins.last_synced", { time: syncSummary.lastSyncedAt.slice(0, 16).replace("T", " ") })
            : t("plugins.never_synced")}
        </p>
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            disabled={syncing}
            onClick={onSyncNow}
            className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500 px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${syncing ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
            {syncing ? t("plugins.syncing") : t("plugins.sync_now")}
          </button>
          {onOpenPlugins && (
            <button
              type="button"
              onClick={onOpenPlugins}
              className="rounded-xl border border-border bg-bg/60 px-3.5 py-2 text-xs font-medium text-text hover:bg-surface-2"
            >
              {t("settings.plugin_sync_open")}
            </button>
          )}
        </div>
      </section>

      <section className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
        <div>
          <h2 className="text-sm font-semibold text-text">{t("settings.plugins")}</h2>
          <p className="text-xs text-text-muted">{t("settings.plugins_note")}</p>
        </div>
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          {SETTINGS_FEATURE_LIST.map(([id, labelKey]) => {
            const on = Boolean(features[id]);
            return (
              <div
                key={id}
                className="flex items-center justify-between rounded-xl border border-border bg-bg/50 px-4 py-3 text-sm"
              >
                <span className="text-text">{t(labelKey)}</span>
                <button
                  type="button"
                  role="switch"
                  aria-checked={on}
                  aria-label={t(labelKey)}
                  onClick={() => onToggleFeature(id)}
                  className={`rounded-lg px-3 py-1 text-xs font-semibold transition ${
                    on
                      ? "bg-emerald-500/20 text-ok ring-1 ring-emerald-400/30"
                      : "bg-surface-2 text-text-muted hover:text-text"
                  }`}
                >
                  {on ? t("common.enabled") : t("common.disabled")}
                </button>
              </div>
            );
          })}
        </div>
      </section>
    </>
  );
}

export function SettingsUpdatesAboutSections({
  appVersion,
  releaseDate,
  releasesUrl,
  repoUrl,
  docsUrl,
}: {
  appVersion: string;
  releaseDate: string;
  releasesUrl: string;
  repoUrl: string;
  docsUrl: string;
}) {
  return (
    <>
      {/* Pillar 3: Updates */}
      <section
        id="settings-pillar-updates"
        className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl scroll-mt-4"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className="flex items-center gap-2 text-base font-bold text-[var(--faserf-text)]">
            <ArrowUpCircle className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
            Updates
          </h2>
          <span className="rounded-full bg-[var(--faserf-glass-surface-2)] px-2.5 py-1 text-xs font-medium text-[var(--faserf-text-muted)]">
            v{appVersion} · Stable
          </span>
        </div>
        <p className="text-xs text-[var(--faserf-text-muted)]">
          Web/PWA releases are delivered via GitHub Releases and container builds for {APP_IDENTITY.repoSlug}.
        </p>
        <a
          href={releasesUrl}
          target="_blank"
          rel="noopener noreferrer"
          className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 text-xs font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
        >
          <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
          GitHub Releases
        </a>
      </section>

      {/* Pillar 4: Focused App About */}
      <section
        id="settings-pillar-about"
        className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl scroll-mt-4"
      >
        <h2 className="flex items-center gap-2 text-base font-bold text-[var(--faserf-text)]">
          <Info className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
          About
        </h2>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
          <div className="rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 py-3">
            <div className="text-[11px] font-medium text-[var(--faserf-text-muted)]">App</div>
            <div className="mt-0.5 text-sm font-semibold text-[var(--faserf-text)]">{APP_IDENTITY.displayName}</div>
          </div>
          <div className="rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 py-3">
            <div className="text-[11px] font-medium text-[var(--faserf-text-muted)]">Version</div>
            <div className="mt-0.5 text-sm font-semibold text-[var(--faserf-text)]">v{appVersion}</div>
          </div>
          <div className="rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 py-3">
            <div className="text-[11px] font-medium text-[var(--faserf-text-muted)]">Release Date</div>
            <div className="mt-0.5 text-sm font-semibold text-[var(--faserf-text)]">{releaseDate}</div>
          </div>
        </div>
        <div className="flex flex-wrap gap-2">
          <a
            href={repoUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 text-xs font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
            Repository
          </a>
          <a
            href={docsUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 text-xs font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <BookOpen className="h-3.5 w-3.5" aria-hidden="true" />
            Documentation
          </a>
        </div>
      </section>
    </>
  );
}
