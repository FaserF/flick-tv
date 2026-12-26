// SPDX-License-Identifier: GPL-3.0-only
import { apiJson, apiUrl } from "../api";
import type {
  NexScoreActiveSave,
  NexScoreGroup,
  NexScoreOptions,
  NexScorePlayer,
  NexScoreRoom,
  NexScoreSession,
  NexScoreStatus,
  NexScoreSyncPayload,
  PartyDeckId,
  PartyDeckPayload,
  VolleyballMatchState,
} from "./types";
import { buildVolleyballPdfPayload } from "./volleyball";
import { FALLBACK_DECKS } from "./fallbackDecks";

export { FALLBACK_DECKS };

const STORAGE_KEY = "shl.nexscore.state.v1";

export const DEFAULT_PLAYERS: NexScorePlayer[] = [
  { id: "p-1", name: "Alex", color: "#38bdf8", wins: 0, gamesPlayed: 0 },
  { id: "p-2", name: "Sam", color: "#34d399", wins: 0, gamesPlayed: 0 },
  { id: "p-3", name: "Jamie", color: "#f59e0b", wins: 0, gamesPlayed: 0 },
  { id: "p-4", name: "Robin", color: "#a78bfa", wins: 0, gamesPlayed: 0 },
];

export function loadLocalState(): NexScoreSyncPayload {
  try {
    if (typeof localStorage === "undefined") {
      return { players: DEFAULT_PLAYERS, groups: [], sessions: [], updatedAt: new Date().toISOString() };
    }
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) {
      return { players: DEFAULT_PLAYERS, groups: [], sessions: [], updatedAt: new Date().toISOString() };
    }
    const parsed = JSON.parse(raw) as Partial<NexScoreSyncPayload>;
    return {
      players: Array.isArray(parsed.players) && parsed.players.length > 0 ? parsed.players : DEFAULT_PLAYERS,
      groups: Array.isArray(parsed.groups) ? parsed.groups : [],
      sessions: Array.isArray(parsed.sessions) ? parsed.sessions : [],
      active_saves: Array.isArray(parsed.active_saves) ? parsed.active_saves : undefined,
      sudoku_stats: parsed.sudoku_stats && typeof parsed.sudoku_stats === "object" ? parsed.sudoku_stats : undefined,
      updatedAt: typeof parsed.updatedAt === "string" ? parsed.updatedAt : new Date().toISOString(),
    };
  } catch {
    return { players: DEFAULT_PLAYERS, groups: [], sessions: [], updatedAt: new Date().toISOString() };
  }
}

export function saveLocalState(
  players: NexScorePlayer[],
  groups: NexScoreGroup[],
  sessions: NexScoreSession[],
  extra?: { active_saves?: NexScoreActiveSave[]; sudoku_stats?: Record<string, unknown> },
): void {
  try {
    if (typeof localStorage === "undefined") return;
    const payload: NexScoreSyncPayload = {
      players,
      groups,
      sessions,
      active_saves: extra?.active_saves,
      sudoku_stats: extra?.sudoku_stats,
      updatedAt: new Date().toISOString(),
    };
    localStorage.setItem(STORAGE_KEY, JSON.stringify(payload));
  } catch {
    // Ignore storage quota errors
  }
}

interface ServerStatusShape {
  enabled?: boolean;
  online?: boolean;
  version?: string;
  decks?: string[];
  decksAvailable?: string[];
  active_rooms?: number;
  activeRooms?: number;
  pdf_engine?: string;
  pdfReady?: boolean;
  options?: Partial<NexScoreOptions>;
  gamification_enabled?: boolean;
}

