import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from "react";
import {
  buildDefaultAudioLabConfig,
  clampPlaybackSpeed,
  computeSleepFadeMultiplier,
  effectiveAbLoopAction,
  type AudioLabConfig,
} from "./audioLabEngine";
import {
  fetchLyrics,
  fetchSongMeaning,
  fetchTrackInfo,
  fetchUserLikes,
  proxiedStreamUrl,
  resolveAudioStream,
  setTrackLiked,
} from "./mediaHubApi";
import {
  DEFAULT_APPEARANCE_PREFS,
  type DrawerTab,
  type LyricsPayload,
  type MediaAppearancePrefs,
  type MediaTrack,
  type RadioStation,
  type RepeatMode,
  type SongMeaning,
} from "./mediaTypes";
import { buildSignalPathReport, type SignalPathReport } from "./spectralCheck";
import { useArtworkPalette } from "./useArtworkPalette";
import { usePlaybackSocketSync, type SocketPhase } from "./usePlaybackSocketSync";
import type { ArtworkPalette } from "@faserf/ui-core";

const APPEARANCE_KEY = "shl_media_appearance_v1";
const RECENT_SEARCH_KEY = "shl_media_recent_searches_v1";

function readStorage<T>(key: string, fallback: T): T {
  try {
    const raw = window.localStorage.getItem(key);
    return raw ? (JSON.parse(raw) as T) : fallback;
  } catch {
    return fallback;
  }
}

function writeStorage(key: string, value: unknown): void {
  try {
    window.localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // Ignore storage quota/disabled errors
  }
}

export interface MediaPlayerContextValue {
  currentTrack: MediaTrack | null;
  queue: MediaTrack[];
  queueIndex: number;
  isPlaying: boolean;
  isLoading: boolean;
  positionSec: number;
  durationSec: number;
  volume: number;
  muted: boolean;
  shuffle: boolean;
  repeat: RepeatMode;
  likedIds: Set<string>;
  lyrics: LyricsPayload;
  lyricsOffsetMs: number;
  showRomanization: boolean;
  showTranslation: boolean;
  meaning: SongMeaning | null;
  trackInfo: Record<string, unknown> | null;
  signalPath: SignalPathReport;
  audioLab: AudioLabConfig;
  appearance: MediaAppearancePrefs;
  artworkPalette: ArtworkPalette;
  socketPhase: SocketPhase;
  immersiveOpen: boolean;
  drawerOpen: boolean;
  drawerTab: DrawerTab;
  castModalOpen: boolean;
  shortcutsOpen: boolean;
  recentSearches: string[];
  sleepRemainingSec: number | null;
  playTrack: (track: MediaTrack, newQueue?: MediaTrack[]) => Promise<void>;
  playRadioStation: (station: RadioStation) => Promise<void>;
  togglePlayPause: () => void;
  nextTrack: () => void;
  prevTrack: () => void;
  seekTo: (sec: number) => void;
  setVolume: (vol: number) => void;
  toggleMute: () => void;
  toggleShuffle: () => void;
  cycleRepeat: () => void;
  toggleLike: (track: MediaTrack) => Promise<void>;
  enqueueTrack: (track: MediaTrack) => void;
  removeQueueItem: (index: number) => void;
  reorderQueue: (fromIdx: number, toIdx: number) => void;
  clearQueue: () => void;
  setAudioLab: React.Dispatch<React.SetStateAction<AudioLabConfig>>;
  setAppearance: (patch: Partial<MediaAppearancePrefs>) => void;
  setLyricsOffsetMs: (ms: number) => void;
  setShowRomanization: (v: boolean) => void;
  setShowTranslation: (v: boolean) => void;
  setImmersiveOpen: (open: boolean) => void;
  openDrawer: (tab: DrawerTab) => void;
  setDrawerOpen: (open: boolean) => void;
  setCastModalOpen: (open: boolean) => void;
  setShortcutsOpen: (open: boolean) => void;
  recordSearch: (q: string) => void;
  clearRecentSearches: () => void;
}

