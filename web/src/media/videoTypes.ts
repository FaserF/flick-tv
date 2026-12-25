export type SponsorCategory =
  | "sponsor"
  | "selfpromo"
  | "interaction"
  | "intro"
  | "outro"
  | "preview"
  | "music_offtopic"
  | "filler"
  | "poi_highlight";

export type SponsorAction = "auto_skip" | "toast" | "marker" | "off";

export const ALL_SPONSOR_CATEGORIES: readonly SponsorCategory[] = [
  "sponsor",
  "selfpromo",
  "interaction",
  "intro",
  "outro",
  "preview",
  "music_offtopic",
  "filler",
  "poi_highlight",
] as const;

export const SPONSOR_CATEGORY_META: Record<SponsorCategory, { label: string; color: string }> = {
  sponsor: { label: "Sponsor", color: "var(--faserf-ok)" },
  selfpromo: { label: "Self-Promo", color: "var(--faserf-warn)" },
  interaction: { label: "Interaction Reminder", color: "var(--faserf-accent)" },
  intro: { label: "Intro / Intermission", color: "var(--faserf-info)" },
  outro: { label: "Outro / Endcards", color: "var(--faserf-info)" },
  preview: { label: "Preview / Recap", color: "var(--faserf-info)" },
  music_offtopic: { label: "Non-Music Section", color: "var(--faserf-warn)" },
  filler: { label: "Filler / Tangent", color: "var(--faserf-text-muted)" },
  poi_highlight: { label: "Highlight", color: "var(--faserf-err)" },
};

export interface SponsorSegment {
  category: SponsorCategory;
  start_sec: number;
  end_sec: number;
  uuid: string;
  action?: SponsorAction;
  description?: string;
}

export interface DeArrowData {
  title?: string | null;
  thumbnail_url?: string | null;
  title_locked?: boolean;
  votes?: number;
}

export interface RydData {
  likes: number;
  dislikes: number;
  rating?: number;
  view_count?: number;
}

export interface VideoChapter {
  title: string;
  start_sec: number;
  end_sec?: number;
  thumbnail_url?: string;
}

export interface VideoComment {
  id: string;
  author: string;
  author_avatar?: string;
  text: string;
  likes?: number;
  published_text?: string;
  pinned?: boolean;
  reply_count?: number;
}

export interface VideoBookmark {
  id: string;
  video_id: string;
  position_sec: number;
  label: string;
  created_at: string;
  video_title?: string;
  thumbnail_url?: string;
}

export interface VideoItem {
  id: string;
  video_id: string;
  title: string;
  channel_name: string;
  channel_id?: string;
  thumbnail_url: string;
  duration_ms: number;
  view_count?: number;
  published_text?: string;
  is_live?: boolean;
  is_short?: boolean;
  watch_url?: string;
  kind?: string;
  dearrow?: DeArrowData | null;
  ryd?: RydData | null;
}

export interface VideoAudioTrack {
  id: string;
  format_id?: string;
  language: string;
  label?: string;
  is_original?: boolean;
  url?: string;
  bitrate_kbps?: number;
  codec?: string;
}

export interface VideoSubtitleTrack {
  id?: string;
  language: string;
  label?: string;
  url: string;
  mime_type?: string;
  is_auto?: boolean;
}

export interface VideoStreamFormat {
  id?: string;
  format_id?: string;
  url: string;
  mime_type: string;
  height?: number;
  width?: number;
  fps?: number;
  codec?: string;
  bitrate_kbps?: number;
  is_hdr?: boolean;
  video_only?: boolean;
}

export interface VideoResolveResponse {
  resolved: boolean;
  source_tier?: string;
  video_id: string;
  stream_url: string;
  proxy_stream_url?: string;
  dash_manifest_url?: string;
  manifest_url?: string;
  hls_manifest_url?: string;
  hls_url?: string;
  mime_type: string;
  headers?: Record<string, string>;
  title: string;
  channel_name: string;
  channel_id?: string;
  thumbnail_url: string;
  duration_ms: number;
  is_live?: boolean;
  is_short?: boolean;
  watch_url?: string;
  sponsor_segments: SponsorSegment[];
  dearrow?: DeArrowData | null;
  ryd?: RydData | null;
  chapters?: VideoChapter[];
  audio_tracks?: VideoAudioTrack[];
  subtitles?: VideoSubtitleTrack[];
  formats?: VideoStreamFormat[];
  video_streams?: VideoStreamFormat[];
  source?: string;
}

export type VideoQualityCap = "auto" | "480p" | "720p" | "1080p" | "1440p" | "2160p";
export type VideoCodecPref = "auto" | "av1" | "vp9" | "h264";

export interface VideoSettingsConfig {
  qualityCap: VideoQualityCap;
  codecPreference: VideoCodecPref;
  force4k: boolean;
  forceHdr: boolean;
  forceOriginalAudio: boolean;
  defaultSpeed: number;
  pitchLock: boolean;
  sponsorBlockEnabled: boolean;
  sponsorActions: Record<SponsorCategory, SponsorAction>;
  deArrowEnabled: boolean;
  deArrowTitles: boolean;
  deArrowThumbnails: boolean;
  rydEnabled: boolean;
  hideShorts: boolean;
  hideLive: boolean;
  disableAutoFeedRefresh: boolean;
  blockedKeywords: string[];
  blockedChannels: string[];
  liquidGlassEnabled: boolean;
  pipAutoEnter: boolean;
  incognitoMode: boolean;
  syncAuthAcrossDevices: boolean;
}

