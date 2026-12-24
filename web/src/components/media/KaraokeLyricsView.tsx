import { useEffect, useRef } from "react";

export interface KaraokeLine {
  start_ms: number;
  end_ms: number;
  original: string;
  romanization?: string;
  translation?: string;
}

export interface KaraokeLyricsViewProps {
  lines: ReadonlyArray<KaraokeLine>;
  positionMs: number;
  offsetMs?: number;
  showRomanization?: boolean;
  showTranslation?: boolean;
  onSeekMs?: (ms: number) => void;
}

/**
 * Apple Music / Revera Immersive synced lyrics view:
 * large editorial typography, luminous active line, subtle blur/fade on distant lines, and smooth auto-centering.
 */
export function KaraokeLyricsView({
  lines,
  positionMs,
  offsetMs = 0,
  showRomanization = true,
  showTranslation = true,
  onSeekMs,
}: KaraokeLyricsViewProps) {
  const effectivePos = positionMs + offsetMs;
  const activeIdx = lines.findIndex((line) => effectivePos >= line.start_ms && effectivePos < line.end_ms);
  const activeRef = useRef<HTMLButtonElement | null>(null);

  useEffect(() => {
    if (activeIdx < 0) return;
    const el = activeRef.current;
    if (el && typeof el.scrollIntoView === "function") {
      el.scrollIntoView({ block: "center", behavior: "smooth" });
    }
  }, [activeIdx]);

  if (lines.length === 0) {
    return (
      <div className="px-4 py-14 text-center text-sm text-[var(--faserf-text-muted)]">
        No synced lyrics available for this track.
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-4 px-2 py-8">
      {lines.map((line, idx) => {
        const active = idx === activeIdx;
        const distance = activeIdx >= 0 ? Math.abs(idx - activeIdx) : 1;
        const distantClass = active
          ? "scale-[1.02] text-[var(--faserf-text)] opacity-100 blur-0"
          : distance >= 3
            ? "text-[var(--faserf-text-muted)] opacity-35 blur-[0.6px] hover:opacity-80 hover:blur-0"
            : "text-[var(--faserf-text-muted)] opacity-55 hover:opacity-90";

        return (
          <button
            key={`${line.start_ms}-${idx}`}
            ref={active ? activeRef : undefined}
            type="button"
            onClick={() => onSeekMs?.(line.start_ms)}
            className={`origin-left rounded-2xl px-3.5 py-2 text-left transition-all duration-300 ease-out focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--faserf-focus-ring)] ${distantClass}`}
          >
            <div
              className={`font-bold leading-tight tracking-tight ${
                active
                  ? "text-2xl sm:text-3xl [text-shadow:0_0_28px_color-mix(in_oklch,var(--faserf-accent,#fa233b)_35%,transparent)]"
                  : "text-lg sm:text-2xl"
              }`}
            >
              {line.original}
            </div>
            {showRomanization && line.romanization && (
              <div className={`mt-1 text-xs font-medium tracking-wide ${active ? "text-[var(--faserf-accent,#fa233b)]" : "text-[var(--faserf-text-subtle)]"}`}>
                {line.romanization}
              </div>
            )}
            {showTranslation && line.translation && (
              <div className="mt-0.5 text-sm font-medium text-[var(--faserf-text-muted)]">{line.translation}</div>
            )}
          </button>
        );
      })}
    </div>
  );
}
