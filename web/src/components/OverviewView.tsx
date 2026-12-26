import { useState, type ReactNode } from "react";
import {
  AlertCircle,
  ArrowRight,
  Bot,
  CheckCircle2,
  ChevronDown,
  Disc3,
  LayoutGrid,
  Pause,
  PhoneCall,
  Play,
  Settings,
  Tv,
} from "lucide-react";
import { HorizontalShelf } from "@faserf/addon-ui";
import { HandoffActionButton } from "./handoff/HandoffActionButton";
import { useI18n } from "../i18n";
import { useOptionalMediaPlayer } from "../media/MediaPlayerContext";
import type { HubHealth } from "../lib/api";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";
import type { RouteId } from "../App";

function getGreeting(): string {
  const hour = new Date().getHours();
  if (hour < 12) return "Good morning";
  if (hour < 18) return "Good afternoon";
  return "Good evening";
}

export function OverviewView({
  health,
  onNavigate,
  onHandoff,
}: {
  health: HubHealth | null;
  onNavigate: (r: RouteId) => void;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}) {
  const { t } = useI18n();
  const mp = useOptionalMediaPlayer();
  const [servicesOpen, setServicesOpen] = useState(false);
  const [askPrompt, setAskPrompt] = useState("");

  const upstreams = health?.upstreams ?? {};
  const upstreamEntries = Object.entries(upstreams);
  const allOk = health !== null && upstreamEntries.every(([, u]) => u.ok);
  const track = mp?.currentTrack ?? null;

  const actions: Array<{ id: RouteId; label: string; subtitle: string; icon: ReactNode; tint: string }> = [
    { id: "media", label: t("home.open_media"), subtitle: "Music, Video & Radio", icon: <Disc3 className="h-5 w-5 text-[var(--faserf-accent-text)]" />, tint: "bg-[var(--faserf-accent-soft)]" },
    { id: "hermes", label: t("home.open_hermes"), subtitle: "AI Assistant & RAG", icon: <Bot className="h-5 w-5 text-[var(--faserf-info)]" />, tint: "bg-[var(--faserf-info-soft)]" },
    { id: "smarthome", label: t("home.open_smarthome"), subtitle: "Devices & Scenes", icon: <Tv className="h-5 w-5 text-[var(--faserf-ok)]" />, tint: "bg-[var(--faserf-ok-soft)]" },
    { id: "apps", label: t("nav.apps"), subtitle: "Suite Mini-Apps", icon: <LayoutGrid className="h-5 w-5 text-[var(--faserf-accent-text)]" />, tint: "bg-[var(--faserf-accent-soft)]" },
    { id: "comms", label: t("nav.comms"), subtitle: "Calls & Messages", icon: <PhoneCall className="h-5 w-5 text-[var(--faserf-warn)]" />, tint: "bg-[var(--faserf-warn-soft)]" },
    { id: "settings", label: t("home.open_settings"), subtitle: "Display & Sync", icon: <Settings className="h-5 w-5 text-[var(--faserf-text-muted)]" />, tint: "bg-[var(--faserf-surface-3)]" },
  ];

  return (
    <div className="space-y-8">
      {/* Editorial Greeting + Subtle Status Pill */}
      <header className="flex flex-wrap items-end justify-between gap-4">
        <div className="space-y-1">
          <h1 className="text-3xl font-bold tracking-tight text-[var(--faserf-text)] sm:text-4xl">
            {getGreeting()}
          </h1>
          <div className="flex flex-wrap items-center gap-2.5">
            <button
              type="button"
              onClick={() => setServicesOpen((v) => !v)}
              aria-expanded={servicesOpen}
              className="inline-flex min-h-[32px] items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 text-xs font-medium text-[var(--faserf-text-muted)] backdrop-blur-xl transition hover:text-[var(--faserf-text)]"
            >
              {allOk ? (
                <CheckCircle2 className="h-3.5 w-3.5 text-[var(--faserf-ok)]" />
              ) : (
                <AlertCircle className="h-3.5 w-3.5 text-[var(--faserf-warn)]" />
              )}
              <span>{allOk ? t("home.status_online") : t("home.status_degraded")}</span>
              {upstreamEntries.length > 0 && (
                <ChevronDown className={`h-3.5 w-3.5 transition-transform ${servicesOpen ? "rotate-180" : ""}`} />
              )}
            </button>
          </div>
        </div>

        <HandoffActionButton
          onOpen={onHandoff}
          payload={{
            kind: "virtual_app",
            title: t("app.title"),
            virtual_app_id: "home",
            virtual_app_route: "home",
            virtual_app_state_json: JSON.stringify({ status: health?.status ?? "unknown", upstreams: upstreamEntries.length }),
          }}
        />
      </header>

      {servicesOpen && upstreamEntries.length > 0 && (
        <div className="grid grid-cols-1 gap-2.5 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-4 backdrop-blur-xl sm:grid-cols-2 lg:grid-cols-3">
          {upstreamEntries.map(([name, status]) => (
            <div
              key={name}
              className="flex items-center justify-between rounded-2xl bg-[var(--faserf-glass-surface-2)] px-3.5 py-2.5"
            >
              <span className="truncate font-mono text-xs text-[var(--faserf-text)]">{name}</span>
              <span className={`text-xs font-semibold ${status.ok ? "text-[var(--faserf-ok)]" : "text-[var(--faserf-err)]"}`}>
                {status.ok ? t("common.online") : t("common.offline")}
              </span>
            </div>
          ))}
        </div>
      )}

      {/* Now Playing / Continue Listening Editorial Hero */}
      <section className="faserf-spatial-hero faserf-spatial-tilt-hover relative overflow-hidden rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-2xl sm:p-7">
        {track?.artwork && (
          <img
            src={track.artwork}
            alt=""
            aria-hidden="true"
            className="pointer-events-none absolute inset-0 h-full w-full scale-110 object-cover opacity-25 blur-3xl"
          />
        )}
        <div className="relative z-10 flex flex-wrap items-center justify-between gap-5">
          <div className="flex min-w-0 items-center gap-4 sm:gap-5">
            {track?.artwork ? (
              <img
                src={track.artwork}
                alt={track.title}
                className="h-20 w-20 shrink-0 rounded-2xl object-cover shadow-[0_14px_32px_rgba(0,0,0,0.36)] sm:h-24 sm:w-24"
              />
            ) : (
              <div className="grid h-20 w-20 shrink-0 place-items-center rounded-2xl bg-gradient-to-br from-[var(--faserf-accent)] to-purple-700 text-white shadow-[0_14px_32px_rgba(0,0,0,0.3)] sm:h-24 sm:w-24">
                <Disc3 className="h-10 w-10" />
              </div>
            )}
            <div className="min-w-0">
              <div className="text-[11px] font-semibold uppercase tracking-wider text-[var(--faserf-text)]">
                {track ? "Now Playing" : "Media Hub"}
              </div>
              <h2 className="mt-0.5 truncate text-xl font-bold tracking-tight text-[var(--faserf-text)] sm:text-2xl">
                {track ? track.title : "Jump back into your music"}
              </h2>
              <p className="truncate text-sm text-[var(--faserf-text-muted)]">
                {track ? track.artist : "Lossless audio, synced lyrics, video & live radio"}
              </p>
            </div>
          </div>
          <div className="flex items-center gap-2.5">
            {track && mp ? (
              <button
                type="button"
                onClick={mp.togglePlayPause}
                aria-label={mp.isPlaying ? "Pause" : "Play"}
                className="grid h-12 w-12 place-items-center rounded-full bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)] shadow-[0_10px_28px_color-mix(in_oklch,var(--faserf-accent)_42%,transparent)] transition hover:brightness-110"
              >
                {mp.isPlaying ? <Pause className="h-5 w-5" fill="currentColor" /> : <Play className="h-5 w-5 translate-x-[1px]" fill="currentColor" />}
              </button>
            ) : null}
            <button
              type="button"
              onClick={() => onNavigate("media")}
              className="inline-flex min-h-[44px] items-center gap-2 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 text-sm font-semibold text-[var(--faserf-text)] backdrop-blur-xl transition hover:bg-[var(--faserf-glass-surface-3)]"
            >
              <span>{track ? "Open Player" : t("home.open_media")}</span>
              <ArrowRight className="h-4 w-4" />
            </button>
          </div>
        </div>
      </section>

      {/* Quick Launch Horizontal Shelf */}
      <HorizontalShelf title={t("home.quick_actions")}>
        {actions.map((a) => (
          <button
            key={a.id}
            type="button"
            onClick={() => onNavigate(a.id)}
            title={a.label}
            className="group flex w-44 shrink-0 flex-col justify-between gap-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-4 text-left backdrop-blur-xl transition hover:-translate-y-0.5 hover:bg-[var(--faserf-glass-surface-2)] sm:w-48"
          >
            <div className={`grid h-12 w-12 place-items-center rounded-2xl bg-gradient-to-br ${a.tint} shadow-[0_8px_20px_rgba(0,0,0,0.25)] transition-transform group-hover:scale-105`}>
              {a.icon}
            </div>
            <div>
              <div className="truncate text-sm font-semibold text-[var(--faserf-text)]">{a.label}</div>
              <div className="truncate text-xs text-[var(--faserf-text-muted)]">{a.subtitle}</div>
            </div>
          </button>
        ))}
      </HorizontalShelf>

      {/* Hermes AI Quick-Ask Compact Bar */}
      <form
        onSubmit={(e) => {
          e.preventDefault();
          onNavigate("hermes");
        }}
        className="flex items-center gap-2.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] py-1.5 pl-4 pr-1.5 backdrop-blur-2xl"
      >
        <Bot className="h-5 w-5 shrink-0 text-[var(--faserf-accent)]" />
        <input
          value={askPrompt}
          onChange={(e) => setAskPrompt(e.target.value)}
          placeholder="Ask Hermes AI or control your smart home…"
          className="min-h-[40px] flex-1 bg-transparent text-sm text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)] focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
        />
        <button
          type="submit"
          className="inline-flex min-h-[40px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)] transition hover:opacity-90"
        >
          <span>Ask</span>
          <ArrowRight className="h-3.5 w-3.5" />
        </button>
      </form>
    </div>
  );
}
