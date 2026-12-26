// SPDX-License-Identifier: GPL-3.0-only
import { apiJson } from "../api";
import type {
  GamificationAchievement,
  GamificationCosmetic,
  GamificationLeaderboardMode,
  GamificationLeaderboardResponse,
  GamificationPrivacy,
  GamificationProfile,
  GamificationQuest,
  GamificationSessionAward,
} from "./types";

export const EXP_FACTOR = 250;
export const MAX_DAILY_LEVEL_UPS = 3;
export const MIN_SESSION_DURATION_S = 30;
const PROFILE_STORAGE_KEY = "shl.nexscore.gamification.v1";

const PLACEMENT_BONUS: Record<number, number> = { 1: 60, 2: 30, 3: 15 };
const SUDOKU_BASE_XP: Record<string, number> = {
  easy: 35,
  mini: 35,
  medium: 60,
  hard: 95,
  killer: 120,
  expert: 150,
};

const OFFLINE_QUEST_TEMPLATES: Array<Omit<GamificationQuest, "current_value" | "completed" | "progress_pct">> = [
  { id: "q_play_2", title: "Warm-Up Round", description: "Play 2 games today.", target_stat: "games_played", target_value: 2, exp_reward: 60 },
  { id: "q_win_1", title: "First Victory", description: "Win 1 game today.", target_stat: "wins", target_value: 1, exp_reward: 80 },
  { id: "q_distinct_2", title: "Variety Player", description: "Play 2 different games today.", target_stat: "distinct_games_today", target_value: 2, exp_reward: 90 },
  { id: "q_party_1", title: "Party Starter", description: "Finish 1 party deck session today.", target_stat: "party_games", target_value: 1, exp_reward: 70 },
  { id: "q_digital_1", title: "Card Shark", description: "Play 1 digital card/dice game today.", target_stat: "digital_games", target_value: 1, exp_reward: 70 },
  { id: "q_sudoku_1", title: "Puzzle Break", description: "Solve 1 Sudoku puzzle today.", target_stat: "sudoku_solved", target_value: 1, exp_reward: 85 },
];

export const LOCAL_TITLES: GamificationCosmetic[] = [
  { id: "rookie", label: "Table Rookie", rarity: "Easy", min_level: 1 },
  { id: "challenger", label: "Game Night Regular", rarity: "Easy", min_level: 2 },
  { id: "scorekeeper", label: "Keeper of Points", rarity: "Easy", min_level: 3 },
  { id: "strategist", label: "Pocket Strategist", rarity: "Easy", min_level: 5 },
  { id: "card_tamer", label: "Card Tamer", rarity: "Medium", min_level: 7 },
  { id: "grandmaster", label: "Tabletop Tactician", rarity: "Hard", min_level: 14 },
  { id: "apex", label: "NexScore Legend", rarity: "Legendary", min_level: 25 },
];

export const LOCAL_FRAMES: GamificationCosmetic[] = [
  { id: "classic", label: "Classic Slate", rarity: "Easy", min_level: 1 },
  { id: "cobalt", label: "Cobalt Ring", rarity: "Easy", min_level: 2 },
  { id: "emerald", label: "Emerald Felt", rarity: "Easy", min_level: 4 },
  { id: "amber", label: "Amber Dice", rarity: "Medium", min_level: 6 },
  { id: "violet", label: "Nebula Pulse", rarity: "Medium", min_level: 9 },
  { id: "gold", label: "Champion Gold", rarity: "Hard", min_level: 17 },
];

