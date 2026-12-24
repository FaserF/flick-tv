import { useEffect, useState } from "react";
import { Search, Play, Plus, Clock, X } from "lucide-react";
import { searchMediaCatalog } from "../../media/mediaHubApi";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { MediaTrack } from "../../media/mediaTypes";

const ITEM_TYPES = ["all", "track", "album", "artist", "playlist"] as const;

export function MediaSearchView({ onOpenCollection }: { onOpenCollection: (item: MediaTrack) => void }) {
  const mp = useMediaPlayer();
  const [query, setQuery] = useState("");
  const [itemType, setItemType] = useState<string>("all");
  const [source, setSource] = useState<string>("all");
  const [sources, setSources] = useState<string[]>([]);
  const [items, setItems] = useState<MediaTrack[]>([]);
  const [searching, setSearching] = useState(false);

  useEffect(() => {
    const trimmed = query.trim();
    if (!trimmed) {
      setItems([]);
      return;
    }
    const timer = window.setTimeout(() => {
      setSearching(true);
      void searchMediaCatalog(trimmed, { itemType, source })
        .then((res) => {
          setItems(res.items ?? []);
          setSources(res.sources ?? []);
          mp.recordSearch(trimmed);
        })
        .catch(() => setItems([]))
        .finally(() => setSearching(false));
    }, 320);
    return () => window.clearTimeout(timer);
  }, [query, itemType, source]);

  return (
    <div className="space-y-4">
      <div className="relative">
        <Search className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-zinc-400" />
        <input
          type="search"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          placeholder="Search tracks, albums, artists, playlists..."
          className="w-full rounded-xl border border-white/10 bg-white/5 py-2 pl-9 pr-3 text-sm text-white placeholder-zinc-500 focus:border-emerald-500 focus:outline-none"
        />
      </div>

      <div className="flex flex-wrap gap-1.5 text-xs">
        {ITEM_TYPES.map((t) => (
          <button
            key={t}
            type="button"
            onClick={() => setItemType(t)}
            className={`rounded-full px-2.5 py-1 capitalize ${itemType === t ? "bg-emerald-500 text-zinc-950 font-medium" : "bg-white/10 text-zinc-200"}`}
          >
            {t}
          </button>
        ))}
        {sources.length > 0 && (
          <select
            aria-label="Filter provider"
            value={source}
            onChange={(e) => setSource(e.target.value)}
            className="rounded-full border border-white/10 bg-zinc-900 px-2.5 py-1 text-xs text-zinc-200"
          >
            <option value="all">All providers</option>
            {sources.map((src) => <option key={src} value={src}>{src}</option>)}
          </select>
        )}
      </div>

      {!query.trim() && mp.recentSearches.length > 0 && (
        <div className="space-y-2 rounded-xl border border-white/10 bg-white/5 p-3">
          <div className="flex items-center justify-between text-xs text-zinc-400">
            <span className="flex items-center gap-1.5"><Clock className="h-3.5 w-3.5" /> Recent Searches</span>
            <button type="button" onClick={mp.clearRecentSearches} className="flex items-center gap-1 hover:text-white"><X className="h-3 w-3" /> Clear</button>
          </div>
          <div className="flex flex-wrap gap-1.5">
            {mp.recentSearches.map((term) => (
              <button key={term} type="button" onClick={() => setQuery(term)} className="rounded-full bg-white/10 px-2.5 py-1 text-xs text-zinc-200 hover:bg-white/20">
                {term}
              </button>
            ))}
          </div>
        </div>
      )}

      {searching && <div className="py-4 text-xs text-zinc-400">Searching...</div>}

      <div className="space-y-1.5">
        {items.map((item, idx) => (
          <div key={`${item.id}-${idx}`} className="flex items-center gap-3 rounded-xl border border-white/5 bg-white/5 px-3 py-2 text-xs hover:bg-white/10">
            <button
              type="button"
              onClick={() => (item.type === "album" || item.type === "playlist" || item.type === "artist" ? onOpenCollection(item) : void mp.playTrack(item, items))}
              className="flex min-w-0 flex-1 items-center gap-3 text-left"
            >
              {item.artwork && <img src={item.artwork} alt="" className="h-10 w-10 shrink-0 rounded-lg object-cover" />}
              <div className="min-w-0">
                <div className="truncate font-semibold text-white">{item.title}</div>
                <div className="truncate text-zinc-400">{item.artist} · {item.provider ?? "catalog"}</div>
              </div>
            </button>
            <button type="button" onClick={() => void mp.playTrack(item, items)} className="rounded-lg bg-emerald-500 p-1.5 text-zinc-950" aria-label={`Play ${item.title}`}>
              <Play className="h-3.5 w-3.5" />
            </button>
            <button type="button" onClick={() => mp.enqueueTrack(item)} className="rounded-lg bg-white/10 p-1.5 text-zinc-200" aria-label={`Queue ${item.title}`}>
              <Plus className="h-3.5 w-3.5" />
            </button>
          </div>
        ))}
      </div>
    </div>
  );
}