export async function fetchNexScoreStatus(): Promise<NexScoreStatus> {
  try {
    const res = await apiJson<ServerStatusShape>("/api/v1/nexscore/status");
    const isEnabled = res.enabled === false ? false : res.enabled === true || res.online === true;
    const options: NexScoreOptions | undefined = res.options
      ? {
          adult_mode_enabled: Boolean(res.options.adult_mode_enabled),
          default_language: res.options.default_language === "de" ? "de" : "en",
          enable_tts: res.options.enable_tts ?? true,
          enable_multiplayer_sync: res.options.enable_multiplayer_sync ?? true,
          hub_ws_url: String(res.options.hub_ws_url ?? ""),
          gamification_enabled: res.options.gamification_enabled ?? true,
        }
      : undefined;
    return {
      online: isEnabled,
      enabled: isEnabled,
      version: res.version,
      decksAvailable: res.decks ?? res.decksAvailable ?? Object.keys(FALLBACK_DECKS),
      activeRooms: res.active_rooms ?? res.activeRooms ?? 0,
      pdfReady: res.pdfReady ?? Boolean(res.pdf_engine),
      options,
      gamificationEnabled: res.gamification_enabled ?? options?.gamification_enabled ?? true,
    };
  } catch {
    return { online: false, enabled: false, decksAvailable: Object.keys(FALLBACK_DECKS), pdfReady: false, activeRooms: 0 };
  }
}

export async function fetchNexScoreDecks(): Promise<string[]> {
  try {
    const res = await apiJson<{ decks?: Array<string | { id: string }> }>("/api/v1/nexscore/decks");
    if (Array.isArray(res.decks) && res.decks.length > 0) {
      return res.decks.map((d) => (typeof d === "string" ? d : d.id));
    }
  } catch {
    // Offline fallback
  }
  return Object.keys(FALLBACK_DECKS);
}

export async function fetchPartyDeck(
  deckId: PartyDeckId,
  opts?: { includeAdult?: boolean; lang?: "en" | "de" },
): Promise<{ payload: PartyDeckPayload; offline: boolean }> {
  const qs = new URLSearchParams();
  if (opts?.includeAdult !== undefined) qs.set("include_adult", String(opts.includeAdult));
  if (opts?.lang) qs.set("lang", opts.lang);
  const query = qs.toString() ? `?${qs.toString()}` : "";
  try {
    const res = await apiJson<PartyDeckPayload>(`/api/v1/nexscore/decks/${encodeURIComponent(deckId)}${query}`);
    if (res && Array.isArray(res.cards) && res.cards.length > 0) {
      return { payload: res, offline: false };
    }
  } catch {
    // Fallback below
  }
  const fb = FALLBACK_DECKS[deckId];
  const cards = opts?.includeAdult === false ? fb.cards.filter((c) => !c.adultOnly) : fb.cards;
  return { payload: { ...fb, cards }, offline: true };
}

interface ServerSyncResponse {
  ok?: boolean;
  data?: Partial<NexScoreSyncPayload>;
  players?: NexScorePlayer[];
  groups?: NexScoreGroup[];
  sessions?: NexScoreSession[];
  active_saves?: NexScoreActiveSave[];
  sudoku_stats?: Record<string, unknown>;
  gamification?: Record<string, unknown>[];
  updatedAt?: string;
}

export async function syncNexScoreState(
  payload: NexScoreSyncPayload,
): Promise<{ ok: boolean; offline: boolean; data?: NexScoreSyncPayload }> {
  const nowMs = Date.now();
  const stamped: NexScoreSyncPayload = {
    players: payload.players.map((p) => ({ ...p, updated_at_ms: p.updated_at_ms ?? nowMs })),
    groups: payload.groups.map((g) => ({ ...g, updated_at_ms: g.updated_at_ms ?? nowMs })),
    sessions: payload.sessions.map((s) => ({ ...s, updated_at_ms: s.updated_at_ms ?? nowMs })),
    active_saves: payload.active_saves?.map((sv) => ({ ...sv, updated_at_ms: sv.updated_at_ms ?? nowMs })),
    sudoku_stats: payload.sudoku_stats,
    leaderboards: payload.leaderboards,
    gamification: payload.gamification,
    updatedAt: new Date(nowMs).toISOString(),
  };
  saveLocalState(stamped.players, stamped.groups, stamped.sessions, {
    active_saves: stamped.active_saves,
    sudoku_stats: stamped.sudoku_stats,
  });
  try {
    const res = await apiJson<ServerSyncResponse>("/api/v1/nexscore/sync", {
      method: "POST",
      body: JSON.stringify(stamped),
    });
    const inner = res?.data ?? res;
    const merged: NexScoreSyncPayload = {
      players: Array.isArray(inner?.players) && inner.players.length > 0 ? inner.players : stamped.players,
      groups: Array.isArray(inner?.groups) ? inner.groups : stamped.groups,
      sessions: Array.isArray(inner?.sessions) ? inner.sessions : stamped.sessions,
      active_saves: Array.isArray(inner?.active_saves) ? inner.active_saves : stamped.active_saves,
      sudoku_stats: inner?.sudoku_stats ?? stamped.sudoku_stats,
      gamification: Array.isArray(inner?.gamification) ? inner.gamification : stamped.gamification,
      updatedAt: res?.updatedAt ?? new Date().toISOString(),
    };
    saveLocalState(merged.players, merged.groups, merged.sessions, {
      active_saves: merged.active_saves,
      sudoku_stats: merged.sudoku_stats,
    });
    return { ok: true, offline: false, data: merged };
  } catch {
    return { ok: true, offline: true, data: stamped };
  }
}

