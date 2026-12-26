// SPDX-License-Identifier: GPL-3.0-only
import type { DigitalGameId, LeaderboardEntry, NexScorePlayer, NexScoreSession, ScoreboardId } from "./types";

export {
  VOLLEYBALL_HAND_SIGNALS,
  VOLLEYBALL_RULES,
  applyVolleyballPoint,
  createVolleyballMatch,
  isDecidingSet,
  shouldSwitchSides,
} from "./volleyball";
export {
  HYPER_WINDOWS,
  SUDOKU_VARIANT_META,
  decodeSudokuHash,
  encodeSudokuHash,
  findSudokuConflicts,
  generateSudoku,
  getSudokuHint,
  isDiagonalCell,
  isHyperCell,
} from "./sudoku";

const DARTS_CHECKOUTS: Record<number, string> = {
  170: "T20 T20 Bull",
  167: "T20 T19 Bull",
  164: "T20 T18 Bull",
  161: "T20 T17 Bull",
  160: "T20 T20 D20",
  158: "T20 T20 D19",
  157: "T20 T19 D20",
  154: "T20 T18 D20",
  151: "T20 T17 D20",
  148: "T20 T16 D20",
  145: "T20 T15 D20",
  141: "T20 T19 D12",
  140: "T20 T20 D10",
  136: "T20 T20 D8",
  132: "Bull Bull D16",
  130: "T20 T20 D5",
  121: "T20 T11 D14",
  120: "T20 S20 D20",
  110: "T20 S18 D16",
  100: "T20 D20",
  96: "T20 D18",
  90: "T20 D15",
  80: "T20 D10",
  70: "T18 D8",
  60: "S20 D20",
  50: "Bull",
  40: "D20",
  36: "D18",
  32: "D16",
  24: "D12",
  20: "D10",
  16: "D8",
  8: "D4",
  4: "D2",
  2: "D1",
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

export function applyDartsThrow(current: number, scored: number, doubleOut = true): { next: number; bust: boolean; finished: boolean } {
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

export function scoreSchafkopfHand(gameType: "sauspiel" | "wenz" | "geier" | "solo", won: boolean, schneider = false, schwarz = false): number {
  const base = gameType === "sauspiel" ? 10 : gameType === "wenz" || gameType === "geier" ? 20 : 50;
  const bonus = (schneider ? 10 : 0) + (schwarz ? 10 : 0);
  return (won ? 1 : -1) * (base + bonus);
}

export function scoreKniffelTotal(upperSum: number, lowerSum: number): { upperBonus: number; total: number } {
  const upperBonus = upperSum >= 63 ? 35 : 0;
  return { upperBonus, total: upperSum + upperBonus + lowerSum };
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

export function scoreTableTennisWon(pointsA: number, pointsB: number): "A" | "B" | null {
  if (pointsA >= 11 && pointsA - pointsB >= 2) return "A";
  if (pointsB >= 11 && pointsB - pointsA >= 2) return "B";
  return null;
}

export function getScoreboardRuleSummary(id: ScoreboardId): string {
  switch (id) {
    case "volleyball": return "DVV/BVV 25pt sets (15pt tie-break) · Beach 21pt sets & side-switch every 7/5 pts.";
    case "darts": return "Countdown 301/501 with double-out bust protection & checkout hints.";
    case "table_tennis": return "11-point sets, win by 2, serve switches every 2 points.";
    case "skat": return "Base value × multiplier (Grand 24, Clubs 12, Spades 11, Hearts 10, Diamonds 9).";
    case "wizard": return "Exact bid: +20 + 10/trick · Miss: -10 per trick off.";
    case "schafkopf": return "Sauspiel 10 · Wenz/Geier 20 · Solo 50 (+10 Schneider / +10 Schwarz).";
    case "arschloch": return "Round rank ladder: President +2, Vice +1, Neutral 0, Vice-Asshole -1, Asshole -2.";
    case "kniffel": return "Upper total >= 63 earns +35 bonus; add lower combinations.";
    case "qwixx": return "Triangular row score n(n+1)/2 minus 5 per missed throw.";
    case "romme": return "Add leftover hand values; double if opponent finishes with Hand-Rommé.";
    case "phase10": return "Complete Phases 1–10 while keeping penalty points lowest.";
  }
}

export function computeLeaderboards(players: NexScorePlayer[], sessions: NexScoreSession[]): LeaderboardEntry[] {
  const stats = new Map<string, { wins: number; gamesPlayed: number; totalPoints: number }>();
  for (const p of players) {
    stats.set(p.id, { wins: p.wins, gamesPlayed: p.gamesPlayed, totalPoints: 0 });
  }
  for (const s of sessions) {
    for (const [pid, pts] of Object.entries(s.scores)) {
      const cur = stats.get(pid) ?? { wins: 0, gamesPlayed: 0, totalPoints: 0 };
      cur.totalPoints += pts;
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

export interface DigitalBotState {
  gameId: DigitalGameId;
  round: number;
  turnIndex: number;
  players: Array<{ name: string; score: number; phase?: number; isBot: boolean }>;
  log: string[];
}

export function createDigitalBotState(gameId: DigitalGameId, botCount = 3): DigitalBotState {
  const clamped = Math.min(5, Math.max(1, botCount));
  const players = [
    { name: "You", score: 0, phase: gameId === "phase10" ? 1 : undefined, isBot: false },
    ...Array.from({ length: clamped }, (_, i) => ({
      name: `Bot ${i + 1}`,
      score: 0,
      phase: gameId === "phase10" ? 1 : undefined,
      isBot: true,
    })),
  ];
  return { gameId, round: 1, turnIndex: 0, players, log: [`Initialized ${gameId} table with ${players.length} players.`] };
}

export function stepDigitalBotTurn(state: DigitalBotState, difficulty: "easy" | "normal" | "hard" = "normal"): DigitalBotState {
  const idx = state.turnIndex % state.players.length;
  const actor = state.players[idx];
  const edge = difficulty === "hard" ? 2 : difficulty === "easy" ? -1 : 0;
  const roll = (seed: number, max: number) => Math.max(1, Math.floor(((Math.sin(seed * 9301 + 49297) + 1) / 2) * max));
  const seed = state.round * 31 + idx * 17 + state.log.length * 7;

  let delta = 0;
  let note = "";
  let phaseInc = 0;

  switch (state.gameId) {
    case "wizard": {
      const bid = Math.min(state.round, roll(seed, 3));
      const tricks = Math.max(0, bid + (roll(seed + 1, 3) === 2 && edge >= 0 ? 0 : 1 - roll(seed + 2, 2)));
      delta = scoreWizardRound(bid, tricks);
      note = `bid ${bid}, took ${tricks} → ${delta >= 0 ? "+" : ""}${delta}`;
      break;
    }
    case "schafkopf": {
      const types = ["sauspiel", "wenz", "geier", "solo"] as const;
      const picked = types[roll(seed, types.length) - 1];
      const won = roll(seed + 3, 10) + edge >= 5;
      delta = scoreSchafkopfHand(picked, won);
      note = `called ${picked} (${won ? "won" : "lost"}) → ${delta >= 0 ? "+" : ""}${delta}`;
      break;
    }
    case "arschloch": {
      delta = [2, 1, 0, -1, -2][idx % 5];
      note = `shed cards rank #${idx + 1} → ${delta >= 0 ? "+" : ""}${delta}`;
      break;
    }
    case "kniffel": {
      delta = 12 + roll(seed, 28) + edge * 3;
      note = `rolled 5 dice combo → +${delta}`;
      break;
    }
    case "qwixx": {
      const crosses = roll(seed, 3) + (edge > 0 ? 1 : 0);
      delta = scoreQwixxRow(crosses);
      note = `marked ${crosses} cells → +${delta}`;
      break;
    }
    case "romme": {
      delta = scoreRommeHand(roll(seed, 25), roll(seed + 5, 10) === 10);
      note = `melded hand, leftover → +${delta} pts`;
      break;
    }
    case "phase10": {
      const completed = roll(seed, 10) + edge >= 5;
      delta = completed ? 5 : 25;
      phaseInc = completed ? 1 : 0;
      note = completed ? `completed Phase ${actor.phase ?? 1} (+5 pts)` : `kept Phase ${actor.phase ?? 1} (+25 pts)`;
      break;
    }
  }

  const nextPlayers = state.players.map((p, i) =>
    i === idx
      ? {
          ...p,
          score: p.score + delta,
          phase: p.phase !== undefined ? Math.min(10, p.phase + phaseInc) : undefined,
        }
      : p,
  );
  const nextTurn = (idx + 1) % state.players.length;
  const nextRound = nextTurn === 0 ? state.round + 1 : state.round;
  return {
    ...state,
    round: nextRound,
    turnIndex: nextTurn,
    players: nextPlayers,
    log: [`R${state.round} · ${actor.name}: ${note}`, ...state.log].slice(0, 12),
  };
}
