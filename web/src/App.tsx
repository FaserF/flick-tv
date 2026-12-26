import { useCallback, useEffect, useMemo, useState } from "react";
import { Bot, Compass, Disc3, Home, Library, MoreHorizontal, Radio, Search, Share2, Tv } from "lucide-react";
import {
  LiquidMeshBackdrop,
  ResponsiveAppShell,
  type DockTabItem,
  type SidebarNavGroup,
} from "@faserf/addon-ui";
import { GlobalCommandPalette, type PaletteNavCommand } from "./components/GlobalCommandPalette";
import { useI18n } from "./i18n";
import { fetchHealth, type HubHealth } from "./lib/api";
import { useBootstrapState } from "./lib/useBootstrapState";
import { resolveInitialShellContext, type AppRouteId, type MediaSuiteTab } from "./lib/routeResolver";
import { payloadFromActivity, resolveRouteFromPayload } from "./lib/appShellHelpers";
import { buildSidebarNavGroups } from "./lib/appNavBuilder";
import { applySpatialDepth, applyTheme, readStoredSpatialDepth, readStoredTheme, type ThemeMode } from "./lib/theme";
import { useHandoffBus } from "./lib/useHandoffBus";
import { useClipboardSync } from "./lib/useClipboardSync";
import type { ProximitySuggestion, UniversalHandoffPayload } from "./lib/handoffTypes";
import { OverviewView } from "./components/OverviewView";
import { MediaView } from "./components/MediaView";
import { PluginsSyncView } from "./components/PluginsSyncView";
import { SwitchCraftView } from "./components/switchcraft/SwitchCraftView";
import { NexScoreView } from "./components/nexscore/NexScoreView";
import { SmartHomeView } from "./components/SmartHomeView";
import { RoutineStudioView } from "./components/RoutineStudioView";
import { HermesView } from "./components/HermesView";
import { CommsView } from "./components/CommsView";
import { SuiteAppsView } from "./components/miniapps/SuiteAppsView";
import { AntigravityView } from "./components/AntigravityView";
import { AboutView } from "./components/about/AboutView";
import { SettingsView } from "./components/SettingsView";
import { SetupWizardModal } from "./components/SetupWizardModal";
import { MoreNavigationSheet } from "./components/MoreNavigationSheet";
import { HandoffPickerModal } from "./components/handoff/HandoffPickerModal";
import { ActiveHandoffBar } from "./components/handoff/ActiveHandoffBar";
import { ContinuityDockBar } from "./components/handoff/ContinuityDockBar";
import { ProximityHandoffBanner } from "./components/handoff/ProximityHandoffBanner";
import { WanApprovalDialog } from "./components/handoff/WanApprovalDialog";
import { PwaInstallBanner } from "./components/PwaInstallBanner";
import { PwaStatusBanners } from "./components/pwa/PwaStatusBanners";
import { GlobalShortcutsModal } from "./components/pwa/GlobalShortcutsModal";
import { usePwaRuntime } from "./lib/usePwaRuntime";
import { isEditableTarget, matchesShortcutEvent } from "@faserf/pwa-core";
import { NotificationCenterHost } from "./components/NotificationCenterHost";
import { UpdateNotificationBanner } from "./components/UpdateNotificationBanner";
import { SubAppShellChrome } from "./components/SubAppShellChrome";
import { fetchSubAppConfig, type SubAppPublicConfig } from "./lib/subAppBridge";
import { APP_IDENTITY } from "./config/appIdentity";
import { MediaPlayerProvider, useMediaPlayer } from "./media/MediaPlayerContext";
import { MediaPlayerBar } from "./components/media/MediaPlayerBar";
import { ImmersivePlayerOverlay } from "./components/media/ImmersivePlayerOverlay";
import { MediaRightDrawer } from "./components/media/MediaRightDrawer";
import { MediaCastModal } from "./components/media/MediaCastModal";
import { ShortcutsModal } from "./components/media/ShortcutsModal";
import { GuestSessionJoinView } from "./components/sessions/GuestSessionJoinView";
import { extractSharedSessionToken } from "./lib/sharedSessionApi";

export type RouteId = AppRouteId;

