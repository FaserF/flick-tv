// SPDX-License-Identifier: GPL-3.0-only

const SFX_STORAGE_KEY = "shl.nexscore.sfx.v1";

export interface SfxPrefs {
  master: boolean;
  beep: boolean;
  fanfare: boolean;
  other: boolean;
  haptics: boolean;
}

const DEFAULT_SFX_PREFS: SfxPrefs = {
  master: true,
  beep: true,
  fanfare: true,
  other: true,
  haptics: true,
};

export function loadSfxPrefs(): SfxPrefs {
  try {
    if (typeof localStorage === "undefined") return { ...DEFAULT_SFX_PREFS };
    const raw = localStorage.getItem(SFX_STORAGE_KEY);
    if (!raw) return { ...DEFAULT_SFX_PREFS };
    const parsed = JSON.parse(raw) as Partial<SfxPrefs>;
    return {
      master: parsed.master ?? true,
      beep: parsed.beep ?? true,
      fanfare: parsed.fanfare ?? true,
      other: parsed.other ?? true,
      haptics: parsed.haptics ?? true,
    };
  } catch {
    return { ...DEFAULT_SFX_PREFS };
  }
}

export function saveSfxPrefs(prefs: SfxPrefs): void {
  try {
    if (typeof localStorage !== "undefined") {
      localStorage.setItem(SFX_STORAGE_KEY, JSON.stringify(prefs));
    }
  } catch {
    // Ignore storage quota errors
  }
}

function getAudioContext(): AudioContext | null {
  try {
    if (typeof window === "undefined") return null;
    if (typeof navigator !== "undefined" && "userActivation" in navigator) {
      const ua = navigator.userActivation as { hasBeenActive?: boolean } | undefined;
      if (ua && ua.hasBeenActive === false) return null;
    }
    const Ctor = window.AudioContext || (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!Ctor) return null;
    return new Ctor();
  } catch {
    return null;
  }
}

function playNotes(freqs: number[], stepSec: number, durSec: number, type: OscillatorType, gainVal: number): void {
  const ctx = getAudioContext();
  if (!ctx) return;
  try {
    const now = ctx.currentTime;
    freqs.forEach((f, idx) => {
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = type;
      osc.frequency.setValueAtTime(f, now + idx * stepSec);
      gain.gain.setValueAtTime(gainVal, now + idx * stepSec);
      gain.gain.exponentialRampToValueAtTime(0.001, now + idx * stepSec + durSec);
      osc.connect(gain);
      gain.connect(ctx.destination);
      osc.start(now + idx * stepSec);
      osc.stop(now + idx * stepSec + durSec);
    });
  } catch {
    // Ignore audio context autoplay errors
  }
}

export function playBeep(prefs: SfxPrefs = loadSfxPrefs()): void {
  if (!prefs.master || !prefs.beep) return;
  playNotes([660], 0.04, 0.09, "sine", 0.08);
}

export function playTick(prefs: SfxPrefs = loadSfxPrefs()): void {
  if (!prefs.master || !prefs.other) return;
  playNotes([480], 0.03, 0.05, "triangle", 0.05);
}

export function playFanfare(prefs: SfxPrefs = loadSfxPrefs()): void {
  if (!prefs.master || !prefs.fanfare) return;
  // Retro C-major victory arpeggio (inspired by CUSM LevelUpOverlay)
  playNotes([261.63, 329.63, 392.0, 523.25, 659.25, 783.99, 1046.5], 0.08, 0.32, "triangle", 0.1);
}

export function playAchievementChime(prefs: SfxPrefs = loadSfxPrefs()): void {
  if (!prefs.master || !prefs.fanfare) return;
  playNotes([523.25, 659.25, 783.99], 0.07, 0.24, "sine", 0.08);
}

export function triggerHaptic(pattern: number | number[] = 18, prefs: SfxPrefs = loadSfxPrefs()): void {
  if (!prefs.haptics) return;
  try {
    if (typeof navigator !== "undefined" && typeof navigator.vibrate === "function") {
      navigator.vibrate(pattern);
    }
  } catch {
    // Ignore unsupported vibration API
  }
}

export function prefersReducedMotion(): boolean {
  try {
    return typeof window !== "undefined" && window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches === true;
  } catch {
    return false;
  }
}
