// SPDX-License-Identifier: GPL-3.0-only
import { apiJson } from "../lib/api";
import type {
  CinemaNewsletterPrefs,
  EveningFeedResponse,
  WeeklyDigestResponse,
} from "../lib/faserfCoreBridge";

export type {
  CatchUpEpisodeItem,
  CinemaNewsletterPrefs,
  EveningFeedResponse,
  EveningPreset,
  EveningRecommendationItem,
  WeeklyDigestResponse,
} from "../lib/faserfCoreBridge";

function qs(params: Record<string, string | number | boolean | undefined>): string {
  const sp = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== "") sp.set(k, String(v));
  }
  const s = sp.toString();
  return s ? `?${s}` : "";
}

export interface CinemaServer {
  id: string;
  name: string;
  type: string;
  url: string;
  configured: boolean;
  is_primary: boolean;
  iptv_enabled: boolean;
  online?: boolean;
  version?: string;
}

export interface CinemaLibrary {
  id: string;
  name: string;
  collection_type: string;
  image_url?: string;
}

export interface CinemaChapter {
  Name?: string;
  name?: string;
  StartPositionTicks?: number;
  start_sec?: number;
  ImageTag?: string;
}

export interface CinemaMediaStream {
  Index?: number;
  index?: number;
  Type?: string;
  Codec?: string;
  Language?: string;
  DisplayTitle?: string;
  Title?: string;
  IsDefault?: boolean;
  IsExternal?: boolean;
  DeliveryUrl?: string;
}

export interface CinemaItem {
  id: string;
  title: string;
  series_name?: string;
  season_number?: number | null;
  episode_number?: number | null;
  type?: string;
  overview?: string;
  production_year?: number | null;
  community_rating?: number | null;
  official_rating?: string;
  image_url?: string;
  backdrop_url?: string;
  stream_url?: string;
  hls_url?: string;
  position_ticks?: number;
  runtime_ticks?: number;
  progress_pct?: number;
  played?: boolean;
  genres?: string[];
  chapters?: CinemaChapter[];
  media_sources?: Array<Record<string, unknown>>;
}

export interface CinemaPlaybackInfo {
  configured: boolean;
  server_id: string;
  item_id: string;
  play_session_id: string;
  direct_stream_url: string;
  hls_url: string;
  supports_direct_play: boolean;
  supports_transcoding: boolean;
  media_sources: Array<Record<string, unknown>>;
  audio_streams: CinemaMediaStream[];
  subtitle_streams: CinemaMediaStream[];
}

export interface DvrTimer {
  Id?: string;
  id?: string;
  Name?: string;
  name?: string;
  ChannelName?: string;
  ChannelId?: string;
  ProgramId?: string;
  StartDate?: string;
  EndDate?: string;
  Status?: string;
}

export interface WatchPartyPeer {
  peer_id: string;
  display_name: string;
  joined_at?: number;
  last_seen?: number;
}

export interface WatchPartyRoom {
  code: string;
  host_peer_id: string;
  host_epoch: number;
  item_id: string;
  title: string;
  position_ms: number;
  is_playing: boolean;
  playback_rate: number;
  max_peers: number;
  peer_count: number;
  peers: WatchPartyPeer[];
}

export interface LiveTvChannel {
  id: string;
  name: string;
  number?: string;
  logo_url?: string;
  stream_url?: string;
  current_program?: string;
  program_title?: string;
  program_start?: string;
  program_end?: string;
  is_favorite?: boolean;
}

export interface LiveTvProgram {
  id: string;
  channel_id: string;
  title: string;
  overview?: string;
  start: string;
  end: string;
}

export interface SeerrDiscoverItem {
  id: number;
  media_type: "movie" | "tv" | string;
  title: string;
  overview?: string;
  poster_url?: string;
  backdrop_url?: string;
  status?: number;
}

