import React, { useEffect, useState } from "react";
import { Home, Disc3, LayoutGrid, Puzzle, Tv, Bot, PhoneCall, Settings } from "lucide-react";
import { useI18n } from "./i18n";
import { fetchHealth, type HubHealth } from "./lib/api";
import { applyTheme, readStoredTheme } from "./lib/theme";
import { OverviewView } from "./components/OverviewView";
import { MediaView } from "./components/MediaView";
import { PluginsSyncView } from "./components/PluginsSyncView";
import { SmartHomeView } from "./components/SmartHomeView";
import { HermesView } from "./components/HermesView";
import { CommsView } from "./components/CommsView";
import { SuiteAppsView } from "./components/miniapps/SuiteAppsView";
import { SettingsView } from "./components/SettingsView";

export type RouteId = "home" | "media" | "apps" | "plugins" | "smarthome" | "hermes" | "comms" | "settings";

export function App() {
  const { t } = useI18n();
  const [route, setRoute] = useState<RouteId>("home");
  const [health, setHealth] = useState<HubHealth | null>(null);
  const [featureOverrides, setFeatureOverrides] = useState<Record<string, boolean>>({});

  useEffect(() => {
    applyTheme(readStoredTheme());
    fetchHealth().then(setHealth).catch(() => setHealth(null));
    const id = window.setInterval(() => {
      fetchHealth().then(setHealth).catch(() => setHealth(null));
    }, 30000);
    return () => window.clearInterval(id);
  }, []);

  const mergedHealth: HubHealth | null = health
    ? { ...health, features: { ...health.features, ...featureOverrides } }
    : Object.keys(featureOverrides).length > 0
      ? { status: "offline", service: "smarthome-launcher-hub", features: featureOverrides, upstreams: {} }
      : null;

  const items: Array<{ id: RouteId; label: string; icon: React.ReactNode }> = [
    { id: "home", label: t("nav.home"), icon: <Home className="h-5 w-5" /> },
    { id: "media", label: t("nav.media"), icon: <Disc3 className="h-5 w-5" /> },
    { id: "apps", label: t("nav.apps"), icon: <LayoutGrid className="h-5 w-5" /> },
    { id: "plugins", label: t("nav.plugins"), icon: <Puzzle className="h-5 w-5" /> },
    { id: "smarthome", label: t("nav.smarthome"), icon: <Tv className="h-5 w-5" /> },
    { id: "hermes", label: t("nav.hermes"), icon: <Bot className="h-5 w-5" /> },
    { id: "comms", label: t("nav.comms"), icon: <PhoneCall className="h-5 w-5" /> },
    { id: "settings", label: t("nav.settings"), icon: <Settings className="h-5 w-5" /> },
  ];

  return (
    <div className="flex min-h-screen flex-col md:flex-row">
      <aside className="flex shrink-0 flex-row items-center gap-1 overflow-x-auto border-b border-white/10 bg-zinc-950/70 p-2 backdrop-blur-xl md:w-60 md:flex-col md:items-stretch md:border-r md:border-b-0 md:p-4">
        <div className="hidden px-2 pb-4 md:block">
          <div className="text-base font-semibold tracking-tight text-white">{t("app.title")}</div>
          <div className="text-xs text-zinc-400">{t("app.subtitle")}</div>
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
                active ? "bg-sky-500/20 text-sky-300 ring-1 ring-sky-400/30" : "text-zinc-400 hover:bg-white/5 hover:text-zinc-100"
              }`}
            >
              {item.icon}
              <span className="hidden sm:inline">{item.label}</span>
            </button>
          );
        })}
      </aside>
      <main className="flex-1 p-4 md:p-8">
        {route === "home" && <OverviewView health={mergedHealth} onNavigate={setRoute} />}
        {route === "media" && <MediaView onOpenPlugins={() => setRoute("plugins")} />}
        {route === "apps" && <SuiteAppsView onNavigate={setRoute} />}
        {route === "plugins" && <PluginsSyncView />}
        {route === "smarthome" && <SmartHomeView />}
        {route === "hermes" && <HermesView />}
        {route === "comms" && <CommsView health={mergedHealth} />}
        {route === "settings" && (
          <SettingsView
            health={mergedHealth}
            featureOverrides={featureOverrides}
            onFeatureChange={(id, enabled) => setFeatureOverrides((prev) => ({ ...prev, [id]: enabled }))}
            onOpenPlugins={() => setRoute("plugins")}
          />
        )}
      </main>
    </div>
  );
}