export const DEFAULT_SPONSOR_ACTIONS: Record<SponsorCategory, SponsorAction> = {
  sponsor: "auto_skip",
  music_offtopic: "auto_skip",
  selfpromo: "toast",
  interaction: "toast",
  intro: "marker",
  outro: "marker",
  preview: "marker",
  filler: "marker",
  poi_highlight: "marker",
};

export const DEFAULT_VIDEO_SETTINGS: VideoSettingsConfig = {
  qualityCap: "auto",
  codecPreference: "auto",
  force4k: false,
  forceHdr: false,
  forceOriginalAudio: true,
  defaultSpeed: 1,
  pitchLock: true,
  sponsorBlockEnabled: true,
  sponsorActions: { ...DEFAULT_SPONSOR_ACTIONS },
  deArrowEnabled: true,
  deArrowTitles: true,
  deArrowThumbnails: true,
  rydEnabled: true,
  hideShorts: false,
  hideLive: false,
  disableAutoFeedRefresh: false,
  blockedKeywords: [],
  blockedChannels: [],
  liquidGlassEnabled: true,
  pipAutoEnter: true,
  incognitoMode: false,
  syncAuthAcrossDevices: true,
};

export interface VideoLibraryState {
  watch_later: VideoItem[];
  history: Array<VideoItem & { position_sec?: number; watched_at?: string }>;
  bookmarks: VideoBookmark[];
  queue: VideoItem[];
}

export interface VideoAuthStatus {
  authenticated: boolean;
  provider: string;
  account_name?: string;
  account_email?: string;
  avatar_url?: string;
  synced_across_devices: boolean;
  updated_at?: string;
  device_code?: string;
  verification_url?: string;
}

export interface VideoRuntimeConfigInfo {
  version: string;
  updated_at?: string;
  source?: string;
  sidecar_ok?: boolean;
  sidecar_url?: string;
  sponsor_rules_count?: number;
}

export const EMPTY_VIDEO_LIBRARY: VideoLibraryState = {
  watch_later: [],
  history: [],
  bookmarks: [],
  queue: [],
};

export function getDisplayVideoTitle(
  item: Pick<VideoItem, "title" | "dearrow">,
  settings: Pick<VideoSettingsConfig, "deArrowEnabled" | "deArrowTitles">,
): string {
  if (settings.deArrowEnabled && settings.deArrowTitles && item.dearrow?.title?.trim()) {
    return item.dearrow.title.trim();
  }
  return item.title;
}

export function getDisplayVideoThumbnail(
  item: Pick<VideoItem, "thumbnail_url" | "dearrow">,
  settings: Pick<VideoSettingsConfig, "deArrowEnabled" | "deArrowThumbnails">,
): string {
  if (settings.deArrowEnabled && settings.deArrowThumbnails && item.dearrow?.thumbnail_url?.trim()) {
    return item.dearrow.thumbnail_url.trim();
  }
  return item.thumbnail_url;
}

export function filterVideoItems(
  items: readonly VideoItem[],
  settings: Pick<VideoSettingsConfig, "hideShorts" | "hideLive" | "blockedKeywords" | "blockedChannels">,
): VideoItem[] {
  const keywords = settings.blockedKeywords.map((k) => k.trim().toLowerCase()).filter(Boolean);
  const channels = settings.blockedChannels.map((c) => c.trim().toLowerCase()).filter(Boolean);
  return items.filter((item) => {
    const looksShort = Boolean(item.is_short) || (item.duration_ms > 0 && item.duration_ms <= 61_000 && item.title.toLowerCase().includes("#shorts"));
    if (settings.hideShorts && looksShort) return false;
    if (settings.hideLive && item.is_live) return false;
    const ch = item.channel_name.toLowerCase();
    if (channels.some((c) => ch.includes(c))) return false;
    const haystack = `${item.title} ${item.dearrow?.title ?? ""} ${item.channel_name}`.toLowerCase();
    if (keywords.some((k) => haystack.includes(k))) return false;
    return true;
  });
}

export interface SponsorEvaluation {
  action: SponsorAction;
  segment: SponsorSegment;
  jumpToSec: number | null;
}

export function evaluateSponsorSegment(
  currentSec: number,
  segments: readonly SponsorSegment[],
  settings: Pick<VideoSettingsConfig, "sponsorBlockEnabled" | "sponsorActions">,
  skippedIds?: ReadonlySet<string>,
): SponsorEvaluation | null {
  if (!settings.sponsorBlockEnabled) return null;
  for (const segment of segments) {
    if (skippedIds?.has(segment.uuid)) continue;
    const action = segment.action ?? settings.sponsorActions[segment.category] ?? "marker";
    if (action === "off") continue;
    const inRange = currentSec >= segment.start_sec && currentSec < segment.end_sec - 0.25;
    if (!inRange) continue;
    return {
      action,
      segment,
      jumpToSec: action === "auto_skip" ? segment.end_sec : null,
    };
  }
  return null;
}

export function formatDurationSec(totalSec: number): string {
  if (!Number.isFinite(totalSec) || totalSec < 0) return "0:00";
  const s = Math.floor(totalSec);
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const r = s % 60;
  if (h > 0) return `${h}:${String(m).padStart(2, "0")}:${String(r).padStart(2, "0")}`;
  return `${m}:${String(r).padStart(2, "0")}`;
}
