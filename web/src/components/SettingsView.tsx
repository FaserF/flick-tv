import { useEffect, useState } from "react";
import {
  ArrowUpCircle,
  BookOpen,
  CheckCircle2,
  CloudOff,
  ExternalLink,
  Info,
  Monitor,
  Moon,
  Puzzle,
  RefreshCw,
  Sliders,
  Sparkles,
  Sun,
} from "lucide-react";
import { APP_IDENTITY } from "../config/appIdentity";
import { useI18n, type LangMode } from "../i18n";
import type { HubHealth, PresetId } from "../lib/api";
import { saveRuntimeFeatureFlag } from "../lib/ecosystemApi";
import {
  FaserfGithubLinks,
  WEB_PWA_SETTINGS_PILLARS,
  type SettingsTopPillarId,
} from "../lib/faserfCoreBridge";
import { fetchPluginSyncState, pushPluginSync } from "../lib/pluginsApi";
import { applySpatialDepth, applyTheme, readStoredSpatialDepth, readStoredTheme, type SpatialDepthMode, type ThemeMode } from "../lib/theme";
import {
  applyOptimisticEntryMutation,
  fetchFleetDevices,
  fetchRemoteSettingsSchema,
  mutateRemoteSetting,
} from "../lib/remoteSettingsApi";
import type {
  RemoteDeviceDescriptor,
  RemoteSettingsMutationRequest,
  RemoteSettingsSchema,
} from "../lib/remoteSettingsTypes";
import { FleetDeviceSwitcherBar, RemoteDeviceSettingsPanel } from "./RemoteDeviceSettingsPanel";
import { HaExclusionsCard } from "./HaExclusionsCard";
import { MediaHubSettingsSection } from "./media/MediaHubSettingsSection";
import { PermissionsCapabilitiesPanel } from "./pwa/PermissionsCapabilitiesPanel";

