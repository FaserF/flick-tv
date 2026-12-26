// SPDX-License-Identifier: GPL-3.0-only
import { apiJson, apiUrl } from "../api";
import type {
  NexScoreGroup,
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

const STORAGE_KEY = "shl.nexscore.state.v1";

export const DEFAULT_PLAYERS: NexScorePlayer[] = [
  { id: "p-1", name: "Alex", color: "#38bdf8", wins: 0, gamesPlayed: 0 },
  { id: "p-2", name: "Sam", color: "#34d399", wins: 0, gamesPlayed: 0 },
  { id: "p-3", name: "Jamie", color: "#f59e0b", wins: 0, gamesPlayed: 0 },
  { id: "p-4", name: "Robin", color: "#a78bfa", wins: 0, gamesPlayed: 0 },
];

export const FALLBACK_DECKS: Record<PartyDeckId, PartyDeckPayload> = {
  sipdeck: {
    deck: "sipdeck",
    adultOnly: true,
    hydration: {
      id: "hydration",
      emoji: "💧",
      en: "Stay Hydrated! Everyone drinks a big glass of water.",
      de: "Hydratisieren! Alle trinken ein großes Glas Wasser.",
    },
    cards: [
      {
        id: "sd-fb-1", category: "WARM_UP", emoji: "🔵", sips: 2, minPlayers: 2, twoPlayerSafe: true, isVirus: false, adultOnly: true, tags: ["dares"],
        en: "{0}, name three blue things around you. Fail? Take 2 sips.",
        de: "{0}, nenne drei blaue Dinge in deiner Nähe. Fail? 2 Schlücke.",
      },
      {
        id: "sd-fb-2", category: "WILD_CARDS", emoji: "🏴‍☠️", sips: 3, minPlayers: 2, twoPlayerSafe: true, isVirus: true, adultOnly: true, tags: ["social", "dares"],
        en: "{0} must speak like a pirate for 3 rounds or take 3 sips.",
        de: "{0} muss 3 Runden wie ein Pirat sprechen oder 3 Schlücke trinken.",
      },
      {
        id: "sd-fb-3", category: "WARM_UP", emoji: "🌊", sips: 1, minPlayers: 3, twoPlayerSafe: false, isVirus: false, adultOnly: true, tags: ["social", "physical"],
        en: "Waterfall! {0} starts, everyone follows until {1} stops.",
        de: "Wasserfall! {0} startet, alle folgen bis {1} stoppt.",
      },
    ],
  },
  buzztap: {
    deck: "buzztap",
    adultOnly: true,
    cards: [
      {
        id: "bt-fb-1", category: "WARMUP", emoji: "📱", sips: 2, minPlayers: 2, twoPlayerSafe: true, adultOnly: true, tags: ["social"],
        en: "{0}, show the last photo you saved. Embarrassing? 2 sips.",
        de: "{0}, zeige dein zuletzt gespeichertes Foto. Peinlich? 2 Schlücke.",
      },
      {
        id: "bt-fb-2", category: "PARTY", emoji: "💃", sips: 3, minPlayers: 2, twoPlayerSafe: true, adultOnly: true, tags: ["physical"],
        en: "{0}, show your best dance move with {1}. Nobody joins? 3 sips.",
        de: "{0}, zeig deinen besten Tanzmove mit {1}. Niemand macht mit? 3 Schlücke.",
      },
    ],
  },
  factquest: {
    deck: "factquest",
    adultOnly: false,
    cards: [
      {
        id: "fq-fb-1", category: "RANDOM_FACTS", emoji: "🍯", tags: ["science"],
        sourceUrl: "https://www.nationalgeographic.com/animals/article/honey-never-spoils",
        en: "Honey never spoils.", de: "Honig verdirbt nie.",
        explanationEn: "Archaeologists found 3,000-year-old honey in Egyptian tombs that was still edible.",
        explanationDe: "Archäologen fanden 3.000 Jahre alten Honig in ägyptischen Gräbern, der noch essbar war.",
      },
      {
        id: "fq-fb-2", category: "SPACE", emoji: "🪐", tags: ["space"],
        sourceUrl: "https://www.nasa.gov/solar-system/planets/venus/",
        en: "A day on Venus is longer than a year on Venus.", de: "Ein Tag auf der Venus ist länger als ein Jahr auf der Venus.",
        explanationEn: "Venus takes 243 Earth days to rotate once and 225 Earth days to orbit the Sun.",
        explanationDe: "Die Venus braucht 243 Erdtage für eine Drehung und 225 Tage für einen Umlauf.",
      },
    ],
  },
  wayquest: {
    deck: "wayquest",
    adultOnly: false,
    ttsReady: true,
    cards: [
      {
        id: "wq-fb-1", category: "DEEP_TALKS", emoji: "🧭", minPlayers: 1, ttsReady: true, tags: ["reflection"],
        en: "If you could go back in time, which moment would you relive?",
        de: "Wenn du in der Zeit zurückreisen könntest, welchen Moment würdest du noch mal erleben?",
      },
      {
        id: "wq-fb-2", category: "ROAD_CHALLENGES", emoji: "🚗", minPlayers: 1, ttsReady: true, tags: ["travel"],
        en: "First one to spot a yellow car picks the next song!",
        de: "Wer zuerst ein gelbes Auto sieht, darf das nächste Lied wählen!",
      },
    ],
  },
};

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
): void {
  try {
    if (typeof localStorage === "undefined") return;
    const payload: NexScoreSyncPayload = { players, groups, sessions, updatedAt: new Date().toISOString() };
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
}

export async function fetchNexScoreStatus(): Promise<NexScoreStatus> {
  try {
    const res = await apiJson<ServerStatusShape>("/api/v1/nexscore/status");
    const isEnabled = res.enabled === false ? false : (res.enabled === true || res.online === true);
    return {
      online: isEnabled,
      enabled: isEnabled,
      version: res.version,
      decksAvailable: res.decks ?? res.decksAvailable ?? Object.keys(FALLBACK_DECKS),
      activeRooms: res.active_rooms ?? res.activeRooms ?? 0,
      pdfReady: res.pdfReady ?? Boolean(res.pdf_engine),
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

export async function fetchPartyDeck(deckId: PartyDeckId): Promise<{ payload: PartyDeckPayload; offline: boolean }> {
  try {
    const res = await apiJson<PartyDeckPayload>(`/api/v1/nexscore/decks/${encodeURIComponent(deckId)}`);
    if (res && Array.isArray(res.cards) && res.cards.length > 0) {
      return { payload: res, offline: false };
    }
  } catch {
    // Fallback below
  }
  return { payload: FALLBACK_DECKS[deckId], offline: true };
}

interface ServerSyncResponse {
  ok?: boolean;
  data?: {
    players?: NexScorePlayer[];
    groups?: NexScoreGroup[];
    sessions?: NexScoreSession[];
  };
  players?: NexScorePlayer[];
  groups?: NexScoreGroup[];
  sessions?: NexScoreSession[];
  updatedAt?: string;
}

export async function syncNexScoreState(
  payload: NexScoreSyncPayload,
): Promise<{ ok: boolean; offline: boolean; data?: NexScoreSyncPayload }> {
  const nowMs = Date.now();
  const stamped = {
    players: payload.players.map((p) => ({ ...p, updated_at_ms: p.updated_at_ms ?? nowMs })),
    groups: payload.groups.map((g) => ({ ...g, updated_at_ms: g.updated_at_ms ?? nowMs })),
    sessions: payload.sessions.map((s) => ({ ...s, updated_at_ms: s.updated_at_ms ?? nowMs })),
    updatedAt: new Date(nowMs).toISOString(),
  };
  saveLocalState(stamped.players, stamped.groups, stamped.sessions);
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
      updatedAt: res?.updatedAt ?? new Date().toISOString(),
    };
    saveLocalState(merged.players, merged.groups, merged.sessions);
    return { ok: true, offline: false, data: merged };
  } catch {
    return { ok: true, offline: true, data: stamped };
  }
}

interface ServerRoomShape {
  code?: string;
  game_type?: string;
  gameId?: string;
  host_name?: string;
  hostName?: string;
  players?: Array<{ name?: string; id?: string }>;
  participants?: string[];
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
    gameId: raw.game_type ?? raw.gameId ?? fallbackGameId,
    hostName: raw.host_name ?? raw.hostName ?? fallbackHost,
    participants,
    state: raw.state,
    createdAt: raw.created_at ?? raw.createdAt ?? new Date().toISOString(),
  };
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
    createdAt: new Date().toISOString(),
    localOnly: true,
  };
}