export interface SeerrRequestItem {
  id: number;
  status?: number;
  type?: string;
  media?: { tmdbId?: number; mediaType?: string; status?: number };
  requestedBy?: { displayName?: string };
  createdAt?: string;
}

export const fetchCinemaServers = (probe = false) =>
  apiJson<{ configured: boolean; servers: CinemaServer[] }>(`/api/v1/cinema/servers${qs({ probe })}`);

export const fetchCinemaLibraries = (serverId = "") =>
  apiJson<{ configured: boolean; server_id: string; libraries: CinemaLibrary[] }>(
    `/api/v1/cinema/libraries${qs({ server_id: serverId })}`,
  );

export const fetchCinemaContinueWatching = (limit = 20, serverId = "") =>
  apiJson<{ configured: boolean; server_id: string; items: CinemaItem[] }>(
    `/api/v1/cinema/continue-watching${qs({ limit, server_id: serverId })}`,
  );

export const fetchCinemaItemDetail = (itemId: string, serverId = "") =>
  apiJson<{ configured: boolean; server_id: string; item: CinemaItem }>(
    `/api/v1/cinema/items/${encodeURIComponent(itemId)}${qs({ server_id: serverId })}`,
  );

export const searchCinemaCatalog = (
  q: string,
  opts: { limit?: number; mediaTypes?: string; useAi?: boolean; serverId?: string } = {},
) =>
  apiJson<{ configured: boolean; server_id?: string; query: string; source: string; items: CinemaItem[] }>(
    `/api/v1/cinema/search${qs({
      q,
      limit: opts.limit ?? 24,
      media_types: opts.mediaTypes,
      use_ai: opts.useAi,
      server_id: opts.serverId,
    })}`,
  );

export const fetchCinemaPlayback = (itemId: string, serverId = "") =>
  apiJson<CinemaPlaybackInfo>(
    `/api/v1/cinema/playback/${encodeURIComponent(itemId)}${qs({ server_id: serverId })}`,
  );

export const reportCinemaPlaystate = (
  payload: {
    item_id: string;
    action: "start" | "progress" | "stop" | "played" | "unplayed";
    position_ticks?: number;
    is_paused?: boolean;
    media_source_id?: string;
    play_session_id?: string;
  },
  serverId = "",
) =>
  apiJson<{ ok: boolean }>(`/api/v1/cinema/playstate${qs({ server_id: serverId })}`, {
    method: "POST",
    body: JSON.stringify(payload),
  });

export const fetchDvrTimers = (serverId = "") =>
  apiJson<{ configured: boolean; timers: DvrTimer[] }>(`/api/v1/cinema/dvr/timers${qs({ server_id: serverId })}`);

export const createDvrTimer = (payload: Record<string, unknown>, serverId = "") =>
  apiJson<{ ok: boolean; timer?: DvrTimer }>(`/api/v1/cinema/dvr/timers${qs({ server_id: serverId })}`, {
    method: "POST",
    body: JSON.stringify(payload),
  });

export const deleteDvrTimer = (timerId: string, serverId = "") =>
  apiJson<{ ok: boolean }>(`/api/v1/cinema/dvr/timers/${encodeURIComponent(timerId)}${qs({ server_id: serverId })}`, {
    method: "DELETE",
  });

export const fetchWatchParties = () =>
  apiJson<{ ok: boolean; rooms: WatchPartyRoom[] }>("/api/v1/cinema/watch-party");

export const fetchWatchPartyRoom = (code: string) =>
  apiJson<{ ok: boolean; room: WatchPartyRoom }>(`/api/v1/cinema/watch-party/${encodeURIComponent(code.trim().toUpperCase())}`);

export const joinWatchPartyRoom = (code: string, displayName = "") =>
  apiJson<{ ok: boolean; room: WatchPartyRoom }>(
    `/api/v1/cinema/watch-party/${encodeURIComponent(code.trim().toUpperCase())}/join`,
    { method: "POST", body: JSON.stringify({ display_name: displayName }) },
  );

