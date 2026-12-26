// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useMemo, useRef, useState } from "react";
import { Film, Info, QrCode, SkipForward, Users, X } from "lucide-react";
import { CinemaFileInfoModal, CinemaShowLinkQrModal, ZOOM_PRESETS } from "./CinemaPlayerExtrasModals";
import { getSharedRelayV2Client } from "./CinemaRelayV2Client";
import { HandoffActionButton } from "../handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";
import {
  reportCinemaPlaystate,
  type CinemaItem,
  type CinemaPlaybackInfo,
  type WatchPartyRoom,
} from "../../media/cinemaApi";
import { formatDurationSec } from "../../media/videoTypes";
import { CINEMA_QUALITY_OPTIONS, CinemaTrackControls } from "./CinemaTrackControls";

export interface CinemaPlayerPanelProps {
  item: CinemaItem;
  playback: CinemaPlaybackInfo | null;
  loading: boolean;
  serverId?: string;
  watchParty?: WatchPartyRoom | null;
  onSyncWatchParty?: (patch: { position_ms: number; is_playing: boolean; playback_rate?: number }) => void;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
  onClose: () => void;
}

interface RuntimeHls {
  loadSource(url: string): void;
  attachMedia(el: HTMLMediaElement): void;
  destroy(): void;
}
interface RuntimeHlsCtor {
  isSupported(): boolean;
  new (): RuntimeHls;
}

function ticksToSec(ticks?: number): number {
  return ticks && ticks > 0 ? Math.floor(ticks / 10_000_000) : 0;
}

