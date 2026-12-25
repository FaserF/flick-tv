// SPDX-License-Identifier: GPL-3.0-only
import { useEffect } from "react";
import { syncMediaSessionMetadata } from "@faserf/pwa-core";
import type { MediaTrack } from "./mediaTypes";

export function readMediaStorage<T>(key: string, fallback: T): T {
  try {
    const raw = window.localStorage.getItem(key);
    return raw ? (JSON.parse(raw) as T) : fallback;
  } catch {
    return fallback;
  }
}

export function writeMediaStorage(key: string, value: unknown): void {
  try {
    window.localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // Ignore storage quota errors in private browsing or restricted contexts.
  }
}

export function useMediaSessionSync(opts: {
  track: MediaTrack | null;
  isPlaying: boolean;
  onTogglePlayPause: () => void;
  onNext: () => void;
  onPrev: () => void;
  onSeekBackward: () => void;
  onSeekForward: () => void;
}): void {
  const { track, isPlaying, onTogglePlayPause, onNext, onPrev, onSeekBackward, onSeekForward } = opts;
  useEffect(() => {
    if (!track) return undefined;
    return syncMediaSessionMetadata(
      {
        title: track.title,
        artist: track.artist,
        album: track.album ?? "Media Hub",
        artworkUrl: track.artwork,
        playbackState: isPlaying ? "playing" : "paused",
      },
      {
        play: onTogglePlayPause,
        pause: onTogglePlayPause,
        nexttrack: onNext,
        previoustrack: onPrev,
        seekbackward: onSeekBackward,
        seekforward: onSeekForward,
      },
    );
  }, [track, isPlaying, onTogglePlayPause, onNext, onPrev, onSeekBackward, onSeekForward]);
}

export function useMediaKeyboardShortcuts(opts: {
  positionSec: number;
  onTogglePlayPause: () => void;
  onSeekTo: (sec: number) => void;
  onNext: () => void;
  onPrev: () => void;
  onToggleMute: () => void;
  onToggleImmersive: () => void;
  onToggleShortcuts: () => void;
}): void {
  const { positionSec, onTogglePlayPause, onSeekTo, onNext, onPrev, onToggleMute, onToggleImmersive, onToggleShortcuts } = opts;
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement | null)?.tagName?.toLowerCase();
      if (tag === "input" || tag === "textarea" || tag === "select") return;
      if (e.key === " ") {
        e.preventDefault();
        onTogglePlayPause();
      } else if (e.key === "j" || e.key === "J") {
        onSeekTo(positionSec - 10);
      } else if (e.key === "l" || e.key === "L") {
        onSeekTo(positionSec + 10);
      } else if (e.key === "n" || e.key === "N") {
        onNext();
      } else if (e.key === "p" || e.key === "P") {
        onPrev();
      } else if (e.key === "m" || e.key === "M") {
        onToggleMute();
      } else if (e.key === "f" || e.key === "F") {
        onToggleImmersive();
      } else if (e.key === "?") {
        onToggleShortcuts();
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [positionSec, onTogglePlayPause, onSeekTo, onNext, onPrev, onToggleMute, onToggleImmersive, onToggleShortcuts]);
}