export async function deleteSyncRecord(
  collection: "players" | "groups" | "sessions" | "active_saves",
  itemId: string,
  updatedAtMs = Date.now(),
): Promise<boolean> {
  try {
    await apiJson(`/api/v1/nexscore/sync/${encodeURIComponent(collection)}/${encodeURIComponent(itemId)}?updated_at_ms=${updatedAtMs}`, {
      method: "DELETE",
    });
    return true;
  } catch {
    return false;
  }
}

interface ServerRoomShape {
  code?: string;
  game_type?: string;
  game_id?: string;
  gameId?: string;
  host_id?: string;
  hostId?: string;
  host_name?: string;
  hostName?: string;
  version?: number;
  locked_clients?: string[];
  players?: Array<{ name?: string; id?: string }>;
  participants?: string[];
  player_count?: number;
  connected_count?: number;
  state?: Record<string, unknown>;
  created_at?: string;
  createdAt?: string;
}

function normalizeRoom(raw: ServerRoomShape, fallbackGameId: string, fallbackHost: string): NexScoreRoom {
  const participants = Array.isArray(raw.participants)
    ? raw.participants
    : Array.isArray(raw.players)
      ? raw.players.map((p) => p.name ?? p.id ?? "Player")
      : [fallbackHost || "Host"];
  return {
    code: String(raw.code ?? ""),
    gameId: raw.game_id ?? raw.game_type ?? raw.gameId ?? fallbackGameId,
    hostId: raw.host_id ?? raw.hostId,
    hostName: raw.host_name ?? raw.hostName ?? fallbackHost,
    participants,
    playerCount: raw.player_count ?? participants.length,
    connectedCount: raw.connected_count ?? 0,
    version: typeof raw.version === "number" ? raw.version : 1,
    lockedClients: Array.isArray(raw.locked_clients) ? raw.locked_clients.map(String) : [],
    state: raw.state,
    createdAt: raw.created_at ?? raw.createdAt ?? new Date().toISOString(),
  };
}

export async function listRooms(): Promise<NexScoreRoom[]> {
  try {
    const res = await apiJson<{ rooms?: ServerRoomShape[] }>("/api/v1/nexscore/rooms");
    if (!Array.isArray(res?.rooms)) return [];
    return res.rooms.map((r) => normalizeRoom(r, r.game_type ?? "generic", r.host_name ?? "Host"));
  } catch {
    return [];
  }
}

export async function deleteRoom(code: string): Promise<boolean> {
  try {
    await apiJson(`/api/v1/nexscore/rooms/${encodeURIComponent(code)}`, { method: "DELETE" });
    return true;
  } catch {
    return false;
  }
}

export async function createOrJoinRoom(input: {
  action: "create" | "join";
  code?: string;
  gameId: string;
  hostName: string;
}): Promise<NexScoreRoom> {
  const cleanCode = (input.code ?? "").replace(/[^0-9A-Za-z]/g, "").toUpperCase().slice(0, 5);
  try {
    const endpoint =
      input.action === "join" && cleanCode
        ? `/api/v1/nexscore/rooms/${encodeURIComponent(cleanCode)}/join`
        : "/api/v1/nexscore/rooms";
    const body =
      input.action === "join"
        ? { player_name: input.hostName || "Player" }
        : { game_type: input.gameId, host_name: input.hostName || "Host" };
    const res = await apiJson<{ ok?: boolean; room?: ServerRoomShape } & ServerRoomShape>(endpoint, {
      method: "POST",
      body: JSON.stringify(body),
    });
    const unwrapped = res?.room ?? res;
    if (unwrapped?.code) {
      return normalizeRoom(unwrapped, input.gameId, input.hostName);
    }
  } catch {
    // Offline local room fallback
  }
  const code = cleanCode || String(10000 + Math.floor(Math.random() * 90000));
  return {
    code,
    gameId: input.gameId,
    hostName: input.hostName || "Host",
    participants: [input.hostName || "Host"],
    version: 1,
    lockedClients: [],
    createdAt: new Date().toISOString(),
    localOnly: true,
  };
}

