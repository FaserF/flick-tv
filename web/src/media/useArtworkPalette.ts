import { useEffect, useState } from "react";
import { extractPaletteFromImageUrl, type ArtworkPalette } from "@faserf/ui-core";

export const DEFAULT_ARTWORK_PALETTE: ArtworkPalette = {
  dominant: "#fa233b",
  vibrant: "#ff375f",
  muted: "#5e2ca5",
  onDominant: "#f8fafc",
  onVibrant: "#f8fafc",
  background: "#12060a",
  oklch: {
    dominant: { l: 0.61, c: 0.23, h: 18 },
    vibrant: { l: 0.66, c: 0.23, h: 14 },
    muted: { l: 0.28, c: 0.08, h: 300 },
  },
};

/**
 * Extracts an adaptive OKLCH artwork palette for the active track and syncs `--faserf-accent`
 * when dynamic artwork accenting is active.
 */
export function useArtworkPalette(artworkUrl: string | undefined, fallbackHex: string, enabled = true): ArtworkPalette {
  const [palette, setPalette] = useState<ArtworkPalette>(() => ({
    ...DEFAULT_ARTWORK_PALETTE,
    dominant: fallbackHex || DEFAULT_ARTWORK_PALETTE.dominant,
  }));

  useEffect(() => {
    let active = true;
    if (!enabled || !artworkUrl) {
      setPalette({ ...DEFAULT_ARTWORK_PALETTE, dominant: fallbackHex || DEFAULT_ARTWORK_PALETTE.dominant });
      return () => {
        active = false;
      };
    }
    void extractPaletteFromImageUrl(artworkUrl).then((next: ArtworkPalette) => {
      if (active) setPalette(next);
    });
    return () => {
      active = false;
    };
  }, [artworkUrl, fallbackHex, enabled]);

  useEffect(() => {
    if (typeof document === "undefined") return;
    const accent = enabled && artworkUrl ? palette.dominant : fallbackHex || DEFAULT_ARTWORK_PALETTE.dominant;
    document.documentElement.style.setProperty("--faserf-accent", accent);
    document.documentElement.style.setProperty("--faserf-accent-text", accent);
  }, [artworkUrl, enabled, fallbackHex, palette.dominant]);

  return palette;
}