const LOCAL_ACHIEVEMENTS: Array<Omit<GamificationAchievement, "unlocked" | "current_value" | "progress_pct">> = [
  { id: "games_played_1", title: "Tabletop Voyager I", description: "Complete 1 recorded game session.", category: "Global", difficulty: "Easy", rarity: "Easy", exp_reward: 100, threshold: 1, stat_key: "games_played" },
  { id: "games_played_5", title: "Tabletop Voyager II", description: "Complete 5 recorded game sessions.", category: "Global", difficulty: "Easy", rarity: "Easy", exp_reward: 150, threshold: 5, stat_key: "games_played" },
  { id: "games_played_25", title: "Tabletop Voyager IV", description: "Complete 25 recorded game sessions.", category: "Global", difficulty: "Medium", rarity: "Medium", exp_reward: 300, threshold: 25, stat_key: "games_played" },
  { id: "wins_1", title: "Victory Collector I", description: "Win 1 recorded game session.", category: "Global", difficulty: "Easy", rarity: "Easy", exp_reward: 100, threshold: 1, stat_key: "wins" },
  { id: "wins_10", title: "Victory Collector III", description: "Win 10 recorded game sessions.", category: "Global", difficulty: "Medium", rarity: "Medium", exp_reward: 250, threshold: 10, stat_key: "wins" },
  { id: "win_streak_2", title: "Hot Hand I", description: "Reach a win streak of 2.", category: "Streaks", difficulty: "Medium", rarity: "Medium", exp_reward: 200, threshold: 2, stat_key: "win_streak_best" },
  { id: "play_streak_2", title: "Consistent Player I", description: "Maintain a play streak of 2 days.", category: "Streaks", difficulty: "Medium", rarity: "Medium", exp_reward: 200, threshold: 2, stat_key: "play_streak_best" },
  { id: "distinct_games_3", title: "All-Rounder I", description: "Play 3 distinct NexScore games.", category: "Exploration", difficulty: "Medium", rarity: "Medium", exp_reward: 200, threshold: 3, stat_key: "distinct_games" },
  { id: "rooms_played_1", title: "Hub Traveler I", description: "Play in 1 Hub multiplayer room.", category: "Multiplayer", difficulty: "Easy", rarity: "Easy", exp_reward: 100, threshold: 1, stat_key: "rooms_played" },
  { id: "sudoku_1", title: "Puzzle Solver", description: "Solve 1 Sudoku puzzle.", category: "Sudoku", difficulty: "Easy", rarity: "Easy", exp_reward: 120, threshold: 1, stat_key: "sudoku_solved" },
  { id: "night_owl", title: "Midnight Dealer", description: "Complete a session between 00:00 and 04:00.", category: "Special", difficulty: "Medium", rarity: "Medium", exp_reward: 220, secret: true },
  { id: "full_house", title: "Full House Host", description: "Finish a session with 6 or more players.", category: "Special", difficulty: "Hard", rarity: "Hard", exp_reward: 350 },
];

export function calculateLevel(xp: number): number {
  if (xp <= 0) return 1;
  return 1 + Math.floor(Math.sqrt(xp / EXP_FACTOR));
}

export function getLevelThresholds(level: number): { currentMin: number; nextMin: number } {
  const safe = Math.max(1, level);
  return {
    currentMin: safe <= 1 ? 0 : (safe - 1) ** 2 * EXP_FACTOR,
    nextMin: safe ** 2 * EXP_FACTOR,
  };
}

export function createDefaultProfile(playerId: string, displayName = ""): GamificationProfile {
  const today = new Date().toISOString().slice(0, 10);
  const { currentMin, nextMin } = getLevelThresholds(1);
  return {
    player_id: playerId,
    display_name: displayName || playerId,
    xp: 0,
    level: 1,
    max_achievable_level: 25,
    level_progress: { current_min_xp: currentMin, next_level_xp: nextMin, progress_pct: 0, level_ups_today: 0, daily_cap: MAX_DAILY_LEVEL_UPS },
    play_streak: { current: 0, best: 0, last_date: "" },
    win_streak: { current: 0, best: 0, last_win_at: "" },
    stats: {},
    privacy: { gamification_enabled: true, leaderboard_opted_in: true, show_stats: true },
    cosmetics: { selected_title: "rookie", selected_frame: "classic", selected_avatar: "standard" },
    daily_quests: OFFLINE_QUEST_TEMPLATES.slice(0, 2).map((q) => ({ ...q, current_value: 0, completed: false, progress_pct: 0 })),
    daily_quests_date: today,
    unlocked_count: 0,
    total_achievements: LOCAL_ACHIEVEMENTS.length,
    achievements: LOCAL_ACHIEVEMENTS.map((a) => ({ ...a, unlocked: false, current_value: 0, progress_pct: 0 })),
    unlocked_titles: LOCAL_TITLES.filter((t) => (t.min_level ?? 1) <= 1),
    all_titles_count: LOCAL_TITLES.length,
    unlocked_frames: LOCAL_FRAMES.filter((f) => (f.min_level ?? 1) <= 1),
    all_frames_count: LOCAL_FRAMES.length,
    processed_session_ids: [],
    unlocked_achievements: {},
    updated_at_ms: Date.now(),
  };
}

