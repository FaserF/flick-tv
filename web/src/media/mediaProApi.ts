import { apiFetch, apiJson, apiUrl } from "../lib/api";
import type { MediaTrack } from "./mediaTypes";

export type LyricsDisplayStyle = "classic" | "spicy" | "karaoke";
export type StatsRangeKey = "today" | "7d" | "30d" | "year" | "all_time";

export interface LyricSearchHit {
  id: number | string;
  title: string;
  artist: string;
  album: string;
  duration_s: number;
  has_synced: boolean;
  synced_lyrics: string;
  plain_lyrics: string;
}

export interface ListeningStatsSummary {
  range: StatsRangeKey;
  play_count: number;
  total_seconds: number;
  top_tracks: Array<MediaTrack & { plays: number }>;
  top_artists: Array<{ artist: string; plays: number }>;
}

export interface MixesPayload {
  greeting: string;
  your_mix: MediaTrack[];
  daily_mix: MediaTrack[];
}

export interface SavedQueueItem {
  id: string;
  context_title: string;
  saved_at: number;
  tracks: MediaTrack[];
}

export interface SleepTimerState {
  mode: "off" | "minutes" | "end_of_track";
  remaining_sec: number;
  deadline_ts: number;
}

export interface ContentFilterState {
  filtered_words: string[];
  pure_music_mode: boolean;
}

export interface SyncRevisionState {
  revision: number;
  updated_at: string;
}

export interface SyncSnapshotPayload {
  schema_version: number;
  revision: number;
  updated_at: string;
  likes: MediaTrack[];
  queue: MediaTrack[];
  queue_history: SavedQueueItem[];
  lyrics_offsets: Record<string, number>;
  stats_30d: ListeningStatsSummary;
  mixes: MixesPayload;
  content_filter: ContentFilterState;
  sleep_timer: SleepTimerState;
  settings: Record<string, unknown>;
}

export async function searchLyricsCandidates(q: string): Promise<{ results: LyricSearchHit[] }> {
  return apiJson(`/api/v1/lyrics/search?q=${encodeURIComponent(q)}`);
}

export async function setLyricsOffset(trackId: string, offsetMs: number): Promise<{ ok: boolean; offset_ms: number }> {
  return apiJson("/api/v1/lyrics/offset", {
    method: "POST",
    body: JSON.stringify({ track_id: trackId, offset_ms: offsetMs }),
  });
}

export async function importLyricsLrc(trackId: string, lrc: string): Promise<{ ok: boolean; line_count: number }> {
  return apiJson("/api/v1/lyrics/import", {
    method: "POST",
    body: JSON.stringify({ track_id: trackId, lrc }),
  });
}

export function lyricsExportUrl(track: Pick<MediaTrack, "id" | "title" | "artist" | "duration_s">): string {
  const qs = new URLSearchParams({
    track_id: track.id,
    title: track.title,
    artist: track.artist,
    duration_s: String(track.duration_s ?? 0),
  });
  return apiUrl(`/api/v1/lyrics/export?${qs.toString()}`);
}

export async function fetchListeningStats(range: StatsRangeKey = "30d"): Promise<ListeningStatsSummary> {
  return apiJson(`/api/v1/stats?range_key=${encodeURIComponent(range)}`);
}

export async function recordListeningStat(track: MediaTrack, listenedSec: number): Promise<{ ok: boolean }> {
  return apiJson("/api/v1/stats/record", {
    method: "POST",
    body: JSON.stringify({
      track_id: track.id,
      title: track.title,
      artist: track.artist,
      album: track.album ?? "",
      artwork: track.artwork ?? "",
      listened_sec: listenedSec,
    }),
  });
}

export async function fetchPersonalizedMixes(): Promise<MixesPayload> {
  return apiJson("/api/v1/mixes");
}

export async function fetchQueueHistory(): Promise<{ items: SavedQueueItem[] }> {
  return apiJson("/api/v1/queue/history");
}

