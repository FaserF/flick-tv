import React, { useCallback, useEffect, useState } from "react";
import { Home, Disc3, LayoutGrid, Puzzle, Tv, Bot, PhoneCall, Settings, Share2 } from "lucide-react";
import { useI18n } from "./i18n";
import { fetchHealth, type HubHealth } from "./lib/api";
import { applyTheme, readStoredTheme } from "./lib/theme";
import { useHandoffBus } from "./lib/useHandoffBus";
import { useClipboardSync } from "./lib/useClipboardSync";
import type { LiveActivityRecord, ProximitySuggestion, UniversalHandoffPayload } from "./lib/handoffTypes";
import { OverviewView } from "./components/OverviewView";
import { MediaView } from "./components/MediaView";
import { PluginsSyncView } from "./components/PluginsSyncView";
import { SmartHomeView } from "./components/SmartHomeView";
import { HermesView } from "./components/HermesView";
import { CommsView } from "./components/CommsView";
import { SuiteAppsView } from "./components/miniapps/SuiteAppsView";
import { SettingsView } from "./components/SettingsView";
import { HandoffPickerModal } from "./components/handoff/HandoffPickerModal";
import { ActiveHandoffBar } from "./components/handoff/ActiveHandoffBar";
import { ContinuityDockBar } from "./components/handoff/ContinuityDockBar";
import { ProximityHandoffBanner } from "./components/handoff/ProximityHandoffBanner";
import { WanApprovalDialog } from "./components/handoff/WanApprovalDialog";
import { PwaInstallBanner } from "./components/PwaInstallBanner";
import { APP_IDENTITY } from "./config/appIdentity";
import { MediaPlayerProvider, useMediaPlayer } from "./media/MediaPlayerContext";
import { MediaPlayerBar } from "./components/media/MediaPlayerBar";
import { ImmersivePlayerOverlay } from "./components/media/ImmersivePlayerOverlay";
import { MediaRightDrawer } from "./components/media/MediaRightDrawer";
import { MediaCastModal } from "./components/media/MediaCastModal";
import { ShortcutsModal } from "./components/media/ShortcutsModal";

export type RouteId = "home" | "media" | "apps" | "plugins" | "smarthome" | "hermes" | "comms" | "settings";

const VALID_ROUTES: ReadonlySet<string> = new Set([
  "home",
  "media",
  "apps",
  "plugins",
  "smarthome",
  "hermes",
  "comms",
  "settings",
]);

function resolveRouteFromPayload(payload: UniversalHandoffPayload): RouteId {
  const hint = (payload.virtual_app_route ?? payload.virtual_app_id ?? "").replace(/^\/+/, "").toLowerCase();
  if (VALID_ROUTES.has(hint)) return hint as RouteId;
  if (payload.kind === "music_audio" || payload.kind === "cinema_video" || payload.kind === "video_youtube" || payload.kind === "live_tv") {
    return "media";
  }
  if (payload.kind === "camera_stream") return "smarthome";
  if (payload.kind === "voice_call") return "comms";
  if (hint.includes("hermes") || hint.includes("chat")) return "hermes";
  if (hint.includes("plugin")) return "plugins";
  if (hint.includes("home") || hint.includes("smart")) return "smarthome";
  return "home";
}

function payloadFromActivity(act: LiveActivityRecord): UniversalHandoffPayload {
  const kind = act.kind === "media" ? "music_audio" : act.kind === "call" ? "voice_call" : "virtual_app";
  return {
    kind,
    title: act.title,
    subtitle: act.subtitle,
    virtual_app_id: act.kind,
    virtual_app_route: act.route ?? undefined,
    virtual_app_state_json: act.state ? JSON.stringify(act.state) : undefined,
  };
}

function AppOverlaysHost() {
  const mp = useMediaPlayer();
  return (
    <>
      <MediaPlayerBar />
      <ImmersivePlayerOverlay />
      <MediaRightDrawer />
      <MediaCastModal />
      <ShortcutsModal open={mp.shortcutsOpen} onClose={() => mp.setShortcutsOpen(false)} />
    </>
  );
}