export interface RoomSocketHandle {
  sendState: (state: Record<string, unknown>, opts?: { replace?: boolean; lockedClients?: string[]; gameId?: string; version?: number }) => void;
  sendSudokuClaim: (claim: { cell: number; row?: number; col?: number; value?: number | null; release?: boolean }) => void;
  sendEvent: (event: string, payload?: Record<string, unknown>) => void;
  close: () => void;
}

export function connectRoomSocket(
  roomCode: string,
  callbacks: {
    playerName?: string;
    playerId?: string;
    hubWsUrl?: string;
    onOpen?: () => void;
    onClose?: () => void;
    onMessage?: (msg: Record<string, unknown>) => void;
    onError?: () => void;
  },
): RoomSocketHandle {
  const cleanCode = roomCode.replace(/[^0-9A-Za-z]/g, "").slice(0, 5);
  if (typeof WebSocket === "undefined" || !cleanCode) {
    callbacks.onError?.();
    return { sendState: () => {}, sendSudokuClaim: () => {}, sendEvent: () => {}, close: () => {} };
  }
  const proto = typeof window !== "undefined" && window.location.protocol === "https:" ? "wss:" : "ws:";
  const host = typeof window !== "undefined" ? window.location.host : "localhost";
  const qs = new URLSearchParams();
  if (callbacks.playerName) qs.set("player_name", callbacks.playerName);
  if (callbacks.playerId) qs.set("player_id", callbacks.playerId);
  const query = qs.toString() ? `?${qs.toString()}` : "";
  const base = callbacks.hubWsUrl ? callbacks.hubWsUrl.replace(/\/$/, "") : `${proto}//${host}`;
  const url = `${base}/api/v1/nexscore/rooms/${cleanCode}/ws${query}`;
  let ws: WebSocket | null = null;
  try {
    ws = new WebSocket(url);
    ws.onopen = () => callbacks.onOpen?.();
    ws.onclose = () => callbacks.onClose?.();
    ws.onerror = () => callbacks.onError?.();
    ws.onmessage = (ev) => {
      try {
        callbacks.onMessage?.(JSON.parse(String(ev.data)) as Record<string, unknown>);
      } catch {
        // Ignore malformed frame
      }
    };
  } catch {
    callbacks.onError?.();
  }
  const sendJson = (obj: Record<string, unknown>) => {
    if (ws && ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(obj));
    }
  };
  return {
    sendState(state, opts) {
      sendJson({
        type: "state_update",
        state,
        replace: Boolean(opts?.replace),
        locked_clients: opts?.lockedClients,
        game_id: opts?.gameId,
        version: opts?.version,
      });
    },
    sendSudokuClaim(claim) {
      sendJson({ type: "sudoku_cell_claim", ...claim });
    },
    sendEvent(event, payload = {}) {
      sendJson({ type: "event", event, payload });
    },
    close() {
      ws?.close();
    },
  };
}

export async function exportVolleyballPdf(match: VolleyballMatchState): Promise<{
  ok: boolean;
  filename: string;
  blob?: Blob;
  offline?: boolean;
}> {
  const payload = buildVolleyballPdfPayload(match);
  const resp = await fetch(apiUrl("/api/v1/nexscore/volleyball/pdf"), {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    credentials: "same-origin",
    body: JSON.stringify(payload),
  });
  if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
  const blob = await resp.blob();
  const filename = `volleyball-${match.preset}-${new Date().toISOString().slice(0, 10)}.pdf`;
  if (typeof URL !== "undefined" && typeof URL.createObjectURL === "function" && typeof document !== "undefined") {
    const href = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = href;
    a.download = filename;
    a.click();
    window.setTimeout(() => URL.revokeObjectURL(href), 1000);
  }
  return { ok: true, filename, blob };
}
