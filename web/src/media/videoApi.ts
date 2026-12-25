import { apiJson, apiUrl } from "../lib/api";
import {
  DEFAULT_SPONSOR_ACTIONS,
  DEFAULT_VIDEO_SETTINGS,
  EMPTY_VIDEO_LIBRARY,
  type SponsorAction,
  type SponsorCategory,
  type VideoAuthStatus,
  type VideoComment,
  type VideoItem,
  type VideoLibraryState,
  type VideoResolveResponse,
  type VideoRuntimeConfigInfo,
  type VideoSettingsConfig,
} from "./videoTypes";

const LOCAL_SETTINGS_KEY = "shl.video.settings.v1";
const LOCAL_LIBRARY_KEY = "shl.video.library.v1";

function safeQuery(params: Record<string, string | number | boolean | undefined>): string {
  const qs = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== "") qs.set(k, String(v));
  }
  const s = qs.toString();
  return s ? `?${s}` : "";
}

export function mergeVideoSettings(raw?: Partial<VideoSettingsConfig> | null): VideoSettingsConfig {
  const rawActions = (raw?.sponsorActions ?? {}) as Partial<Record<SponsorCategory, SponsorAction>>;
  return {
    ...DEFAULT_VIDEO_SETTINGS,
    ...(raw ?? {}),
    sponsorActions: {
      ...DEFAULT_SPONSOR_ACTIONS,
      ...rawActions,
    },
    blockedKeywords: Array.isArray(raw?.blockedKeywords) ? raw.blockedKeywords.filter(Boolean) : [],
    blockedChannels: Array.isArray(raw?.blockedChannels) ? raw.blockedChannels.filter(Boolean) : [],
  };
}

export function readLocalVideoSettings(): VideoSettingsConfig {
  try {
    const raw = window.localStorage.getItem(LOCAL_SETTINGS_KEY);
    if (!raw) return mergeVideoSettings();
    return mergeVideoSettings(JSON.parse(raw) as Partial<VideoSettingsConfig>);
  } catch {
    return mergeVideoSettings();
  }
}

export function writeLocalVideoSettings(settings: VideoSettingsConfig): void {
  try {
    window.localStorage.setItem(LOCAL_SETTINGS_KEY, JSON.stringify(settings));
  } catch {
    // ignore storage quota errors
  }
}

export function readLocalVideoLibrary(): VideoLibraryState {
  try {
    const raw = window.localStorage.getItem(LOCAL_LIBRARY_KEY);
    if (!raw) return { ...EMPTY_VIDEO_LIBRARY };
    const parsed = JSON.parse(raw) as Partial<VideoLibraryState>;
    return {
      watch_later: Array.isArray(parsed.watch_later) ? parsed.watch_later : [],
      history: Array.isArray(parsed.history) ? parsed.history : [],
      bookmarks: Array.isArray(parsed.bookmarks) ? parsed.bookmarks : [],
      queue: Array.isArray(parsed.queue) ? parsed.queue : [],
    };
  } catch {
    return { ...EMPTY_VIDEO_LIBRARY };
  }
}

export function writeLocalVideoLibrary(library: VideoLibraryState): void {
  try {
    window.localStorage.setItem(LOCAL_LIBRARY_KEY, JSON.stringify(library));
  } catch {
    // ignore storage quota errors
  }
}

export async function fetchVideoFeed(
  kind: "trending" | "for_you" | "subscriptions" = "trending",
  region = "DE",
  limit = 24,
): Promise<{ kind: string; source: string; items: VideoItem[] }> {
  return apiJson(`/api/v1/video/feed${safeQuery({ kind, region, limit })}`);
}

export async function searchVideos(
  q: string,
  limit = 24,
): Promise<{ query: string; source: string; items: VideoItem[] }> {
  return apiJson(`/api/v1/video/search${safeQuery({ q, limit })}`);
}

export async function resolveVideo(
  id: string,
  opts: { quality?: string; codec?: string; originalAudio?: boolean } = {},
): Promise<VideoResolveResponse> {
  return apiJson(
    `/api/v1/video/resolve${safeQuery({
      id,
      quality: opts.quality,
      codec: opts.codec,
      original_audio: opts.originalAudio,
    })}`,
  );
}

