import type { KaraokeLine } from "../components/media/KaraokeLyricsView";
import type { AudioLabConfig } from "./audioLabEngine";

export type MediaLookMode = "immersive";
export type MediaDensity = "comfortable" | "compact";

export interface MediaTrack {
  id: string;
  title: string;
  artist: string;
  album?: string;
  artwork?: string;
  duration_s?: number;
  provider?: string;
  uri?: string;
  stream_url?: string;
  type?: "track" | "album" | "artist" | "playlist" | "radio";
  codec?: string;
  bitrate_kbps?: number;
  sample_rate_hz?: number;
}

export interface MediaShelf {
  id: string;
  title: string;
  layout?: string;
  items: MediaTrack[];
}

export interface RadioStation {
  stationuuid: string;
  name: string;
  stream_url: string;
  favicon?: string;
  country?: string;
  countrycode?: string;
  tags?: string;
  codec?: string;
  bitrate?: number;
  votes?: number;
}

export interface SongMeaning {
  found: boolean;
  title: string;
  artist: string;
  summary: string;
  url?: string;
  release_date?: string;
  annotations: Array<{ label: string; text: string }>;
  source: string;
}

export interface VaultEntryView {
  provider: string;
  configured: boolean;
  preview: string;
  note?: string;
}

export interface MediaAppearancePrefs {
  lookMode: MediaLookMode;
  accentHex: string;
  amoledBlack: boolean;
  glassBlurPx: number;
  meshEnabled: boolean;
  density: MediaDensity;
  animationIntensity: "full" | "reduced" | "off";
}

export const DEFAULT_APPEARANCE_PREFS: MediaAppearancePrefs = {
  lookMode: "immersive",
  accentHex: "oklch(63.19% 0.2406 23.41)",
  amoledBlack: false,
  glassBlurPx: 24,
  meshEnabled: true,
  density: "comfortable",
  animationIntensity: "full",
};

export interface LyricsPayload {
  synced: KaraokeLine[];
  plain?: string;
  source?: string;
  offsetMs?: number;
}

export type RepeatMode = "off" | "all" | "one";
export type DrawerTab = "queue" | "lyrics" | "info" | "audiolab";

export type { AudioLabConfig };
