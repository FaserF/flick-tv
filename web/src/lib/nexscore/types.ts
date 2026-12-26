// SPDX-License-Identifier: GPL-3.0-only

export type GameCategory = "scoreboard" | "digital" | "party_deck" | "sudoku";

export type ScoreboardId =
  | "volleyball"
  | "darts"
  | "table_tennis"
  | "skat"
  | "wizard"
  | "schafkopf"
  | "arschloch"
  | "kniffel"
  | "qwixx"
  | "romme"
  | "phase10";

export type DigitalGameId =
  | "wizard"
  | "schafkopf"
  | "arschloch"
  | "kniffel"
  | "qwixx"
  | "romme"
  | "phase10";

export type PartyDeckId = "sipdeck" | "buzztap" | "factquest" | "wayquest";

export type SudokuVariant = "standard" | "diagonal" | "hyper" | "mini6x6";
export type SudokuMode = "casual" | "timed" | "zen";
export type SudokuTheme = "glass" | "paper" | "neon" | "forest";

export interface NexScorePlayer {
  id: string;
  name: string;
  avatar?: string;
  color: string;
  isBot?: boolean;
  wins: number;
  gamesPlayed: number;
}

export interface NexScoreGroup {
  id: string;
  name: string;
  playerIds: string[];
  createdAt: string;
}

export interface NexScoreSession {
  id: string;
  gameId: string;
  gameTitle: string;
  category: GameCategory;
  startedAt: string;
  endedAt?: string;
  scores: Record<string, number>;
  winnerId?: string;
  roomCode?: string;
}

export interface LeaderboardEntry {
  playerId: string;
  name: string;
  color: string;
  wins: number;
  gamesPlayed: number;
  totalPoints: number;
  winRate: number;
}

export interface GameCatalogEntry {
  id: string;
  title: string;
  category: GameCategory;
  minPlayers: number;
  maxPlayers: number;
  description: string;
  scoreboardId?: ScoreboardId;
  digitalId?: DigitalGameId;
  deckId?: PartyDeckId;
  adultOnly?: boolean;
  tags: string[];
}

export interface NexScoreStatus {
  online: boolean;
  version?: string;
  decksAvailable?: string[];
  activeRooms?: number;
  pdfReady?: boolean;
}

export interface PartyCard {
  id: string;
  category: string;
  emoji?: string;
  sips?: number;
  minPlayers?: number;
  twoPlayerSafe?: boolean;
  isVirus?: boolean;
  adultOnly?: boolean;
  ttsReady?: boolean;
  tags?: string[];
  sourceUrl?: string;
  en: string;
  de: string;
  explanationEn?: string;
  explanationDe?: string;
}

export interface PartyDeckPayload {
  deck: PartyDeckId | string;
  adultOnly: boolean;
  ttsReady?: boolean;
  hydration?: {
    id: string;
    emoji?: string;
    en: string;
    de: string;
  };
  cards: PartyCard[];
}

export type VolleyballRulePreset = "dvv" | "bvv" | "beach";

export interface VolleyballHandSignal {
  id: number;
  titleEn: string;
  titleDe: string;
  gesture: string;
  referee: "first" | "second" | "both";
}

export interface VolleyballMatchState {
  preset: VolleyballRulePreset;
  teamA: string;
  teamB: string;
  pointsA: number;
  pointsB: number;
  setsA: number;
  setsB: number;
  setHistory: Array<{ a: number; b: number }>;
  timeoutsA: number;
  timeoutsB: number;
  serving: "A" | "B";
  sidesSwapped: boolean;
  captainSigA: string;
  captainSigB: string;
  refereeSig: string;
}

export interface NexScoreRoom {
  code: string;
  gameId: string;
  hostName: string;
  participants: string[];
  state?: Record<string, unknown>;
  createdAt: string;
  localOnly?: boolean;
}

export interface NexScoreSyncPayload {
  players: NexScorePlayer[];
  groups: NexScoreGroup[];
  sessions: NexScoreSession[];
  updatedAt: string;
}

