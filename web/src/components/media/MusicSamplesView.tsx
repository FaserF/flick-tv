// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { Disc3, Heart, Play, Plus } from "lucide-react";
import { apiJson } from "../../lib/api";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { MediaTrack } from "../../media/mediaTypes";

interface SampleTrack extends MediaTrack {
  sample_start_s?: number;
  sample_duration_s?: number;
}

export function MusicSamplesView() {
  const mp = useMediaPlayer();
  const [samples, setSamples] = useState<SampleTrack[]>([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    void apiJson<{ samples: SampleTrack[] }>("/api/v1/music/samples?limit=20")
      .then((res) => setSamples(res.samples ?? []))
      .catch(() => setSamples([]))
      .finally(() => setLoading(false));
  }, []);

  if (loading) {
    return <div className="py-12 text-center text-xs text-[var(--faserf-text-muted)]">Loading music samples…</div>;
  }

  if (samples.length === 0) {
    return (
      <div className="rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-8 text-center">
        <Disc3 className="mx-auto mb-3 h-10 w-10 text-[var(--faserf-accent)] opacity-80" />
        <p className="text-sm font-semibold text-[var(--faserf-text)]">No samples available</p>
        <p className="mt-1 text-xs text-[var(--faserf-text-muted)]">Play or like tracks to populate your personalized Samples feed.</p>
      </div>
    );
  }

  return (
    <div className="snap-y snap-mandatory space-y-4 overflow-y-auto pb-8">
      {samples.map((track) => {
        const liked = mp.likedIds.has(track.id);
        return (
          <article
            key={track.id}
            className="flex min-h-[340px] snap-center flex-col justify-between gap-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-6 backdrop-blur-xl sm:flex-row sm:items-center"
          >
            <div className="flex items-center gap-4">
              {track.artwork ? (
                <img src={track.artwork} alt="" className="h-32 w-32 rounded-2xl object-cover shadow-lg sm:h-40 sm:w-40" />
              ) : (
                <div className="grid h-32 w-32 place-items-center rounded-2xl bg-[color-mix(in_oklch,var(--faserf-accent)_22%,transparent)] text-[var(--faserf-accent)] sm:h-40 sm:w-40">
                  <Disc3 className="h-12 w-12" />
                </div>
              )}
              <div className="min-w-0 space-y-1">
                <span className="inline-block rounded-full bg-[var(--faserf-accent)]/20 px-2.5 py-0.5 text-[10px] font-bold uppercase text-[var(--faserf-accent)]">
                  {track.sample_duration_s ?? 25}s Preview
                </span>
                <h3 className="truncate text-lg font-bold text-[var(--faserf-text)]">{track.title}</h3>
                <p className="truncate text-sm text-[var(--faserf-text-muted)]">{track.artist}</p>
              </div>
            </div>
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                onClick={() => void mp.playTrack(track, samples)}
                className="inline-flex min-h-[40px] items-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-5 text-xs font-semibold text-on-accent hover:brightness-110"
              >
                <Play className="h-4 w-4" fill="currentColor" /> Play Full Song
              </button>
              <button
                type="button"
                onClick={() => mp.enqueueTrack(track)}
                className="inline-flex min-h-[40px] items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 text-xs font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
              >
                <Plus className="h-4 w-4" /> Queue
              </button>
              <button
                type="button"
                onClick={() => void mp.toggleLike(track)}
                aria-label={liked ? "Unlike" : "Like"}
                className={`grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-glass-border)] ${liked ? "text-rose-400" : "text-[var(--faserf-text-muted)]"}`}
              >
                <Heart className="h-4 w-4" fill={liked ? "currentColor" : "none"} />
              </button>
            </div>
          </article>
        );
      })}
    </div>
  );
}