export function computeOfflineSessionXp(input: {
  category: string;
  rank?: number | null;
  won: boolean;
  playerCount: number;
  playStreak: number;
  winStreak: number;
  difficulty?: string;
}): GamificationSessionAward["breakdown"] {
  const cat = input.category === "party_deck" ? "party" : input.category;
  const base_xp = cat === "party" ? 30 : cat === "sudoku" ? (SUDOKU_BASE_XP[String(input.difficulty ?? "medium").toLowerCase()] ?? 60) : 40;
  const resolvedRank = input.rank ?? (input.won ? 1 : null);
  const placement_bonus = resolvedRank ? (PLACEMENT_BONUS[resolvedRank] ?? 0) : 0;
  const multiplayer_scale = input.playerCount >= 4 ? 1.3 : input.playerCount >= 2 ? 1.15 : 1.0;
  const play_streak_multiplier = Math.round((1 + Math.min(0.5, Math.max(0, input.playStreak - 1) * 0.05)) * 100) / 100;
  const win_streak_bonus = input.won && input.winStreak >= 2 ? 10 * Math.min(5, input.winStreak - 1) : 0;
  const total_xp = Math.round((base_xp + placement_bonus) * multiplayer_scale * play_streak_multiplier) + win_streak_bonus;
  return { category: cat, base_xp, placement_bonus, multiplayer_scale, play_streak_multiplier, win_streak_bonus, total_xp };
}

export function loadLocalGamificationMap(): Record<string, GamificationProfile> {
  try {
    if (typeof localStorage === "undefined") return {};
    const raw = localStorage.getItem(PROFILE_STORAGE_KEY);
    if (!raw) return {};
    return JSON.parse(raw) as Record<string, GamificationProfile>;
  } catch {
    return {};
  }
}

export function saveLocalGamificationProfile(profile: GamificationProfile): void {
  try {
    if (typeof localStorage === "undefined") return;
    const map = loadLocalGamificationMap();
    map[profile.player_id] = profile;
    localStorage.setItem(PROFILE_STORAGE_KEY, JSON.stringify(map));
  } catch {
    // Ignore storage errors
  }
}

