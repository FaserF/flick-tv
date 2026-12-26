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
export type SudokuMultiplayerMode = "solo" | "coop" | "vs_bots";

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
  durationSeconds?: number;
  scores: Record<string, number>;
  winnerId?: string;
  lowestWins?: boolean;
  roomCode?: string;
  difficulty?: string;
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

export interface NexScoreOptions {
  adult_mode_enabled: boolean;
  default_language: "en" | "de";
  enable_tts: boolean;
  enable_multiplayer_sync: boolean;
  hub_ws_url: string;
  gamification_enabled: boolean;
}

export interface NexScoreStatus {
  online: boolean;
  enabled?: boolean;
  version?: string;
  decksAvailable?: string[];
  activeRooms?: number;
  pdfReady?: boolean;
  options?: NexScoreOptions;
  gamificationEnabled?: boolean;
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
  rosterA?: string[];
  rosterB?: string[];
  pointsA: number;
  pointsB: number;
  setsA: number;
  setsB: number;
  setHistory: VolleyballSetRecord[];
  timeoutsA: number;
  timeoutsB: number;
  serving: "A" | "B";
  sidesSwapped: boolean;
  earlyFinished?: boolean;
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
  hostId?: string;
  hostName: string;
  participants: string[];
  playerCount?: number;
  connectedCount?: number;
  version?: number;
  lockedClients?: string[];
  state?: Record<string, unknown>;
  createdAt: string;
  localOnly?: boolean;
}

export interface NexScoreActiveSave {
  id: string;
  gameId: string;
  title: string;
  category: GameCategory;
  savedAt: string;
  state: Record<string, unknown>;
  updated_at_ms?: number;
}

export interface NexScoreSyncPayload {
  players: NexScorePlayer[];
  groups: NexScoreGroup[];
  sessions: NexScoreSession[];
  active_saves?: NexScoreActiveSave[];
  sudoku_stats?: Record<string, unknown>;
  leaderboards?: Record<string, unknown>[];
  gamification?: Record<string, unknown>[];
  updatedAt: string;
}

export interface GamificationAchievement {
  id: string;
  title: string;
  description: string;
  category: string;
  difficulty: string;
  rarity: string;
  exp_reward: number;
  threshold?: number | null;
  stat_key?: string | null;
  game_id?: string | null;
  secret?: boolean;
  unlocked: boolean;
  unlocked_at?: string | null;
  current_value?: number;
  progress_pct?: number;
}

export interface GamificationQuest {
  id: string;
  title: string;
  description: string;
  target_stat: string;
  target_value: number;
  exp_reward: number;
  current_value: number;
  completed: boolean;
  progress_pct: number;
}

export interface GamificationCosmetic {
  id: string;
  label: string;
  rarity: string;
  min_level?: number;
  achievement_id?: string;
}

export interface GamificationPrivacy {
  gamification_enabled: boolean;
  leaderboard_opted_in: boolean;
  show_stats: boolean;
}

export interface GamificationProfile {
  player_id: string;
  display_name: string;
  xp: number;
  level: number;
  max_achievable_level: number;
  level_progress: {
    current_min_xp: number;
    next_level_xp: number;
    progress_pct: number;
    level_ups_today: number;
    daily_cap: number;
  };
  play_streak: { current: number; best: number; last_date: string };
  win_streak: { current: number; best: number; last_win_at: string };
  stats: Record<string, unknown>;
  privacy: GamificationPrivacy;
  cosmetics: {
    selected_title: string;
    selected_frame: string;
    selected_avatar: string;
  };
  daily_quests: GamificationQuest[];
  daily_quests_date: string;
  unlocked_count: number;
  total_achievements: number;
  achievements: GamificationAchievement[];
  unlocked_titles: GamificationCosmetic[];
  all_titles_count: number;
  unlocked_frames: GamificationCosmetic[];
  all_frames_count: number;
  processed_session_ids?: string[];
  unlocked_achievements?: Record<string, string>;
  updated_at_ms?: number;
}

export interface GamificationSessionAward {
  xp_gained: number;
  xp_total: number;
  breakdown: {
    category: string;
    base_xp: number;
    placement_bonus: number;
    multiplayer_scale: number;
    play_streak_multiplier: number;
    win_streak_bonus: number;
    total_xp: number;
  };
  level_before: number;
  level_after: number;
  level_capped: boolean;
  play_streak: number;
  win_streak: number;
  unlocked_achievements: GamificationAchievement[];
  completed_quests: GamificationQuest[];
  skipped?: boolean;
  reason?: string;
}

export type GamificationLeaderboardMode = "alltime" | "season" | "recent30d" | "efficiency" | "game";

export interface GamificationLeaderboardRow {
  rank: number;
  player_id: string;
  display_name: string;
  level: number;
  xp: number;
  score: number;
  achievements_count: number;
  selected_title: string;
  selected_frame: string;
  is_me: boolean;
}

