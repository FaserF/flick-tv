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

const STORAGE_KEY = "shl.nexscore.state.v1";

export const DEFAULT_PLAYERS: NexScorePlayer[] = [
  { id: "p-1", name: "Alex", color: "#38bdf8", wins: 3, gamesPlayed: 7 },
  { id: "p-2", name: "Sam", color: "#34d399", wins: 2, gamesPlayed: 6 },
  { id: "p-3", name: "Jamie", color: "#f59e0b", wins: 1, gamesPlayed: 5 },
  { id: "p-4", name: "Robin", color: "#a78bfa", wins: 1, gamesPlayed: 4 },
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
        id: "sd-fb-1",
        category: "WARM_UP",
        emoji: "🔵",
        sips: 2,
        minPlayers: 2,
        twoPlayerSafe: true,
        isVirus: false,
        adultOnly: true,
        tags: ["dares"],
        en: "{0}, name three blue things around you. Fail? Take 2 sips.",
        de: "{0}, nenne drei blaue Dinge in deiner Nähe. Fail? 2 Schlücke.",
      },
      {
        id: "sd-fb-2",
        category: "WILD_CARDS",
        emoji: "🏴‍☠️",
        sips: 3,
        minPlayers: 2,
        twoPlayerSafe: true,
        isVirus: true,
        adultOnly: true,
        tags: ["social", "dares"],
        en: "{0} must speak like a pirate for 3 rounds or take 3 sips.",
        de: "{0} muss 3 Runden wie ein Pirat sprechen oder 3 Schlücke trinken.",
      },
      {
        id: "sd-fb-3",
        category: "WARM_UP",
        emoji: "🌊",
        sips: 1,
        minPlayers: 3,
        twoPlayerSafe: false,
        isVirus: false,
        adultOnly: true,
        tags: ["social", "physical"],
        en: "Waterfall! {0} starts, everyone follows until the left neighbor stops.",
        de: "Wasserfall! {0} startet, alle folgen bis der linke Nachbar stoppt.",
      },
    ],
  },
  buzztap: {
    deck: "buzztap",
    adultOnly: true,
    cards: [
      {
        id: "bt-fb-1",
        category: "WARMUP",
        emoji: "📱",
        sips: 2,
        minPlayers: 2,
        twoPlayerSafe: true,
        adultOnly: true,
        en: "{0}, show the last photo you saved. Embarrassing? 2 sips.",
        de: "{0}, zeige dein zuletzt gespeichertes Foto. Peinlich? 2 Schlücke.",
      },
      {
        id: "bt-fb-2",
        category: "PARTY",
        emoji: "💃",
        sips: 3,
        minPlayers: 2,
        twoPlayerSafe: true,
        adultOnly: true,
        en: "{0}, show your best dance move. Nobody joins? 3 sips.",
        de: "{0}, zeig deinen besten Tanzmove. Niemand macht mit? 3 Schlücke.",
      },
    ],
  },
  factquest: {
    deck: "factquest",
    adultOnly: false,
    cards: [
      {
        id: "fq-fb-1",
        category: "RANDOM_FACTS",
        emoji: "🍯",
        sourceUrl: "https://www.nationalgeographic.com/animals/article/honey-never-spoils",
        en: "Honey never spoils.",
        de: "Honig verdirbt nie.",
        explanationEn: "Archaeologists found 3,000-year-old honey in Egyptian tombs that was still edible.",
        explanationDe: "Archäologen fanden 3.000 Jahre alten Honig in ägyptischen Gräbern, der noch essbar war.",
      },
      {
        id: "fq-fb-2",
        category: "RANDOM_FACTS",
        emoji: "🪐",
        sourceUrl: "https://www.nasa.gov/solar-system/planets/venus/",
        en: "A day on Venus is longer than a year on Venus.",
        de: "Ein Tag auf der Venus ist länger als ein Jahr auf der Venus.",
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
        id: "wq-fb-1",
        category: "DEEP_TALKS",
        emoji: "🧭",
        minPlayers: 1,
        ttsReady: true,
        en: "If you could go back in time, which moment would you relive?",
        de: "Wenn du in der Zeit zurückreisen könntest, welchen Moment würdest du noch mal erleben?",
      },
      {
        id: "wq-fb-2",
        category: "ROAD_CHALLENGES",
        emoji: "🚗",
        minPlayers: 1,
        ttsReady: true,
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

export async function fetchNexScoreStatus(): Promise<NexScoreStatus> {
  try {
    const res = await apiJson<Partial<NexScoreStatus>>("/api/v1/nexscore/status");
    return { online: true, ...res };
  } catch {
    return { online: false, decksAvailable: Object.keys(FALLBACK_DECKS), pdfReady: false };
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

export async function syncNexScoreState(
  payload: NexScoreSyncPayload,
): Promise<{ ok: boolean; offline: boolean; data?: NexScoreSyncPayload }> {
  saveLocalState(payload.players, payload.groups, payload.sessions);
  try {
    const data = await apiJson<NexScoreSyncPayload>("/api/v1/nexscore/sync", {
      method: "POST",
      body: JSON.stringify(payload),
    });
    return { ok: true, offline: false, data };
  } catch {
    return { ok: true, offline: true, data: payload };
  }
}

export async function createOrJoinRoom(input: {
  action: "create" | "join";
  code?: string;
  gameId: string;
  hostName: string;
}): Promise<NexScoreRoom> {
  try {
    const room = await apiJson<NexScoreRoom>("/api/v1/nexscore/rooms", {
      method: "POST",
      body: JSON.stringify(input),
    });
    if (room?.code) return room;
  } catch {
    // Offline local room fallback
  }
  const code = input.code?.trim().slice(0, 5) || String(10000 + Math.floor(Math.random() * 90000));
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
  sendState: (state: Record<string, unknown>) => void;
  close: () => void;
}

export function connectRoomSocket(
  roomCode: string,
  callbacks: {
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
  const url = `${proto}//${host}/api/v1/nexscore/rooms/${cleanCode}/ws`;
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
    sendState(state: Record<string, unknown>) {
      if (ws && ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify({ type: "state", room: cleanCode, state }));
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
  const resp = await fetch(apiUrl("/api/v1/nexscore/volleyball/pdf"), {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    credentials: "same-origin",
    body: JSON.stringify(match),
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