export function evaluateOfflineSession(
  profile: GamificationProfile,
  session: {
    id: string;
    gameId: string;
    category: string;
    won: boolean;
    rank?: number | null;
    playerCount: number;
    durationSeconds?: number;
    difficulty?: string;
    isRoom?: boolean;
  },
): { profile: GamificationProfile; award: GamificationSessionAward } {
  const skippedBase: GamificationSessionAward = {
    xp_gained: 0, xp_total: profile.xp, level_before: profile.level, level_after: profile.level, level_capped: false,
    play_streak: profile.play_streak.current, win_streak: profile.win_streak.current, unlocked_achievements: [], completed_quests: [],
    breakdown: { category: session.category, base_xp: 0, placement_bonus: 0, multiplayer_scale: 1, play_streak_multiplier: 1, win_streak_bonus: 0, total_xp: 0 },
  };
  if (!profile.privacy.gamification_enabled) return { profile, award: { ...skippedBase, skipped: true, reason: "gamification_disabled" } };
  if (session.durationSeconds !== undefined && session.durationSeconds < MIN_SESSION_DURATION_S) {
    return { profile, award: { ...skippedBase, skipped: true, reason: "session_too_short" } };
  }
  const processed = new Set(profile.processed_session_ids ?? []);
  if (processed.has(session.id)) return { profile, award: { ...skippedBase, skipped: true, reason: "duplicate_session" } };

  const today = new Date().toISOString().slice(0, 10);
  const ps = { ...profile.play_streak };
  ps.current = ps.last_date === today ? Math.max(1, ps.current) : ps.last_date ? ps.current + 1 : 1;
  ps.best = Math.max(ps.best, ps.current);
  ps.last_date = today;

  const ws = { ...profile.win_streak };
  ws.current = session.won ? ws.current + 1 : 0;
  ws.best = Math.max(ws.best, ws.current);
  if (session.won) ws.last_win_at = new Date().toISOString();

  const stats: Record<string, unknown> = { ...profile.stats };
  const inc = (k: string) => { stats[k] = Number(stats[k] ?? 0) + 1; };
  inc("games_played");
  if (session.won) inc("wins");
  if (session.isRoom) inc("rooms_played");
  if (session.category === "sudoku" && session.won) inc("sudoku_solved");
  stats.win_streak_best = Math.max(Number(stats.win_streak_best ?? 0), ws.best);
  stats.play_streak_best = Math.max(Number(stats.play_streak_best ?? 0), ps.best);
  const seen = new Set(Array.isArray(stats.games_seen) ? (stats.games_seen as string[]) : []);
  seen.add(session.gameId);
  stats.games_seen = Array.from(seen).sort();
  stats.distinct_games = seen.size;

  const breakdown = computeOfflineSessionXp({
    category: session.category, rank: session.rank, won: session.won,
    playerCount: session.playerCount, playStreak: ps.current, winStreak: ws.current, difficulty: session.difficulty,
  });

  const xpBefore = profile.xp;
  const lvlBefore = profile.level;
  let xp = xpBefore + breakdown.total_xp;
  const unlockedMap = { ...(profile.unlocked_achievements ?? {}) };
  const newlyUnlocked: GamificationAchievement[] = [];
  const nextAchs = profile.achievements.map((a) => {
    const curVal = a.stat_key ? Number(stats[a.stat_key] ?? 0) : (a.current_value ?? 0);
    const pct = a.threshold ? Math.min(100, Math.round((curVal / a.threshold) * 100)) : a.unlocked ? 100 : 0;
    const hit = !a.unlocked && ((a.stat_key && a.threshold && curVal >= a.threshold) || (a.id === "full_house" && session.playerCount >= 6));
    if (hit) {
      unlockedMap[a.id] = new Date().toISOString();
      xp += a.exp_reward;
      const u = { ...a, unlocked: true, unlocked_at: unlockedMap[a.id], current_value: curVal, progress_pct: 100 };
      newlyUnlocked.push(u);
      return u;
    }
    return { ...a, current_value: curVal, progress_pct: pct };
  });

  const completedQuests: GamificationQuest[] = [];
  const nextQuests = profile.daily_quests.map((q) => {
    if (q.completed) return q;
    const nextVal = q.target_stat === "games_played" || q.target_stat === "party_games" || q.target_stat === "digital_games"
      ? q.current_value + (q.target_stat === "games_played" || session.category.includes(q.target_stat.replace("_games", "")) ? 1 : 0)
      : q.target_stat === "wins" ? q.current_value + (session.won ? 1 : 0) : q.current_value;
    const done = nextVal >= q.target_value;
    if (done) {
      xp += q.exp_reward;
      completedQuests.push({ ...q, current_value: nextVal, completed: true, progress_pct: 100 });
    }
    return { ...q, current_value: nextVal, completed: done, progress_pct: Math.min(100, Math.round((nextVal / q.target_value) * 100)) };
  });

  const rawLevel = calculateLevel(xp);
  const lvlAfter = Math.max(lvlBefore, Math.min(rawLevel, lvlBefore + MAX_DAILY_LEVEL_UPS));
  const { currentMin, nextMin } = getLevelThresholds(lvlAfter);
  processed.add(session.id);

  const nextProfile: GamificationProfile = {
    ...profile,
    xp,
    level: lvlAfter,
    level_progress: {
      current_min_xp: currentMin,
      next_level_xp: nextMin,
      progress_pct: Math.min(100, Math.max(0, Math.round(((xp - currentMin) / Math.max(1, nextMin - currentMin)) * 100))),
      level_ups_today: lvlAfter - lvlBefore,
      daily_cap: MAX_DAILY_LEVEL_UPS,
    },
    play_streak: ps,
    win_streak: ws,
    stats,
    daily_quests: nextQuests,
    unlocked_count: Object.keys(unlockedMap).length,
    achievements: nextAchs,
    unlocked_titles: LOCAL_TITLES.filter((t) => (t.min_level ?? 1) <= lvlAfter),
    unlocked_frames: LOCAL_FRAMES.filter((f) => (f.min_level ?? 1) <= lvlAfter),
    processed_session_ids: Array.from(processed).slice(-200),
    unlocked_achievements: unlockedMap,
    updated_at_ms: Date.now(),
  };
  saveLocalGamificationProfile(nextProfile);
  return {
    profile: nextProfile,
    award: {
      xp_gained: xp - xpBefore, xp_total: xp, breakdown, level_before: lvlBefore, level_after: lvlAfter,
      level_capped: rawLevel > lvlAfter, play_streak: ps.current, win_streak: ws.current,
      unlocked_achievements: newlyUnlocked, completed_quests: completedQuests,
    },
  };
}

