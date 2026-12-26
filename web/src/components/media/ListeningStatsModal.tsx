import { useEffect, useId, useState } from "react";
import { createPortal } from "react-dom";
import { BarChart3, Clock, X } from "lucide-react";
import { fetchListeningStats, type ListeningStatsSummary, type StatsRangeKey } from "../../media/mediaProApi";

const RANGES: Array<{ key: StatsRangeKey; label: string }> = [
  { key: "today", label: "Today" },
  { key: "7d", label: "7 days" },
  { key: "30d", label: "30 days" },
  { key: "year", label: "Year" },
  { key: "all_time", label: "All time" },
];

function formatDuration(totalSec: number): string {
  const mins = Math.floor(totalSec / 60);
  const hrs = Math.floor(mins / 60);
  if (hrs > 0) return `${hrs}h ${mins % 60}m`;
  return `${mins}m`;
}

export function ListeningStatsModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const titleId = useId();
  const [range, setRange] = useState<StatsRangeKey>("30d");
  const [stats, setStats] = useState<ListeningStatsSummary | null>(null);

  useEffect(() => {
    if (!open) return;
    void fetchListeningStats(range)
      .then(setStats)
      .catch(() => setStats(null));
  }, [open, range]);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, onClose]);

  if (!open || typeof document === "undefined") return null;

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={onClose}
      className="fixed inset-0 z-50 flex items-center justify-center bg-[var(--faserf-overlay,rgba(0,0,0,0.6))] p-4 backdrop-blur-sm"
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-2xl rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] p-6 text-[var(--faserf-text)] shadow-2xl backdrop-blur-2xl"
      >
        <div className="mb-4 flex items-center justify-between">
          <div className="flex items-center gap-2">
            <BarChart3 className="h-5 w-5 text-[var(--faserf-accent)]" />
            <h2 id={titleId} className="text-lg font-bold">Listening Stats</h2>
          </div>
          <button type="button" onClick={onClose} className="rounded-full p-2 hover:bg-[var(--faserf-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]" aria-label="Close stats">
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="mb-5 flex flex-wrap gap-2">
          {RANGES.map((r) => (
            <button
              key={r.key}
              type="button"
              onClick={() => setRange(r.key)}
              className={`rounded-full px-3.5 py-1.5 text-xs font-semibold transition ${
                range === r.key
                  ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                  : "border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)]"
              }`}
            >
              {r.label}
            </button>
          ))}
        </div>

        <div className="mb-5 grid grid-cols-2 gap-3">
          <div className="rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface-2)] p-4">
            <div className="text-xs text-[var(--faserf-text-muted)]">Total plays</div>
            <div className="mt-1 text-2xl font-bold">{stats?.play_count ?? 0}</div>
          </div>
          <div className="rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface-2)] p-4">
            <div className="flex items-center gap-1 text-xs text-[var(--faserf-text-muted)]">
              <Clock className="h-3.5 w-3.5" /> Listening time
            </div>
            <div className="mt-1 text-2xl font-bold">{formatDuration(stats?.total_seconds ?? 0)}</div>
          </div>
        </div>

        <div className="grid gap-4 sm:grid-cols-2">
          <div>
            <h3 className="mb-2 text-xs font-bold uppercase tracking-wider text-[var(--faserf-text-muted)]">Top Tracks</h3>
            <ul className="space-y-1.5">
              {(stats?.top_tracks ?? []).slice(0, 6).map((t) => (
                <li key={t.id} className="flex items-center justify-between rounded-xl bg-[var(--faserf-surface-2)] px-3 py-2 text-xs">
                  <span className="truncate font-medium">{t.title}</span>
                  <span className="ml-2 shrink-0 text-[var(--faserf-text-muted)]">{t.plays}×</span>
                </li>
              ))}
              {(!stats || stats.top_tracks.length === 0) && (
                <li className="text-xs text-[var(--faserf-text-muted)]">No plays recorded yet.</li>
              )}
            </ul>
          </div>
          <div>
            <h3 className="mb-2 text-xs font-bold uppercase tracking-wider text-[var(--faserf-text-muted)]">Top Artists</h3>
            <ul className="space-y-1.5">
              {(stats?.top_artists ?? []).slice(0, 6).map((a) => (
                <li key={a.artist} className="flex items-center justify-between rounded-xl bg-[var(--faserf-surface-2)] px-3 py-2 text-xs">
                  <span className="truncate font-medium">{a.artist}</span>
                  <span className="ml-2 shrink-0 text-[var(--faserf-text-muted)]">{a.plays}×</span>
                </li>
              ))}
            </ul>
          </div>
        </div>
      </div>
    </div>,
    document.body,
  );
}
