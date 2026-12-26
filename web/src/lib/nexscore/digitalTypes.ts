// SPDX-License-Identifier: GPL-3.0-only
import type { DigitalGameId, DigitalGameIdInput } from "./types";

export type QwixxColor = "red" | "yellow" | "green" | "blue";
export type SchafkopfContract = "sauspiel" | "wenz" | "geier" | "solo_eichel" | "solo_gras" | "solo_herz" | "solo_schellen" | "ramsch";

export interface DigitalCard {
  id: string;
  suit: string;
  rank: string;
  value: number;
  label: string;
}

export interface TableMeld {
  id: string;
  kind: "set" | "run";
  cards: DigitalCard[];
  ownerIdx: number;
}

export interface ArschlochSwapState {
  pending: Array<{ fromIdx: number; toIdx: number; count: number; direction: "best" | "any" }>;
}

export interface DigitalPlayerState {
  name: string;
  score: number;
  isBot: boolean;
  hand: DigitalCard[];
  bid?: number;
  tricks?: number;
  trickPoints?: number;
  phase?: number;
  melded?: boolean;
  meldPoints?: number;
  finishedRank?: number;
  lastRank?: number;
  skipped?: boolean;
  kniffelCard?: Record<string, number>;
  kniffelBonusYahtzees?: number;
  qwixxRows?: Record<QwixxColor, number[]>;
  qwixxMisthrows?: number;
}

export interface DigitalGameState {
  gameId: DigitalGameId;
  round: number;
  maxRounds?: number;
  gameOver?: boolean;
  winnerIdx?: number;
  turnIndex: number;
  phaseLabel: string;
  difficulty: "easy" | "normal" | "hard";
  players: DigitalPlayerState[];
  deck: DigitalCard[];
  discard: DigitalCard[];
  trick: Array<{ playerIdx: number; card: DigitalCard }>;
  trumpSuit: string;
  contract?: SchafkopfContract;
  declarerIdx?: number;
  partnerIdx?: number;
  rufsauSuit?: string;
  schafkopfHand?: number;
  tableMelds?: TableMeld[];
  cardSwap?: ArschlochSwapState;
  lastPlayedBy?: number;
  consecutivePasses?: number;
  dice: number[];
  heldDice: boolean[];
  rollsLeft: number;
  qwixxDice?: { w1: number; w2: number; red: number; yellow: number; green: number; blue: number };
  qwixxLocked?: Record<QwixxColor, boolean>;
  whiteCrossed?: boolean;
  whiteCrossedPlayers?: number[];
  tableLeadCount?: number;
  tableLeadValue?: number;
  log: string[];
}

export type DigitalMove =
  | { kind: "bid"; value: number }
  | { kind: "declare_contract"; contract: SchafkopfContract; rufsauSuit?: string }
  | { kind: "play_card"; cardId: string; cardIds?: string[] }
  | { kind: "swap_card"; cardIds: string[] }
  | { kind: "pass" }
  | { kind: "roll" }
  | { kind: "toggle_hold"; index: number }
  | { kind: "score_category"; category: string }
  | { kind: "qwixx_cross"; color: QwixxColor; value: number; isWhite: boolean; playerIdx?: number }
  | { kind: "qwixx_misthrow" }
  | { kind: "qwixx_next_turn" }
  | { kind: "draw"; fromDiscard?: boolean }
  | { kind: "meld"; cardIds?: string[] }
  | { kind: "lay_off"; meldId: string; cardId: string }
  | { kind: "discard"; cardId: string; targetPlayerIdx?: number };

export function normalizeDigitalGameId(id: DigitalGameIdInput): DigitalGameId {
  return id.replace(/_digital$/, "") as DigitalGameId;
}

export function pushLog(state: DigitalGameState, line: string): DigitalGameState {
  return { ...state, log: [line, ...state.log].slice(0, 16) };
}

export function clonePlayers(players: DigitalPlayerState[]): DigitalPlayerState[] {
  return players.map((p) => ({
    ...p,
    hand: [...p.hand],
    kniffelCard: p.kniffelCard ? { ...p.kniffelCard } : undefined,
    qwixxRows: p.qwixxRows
      ? {
          red: [...p.qwixxRows.red],
          yellow: [...p.qwixxRows.yellow],
          green: [...p.qwixxRows.green],
          blue: [...p.qwixxRows.blue],
        }
      : undefined,
  }));
}

export function findWinnerIdx(players: DigitalPlayerState[], lowestWins = false): number {
  let best = 0;
  for (let i = 1; i < players.length; i++) {
    if (lowestWins ? players[i].score < players[best].score : players[i].score > players[best].score) {
      best = i;
    }
  }
  return best;
}