export const transferWatchPartyHost = (code: string, targetPeerId: string) =>
  apiJson<{ ok: boolean; room: WatchPartyRoom }>(
    `/api/v1/cinema/watch-party/${encodeURIComponent(code.trim().toUpperCase())}/transfer-host`,
    { method: "POST", body: JSON.stringify({ target_peer_id: targetPeerId }) },
  );

export const leaveWatchPartyRoom = (code: string) =>
  apiJson<{ ok: boolean; closed?: boolean }>(
    `/api/v1/cinema/watch-party/${encodeURIComponent(code.trim().toUpperCase())}/leave`,
    { method: "POST", body: JSON.stringify({}) },
  );

export const postWatchPartyAction = (payload: {
  action: "create" | "join" | "sync" | "leave" | "transfer_host";
  code?: string;
  item_id?: string;
  title?: string;
  position_ms?: number;
  is_playing?: boolean;
  playback_rate?: number;
  display_name?: string;
  target_peer_id?: string;
}) =>
  apiJson<{ ok: boolean; room?: WatchPartyRoom | null; closed?: boolean }>("/api/v1/cinema/watch-party", {
    method: "POST",
    body: JSON.stringify(payload),
  });

export const fetchLiveTvChannels = (limit = 100) =>
  apiJson<{ configured?: boolean; channels?: LiveTvChannel[]; items?: LiveTvChannel[] }>(
    `/api/media/livetv/channels${qs({ limit })}`,
  );

export const fetchLiveTvEpg = (channelIds = "", limit = 120) =>
  apiJson<{ configured?: boolean; programs?: LiveTvProgram[] }>(
    `/api/media/livetv/epg${qs({ channel_ids: channelIds, limit })}`,
  );

export const fetchSeerrDiscover = (kind: "trending" | "movies" | "tv" = "trending") =>
  apiJson<{ configured: boolean; results: SeerrDiscoverItem[] }>(`/api/v1/ecosystem/seerr/discover${qs({ kind })}`);

export const fetchSeerrRequests = (take = 20) =>
  apiJson<{ configured: boolean; requests: SeerrRequestItem[] }>(`/api/v1/ecosystem/seerr/requests${qs({ take })}`);

export const submitSeerrRequest = (mediaType: "movie" | "tv", mediaId: number) =>
  apiJson<{ ok: boolean }>("/api/v1/ecosystem/seerr/request", {
    method: "POST",
    body: JSON.stringify({ media_type: mediaType, media_id: mediaId }),
  });

export const fetchCinemaEveningFeed = (
  opts: { preset?: string; limit?: number; forceRefresh?: boolean; serverId?: string } = {},
) =>
  apiJson<EveningFeedResponse>(
    `/api/v1/cinema/evening-feed${qs({
      preset: opts.preset ?? "all",
      limit: opts.limit ?? 24,
      force_refresh: opts.forceRefresh ? true : undefined,
      server_id: opts.serverId,
    })}`,
  );

export const fetchCinemaWeeklyDigest = (opts: { limit?: number; serverId?: string } = {}) =>
  apiJson<WeeklyDigestResponse>(
    `/api/v1/cinema/weekly-digest${qs({
      limit: opts.limit ?? 12,
      server_id: opts.serverId,
    })}`,
  );

export const fetchCinemaNewsletterPrefs = (serverId = "") =>
  apiJson<CinemaNewsletterPrefs>(`/api/v1/cinema/newsletter-prefs${qs({ server_id: serverId })}`);

export const updateCinemaNewsletterPrefs = (
  prefs: { includeWatchedOrInProgress: boolean; [key: string]: unknown },
  serverId = "",
) =>
  apiJson<CinemaNewsletterPrefs>(`/api/v1/cinema/newsletter-prefs${qs({ server_id: serverId })}`, {
    method: "PUT",
    body: JSON.stringify(prefs),
  });
