// SPDX-License-Identifier: GPL-3.0-only
import type { SudokuDifficulty, SudokuVariant } from "./types";

export interface SudokuCampaignLevel {
  level: number;
  name: string;
  variant: SudokuVariant;
  difficulty: SudokuDifficulty;
  parSec: number;
}

export const SUDOKU_CAMPAIGN_LEVELS: SudokuCampaignLevel[] = [
  { level: 1, name: "First Steps", variant: "mini6x6", difficulty: "easy", parSec: 90 },
  { level: 2, name: "Corner Logic", variant: "mini6x6", difficulty: "easy", parSec: 120 },
  { level: 3, name: "Six-Box Rhythm", variant: "mini6x6", difficulty: "medium", parSec: 150 },
  { level: 4, name: "Morning Grid", variant: "standard", difficulty: "easy", parSec: 240 },
  { level: 5, name: "Hidden Pairs", variant: "standard", difficulty: "easy", parSec: 270 },
  { level: 6, name: "Box Sweep", variant: "standard", difficulty: "easy", parSec: 300 },
  { level: 7, name: "X-Mark Intro", variant: "diagonal", difficulty: "easy", parSec: 300 },
  { level: 8, name: "Center Cross", variant: "diagonal", difficulty: "medium", parSec: 360 },
  { level: 9, name: "Window Pane", variant: "hyper", difficulty: "easy", parSec: 360 },
  { level: 10, name: "Golden Ratios", variant: "standard", difficulty: "medium", parSec: 360 },
  { level: 11, name: "Midpoint Trial", variant: "standard", difficulty: "medium", parSec: 420 },
  { level: 12, name: "Dual Diagonals", variant: "diagonal", difficulty: "medium", parSec: 420 },
  { level: 13, name: "Four Windows", variant: "hyper", difficulty: "medium", parSec: 480 },
  { level: 14, name: "Narrow Lanes", variant: "standard", difficulty: "hard", parSec: 480 },
  { level: 15, name: "Iron Boxes", variant: "standard", difficulty: "hard", parSec: 540 },
  { level: 16, name: "Slash Master", variant: "diagonal", difficulty: "hard", parSec: 540 },
  { level: 17, name: "Hyper Frame", variant: "hyper", difficulty: "hard", parSec: 600 },
  { level: 18, name: "Sparse Horizon", variant: "standard", difficulty: "expert", parSec: 600 },
  { level: 19, name: "Diagonal Apex", variant: "diagonal", difficulty: "expert", parSec: 660 },
  { level: 20, name: "Hyper Labyrinth", variant: "hyper", difficulty: "expert", parSec: 720 },
  { level: 21, name: "Grandmaster Crown", variant: "standard", difficulty: "expert", parSec: 780 },
];

const CAMPAIGN_STORAGE_KEY = "shl.nexscore.sudoku_campaign.v1";

export function loadCampaignProgress(): number[] {
  try {
    if (typeof localStorage === "undefined") return [];
    const raw = localStorage.getItem(CAMPAIGN_STORAGE_KEY);
    if (!raw) return [];
    const arr = JSON.parse(raw);
    return Array.isArray(arr) ? arr.map(Number).filter((n) => n >= 1 && n <= 21) : [];
  } catch {
    return [];
  }
}

export function recordCampaignWin(levelNum: number): number[] {
  const set = new Set(loadCampaignProgress());
  set.add(levelNum);
  const next = Array.from(set).sort((a, b) => a - b);
  try {
    if (typeof localStorage !== "undefined") {
      localStorage.setItem(CAMPAIGN_STORAGE_KEY, JSON.stringify(next));
    }
  } catch {
    // Ignore storage errors
  }
  return next;
}