const MediaPlayerContext = createContext<MediaPlayerContextValue | null>(null);

export function MediaPlayerProvider({ children }: { children: React.ReactNode }) {
  const audioRef = useRef<HTMLAudioElement | null>(null);
  const [currentTrack, setCurrentTrack] = useState<MediaTrack | null>(null);
  const [queue, setQueue] = useState<MediaTrack[]>([]);
  const [queueIndex, setQueueIndex] = useState(0);
  const [isPlaying, setIsPlaying] = useState(false);
  const [isLoading, setIsLoading] = useState(false);
  const [positionSec, setPositionSec] = useState(0);
  const [durationSec, setDurationSec] = useState(0);
  const [volume, setVolumeState] = useState(0.85);
  const [muted, setMuted] = useState(false);
  const [shuffle, setShuffle] = useState(false);
  const [repeat, setRepeat] = useState<RepeatMode>("off");
  const [likedIds, setLikedIds] = useState<Set<string>>(() => new Set());
  const [lyrics, setLyrics] = useState<LyricsPayload>({ synced: [] });
  const [lyricsOffsetMs, setLyricsOffsetMs] = useState(0);
  const [showRomanization, setShowRomanization] = useState(true);
  const [showTranslation, setShowTranslation] = useState(true);
  const [meaning, setMeaning] = useState<SongMeaning | null>(null);
  const [trackInfo, setTrackInfo] = useState<Record<string, unknown> | null>(null);
  const [audioLab, setAudioLab] = useState<AudioLabConfig>(() => buildDefaultAudioLabConfig());
  const [appearance, setAppearanceState] = useState<MediaAppearancePrefs>(() => ({
    ...DEFAULT_APPEARANCE_PREFS,
    ...readStorage<Partial<MediaAppearancePrefs>>(APPEARANCE_KEY, {}),
  }));
  const [immersiveOpen, setImmersiveOpen] = useState(false);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [drawerTab, setDrawerTab] = useState<DrawerTab>("queue");
  const [castModalOpen, setCastModalOpen] = useState(false);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);
  const [recentSearches, setRecentSearches] = useState<string[]>(() => readStorage<string[]>(RECENT_SEARCH_KEY, []));
  const [sleepRemainingSec, setSleepRemainingSec] = useState<number | null>(null);

  const { phase: socketPhase } = usePlaybackSocketSync({ enabled: true });
  const artworkPalette = useArtworkPalette(currentTrack?.artwork, appearance.accentHex, appearance.meshEnabled);

  useEffect(() => {
    void fetchUserLikes()
      .then((res) => setLikedIds(new Set((res.items ?? []).map((it) => it.id))))
      .catch(() => undefined);
  }, []);

  useEffect(() => {
    if (audioLab.sleepTimerMinutes && audioLab.sleepTimerMinutes > 0) {
      setSleepRemainingSec(Math.round(audioLab.sleepTimerMinutes * 60));
    } else {
      setSleepRemainingSec(null);
    }
  }, [audioLab.sleepTimerMinutes]);

  useEffect(() => {
    if (sleepRemainingSec === null || !isPlaying) return;
    const id = window.setInterval(() => {
      setSleepRemainingSec((prev) => {
        if (prev === null) return null;
        if (prev <= 1) {
          audioRef.current?.pause();
          setIsPlaying(false);
          setAudioLab((cfg) => ({ ...cfg, sleepTimerMinutes: null }));
          return null;
        }
        return prev - 1;
      });
    }, 1000);
    return () => window.clearInterval(id);
  }, [sleepRemainingSec !== null, isPlaying]);

  useEffect(() => {
    const el = audioRef.current;
    if (!el) return;
    const fade = sleepRemainingSec !== null ? computeSleepFadeMultiplier(sleepRemainingSec, 15) : 1;
    el.volume = muted ? 0 : Math.max(0, Math.min(1, volume * fade));
  }, [volume, muted, sleepRemainingSec]);

  useEffect(() => {
    const el = audioRef.current;
    if (!el) return;
    el.playbackRate = clampPlaybackSpeed(audioLab.speedRate);
  }, [audioLab.speedRate]);

  const loadMetadata = useCallback(async (track: MediaTrack) => {
    if (track.type === "radio") {
      setLyrics({ synced: [] });
      setMeaning(null);
      setTrackInfo({ type: "radio", codec: track.codec ?? "MP3", bitrate_kbps: track.bitrate_kbps ?? 0 });
      return;
    }
    const [lyr, mng, inf] = await Promise.allSettled([
      fetchLyrics(track),
      fetchSongMeaning(track.title, track.artist),
      fetchTrackInfo(track),
    ]);
    if (lyr.status === "fulfilled") {
      setLyrics(lyr.value);
      setLyricsOffsetMs(lyr.value.offsetMs ?? 0);
    }
    if (mng.status === "fulfilled") setMeaning(mng.value);
    if (inf.status === "fulfilled") setTrackInfo(inf.value.metadata ?? null);
  }, []);

  const playTrack = useCallback(
    async (track: MediaTrack, newQueue?: MediaTrack[]) => {
      setCurrentTrack(track);
      if (newQueue && newQueue.length > 0) {
        setQueue(newQueue);
        const idx = newQueue.findIndex((t) => t.id === track.id);
        setQueueIndex(idx >= 0 ? idx : 0);
      } else {
        setQueue((prev) => {
          const existing = prev.findIndex((t) => t.id === track.id);
          if (existing >= 0) {
            setQueueIndex(existing);
            return prev;
          }
          setQueueIndex(prev.length);
          return [...prev, track];
        });
      }
      setIsLoading(true);
      void loadMetadata(track);
      try {
        let streamUrl = track.stream_url ? proxiedStreamUrl(track.stream_url) : "";
        if (!streamUrl) {
          const resolved = await resolveAudioStream(track);
          const rawUrl = resolved.source?.result?.url ?? "";
          streamUrl = proxiedStreamUrl(rawUrl);
        }
        const el = audioRef.current;
        if (el && streamUrl) {
          el.src = streamUrl;
          el.crossOrigin = "anonymous";
          await el.play().catch(() => undefined);
          setIsPlaying(!el.paused);
        } else {
          setIsPlaying(false);
        }
      } catch {
        setIsPlaying(false);
      } finally {
        setIsLoading(false);
      }
    },
    [loadMetadata],
  );

  const playRadioStation = useCallback(
    async (station: RadioStation) => {
      const track: MediaTrack = {
        id: `radio:${station.stationuuid}`,
        title: station.name,
        artist: station.country || "Live Radio",
        artwork: station.favicon,
        provider: "radio_browser",
        type: "radio",
        stream_url: station.stream_url,
        codec: station.codec ?? "MP3",
        bitrate_kbps: station.bitrate ?? 0,
      };
      await playTrack(track, [track]);
    },
    [playTrack],
  );

  const togglePlayPause = useCallback(() => {
    const el = audioRef.current;
    if (!el || !currentTrack) return;
    if (el.paused) {
      void el.play().then(() => setIsPlaying(true)).catch(() => setIsPlaying(false));
    } else {
      el.pause();
      setIsPlaying(false);
    }
  }, [currentTrack]);

  const nextTrack = useCallback(() => {
    if (queue.length === 0) return;
    if (repeat === "one") {
      if (audioRef.current) {
        audioRef.current.currentTime = 0;
        void audioRef.current.play().catch(() => undefined);
      }
      return;
    }
    const nextIdx = shuffle
      ? Math.floor(Math.random() * queue.length)
      : (queueIndex + 1) % queue.length;
    if (!shuffle && nextIdx === 0 && repeat === "off" && queueIndex === queue.length - 1) {
      setIsPlaying(false);
      return;
    }
    setQueueIndex(nextIdx);
    const next = queue[nextIdx];
    if (next) void playTrack(next);
  }, [queue, queueIndex, repeat, shuffle, playTrack]);

  const prevTrack = useCallback(() => {
    if (audioRef.current && audioRef.current.currentTime > 4) {
      audioRef.current.currentTime = 0;
      setPositionSec(0);
      return;
    }
    if (queue.length === 0) return;
    const prevIdx = (queueIndex - 1 + queue.length) % queue.length;
    setQueueIndex(prevIdx);
    const prev = queue[prevIdx];
    if (prev) void playTrack(prev);
  }, [queue, queueIndex, playTrack]);

  const seekTo = useCallback((sec: number) => {
    const el = audioRef.current;
    const clamped = Math.max(0, sec);
    if (el && Number.isFinite(el.duration)) el.currentTime = Math.min(el.duration, clamped);
    setPositionSec(clamped);
  }, []);

  const setVolume = useCallback((vol: number) => {
    const next = Math.max(0, Math.min(1, vol));
    setVolumeState(next);
    if (next > 0) setMuted(false);
  }, []);

  const toggleMute = useCallback(() => setMuted((m) => !m), []);
  const toggleShuffle = useCallback(() => setShuffle((s) => !s), []);
  const cycleRepeat = useCallback(() => setRepeat((r) => (r === "off" ? "all" : r === "all" ? "one" : "off")), []);

  const toggleLike = useCallback(async (track: MediaTrack) => {
    const willLike = !likedIds.has(track.id);
    setLikedIds((prev) => {
      const next = new Set(prev);
      if (willLike) next.add(track.id);
      else next.delete(track.id);
      return next;
    });
    await setTrackLiked(track, willLike).catch(() => undefined);
  }, [likedIds]);

  const enqueueTrack = useCallback((track: MediaTrack) => {
    setQueue((prev) => (prev.some((t) => t.id === track.id) ? prev : [...prev, track]));
  }, []);

  const removeQueueItem = useCallback((index: number) => {
    setQueue((prev) => prev.filter((_, i) => i !== index));
  }, []);

  const reorderQueue = useCallback((fromIdx: number, toIdx: number) => {
    setQueue((prev) => {
      if (fromIdx < 0 || toIdx < 0 || fromIdx >= prev.length || toIdx >= prev.length) return prev;
      const copy = [...prev];
      const [moved] = copy.splice(fromIdx, 1);
      if (moved) copy.splice(toIdx, 0, moved);
      return copy;
    });
  }, []);

  const clearQueue = useCallback(() => {
    setQueue(currentTrack ? [currentTrack] : []);
    setQueueIndex(0);
  }, [currentTrack]);

  const setAppearance = useCallback((patch: Partial<MediaAppearancePrefs>) => {
    setAppearanceState((prev) => {
      const next = { ...prev, ...patch };
      writeStorage(APPEARANCE_KEY, next);
      return next;
    });
  }, []);

  const openDrawer = useCallback((tab: DrawerTab) => {
    setDrawerTab(tab);
    setDrawerOpen(true);
  }, []);

  const recordSearch = useCallback((q: string) => {
    const clean = q.trim();
    if (!clean) return;
    setRecentSearches((prev) => {
      const next = [clean, ...prev.filter((item) => item.toLowerCase() !== clean.toLowerCase())].slice(0, 12);
      writeStorage(RECENT_SEARCH_KEY, next);
      return next;
    });
  }, []);

  const clearRecentSearches = useCallback(() => {
    setRecentSearches([]);
    writeStorage(RECENT_SEARCH_KEY, []);
  }, []);

  useEffect(() => {
    if (typeof navigator === "undefined" || !("mediaSession" in navigator) || !currentTrack) return;
    navigator.mediaSession.metadata = new MediaMetadata({
      title: currentTrack.title,
      artist: currentTrack.artist,
      album: currentTrack.album ?? "Media Hub",
      artwork: currentTrack.artwork ? [{ src: currentTrack.artwork, sizes: "512x512", type: "image/jpeg" }] : [],
    });
    navigator.mediaSession.setActionHandler("play", togglePlayPause);
    navigator.mediaSession.setActionHandler("pause", togglePlayPause);
    navigator.mediaSession.setActionHandler("nexttrack", nextTrack);
    navigator.mediaSession.setActionHandler("previoustrack", prevTrack);
  }, [currentTrack, togglePlayPause, nextTrack, prevTrack]);

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement | null)?.tagName?.toLowerCase();
      if (tag === "input" || tag === "textarea" || tag === "select") return;
      if (e.key === " ") { e.preventDefault(); togglePlayPause(); }
      else if (e.key === "j" || e.key === "J") seekTo(positionSec - 10);
      else if (e.key === "l" || e.key === "L") seekTo(positionSec + 10);
      else if (e.key === "n" || e.key === "N") nextTrack();
      else if (e.key === "p" || e.key === "P") prevTrack();
      else if (e.key === "m" || e.key === "M") toggleMute();
      else if (e.key === "f" || e.key === "F") setImmersiveOpen((v) => !v);
      else if (e.key === "?") setShortcutsOpen((v) => !v);
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [togglePlayPause, seekTo, positionSec, nextTrack, prevTrack, toggleMute]);

  const signalPath = useMemo(
    () =>
      buildSignalPathReport({
        codec: currentTrack?.codec ?? "flac",
        sampleRateHz: currentTrack?.sample_rate_hz ?? 44_100,
        bitrateKbps: currentTrack?.bitrate_kbps ?? 0,
      }),
    [currentTrack],
  );

  const value: MediaPlayerContextValue = {
    currentTrack, queue, queueIndex, isPlaying, isLoading, positionSec, durationSec,
    volume, muted, shuffle, repeat, likedIds, lyrics, lyricsOffsetMs,
    showRomanization, showTranslation, meaning, trackInfo, signalPath,
    audioLab, appearance, artworkPalette, socketPhase, immersiveOpen, drawerOpen, drawerTab,
    castModalOpen, shortcutsOpen, recentSearches, sleepRemainingSec,
    playTrack, playRadioStation, togglePlayPause, nextTrack, prevTrack, seekTo,
    setVolume, toggleMute, toggleShuffle, cycleRepeat, toggleLike,
    enqueueTrack, removeQueueItem, reorderQueue, clearQueue,
    setAudioLab, setAppearance, setLyricsOffsetMs, setShowRomanization, setShowTranslation,
    setImmersiveOpen, openDrawer, setDrawerOpen, setCastModalOpen, setShortcutsOpen,
    recordSearch, clearRecentSearches,
  };

  return (
    <MediaPlayerContext.Provider value={value}>
      {children}
      <audio
        ref={audioRef}
        className="hidden"
        onTimeUpdate={(e) => {
          const cur = e.currentTarget.currentTime;
          const jumpTo = effectiveAbLoopAction(cur, audioLab.abLoop);
          if (jumpTo !== null) {
            e.currentTarget.currentTime = jumpTo;
            setPositionSec(jumpTo);
            return;
          }
          setPositionSec(cur);
        }}
        onLoadedMetadata={(e) => setDurationSec(Number.isFinite(e.currentTarget.duration) ? e.currentTarget.duration : 0)}
        onEnded={nextTrack}
      />
    </MediaPlayerContext.Provider>
  );
}

export function useMediaPlayer(): MediaPlayerContextValue {
  const ctx = useContext(MediaPlayerContext);
  if (!ctx) throw new Error("useMediaPlayer must be used inside MediaPlayerProvider");
  return ctx;
}

export function useOptionalMediaPlayer(): MediaPlayerContextValue | null {
  return useContext(MediaPlayerContext);
}