export const SCOREBOARD_DEFINITIONS: Array<{
  id: ScoreboardId;
  title: string;
  minPlayers: number;
  maxPlayers: number;
  description: string;
  tags: string[];
}> = [
  { id: "volleyball", title: "Volleyball", minPlayers: 2, maxPlayers: 12, description: "DVV, BVV & Beach rules, side-switch, 14 hand signals & PDF sheet.", tags: ["sport", "pdf"] },
  { id: "darts", title: "Darts 301 / 501", minPlayers: 1, maxPlayers: 8, description: "Countdown scoring with double-out checkout suggestions.", tags: ["sport", "checkout"] },
  { id: "table_tennis", title: "Table Tennis", minPlayers: 2, maxPlayers: 4, description: "11-point sets with win-by-two & serve rotation indicator.", tags: ["sport", "fast"] },
  { id: "skat", title: "Skat", minPlayers: 3, maxPlayers: 4, description: "Classic Grand/Suit/Null bidding value scorer.", tags: ["cards", "classic"] },
  { id: "wizard", title: "Wizard", minPlayers: 3, maxPlayers: 6, description: "Bid vs. tricks (+20 exact, +10 per trick, -10 per diff).", tags: ["cards", "tricks"] },
  { id: "schafkopf", title: "Schafkopf", minPlayers: 4, maxPlayers: 4, description: "Bavarian Sauspiel, Wenz, Geier & Solo tariff tracker.", tags: ["cards", "bavaria"] },
  { id: "arschloch", title: "Arschloch", minPlayers: 3, maxPlayers: 8, description: "Round finishing rank rotation & points ladder.", tags: ["cards", "party"] },
  { id: "kniffel", title: "Kniffel", minPlayers: 1, maxPlayers: 8, description: "Upper bonus (+35 at 63) & lower combination totals.", tags: ["dice", "classic"] },
  { id: "qwixx", title: "Qwixx", minPlayers: 2, maxPlayers: 5, description: "4 color row triangular scoring, locks & -5 penalties.", tags: ["dice", "fast"] },
  { id: "romme", title: "Rommé", minPlayers: 2, maxPlayers: 6, description: "Round hand penalty tracker with Hand-Rommé double flag.", tags: ["cards", "classic"] },
  { id: "phase10", title: "Phase 10", minPlayers: 2, maxPlayers: 6, description: "Track phases 1–10 completion and leftover card penalties.", tags: ["cards", "family"] },
];

export const DIGITAL_GAME_DEFINITIONS: Array<{
  id: DigitalGameId;
  title: string;
  minPlayers: number;
  maxPlayers: number;
  description: string;
}> = [
  { id: "wizard", title: "Wizard (Digital + Bots)", minPlayers: 3, maxPlayers: 6, description: "Simulated bidding & trick-taking rounds against AI bots." },
  { id: "schafkopf", title: "Schafkopf (Digital + Bots)", minPlayers: 4, maxPlayers: 4, description: "4-player Sauspiel / Solo / Wenz bot simulator." },
  { id: "arschloch", title: "Arschloch (Digital + Bots)", minPlayers: 3, maxPlayers: 6, description: "Card-shedding ladder with automatic rank swap." },
  { id: "kniffel", title: "Kniffel (Digital + Bots)", minPlayers: 1, maxPlayers: 6, description: "5-dice roll, hold & combo auto-scorer vs bots." },
  { id: "qwixx", title: "Qwixx (Digital + Bots)", minPlayers: 2, maxPlayers: 5, description: "Colored dice roll & optimal row-cross AI." },
  { id: "romme", title: "Rommé (Digital + Bots)", minPlayers: 2, maxPlayers: 6, description: "Draw/meld/discard rounds with bot hand estimation." },
  { id: "phase10", title: "Phase 10 (Digital + Bots)", minPlayers: 2, maxPlayers: 6, description: "Progressive phase race against simulated opponents." },
];

export const PARTY_DECK_DEFINITIONS: Array<{
  id: PartyDeckId;
  title: string;
  adultOnly: boolean;
  ttsReady?: boolean;
  description: string;
}> = [
  { id: "sipdeck", title: "SipDeck", adultOnly: true, description: "18+ party deck with tags, intensity, 2P filter, Virus & Hydration cards." },
  { id: "buzztap", title: "BuzzTap", adultOnly: true, description: "Fast warmup, party, hot & extreme social challenges." },
  { id: "factquest", title: "FactQuest", adultOnly: false, description: "Curated trivia facts with explanations & verified source links." },
  { id: "wayquest", title: "WayQuest", adultOnly: false, ttsReady: true, description: "Road-trip prompts & deep talks with TTS read-aloud." },
];

export const NEXSCORE_CATALOG: GameCatalogEntry[] = [
  ...SCOREBOARD_DEFINITIONS.map((s) => ({
    id: `sb-${s.id}`,
    title: s.title,
    category: "scoreboard" as const,
    minPlayers: s.minPlayers,
    maxPlayers: s.maxPlayers,
    description: s.description,
    scoreboardId: s.id,
    tags: s.tags,
  })),
  ...DIGITAL_GAME_DEFINITIONS.map((d) => ({
    id: `dg-${d.id}`,
    title: d.title,
    category: "digital" as const,
    minPlayers: d.minPlayers,
    maxPlayers: d.maxPlayers,
    description: d.description,
    digitalId: d.id,
    tags: ["ai-bot", "digital"],
  })),
  ...PARTY_DECK_DEFINITIONS.map((p) => ({
    id: `pd-${p.id}`,
    title: p.title,
    category: "party_deck" as const,
    minPlayers: p.id === "factquest" || p.id === "wayquest" ? 1 : 2,
    maxPlayers: 16,
    description: p.description,
    deckId: p.id,
    adultOnly: p.adultOnly,
    tags: p.ttsReady ? ["tts", "cards"] : p.adultOnly ? ["18+", "party"] : ["facts", "family"],
  })),
  {
    id: "sudoku-suite",
    title: "Sudoku",
    category: "sudoku",
    minPlayers: 1,
    maxPlayers: 1,
    description: "Standard, Diagonal, Hyper & Mini 6x6 with 20-level campaign & share links.",
    tags: ["puzzle", "campaign"],
  },
];
