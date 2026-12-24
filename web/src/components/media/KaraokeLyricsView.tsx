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

export function KaraokeLyricsView({
  lines,
  positionMs,
  offsetMs = 0,
  showRomanization = true,
  showTranslation = true,
  onSeekMs,
}: KaraokeLyricsViewProps) {
  const effectivePos = positionMs + offsetMs;

  if (lines.length === 0) {
    return (
      <div className="px-3 py-8 text-center text-sm text-text-muted">
        No synced lyrics available for this track.
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-3 px-2 py-4">
      {lines.map((line, idx) => {
        const active = effectivePos >= line.start_ms && effectivePos < line.end_ms;
        return (
          <button
            key={`${line.start_ms}-${idx}`}
            type="button"
            onClick={() => onSeekMs?.(line.start_ms)}
            className={`rounded-xl px-3 py-1.5 text-left transition-all duration-300 ${
              active
                ? "scale-[1.01] bg-surface-2 text-text opacity-100"
                : "text-text-muted opacity-60 hover:bg-surface-2/70 hover:opacity-90"
            }`}
          >
            <div className="text-base font-bold leading-snug sm:text-xl">{line.original}</div>
            {showRomanization && line.romanization && (
              <div className="mt-0.5 text-xs font-medium tracking-wide text-ok">
                {line.romanization}
              </div>
            )}
            {showTranslation && line.translation && (
              <div className="mt-0.5 text-xs text-text-muted">{line.translation}</div>
            )}
          </button>
        );
      })}
    </div>
  );
}
