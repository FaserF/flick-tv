import React, { useCallback, useEffect, useState } from "react";
import {
  Cast,
  Disc3,
  Heart,
  LogOut,
  Pause,
  Play,
  Plus,
  Puzzle,
  RefreshCw,
  SkipBack,
  SkipForward,
  Users,
  Volume2,
} from "lucide-react";
import { useI18n } from "../i18n";
import { WebLiveTvEpg } from "./media/WebLiveTvEpg";
import { MediaHubSuiteTabs } from "./media/MediaHubSuiteTabs";
import { HandoffActionButton } from "./handoff/HandoffActionButton";
import { useOptionalMediaPlayer } from "../media/MediaPlayerContext";
import type { MediaSuiteTab } from "../lib/routeResolver";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";
import {
  castToTarget,
  createTogetherRoom,
  fetchCastDevices,
  fetchTogetherRooms,
  joinTogetherRoom,
  reactTogetherRoom,
  sendPlaybackCommand,
  type CastDevice,
  type TogetherRoom,
} from "../lib/ecosystemApi";

function formatMs(ms?: number): string {
  const total = Math.max(0, Math.floor((ms ?? 0) / 1000));
  const m = Math.floor(total / 60);
  const s = total % 60;
  return `${m}:${String(s).padStart(2, "0")}`;
}

