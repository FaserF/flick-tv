// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { CheckCircle2, Play, Podcast, Trash2 } from "lucide-react";
import { apiFetch, apiJson, apiUrl } from "../../lib/api";
import { useMediaPlayer } from "../../media/MediaPlayerContext";

interface PodcastSub {
  feed_url: string;
  title: string;
  artwork_url?: string;
}

interface PodcastEpisode {
  id: string;
  title: string;
  audio_url: string;
  duration_s?: number;
  artwork_url?: string;
  completed?: boolean;
}

export function PodcastsView() {
  const mp = useMediaPlayer();
  const [subs, setSubs] = useState<PodcastSub[]>([]);
  const [episodes, setEpisodes] = useState<PodcastEpisode[]>([]);
  const [feedUrl, setFeedUrl] = useState("");
  const [activeTitle, setActiveTitle] = useState("");
  const [error, setError] = useState<string | null>(null);

  const loadSubs = async () => {
    try {
      const res = await apiJson<{ subscriptions: PodcastSub[] }>("/api/v1/podcasts/subscriptions");
      setSubs(res.subscriptions ?? []);
    } catch {
      setSubs([]);
    }
  };

  useEffect(() => {
    void loadSubs();
  }, []);

  const loadFeed = async (url: string) => {
    setError(null);
    try {
      const res = await apiJson<{ title: string; episodes: PodcastEpisode[] }>(
        `/api/v1/podcasts/feed?url=${encodeURIComponent(url)}`,
      );
      setActiveTitle(res.title);
      setEpisodes(res.episodes ?? []);
    } catch {
      setError("Failed to load HTTPS RSS/Atom feed.");
    }
  };

  const subscribe = async (e: React.FormEvent) => {
    e.preventDefault();
    const clean = feedUrl.trim();
    if (!clean) return;
    setError(null);
    try {
      const res = await apiJson<{ title: string; episodes: PodcastEpisode[] }>(
        `/api/v1/podcasts/feed?url=${encodeURIComponent(clean)}`,
      );
      await apiJson("/api/v1/podcasts/subscriptions", {
        method: "POST",
        body: JSON.stringify({ feed_url: clean, title: res.title }),
      });
      setActiveTitle(res.title);
      setEpisodes(res.episodes ?? []);
      setFeedUrl("");
      await loadSubs();
    } catch {
      setError("Could not subscribe — ensure URL is a valid public HTTPS RSS/Atom feed.");
    }
  };

  const unsubscribe = async (url: string) => {
    await apiFetch(`/api/v1/podcasts/subscriptions?feed_url=${encodeURIComponent(url)}`, { method: "DELETE" });
    await loadSubs();
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="flex items-center gap-2 text-lg font-bold text-[var(--faserf-text)]">
          <Podcast className="h-5 w-5 text-[var(--faserf-accent)]" /> Podcasts
        </h3>
        <a
          href={apiUrl("/api/v1/podcasts/opml/export")}
          className="rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 py-1.5 text-xs font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
        >
          Export OPML
        </a>
      </div>

      <form onSubmit={(e) => void subscribe(e)} className="flex gap-2">
        <input
          value={feedUrl}
          onChange={(e) => setFeedUrl(e.target.value)}
          placeholder="https://example.org/podcast.xml"
          className="flex-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] px-4 py-2 text-xs text-[var(--faserf-text)]"
        />
        <button type="submit" className="rounded-full bg-[var(--faserf-accent)] px-5 py-2 text-xs font-semibold text-on-accent">
          Subscribe
        </button>
      </form>
      {error && <p className="text-xs text-rose-400">{error}</p>}

      {subs.length > 0 && (
        <div className="flex flex-wrap gap-2">
          {subs.map((sub) => (
            <div key={sub.feed_url} className="inline-flex items-center gap-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 py-1 text-xs">
              <button type="button" onClick={() => void loadFeed(sub.feed_url)} className="font-semibold text-[var(--faserf-text)]">
                {sub.title}
              </button>
              <button type="button" onClick={() => void unsubscribe(sub.feed_url)} aria-label="Unsubscribe" className="text-[var(--faserf-text-muted)] hover:text-rose-400">
                <Trash2 className="h-3 w-3" />
              </button>
            </div>
          ))}
        </div>
      )}

      {episodes.length > 0 && (
        <section className="space-y-2.5">
          <h4 className="text-sm font-semibold text-[var(--faserf-text)]">{activeTitle}</h4>
          {episodes.map((ep) => (
            <div key={ep.id} className="flex items-center justify-between gap-3 rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-3.5">
              <div className="min-w-0 flex-1">
                <div className="flex items-center gap-1.5">
                  <span className="truncate text-sm font-semibold text-[var(--faserf-text)]">{ep.title}</span>
                  {ep.completed && <CheckCircle2 className="h-3.5 w-3.5 shrink-0 text-emerald-400" />}
                </div>
                <div className="text-xs text-[var(--faserf-text-muted)]">{Math.round((ep.duration_s ?? 0) / 60)} min</div>
              </div>
              <button
                type="button"
                onClick={() =>
                  void mp.playTrack({
                    id: `pod:${ep.id}`,
                    title: ep.title,
                    artist: activeTitle || "Podcast",
                    artwork: ep.artwork_url,
                    stream_url: ep.audio_url,
                    duration_s: ep.duration_s,
                    type: "track",
                  })
                }
                className="inline-flex min-h-[34px] items-center gap-1 rounded-full bg-[var(--faserf-accent)] px-3.5 text-xs font-semibold text-on-accent"
              >
                <Play className="h-3.5 w-3.5" fill="currentColor" /> Play
              </button>
            </div>
          ))}
        </section>
      )}
    </div>
  );
}
