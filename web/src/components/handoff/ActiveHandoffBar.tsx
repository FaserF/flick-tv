import {
  ArrowDownToLine,
  ExternalLink,
  Pause,
  Play,
  SkipBack,
  SkipForward,
  Volume2,
  X,
} from "lucide-react";
import { useI18n } from "../../i18n";
import { formatProtocolLabel, type ActiveHandoffSession } from "../../lib/handoffTypes";

function fmtMs(ms: number): string {
  const sec = Math.max(0, Math.floor(ms / 1000));
  return `${Math.floor(sec / 60)}:${String(sec % 60).padStart(2, "0")}`;
}

export function ActiveHandoffBar({
  session,
  onControl,
  onPullHere,
  onSyncVirtualApp,
  onDisconnect,
}: {
  session: ActiveHandoffSession | null;
  onControl: (
    action: "play" | "pause" | "seek" | "volume" | "previous" | "next" | "stop",
    extra?: { position_ms?: number; volume?: number },
  ) => void;
  onPullHere: (targetId: string) => void;
  onSyncVirtualApp?: (session: ActiveHandoffSession) => void;
  onDisconnect: () => void;
}) {
  const { t } = useI18n();
  if (!session) return null;

  if (session.is_virtual_app) {
    return (
      <div
        role="region"
        aria-label={t("handoff.active_bar_label")}
        className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-sky-400/30 bg-zinc-950/75 px-4 py-3 backdrop-blur-md"
      >
        <div className="flex min-w-0 items-center gap-2.5">
          <ExternalLink className="h-4 w-4 shrink-0 text-sky-400" aria-hidden="true" />
          <div className="min-w-0">
            <div className="truncate text-xs font-semibold text-white">
              {t("handoff.opened_on_target", { target: session.target_name })}
            </div>
            <div className="truncate text-[11px] text-zinc-400">
              {session.payload.title} · {formatProtocolLabel(session.protocol)}
            </div>
          </div>
        </div>
        <div className="flex items-center gap-2">
          {onSyncVirtualApp && (
            <button
              type="button"
              onClick={() => onSyncVirtualApp(session)}
              className="rounded-xl border border-sky-400/30 bg-sky-500/15 px-3 py-1.5 text-xs font-medium text-sky-200 hover:bg-sky-500/25"
            >
              {t("handoff.sync")}
            </button>
          )}
          <button
            type="button"
            onClick={() => onPullHere(session.target_id)}
            className="inline-flex items-center gap-1 rounded-xl border border-white/10 bg-zinc-900 px-3 py-1.5 text-xs text-zinc-200 hover:bg-zinc-800"
          >
            <ArrowDownToLine className="h-3.5 w-3.5" aria-hidden="true" />
            {t("handoff.pull_here")}
          </button>
          <button
            type="button"
            onClick={onDisconnect}
            className="inline-flex items-center gap-1 rounded-xl border border-white/10 bg-zinc-900 px-3 py-1.5 text-xs text-zinc-300 hover:bg-zinc-800"
          >
            <X className="h-3.5 w-3.5" aria-hidden="true" />
            {t("handoff.close")}
          </button>
        </div>
      </div>
    );
  }

  const dur = Math.max(1000, session.duration_ms || 240000);
  return (
    <div
      role="region"
      aria-label={t("handoff.active_bar_label")}
      className="flex flex-col gap-3 rounded-2xl border border-sky-400/30 bg-zinc-950/75 p-4 backdrop-blur-md lg:flex-row lg:items-center lg:justify-between"
    >
      <div className="min-w-0 lg:w-56">
        <div className="truncate text-xs font-semibold text-white">{session.payload.title}</div>
        <div className="truncate text-[11px] text-sky-300">
          {session.target_name} · {formatProtocolLabel(session.protocol)}
        </div>
      </div>

      <div className="flex flex-1 flex-wrap items-center gap-3">
        <div className="flex items-center gap-1.5">
          <button
            type="button"
            aria-label={t("media.previous")}
            onClick={() => onControl("previous")}
            className="flex items-center justify-center rounded-xl border border-white/10 bg-zinc-900/80 p-2 text-zinc-200 hover:bg-zinc-800"
          >
            <SkipBack className="h-4 w-4" aria-hidden="true" />
          </button>
          <button
            type="button"
            aria-label={session.is_playing ? t("media.pause") : t("media.play")}
            onClick={() => onControl(session.is_playing ? "pause" : "play")}
            className="flex items-center justify-center rounded-xl bg-sky-500 p-2 text-zinc-950 hover:bg-sky-400"
          >
            {session.is_playing ? <Pause className="h-4 w-4" aria-hidden="true" /> : <Play className="h-4 w-4" aria-hidden="true" />}
          </button>
          <button
            type="button"
            aria-label={t("media.next")}
            onClick={() => onControl("next")}
            className="flex items-center justify-center rounded-xl border border-white/10 bg-zinc-900/80 p-2 text-zinc-200 hover:bg-zinc-800"
          >
            <SkipForward className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        <div className="flex min-w-[140px] flex-1 items-center gap-2">
          <span className="font-mono text-[10px] text-zinc-400">{fmtMs(session.position_ms)}</span>
          <input
            type="range"
            min={0}
            max={dur}
            value={Math.min(session.position_ms, dur)}
            aria-label={t("media.seek")}
            onChange={(e) => onControl("seek", { position_ms: Number(e.target.value) })}
            className="w-full accent-sky-400"
          />
          <span className="font-mono text-[10px] text-zinc-400">{fmtMs(dur)}</span>
        </div>

        <label className="flex items-center gap-1.5 text-[11px] text-zinc-400">
          <Volume2 className="h-3.5 w-3.5" aria-hidden="true" />
          <input
            type="range"
            min={0}
            max={1}
            step={0.05}
            value={session.volume}
            aria-label={t("media.volume")}
            onChange={(e) => onControl("volume", { volume: Number(e.target.value) })}
            className="w-20 accent-sky-400"
          />
        </label>
      </div>

      <div className="flex items-center gap-2">
        <button
          type="button"
          onClick={() => onPullHere(session.target_id)}
          className="inline-flex items-center gap-1 rounded-xl border border-white/10 bg-zinc-900 px-3 py-1.5 text-xs text-zinc-200 hover:bg-zinc-800"
        >
          <ArrowDownToLine className="h-3.5 w-3.5" aria-hidden="true" />
          {t("handoff.pull_here")}
        </button>
        <button
          type="button"
          aria-label={t("handoff.disconnect")}
          onClick={onDisconnect}
          className="inline-flex items-center justify-center rounded-xl border border-white/10 bg-zinc-900 p-2 text-zinc-300 hover:bg-zinc-800"
        >
          <X className="h-4 w-4" aria-hidden="true" />
        </button>
      </div>
    </div>
  );
}
