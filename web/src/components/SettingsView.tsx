import { useEffect, useState } from "react";
import { CheckCircle2, CloudOff, Moon, Puzzle, RefreshCw, Sun, Monitor } from "lucide-react";
import { useI18n, type LangMode } from "../i18n";
import type { HubHealth } from "../lib/api";
import { saveRuntimeFeatureFlag } from "../lib/ecosystemApi";
import { fetchPluginSyncState, pushPluginSync } from "../lib/pluginsApi";
import { applyTheme, readStoredTheme, type ThemeMode } from "../lib/theme";
import { MediaHubSettingsSection } from "./media/MediaHubSettingsSection";

const FEATURE_LIST = [
  ["media", "settings.plugin_media"],
  ["hermes", "settings.plugin_hermes"],
  ["webhooks", "settings.plugin_webhooks"],
  ["calls", "settings.plugin_calls"],
  ["finance", "settings.plugin_finance"],
  ["ocr", "settings.plugin_ocr"],
  ["shop", "settings.plugin_shop"],
] as const;

export function SettingsView({
  health,
  featureOverrides,
  onFeatureChange,
  onOpenPlugins,
}: {
  health: HubHealth | null;
  featureOverrides?: Record<string, boolean>;
  onFeatureChange?: (featureId: string, enabled: boolean) => void;
  onOpenPlugins?: () => void;
}) {
  const { mode, setMode, t } = useI18n();
  const [theme, setTheme] = useState<ThemeMode>(readStoredTheme);
  const [localFeatures, setLocalFeatures] = useState<Record<string, boolean>>({});
  const [syncSummary, setSyncSummary] = useState<{ synced: boolean; count: number; lastSyncedAt: string | null }>({
    synced: false,
    count: 0,
    lastSyncedAt: null,
  });
  const [syncing, setSyncing] = useState(false);

  useEffect(() => {
    fetchPluginSyncState()
      .then((st) => setSyncSummary({ synced: st.synced, count: st.plugins.length, lastSyncedAt: st.lastSyncedAt }))
      .catch(() => {});
  }, []);

  const features = { ...(health?.features ?? {}), ...localFeatures, ...(featureOverrides ?? {}) };

  const langs: Array<{ id: LangMode; label: string }> = [
    { id: "system", label: t("settings.language_system") },
    { id: "en", label: t("settings.language_en") },
    { id: "de", label: t("settings.language_de") },
  ];

  const themes: Array<{ id: ThemeMode; label: string; icon: React.ReactNode }> = [
    { id: "system", label: t("settings.theme_system"), icon: <Monitor className="h-3.5 w-3.5" aria-hidden="true" /> },
    { id: "dark", label: t("settings.theme_dark"), icon: <Moon className="h-3.5 w-3.5" aria-hidden="true" /> },
    { id: "light", label: t("settings.theme_light"), icon: <Sun className="h-3.5 w-3.5" aria-hidden="true" /> },
  ];

  const handleTheme = (next: ThemeMode) => {
    setTheme(next);
    applyTheme(next);
  };

  const handleToggleFeature = async (id: string) => {
    const nextVal = !Boolean(features[id]);
    setLocalFeatures((prev) => ({ ...prev, [id]: nextVal }));
    onFeatureChange?.(id, nextVal);
    await saveRuntimeFeatureFlag(id, nextVal);
  };

  const handleSyncNow = async () => {
    setSyncing(true);
    try {
      const next = await pushPluginSync([]);
      setSyncSummary({ synced: next.synced, count: next.plugins.length, lastSyncedAt: next.lastSyncedAt });
    } catch {
      setSyncSummary((prev) => ({ ...prev, synced: false }));
    } finally {
      setSyncing(false);
    }
  };

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-3xl font-bold tracking-tight text-[var(--faserf-text)] sm:text-4xl">{t("settings.title")}</h1>
        <p className="mt-0.5 text-sm text-[var(--faserf-text-muted)]">{t("settings.subtitle")}</p>
      </div>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <section className="rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
          <h2 className="mb-3 text-sm font-semibold text-[var(--faserf-text)]">{t("settings.language")}</h2>
          <div className="flex flex-wrap gap-2">
            {langs.map((l) => (
              <button
                key={l.id}
                type="button"
                onClick={() => setMode(l.id)}
                aria-label={`${t("settings.language")}: ${l.label}`}
                title={l.label}
                aria-pressed={mode === l.id}
                className={`min-h-[40px] rounded-full px-4 text-sm font-semibold transition ${
                  mode === l.id
                    ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                    : "border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                {l.label}
              </button>
            ))}
          </div>
        </section>

        <section className="rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
          <h2 className="mb-3 text-sm font-semibold text-[var(--faserf-text)]">{t("settings.theme")}</h2>
          <div className="flex flex-wrap gap-2">
            {themes.map((th) => (
              <button
                key={th.id}
                type="button"
                onClick={() => handleTheme(th.id)}
                aria-pressed={theme === th.id}
                className={`inline-flex min-h-[40px] items-center gap-1.5 rounded-full px-4 text-sm font-semibold transition ${
                  theme === th.id
                    ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                    : "border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                {th.icon}
                <span>{th.label}</span>
              </button>
            ))}
          </div>
        </section>
      </div>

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
            onClick={() => void handleSyncNow()}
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
          {FEATURE_LIST.map(([id, labelKey]) => {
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
                  onClick={() => void handleToggleFeature(id)}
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

      <MediaHubSettingsSection />
    </div>
  );
}
