// SPDX-License-Identifier: GPL-3.0-only
import type { NexScoreActiveSave, NexScoreGroup, NexScorePlayer, NexScoreSession } from "./types";

const AUTOSAVE_KEY = "shl.nexscore.autosaves.v1";
const FAVORITES_KEY = "shl.nexscore.favorites.v1";
const ADULT_MODE_KEY = "shl.nexscore.adult_mode.v1";

export function loadAutoSaves(): NexScoreActiveSave[] {
  try {
    if (typeof localStorage === "undefined") return [];
    const raw = localStorage.getItem(AUTOSAVE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? (parsed as NexScoreActiveSave[]) : [];
  } catch {
    return [];
  }
}

export function saveAutoSaves(saves: NexScoreActiveSave[]): void {
  try {
    if (typeof localStorage !== "undefined") {
      localStorage.setItem(AUTOSAVE_KEY, JSON.stringify(saves.slice(0, 12)));
    }
  } catch {
    // Ignore storage quota errors
  }
}

export function upsertAutoSave(save: NexScoreActiveSave): NexScoreActiveSave[] {
  const existing = loadAutoSaves().filter((s) => s.id !== save.id);
  const next = [{ ...save, savedAt: save.savedAt || new Date().toISOString(), updated_at_ms: Date.now() }, ...existing].slice(0, 12);
  saveAutoSaves(next);
  return next;
}

export function removeAutoSave(id: string): NexScoreActiveSave[] {
  const next = loadAutoSaves().filter((s) => s.id !== id);
  saveAutoSaves(next);
  return next;
}

export function loadFavorites(): string[] {
  try {
    if (typeof localStorage === "undefined") return [];
    const raw = localStorage.getItem(FAVORITES_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed.map(String) : [];
  } catch {
    return [];
  }
}

export function toggleFavorite(id: string): string[] {
  const cur = loadFavorites();
  const next = cur.includes(id) ? cur.filter((x) => x !== id) : [...cur, id];
  try {
    if (typeof localStorage !== "undefined") {
      localStorage.setItem(FAVORITES_KEY, JSON.stringify(next));
    }
  } catch {
    // Ignore quota errors
  }
  return next;
}

export function loadPersistedAdultMode(serverDefault = false): boolean {
  try {
    if (typeof localStorage === "undefined") return serverDefault;
    const raw = localStorage.getItem(ADULT_MODE_KEY);
    if (raw === null) return serverDefault;
    return raw === "true";
  } catch {
    return serverDefault;
  }
}

export function savePersistedAdultMode(enabled: boolean): void {
  try {
    if (typeof localStorage !== "undefined") {
      localStorage.setItem(ADULT_MODE_KEY, enabled ? "true" : "false");
    }
  } catch {
    // Ignore quota errors
  }
}

export interface NexScoreBackupEnvelope {
  schema: "nexscore.backup.v1";
  exportedAt: string;
  players: NexScorePlayer[];
  groups: NexScoreGroup[];
  sessions: NexScoreSession[];
  favorites: string[];
  activeSaves: NexScoreActiveSave[];
}

export function buildBackupJson(input: {
  players: NexScorePlayer[];
  groups: NexScoreGroup[];
  sessions: NexScoreSession[];
  favorites?: string[];
  activeSaves?: NexScoreActiveSave[];
}): string {
  const env: NexScoreBackupEnvelope = {
    schema: "nexscore.backup.v1",
    exportedAt: new Date().toISOString(),
    players: input.players,
    groups: input.groups,
    sessions: input.sessions,
    favorites: input.favorites ?? loadFavorites(),
    activeSaves: input.activeSaves ?? loadAutoSaves(),
  };
  return JSON.stringify(env, null, 2);
}

export function parseBackupJson(raw: string): NexScoreBackupEnvelope | null {
  try {
    const parsed = JSON.parse(raw) as Partial<NexScoreBackupEnvelope>;
    if (!parsed || typeof parsed !== "object") return null;
    if (!Array.isArray(parsed.players) || !Array.isArray(parsed.groups) || !Array.isArray(parsed.sessions)) {
      return null;
    }
    return {
      schema: "nexscore.backup.v1",
      exportedAt: typeof parsed.exportedAt === "string" ? parsed.exportedAt : new Date().toISOString(),
      players: parsed.players,
      groups: parsed.groups,
      sessions: parsed.sessions,
      favorites: Array.isArray(parsed.favorites) ? parsed.favorites.map(String) : [],
      activeSaves: Array.isArray(parsed.activeSaves) ? parsed.activeSaves : [],
    };
  } catch {
    return null;
  }
}

export function downloadTextFile(content: string, filename: string, mime = "application/json"): void {
  if (typeof Blob === "undefined" || typeof URL === "undefined" || typeof document === "undefined") return;
  const blob = new Blob([content], { type: mime });
  const href = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = href;
  a.download = filename;
  a.click();
  window.setTimeout(() => URL.revokeObjectURL(href), 1000);
}
