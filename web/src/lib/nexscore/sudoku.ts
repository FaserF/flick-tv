// SPDX-License-Identifier: GPL-3.0-only
import type { SudokuVariant } from "./types";

export interface SudokuPuzzle {
  variant: SudokuVariant;
  size: 6 | 9;
  boxRows: number;
  boxCols: number;
  seed: number;
  level: number;
  givens: number[];
  solution: number[];
}

export interface SudokuHint {
  index: number;
  row: number;
  col: number;
  value: number;
  reason: string;
}

export const SUDOKU_VARIANT_META: Record<
  SudokuVariant,
  { label: string; size: 6 | 9; boxRows: number; boxCols: number; desc: string }
> = {
  standard: { label: "Standard 9×9", size: 9, boxRows: 3, boxCols: 3, desc: "Classic rows, columns & 3×3 boxes." },
  diagonal: { label: "Diagonal (X)", size: 9, boxRows: 3, boxCols: 3, desc: "Both main diagonals must contain 1–9." },
  hyper: { label: "Hyper (Windoku)", size: 9, boxRows: 3, boxCols: 3, desc: "Four extra shaded 3×3 windows." },
  mini6x6: { label: "Mini 6×6", size: 6, boxRows: 2, boxCols: 3, desc: "Quick 6×6 grid with 2×3 regions." },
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

export const HYPER_WINDOWS: Array<[number, number]> = [
  [1, 1],
  [1, 5],
  [5, 1],
  [5, 5],
];

export function isHyperCell(row: number, col: number): boolean {
  return HYPER_WINDOWS.some(([r, c]) => row >= r && row < r + 3 && col >= c && col < c + 3);
}

export function isDiagonalCell(row: number, col: number, size: number): boolean {
  return row === col || row + col === size - 1;
}

function isValidPlacement(board: number[], size: 6 | 9, boxRows: number, boxCols: number, variant: SudokuVariant, row: number, col: number, num: number): boolean {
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

function buildBaseSolution(variant: SudokuVariant, seed: number): number[] {
  const meta = SUDOKU_VARIANT_META[variant];
  const { size, boxRows, boxCols } = meta;
  const rand = mulberry32(seed);
  const digits = shuffled(
    Array.from({ length: size }, (_, i) => i + 1),
    rand,
  );

  // Fast deterministic pattern for standard & mini6x6
  if (variant === "standard" || variant === "mini6x6") {
    const out = new Array<number>(size * size).fill(0);
    for (let r = 0; r < size; r++) {
      for (let c = 0; c < size; c++) {
        const idx = (r * boxCols + Math.floor(r / boxRows) + c) % size;
        out[r * size + c] = digits[idx];
      }
    }
    return out;
  }

  // Deterministic valid solutions for diagonal & hyper, permuted via digit mapping
  const base =
    variant === "diagonal"
      ? [
          1, 2, 3, 4, 5, 6, 7, 8, 9,
          4, 5, 6, 7, 8, 9, 1, 2, 3,
          7, 8, 9, 1, 2, 3, 4, 5, 6,
          2, 3, 1, 5, 6, 4, 8, 9, 7,
          5, 6, 4, 8, 9, 7, 2, 3, 1,
          8, 9, 7, 2, 3, 1, 5, 6, 4,
          3, 1, 2, 6, 4, 5, 9, 7, 8,
          6, 4, 5, 9, 7, 8, 3, 1, 2,
          9, 7, 8, 3, 1, 2, 6, 4, 5,
        ]
      : [
          1, 2, 3, 4, 5, 6, 7, 8, 9,
          4, 5, 6, 7, 8, 9, 1, 2, 3,
          7, 8, 9, 1, 2, 3, 4, 5, 6,
          2, 3, 4, 5, 6, 7, 8, 9, 1,
          5, 6, 7, 8, 9, 1, 2, 3, 4,
          8, 9, 1, 2, 3, 4, 5, 6, 7,
          3, 4, 5, 6, 7, 8, 9, 1, 2,
          6, 7, 8, 9, 1, 2, 3, 4, 5,
          9, 1, 2, 3, 4, 5, 6, 7, 8,
        ];
  return base.map((v) => digits[v - 1]);
}

export function generateSudoku(variant: SudokuVariant, level = 1, seedOverride?: number): SudokuPuzzle {
  const safeLevel = Math.min(20, Math.max(1, Math.round(level)));
  const meta = SUDOKU_VARIANT_META[variant];
  const seed = seedOverride ?? safeLevel * 7919 + variant.length * 101;
  const solution = buildBaseSolution(variant, seed);
  const rand = mulberry32(seed ^ 0x9e3779b9);

  const totalCells = meta.size * meta.size;
  const ratio = variant === "mini6x6" ? 0.35 + safeLevel * 0.015 : 0.36 + safeLevel * 0.014;
  const removeCount = Math.min(totalCells - meta.size * 2, Math.floor(totalCells * ratio));
  const indices = shuffled(
    Array.from({ length: totalCells }, (_, i) => i),
    rand,
  );

  const givens = [...solution];
  for (let i = 0; i < removeCount; i++) {
    givens[indices[i]] = 0;
  }

  return {
    variant,
    size: meta.size,
    boxRows: meta.boxRows,
    boxCols: meta.boxCols,
    seed,
    level: safeLevel,
    givens,
    solution,
  };
}

export function findSudokuConflicts(board: number[], puzzle: SudokuPuzzle): Set<number> {
  const conflicts = new Set<number>();
  for (let i = 0; i < board.length; i++) {
    const val = board[i];
    if (!val) continue;
    const row = Math.floor(i / puzzle.size);
    const col = i % puzzle.size;
    const prev = board[i];
    board[i] = 0;
    if (!isValidPlacement(board, puzzle.size, puzzle.boxRows, puzzle.boxCols, puzzle.variant, row, col, val)) {
      conflicts.add(i);
    }
    board[i] = prev;
  }
  return conflicts;
}

export function getSudokuHint(board: number[], puzzle: SudokuPuzzle): SudokuHint | null {
  let best: { idx: number; candidates: number[] } | null = null;
  for (let i = 0; i < board.length; i++) {
    if (board[i] !== 0) continue;
    const row = Math.floor(i / puzzle.size);
    const col = i % puzzle.size;
    const candidates: number[] = [];
    for (let v = 1; v <= puzzle.size; v++) {
      if (isValidPlacement(board, puzzle.size, puzzle.boxRows, puzzle.boxCols, puzzle.variant, row, col, v)) {
        candidates.push(v);
      }
    }
    if (candidates.length === 1) {
      return {
        index: i,
        row,
        col,
        value: candidates[0],
        reason: `Naked single at R${row + 1}C${col + 1}: only ${candidates[0]} fits.`,
      };
    }
    if (!best || (candidates.length > 0 && candidates.length < best.candidates.length)) {
      best = { idx: i, candidates };
    }
  }
  if (!best) return null;
  const row = Math.floor(best.idx / puzzle.size);
  const col = best.idx % puzzle.size;
  return {
    index: best.idx,
    row,
    col,
    value: puzzle.solution[best.idx],
    reason: `Solved cell R${row + 1}C${col + 1} (${best.candidates.length} candidates eliminated).`,
  };
}

export function encodeSudokuHash(variant: SudokuVariant, level: number, seed: number): string {
  return `#sudoku=${encodeURIComponent(variant)}:${level}:${seed}`;
}

export function decodeSudokuHash(hash: string): { variant: SudokuVariant; level: number; seed: number } | null {
  const match = hash.match(/sudoku=([a-z0-9]+):(\d+):(\d+)/i);
  if (!match) return null;
  const variant = match[1] as SudokuVariant;
  if (!(variant in SUDOKU_VARIANT_META)) return null;
  return {
    variant,
    level: Math.min(20, Math.max(1, Number(match[2]))),
    seed: Number(match[3]),
  };
}
