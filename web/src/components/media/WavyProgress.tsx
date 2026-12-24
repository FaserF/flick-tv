export interface WavyProgressProps {
  progress: number;
  playing?: boolean;
  onSeek?: (ratio: number) => void;
}

/** Material 3 Expressive wavy progress indicator (respects prefers-reduced-motion). */
export function WavyProgress({ progress, playing = false, onSeek }: WavyProgressProps) {
  const clamped = Math.max(0, Math.min(1, Number.isFinite(progress) ? progress : 0));
  const pct = clamped * 100;

  return (
    <div
      role="progressbar"
      aria-valuemin={0}
      aria-valuemax={100}
      aria-valuenow={Math.round(pct)}
      onClick={(e) => {
        if (!onSeek) return;
        const rect = e.currentTarget.getBoundingClientRect();
        if (rect.width <= 0) return;
        onSeek(Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width)));
      }}
      className="relative flex h-5 w-full cursor-pointer items-center select-none"
    >
      <div className="h-1 w-full overflow-hidden rounded-full bg-white/15">
        <div
          className={`h-full rounded-full bg-[var(--faserf-accent,#fa233b)] transition-[width] duration-150 ${
            playing ? "motion-safe:animate-pulse" : ""
          }`}
          style={{ width: `${pct}%` }}
        />
      </div>
      <div
        className="pointer-events-none absolute h-3 w-3 -translate-x-1/2 rounded-full bg-white shadow-md ring-2 ring-[var(--faserf-accent,#fa233b)]"
        style={{ left: `${pct}%` }}
      />
    </div>
  );
}