export async function fetchVideoPlayback(
  videoId: string,
  opts: { quality?: string; codec?: string; originalAudio?: boolean; audioOnly?: boolean } = {},
): Promise<VideoResolveResponse> {
  return apiJson(
    `/api/v1/video/playback/${encodeURIComponent(videoId)}${safeQuery({
      quality: opts.quality,
      codec: opts.codec,
      original_audio: opts.originalAudio,
      audio_only: opts.audioOnly,
    })}`,
  );
}

export async function fetchVideoPreview(videoId: string): Promise<{
  ok: boolean;
  video_id: string;
  thumbnail_url: string;
  frames: string[];
}> {
  return apiJson(`/api/v1/video/preview/${encodeURIComponent(videoId)}`);
}

export async function fetchVideoDeArrow(id: string): Promise<{ title?: string | null; thumbnail_url?: string | null }> {
  return apiJson(`/api/v1/video/dearrow${safeQuery({ id })}`);
}

export async function fetchVideoRyd(id: string): Promise<{ likes: number; dislikes: number; rating?: number }> {
  return apiJson(`/api/v1/video/ryd${safeQuery({ id })}`);
}

export async function fetchVideoSponsorBlock(id: string): Promise<{
  video_id: string;
  categories: string[];
  segments: Array<{ uuid: string; category: SponsorCategory; start_sec: number; end_sec: number }>;
}> {
  return apiJson(`/api/v1/video/sponsorblock${safeQuery({ id })}`);
}