export function CinemaPlayerPanel({
  item,
  playback,
  loading,
  serverId = "",
  watchParty,
  onSyncWatchParty,
  onHandoff,
  onClose,
}: CinemaPlayerPanelProps) {
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const lastReportRef = useRef(0);
  const [currentSec, setCurrentSec] = useState(ticksToSec(item.position_ticks));
  const [durationSec, setDurationSec] = useState(ticksToSec(item.runtime_ticks));
  const [quality, setQuality] = useState<string>("direct");
  const [audioIdx, setAudioIdx] = useState<string>("");
  const [subIdx, setSubIdx] = useState<string>("off");
  const [hoverTime, setHoverTime] = useState<{ sec: number; pct: number } | null>(null);
  const [zoomPercent, setZoomPercent] = useState<number>(100);
  const [showFileInfo, setShowFileInfo] = useState(false);
  const [showLinkQr, setShowLinkQr] = useState(false);

  useEffect(() => {
    const relay = getSharedRelayV2Client();
    return relay.subscribe((msg) => {
      if (msg.type !== "message" || msg.fromPeerId === relay.peerId) return;
      const payload = msg.payload as Record<string, unknown> | undefined;
      if (!payload || payload.kind !== "playback") return;
      const el = videoRef.current;
      if (!el) return;
      const targetSec = Number(payload.positionMs ?? 0) / 1000;
      if (Number.isFinite(targetSec) && Math.abs(el.currentTime - targetSec) > 1.5) el.currentTime = targetSec;
      if (payload.action === "play") void el.play().catch(() => undefined);
      else if (payload.action === "pause") el.pause();
    });
  }, []);

  const audioStreams = playback?.audio_streams ?? [];
  const subtitleStreams = playback?.subtitle_streams ?? [];
  const chapters = useMemo(
    () =>
      (item.chapters ?? []).map((c, idx) => ({
        title: c.Name || c.name || `Chapter ${idx + 1}`,
        startSec: typeof c.start_sec === "number" ? c.start_sec : ticksToSec(c.StartPositionTicks),
      })),
    [item.chapters],
  );

  const skipSegment = useMemo(() => {
    for (let i = 0; i < chapters.length; i += 1) {
      const ch = chapters[i];
      const next = chapters[i + 1];
      const endSec = next ? next.startSec : durationSec;
      const lower = ch.title.toLowerCase();
      if (currentSec >= ch.startSec && currentSec < endSec - 1) {
        if (lower.includes("intro") || lower.includes("opening") || lower.includes("recap")) {
          return { label: "Skip Intro", targetSec: endSec };
        }
        if (lower.includes("credit") || lower.includes("outro")) {
          return { label: "Skip Credits", targetSec: endSec };
        }
      }
    }
    return null;
  }, [chapters, currentSec, durationSec]);

  useEffect(() => {
    const defAudio = audioStreams.find((s) => s.IsDefault) ?? audioStreams[0];
    setAudioIdx(defAudio ? String(defAudio.Index ?? defAudio.index ?? 0) : "");
    setSubIdx("off");
  }, [item.id, audioStreams]);

  const resolvedUrl = useMemo(() => {
    const rawDirect = playback?.direct_stream_url || item.stream_url || "";
    const rawHls = playback?.hls_url || item.hls_url || "";
    const chosenQuality = CINEMA_QUALITY_OPTIONS.find((q) => q.id === quality);
    const params = new URLSearchParams();
    if (audioIdx) params.set("AudioStreamIndex", audioIdx);
    if (chosenQuality && chosenQuality.maxHeight > 0) params.set("MaxHeight", String(chosenQuality.maxHeight));
    const suffix = params.toString();

    const base = quality === "direct" && rawDirect ? rawDirect : rawHls || rawDirect;
    if (!base) return "";
    if (!suffix) return base;
    return `${base}${base.includes("?") ? "&" : "?"}${suffix}`;
  }, [playback, item, quality, audioIdx]);

  useEffect(() => {
    const el = videoRef.current;
    if (!el || !resolvedUrl) return;
    const isHls = resolvedUrl.includes(".m3u8");
    const nativeHls = Boolean(el.canPlayType("application/vnd.apple.mpegurl"));
    const HlsCtor = (window as unknown as { Hls?: RuntimeHlsCtor }).Hls;
    if (isHls && !nativeHls && HlsCtor?.isSupported()) {
      const hls = new HlsCtor();
      hls.loadSource(resolvedUrl);
      hls.attachMedia(el);
      return () => hls.destroy();
    }
    el.src = resolvedUrl;
    return undefined;
  }, [resolvedUrl]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement | null)?.tagName?.toLowerCase();
      if (tag === "input" || tag === "textarea" || tag === "select") return;
      const el = videoRef.current;
      if (!el) return;
      if (e.key === " ") {
        e.preventDefault();
        if (el.paused) void el.play().catch(() => undefined);
        else el.pause();
      } else if (e.key === "f" || e.key === "F") {
        void el.requestFullscreen?.().catch(() => undefined);
      } else if (e.key === "m" || e.key === "M") {
        el.muted = !el.muted;
      } else if (e.key === "ArrowLeft") {
        e.preventDefault();
        seekTo(el.currentTime - 10);
      } else if (e.key === "ArrowRight") {
        e.preventDefault();
        seekTo(el.currentTime + 10);
      } else if ((e.key === "c" || e.key === "C") && subtitleStreams.length > 0) {
        const ids = ["off", ...subtitleStreams.map((s, i) => String(s.Index ?? s.index ?? i))];
        setSubIdx((prev) => ids[(ids.indexOf(prev) + 1) % ids.length]);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [subtitleStreams, watchParty, onSyncWatchParty]);

  const seekTo = (sec: number) => {
    const clamped = Math.max(0, sec);
    const el = videoRef.current;
    if (el) el.currentTime = clamped;
    setCurrentSec(clamped);
    if (watchParty && onSyncWatchParty) {
      onSyncWatchParty({ position_ms: Math.round(clamped * 1000), is_playing: Boolean(el && !el.paused) });
    }
  };

  const emitPlaystate = (action: "start" | "progress" | "stop", paused = false) => {
    void reportCinemaPlaystate(
      {
        item_id: item.id,
        action,
        position_ticks: Math.round(currentSec * 10_000_000),
        is_paused: paused,
        play_session_id: playback?.play_session_id ?? "",
      },
      serverId,
    ).catch(() => undefined);
  };

  const handleTimeUpdate = () => {
    const el = videoRef.current;
    if (!el) return;
    setCurrentSec(el.currentTime);
    if (Number.isFinite(el.duration) && el.duration > 0) setDurationSec(el.duration);
    const now = Date.now();
    if (now - lastReportRef.current > 15_000) {
      lastReportRef.current = now;
      emitPlaystate("progress", el.paused);
    }
  };

  const activeSubtitle = subtitleStreams.find((s) => String(s.Index ?? s.index ?? "") === subIdx);

  return (
    <section
      aria-label={`Cinema player for ${item.title}`}
      className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-4 backdrop-blur-xl"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="min-w-0">
          <div className="flex items-center gap-2">
            <Film className="h-4 w-4 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />
            <h3 className="truncate text-base font-semibold text-[var(--faserf-text)]">{item.title}</h3>
            {item.production_year && (
              <span className="rounded-full bg-[var(--faserf-glass-surface-2)] px-2 py-0.5 text-[11px] text-[var(--faserf-text-muted)]">
                {item.production_year}
              </span>
            )}
          </div>
          {item.series_name && (
            <p className="text-xs text-[var(--faserf-text-muted)]">
              {item.series_name}
              {item.season_number != null ? ` · S${item.season_number}` : ""}
              {item.episode_number != null ? `E${item.episode_number}` : ""}
            </p>
          )}
        </div>
        <div className="flex items-center gap-1.5">
          {durationSec > currentSec && (
            <span className="hidden rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-2.5 py-1 font-mono text-[11px] text-[var(--faserf-text-muted)] sm:inline-flex">
              Ends{" "}
              {new Date(Date.now() + (durationSec - currentSec) * 1000).toLocaleTimeString([], {
                hour: "2-digit",
                minute: "2-digit",
              })}
            </span>
          )}
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: "cinema_video",
              title: item.title,
              subtitle: item.series_name || undefined,
              item_id: item.id,
              stream_url: resolvedUrl || undefined,
              position_ms: Math.round(currentSec * 1000),
              duration_ms: Math.round(durationSec * 1000),
              virtual_app_id: "cinema",
              virtual_app_route: "media",
            }}
          />
          <button
            type="button"
            onClick={() => setShowFileInfo(true)}
            aria-label="File info"
            className="grid min-h-[38px] min-w-[38px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <Info className="h-4 w-4" aria-hidden="true" />
          </button>
          <button
            type="button"
            onClick={() => setShowLinkQr(true)}
            aria-label="Show link QR"
            className="grid min-h-[38px] min-w-[38px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <QrCode className="h-4 w-4" aria-hidden="true" />
          </button>
          <button
            type="button"
            onClick={() => {
              emitPlaystate("stop", true);
              onClose();
            }}
            aria-label="Close cinema player"
            className="grid min-h-[38px] min-w-[38px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
      </div>

      {watchParty && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-[var(--faserf-accent)]/35 bg-[color-mix(in_oklch,var(--faserf-accent)_12%,transparent)] px-3.5 py-2 text-xs">
          <div className="flex items-center gap-2 text-[var(--faserf-text)]">
            <Users className="h-3.5 w-3.5 text-[var(--faserf-accent)]" aria-hidden="true" />
            <span className="font-semibold">Watch Party {watchParty.code}</span>
            <span className="text-[var(--faserf-text-muted)]">
              · {watchParty.peer_count}/{watchParty.max_peers} peers
            </span>
          </div>
          {onSyncWatchParty && (
            <button
              type="button"
              onClick={() =>
                onSyncWatchParty({
                  position_ms: Math.round(currentSec * 1000),
                  is_playing: Boolean(videoRef.current && !videoRef.current.paused),
                  playback_rate: videoRef.current?.playbackRate ?? 1,
                })
              }
              className="rounded-full bg-[var(--faserf-accent)] px-3 py-1 font-semibold text-on-accent hover:brightness-110"
            >
              Sync Room
            </button>
          )}
        </div>
      )}

      <div className="relative aspect-video w-full overflow-hidden rounded-2xl bg-[var(--faserf-bg)]">
        {loading ? (
          <div className="flex h-full items-center justify-center text-xs text-[var(--faserf-text-muted)]">
            Loading cinema stream…
          </div>
        ) : resolvedUrl ? (
          <video
            ref={videoRef}
            poster={item.backdrop_url || item.image_url}
            controls
            playsInline
            onPlay={() => {
              emitPlaystate("start", false);
              getSharedRelayV2Client().broadcastPlayback("play", currentSec * 1000);
              if (watchParty && onSyncWatchParty) {
                onSyncWatchParty({ position_ms: Math.round(currentSec * 1000), is_playing: true });
              }
            }}
            onPause={() => {
              emitPlaystate("progress", true);
              getSharedRelayV2Client().broadcastPlayback("pause", currentSec * 1000);
              if (watchParty && onSyncWatchParty) {
                onSyncWatchParty({ position_ms: Math.round(currentSec * 1000), is_playing: false });
              }
            }}
            onSeeked={() => {
              const el = videoRef.current;
              if (el) getSharedRelayV2Client().broadcastPlayback("seek", el.currentTime * 1000);
            }}
            style={{ transform: zoomPercent === 100 ? undefined : `scale(${zoomPercent / 100})` }}
            onLoadedMetadata={() => {
              const el = videoRef.current;
              const startSec = ticksToSec(item.position_ticks);
              if (el && Number.isFinite(el.duration)) setDurationSec(el.duration);
              if (el && startSec > 2) el.currentTime = startSec;
            }}
            onTimeUpdate={handleTimeUpdate}
            className="h-full w-full object-contain"
          >
            {activeSubtitle?.DeliveryUrl && (
              <track
                kind="subtitles"
                src={activeSubtitle.DeliveryUrl}
                srcLang={activeSubtitle.Language || "en"}
                label={activeSubtitle.DisplayTitle || activeSubtitle.Title || activeSubtitle.Language || "Subtitles"}
                default
              />
            )}
          </video>
        ) : (
          <div className="flex h-full items-center justify-center text-xs text-[var(--faserf-text-muted)]">
            No playable stream URL returned by Cinema server.
          </div>
        )}

        {skipSegment && (
          <button
            type="button"
            onClick={() => seekTo(skipSegment.targetSec)}
            className="absolute bottom-14 right-4 inline-flex items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 py-2 text-xs font-semibold text-on-accent shadow-lg transition hover:brightness-110"
          >
            <SkipForward className="h-3.5 w-3.5" aria-hidden="true" />
            {skipSegment.label}
          </button>
        )}
      </div>

      {/* Trickplay Hover Scrub Timeline with Chapter Markers */}
      {durationSec > 0 && (
        <div className="relative pt-1">
          {hoverTime && (
            <div
              className="pointer-events-none absolute -top-14 z-10 -translate-x-1/2 overflow-hidden rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] p-1 shadow-lg"
              style={{ left: `${Math.min(92, Math.max(8, hoverTime.pct))}%` }}
            >
              {item.backdrop_url && (
                <img src={item.backdrop_url} alt="" className="h-8 w-16 rounded object-cover opacity-85" />
              )}
              <div className="text-center font-mono text-[10px] text-[var(--faserf-text)]">
                {formatDurationSec(hoverTime.sec)}
              </div>
            </div>
          )}
          <div
            role="slider"
            aria-label="Cinema scrub timeline"
            aria-valuemin={0}
            aria-valuemax={Math.round(durationSec)}
            aria-valuenow={Math.round(currentSec)}
            tabIndex={0}
            onMouseMove={(e) => {
              const rect = e.currentTarget.getBoundingClientRect();
              const pct = Math.min(100, Math.max(0, ((e.clientX - rect.left) / rect.width) * 100));
              setHoverTime({ pct, sec: (pct / 100) * durationSec });
            }}
            onMouseLeave={() => setHoverTime(null)}
            onClick={(e) => {
              const rect = e.currentTarget.getBoundingClientRect();
              const frac = Math.min(1, Math.max(0, (e.clientX - rect.left) / rect.width));
              seekTo(frac * durationSec);
            }}
            className="relative h-2.5 cursor-pointer overflow-hidden rounded-full bg-[var(--faserf-glass-surface-2)]"
          >
            <div
              className="h-full bg-[var(--faserf-accent)]"
              style={{ width: `${Math.min(100, (currentSec / durationSec) * 100)}%` }}
            />
            {chapters.map((ch, idx) => (
              <span
                key={`${ch.startSec}-${idx}`}
                title={`${ch.title} (${formatDurationSec(ch.startSec)})`}
                className="pointer-events-none absolute top-0 h-full w-0.5 bg-[var(--faserf-text)]/60"
                style={{ left: `${Math.min(99, (ch.startSec / durationSec) * 100)}%` }}
              />
            ))}
          </div>
          <div className="mt-1 flex justify-between font-mono text-[10px] text-[var(--faserf-text-muted)]">
            <span>{formatDurationSec(currentSec)}</span>
            <span>{formatDurationSec(durationSec)}</span>
          </div>
        </div>
      )}

      {/* Track, Subtitle, Quality & Window Controls */}
      <CinemaTrackControls
        quality={quality}
        audioIdx={audioIdx}
        subIdx={subIdx}
        audioStreams={audioStreams}
        subtitleStreams={subtitleStreams}
        chapters={chapters}
        onQualityChange={setQuality}
        onAudioChange={setAudioIdx}
        onSubChange={setSubIdx}
        onSeek={seekTo}
        onPiP={() => {
          const el = videoRef.current as (HTMLVideoElement & { requestPictureInPicture?: () => Promise<void> }) | null;
          void el?.requestPictureInPicture?.().catch(() => undefined);
        }}
        onFullscreen={() => void videoRef.current?.requestFullscreen?.().catch(() => undefined)}
      />
      <div className="flex flex-wrap items-center gap-1.5 text-[11px]">
        <span className="text-[var(--faserf-text-muted)]">Zoom:</span>
        {ZOOM_PRESETS.map((z) => (
          <button
            key={z}
            type="button"
            onClick={() => setZoomPercent(z)}
            className={`rounded-full px-2.5 py-0.5 font-semibold ${zoomPercent === z ? "bg-[var(--faserf-accent)] text-on-accent" : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)]"}`}
          >
            {z}%
          </button>
        ))}
      </div>
      {showFileInfo && <CinemaFileInfoModal item={item} playback={playback} zoomPercent={zoomPercent} onClose={() => setShowFileInfo(false)} />}
      {showLinkQr && <CinemaShowLinkQrModal item={item} onClose={() => setShowLinkQr(false)} />}
    </section>
  );
}
