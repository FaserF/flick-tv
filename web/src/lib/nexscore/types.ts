// SPDX-License-Identifier: GPL-3.0-only

export type GameCategory = "scoreboard" | "digital" | "party_deck" | "sudoku";

export type ScoreboardId =
  | "volleyball"
  | "volleyball_beach"
  | "darts"
  | "wizard"
  | "schafkopf"
  | "arschloch"
  | "kniffel"
  | "qwixx"
  | "romme"
  | "phase10"
  | "generic";

export type DigitalGameId =
  | "wizard"
  | "schafkopf"
  | "arschloch"
  | "kniffel"
  | "qwixx"
  | "romme"
  | "phase10";

export type DigitalGameIdInput = DigitalGameId | `${DigitalGameId}_digital`;

export type PartyDeckId = "sipdeck" | "buzztap" | "factquest" | "wayquest";

export type SudokuVariant = "standard" | "diagonal" | "hyper" | "mini6x6";
export type SudokuMode = "classic" | "zen" | "timeAttack";
export type SudokuTheme = "aether" | "zen" | "midnight" | "cyberpunk";
export type SudokuDifficulty = "easy" | "medium" | "hard" | "expert";

export interface NexScorePlayer {
  id: string;
  name: string;
  avatar?: string;
  color: string;
  isBot?: boolean;
  wins: number;
  gamesPlayed: number;
  updated_at_ms?: number;
}

export interface NexScoreGroup {
  id: string;
  name: string;
  playerIds: string[];
  createdAt: string;
  updated_at_ms?: number;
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
  lowestWins?: boolean;
  roomCode?: string;
  updated_at_ms?: number;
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
  enabled?: boolean;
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
export type VolleyballStroke = Array<[number, number]>;

export interface VolleyballHandSignal {
  id: number;
  titleEn: string;
  titleDe: string;
  gesture: string;
  referee: "first" | "second" | "both";
}

export interface VolleyballSetRecord {
  a: number;
  b: number;
  timeoutsA?: number;
  timeoutsB?: number;
}

export interface VolleyballMatchState {
  preset: VolleyballRulePreset;
  teamA: string;
  teamB: string;
  pointsA: number;
  pointsB: number;
  setsA: number;
  setsB: number;
  setHistory: VolleyballSetRecord[];
  timeoutsA: number;
  timeoutsB: number;
  serving: "A" | "B";
  sidesSwapped: boolean;
  captainStrokesA: VolleyballStroke[];
  captainStrokesB: VolleyballStroke[];
  refereeStrokes: VolleyballStroke[];
}

export interface VolleyballPdfPayload {
  ruleset: "DVV" | "BVV" | "Beach";
  team_a: string;
  team_b: string;
  sets: Array<{
    set_number: number;
    score_a: number;
    score_b: number;
    timeouts_a: number;
    timeouts_b: number;
  }>;
  summary: {
    timeouts_a: number;
    timeouts_b: number;
    first_server: string;
  };
  signatures: {
    captain_a: VolleyballStroke[];
    captain_b: VolleyballStroke[];
    referee: VolleyballStroke[];
  };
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
  { id: "volleyball", title: "Volleyball", minPlayers: 2, maxPlayers: 12, description: "DVV Bo5 (25/15) & BVV (3×25), 14 hand signals & PDF sheet.", tags: ["sport", "pdf"] },
  { id: "volleyball_beach", title: "Beach Volleyball", minPlayers: 2, maxPlayers: 4, description: "Beach Bo3 (21/15) with side-switch every 7/5 pts & PDF sheet.", tags: ["sport", "beach"] },
  { id: "darts", title: "Darts 301 / 501", minPlayers: 1, maxPlayers: 8, description: "Countdown scoring with S/D/T darts & double-out checkout hints.", tags: ["sport", "checkout"] },
  { id: "wizard", title: "Wizard", minPlayers: 3, maxPlayers: 6, description: "Per-player bids vs. tricks (+20 exact, +10/trick, -10/diff).", tags: ["cards", "tricks"] },
  { id: "schafkopf", title: "Schafkopf", minPlayers: 4, maxPlayers: 4, description: "Bavarian Sauspiel, Wenz, Geier, Solo & Ramsch zero-sum tracker.", tags: ["cards", "bavaria"] },
  { id: "arschloch", title: "Arschloch", minPlayers: 3, maxPlayers: 8, description: "Rank role picker & card-exchange prompts between rounds.", tags: ["cards", "party"] },
  { id: "kniffel", title: "Kniffel", minPlayers: 1, maxPlayers: 8, description: "Full 13-category scorecard with upper +35 bonus at >= 63.", tags: ["dice", "classic"] },
  { id: "qwixx", title: "Qwixx", minPlayers: 2, maxPlayers: 5, description: "4 clickable color rows, locks (5+), misthrows (-5) & triangular sum.", tags: ["dice", "fast"] },
  { id: "romme", title: "Rommé", minPlayers: 2, maxPlayers: 6, description: "Leftover hand pts tracker with Hand-Rommé ×2 flag.", tags: ["cards", "classic"] },
  { id: "phase10", title: "Phase 10", minPlayers: 2, maxPlayers: 6, description: "Track phases 1–10 completion and leftover card penalties.", tags: ["cards", "family"] },
  { id: "generic", title: "Generic", minPlayers: 1, maxPlayers: 16, description: "Custom delta scorer with target score & lowest-wins toggle.", tags: ["custom", "flex"] },
];

export const DIGITAL_GAME_DEFINITIONS: Array<{
  id: DigitalGameId;
  title: string;
  minPlayers: number;
  maxPlayers: number;
  description: string;
}> = [
  { id: "wizard", title: "Wizard (Digital + Bots)", minPlayers: 3, maxPlayers: 6, description: "Real 60-card deck, bidding & trick-taking vs AI bots." },
  { id: "schafkopf", title: "Schafkopf (Digital + Bots)", minPlayers: 4, maxPlayers: 4, description: "32-card Bavarian deck, contracts & zero-sum trick play." },
  { id: "arschloch", title: "Arschloch (Digital + Bots)", minPlayers: 3, maxPlayers: 6, description: "Real card-shedding hands with rank ladder." },
  { id: "kniffel", title: "Kniffel (Digital + Bots)", minPlayers: 1, maxPlayers: 6, description: "5-dice roll, hold & 13-category scoring vs bots." },
  { id: "qwixx", title: "Qwixx (Digital + Bots)", minPlayers: 2, maxPlayers: 5, description: "6 colored dice & real clickable row-cross play." },
  { id: "romme", title: "Rommé (Digital + Bots)", minPlayers: 2, maxPlayers: 6, description: "52-card draw/meld/discard hands vs AI bots." },
  { id: "phase10", title: "Phase 10 (Digital + Bots)", minPlayers: 2, maxPlayers: 6, description: "Real numbered deck & Phase 1–10 objective race." },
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
    description: "Standard, Diagonal, Hyper & Mini 6x6 with daily puzzles, creator & share codes.",
    tags: ["puzzle", "campaign"],
  },
];