export interface RoomSocketHandle {
  sendState: (state: Record<string, unknown>, replace?: boolean) => void;
  close: () => void;
}

export function connectRoomSocket(
  roomCode: string,
  callbacks: {
    playerName?: string;
    onOpen?: () => void;
    onClose?: () => void;
    onMessage?: (msg: Record<string, unknown>) => void;
    onError?: () => void;
  },
): RoomSocketHandle {
  const cleanCode = roomCode.replace(/[^0-9A-Za-z]/g, "").slice(0, 5);
  if (typeof WebSocket === "undefined" || !cleanCode) {
    callbacks.onError?.();
    return { sendState: () => {}, close: () => {} };
  }
  const proto = typeof window !== "undefined" && window.location.protocol === "https:" ? "wss:" : "ws:";
  const host = typeof window !== "undefined" ? window.location.host : "localhost";
  const qs = callbacks.playerName ? `?player_name=${encodeURIComponent(callbacks.playerName)}` : "";
  const url = `${proto}//${host}/api/v1/nexscore/rooms/${cleanCode}/ws${qs}`;
  let ws: WebSocket | null = null;
  try {
    ws = new WebSocket(url);
    ws.onopen = () => callbacks.onOpen?.();
    ws.onclose = () => callbacks.onClose?.();
    ws.onerror = () => callbacks.onError?.();
    ws.onmessage = (ev) => {
      try {
        const parsed = JSON.parse(String(ev.data)) as Record<string, unknown>;
        callbacks.onMessage?.(parsed);
      } catch {
        // Ignore malformed frame
      }
    };
  } catch {
    callbacks.onError?.();
  }
  return {
    sendState(state: Record<string, unknown>, replace = false) {
      if (ws && ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify({ type: "state_update", state, replace }));
      }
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
  if (!resp.ok) {
    throw new Error(`HTTP ${resp.status}`);
  }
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
