// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { Disc3 } from "lucide-react";
import { apiJson } from "../../lib/api";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { MediaTrack } from "../../media/mediaTypes";

interface RelatedResponse {
  similar_tracks: MediaTrack[];
  albums: Array<{ title: string; artist: string }>;
  credits?: {
    title?: string;
    primary_artist?: string;
    album?: string;
    contributors?: string[];
  };
}

export function RelatedCreditsTab({ track }: { track: MediaTrack }) {
  const mp = useMediaPlayer();
  const [data, setData] = useState<RelatedResponse | null>(null);

  useEffect(() => {
    const qs = new URLSearchParams({
      title: track.title,
      artist: track.artist,
      album: track.album ?? "",
      track_id: track.id,
    });
    void apiJson<RelatedResponse>(`/api/v1/music/related?${qs.toString()}`)
      .then(setData)
      .catch(() => setData(null));
  }, [track.id, track.title, track.artist, track.album]);

  if (!data) {
    return <div className="py-8 text-center text-xs text-[var(--faserf-text-muted)]">Loading related tracks & credits…</div>;
  }

  return (
    <div className="space-y-4 text-xs">
      {data.credits && (
        <div className="rounded-2xl bg-[var(--faserf-glass-surface-2)] p-3.5 space-y-1">
          <div className="font-semibold text-[var(--faserf-accent)]">Song Credits</div>
          <div className="text-[var(--faserf-text)]">Artist: {data.credits.primary_artist || track.artist}</div>
          {data.credits.album && <div className="text-[var(--faserf-text-muted)]">Album: {data.credits.album}</div>}
          {data.credits.contributors && data.credits.contributors.length > 0 && (
            <div className="text-[var(--faserf-text-muted)]">Contributors: {data.credits.contributors.join(", ")}</div>
          )}
        </div>
      )}

      {data.similar_tracks.length > 0 ? (
        <div className="space-y-1.5">
          <div className="font-semibold text-[var(--faserf-text)]">Similar Tracks</div>
          {data.similar_tracks.map((tr) => (
            <button
              key={tr.id}
              type="button"
              onClick={() => void mp.playTrack(tr, data.similar_tracks)}
              className="flex w-full items-center gap-2.5 rounded-xl bg-[var(--faserf-glass-surface-2)] px-3 py-2 text-left hover:bg-[var(--faserf-glass-surface-3)]"
            >
              <Disc3 className="h-4 w-4 shrink-0 text-[var(--faserf-accent)]" />
              <div className="min-w-0 flex-1">
                <div className="truncate font-semibold text-[var(--faserf-text)]">{tr.title}</div>
                <div className="truncate text-[var(--faserf-text-muted)]">{tr.artist}</div>
              </div>
            </button>
          ))}
        </div>
      ) : (
        <div className="text-[var(--faserf-text-muted)]">No similar tracks found yet.</div>
      )}
    </div>
  );
}
