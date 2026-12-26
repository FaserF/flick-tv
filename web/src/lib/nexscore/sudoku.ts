// SPDX-License-Identifier: GPL-3.0-only
import type { SudokuDifficulty, SudokuVariant } from "./types";

export interface SudokuPuzzle {
  variant: SudokuVariant;
  size: 6 | 9;
  boxRows: number;
  boxCols: number;
  seed: number;
  level: number;
  difficulty: SudokuDifficulty;
  givens: number[];
  solution: number[];
}

export type SudokuHintKind = "NAKED_SINGLE" | "HIDDEN_ROW" | "HIDDEN_COL" | "HIDDEN_BLOCK" | "REVEAL";

export interface SudokuHint {
  kind: SudokuHintKind;
  index: number;
  row: number;
  col: number;
  value: number;
  reason: string;
}

export interface SudokuStats {
  played: number;
  won: number;
  streak: number;
  bestTimeSec: number | null;
}

const STATS_KEY = "shl.nexscore.sudoku.stats.v1";

export const SUDOKU_VARIANT_META: Record<
  SudokuVariant,
  { label: string; size: 6 | 9; boxRows: number; boxCols: number; desc: string }
> = {
  standard: { label: "Standard 9×9", size: 9, boxRows: 3, boxCols: 3, desc: "Classic rows, columns & 3×3 boxes." },
  diagonal: { label: "Diagonal (X)", size: 9, boxRows: 3, boxCols: 3, desc: "Both main diagonals must contain 1–9." },
  hyper: { label: "Hyper (Windoku)", size: 9, boxRows: 3, boxCols: 3, desc: "Four extra shaded 3×3 windows." },
  mini6x6: { label: "Mini 6×6", size: 6, boxRows: 2, boxCols: 3, desc: "Quick 6×6 grid with 2×3 regions." },
};

export const HYPER_WINDOWS: Array<[number, number]> = [
  [1, 1],
  [1, 5],
  [5, 1],
  [5, 5],
];

const DIFFICULTY_LEVEL_MAP: Record<SudokuDifficulty, number> = {
  easy: 2,
  medium: 7,
  hard: 13,
  expert: 18,
};