export function mergeGamificationProfiles(local: GamificationProfile, remote: GamificationProfile): GamificationProfile {
  const xp = Math.max(local.xp, remote.xp);
  const level = Math.max(local.level, remote.level, calculateLevel(xp));
  const unlockedMap: Record<string, string> = { ...(local.unlocked_achievements ?? {}) };
  for (const [k, v] of Object.entries(remote.unlocked_achievements ?? {})) {
    if (!unlockedMap[k]) unlockedMap[k] = v;
  }
  const processed = Array.from(new Set([...(local.processed_session_ids ?? []), ...(remote.processed_session_ids ?? [])]));
  const latest = (remote.updated_at_ms ?? 0) >= (local.updated_at_ms ?? 0) ? remote : local;
  return {
    ...latest,
    xp,
    level,
    play_streak: { ...latest.play_streak, best: Math.max(local.play_streak.best, remote.play_streak.best) },
    win_streak: { ...latest.win_streak, best: Math.max(local.win_streak.best, remote.win_streak.best) },
    unlocked_achievements: unlockedMap,
    unlocked_count: Object.keys(unlockedMap).length,
    processed_session_ids: processed.slice(-500),
  };
}

export async function fetchGamificationProfile(playerId: string, displayName = ""): Promise<{ profile: GamificationProfile; offline: boolean }> {
  const local = loadLocalGamificationMap()[playerId] ?? createDefaultProfile(playerId, displayName);
  try {
    const res = await apiJson<GamificationProfile & { ok?: boolean }>(`/api/v1/nexscore/gamification/profile/${encodeURIComponent(playerId)}`);
    if (res && typeof res.xp === "number") {
      const merged = mergeGamificationProfiles(local, res);
      saveLocalGamificationProfile(merged);
      return { profile: merged, offline: false };
    }
  } catch {
    // Offline fallback
  }
  return { profile: local, offline: true };
}

export async function completeGamificationSession(payload: Record<string, unknown>): Promise<{
  ok: boolean;
  offline: boolean;
  awards_by_player: Record<string, GamificationSessionAward>;
}> {
  try {
    const res = await apiJson<{ ok?: boolean; awards_by_player?: Record<string, GamificationSessionAward> }>(
      "/api/v1/nexscore/gamification/session-complete",
      { method: "POST", body: JSON.stringify(payload) },
    );
    return { ok: true, offline: false, awards_by_player: res.awards_by_player ?? {} };
  } catch {
    return { ok: false, offline: true, awards_by_player: {} };
  }
}

export async function fetchGamificationLeaderboard(input: {
  mode: GamificationLeaderboardMode;
  gameId?: string;
  requesterId?: string;
}): Promise<GamificationLeaderboardResponse> {
  const qs = new URLSearchParams({ mode: input.mode });
  if (input.gameId) qs.set("game_id", input.gameId);
  if (input.requesterId) qs.set("requester_id", input.requesterId);
  try {
    return await apiJson<GamificationLeaderboardResponse>(`/api/v1/nexscore/gamification/leaderboard?${qs.toString()}`);
  } catch {
    return { leaderboard_visible: true, mode: input.mode, game_id: input.gameId, rankings: [] };
  }
}

export async function patchGamificationPreferences(
  playerId: string,
  updates: Partial<GamificationPrivacy> & Partial<GamificationProfile["cosmetics"]>,
): Promise<{ ok: boolean; offline: boolean; privacy?: GamificationPrivacy; cosmetics?: GamificationProfile["cosmetics"] }> {
  try {
    const res = await apiJson<{ ok: boolean; privacy: GamificationPrivacy; cosmetics: GamificationProfile["cosmetics"] }>(
      `/api/v1/nexscore/gamification/preferences/${encodeURIComponent(playerId)}`,
      { method: "PATCH", body: JSON.stringify(updates) },
    );
    return { ...res, offline: false };
  } catch {
    return { ok: false, offline: true };
  }
}
