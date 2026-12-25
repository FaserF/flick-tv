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
        <Search className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-text-muted" />
        <input
          type="search"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          placeholder="Search tracks, albums, artists, playlists..."
          className="w-full rounded-xl border border-border bg-surface-2/70 py-2 pl-9 pr-3 text-sm text-text placeholder-zinc-500 focus:border-emerald-500 focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
        />
      </div>

      <div className="flex flex-wrap gap-1.5 text-xs">
        {ITEM_TYPES.map((t) => (
          <button
            key={t}
            type="button"
            onClick={() => setItemType(t)}
            className={`rounded-full px-2.5 py-1 capitalize ${itemType === t ? "bg-emerald-500 text-on-accent font-medium" : "bg-surface-2 text-text"}`}
          >
            {t}
          </button>
        ))}
        {sources.length > 0 && (
          <select
            aria-label="Filter provider"
            value={source}
            onChange={(e) => setSource(e.target.value)}
            className="rounded-full border border-border bg-surface px-2.5 py-1 text-xs text-text"
          >
            <option value="all">All providers</option>
            {sources.map((src) => <option key={src} value={src}>{src}</option>)}
          </select>
        )}
      </div>

      {!query.trim() && mp.recentSearches.length > 0 && (
        <div className="space-y-2 rounded-xl border border-border bg-surface-2/70 p-3">
          <div className="flex items-center justify-between text-xs text-text-muted">
            <span className="flex items-center gap-1.5"><Clock className="h-3.5 w-3.5" /> Recent Searches</span>
            <button type="button" onClick={mp.clearRecentSearches} className="flex items-center gap-1 hover:text-text"><X className="h-3 w-3" /> Clear</button>
          </div>
          <div className="flex flex-wrap gap-1.5">
            {mp.recentSearches.map((term) => (
              <button key={term} type="button" onClick={() => setQuery(term)} className="rounded-full bg-surface-2 px-2.5 py-1 text-xs text-text hover:bg-surface-3">
                {term}
              </button>
            ))}
          </div>
        </div>
      )}

      {searching && <div className="py-4 text-xs text-text-muted">Searching...</div>}

      <div className="space-y-1.5">
        {items.map((item, idx) => (
          <div key={`${item.id}-${idx}`} className="flex items-center gap-3 rounded-xl border border-border bg-surface-2/70 px-3 py-2 text-xs hover:bg-surface-2">
            <button
              type="button"
              onClick={() => (item.type === "album" || item.type === "playlist" || item.type === "artist" ? onOpenCollection(item) : void mp.playTrack(item, items))}
              className="flex min-w-0 flex-1 items-center gap-3 text-left"
            >
              {item.artwork && <img src={item.artwork} alt="" className="h-10 w-10 shrink-0 rounded-lg object-cover" />}
              <div className="min-w-0">
                <div className="truncate font-semibold text-text">{item.title}</div>
                <div className="truncate text-text-muted">{item.artist} · {item.provider ?? "catalog"}</div>
              </div>
            </button>
            <button type="button" onClick={() => void mp.playTrack(item, items)} className="rounded-lg bg-emerald-500 p-1.5 text-on-accent" aria-label={`Play ${item.title}`}>
              <Play className="h-3.5 w-3.5" />
            </button>
            <button type="button" onClick={() => mp.enqueueTrack(item)} className="rounded-lg bg-surface-2 p-1.5 text-text" aria-label={`Queue ${item.title}`}>
              <Plus className="h-3.5 w-3.5" />
            </button>
          </div>
        ))}
      </div>
    </div>
  );
}
