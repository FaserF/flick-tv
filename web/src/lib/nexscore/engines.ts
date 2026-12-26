// SPDX-License-Identifier: GPL-3.0-only
import type { LeaderboardEntry, NexScorePlayer, NexScoreSession, ScoreboardId } from "./types";

export {
  VOLLEYBALL_HAND_SIGNALS,
  VOLLEYBALL_RULES,
  applyVolleyballPoint,
  buildVolleyballPdfPayload,
  computeLeaguePoints,
  createVolleyballMatch,
  finishMatchEarly,
  getMatchWinner,
  isDecidingSet,
  isMatchOver,
  shouldSwitchSides,
} from "./volleyball";
export {
  HYPER_WINDOWS,
  SUDOKU_CAMPAIGN_LEVELS,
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
  loadCampaignProgress,
  loadSudokuStats,
  recordCampaignWin,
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

export type WizardScoringVariant = "classic" | "lenient" | "extreme" | "anniversary";
export interface WizardOptions {
  variant: WizardScoringVariant;
  stichregel: boolean;
}

export type SchafkopfGameType = "sauspiel" | "wenz" | "farbwenz" | "geier" | "solo" | "ramsch";
export interface SchafkopfOptions {
  tout: boolean;
  sie: boolean;
  stock: boolean;
  bock: boolean;
  muss: boolean;
  euroTariff: boolean;
}

export type QwixxVariant = "classic" | "mixedColors" | "mixedNumbers";
export type Phase10Variant = "classic" | "masters" | "levelUp" | "duel" | "custom";
export type DartsStartType = "straight_in" | "double_in";
export type DartsFinishType = "double_out" | "straight_out" | "master_out";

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
  finishOrDoubleOut: boolean | DartsFinishType = true,
  isDoubleOrTriple = true,
): { next: number; bust: boolean; finished: boolean } {
  const finish: DartsFinishType = typeof finishOrDoubleOut === "boolean"
    ? (finishOrDoubleOut ? "double_out" : "straight_out")
    : finishOrDoubleOut;
  const next = current - scored;
  if (next < 0) return { next: current, bust: true, finished: false };
  if (finish !== "straight_out" && next === 1) return { next: current, bust: true, finished: false };
  if (next === 0 && finish === "double_out" && !isDoubleOrTriple && scored !== 50) {
    return { next: current, bust: true, finished: false };
  }
  return { next, bust: false, finished: next === 0 };
}

export function calcThreeDartAverage(totalScored: number, dartsThrown: number): number {
  if (dartsThrown <= 0) return 0;
  return Math.round((totalScored / dartsThrown) * 30) / 10;
}

export function scoreWizardRound(bid: number, tricks: number, variant: WizardScoringVariant = "classic"): number {
  const diff = Math.abs(bid - tricks);
  if (variant === "anniversary") {
    return diff === 0 ? 30 + tricks * 10 : -diff * 10;
  }
  if (variant === "lenient") {
    if (diff === 0) return 20 + tricks * 10;
    return -diff * 5;
  }
  if (variant === "extreme") {
    if (diff === 0) return 20 + tricks * 15;
    return -diff * 20;
  }
  return diff === 0 ? 20 + tricks * 10 : -diff * 10;
}

