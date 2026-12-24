import { useEffect, useState } from "react";
import { Radio, Search, Star, Play } from "lucide-react";
import {
  addRadioFavorite,
  deleteRadioFavorite,
  fetchRadioFavorites,
  fetchRadioTop,
  searchRadioStations,
} from "../../media/mediaHubApi";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { RadioStation } from "../../media/mediaTypes";

export function LiveRadioView() {
  const mp = useMediaPlayer();
  const [query, setQuery] = useState("");
  const [stations, setStations] = useState<RadioStation[]>([]);
  const [favorites, setFavorites] = useState<RadioStation[]>([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    void fetchRadioFavorites().then((r) => setFavorites(r.favorites ?? [])).catch(() => undefined);
    void fetchRadioTop(24)
      .then((r) => setStations(r.stations ?? []))
      .catch(() => setStations([]))
      .finally(() => setLoading(false));
  }, []);

  const favIds = new Set(favorites.map((f) => f.stationuuid));

  const runSearch = () => {
    setLoading(true);
    const req = query.trim() ? searchRadioStations(query.trim()) : fetchRadioTop(24);
    void req
      .then((r) => setStations(r.stations ?? []))
      .catch(() => setStations([]))
      .finally(() => setLoading(false));
  };

  const toggleFav = async (st: RadioStation) => {
    const res = favIds.has(st.stationuuid)
      ? await deleteRadioFavorite(st.stationuuid)
      : await addRadioFavorite(st);
    setFavorites(res.favorites ?? []);
  };

  return (
    <div className="space-y-4">
      <div className="flex gap-2">
        <div className="relative flex-1">
          <Search className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-zinc-400" />
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => e.key === "Enter" && runSearch()}
            placeholder="Search HTTPS internet radio stations..."
            className="w-full rounded-xl border border-white/10 bg-white/5 py-2 pl-9 pr-3 text-sm text-white placeholder-zinc-500"
          />
        </div>
        <button type="button" onClick={runSearch} className="rounded-xl bg-emerald-500 px-4 py-2 text-xs font-semibold text-zinc-950">
          Search
        </button>
      </div>

      {favorites.length > 0 && (
        <section className="space-y-2">
          <h3 className="text-xs font-semibold uppercase tracking-wide text-emerald-300">Favorites</h3>
          <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
            {favorites.map((st) => (
              <div key={st.stationuuid} className="flex items-center gap-2 rounded-xl border border-emerald-500/30 bg-emerald-500/10 p-2.5 text-xs">
                <Radio className="h-4 w-4 shrink-0 text-emerald-300" />
                <button type="button" onClick={() => void mp.playRadioStation(st)} className="min-w-0 flex-1 text-left">
                  <div className="truncate font-semibold text-white">{st.name}</div>
                  <div className="truncate text-[11px] text-zinc-300">{st.country || "HTTPS"} · {st.codec || "MP3"}</div>
                </button>
                <button type="button" aria-label={`Unfavorite ${st.name}`} onClick={() => void toggleFav(st)} className="text-amber-400">
                  <Star className="h-4 w-4" fill="currentColor" />
                </button>
              </div>
            ))}
          </div>
        </section>
      )}

      {loading && <div className="text-xs text-zinc-400">Loading radio stations...</div>}
      <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
        {stations.map((st) => {
          const isFav = favIds.has(st.stationuuid);
          return (
            <div key={st.stationuuid} className="flex items-center gap-2 rounded-xl border border-white/10 bg-white/5 p-2.5 text-xs">
              <button type="button" onClick={() => void mp.playRadioStation(st)} className="rounded-lg bg-emerald-500 p-1.5 text-zinc-950" aria-label={`Play ${st.name}`}>
                <Play className="h-3.5 w-3.5" />
              </button>
              <div className="min-w-0 flex-1">
                <div className="truncate font-semibold text-white">{st.name}</div>
                <div className="truncate text-[11px] text-zinc-400">{st.country || "Global"} · {st.bitrate ? `${st.bitrate}k` : "HTTPS"}</div>
              </div>
              <button type="button" aria-label={`Favorite ${st.name}`} onClick={() => void toggleFav(st)} className={isFav ? "text-amber-400" : "text-zinc-500 hover:text-white"}>
                <Star className="h-4 w-4" fill={isFav ? "currentColor" : "none"} />
              </button>
            </div>
          );
        })}
      </div>
    </div>
  );
}
