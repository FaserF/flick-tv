// SPDX-License-Identifier: GPL-3.0-only
export type QwixxColor = "red" | "yellow" | "green" | "blue";

export interface DigitalCard {
  id: string;
  suit: string;
  rank: string;
  value: number;
  label: string;
}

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

export function buildArschlochDeck(rand: () => number): DigitalCard[] {
  const suits = ["♠", "♥", "♦", "♣"];
  const ranks = ["7", "8", "9", "10", "J", "Q", "K", "A"];
  const cards: DigitalCard[] = [];
  suits.forEach((s) => ranks.forEach((r, idx) => cards.push({ id: `ar-${s}-${r}`, suit: s, rank: r, value: idx + 7, label: `${s}${r}` })));
  return shuffle(cards, rand);
}

export function buildRommeDeck(rand: () => number): DigitalCard[] {
  const suits = ["♠", "♥", "♦", "♣"];
  const ranks: Array<[string, number]> = [["A", 11], ["2", 2], ["3", 3], ["4", 4], ["5", 5], ["6", 6], ["7", 7], ["8", 8], ["9", 9], ["10", 10], ["J", 10], ["Q", 10], ["K", 10]];
  const cards: DigitalCard[] = [];
  suits.forEach((s) => ranks.forEach(([r, v]) => cards.push({ id: `rm-${s}-${r}`, suit: s, rank: r, value: v, label: `${s}${r}` })));
  return shuffle(cards, rand);
}

export function buildPhase10Deck(rand: () => number): DigitalCard[] {
  const colors = ["R", "B", "G", "Y"];
  const cards: DigitalCard[] = [];
  for (const c of colors) {
    for (let v = 1; v <= 12; v++) cards.push({ id: `p10-${c}-${v}-a`, suit: c, rank: String(v), value: v <= 9 ? 5 : 10, label: `${c}${v}` });
  }
  for (let i = 1; i <= 4; i++) cards.push({ id: `p10-W-${i}`, suit: "W", rank: "Wild", value: 25, label: "Wild" });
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

export function canCheckPhase(hand: DigitalCard[], phase: number): boolean {
  const byRank = new Map<string, number>();
  const bySuit = new Map<string, number>();
  let wilds = 0;
  for (const c of hand) {
    if (c.suit === "W") wilds += 1;
    else {
      byRank.set(c.rank, (byRank.get(c.rank) ?? 0) + 1);
      bySuit.set(c.suit, (bySuit.get(c.suit) ?? 0) + 1);
    }
  }
  const sets = Array.from(byRank.values()).sort((a, b) => b - a);
  const maxSuit = Math.max(0, ...Array.from(bySuit.values())) + wilds;
  const nums = Array.from(new Set(hand.filter((c) => c.suit !== "W").map((c) => Number(c.rank)))).sort((a, b) => a - b);
  let longestRun = nums.length > 0 ? 1 : 0;
  let cur = 1;
  for (let i = 1; i < nums.length; i++) {
    if (nums[i] === nums[i - 1] + 1) { cur += 1; longestRun = Math.max(longestRun, cur); }
    else cur = 1;
  }
  longestRun += wilds;
  if (phase === 1) return (sets[0] ?? 0) + (sets[1] ?? 0) + wilds >= 6 || (hand.length >= 6 && (sets[0] ?? 0) + wilds >= 3 && (sets[1] ?? 0) >= 2);
  if (phase === 2 || phase === 3) return (sets[0] ?? 0) + wilds >= 3 && longestRun >= 4;
  if (phase === 8) return maxSuit >= 7;
  return longestRun >= 4 || (sets[0] ?? 0) + wilds >= 4;
}

export function hasRommeMeld(hand: DigitalCard[]): boolean {
  const byRank = new Map<string, DigitalCard[]>();
  hand.forEach((c) => byRank.set(c.rank, [...(byRank.get(c.rank) ?? []), c]));
  return Array.from(byRank.values()).some((g) => g.length >= 3);
}