export async function evaluateSponsorBlock(payload: {
  position_sec: number;
  segments: Array<{ uuid: string; category: SponsorCategory; start_sec: number; end_sec: number }>;
  rules?: Partial<Record<SponsorCategory, SponsorAction>>;
}): Promise<{ action: SponsorAction | string; jump_to_sec?: number | null }> {
  return apiJson("/api/v1/sponsorblock/evaluate", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

export async function fetchVideoComments(
  id: string,
  limitOrOpts: number | { limit?: number; sort?: "top" | "newest"; continuation?: string; includeReplies?: boolean } = 30,
): Promise<{ video_id: string; comments: VideoComment[]; continuation?: string; nextpage?: string | null }> {
  const opts = typeof limitOrOpts === "number" ? { limit: limitOrOpts } : limitOrOpts;
  return apiJson(
    `/api/v1/video/comments${safeQuery({
      id,
      limit: opts.limit ?? 30,
      sort: opts.sort,
      continuation: opts.continuation,
      include_replies: opts.includeReplies,
    })}`,
  );
}

export async function fetchVideoHealth(): Promise<{
  ok: boolean;
  sidecar_ok?: boolean;
  sidecar_url?: string;
  piped_ok?: boolean;
  message?: string;
}> {
  return apiJson("/api/v1/video/health");
}

export async function fetchVideoConfig(refresh = false): Promise<VideoRuntimeConfigInfo> {
  return apiJson(`/api/v1/video/config${safeQuery({ refresh: refresh ? 1 : undefined })}`);
}

export async function fetchVideoSettings(): Promise<VideoSettingsConfig> {
  try {
    const res = await apiJson<Partial<VideoSettingsConfig> & { settings?: Partial<VideoSettingsConfig> }>(
      "/api/v1/video/settings",
    );
    const merged = mergeVideoSettings(res.settings ?? res);
    writeLocalVideoSettings(merged);
    return merged;
  } catch {
    return readLocalVideoSettings();
  }
}

export async function saveVideoSettings(settings: VideoSettingsConfig): Promise<VideoSettingsConfig> {
  const merged = mergeVideoSettings(settings);
  writeLocalVideoSettings(merged);
  try {
    const res = await apiJson<Partial<VideoSettingsConfig> & { settings?: Partial<VideoSettingsConfig> }>(
      "/api/v1/video/settings",
      {
        method: "PUT",
        body: JSON.stringify(merged),
      },
    );
    return mergeVideoSettings(res.settings ?? res ?? merged);
  } catch {
    return merged;
  }
}

export async function fetchVideoLibrary(): Promise<VideoLibraryState> {
  try {
    const res = await apiJson<Partial<VideoLibraryState> & { library?: Partial<VideoLibraryState> }>(
      "/api/v1/video/library",
    );
    const payload = res.library ?? res;
    const merged: VideoLibraryState = {
      watch_later: Array.isArray(payload.watch_later) ? payload.watch_later : [],
      history: Array.isArray(payload.history) ? payload.history : [],
      bookmarks: Array.isArray(payload.bookmarks) ? payload.bookmarks : [],
      queue: Array.isArray(payload.queue) ? payload.queue : [],
    };
    writeLocalVideoLibrary(merged);
    return merged;
  } catch {
    return readLocalVideoLibrary();
  }
}

export async function saveVideoLibrary(library: VideoLibraryState): Promise<VideoLibraryState> {
  writeLocalVideoLibrary(library);
  try {
    const res = await apiJson<Partial<VideoLibraryState> & { library?: Partial<VideoLibraryState> }>(
      "/api/v1/video/library",
      {
        method: "PUT",
        body: JSON.stringify(library),
      },
    );
    const payload = res.library ?? res;
    return {
      watch_later: Array.isArray(payload.watch_later) ? payload.watch_later : library.watch_later,
      history: Array.isArray(payload.history) ? payload.history : library.history,
      bookmarks: Array.isArray(payload.bookmarks) ? payload.bookmarks : library.bookmarks,
      queue: Array.isArray(payload.queue) ? payload.queue : library.queue,
    };
  } catch {
    return library;
  }
}

export async function deleteVideoLibraryItem(
  listName: keyof VideoLibraryState,
  itemId: string,
): Promise<VideoLibraryState> {
  const res = await apiJson<Partial<VideoLibraryState> & { library?: Partial<VideoLibraryState> }>(
    `/api/v1/video/library${safeQuery({ list_name: listName, item_id: itemId })}`,
    { method: "DELETE" },
  );
  const payload = res.library ?? res;
  const merged: VideoLibraryState = {
    watch_later: Array.isArray(payload.watch_later) ? payload.watch_later : [],
    history: Array.isArray(payload.history) ? payload.history : [],
    bookmarks: Array.isArray(payload.bookmarks) ? payload.bookmarks : [],
    queue: Array.isArray(payload.queue) ? payload.queue : [],
  };
  writeLocalVideoLibrary(merged);
  return merged;
}

export function buildVideoProxyUrl(rawUrl: string): string {
  if (!rawUrl) return "";
  if (rawUrl.startsWith("/api/v1/video/proxy") || rawUrl.startsWith("./api/v1/video/proxy")) {
    return rawUrl.startsWith("/") ? apiUrl(rawUrl) : rawUrl;
  }
  return apiUrl(`/api/v1/video/proxy?url=${encodeURIComponent(rawUrl)}`);
}

export function buildVideoManifestUrl(
  videoId: string,
  opts: { maxHeight?: number; codec?: string; originalAudio?: boolean } = {},
): string {
  return apiUrl(
    `/api/v1/video/manifest/${encodeURIComponent(videoId)}.mpd${safeQuery({
      max_height: opts.maxHeight,
      codec: opts.codec,
      original_audio: opts.originalAudio,
    })}`,
  );
}

export async function voteSponsorSegment(
  uuid: string,
  vote: "up" | "down",
): Promise<{ ok: boolean; error?: string }> {
  try {
    return await apiJson<{ ok: boolean }>("/api/v1/sponsorblock/vote", {
      method: "POST",
      body: JSON.stringify({ uuid, vote: vote === "up" ? 1 : 0 }),
    });
  } catch (err) {
    return { ok: false, error: err instanceof Error ? err.message : "SponsorBlock vote unavailable" };
  }
}

export async function submitSponsorSegment(payload: {
  video_id: string;
  category: SponsorCategory;
  start_sec: number;
  end_sec: number;
}): Promise<{ ok: boolean; error?: string }> {
  try {
    return await apiJson<{ ok: boolean }>("/api/v1/sponsorblock/submit", {
      method: "POST",
      body: JSON.stringify(payload),
    });
  } catch (err) {
    return { ok: false, error: err instanceof Error ? err.message : "SponsorBlock submit unavailable" };
  }
}

export async function fetchVideoAuthStatus(): Promise<VideoAuthStatus> {
  return apiJson("/api/v1/video/auth/status");
}

export async function saveVideoAuthSync(payload: {
  token_json?: string;
  cookie?: string;
  device_code?: string;
  sync_across_devices?: boolean;
}): Promise<VideoAuthStatus & { ok?: boolean; error?: string }> {
  return apiJson("/api/v1/video/auth/sync", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

export async function deleteVideoAuthSync(): Promise<{ ok: boolean }> {
  return apiJson("/api/v1/video/auth/sync", { method: "DELETE" });
}
