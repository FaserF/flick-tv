import { useEffect, useState } from "react";
import { ArrowLeft, Play, Shuffle, Plus, Disc3 } from "lucide-react";
import { fetchCollectionDetail } from "../../media/mediaHubApi";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { MediaTrack } from "../../media/mediaTypes";

export function MediaCollectionView({ item, onBack }: { item: MediaTrack; onBack: () => void }) {
  const mp = useMediaPlayer();
  const [tracks, setTracks] = useState<MediaTrack[]>([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    setLoading(true);
    void fetchCollectionDetail(item)
      .then((res) => setTracks(res.result?.tracks ?? []))
      .catch(() => setTracks([]))
      .finally(() => setLoading(false));
  }, [item]);

  const playShuffle = () => {
    if (tracks.length === 0) return;
    const shuffled = [...tracks].sort(() => Math.random() - 0.5);
    void mp.playTrack(shuffled[0], shuffled);
  };

  return (
    <div className="space-y-4">
      <button type="button" onClick={onBack} className="flex items-center gap-1 text-xs text-zinc-300 hover:text-white">
        <ArrowLeft className="h-4 w-4" /> Back
      </button>
      <div className="flex flex-col gap-4 rounded-2xl border border-white/10 bg-white/5 p-4 sm:flex-row sm:items-end">
        {item.artwork ? (
          <img src={item.artwork} alt="" className="h-32 w-32 rounded-2xl object-cover shadow-lg" />
        ) : (
          <div className="flex h-32 w-32 items-center justify-center rounded-2xl bg-emerald-500/20 text-emerald-300">
            <Disc3 className="h-12 w-12" />
          </div>
        )}
        <div className="space-y-2">
          <div className="text-xs uppercase tracking-wider text-emerald-300">{item.type ?? "Collection"}</div>
          <h2 className="text-2xl font-bold text-white">{item.title}</h2>
          <p className="text-sm text-zinc-300">{item.artist}</p>
          <div className="flex gap-2">
            <button type="button" onClick={() => tracks[0] && void mp.playTrack(tracks[0], tracks)} className="flex items-center gap-1.5 rounded-full bg-emerald-500 px-4 py-1.5 text-xs font-semibold text-zinc-950">
              <Play className="h-3.5 w-3.5" /> Play All
            </button>
            <button type="button" onClick={playShuffle} className="flex items-center gap-1.5 rounded-full bg-white/10 px-4 py-1.5 text-xs font-medium text-white">
              <Shuffle className="h-3.5 w-3.5" /> Shuffle
            </button>
          </div>
        </div>
      </div>

      {loading && <div className="text-xs text-zinc-400">Loading tracks...</div>}
      <div className="space-y-1">
        {tracks.map((track, idx) => (
          <div key={`${track.id}-${idx}`} className="flex items-center gap-3 rounded-xl border border-white/5 bg-white/5 px-3 py-2 text-xs">
            <span className="w-6 text-center text-zinc-500">{idx + 1}</span>
            <button type="button" onClick={() => void mp.playTrack(track, tracks)} className="min-w-0 flex-1 text-left">
              <div className="truncate font-semibold text-white">{track.title}</div>
              <div className="truncate text-zinc-400">{track.artist}</div>
            </button>
            <button type="button" onClick={() => mp.enqueueTrack(track)} className="rounded p-1 hover:bg-white/10" aria-label={`Queue ${track.title}`}>
              <Plus className="h-3.5 w-3.5" />
            </button>
          </div>
        ))}
      </div>
    </div>
  );
}
