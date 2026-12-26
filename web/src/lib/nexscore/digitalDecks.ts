// SPDX-License-Identifier: GPL-3.0-only
import type { DigitalCard, QwixxColor, SchafkopfContract } from "./digitalTypes";

export type { DigitalCard, QwixxColor };

export const KNIFFEL_ORDER = [
  "ones", "twos", "threes", "fours", "fives", "sixes",
  "three_kind", "four_kind", "full_house", "small_straight", "large_straight", "kniffel", "chance",
] as const;

export const PHASE_GOALS: Record<number, string> = {
  1: "2 sets of 3", 2: "1 set of 3 + 1 run of 4", 3: "1 set of 4 + 1 run of 4",
  4: "1 run of 7", 5: "1 run of 8", 6: "1 run of 9", 7: "2 sets of 4",
  8: "7 cards of 1 color", 9: "1 set of 5 + 1 set of 2", 10: "1 set of 5 + 1 set of 3",
};

export const QWIXX_NUMBERS: Record<QwixxColor, number[]> = {
  red: [2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12],
  yellow: [2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12],
  green: [12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2],
  blue: [12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2],
};

export const SCHAFKOPF_SUIT_RANK: Record<string, number> = { Eichel: 4, Gras: 3, Herz: 2, Schellen: 1 };
const SCHAFKOPF_NON_TRUMP_RANK: Record<string, number> = { A: 6, "10": 5, K: 4, "9": 3, "8": 2, "7": 1 };