const APP_VERSION = "1.0.0";
const APP_RELEASE_DATE = "2026-12-25";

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
  activePreset = "default",
  hideUnavailableFeatures = false,
  onPresetChange,
  onHideUnavailableChange,
  onOpenSetupWizard,
}: {
  health: HubHealth | null;
  featureOverrides?: Record<string, boolean>;
  onFeatureChange?: (featureId: string, enabled: boolean) => void;
  onOpenPlugins?: () => void;
  activePreset?: PresetId;
  hideUnavailableFeatures?: boolean;
  onPresetChange?: (preset: PresetId) => void;
  onHideUnavailableChange?: (value: boolean) => void;
  onOpenSetupWizard?: () => void;
}) {
  const { mode, setMode, t } = useI18n();
  const [theme, setTheme] = useState<ThemeMode>(readStoredTheme);
  const [spatialDepth, setSpatialDepth] = useState<SpatialDepthMode>(readStoredSpatialDepth);
  const [localFeatures, setLocalFeatures] = useState<Record<string, boolean>>({});
  const [syncSummary, setSyncSummary] = useState<{ synced: boolean; count: number; lastSyncedAt: string | null }>({
    synced: false,
    count: 0,
    lastSyncedAt: null,
  });
  const [syncing, setSyncing] = useState(false);
  const [activePillar, setActivePillar] = useState<SettingsTopPillarId>("launcher_settings");
  const localWebDevice: RemoteDeviceDescriptor = {
    deviceId: "web_local",
    name: APP_IDENTITY.name || "Web App",
    platform: "web_pwa",
    online: true,
    isLocal: true,
  };
  const [fleetDevices, setFleetDevices] = useState<RemoteDeviceDescriptor[]>([localWebDevice]);
  const [selectedDeviceId, setSelectedDeviceId] = useState<string>("web_local");
  const [remoteSchema, setRemoteSchema] = useState<RemoteSettingsSchema | null>(null);
  const [remoteLoading, setRemoteLoading] = useState(false);
  const [remoteError, setRemoteError] = useState<string | null>(null);
  const [remoteStatus, setRemoteStatus] = useState<string>("");

  useEffect(() => {
    fetchFleetDevices().then((list) => {
      if (list.length > 0) {
        setFleetDevices([localWebDevice, ...list.filter((d) => d.deviceId !== "web_local")]);
      }
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const handleSelectDevice = async (deviceId: string) => {
    setSelectedDeviceId(deviceId);
    setRemoteError(null);
    if (deviceId === "web_local") {
      setRemoteSchema(null);
      setRemoteStatus("Local");
      return;
    }
    const target = fleetDevices.find((d) => d.deviceId === deviceId);
    if (target && !target.online) {
      setRemoteSchema(null);
      setRemoteError(`${target.name} is offline`);
      setRemoteStatus("Offline");
      return;
    }
    setRemoteLoading(true);
    setRemoteStatus("Connecting…");
    try {
      const schema = await fetchRemoteSettingsSchema(deviceId);
      setRemoteSchema(schema);
      setRemoteStatus(`Live · ${schema.transport ?? "ha_ws"}`);
    } catch (err) {
      setRemoteSchema(null);
      setRemoteError(err instanceof Error ? err.message : "Unable to load remote settings");
      setRemoteStatus("Unavailable");
    } finally {
      setRemoteLoading(false);
    }
  };

  const handleRemoteMutate = async (req: RemoteSettingsMutationRequest) => {
    if (!remoteSchema) return;
    const prev = remoteSchema;
    setRemoteSchema(applyOptimisticEntryMutation(prev, req));
    setRemoteStatus("Syncing…");
    setRemoteError(null);
    try {
      const res = await mutateRemoteSetting(req);
      if (!res.ok) {
        setRemoteSchema(prev);
        setRemoteError(res.error ?? "Mutation rejected");
        setRemoteStatus("Rollback");
        return;
      }
      if (res.updatedSchema) {
        setRemoteSchema(res.updatedSchema);
      }
      setRemoteStatus(`Live · r${res.revision}`);
    } catch (err) {
      setRemoteSchema(prev);
      setRemoteError(err instanceof Error ? err.message : "Network error");
      setRemoteStatus("Rollback");
    }
  };

  const repoUrl = FaserfGithubLinks.repoUrl(APP_IDENTITY.repoSlug);
  const docsUrl = FaserfGithubLinks.docsUrl(APP_IDENTITY.repoSlug, "docs");
  const releasesUrl = FaserfGithubLinks.releasesUrl(APP_IDENTITY.repoSlug);

  const pillarIcon = (id: SettingsTopPillarId) => {
    switch (id) {
      case "launcher_settings":
        return <Sliders className="h-3.5 w-3.5" aria-hidden="true" />;
      case "in_app_settings":
        return <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />;
      case "updates":
        return <ArrowUpCircle className="h-3.5 w-3.5" aria-hidden="true" />;
      default:
        return <Info className="h-3.5 w-3.5" aria-hidden="true" />;
    }
  };

  const jumpToPillar = (id: SettingsTopPillarId) => {
    setActivePillar(id);
    const el = document.getElementById(`settings-pillar-${id}`);
    el?.scrollIntoView({ behavior: "smooth", block: "start" });
  };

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
  const handleSpatialDepth = (next: SpatialDepthMode) => {
    setSpatialDepth(next);
    applySpatialDepth(next);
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
      {fleetDevices.length > 1 && (
        <FleetDeviceSwitcherBar
          devices={fleetDevices}
          selectedDeviceId={selectedDeviceId}
          syncStatusLabel={remoteStatus || undefined}
          onSelectDevice={handleSelectDevice}
        />
      )}
      {selectedDeviceId !== "web_local" ? (
        <RemoteDeviceSettingsPanel
          schema={remoteSchema}
          loading={remoteLoading}
          error={remoteError}
          onMutate={handleRemoteMutate}
        />
      ) : (
        <>
      <div>
        <h1 className="text-3xl font-bold tracking-tight text-[var(--faserf-text)] sm:text-4xl">{t("settings.title")}</h1>
        <p className="mt-0.5 text-sm text-[var(--faserf-text-muted)]">{t("settings.subtitle")}</p>
      </div>

      {/* Canonical 4-Pillar Web/PWA Navigation (omits OS Settings) */}
      <nav
        aria-label="Settings pillars"
        className="flex flex-wrap gap-2 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-2 backdrop-blur-xl"
      >
        {WEB_PWA_SETTINGS_PILLARS.map((pillar) => {
          const active = activePillar === pillar.id;
          return (
            <button
              key={pillar.id}
              type="button"
              aria-current={active ? "true" : undefined}
              onClick={() => jumpToPillar(pillar.id)}
              className={`inline-flex min-h-[38px] items-center gap-1.5 rounded-full px-4 text-xs font-semibold transition ${
                active
                  ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                  : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)]"
              }`}
            >
              {pillarIcon(pillar.id)}
              <span>{pillar.label}</span>
            </button>
          );
        })}
      </nav>

      {/* Pillar 1: Launcher Settings */}
      <section id="settings-pillar-launcher_settings" className="space-y-4 scroll-mt-4">
        <h2 className="flex items-center gap-2 text-base font-bold text-[var(--faserf-text)]">
          <Sliders className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
          Launcher Settings
        </h2>
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
          <div className="rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
            <h3 className="mb-3 text-sm font-semibold text-[var(--faserf-text)]">{t("settings.language")}</h3>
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
          </div>

          <div className="rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
            <h3 className="mb-3 text-sm font-semibold text-[var(--faserf-text)]">{t("settings.theme")}</h3>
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
          </div>
          <div className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl lg:col-span-2">
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div>
                <h3 className="text-sm font-semibold text-[var(--faserf-text)]">{t("settings.preset_title")}</h3>
                <p className="text-xs text-[var(--faserf-text-muted)]">{t("settings.preset_subtitle")}</p>
              </div>
              {onOpenSetupWizard && (
                <button
                  type="button"
                  onClick={onOpenSetupWizard}
                  className="inline-flex min-h-[36px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)]"
                >
                  <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>{t("settings.open_setup_wizard")}</span>
                </button>
              )}
            </div>
            <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
              {([
                { id: "minimal_standalone", title: t("settings.preset_minimal"), desc: t("settings.preset_minimal_desc") },
                { id: "default", title: t("settings.preset_default"), desc: t("settings.preset_default_desc") },
                { id: "faserf_default", title: t("settings.preset_faserf"), desc: t("settings.preset_faserf_desc") },
              ] as const).map((preset) => {
                const selected = activePreset === preset.id;
                return (
                  <button
                    key={preset.id}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => onPresetChange?.(preset.id)}
                    className={`rounded-2xl border p-3 text-left transition ${
                      selected
                        ? "border-[var(--faserf-accent)] bg-[var(--faserf-accent)]/10"
                        : "border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] hover:bg-[var(--faserf-glass-surface-3)]"
                    }`}
                  >
                    <div className="text-xs font-semibold text-[var(--faserf-text)]">{preset.title}</div>
                    <div className="mt-0.5 text-[11px] text-[var(--faserf-text-muted)]">{preset.desc}</div>
                  </button>
                );
              })}
            </div>
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--faserf-glass-border)] pt-3">
              <div>
                <div className="text-xs font-semibold text-[var(--faserf-text)]">{t("settings.hide_unavailable")}</div>
                <div className="text-[11px] text-[var(--faserf-text-muted)]">{t("settings.hide_unavailable_desc")}</div>
              </div>
              <button
                type="button"
                role="switch"
                aria-checked={hideUnavailableFeatures}
                aria-label={t("settings.hide_unavailable")}
                onClick={() => onHideUnavailableChange?.(!hideUnavailableFeatures)}
                className={`rounded-lg px-3 py-1 text-xs font-semibold transition ${
                  hideUnavailableFeatures
                    ? "bg-emerald-500/20 text-ok ring-1 ring-emerald-400/30"
                    : "bg-surface-2 text-text-muted hover:text-text"
                }`}
              >
                {hideUnavailableFeatures ? t("common.enabled") : t("common.disabled")}
              </button>
            </div>
          </div>

          <div className="space-y-2 border-t border-[var(--faserf-glass-border)] pt-4">
            <div className="text-xs font-semibold uppercase tracking-wider text-[var(--faserf-text-muted)]">
              {t("settings.spatial_depth")}
            </div>
            <div className="flex flex-wrap gap-2">
              {([
                { id: "off", label: t("settings.spatial_off") },
                { id: "subtle", label: t("settings.spatial_subtle") },
                { id: "cinema", label: t("settings.spatial_cinema") },
              ] as const).map((sp) => (
                <button
                  key={sp.id}
                  type="button"
                  onClick={() => handleSpatialDepth(sp.id)}
                  aria-pressed={spatialDepth === sp.id}
                  className={`inline-flex min-h-[40px] items-center gap-1.5 rounded-full px-4 text-sm font-semibold transition ${
                    spatialDepth === sp.id
                      ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                      : "border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                  }`}
                >
                  <span>{sp.label}</span>
                </button>
              ))}
            </div>
          </div>
        </div>
      </section>

      {/* Pillar 2: In-App Settings */}
      <section id="settings-pillar-in_app_settings" className="space-y-4 scroll-mt-4">
        <h2 className="flex items-center gap-2 text-base font-bold text-[var(--faserf-text)]">
          <Sparkles className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
          In-App Settings
        </h2>

      <HaExclusionsCard />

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

        <PermissionsCapabilitiesPanel />

        <MediaHubSettingsSection />
      </section>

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
            v{APP_VERSION} · Stable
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
            <div className="mt-0.5 text-sm font-semibold text-[var(--faserf-text)]">v{APP_VERSION}</div>
          </div>
          <div className="rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 py-3">
            <div className="text-[11px] font-medium text-[var(--faserf-text-muted)]">Release Date</div>
            <div className="mt-0.5 text-sm font-semibold text-[var(--faserf-text)]">{APP_RELEASE_DATE}</div>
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
      )}
    </div>
  );
}
