// SPDX-License-Identifier: GPL-3.0-only
import type { LeaderboardEntry, NexScorePlayer, NexScoreSession, ScoreboardId } from "./types";

export {
  VOLLEYBALL_HAND_SIGNALS,
  VOLLEYBALL_RULES,
  applyVolleyballPoint,
  buildVolleyballPdfPayload,
  createVolleyballMatch,
  getMatchWinner,
  isDecidingSet,
  isMatchOver,
  shouldSwitchSides,
} from "./volleyball";
export {
  HYPER_WINDOWS,
  SUDOKU_VARIANT_META,
  countSudokuSolutions,
  createCustomSudokuPuzzle,
  decodeSudokuHash,
  decodeSudokuShareCode,
  encodeSudokuHash,
  encodeSudokuShareCode,
  findSudokuConflicts,
  generateDailySudoku,
  generateSudoku,
  getSudokuHint,
  isDiagonalCell,
  isHyperCell,
  loadSudokuStats,
  recordSudokuResult,
  solveSudokuMRV,
} from "./sudoku";
export {
  createDigitalGameState,
  normalizeDigitalGameId,
  performDigitalHumanMove,
  stepDigitalAiTurn,
  type DigitalGameState,
  type DigitalMove,
} from "./digitalEngines";

const DARTS_CHECKOUTS: Record<number, string> = {
  170: "T20 T20 Bull", 167: "T20 T19 Bull", 164: "T20 T18 Bull", 161: "T20 T17 Bull",
  160: "T20 T20 D20", 158: "T20 T20 D19", 157: "T20 T19 D20", 154: "T20 T18 D20",
  151: "T20 T17 D20", 148: "T20 T16 D20", 145: "T20 T15 D20", 141: "T20 T19 D12",
  140: "T20 T20 D10", 136: "T20 T20 D8", 132: "Bull Bull D16", 130: "T20 T20 D5",
  121: "T20 T11 D14", 120: "T20 S20 D20", 110: "T20 S18 D16", 100: "T20 D20",
  96: "T20 D18", 90: "T20 D15", 80: "T20 D10", 70: "T18 D8", 60: "S20 D20",
  50: "Bull", 40: "D20", 36: "D18", 32: "D16", 24: "D12", 20: "D10",
  16: "D8", 8: "D4", 4: "D2", 2: "D1",
};

export function getDartsCheckout(remaining: number): string | null {
  if (remaining < 2 || remaining > 170) return null;
  if ([169, 168, 166, 165, 163, 162, 159].includes(remaining)) return null;
  if (DARTS_CHECKOUTS[remaining]) return DARTS_CHECKOUTS[remaining];
  if (remaining <= 40 && remaining % 2 === 0) return `D${remaining / 2}`;
  if (remaining < 60) {
    const single = remaining - 32;
    return single > 0 ? `S${single} D16` : `S1 D${Math.floor((remaining - 1) / 2)}`;
  }
  return `T20 → ${remaining - 60} left`;
}

export function applyDartsThrow(
  current: number,
  scored: number,
  doubleOut = true,
): { next: number; bust: boolean; finished: boolean } {
  const next = current - scored;
  if (next < 0 || (doubleOut && next === 1)) {
    return { next: current, bust: true, finished: false };
  }
  return { next, bust: false, finished: next === 0 };
}

export function scoreWizardRound(bid: number, tricks: number): number {
  if (bid === tricks) return 20 + tricks * 10;
  return -Math.abs(bid - tricks) * 10;
}

export type SchafkopfGameType = "sauspiel" | "wenz" | "geier" | "solo" | "ramsch";

export function scoreSchafkopfHand(
  gameType: SchafkopfGameType,
  won: boolean,
  schneider = false,
  schwarz = false,
  laufende = 0,
): number {
  if (gameType === "ramsch") return won ? -20 : 10;
  const base = gameType === "sauspiel" ? 10 : gameType === "wenz" || gameType === "geier" ? 20 : 50;
  const bonus = (schneider ? 10 : 0) + (schwarz ? 10 : 0) + Math.max(0, laufende) * 10;
  return (won ? 1 : -1) * (base + bonus);
}

export const KNIFFEL_CATEGORIES = [
  { id: "ones", label: "Ones", section: "upper" as const },
  { id: "twos", label: "Twos", section: "upper" as const },
  { id: "threes", label: "Threes", section: "upper" as const },
  { id: "fours", label: "Fours", section: "upper" as const },
  { id: "fives", label: "Fives", section: "upper" as const },
  { id: "sixes", label: "Sixes", section: "upper" as const },
  { id: "three_kind", label: "3 of a Kind", section: "lower" as const },
  { id: "four_kind", label: "4 of a Kind", section: "lower" as const },
  { id: "full_house", label: "Full House (25)", section: "lower" as const },
  { id: "small_straight", label: "Small Straight (30)", section: "lower" as const },
  { id: "large_straight", label: "Large Straight (40)", section: "lower" as const },
  { id: "kniffel", label: "Kniffel (50)", section: "lower" as const },
  { id: "chance", label: "Chance", section: "lower" as const },
] as const;

