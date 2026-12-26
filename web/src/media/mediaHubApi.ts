import { apiJson, apiUrl, isPreviewMode } from "../lib/api";
import type { LyricsPayload, MediaShelf, MediaTrack, RadioStation, SongMeaning, VaultEntryView } from "./mediaTypes";

function safeQuery(params: Record<string, string | number | boolean | undefined>): string {
  const qs = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== "") qs.set(k, String(v));
  }
  const s = qs.toString();
  return s ? `?${s}` : "";
}

export async function fetchMediaHome(): Promise<{ shelves: MediaShelf[]; ui_look?: Record<string, unknown> | null }> {
  return apiJson("/api/v1/home");
}

export async function searchMediaCatalog(
  q: string,
  opts: { itemType?: string; source?: string; limit?: number } = {},
): Promise<{ items: MediaTrack[]; sources: string[] }> {
  return apiJson(
    `/api/v1/search${safeQuery({
      q,
      limit: opts.limit ?? 24,
      item_type: opts.itemType && opts.itemType !== "all" ? opts.itemType : undefined,
      source: opts.source && opts.source !== "all" ? opts.source : undefined,
    })}`,
  );
}

export async function resolveAudioStream(track: MediaTrack): Promise<{
  resolved: boolean;
  source?: { extension_id?: string; result?: { url?: string; quality?: string; codec?: string; bitrate?: number } };
}> {
  return apiJson("/api/v1/resolve/audio", {
    method: "POST",
    body: JSON.stringify(track),
  });
}

export function proxiedStreamUrl(rawUrl: string): string {
  if (!rawUrl) return "";
  if (rawUrl.startsWith("./") || rawUrl.startsWith("/") || rawUrl.startsWith("blob:")) return rawUrl;
  return apiUrl(`/api/v1/stream/proxy?url=${encodeURIComponent(rawUrl)}`);
}

export async function fetchUserLikes(): Promise<{ items: MediaTrack[] }> {
  if (await isPreviewMode()) return { items: [] };
  const { hasSessionAuth } = await import("../lib/sessionAuth");
  if (!(await hasSessionAuth())) return { items: [] };
  return apiJson("/api/v1/user/likes");
}

export async function setTrackLiked(track: MediaTrack, liked: boolean): Promise<{ ok: boolean }> {
  return apiJson(`/api/v1/user/like${safeQuery({ liked })}`, {
    method: "POST",
    body: JSON.stringify(track),
  });
}

export async function fetchRecentHistory(): Promise<{ items: MediaTrack[]; liked: MediaTrack[] }> {
  return apiJson("/api/v1/history/recent");
}

export async function fetchTrackInfo(track: MediaTrack): Promise<{ ok: boolean; metadata?: Record<string, unknown> | null; extension_id?: string | null }> {
  return apiJson("/api/v1/resolve/trackinfo", {
    method: "POST",
    body: JSON.stringify(track),
  });
}

export async function fetchLyrics(track: MediaTrack): Promise<LyricsPayload> {
  try {
    const res = await apiJson<{ lines?: LyricsPayload["synced"]; plain?: string; source?: string; offset_ms?: number }>(
      `/api/v1/lyrics${safeQuery({ title: track.title, artist: track.artist, duration_s: track.duration_s })}`,
    );
    return {
      synced: Array.isArray(res.lines) ? res.lines : [],
      plain: res.plain,
      source: res.source,
      offsetMs: res.offset_ms ?? 0,
    };
  } catch {
    return { synced: [] };
  }
}

export async function fetchSongMeaning(title: string, artist = ""): Promise<SongMeaning> {
  return apiJson(`/api/v1/lyrics/meaning${safeQuery({ title, artist })}`);
}

export async function fetchRadioTop(limit = 30): Promise<{ stations: RadioStation[]; error?: string }> {
  return apiJson(`/api/v1/radio/top${safeQuery({ limit })}`);
}

export async function searchRadioStations(q: string, tag = ""): Promise<{ stations: RadioStation[]; error?: string }> {
  return apiJson(`/api/v1/radio/search${safeQuery({ q, tag, limit: 30 })}`);
}

export async function fetchRadioFavorites(): Promise<{ favorites: RadioStation[] }> {
  return apiJson("/api/v1/radio/favorites");
}

export async function addRadioFavorite(station: RadioStation): Promise<{ favorites: RadioStation[] }> {
  return apiJson("/api/v1/radio/favorites", {
    method: "POST",
    body: JSON.stringify(station),
  });
}

export async function deleteRadioFavorite(stationuuid: string): Promise<{ favorites: RadioStation[] }> {
  return apiJson(`/api/v1/radio/favorites/${encodeURIComponent(stationuuid)}`, { method: "DELETE" });
}

export async function fetchCollectionDetail(item: MediaTrack): Promise<{ handled: boolean; result?: { tracks?: MediaTrack[]; title?: string; subtitle?: string; artwork?: string } }> {
  return apiJson("/api/v1/collection/detail", {
    method: "POST",
    body: JSON.stringify(item),
  });
}

export async function fetchVaultEntries(): Promise<{ entries: VaultEntryView[] }> {
  return apiJson("/api/v1/vault/entries");
}

export async function saveVaultEntry(provider: string, value: string): Promise<{ ok: boolean }> {
  return apiJson("/api/v1/vault/entries", {
    method: "POST",
    body: JSON.stringify({ provider, value }),
  });
}

export async function deleteVaultEntry(provider: string): Promise<{ ok: boolean }> {
  return apiJson(`/api/v1/vault/entries/${encodeURIComponent(provider)}`, { method: "DELETE" });
}

export async function submitProviderCookieLogin(provider: string, cookieValue: string): Promise<{ ok: boolean; error?: string }> {
  return apiJson("/api/v1/auth/provider-login/cookies", {
    method: "POST",
    body: JSON.stringify({ provider, cookie_value: cookieValue }),
  });
}

export async function clearMediaServerCache(): Promise<{ ok: boolean }> {
  return apiJson("/api/v1/cache/clear", { method: "POST" });
}

export async function mintSignedCastUrl(payload: { title: string; stream_url: string; artwork?: string }): Promise<{ url?: string; error?: string }> {
  return apiJson("/api/v1/cast/remote-url", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

export async function createPassQr(): Promise<{ uri?: string; qr_png_base64?: string }> {
  return apiJson("/api/v1/pass/qr");
}

export async function approveTvQrCode(userCode: string): Promise<{ ok: boolean }> {
  return apiJson("/api/v1/auth/tv-qr/approve", {
    method: "POST",
    body: JSON.stringify({ user_code: userCode }),
  });
}

export async function fetchMediaSettings(): Promise<Record<string, unknown>> {
  return apiJson("/api/v1/settings/media");
}

export async function updateMediaSettings(patch: Record<string, unknown>): Promise<{ ok: boolean }> {
  return apiJson("/api/v1/settings/media", {
    method: "POST",
    body: JSON.stringify(patch),
  });
}

export async function saveOfflineTrackBlob(track: MediaTrack, blob: Blob): Promise<boolean> {
  if (typeof navigator === "undefined" || !("storage" in navigator) || !navigator.storage.getDirectory) {
    return false;
  }
  const root = await navigator.storage.getDirectory();
  const dir = await root.getDirectoryHandle("media-hub-offline", { create: true });
  const safeId = track.id.replace(/[^a-zA-Z0-9_-]/g, "_").slice(0, 64);
  const fileHandle = await dir.getFileHandle(`${safeId}.audio`, { create: true });
  const writable = await fileHandle.createWritable();
  await writable.write(blob);
  await writable.close();
  return true;
}