function mulberry32(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a += 0x6d2b79f5;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t ^= t + Math.imul(t ^ (t >>> 7), 61 | t);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function shuffled<T>(arr: T[], rand: () => number): T[] {
  const copy = [...arr];
  for (let i = copy.length - 1; i > 0; i--) {
    const j = Math.floor(rand() * (i + 1));
    [copy[i], copy[j]] = [copy[j], copy[i]];
  }
  return copy;
}

export function isHyperCell(row: number, col: number): boolean {
  return HYPER_WINDOWS.some(([r, c]) => row >= r && row < r + 3 && col >= c && col < c + 3);
}

export function isDiagonalCell(row: number, col: number, size: number): boolean {
  return row === col || row + col === size - 1;
}

export function isValidPlacement(
  board: number[],
  size: 6 | 9,
  boxRows: number,
  boxCols: number,
  variant: SudokuVariant,
  row: number,
  col: number,
  num: number,
): boolean {
  for (let i = 0; i < size; i++) {
    if (board[row * size + i] === num || board[i * size + col] === num) return false;
  }
  const br = Math.floor(row / boxRows) * boxRows;
  const bc = Math.floor(col / boxCols) * boxCols;
  for (let r = br; r < br + boxRows; r++) {
    for (let c = bc; c < bc + boxCols; c++) {
      if (board[r * size + c] === num) return false;
    }
  }
  if (variant === "diagonal") {
    if (row === col) {
      for (let i = 0; i < size; i++) if (board[i * size + i] === num) return false;
    }
    if (row + col === size - 1) {
      for (let i = 0; i < size; i++) if (board[i * size + (size - 1 - i)] === num) return false;
    }
  }
  if (variant === "hyper") {
    for (const [hr, hc] of HYPER_WINDOWS) {
      if (row >= hr && row < hr + 3 && col >= hc && col < hc + 3) {
        for (let r = hr; r < hr + 3; r++) {
          for (let c = hc; c < hc + 3; c++) {
            if (board[r * size + c] === num) return false;
          }
        }
      }
    }
  }
  return true;
}

function getCandidates(
  board: number[],
  size: 6 | 9,
  boxRows: number,
  boxCols: number,
  variant: SudokuVariant,
  idx: number,
): number[] {
  const row = Math.floor(idx / size);
  const col = idx % size;
  const out: number[] = [];
  for (let v = 1; v <= size; v++) {
    if (isValidPlacement(board, size, boxRows, boxCols, variant, row, col, v)) out.push(v);
  }
  return out;
}

function pickMrvCell(
  board: number[],
  size: 6 | 9,
  boxRows: number,
  boxCols: number,
  variant: SudokuVariant,
): { idx: number; candidates: number[] } | null {
  let best: { idx: number; candidates: number[] } | null = null;
  for (let i = 0; i < board.length; i++) {
    if (board[i] !== 0) continue;
    const candidates = getCandidates(board, size, boxRows, boxCols, variant, i);
    if (candidates.length === 0) return { idx: i, candidates };
    if (!best || candidates.length < best.candidates.length) {
      best = { idx: i, candidates };
      if (candidates.length === 1) return best;
    }
  }
  return best;
}

export function solveSudokuMRV(
  initial: number[],
  variant: SudokuVariant,
  rand?: () => number,
): number[] | null {
  const { size, boxRows, boxCols } = SUDOKU_VARIANT_META[variant];
  const board = [...initial];
  const backtrack = (): boolean => {
    const pick = pickMrvCell(board, size, boxRows, boxCols, variant);
    if (!pick) return true;
    if (pick.candidates.length === 0) return false;
    const order = rand ? shuffled(pick.candidates, rand) : pick.candidates;
    for (const v of order) {
      board[pick.idx] = v;
      if (backtrack()) return true;
      board[pick.idx] = 0;
    }
    return false;
  };
  return backtrack() ? board : null;
}

export function countSudokuSolutions(initial: number[], variant: SudokuVariant, limit = 2): number {
  const { size, boxRows, boxCols } = SUDOKU_VARIANT_META[variant];
  const board = [...initial];
  let count = 0;
  const search = (): void => {
    if (count >= limit) return;
    const pick = pickMrvCell(board, size, boxRows, boxCols, variant);
    if (!pick) {
      count += 1;
      return;
    }
    if (pick.candidates.length === 0) return;
    for (const v of pick.candidates) {
      board[pick.idx] = v;
      search();
      board[pick.idx] = 0;
      if (count >= limit) return;
    }
  };
  search();
  return count;
}

function targetRemovals(variant: SudokuVariant, level: number): number {
  const total = SUDOKU_VARIANT_META[variant].size ** 2;
  if (variant === "mini6x6") {
    return Math.min(22, Math.max(12, Math.round(12 + (level - 1) * 0.5)));
  }
  // 81 cells: leave ~46 givens at easy/level 1 down to ~28 givens at expert/level 20
  const base = variant === "hyper" ? 36 : variant === "diagonal" ? 37 : 38;
  return Math.min(total - 27, Math.round(base + (level - 1) * 0.8));
}

export function difficultyToLevel(difficulty: SudokuDifficulty): number {
  return DIFFICULTY_LEVEL_MAP[difficulty];
}

export function levelToDifficulty(level: number): SudokuDifficulty {
  if (level <= 4) return "easy";
  if (level <= 10) return "medium";
  if (level <= 15) return "hard";
  return "expert";
}

export function generateSudoku(
  variant: SudokuVariant,
  level = 1,
  seedOverride?: number,
  difficulty?: SudokuDifficulty,
): SudokuPuzzle {
  const safeLevel = Math.min(20, Math.max(1, Math.round(difficulty ? difficultyToLevel(difficulty) : level)));
  const resolvedDiff = difficulty ?? levelToDifficulty(safeLevel);
  const meta = SUDOKU_VARIANT_META[variant];
  const seed = seedOverride ?? safeLevel * 7919 + variant.length * 101;
  const rand = mulberry32(seed);
  const totalCells = meta.size * meta.size;

  const empty = new Array<number>(totalCells).fill(0);
  const solution = solveSudokuMRV(empty, variant, rand);
  if (!solution) {
    throw new Error(`Failed to generate ${variant} Sudoku for seed ${seed}`);
  }

  const givens = [...solution];
  const indices = shuffled(Array.from({ length: totalCells }, (_, i) => i), mulberry32(seed ^ 0x9e3779b9));
  const goal = targetRemovals(variant, safeLevel);
  let removed = 0;

  // Enforce unique solution (count === 1) when carving clues, bounded for instant UI generation
  const maxUniqueChecks = variant === "hyper" ? 24 : variant === "diagonal" ? 30 : 48;
  let checks = 0;
  for (const idx of indices) {
    if (removed >= goal) break;
    const saved = givens[idx];
    givens[idx] = 0;
    if (checks < maxUniqueChecks) {
      checks += 1;
      if (countSudokuSolutions(givens, variant, 2) !== 1) {
        givens[idx] = saved;
        continue;
      }
    }
    removed += 1;
  }

  return {
    variant,
    size: meta.size,
    boxRows: meta.boxRows,
    boxCols: meta.boxCols,
    seed,
    level: safeLevel,
    difficulty: resolvedDiff,
    givens,
    solution,
  };
}

export function generateDailySudoku(variant: SudokuVariant = "standard", date = new Date()): SudokuPuzzle {
  const y = date.getUTCFullYear();
  const m = date.getUTCMonth() + 1;
  const d = date.getUTCDate();
  const seed = y * 10000 + m * 100 + d + variant.charCodeAt(0) * 131;
  return generateSudoku(variant, 8, seed, "medium");
}

export function findSudokuConflicts(board: number[], puzzle: SudokuPuzzle): Set<number> {
  const conflicts = new Set<number>();
  const copy = [...board];
  for (let i = 0; i < copy.length; i++) {
    const val = copy[i];
    if (!val) continue;
    const row = Math.floor(i / puzzle.size);
    const col = i % puzzle.size;
    copy[i] = 0;
    if (!isValidPlacement(copy, puzzle.size, puzzle.boxRows, puzzle.boxCols, puzzle.variant, row, col, val)) {
      conflicts.add(i);
    }
    copy[i] = val;
  }
  return conflicts;
}

function findHiddenSingleInUnit(
  unitIndices: number[],
  candMap: Map<number, number[]>,
  size: number,
  kind: "HIDDEN_ROW" | "HIDDEN_COL" | "HIDDEN_BLOCK",
  label: string,
): SudokuHint | null {
  for (let v = 1; v <= size; v++) {
    const spots = unitIndices.filter((idx) => (candMap.get(idx) ?? []).includes(v));
    if (spots.length === 1) {
      const idx = spots[0];
      const row = Math.floor(idx / size);
      const col = idx % size;
      return {
        kind,
        index: idx,
        row,
        col,
        value: v,
        reason: `${kind}: R${row + 1}C${col + 1} is the only cell for ${v} in ${label}.`,
      };
    }
  }
  return null;
}

export function getSudokuHint(board: number[], puzzle: SudokuPuzzle): SudokuHint | null {
  const { size, boxRows, boxCols, variant } = puzzle;
  const candMap = new Map<number, number[]>();
  for (let i = 0; i < board.length; i++) {
    if (board[i] !== 0) continue;
    const cands = getCandidates(board, size, boxRows, boxCols, variant, i);
    candMap.set(i, cands);
    if (cands.length === 1) {
      const row = Math.floor(i / size);
      const col = i % size;
      return {
        kind: "NAKED_SINGLE",
        index: i,
        row,
        col,
        value: cands[0],
        reason: `NAKED_SINGLE: R${row + 1}C${col + 1} only accepts ${cands[0]}.`,
      };
    }
  }
  for (let r = 0; r < size; r++) {
    const rowUnits = Array.from({ length: size }, (_, c) => r * size + c);
    const h = findHiddenSingleInUnit(rowUnits, candMap, size, "HIDDEN_ROW", `row ${r + 1}`);
    if (h) return h;
  }
  for (let c = 0; c < size; c++) {
    const colUnits = Array.from({ length: size }, (_, r) => r * size + c);
    const h = findHiddenSingleInUnit(colUnits, candMap, size, "HIDDEN_COL", `column ${c + 1}`);
    if (h) return h;
  }
  for (let br = 0; br < size; br += boxRows) {
    for (let bc = 0; bc < size; bc += boxCols) {
      const blockUnits: number[] = [];
      for (let r = br; r < br + boxRows; r++) {
        for (let c = bc; c < bc + boxCols; c++) blockUnits.push(r * size + c);
      }
      const h = findHiddenSingleInUnit(blockUnits, candMap, size, "HIDDEN_BLOCK", `box (${br / boxRows + 1},${bc / boxCols + 1})`);
      if (h) return h;
    }
  }
  const firstEmpty = board.findIndex((v) => v === 0);
  if (firstEmpty === -1) return null;
  const row = Math.floor(firstEmpty / size);
  const col = firstEmpty % size;
  return {
    kind: "REVEAL",
    index: firstEmpty,
    row,
    col,
    value: puzzle.solution[firstEmpty],
    reason: `REVEAL: R${row + 1}C${col + 1} is ${puzzle.solution[firstEmpty]}.`,
  };
}

export function createCustomSudokuPuzzle(variant: SudokuVariant, givens: number[]): SudokuPuzzle | null {
  const { size, boxRows, boxCols } = SUDOKU_VARIANT_META[variant];
  if (givens.length !== size * size) return null;
  const tmp: SudokuPuzzle = { variant, size, boxRows, boxCols, seed: 0, level: 1, difficulty: "medium", givens, solution: [] };
  if (findSudokuConflicts(givens, tmp).size > 0) return null;
  const solution = solveSudokuMRV(givens, variant);
  if (!solution) return null;
  return { ...tmp, solution };
}

export function encodeSudokuShareCode(variant: SudokuVariant, level: number, seed: number): string {
  const code = variant === "standard" ? "S" : variant === "diagonal" ? "D" : variant === "hyper" ? "H" : "M";
  return `NEX-${code}-${level}-${seed.toString(36).toUpperCase()}`;
}

export function decodeSudokuShareCode(raw: string): { variant: SudokuVariant; level: number; seed: number } | null {
  const trimmed = raw.trim();
  const match = trimmed.match(/^NEX-([SDHM])-(\d{1,2})-([0-9A-Z]+)$/i);
  if (match) {
    const codeMap: Record<string, SudokuVariant> = { S: "standard", D: "diagonal", H: "hyper", M: "mini6x6" };
    const variant = codeMap[match[1].toUpperCase()];
    const seed = parseInt(match[3], 36);
    if (!Number.isFinite(seed)) return null;
    return { variant, level: Math.min(20, Math.max(1, Number(match[2]))), seed };
  }
  return decodeSudokuHash(trimmed);
}

export function encodeSudokuHash(variant: SudokuVariant, level: number, seed: number): string {
  return `#sudoku=${encodeURIComponent(variant)}:${level}:${seed}`;
}

export function decodeSudokuHash(hash: string): { variant: SudokuVariant; level: number; seed: number } | null {
  const match = hash.match(/sudoku=([a-z0-9]+):(\d+):(\d+)/i);
  if (!match) return null;
  const variant = match[1] as SudokuVariant;
  if (!(variant in SUDOKU_VARIANT_META)) return null;
  return { variant, level: Math.min(20, Math.max(1, Number(match[2]))), seed: Number(match[3]) };
}

export function loadSudokuStats(): SudokuStats {
  try {
    if (typeof localStorage === "undefined") return { played: 0, won: 0, streak: 0, bestTimeSec: null };
    const raw = localStorage.getItem(STATS_KEY);
    if (!raw) return { played: 0, won: 0, streak: 0, bestTimeSec: null };
    const parsed = JSON.parse(raw) as Partial<SudokuStats>;
    return {
      played: Number(parsed.played) || 0,
      won: Number(parsed.won) || 0,
      streak: Number(parsed.streak) || 0,
      bestTimeSec: typeof parsed.bestTimeSec === "number" ? parsed.bestTimeSec : null,
    };
  } catch {
    return { played: 0, won: 0, streak: 0, bestTimeSec: null };
  }
}

export function recordSudokuResult(won: boolean, elapsedSec: number): SudokuStats {
  const prev = loadSudokuStats();
  const next: SudokuStats = {
    played: prev.played + 1,
    won: prev.won + (won ? 1 : 0),
    streak: won ? prev.streak + 1 : 0,
    bestTimeSec: won ? (prev.bestTimeSec === null ? elapsedSec : Math.min(prev.bestTimeSec, elapsedSec)) : prev.bestTimeSec,
  };
  try {
    if (typeof localStorage !== "undefined") localStorage.setItem(STATS_KEY, JSON.stringify(next));
  } catch {
    // ignore storage errors
  }
  return next;
}
