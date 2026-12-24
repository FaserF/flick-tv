import { useEffect, useState } from "react";
import { Disc3, Play } from "lucide-react";
import { ArtworkCard, HorizontalShelf } from "@faserf/addon-ui";
import { fetchMediaHome } from "../../media/mediaHubApi";
import { fetchPersonalizedMixes, type MixesPayload } from "../../media/mediaProApi";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { MediaShelf, MediaTrack } from "../../media/mediaTypes";
import { ListeningStatsModal } from "./ListeningStatsModal";

export function MediaHomeView({ onOpenCollection }: { onOpenCollection: (item: MediaTrack) => void }) {
  const mp = useMediaPlayer();
  const [shelves, setShelves] = useState<MediaShelf[]>([]);
  const [mixes, setMixes] = useState<MixesPayload | null>(null);
  const [statsOpen, setStatsOpen] = useState(false);
  const [filter, setFilter] = useState<"all" | "tracks" | "albums" | "playlists">("all");
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    void fetchMediaHome()
      .then((res) => setShelves(res.shelves ?? []))
      .catch(() => setShelves([]))
      .finally(() => setLoading(false));
    void fetchPersonalizedMixes()
      .then(setMixes)
      .catch(() => setMixes(null));
  }, []);

  const speedDial = shelves.flatMap((s) => s.items ?? []).slice(0, 6);

  const openItem = (item: MediaTrack, list: MediaTrack[]) => {
    if (item.type === "album" || item.type === "playlist") onOpenCollection(item);
    else void mp.playTrack(item, list);
  };

  return (
    <div className="space-y-8">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-2xl font-bold tracking-tight text-[var(--faserf-text)]">{mixes?.greeting ?? "Welcome back"}</h2>
        <button
          type="button"
          onClick={() => setStatsOpen(true)}
          className="min-h-[34px] rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 text-xs font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
        >
          Listening Stats
        </button>
      </div>
      <ListeningStatsModal open={statsOpen} onClose={() => setStatsOpen(false)} />
      <div className="flex flex-wrap gap-2">
        {(["all", "tracks", "albums", "playlists"] as const).map((chip) => (
          <button
            key={chip}
            type="button"
            onClick={() => setFilter(chip)}
            className={`min-h-[36px] rounded-full px-4 text-xs font-semibold capitalize transition ${
              filter === chip
                ? "bg-[var(--faserf-accent,#fa233b)] text-white shadow-[0_6px_20px_color-mix(in_oklch,var(--faserf-accent,#fa233b)_35%,transparent)]"
                : "border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] backdrop-blur-xl hover:text-[var(--faserf-text)]"
            }`}
          >
            {chip}
          </button>
        ))}
      </div>

      {speedDial.length > 0 && (
        <section className="space-y-3">
          <h3 className="text-xl font-bold tracking-tight text-[var(--faserf-text)]">Quick Picks</h3>
          <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2 lg:grid-cols-3">
            {speedDial.map((item, idx) => (
              <button
                key={`${item.id}-${idx}`}
                type="button"
                onClick={() => openItem(item, speedDial)}
                className="group flex min-h-[60px] items-center gap-3 overflow-hidden rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] pr-3 text-left backdrop-blur-xl transition hover:bg-[var(--faserf-glass-surface-2)]"
              >
                {item.artwork ? (
                  <img src={item.artwork} alt="" className="h-[60px] w-[60px] shrink-0 object-cover" />
                ) : (
                  <div className="grid h-[60px] w-[60px] shrink-0 place-items-center bg-[color-mix(in_oklch,var(--faserf-accent,#fa233b)_20%,transparent)] text-[var(--faserf-accent,#fa233b)]">
                    <Disc3 className="h-5 w-5" />
                  </div>
                )}
                <div className="min-w-0 flex-1">
                  <div className="truncate text-sm font-semibold text-[var(--faserf-text)]">{item.title}</div>
                  <div className="truncate text-xs text-[var(--faserf-text-muted)]">{item.artist}</div>
                </div>
                <span className="grid h-9 w-9 shrink-0 place-items-center rounded-full bg-[var(--faserf-accent,#fa233b)] text-white opacity-0 shadow-md transition group-hover:opacity-100">
                  <Play className="h-3.5 w-3.5 translate-x-[1px]" fill="currentColor" />
                </span>
              </button>
            ))}
          </div>
        </section>
      )}

      {loading && (
        <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
          {Array.from({ length: 4 }).map((_, i) => (
            <div key={i} className="space-y-2.5">
              <div className="aspect-square w-full animate-pulse rounded-2xl bg-[var(--faserf-glass-surface-2)]" />
              <div className="h-3.5 w-3/4 animate-pulse rounded bg-[var(--faserf-glass-surface-2)]" />
              <div className="h-3 w-1/2 animate-pulse rounded bg-[var(--faserf-glass-surface-1)]" />
            </div>
          ))}
        </div>
      )}

      {!loading && shelves.length === 0 && (
        <div className="rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-8 text-center backdrop-blur-xl">
          <Disc3 className="mx-auto mb-3 h-10 w-10 text-[var(--faserf-accent,#fa233b)] opacity-80" />
          <p className="text-sm font-semibold text-[var(--faserf-text)]">No media shelves yet</p>
          <p className="mt-1 text-xs text-[var(--faserf-text-muted)]">
            Connect a provider in the Vault tab or search directly to start listening.
          </p>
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
          <HorizontalShelf key={shelf.id} title={shelf.title}>
            {items.map((item, idx) => (
              <ArtworkCard
                key={`${item.id}-${idx}`}
                className="w-40 shrink-0 sm:w-44"
                title={item.title}
                subtitle={item.artist}
                artwork={item.artwork}
                shape={item.type === "artist" ? "circle" : "square"}
                badge={item.type === "radio" ? "LIVE" : undefined}
                onClick={() => openItem(item, items)}
                onPlay={() => void mp.playTrack(item, items)}
              />
            ))}
          </HorizontalShelf>
        );
      })}
    </div>
  );
}