export function App() {
  const { t } = useI18n();
  const [route, setRoute] = useState<RouteId>("home");
  const [health, setHealth] = useState<HubHealth | null>(null);
  const [featureOverrides, setFeatureOverrides] = useState<Record<string, boolean>>({});
  const [pickerPayload, setPickerPayload] = useState<UniversalHandoffPayload | null>(null);

  useEffect(() => {
    applyTheme(readStoredTheme());
    fetchHealth().then(setHealth).catch(() => setHealth(null));
    const id = window.setInterval(() => {
      fetchHealth().then(setHealth).catch(() => setHealth(null));
    }, 30000);
    return () => window.clearInterval(id);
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

  const items: Array<{ id: RouteId; label: string; icon: React.ReactNode }> = [
    { id: "home", label: t("nav.home"), icon: <Home className="h-5 w-5" /> },
    ...(mediaEnabled ? [{ id: "media" as RouteId, label: t("nav.media"), icon: <Disc3 className="h-5 w-5" /> }] : []),
    ...(appsEnabled ? [{ id: "apps" as RouteId, label: t("nav.apps"), icon: <LayoutGrid className="h-5 w-5" /> }] : []),
    { id: "plugins", label: t("nav.plugins"), icon: <Puzzle className="h-5 w-5" /> },
    { id: "smarthome", label: t("nav.smarthome"), icon: <Tv className="h-5 w-5" /> },
    ...(hermesEnabled ? [{ id: "hermes" as RouteId, label: t("nav.hermes"), icon: <Bot className="h-5 w-5" /> }] : []),
    ...(commsEnabled ? [{ id: "comms" as RouteId, label: t("nav.comms"), icon: <PhoneCall className="h-5 w-5" /> }] : []),
    { id: "settings", label: t("nav.settings"), icon: <Settings className="h-5 w-5" /> },
  ];

  useEffect(() => {
    if (!items.some((item) => item.id === route)) {
      setRoute("home");
    }
  }, [route, mediaEnabled, hermesEnabled, commsEnabled, appsEnabled]);

  return (
    <MediaPlayerProvider>
    <div className="flex min-h-screen flex-col pb-20 md:flex-row">
      <aside className="flex shrink-0 flex-row items-center gap-1 overflow-x-auto border-b border-border bg-bg/70 p-2 backdrop-blur-xl md:w-60 md:flex-col md:items-stretch md:border-r md:border-b-0 md:p-4">
        <div className="hidden px-2 pb-4 md:block">
          <div className="text-base font-semibold tracking-tight text-text">{t("app.title")}</div>
          <div className="text-xs text-text-muted">{t("app.subtitle")}</div>
        </div>
        {items.map((item) => {
          const active = route === item.id;
          return (
            <button
              key={item.id}
              type="button"
              aria-label={item.label}
              title={item.label}
              onClick={() => setRoute(item.id)}
              className={`flex items-center gap-2.5 rounded-xl px-3 py-2 text-sm font-medium transition ${
                active ? "bg-accent-soft text-accent-text ring-1 ring-accent/35" : "text-text-muted hover:bg-surface-2/70 hover:text-text"
              }`}
            >
              {item.icon}
              <span className="hidden sm:inline">{item.label}</span>
            </button>
          );
        })}
        <button
          type="button"
          onClick={() => openHandoffPicker()}
          aria-label={t("handoff.button")}
          title={t("handoff.button")}
          className="ml-auto flex items-center gap-2 rounded-xl border border-accent/30 bg-accent-soft px-3 py-2 text-sm font-medium text-accent-text transition hover:border-accent/50 md:mt-auto md:ml-0"
        >
          <Share2 className="h-4 w-4" aria-hidden="true" />
          <span className="hidden sm:inline">{t("handoff.button")}</span>
        </button>
      </aside>

      <main className="flex flex-1 flex-col gap-4 p-4 md:p-8">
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

        <div className="flex-1">
          {route === "home" && <OverviewView health={mergedHealth} onNavigate={setRoute} onHandoff={openHandoffPicker} />}
          {route === "media" && <MediaView onOpenPlugins={() => setRoute("plugins")} onHandoff={openHandoffPicker} />}
          {route === "apps" && <SuiteAppsView onNavigate={setRoute} onHandoff={openHandoffPicker} />}
          {route === "plugins" && <PluginsSyncView onHandoff={openHandoffPicker} />}
          {route === "smarthome" && <SmartHomeView onHandoff={openHandoffPicker} />}
          {route === "hermes" && <HermesView onHandoff={openHandoffPicker} />}
          {route === "comms" && <CommsView health={mergedHealth} onHandoff={openHandoffPicker} />}
          {route === "settings" && (
            <SettingsView
              health={mergedHealth}
              featureOverrides={featureOverrides}
              onFeatureChange={(id, enabled) => setFeatureOverrides((prev) => ({ ...prev, [id]: enabled }))}
              onOpenPlugins={() => setRoute("plugins")}
            />
          )}
        </div>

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
      </main>

      <HandoffPickerModal
        open={pickerPayload !== null}
        payload={pickerPayload}
        targets={handoff.targets}
        localDeviceId={handoff.deviceId}
        onClose={() => setPickerPayload(null)}
        onRefresh={() => void handoff.refreshTargets()}
        onDispatch={handoff.sendHandoff}
        onPull={(srcId) => handoff.pullHere(srcId)}
      />

      <WanApprovalDialog
        request={handoff.pendingApproval}
        onApprove={() => void handoff.approvePending()}
        onReject={() => void handoff.rejectPending()}
      />
      <AppOverlaysHost />
    </div>
    </MediaPlayerProvider>
  );
}