export async function replayQueueSnapshot(id: string): Promise<{ ok: boolean; queue: MediaTrack[] }> {
  return apiJson(`/api/v1/queue/history/${encodeURIComponent(id)}/replay`, { method: "POST" });
}

export async function deleteQueueSnapshot(id: string): Promise<{ ok: boolean }> {
  return apiJson(`/api/v1/queue/history/${encodeURIComponent(id)}`, { method: "DELETE" });
}

export async function undoQueueMutation(): Promise<{ ok: boolean; queue: MediaTrack[] | null }> {
  return apiJson("/api/v1/queue/undo", { method: "POST" });
}

export async function fetchSleepTimer(): Promise<SleepTimerState> {
  return apiJson("/api/v1/sleep-timer");
}

export async function updateSleepTimer(mode: "off" | "minutes" | "end_of_track", minutes = 0): Promise<SleepTimerState> {
  return apiJson("/api/v1/sleep-timer", {
    method: "POST",
    body: JSON.stringify({ mode, minutes }),
  });
}

export async function fetchContentFilter(): Promise<ContentFilterState> {
  return apiJson("/api/v1/content-filter");
}

export async function updateContentFilter(patch: Partial<ContentFilterState>): Promise<ContentFilterState & { ok: boolean }> {
  return apiJson("/api/v1/content-filter", {
    method: "POST",
    body: JSON.stringify(patch),
  });
}

export async function exportPlaylistM3u(name: string, tracks: MediaTrack[]): Promise<string> {
  const res = await apiFetch("/api/v1/playlists/m3u/export", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ name, tracks }),
  });
  return res.text();
}

export async function importPlaylistM3u(content: string): Promise<{ ok: boolean; count: number; tracks: MediaTrack[] }> {
  return apiJson("/api/v1/playlists/m3u/import", {
    method: "POST",
    body: JSON.stringify({ content }),
  });
}

export async function fetchScrobbleStatus(): Promise<{ lastfm_configured: boolean; pending_retries: number }> {
  return apiJson("/api/v1/scrobble/status");
}

export async function fetchSyncRevision(): Promise<SyncRevisionState> {
  return apiJson("/api/v1/sync/revision");
}

export async function fetchSyncSnapshot(): Promise<SyncSnapshotPayload> {
  return apiJson("/api/v1/sync/snapshot");
}

export interface AskMusicResponse {
  ok?: boolean;
  answer: string;
  suggested_tracks?: MediaTrack[];
  playlist_name?: string;
}

export async function askMusicAssistant(
  prompt: string,
  opts: { currentTrack?: MediaTrack | null; lyricsLines?: string[]; createPlaylist?: boolean } = {},
): Promise<AskMusicResponse> {
  return apiJson("/api/v1/music/ask", {
    method: "POST",
    body: JSON.stringify({
      prompt,
      current_track: opts.currentTrack ?? undefined,
      lyrics_lines: opts.lyricsLines ?? [],
      create_playlist: Boolean(opts.createPlaylist),
    }),
  });
}

export interface AiDjCommentaryResponse {
  ok?: boolean;
  commentary: string;
  audio_url?: string;
  persona?: string;
}

export async function requestAiDjCommentary(opts: {
  currentTrack?: MediaTrack | null;
  nextTrack?: MediaTrack | null;
  mood?: string;
  persona?: string;
  includeTts?: boolean;
}): Promise<AiDjCommentaryResponse> {
  return apiJson("/api/v1/music/ai-dj/commentary", {
    method: "POST",
    body: JSON.stringify({
      current_track: opts.currentTrack ?? undefined,
      next_track: opts.nextTrack ?? undefined,
      mood: opts.mood ?? "upbeat",
      persona: opts.persona ?? "radio_host",
      include_tts: Boolean(opts.includeTts),
    }),
  });
}

export async function pushSyncOutboxBatch(ops: Array<Record<string, unknown>>): Promise<{ accepted: string[]; skipped_duplicates: string[] }> {
  return apiJson("/api/v1/sync/outbox", {
    method: "POST",
    body: JSON.stringify({ ops }),
  });
}