export function scoreSchafkopfHand(
  gameType: SchafkopfGameType,
  won: boolean,
  schneider = false,
  schwarz = false,
  laufende = 0,
  opts?: Partial<SchafkopfOptions>,
): number {
  if (gameType === "ramsch") return won ? -20 : 10;
  const base =
    gameType === "sauspiel" ? 10
    : gameType === "wenz" || gameType === "geier" ? 20
    : gameType === "farbwenz" ? 30
    : 50;
  let total = base + (schneider ? 10 : 0) + (schwarz ? 10 : 0) + Math.max(0, laufende) * 10;
  if (opts?.tout) total *= 2;
  if (opts?.sie) total *= 4;
  if (opts?.bock) total *= 2;
  if (opts?.muss) total += 10;
  if (opts?.stock) total += 10;
  const signed = (won ? 1 : -1) * total;
  return opts?.euroTariff ? Math.round(signed) / 100 : signed;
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

export function scoreKniffelTotal(upperSum: number, lowerSum: number, bonusYahtzees = 0): { upperBonus: number; total: number } {
  const upperBonus = upperSum >= 63 ? 35 : 0;
  const yahtzeeBonus = Math.max(0, bonusYahtzees) * 100;
  return { upperBonus, total: upperSum + upperBonus + lowerSum + yahtzeeBonus };
}

export function calcKniffelScorecard(
  card: Partial<Record<KniffelCategoryId, number>>,
  bonusYahtzees = 0,
): { upperSum: number; upperBonus: number; lowerSum: number; yahtzeeBonus: number; total: number } {
  let upperSum = 0;
  let lowerSum = 0;
  for (const cat of KNIFFEL_CATEGORIES) {
    const val = card[cat.id];
    if (typeof val !== "number") continue;
    if (cat.section === "upper") upperSum += val;
    else lowerSum += val;
  }
  const yahtzeeBonus = Math.max(0, bonusYahtzees) * 100;
  const { upperBonus, total } = scoreKniffelTotal(upperSum, lowerSum, bonusYahtzees);
  return { upperSum, upperBonus, lowerSum, yahtzeeBonus, total };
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
    case "volleyball": return "DVV Bo5 (25/15) & BVV (3×25 all 3 sets) with rosters, league pts & PDF export.";
    case "volleyball_beach": return "Beach Bo3 (21/15) with auto side-switch every 7/5 pts & PDF export.";
    case "darts": return "Countdown 301/501 with S/D/T darts, Straight/Double/Master finish & 3-dart avg.";
    case "wizard": return "Exact bid: +20 + 10/trick · Variants: lenient, extreme, anniversary & Stichregel.";
    case "schafkopf": return "Sauspiel, Wenz, Farbwenz, Geier, Solo, Ramsch + Tout/Sie/Stock/Bock/Muss & Euro tariff.";
    case "arschloch": return "Round ranks with customizable titles, swap count prompts & points ladder.";
    case "kniffel": return "13 categories; upper total >= 63 earns +35 bonus; bonus Yahtzee +100.";
    case "qwixx": return "Per-player tabbed sheets, classic/mixedColors/mixedNumbers, triangular sum & lock bonus.";
    case "romme": return "Leftover hand values; double if winner had Hand-Rommé.";
    case "phase10": return "Complete Phases 1–10 (Classic, Masters, Level Up, Duel or custom) keeping points lowest.";
    case "generic": return "Custom delta per player, target score & optional lowest-wins ranking.";
  }
}

export function getRulesModalEntries(): Array<{ id: string; title: string; rules: string }> {
  return [
    { id: "wizard", title: "Wizard", rules: "60-card deck (52 + 4 Wizards + 4 Jesters). Play 1..maxRounds. Exact bid = +20 + 10/trick; miss = -10/diff. Wizard wins first played; Jester never wins unless all Jesters." },
    { id: "schafkopf", title: "Schafkopf", rules: "32 Bavarian cards. Trump order: O > U > Herz (Sauspiel/Solo). Wenz: U only. Geier: O only. 120 Augen total; declarer needs 61 to win (91 Schneider)." },
    { id: "arschloch", title: "Arschloch", rules: "Shed single or matching rank sets higher than table lead. Full pass cycle clears table. Between rounds, lowest ranks swap best cards with highest ranks." },
    { id: "kniffel", title: "Kniffel", rules: "13 categories, up to 3 rolls per turn. Upper >= 63 grants +35 bonus. Subsequent 5-of-a-kind gives +100 bonus Yahtzee." },
    { id: "qwixx", title: "Qwixx", rules: "Cross left-to-right. Passive players may cross white sum. Lock row at end cell with >= 5 crosses (+1 bonus cross). Ends at 2 locked rows or 4 misthrows." },
    { id: "romme", title: "Rommé", rules: "104 cards + 4 Jokers. Initial meld requires >= 40 pts (runs of 3+ or sets of 3+). After melding, lay off onto table melds." },
    { id: "phase10", title: "Phase 10", rules: "108 cards (96 numbered + 8 Wilds + 4 Skips). Complete Phases 1–10 in order; keep leftover card points lowest." },
    { id: "sudoku", title: "Sudoku", rules: "Standard, Diagonal, Hyper & Mini 6x6. Unique solution enforced. Play 21-level Campaign, Co-op room sync, or Vs-Bots." },
  ];
}

export function computeLeaderboards(
  players: NexScorePlayer[],
  sessions: NexScoreSession[],
  gameIdFilter?: string,
): LeaderboardEntry[] {
  const stats = new Map<string, { wins: number; gamesPlayed: number; totalPoints: number }>();
  for (const p of players) stats.set(p.id, { wins: 0, gamesPlayed: 0, totalPoints: 0 });
  const filtered = gameIdFilter && gameIdFilter !== "all"
    ? sessions.filter((s) => s.gameId === gameIdFilter || s.gameTitle === gameIdFilter)
    : sessions;
  for (const s of filtered) {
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
    .filter((e) => !gameIdFilter || gameIdFilter === "all" || e.gamesPlayed > 0)
    .sort((a, b) => b.wins - a.wins || b.totalPoints - a.totalPoints);
}
