import { useEffect, useState } from "react";
import { extractPaletteFromImageUrl, extractPaletteFromPixels, type ArtworkPalette } from "@faserf/ui-core";

export const DEFAULT_ARTWORK_PALETTE: ArtworkPalette = extractPaletteFromPixels(new Uint8ClampedArray(0));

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