export interface GamificationLeaderboardResponse {
  leaderboard_visible: boolean;
  mode: GamificationLeaderboardMode;
  game_id?: string | null;
  season?: string | null;
  reason?: string;
  rankings: GamificationLeaderboardRow[];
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
  { id: "darts", title: "Darts 301 / 501", minPlayers: 1, maxPlayers: 16, description: "Countdown scoring with S/D/T darts, finish types & 3-dart avg.", tags: ["sport", "checkout"] },
  { id: "wizard", title: "Wizard", minPlayers: 3, maxPlayers: 6, description: "Per-player bids vs. tricks with lenient/extreme/anniversary variants.", tags: ["cards", "tricks"] },
  { id: "schafkopf", title: "Schafkopf", minPlayers: 4, maxPlayers: 4, description: "Bavarian Sauspiel, Wenz, Farbwenz, Geier, Solo, Tout, Sie & Euro tariff.", tags: ["cards", "bavaria"] },
  { id: "arschloch", title: "Arschloch", minPlayers: 3, maxPlayers: 16, description: "Rank role picker with custom rank names & swap count prompts.", tags: ["cards", "party"] },
  { id: "kniffel", title: "Kniffel", minPlayers: 1, maxPlayers: 16, description: "Full 13-category scorecard with upper +35 bonus & bonus Yahtzee.", tags: ["dice", "classic"] },
  { id: "qwixx", title: "Qwixx", minPlayers: 2, maxPlayers: 16, description: "Per-player tabbed sheets, mixed color/number variants & triangular sum.", tags: ["dice", "fast"] },
  { id: "romme", title: "Rommé", minPlayers: 2, maxPlayers: 16, description: "Leftover hand pts tracker with Hand-Rommé ×2 flag.", tags: ["cards", "classic"] },
  { id: "phase10", title: "Phase 10", minPlayers: 2, maxPlayers: 16, description: "Track classic, Masters, Level Up, Duel or custom phases.", tags: ["cards", "family"] },
  { id: "generic", title: "Generic", minPlayers: 1, maxPlayers: 16, description: "Custom delta scorer with target score & lowest-wins toggle.", tags: ["custom", "flex"] },
];

export const DIGITAL_GAME_DEFINITIONS: Array<{
  id: DigitalGameId;
  title: string;
  minPlayers: number;
  maxPlayers: number;
  description: string;
}> = [
  { id: "wizard", title: "Wizard (Digital + Bots)", minPlayers: 3, maxPlayers: 6, description: "Real 60-card deck, 1..maxRounds bidding & trick-taking vs AI bots." },
  { id: "schafkopf", title: "Schafkopf (Digital + Bots)", minPlayers: 4, maxPlayers: 4, description: "32-card Bavarian deck, contracts, Rufsau & 120-Augen settlement." },
  { id: "arschloch", title: "Arschloch (Digital + Bots)", minPlayers: 3, maxPlayers: 6, description: "Multi-card shedding sets, pass cycle & cardSwap exchange phase." },
  { id: "kniffel", title: "Kniffel (Digital + Bots)", minPlayers: 1, maxPlayers: 6, description: "5-dice roll, hold & 13-category full game vs multi-roll bots." },
  { id: "qwixx", title: "Qwixx (Digital + Bots)", minPlayers: 2, maxPlayers: 5, description: "6 colored dice, passive white-sum & 2-lock / 4-misthrow finish." },
  { id: "romme", title: "Rommé (Digital + Bots)", minPlayers: 2, maxPlayers: 6, description: "104+4 joker deck, 40-pt initial meld, runs/sets & lay-off." },
  { id: "phase10", title: "Phase 10 (Digital + Bots)", minPlayers: 2, maxPlayers: 6, description: "108-card deck (8 Wilds, 4 Skips) & exact 10-phase objective race." },
];

export const PARTY_DECK_DEFINITIONS: Array<{
  id: PartyDeckId;
  title: string;
  adultOnly: boolean;
  ttsReady?: boolean;
  description: string;
}> = [
  { id: "sipdeck", title: "SipDeck", adultOnly: true, ttsReady: true, description: "18+ party deck with tags, intensity, 2P filter, Virus & Hydration cards." },
  { id: "buzztap", title: "BuzzTap", adultOnly: true, ttsReady: true, description: "Fast warmup, party, hot & extreme social challenges." },
  { id: "factquest", title: "FactQuest", adultOnly: false, ttsReady: true, description: "Curated trivia facts with explanations & verified source links." },
  { id: "wayquest", title: "WayQuest", adultOnly: false, ttsReady: true, description: "Road-trip prompts & deep talks with TTS read-aloud & score tracker." },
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
    tags: p.adultOnly ? ["18+", "party", "tts"] : ["tts", "family"],
  })),
  {
    id: "sudoku-suite",
    title: "Sudoku",
    category: "sudoku",
    minPlayers: 1,
    maxPlayers: 4,
    description: "Standard, Diagonal, Hyper & Mini 6x6 with 21-level Campaign, Co-op & Vs-Bots.",
    tags: ["puzzle", "campaign", "multiplayer"],
  },
];
