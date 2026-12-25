// SPDX-License-Identifier: GPL-3.0-only
import type React from "react";
import type { AudioLabConfig } from "./audioLabEngine";
import type { AutomixMode } from "./deckStateMachine";
import type {
  DrawerTab,
  LyricsPayload,
  MediaAppearancePrefs,
  MediaTrack,
  RadioStation,
  RepeatMode,
  SongMeaning,
} from "./mediaTypes";
import type { SignalPathReport } from "./spectralCheck";
import type { SocketPhase } from "./usePlaybackSocketSync";
import type { ArtworkPalette } from "@faserf/ui-core";

export interface PendingVideoSwitch {
  videoId?: string;
  title: string;
  artist: string;
  positionSec: number;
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
  duetMode: boolean;
  meaning: SongMeaning | null;
  trackInfo: Record<string, unknown> | null;
  signalPath: SignalPathReport;
  audioLab: AudioLabConfig;
  automixMode: AutomixMode;
  crossfadeSec: number;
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
  pendingVideoSwitch: PendingVideoSwitch | null;
  playTrack: (track: MediaTrack, newQueue?: MediaTrack[], startSec?: number) => Promise<void>;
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
  setAutomixMode: (mode: AutomixMode) => void;
  setCrossfadeSec: (sec: number) => void;
  setAppearance: (patch: Partial<MediaAppearancePrefs>) => void;
  setLyricsOffsetMs: (ms: number) => void;
  setShowRomanization: (v: boolean) => void;
  setShowTranslation: (v: boolean) => void;
  setDuetMode: (v: boolean) => void;
  setImmersiveOpen: (open: boolean) => void;
  openDrawer: (tab: DrawerTab) => void;
  setDrawerOpen: (open: boolean) => void;
  setCastModalOpen: (open: boolean) => void;
  setShortcutsOpen: (open: boolean) => void;
  recordSearch: (q: string) => void;
  clearRecentSearches: () => void;
  switchToVideoAt: (positionSec?: number) => void;
  clearPendingVideoSwitch: () => void;
  switchToMusicFromVideo: (payload: {
    videoId: string;
    title: string;
    artist: string;
    artwork?: string;
    streamUrl?: string;
    positionSec: number;
  }) => Promise<void>;
}
