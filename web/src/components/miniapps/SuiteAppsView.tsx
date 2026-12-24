import React, { useEffect, useState } from "react";
import { ArrowLeft, RefreshCw } from "lucide-react";
import { apiJson } from "../../lib/api";
import { HandoffActionButton } from "../handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";
import type { RouteId } from "../../App";

interface MiniAppDef {
  id: string;
  title: string;
  subtitle: string;
  endpoint?: string;
  route?: RouteId;
}

export const ALL_JARVIS_MINI_APPS: MiniAppDef[] = [
  { id: "chats", title: "Chats", subtitle: "Telegram-synced main & specialist threads", route: "hermes" },
  { id: "monitor", title: "Monitor & Cron", subtitle: "Live services, watchdogs & scheduled jobs", endpoint: "/api/hmas/status" },
  { id: "remote_devices", title: "Remote & Phone Link", subtitle: "Notifications, SMS, calls, photos, files & screen", route: "comms" },
  { id: "agy_headless", title: "AGY Headless", subtitle: "Antigravity agents, chat & fleet quota", endpoint: "/api/agents" },
  { id: "automations", title: "Automations", subtitle: "Cross-device flows, scenes & schedules", endpoint: "/api/automations" },
  { id: "briefings_news", title: "News & Briefings", subtitle: "Personalized reader & daily briefing", endpoint: "/api/news" },
  { id: "central_settings", title: "Settings & Pairing", subtitle: "Devices, pairing, themes & updates", route: "settings" },
  { id: "smart_home_media", title: "Home & Media", subtitle: "Rooms, TV, music & media requests", route: "smarthome" },
  { id: "coding_fleet", title: "Code Agents", subtitle: "Paseo sessions & Conductor dispatch", endpoint: "/api/paseo/agents" },
  { id: "team_agora", title: "Team Agora", subtitle: "Specialists, Kanban board & motions", endpoint: "/api/kanban/board" },
  { id: "knowledge_memory", title: "Knowledge & Memory", subtitle: "Hybrid RAG search & action receipts", endpoint: "/api/memory?limit=30" },
  { id: "finance", title: "Wealth & Finance", subtitle: "Net worth, cashflow & benchmarks", endpoint: "/api/finance/overview" },
  { id: "shop_studio", title: "Shop Studio", subtitle: "Digital product drafts & publishing", endpoint: "/api/shop/drafts" },
  { id: "game_seerr", title: "GameSeerr", subtitle: "PC/Switch discovery & requests", endpoint: "/api/games/discover" },
  { id: "omnidesk", title: "OmniDesk", subtitle: "Keyboard, GPU Ambilight & Desk Glow", endpoint: "/api/v1/devices" },
];

export function SuiteAppsView({
  onNavigate,
  onHandoff,
}: {
  onNavigate?: (route: RouteId) => void;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}) {
  const [activeId, setActiveId] = useState<string | null>(null);
  const [payload, setPayload] = useState<string>("");
  const [loading, setLoading] = useState(false);

  const active = ALL_JARVIS_MINI_APPS.find((a) => a.id === activeId);

  const loadApp = async (endpoint?: string) => {
    if (!endpoint) return;
    setLoading(true);
    try {
      const data = await apiJson<unknown>(endpoint);
      setPayload(JSON.stringify(data, null, 2));
    } catch {
      setPayload("Offline or endpoint unavailable.");
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (active?.endpoint) void loadApp(active.endpoint);
  }, [active?.endpoint]);

  if (active) {
    return (
      <div className="space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h1 className="text-xl font-semibold text-white">{active.title}</h1>
            <p className="text-sm text-zinc-400">{active.subtitle}</p>
          </div>
          <div className="flex gap-2">
            <HandoffActionButton
              onOpen={onHandoff}
              payload={{
                kind: "virtual_app",
                title: active.title,
                subtitle: active.subtitle,
                virtual_app_id: active.id,
                virtual_app_route: active.route ?? "apps",
              }}
            />
            {active.endpoint && (
              <button
                type="button"
                onClick={() => void loadApp(active.endpoint)}
                className="inline-flex items-center gap-1 rounded-xl border border-white/10 bg-zinc-900 px-3 py-1.5 text-xs text-zinc-100"
              >
                <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" /> Refresh
              </button>
            )}
            <button
              type="button"
              onClick={() => setActiveId(null)}
              className="inline-flex items-center gap-1 rounded-xl border border-white/10 bg-zinc-900 px-3 py-1.5 text-xs text-zinc-100"
            >
              <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" /> Back to Apps
            </button>
          </div>
        </div>
        <div className="rounded-2xl border border-white/10 bg-zinc-900/50 p-4 text-xs text-zinc-200">
          {loading ? "Loading..." : <pre className="max-h-[480px] overflow-auto">{payload}</pre>}
        </div>
      </div>
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h1 className="text-xl font-semibold text-white">Jarvis Mini-Apps & OmniDesk</h1>
          <p className="text-sm text-zinc-400">All 14 unified Super-App modules available directly in Web & Telegram Mini App.</p>
        </div>
        <HandoffActionButton
          onOpen={onHandoff}
          payload={{ kind: "virtual_app", title: "Mini-Apps", virtual_app_id: "apps", virtual_app_route: "apps" }}
        />
      </div>
      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
        {ALL_JARVIS_MINI_APPS.map((app) => (
          <button
            key={app.id}
            type="button"
            onClick={() => {
              if (app.route && onNavigate) onNavigate(app.route);
              else setActiveId(app.id);
            }}
            className="rounded-2xl border border-white/10 bg-zinc-900/50 p-5 text-left transition hover:border-sky-400/40"
          >
            <div className="text-sm font-semibold text-white">{app.title}</div>
            <div className="mt-1 text-xs text-zinc-400">{app.subtitle}</div>
          </button>
        ))}
      </div>
    </div>
  );
}
