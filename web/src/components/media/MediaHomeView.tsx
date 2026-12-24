import { useEffect, useState } from "react";
import { Play, Plus, Disc3 } from "lucide-react";
import { fetchMediaHome } from "../../media/mediaHubApi";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { MediaShelf, MediaTrack } from "../../media/mediaTypes";

export function MediaHomeView({ onOpenCollection }: { onOpenCollection: (item: MediaTrack) => void }) {
  const mp = useMediaPlayer();
  const [shelves, setShelves] = useState<MediaShelf[]>([]);
  const [filter, setFilter] = useState<"all" | "tracks" | "albums" | "playlists">("all");
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    void fetchMediaHome()
      .then((res) => setShelves(res.shelves ?? []))
      .catch(() => setShelves([]))
      .finally(() => setLoading(false));
  }, []);

  const speedDial = shelves.flatMap((s) => s.items ?? []).slice(0, 6);

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap gap-2">
        {(["all", "tracks", "albums", "playlists"] as const).map((chip) => (
          <button
            key={chip}
            type="button"
            onClick={() => setFilter(chip)}
            className={`rounded-full px-3 py-1 text-xs font-medium capitalize ${filter === chip ? "bg-emerald-500 text-zinc-950" : "bg-white/10 text-zinc-200 hover:bg-white/20"}`}
          >
            {chip}
          </button>
        ))}
      </div>

      {speedDial.length > 0 && (
        <section>
          <h3 className="mb-2 text-sm font-semibold text-zinc-200">Quick Picks</h3>
          <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
            {speedDial.map((item, idx) => (
              <button
                key={`${item.id}-${idx}`}
                type="button"
                onClick={() => (item.type === "album" || item.type === "playlist" ? onOpenCollection(item) : void mp.playTrack(item, speedDial))}
                className="flex items-center gap-3 overflow-hidden rounded-xl border border-white/10 bg-white/5 pr-3 text-left hover:bg-white/10"
              >
                {item.artwork ? (
                  <img src={item.artwork} alt="" className="h-12 w-12 shrink-0 object-cover" />
                ) : (
                  <div className="flex h-12 w-12 shrink-0 items-center justify-center bg-emerald-500/20 text-emerald-300"><Disc3 className="h-5 w-5" /></div>
                )}
                <div className="min-w-0 flex-1">
                  <div className="truncate text-xs font-semibold text-white">{item.title}</div>
                  <div className="truncate text-[11px] text-zinc-400">{item.artist}</div>
                </div>
              </button>
            ))}
          </div>
        </section>
      )}

      {loading && <div className="py-8 text-center text-xs text-zinc-400">Loading Media Hub shelves...</div>}

      {!loading && shelves.length === 0 && (
        <div className="rounded-2xl border border-white/10 bg-white/5 p-6 text-center text-xs text-zinc-400">
          No home shelves available yet. Connect a provider in the Vault tab or search directly.
        </div>
      )}

      {shelves.map((shelf) => {
        const items = (shelf.items ?? []).filter((it) => {
          if (filter === "all") return true;
          if (filter === "tracks") return !it.type || it.type === "track";
          if (filter === "albums") return it.type === "album";
          return it.type === "playlist";
        });
        if (items.length === 0) return null;
        return (
          <section key={shelf.id} className="space-y-2">
            <h3 className="text-sm font-semibold text-zinc-100">{shelf.title}</h3>
            <div className="flex gap-3 overflow-x-auto pb-2">
              {items.map((item, idx) => (
                <div key={`${item.id}-${idx}`} className="w-40 shrink-0 rounded-2xl border border-white/10 bg-white/5 p-2.5">
                  <button
                    type="button"
                    onClick={() => (item.type === "album" || item.type === "playlist" ? onOpenCollection(item) : void mp.playTrack(item, items))}
                    className="block w-full text-left"
                  >
                    {item.artwork ? (
                      <img src={item.artwork} alt="" className="aspect-square w-full rounded-xl object-cover" />
                    ) : (
                      <div className="flex aspect-square w-full items-center justify-center rounded-xl bg-white/5 text-emerald-300"><Disc3 className="h-8 w-8" /></div>
                    )}
                    <div className="mt-2 truncate text-xs font-semibold text-white">{item.title}</div>
                    <div className="truncate text-[11px] text-zinc-400">{item.artist}</div>
                  </button>
                  <div className="mt-2 flex items-center justify-between">
                    <button type="button" aria-label={`Play ${item.title}`} onClick={() => void mp.playTrack(item, items)} className="rounded-lg bg-emerald-500 p-1 text-zinc-950 hover:bg-emerald-400">
                      <Play className="h-3.5 w-3.5" />
                    </button>
                    <button type="button" aria-label={`Queue ${item.title}`} onClick={() => mp.enqueueTrack(item)} className="rounded-lg bg-white/10 p-1 text-zinc-200 hover:bg-white/20">
                      <Plus className="h-3.5 w-3.5" />
                    </button>
                  </div>
                </div>
              ))}
            </div>
          </section>
        );
      })}
    </div>
  );
}