function AppShellInner() {
  const { t } = useI18n();
  const mp = useMediaPlayer();
  const initialCtx = useMemo(() => resolveInitialShellContext(), []);

  const [route, setRoute] = useState<RouteId>(initialCtx.initialRoute);
  const [pluginSlugParam, setPluginSlugParam] = useState<string | null>(initialCtx.initialPluginSlug ?? null);
  const [mediaTab, setMediaTab] = useState<MediaSuiteTab>(initialCtx.initialMediaTab);
  const [shellMode] = useState(initialCtx.mode);
  const [theme, setTheme] = useState<ThemeMode>(readStoredTheme);
  const [health, setHealth] = useState<HubHealth | null>(null);
  const refreshHealth = useCallback(() => {
    fetchHealth().then(setHealth).catch(() => setHealth(null));
  }, []);
  const {
    setupStatus,
    bootstrap,
    activePreset,
    hideUnavailableFeatures,
    showWizard,
    openWizard,
    closeWizard,
    loadBootstrapState,
    handleHideUnavailableChange,
    handlePresetChange,
    handleSetupCompleted,
  } = useBootstrapState(refreshHealth);
  const [featureOverrides, setFeatureOverrides] = useState<Record<string, boolean>>({});
  const [pickerPayload, setPickerPayload] = useState<UniversalHandoffPayload | null>(null);
  const [moreOpen, setMoreOpen] = useState(false);
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [globalShortcutsOpen, setGlobalShortcutsOpen] = useState(false);
  const [subAppConfig, setSubAppConfig] = useState<SubAppPublicConfig | null>(null);
  const pwaRuntime = usePwaRuntime({ keepAwakeReason: route === "media" ? "media-hub" : null });
  const activeSubApp = initialCtx.subAppContext?.isSubApp ? initialCtx.subAppContext.subApp : null;

  useEffect(() => {
    void fetchSubAppConfig().then((cfg) => { if (cfg) setSubAppConfig(cfg); });
  }, []);

  useEffect(() => {
    applyTheme(readStoredTheme());
    applySpatialDepth(readStoredSpatialDepth());
    refreshHealth();
    void loadBootstrapState();
    const id = window.setInterval(refreshHealth, 30000);
    return () => window.clearInterval(id);
  }, [loadBootstrapState, refreshHealth]);

  useEffect(() => {
    const onHashChange = () => {
      const next = resolveInitialShellContext();
      if (next.initialRoute !== "home" || window.location.hash.toLowerCase().startsWith("#home")) {
        setRoute(next.initialRoute);
      }
      if (next.initialPluginSlug) setPluginSlugParam(next.initialPluginSlug);
    };
    window.addEventListener("hashchange", onHashChange);
    return () => window.removeEventListener("hashchange", onHashChange);
  }, []);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        setPaletteOpen((v) => !v);
      } else if (!isEditableTarget(e.target) && matchesShortcutEvent(e, "?")) {
        e.preventDefault();
        setGlobalShortcutsOpen((v) => !v);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  const handleThemeChange = useCallback((next: ThemeMode) => {
    setTheme(next);
    applyTheme(next);
  }, []);

  const goMedia = useCallback((tab: MediaSuiteTab) => {
    setMediaTab(tab);
    setRoute("media");
  }, []);

  const exportLocalState = useCallback((): UniversalHandoffPayload => {
    return {
      kind: route === "media" ? "music_audio" : "virtual_app",
      title: `${APP_IDENTITY.displayName} · ${route}`,
      virtual_app_id: route,
      virtual_app_route: route,
    };
  }, [route]);

  const handleIncomingHandoff = useCallback((payload: UniversalHandoffPayload) => {
    setRoute(resolveRouteFromPayload(payload));
  }, []);

  const handoff = useHandoffBus({
    activeApp: route,
    onIncomingHandoff: handleIncomingHandoff,
    exportLocalState,
  });

  const clipboard = useClipboardSync({
    deviceId: handoff.deviceId,
    wsEntries: handoff.wsClipboard,
  });

  const openHandoffPicker = useCallback(
    (payload?: UniversalHandoffPayload) => {
      setPickerPayload(payload ?? exportLocalState());
      void handoff.refreshTargets();
    },
    [exportLocalState, handoff],
  );

  const handleAcceptProximity = useCallback(
    async (suggestion: ProximitySuggestion) => {
      await handoff.sendHandoff({
        targetIds: [suggestion.target_id],
        targetName: suggestion.target_name,
        protocol: "faserf_peer",
        payload: suggestion.payload ?? exportLocalState(),
      });
      handoff.dismissProximity();
    },
    [exportLocalState, handoff],
  );

  const mergedHealth: HubHealth | null = health
    ? { ...health, features: { ...health.features, ...featureOverrides } }
    : Object.keys(featureOverrides).length > 0
      ? { status: "offline", service: APP_IDENTITY.serviceId, features: featureOverrides, upstreams: {} }
      : null;

  const features = mergedHealth?.features;
  const mediaEnabled = features?.media !== false;
  const hermesEnabled = features?.hermes !== false;
  const commsEnabled = !(features?.calls === false && features?.webhooks === false);
  const appsEnabled = !(features?.finance === false && features?.ocr === false && features?.shop === false);
  const switchcraftEnabled = features?.switchcraft === true;
  const nexscoreEnabled = features?.nexscore === true;

  const routeRequirement = useMemo<Record<string, string | null>>(
    () => ({
      media: mediaEnabled ? null : t("nav.requires_media"),
      hermes: hermesEnabled ? null : t("nav.requires_hermes"),
      antigravity: appsEnabled ? null : t("nav.requires_apps"),
      apps: appsEnabled ? null : t("nav.requires_apps"),
      comms: commsEnabled ? null : t("nav.requires_comms"),
    }),
    [appsEnabled, commsEnabled, hermesEnabled, mediaEnabled, t],
  );

  const navGroups: SidebarNavGroup<string>[] = useMemo(
    () =>
      buildSidebarNavGroups({
        t, route, mediaTab, mediaEnabled, hermesEnabled, appsEnabled, commsEnabled,
        switchcraftEnabled, nexscoreEnabled, hideUnavailableFeatures, setRoute, goMedia,
      }),
    [appsEnabled, commsEnabled, goMedia, hermesEnabled, hideUnavailableFeatures, mediaEnabled, mediaTab, nexscoreEnabled, route, switchcraftEnabled, t],
  );

  const flatNavItems = useMemo(() => navGroups.flatMap((g) => g.items), [navGroups]);

  const dockTabs: DockTabItem<string>[] = useMemo(() => {
    if (mediaEnabled && (shellMode === "music" || route === "media")) {
      return [
        { id: "media:discover", label: "Listen", icon: <Compass className="h-5 w-5" />, activeMatch: route === "media" && mediaTab === "discover" },
        { id: "media:search", label: "Search", icon: <Search className="h-5 w-5" />, activeMatch: route === "media" && mediaTab === "search" },
        { id: "media:library", label: "Library", icon: <Library className="h-5 w-5" />, activeMatch: route === "media" && mediaTab === "library" },
        { id: "media:radio", label: "Radio", icon: <Radio className="h-5 w-5" />, activeMatch: route === "media" && mediaTab === "radio" },
        { id: "more", label: "Hub", icon: <MoreHorizontal className="h-5 w-5" />, activeMatch: route !== "media" },
      ];
    }
    return [
      { id: "home", label: t("nav.home"), icon: <Home className="h-5 w-5" />, activeMatch: route === "home" },
      ...(mediaEnabled ? [{ id: "media", label: t("nav.media"), icon: <Disc3 className="h-5 w-5" />, activeMatch: false }] : []),
      { id: "smarthome", label: t("nav.smarthome"), icon: <Tv className="h-5 w-5" />, activeMatch: route === "smarthome" },
      ...(hermesEnabled ? [{ id: "hermes", label: t("nav.hermes"), icon: <Bot className="h-5 w-5" />, activeMatch: route === "hermes" }] : []),
      { id: "more", label: "More", icon: <MoreHorizontal className="h-5 w-5" />, activeMatch: ["apps", "plugins", "comms", "settings"].includes(route) },
    ];
  }, [hermesEnabled, mediaEnabled, mediaTab, route, shellMode, t]);

  const handleDockSelect = useCallback(
    (id: string) => {
      if (id === "more") {
        setMoreOpen(true);
        return;
      }
      if (id.startsWith("media:")) {
        goMedia(id.slice(6) as MediaSuiteTab);
        return;
      }
      setRoute(id as RouteId);
    },
    [goMedia],
  );

  const commands: PaletteNavCommand[] = useMemo(
    () => [
      { id: "cmd-home", title: t("nav.home"), group: "Navigate", onSelect: () => setRoute("home") },
      ...(mediaEnabled
        ? [
            { id: "cmd-media", title: "Media Hub · For You", group: "Media", onSelect: () => goMedia("discover") },
            { id: "cmd-cinema", title: "Media Hub · Cinema", group: "Media", onSelect: () => goMedia("cinema") },
            { id: "cmd-video", title: "Media Hub · Video", group: "Media", onSelect: () => goMedia("video") },
            { id: "cmd-streaming", title: "Media Hub · Streaming", group: "Media", onSelect: () => goMedia("streaming") },
            { id: "cmd-live", title: "Media Hub · Live & Offline", group: "Media", onSelect: () => goMedia("live_offline") },
          ]
        : []),
      { id: "cmd-sh", title: t("nav.smarthome"), group: "Navigate", onSelect: () => setRoute("smarthome") },
      ...(hermesEnabled ? [{ id: "cmd-hermes", title: t("nav.hermes"), group: "Navigate", onSelect: () => setRoute("hermes") }] : []),
      ...(appsEnabled ? [{ id: "cmd-apps", title: t("nav.apps"), group: "Navigate", onSelect: () => setRoute("apps") }] : []),
      ...(commsEnabled ? [{ id: "cmd-comms", title: t("nav.comms"), group: "Navigate", onSelect: () => setRoute("comms") }] : []),
      { id: "cmd-plugins", title: t("nav.plugins"), group: "Navigate", onSelect: () => setRoute("plugins") },
      { id: "cmd-switchcraft", title: t("nav.switchcraft"), group: "Navigate", onSelect: () => setRoute("switchcraft") },
      { id: "cmd-nexscore", title: t("nav.nexscore"), group: "Navigate", onSelect: () => setRoute("nexscore") },
      { id: "cmd-settings", title: t("nav.settings"), group: "Navigate", onSelect: () => setRoute("settings") },
      { id: "cmd-about", title: t("nav.about"), group: "Navigate", onSelect: () => setRoute("about") },
      { id: "cmd-handoff", title: t("handoff.button"), group: "Actions", onSelect: () => openHandoffPicker() },
    ],
    [appsEnabled, commsEnabled, goMedia, hermesEnabled, mediaEnabled, openHandoffPicker, t],
  );

  const pageTitle = route === "media" ? t("media.title") : route === "about" ? t("nav.about") : t("app.title");
  const hasTrack = mp.currentTrack !== null;

  useEffect(() => {
    if (!hideUnavailableFeatures) return;
    const enabled =
      route === "home" ||
      route === "plugins" ||
      route === "switchcraft" ||
      route === "nexscore" ||
      route === "smarthome" ||
      route === "settings" ||
      route === "about" ||
      route === "routines" ||
      (route === "media" && mediaEnabled) ||
      (route === "hermes" && hermesEnabled) ||
      (route === "comms" && commsEnabled) ||
      ((route === "apps" || route === "antigravity") && appsEnabled);
    if (!enabled) {
      setRoute("home");
    }
  }, [route, mediaEnabled, hermesEnabled, commsEnabled, appsEnabled, hideUnavailableFeatures]);

  const activeRequirement = routeRequirement[route] ?? null;
  const shellBackdrop = (
    <LiquidMeshBackdrop
      enabled={mp.appearance.meshEnabled}
      amoledBlack={mp.appearance.amoledBlack}
      dominantHex={mp.artworkPalette.dominant}
      vibrantHex={mp.artworkPalette.vibrant}
      mutedHex={mp.artworkPalette.muted}
      intensity={mp.appearance.animationIntensity}
    />
  );
  const shellBanners = (
    <>
      <PwaInstallBanner />
      <ProximityHandoffBanner
        suggestion={handoff.proximitySuggestion}
        onAccept={(s) => void handleAcceptProximity(s)}
        onDismiss={handoff.dismissProximity}
        onToggleAutoSwitch={(r, tid, en) => void handoff.setRoomAutoSwitch(r, tid, en)}
      />
      <ActiveHandoffBar
        session={handoff.activeSession}
        onControl={(action, extra) => void handoff.sendControl(action, extra)}
        onPullHere={(targetId) => void handoff.pullHere(targetId)}
        onSyncVirtualApp={(s) => setRoute(resolveRouteFromPayload(s.payload))}
        onDisconnect={handoff.disconnectSession}
      />
    </>
  );
  const shellBody = (
        <div className="mx-auto w-full max-w-6xl space-y-6">
          <PwaStatusBanners runtime={pwaRuntime} />
          {activeRequirement && (
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-amber-500/30 bg-amber-500/10 px-4 py-3 text-xs text-text">
              <span>{t("nav.unavailable_banner", { requirement: activeRequirement })}</span>
              <button
                type="button"
                onClick={() => setRoute("settings")}
                className="rounded-xl bg-amber-500 px-3 py-1 font-semibold text-on-accent"
              >
                {t("nav.unavailable_action")}
              </button>
            </div>
          )}
          {route === "home" && <OverviewView health={mergedHealth} onNavigate={setRoute} onHandoff={openHandoffPicker} />}
          {route === "media" && (
            <MediaView
              activeTab={mediaTab}
              onTabChange={setMediaTab}
              onOpenPlugins={() => setRoute("plugins")}
              onHandoff={openHandoffPicker}
            />
          )}
          {route === "apps" && <SuiteAppsView onNavigate={setRoute} onHandoff={openHandoffPicker} />}
          {route === "antigravity" && <AntigravityView onHandoff={openHandoffPicker} />}
          {route === "plugins" && (
            <PluginsSyncView
              initialPluginSlug={pluginSlugParam}
              onHandoff={openHandoffPicker}
              onOpenSwitchCraft={() => setRoute("switchcraft")}
              onOpenNexScore={() => setRoute("nexscore")}
            />
          )}
          {route === "switchcraft" && (
            <SwitchCraftView optInDisabled={!switchcraftEnabled} onEnablePlugin={() => setFeatureOverrides((p) => ({ ...p, switchcraft: true }))} onHandoff={openHandoffPicker} />
          )}
          {route === "nexscore" && (
            <NexScoreView optInDisabled={!nexscoreEnabled} onEnablePlugin={() => setFeatureOverrides((p) => ({ ...p, nexscore: true }))} onHandoff={openHandoffPicker} />
          )}
          {route === "smarthome" && (
            <SmartHomeView
              onHandoff={openHandoffPicker}
              onOpenSettings={() => setRoute("settings")}
              bootstrapEntities={bootstrap?.smarthome_entities}
            />
          )}
          {route === "routines" && <RoutineStudioView />}
          {route === "hermes" && <HermesView onHandoff={openHandoffPicker} />}
          {route === "comms" && <CommsView health={mergedHealth} onHandoff={openHandoffPicker} />}
          {route === "about" && <AboutView onNavigate={setRoute} />}
          {route === "settings" && (
            <SettingsView
              health={mergedHealth}
              featureOverrides={featureOverrides}
              onFeatureChange={(id, enabled) => setFeatureOverrides((prev) => ({ ...prev, [id]: enabled }))}
              onOpenPlugins={() => setRoute("plugins")}
              activePreset={activePreset}
              hideUnavailableFeatures={hideUnavailableFeatures}
              onPresetChange={(p) => void handlePresetChange(p)}
              onHideUnavailableChange={handleHideUnavailableChange}
              onOpenSetupWizard={openWizard}
            />
          )}

          {route !== "media" && (
            <ContinuityDockBar
              activities={handoff.liveActivities}
              clipboardEntries={clipboard.entries}
              filterWarning={clipboard.filterWarning}
              lastCopiedId={clipboard.lastCopiedId}
              connected={handoff.connected}
              onPullActivity={(act) => act.device_id && void handoff.pullHere(act.device_id, payloadFromActivity(act))}
              onPushActivity={(act) => openHandoffPicker(payloadFromActivity(act))}
              onCoUseActivity={(act) =>
                openHandoffPicker({
                  ...payloadFromActivity(act),
                  together_room_id: act.id.slice(0, 8).toUpperCase(),
                })
              }
              onCopyClip={(entry) => void clipboard.copyEntry(entry)}
              onPushClipText={(text) => void clipboard.pushText(text)}
              onDeleteClip={(id) => void clipboard.removeEntry(id)}
              onClearClip={() => void clipboard.clearAll()}
              onSendClipToPicker={(p) => openHandoffPicker(p)}
            />
          )}
        </div>
  );

  return (
    <>
      {activeSubApp ? (
        <SubAppShellChrome
          subApp={activeSubApp}
          launcherOrigin={initialCtx.subAppContext?.launcherOrigin ?? subAppConfig?.launcherOrigin ?? null}
          subAppConfig={subAppConfig}
          backdrop={shellBackdrop}
          banners={shellBanners}
          mobileMiniBar={hasTrack ? <MediaPlayerBar variant="pill" /> : undefined}
          bottomBar={hasTrack ? <MediaPlayerBar variant="bar" /> : undefined}
          onOpenPalette={() => setPaletteOpen(true)}
          onOpenHandoff={() => openHandoffPicker()}
        >
          {shellBody}
        </SubAppShellChrome>
      ) : (
      <ResponsiveAppShell
        brandTitle={t("app.title")}
        brandSubtitle={shellMode === "music" ? "Music & Media" : t("app.subtitle")}
        brandIcon={<Disc3 className="h-5 w-5" />}
        navItems={flatNavItems}
        navGroups={navGroups}
        dockTabs={dockTabs}
        activeTab={route === "media" ? `media:${mediaTab}` : route}
        onSelectTab={handleDockSelect}
        pageTitle={pageTitle}
        amoled={mp.appearance.amoledBlack}
        density={mp.appearance.density}
        backdrop={shellBackdrop}
        headerActions={
          <div className="flex items-center gap-1.5">
            <button type="button" onClick={() => setPaletteOpen(true)} className="inline-flex min-h-[40px] items-center gap-2 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 text-xs font-medium text-[var(--faserf-text)] backdrop-blur-xl transition hover:bg-[var(--faserf-glass-surface-3)]">
              <Search className="h-3.5 w-3.5" aria-hidden="true" /><span className="sr-only sm:not-sr-only">Search</span>
              <kbd aria-hidden="true" className="hidden rounded bg-[var(--faserf-glass-surface-3)] px-1.5 py-0.5 font-mono text-[10px] md:inline">⌘K</kbd>
            </button>
            <NotificationCenterHost />
            <button type="button" onClick={() => openHandoffPicker()} aria-label={t("handoff.button")} title={t("handoff.button")} className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] backdrop-blur-xl transition hover:border-[var(--faserf-accent)]/50">
              <Share2 className="h-4 w-4" aria-hidden="true" />
            </button>
          </div>
        }
        banners={shellBanners}
        mobileMiniBar={hasTrack ? <MediaPlayerBar variant="pill" /> : undefined}
        bottomBar={hasTrack ? <MediaPlayerBar variant="bar" /> : undefined}
      >
        {shellBody}
      </ResponsiveAppShell>
      )}

      <MoreNavigationSheet
        open={moreOpen} onClose={() => setMoreOpen(false)} activeRoute={route} onNavigate={setRoute}
        onOpenHandoff={() => openHandoffPicker()} theme={theme} onThemeChange={handleThemeChange}
        meshEnabled={mp.appearance.meshEnabled} onToggleMesh={() => mp.setAppearance({ meshEnabled: !mp.appearance.meshEnabled })}
      />

      <GlobalCommandPalette open={paletteOpen} onClose={() => setPaletteOpen(false)} navCommands={commands} onGoMedia={goMedia} onPlayMusicTrack={(track) => void mp.playTrack(track)} />
      <HandoffPickerModal open={pickerPayload !== null} payload={pickerPayload} targets={handoff.targets} localDeviceId={handoff.deviceId} onClose={() => setPickerPayload(null)} onRefresh={() => void handoff.refreshTargets()} onDispatch={handoff.sendHandoff} onPull={(srcId) => handoff.pullHere(srcId)} />
      <WanApprovalDialog request={handoff.pendingApproval} onApprove={() => void handoff.approvePending()} onReject={() => void handoff.rejectPending()} />
      <ImmersivePlayerOverlay />
      <MediaRightDrawer />
      <MediaCastModal />
      <ShortcutsModal open={mp.shortcutsOpen} onClose={() => mp.setShortcutsOpen(false)} />
      <GlobalShortcutsModal open={globalShortcutsOpen} onClose={() => setGlobalShortcutsOpen(false)} />
      <SetupWizardModal open={showWizard} initialConfig={setupStatus ?? { preset: activePreset }} onClose={closeWizard} onCompleted={handleSetupCompleted} />
      <UpdateNotificationBanner
        isMediaPlaying={mp.isPlaying}
        onOpenUpdates={() => setRoute("smarthome")}
      />
    </>
  );
}

export function App() {
  const shareToken = typeof window !== "undefined" ? extractSharedSessionToken(window.location.pathname) : null;
  if (shareToken) return <GuestSessionJoinView shareToken={shareToken} />;
  return <MediaPlayerProvider><AppShellInner /></MediaPlayerProvider>;
}