export function MediaView({
  activeTab,
  onTabChange,
  onOpenPlugins,
  onHandoff,
}: {
  activeTab?: MediaSuiteTab;
  onTabChange?: (tab: MediaSuiteTab) => void;
  onOpenPlugins?: () => void;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}) {
  const { t } = useI18n();
  const mediaCtx = useOptionalMediaPlayer();
  const [castDevices, setCastDevices] = useState<CastDevice[]>([]);
  const [rooms, setRooms] = useState<TogetherRoom[]>([]);
  const [activeRoom, setActiveRoom] = useState<TogetherRoom | null>(null);
  const [roomName, setRoomName] = useState("");
  const [joinCode, setJoinCode] = useState("");
  const [notice, setNotice] = useState<string | null>(null);

  const loadAll = useCallback(async () => {
    const [castRes, roomsRes] = await Promise.allSettled([
      fetchCastDevices(false),
      fetchTogetherRooms(),
    ]);
    if (castRes.status === "fulfilled") setCastDevices(castRes.value);
    if (roomsRes.status === "fulfilled") setRooms(roomsRes.value);
  }, []);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const runTransport = async (
    action: "play" | "pause" | "previous" | "next" | "seek" | "volume",
    extra?: { position_ms?: number; volume?: number },
  ) => {
    if (mediaCtx) {
      if (action === "play" && !mediaCtx.isPlaying) mediaCtx.togglePlayPause();
      else if (action === "pause" && mediaCtx.isPlaying) mediaCtx.togglePlayPause();
      else if (action === "previous") mediaCtx.prevTrack();
      else if (action === "next") mediaCtx.nextTrack();
      else if (action === "seek" && extra?.position_ms !== undefined) mediaCtx.seekTo(extra.position_ms / 1000);
      else if (action === "volume" && extra?.volume !== undefined) mediaCtx.setVolume(extra.volume);
    }
    try {
      await sendPlaybackCommand({ action, ...extra });
    } catch {
      if (!mediaCtx) setNotice(t("common.error"));
    }
  };

  const trackTitle = mediaCtx?.currentTrack?.title;
  const trackArtist = mediaCtx?.currentTrack?.artist;

  const handleCast = async (dev: CastDevice) => {
    try {
      await castToTarget(dev, trackTitle || t("app.title"));
      setNotice(t("media.cast_sent", { name: dev.name }));
    } catch {
      setNotice(t("common.error"));
    }
  };

  const handleCreateRoom = async (e: React.FormEvent) => {
    e.preventDefault();
    const label = roomName.trim() || "Listening Room";
    try {
      const room = await createTogetherRoom(label);
      if (room) {
        setActiveRoom(room);
        setRooms((prev) => [room, ...prev.filter((r) => r.room_id !== room.room_id)]);
        setRoomName("");
      }
    } catch {
      setNotice(t("common.error"));
    }
  };

  const handleJoinRoom = async (code: string) => {
    if (!code.trim()) return;
    try {
      const room = await joinTogetherRoom(code);
      if (room) {
        setActiveRoom(room);
        setJoinCode("");
        setRooms((prev) => [room, ...prev.filter((r) => r.room_id !== room.room_id)]);
      }
    } catch {
      setNotice(t("common.error"));
    }
  };

  const isPlaying = Boolean(mediaCtx?.isPlaying);
  const posMs = Math.round((mediaCtx?.positionSec ?? 0) * 1000);
  const durMs = Math.max(1000, Math.round((mediaCtx?.durationSec ?? 240) * 1000));
  const vol = Number(mediaCtx?.volume ?? 0.7);

  return (
    <div className="space-y-8">
      <header className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-3xl font-bold tracking-tight text-[var(--faserf-text)] sm:text-4xl">
            {t("media.title")}
          </h1>
          <p className="mt-0.5 text-sm text-[var(--faserf-text-muted)]">{t("media.subtitle")}</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {notice && <span className="text-xs font-medium text-[var(--faserf-accent)]">{notice}</span>}
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: "music_audio",
              title: trackTitle || t("media.title"),
              subtitle: trackArtist || undefined,
              position_ms: posMs,
              duration_ms: durMs,
              is_playing: isPlaying,
              volume: vol,
              virtual_app_id: "media",
              virtual_app_route: "media",
            }}
          />
          {onOpenPlugins && (
            <button
              type="button"
              onClick={onOpenPlugins}
              className="inline-flex min-h-[40px] items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 text-xs font-semibold text-[var(--faserf-text)] backdrop-blur-xl transition hover:bg-[var(--faserf-glass-surface-3)]"
            >
              <Puzzle className="h-3.5 w-3.5 text-[var(--faserf-accent)]" aria-hidden="true" />
              <span>{t("media.open_plugins_sync")}</span>
            </button>
          )}
          <button
            type="button"
            onClick={() => void loadAll()}
            aria-label={t("media.cast_refresh")}
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] backdrop-blur-xl transition hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </div>
      </header>

      <MediaHubSuiteTabs activeTab={activeTab} onTabChange={onTabChange} onHandoff={onHandoff} />

      <div className="space-y-4 border-t border-[var(--faserf-glass-border)] pt-6">
        <section className="space-y-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
          <div className="flex items-center justify-between gap-3">
            <div className="flex min-w-0 items-center gap-3.5">
              <div className="grid h-12 w-12 shrink-0 place-items-center rounded-2xl bg-[color-mix(in_oklch,var(--faserf-accent)_18%,transparent)] text-[var(--faserf-accent)]">
                <Disc3 className={`h-6 w-6 ${isPlaying ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
              </div>
              <div className="min-w-0">
                <div className="truncate text-sm font-semibold text-[var(--faserf-text)]">{trackTitle || t("media.idle_track")}</div>
                <div className="truncate text-xs text-[var(--faserf-text-muted)]">
                  {trackArtist || (!mediaCtx ? t("media.empty") : t("media.unknown_artist"))}
                </div>
              </div>
            </div>
            <span className="rounded-full bg-[var(--faserf-glass-surface-2)] px-3 py-1 text-[11px] font-medium text-[var(--faserf-text-muted)]">
              {isPlaying ? t("media.playing") : t("media.paused")}
            </span>
          </div>

          <div className="space-y-1">
            <input
              type="range"
              min={0}
              max={durMs}
              value={Math.min(posMs, durMs)}
              aria-label={t("media.seek")}
              onChange={(e) => void runTransport("seek", { position_ms: Number(e.target.value) })}
              className="h-1.5 w-full cursor-pointer accent-[var(--faserf-accent)]"
            />
            <div className="faserf-num flex justify-between font-mono text-[11px] text-[var(--faserf-text-subtle)]">
              <span>{formatMs(posMs)}</span>
              <span>{formatMs(durMs)}</span>
            </div>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-4">
            <div className="flex items-center gap-2">
              <button type="button" onClick={() => void runTransport("previous")} aria-label={t("media.previous")} className="grid min-h-[42px] min-w-[42px] place-items-center rounded-full bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] transition hover:bg-[var(--faserf-glass-surface-3)]">
                <SkipBack className="h-4 w-4" aria-hidden="true" />
              </button>
              <button type="button" onClick={() => void runTransport(isPlaying ? "pause" : "play")} aria-label={isPlaying ? t("media.pause") : t("media.play")} className="grid min-h-[44px] min-w-[44px] place-items-center rounded-full bg-[var(--faserf-accent)] text-on-accent shadow-md transition hover:brightness-110">
                {isPlaying ? <Pause className="h-4 w-4" aria-hidden="true" /> : <Play className="h-4 w-4 translate-x-[1px]" aria-hidden="true" />}
              </button>
              <button type="button" onClick={() => void runTransport("next")} aria-label={t("media.next")} className="grid min-h-[42px] min-w-[42px] place-items-center rounded-full bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] transition hover:bg-[var(--faserf-glass-surface-3)]">
                <SkipForward className="h-4 w-4" aria-hidden="true" />
              </button>
            </div>
            <label className="flex items-center gap-2 text-xs text-[var(--faserf-text-muted)]">
              <Volume2 className="h-4 w-4" aria-hidden="true" />
              <input
                type="range"
                min={0}
                max={1}
                step={0.05}
                value={vol}
                aria-label={t("media.volume")}
                onChange={(e) => void runTransport("volume", { volume: Number(e.target.value) })}
                className="w-28 accent-[var(--faserf-accent)]"
              />
            </label>
          </div>
        </section>

        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
          <section className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
            <div className="flex items-center justify-between">
              <h2 className="flex items-center gap-2 text-sm font-semibold text-[var(--faserf-text)]">
                <Cast className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
                {t("media.cast")}
              </h2>
              <button
                type="button"
                onClick={() => void fetchCastDevices(true).then(setCastDevices).catch(() => setCastDevices([]))}
                aria-label={t("media.cast_refresh")}
                className="rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 py-1 text-[11px] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
              >
                {t("media.cast_refresh")}
              </button>
            </div>
            {castDevices.length === 0 ? (
              <p className="rounded-2xl border border-dashed border-[var(--faserf-glass-border)] p-4 text-xs text-[var(--faserf-text-muted)]">
                {t("media.cast_empty")}
              </p>
            ) : (
              <ul className="space-y-2">
                {castDevices.map((d) => (
                  <li key={d.id} className="flex items-center justify-between gap-2 rounded-2xl bg-[var(--faserf-glass-surface-2)] px-3.5 py-2.5">
                    <div className="min-w-0">
                      <div className="truncate text-xs font-semibold text-[var(--faserf-text)]">{d.name}</div>
                      <div className="text-[11px] text-[var(--faserf-text-subtle)]">
                        {d.kind === "home_assistant" ? t("media.cast_kind_ha") : t("media.cast_kind_chromecast")}
                      </div>
                    </div>
                    <button
                      type="button"
                      onClick={() => void handleCast(d)}
                      className="shrink-0 rounded-full bg-[var(--faserf-accent)] px-3.5 py-1.5 text-xs font-semibold text-on-accent transition hover:brightness-110"
                    >
                      {t("media.cast_send")}
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </section>

          <section className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
            <h2 className="flex items-center gap-2 text-sm font-semibold text-[var(--faserf-text)]">
              <Users className="h-4 w-4 text-info" aria-hidden="true" />
              {t("media.together")}
            </h2>

            {activeRoom && (
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-info/30 bg-info-soft px-3.5 py-2.5 text-xs">
                <div>
                  <div className="font-semibold text-info">{activeRoom.name} ({activeRoom.room_id})</div>
                  <div className="text-[11px] text-info">{t("media.room_participants", { count: activeRoom.participant_count ?? 1 })}</div>
                </div>
                <div className="flex gap-1.5">
                  <button type="button" onClick={() => void reactTogetherRoom(activeRoom.room_id, "❤️").catch(() => {})} aria-label={t("media.room_react")} className="inline-flex items-center gap-1 rounded-full bg-info-soft px-2.5 py-1 text-info hover:bg-info/35">
                    <Heart className="h-3.5 w-3.5" aria-hidden="true" />
                  </button>
                  <button type="button" onClick={() => setActiveRoom(null)} className="inline-flex items-center gap-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-2.5 py-1 text-[var(--faserf-text)]">
                    <LogOut className="h-3.5 w-3.5" aria-hidden="true" />
                    {t("media.room_leave")}
                  </button>
                </div>
              </div>
            )}

            <form onSubmit={(e) => void handleCreateRoom(e)} className="flex gap-2">
              <input
                value={roomName}
                onChange={(e) => setRoomName(e.target.value)}
                placeholder={t("media.room_name_placeholder")}
                className="flex-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)]/70 px-4 py-2 text-xs text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)]"
              />
              <button type="submit" className="inline-flex items-center gap-1 rounded-full bg-info px-4 py-2 text-xs font-semibold text-on-info transition hover:bg-info/90">
                <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                {t("media.room_create")}
              </button>
            </form>

            <div className="flex gap-2">
              <input
                value={joinCode}
                onChange={(e) => setJoinCode(e.target.value)}
                placeholder={t("media.room_code_placeholder")}
                className="flex-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)]/70 px-4 py-2 font-mono text-xs uppercase text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)]"
              />
              <button type="button" onClick={() => void handleJoinRoom(joinCode)} className="rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 py-2 text-xs font-medium text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]">
                {t("media.room_join")}
              </button>
            </div>

            {rooms.length === 0 ? (
              <p className="text-xs text-[var(--faserf-text-muted)]">{t("media.room_empty")}</p>
            ) : (
              <ul className="space-y-1.5">
                {rooms.map((r) => (
                  <li key={r.room_id} className="flex items-center justify-between rounded-2xl bg-[var(--faserf-glass-surface-2)] px-3.5 py-2 text-xs">
                    <span className="truncate text-[var(--faserf-text)]">{r.name} · <span className="font-mono text-[var(--faserf-text-subtle)]">{r.room_id}</span></span>
                    <button type="button" onClick={() => void handleJoinRoom(r.room_id)} className="font-semibold text-info hover:text-info">
                      {t("media.room_join")}
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </section>
        </div>

        <WebLiveTvEpg onHandoff={onHandoff} />
      </div>
    </div>
  );
}