export function makeRng(seed: number): () => number {
  let s = seed >>> 0;
  return () => {
    s = (s + 0x6d2b79f5) >>> 0;
    let t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

export function shuffle<T>(arr: T[], rand: () => number): T[] {
  const out = [...arr];
  for (let i = out.length - 1; i > 0; i--) {
    const j = Math.floor(rand() * (i + 1));
    [out[i], out[j]] = [out[j], out[i]];
  }
  return out;
}

export function rollDie(): number {
  return 1 + Math.floor(Math.random() * 6);
}

export function reshuffleDiscardIntoDeck(
  deck: DigitalCard[],
  discard: DigitalCard[],
  seed = Date.now(),
): { deck: DigitalCard[]; discard: DigitalCard[] } {
  if (deck.length > 0 || discard.length <= 1) return { deck, discard };
  const top = discard[discard.length - 1];
  const recycled = shuffle(discard.slice(0, -1), makeRng(seed));
  return { deck: recycled, discard: [top] };
}

export function buildWizardDeck(rand: () => number): DigitalCard[] {
  const suits = ["♠", "♥", "♦", "♣"];
  const cards: DigitalCard[] = [];
  for (const s of suits) {
    for (let v = 1; v <= 13; v++) cards.push({ id: `w-${s}-${v}`, suit: s, rank: String(v), value: v, label: `${s}${v}` });
  }
  for (let i = 1; i <= 4; i++) {
    cards.push({ id: `w-Z-${i}`, suit: "Z", rank: "Z", value: 15, label: `Wizard ${i}` });
    cards.push({ id: `w-N-${i}`, suit: "N", rank: "N", value: 0, label: `Jester ${i}` });
  }
  return shuffle(cards, rand);
}

export function buildSchafkopfDeck(rand: () => number): DigitalCard[] {
  const suits = ["Eichel", "Gras", "Herz", "Schellen"];
  const ranks: Array<[string, number]> = [["7", 0], ["8", 0], ["9", 0], ["K", 4], ["10", 10], ["A", 11], ["U", 2], ["O", 3]];
  const cards: DigitalCard[] = [];
  for (const s of suits) {
    for (const [r, val] of ranks) cards.push({ id: `sk-${s}-${r}`, suit: s, rank: r, value: val, label: `${s[0]}${r}` });
  }
  return shuffle(cards, rand);
}

export function getSchafkopfTrumpSuit(contract: SchafkopfContract = "sauspiel"): string {
  if (contract === "solo_eichel") return "Eichel";
  if (contract === "solo_gras") return "Gras";
  if (contract === "solo_schellen") return "Schellen";
  if (contract === "wenz" || contract === "geier") return "";
  return "Herz";
}

export function isSchafkopfTrump(card: DigitalCard, contract: SchafkopfContract = "sauspiel"): boolean {
  if (contract === "wenz") return card.rank === "U";
  if (contract === "geier") return card.rank === "O";
  return card.rank === "O" || card.rank === "U" || card.suit === getSchafkopfTrumpSuit(contract);
}

/** Strict Bavarian Schafkopf strength: Ober (E>G>H>S) > Unter (E>G>H>S) > Trump suit (A>10>K>9>8>7). */
export function getSchafkopfTrumpPower(card: DigitalCard, contract: SchafkopfContract = "sauspiel"): number {
  if (!isSchafkopfTrump(card, contract)) return 0;
  const sRank = SCHAFKOPF_SUIT_RANK[card.suit] ?? 0;
  if (card.rank === "O") return 300 + sRank;
  if (card.rank === "U") return 200 + sRank;
  return 100 + (SCHAFKOPF_NON_TRUMP_RANK[card.rank] ?? 0);
}

export function getSchafkopfPlainPower(card: DigitalCard): number {
  return SCHAFKOPF_NON_TRUMP_RANK[card.rank] ?? 0;
}

export function buildArschlochDeck(rand: () => number): DigitalCard[] {
  const suits = ["♠", "♥", "♦", "♣"];
  const ranks = ["7", "8", "9", "10", "J", "Q", "K", "A"];
  const cards: DigitalCard[] = [];
  suits.forEach((s) => ranks.forEach((r, idx) => cards.push({ id: `ar-${s}-${r}`, suit: s, rank: r, value: idx + 7, label: `${s}${r}` })));
  return shuffle(cards, rand);
}

/** Canonical 104-card + 4 Joker Rommé deck (108 cards total). */
export function buildRommeDeck(rand: () => number): DigitalCard[] {
  const suits = ["♠", "♥", "♦", "♣"];
  const ranks: Array<[string, number]> = [["A", 11], ["2", 2], ["3", 3], ["4", 4], ["5", 5], ["6", 6], ["7", 7], ["8", 8], ["9", 9], ["10", 10], ["J", 10], ["Q", 10], ["K", 10]];
  const cards: DigitalCard[] = [];
  for (const copy of ["a", "b"]) {
    suits.forEach((s) => ranks.forEach(([r, v]) => cards.push({ id: `rm-${s}-${r}-${copy}`, suit: s, rank: r, value: v, label: `${s}${r}` })));
  }
  for (let j = 1; j <= 4; j++) {
    cards.push({ id: `rm-JOKER-${j}`, suit: "JOKER", rank: "JK", value: 25, label: `★${j}` });
  }
  return shuffle(cards, rand);
}

/** Canonical 108-card Phase 10 deck: 2×(4×1..12 = 96) + 8 Wilds + 4 Skips. */
export function buildPhase10Deck(rand: () => number): DigitalCard[] {
  const colors = ["R", "B", "G", "Y"];
  const cards: DigitalCard[] = [];
  for (const copy of ["a", "b"]) {
    for (const c of colors) {
      for (let v = 1; v <= 12; v++) {
        cards.push({ id: `p10-${c}-${v}-${copy}`, suit: c, rank: String(v), value: v <= 9 ? 5 : 10, label: `${c}${v}` });
      }
    }
  }
  for (let i = 1; i <= 8; i++) cards.push({ id: `p10-W-${i}`, suit: "W", rank: "Wild", value: 25, label: "Wild" });
  for (let i = 1; i <= 4; i++) cards.push({ id: `p10-S-${i}`, suit: "S", rank: "Skip", value: 15, label: "Skip" });
  return shuffle(cards, rand);
}

export function calcKniffelCategoryScore(dice: number[], cat: string): number {
  const counts = new Map<number, number>();
  dice.forEach((d) => counts.set(d, (counts.get(d) ?? 0) + 1));
  const sum = dice.reduce((a, b) => a + b, 0);
  const vals = Array.from(counts.values()).sort((a, b) => b - a);
  const uniq = Array.from(counts.keys()).sort((a, b) => a - b).join("");
  if (cat === "ones") return (counts.get(1) ?? 0) * 1;
  if (cat === "twos") return (counts.get(2) ?? 0) * 2;
  if (cat === "threes") return (counts.get(3) ?? 0) * 3;
  if (cat === "fours") return (counts.get(4) ?? 0) * 4;
  if (cat === "fives") return (counts.get(5) ?? 0) * 5;
  if (cat === "sixes") return (counts.get(6) ?? 0) * 6;
  if (cat === "three_kind") return vals[0] >= 3 ? sum : 0;
  if (cat === "four_kind") return vals[0] >= 4 ? sum : 0;
  if (cat === "full_house") return vals[0] === 3 && vals[1] === 2 ? 25 : 0;
  if (cat === "small_straight") return /(1234|2345|3456)/.test(uniq.replace(/(\d)\1/g, "$1")) ? 30 : 0;
  if (cat === "large_straight") return uniq === "12345" || uniq === "23456" ? 40 : 0;
  if (cat === "kniffel") return vals[0] === 5 ? 50 : 0;
  return sum;
}

function canFormTwoSets(hand: DigitalCard[], aNeed: number, bNeed: number): boolean {
  const counts = new Map<string, number>();
  let wilds = 0;
  for (const c of hand) {
    if (c.suit === "S") continue;
    if (c.suit === "W") wilds += 1;
    else counts.set(c.rank, (counts.get(c.rank) ?? 0) + 1);
  }
  const ranks = Array.from(counts.entries());
  if (ranks.length === 0) return wilds >= aNeed + bNeed;
  for (let i = 0; i < ranks.length; i++) {
    const needA = Math.max(0, aNeed - ranks[i][1]);
    if (needA > wilds) continue;
    const remWilds = wilds - needA;
    for (let j = 0; j < ranks.length; j++) {
      if (i === j) continue;
      if (Math.max(0, bNeed - ranks[j][1]) <= remWilds) return true;
    }
    if (bNeed <= remWilds) return true;
  }
  return false;
}

function canFormRun(hand: DigitalCard[], length: number, wildBudget: number): boolean {
  const nums = new Set(hand.filter((c) => c.suit !== "W" && c.suit !== "S").map((c) => Number(c.rank)));
  for (let start = 1; start <= 13 - length; start++) {
    let missing = 0;
    for (let v = start; v < start + length; v++) {
      if (!nums.has(v)) missing += 1;
    }
    if (missing <= wildBudget) return true;
  }
  return false;
}

function canFormSetAndRun(hand: DigitalCard[], setSize: number, runLen: number): boolean {
  const byRank = new Map<string, number>();
  let wilds = 0;
  for (const c of hand) {
    if (c.suit === "S") continue;
    if (c.suit === "W") wilds += 1;
    else byRank.set(c.rank, (byRank.get(c.rank) ?? 0) + 1);
  }
  for (const [rank, cnt] of byRank.entries()) {
    const needW = Math.max(0, setSize - cnt);
    if (needW > wilds) continue;
    const leftCards = hand.filter((c) => c.suit !== "W" && c.suit !== "S" && c.rank !== rank);
    if (canFormRun(leftCards, runLen, wilds - needW)) return true;
  }
  return wilds >= setSize && canFormRun(hand, runLen, wilds - setSize);
}

/** Exact validator for all 10 canonical Phase 10 phases. */
export function canCheckPhase(hand: DigitalCard[], phase: number): boolean {
  const wilds = hand.filter((c) => c.suit === "W").length;
  if (phase === 1) return canFormTwoSets(hand, 3, 3);
  if (phase === 2) return canFormSetAndRun(hand, 3, 4);
  if (phase === 3) return canFormSetAndRun(hand, 4, 4);
  if (phase === 4) return canFormRun(hand, 7, wilds);
  if (phase === 5) return canFormRun(hand, 8, wilds);
  if (phase === 6) return canFormRun(hand, 9, wilds);
  if (phase === 7) return canFormTwoSets(hand, 4, 4);
  if (phase === 8) {
    const bySuit = new Map<string, number>();
    hand.filter((c) => c.suit !== "W" && c.suit !== "S").forEach((c) => bySuit.set(c.suit, (bySuit.get(c.suit) ?? 0) + 1));
    return Math.max(0, ...Array.from(bySuit.values())) + wilds >= 7;
  }
  if (phase === 9) return canFormTwoSets(hand, 5, 2);
  if (phase === 10) return canFormTwoSets(hand, 5, 3);
  return false;
}

const ROMME_RANK_NUM: Record<string, number> = { A: 1, "2": 2, "3": 3, "4": 4, "5": 5, "6": 6, "7": 7, "8": 8, "9": 9, "10": 10, J: 11, Q: 12, K: 13 };

export function findRommeMelds(hand: DigitalCard[]): Array<{ kind: "set" | "run"; cards: DigitalCard[]; points: number }> {
  const melds: Array<{ kind: "set" | "run"; cards: DigitalCard[]; points: number }> = [];
  const usedIds = new Set<string>();
  const jokers = hand.filter((c) => c.suit === "JOKER");
  let jokerIdx = 0;

  // 1. Find sets (3+ same rank, distinct suits)
  const byRank = new Map<string, DigitalCard[]>();
  hand.filter((c) => c.suit !== "JOKER").forEach((c) => byRank.set(c.rank, [...(byRank.get(c.rank) ?? []), c]));
  for (const [, group] of byRank) {
    const uniqueSuit: DigitalCard[] = [];
    const seenSuits = new Set<string>();
    for (const c of group) {
      if (!seenSuits.has(c.suit) && !usedIds.has(c.id)) {
        seenSuits.add(c.suit);
        uniqueSuit.push(c);
      }
    }
    if (uniqueSuit.length >= 3) {
      uniqueSuit.forEach((c) => usedIds.add(c.id));
      melds.push({ kind: "set", cards: uniqueSuit, points: uniqueSuit.reduce((s, c) => s + c.value, 0) });
    } else if (uniqueSuit.length === 2 && jokerIdx < jokers.length) {
      const jk = jokers[jokerIdx++];
      const setCards = [...uniqueSuit, jk];
      uniqueSuit.forEach((c) => usedIds.add(c.id));
      melds.push({ kind: "set", cards: setCards, points: uniqueSuit.reduce((s, c) => s + c.value, 0) + uniqueSuit[0].value });
    }
  }

  // 2. Find runs (3+ consecutive same suit)
  const bySuit = new Map<string, DigitalCard[]>();
  hand.filter((c) => c.suit !== "JOKER" && !usedIds.has(c.id)).forEach((c) => bySuit.set(c.suit, [...(bySuit.get(c.suit) ?? []), c]));
  for (const [, suitCards] of bySuit) {
    const sorted = [...suitCards].sort((a, b) => (ROMME_RANK_NUM[a.rank] ?? 0) - (ROMME_RANK_NUM[b.rank] ?? 0));
    const dedup: DigitalCard[] = [];
    for (const c of sorted) {
      if (dedup.length === 0 || dedup[dedup.length - 1].rank !== c.rank) dedup.push(c);
    }
    let run: DigitalCard[] = [];
    for (const c of dedup) {
      if (run.length === 0 || ROMME_RANK_NUM[c.rank] === ROMME_RANK_NUM[run[run.length - 1].rank] + 1) {
        run.push(c);
      } else {
        if (run.length >= 3) melds.push({ kind: "run", cards: run, points: run.reduce((s, x) => s + x.value, 0) });
        run = [c];
      }
    }
    if (run.length >= 3) melds.push({ kind: "run", cards: run, points: run.reduce((s, x) => s + x.value, 0) });
  }
  return melds;
}

export function hasRommeMeld(hand: DigitalCard[]): boolean {
  return findRommeMelds(hand).length > 0;
}

export function canLayOffCard(meld: { kind: "set" | "run"; cards: DigitalCard[] }, card: DigitalCard): boolean {
  if (card.suit === "JOKER") return true;
  if (meld.kind === "set") {
    const base = meld.cards.find((c) => c.suit !== "JOKER");
    return Boolean(base && base.rank === card.rank && !meld.cards.some((c) => c.suit === card.suit) && meld.cards.length < 4);
  }
  const nonJokers = meld.cards.filter((c) => c.suit !== "JOKER");
  if (nonJokers.length === 0 || card.suit !== nonJokers[0].suit) return false;
  const nums = nonJokers.map((c) => ROMME_RANK_NUM[c.rank] ?? 0).sort((a, b) => a - b);
  const v = ROMME_RANK_NUM[card.rank] ?? 0;
  return v === nums[0] - 1 || v === nums[nums.length - 1] + 1;
}