export type KniffelCategoryId = (typeof KNIFFEL_CATEGORIES)[number]["id"];

export function scoreKniffelTotal(upperSum: number, lowerSum: number): { upperBonus: number; total: number } {
  const upperBonus = upperSum >= 63 ? 35 : 0;
  return { upperBonus, total: upperSum + upperBonus + lowerSum };
}

export function calcKniffelScorecard(card: Partial<Record<KniffelCategoryId, number>>): {
  upperSum: number;
  upperBonus: number;
  lowerSum: number;
  total: number;
} {
  let upperSum = 0;
  let lowerSum = 0;
  for (const cat of KNIFFEL_CATEGORIES) {
    const val = card[cat.id];
    if (typeof val !== "number") continue;
    if (cat.section === "upper") upperSum += val;
    else lowerSum += val;
  }
  const { upperBonus, total } = scoreKniffelTotal(upperSum, lowerSum);
  return { upperSum, upperBonus, lowerSum, total };
}

export function scoreQwixxRow(marks: number): number {
  return (marks * (marks + 1)) / 2;
}

export function scoreQwixxTotal(rows: number[], penalties: number): number {
  return rows.reduce((acc, m) => acc + scoreQwixxRow(m), 0) - penalties * 5;
}

export function scoreRommeHand(remainingPoints: number, handRomme = false): number {
  return handRomme ? remainingPoints * 2 : remainingPoints;
}

export function scorePhase10Round(cardPoints: number, completedPhase: boolean): { points: number; phaseDelta: number } {
  return { points: cardPoints, phaseDelta: completedPhase ? 1 : 0 };
}

export function getScoreboardRuleSummary(id: ScoreboardId): string {
  switch (id) {
    case "volleyball": return "DVV Bo5 (25/15) & BVV (3×25 all 3 sets) with signatures & PDF export.";
    case "volleyball_beach": return "Beach Bo3 (21/15) with auto side-switch every 7/5 pts & PDF export.";
    case "darts": return "Countdown 301/501 with S/D/T darts, double-out bust & checkout hints.";
    case "wizard": return "Exact bid: +20 + 10/trick · Miss: -10 per trick off.";
    case "schafkopf": return "Sauspiel 10 · Wenz/Geier 20 · Solo 50 · Ramsch (+10 Laufende/Schneider/Schwarz), 4P zero-sum.";
    case "arschloch": return "Round ranks: President (+2), Vice (+1), Neutral (0), Vice-Asshole (-1), Asshole (-2) + card exchange.";
    case "kniffel": return "13 categories; upper total >= 63 earns +35 bonus.";
    case "qwixx": return "4 color rows triangular n(n+1)/2, lock at 5+ crosses, minus 5 per misthrow.";
    case "romme": return "Leftover hand values; double if winner had Hand-Rommé.";
    case "phase10": return "Complete Phases 1–10 while keeping penalty points lowest.";
    case "generic": return "Custom delta per player, target score & optional lowest-wins ranking.";
  }
}

export function computeLeaderboards(players: NexScorePlayer[], sessions: NexScoreSession[]): LeaderboardEntry[] {
  const stats = new Map<string, { wins: number; gamesPlayed: number; totalPoints: number }>();
  for (const p of players) {
    stats.set(p.id, { wins: 0, gamesPlayed: 0, totalPoints: 0 });
  }
  for (const s of sessions) {
    const entries = Object.entries(s.scores);
    if (entries.length === 0) continue;
    let derivedWinner = s.winnerId;
    if (!derivedWinner) {
      const sorted = [...entries].sort((a, b) => (s.lowestWins ? a[1] - b[1] : b[1] - a[1]));
      derivedWinner = sorted[0]?.[0];
    }
    for (const [pid, pts] of entries) {
      const cur = stats.get(pid) ?? { wins: 0, gamesPlayed: 0, totalPoints: 0 };
      cur.gamesPlayed += 1;
      cur.totalPoints += pts;
      if (pid === derivedWinner) cur.wins += 1;
      stats.set(pid, cur);
    }
  }
  return players
    .map((p) => {
      const st = stats.get(p.id) ?? { wins: 0, gamesPlayed: 0, totalPoints: 0 };
      return {
        playerId: p.id,
        name: p.name,
        color: p.color,
        wins: st.wins,
        gamesPlayed: st.gamesPlayed,
        totalPoints: st.totalPoints,
        winRate: st.gamesPlayed > 0 ? Math.round((st.wins / st.gamesPlayed) * 100) : 0,
      };
    })
    .sort((a, b) => b.wins - a.wins || b.totalPoints - a.totalPoints);
}
