// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Film } from "lucide-react";
import { ArtworkCard, HorizontalShelf } from "@faserf/addon-ui";
import type { SeerrDiscoverItem, SeerrRequestItem } from "../../media/cinemaApi";
import { CinemaExploreSourcesBar } from "./CinemaPlayerExtrasModals";

export interface CinemaSeerrShelfProps {
  title?: string;
  kind: "trending" | "movies" | "tv";
  items: SeerrDiscoverItem[];
  requests: SeerrRequestItem[];
  onKindChange: (kind: "trending" | "movies" | "tv") => void;
  onRequest: (item: SeerrDiscoverItem) => void;
}

export function CinemaSeerrShelf({ title = "Explore & Requests", kind, items, requests, onKindChange, onRequest }: CinemaSeerrShelfProps) {
  const [activeSource, setActiveSource] = useState("seerr");
  return (
    <HorizontalShelf
      title={title}
      subtitle={requests.length > 0 ? `${requests.length} active requests · ${activeSource.toUpperCase()}` : "Seerr · Trakt · AniList · MAL · Simkl · MDBList"}
      headerAction={
        <div className="flex flex-wrap items-center gap-2">
          <CinemaExploreSourcesBar activeSource={activeSource} onSelectSource={setActiveSource} />
          <div className="flex gap-1">
          {(["trending", "movies", "tv"] as const).map((k) => (
            <button
              key={k}
              type="button"
              onClick={() => onKindChange(k)}
              className={`rounded-full px-3 py-1 text-[11px] font-semibold capitalize ${
                kind === k
                  ? "bg-[var(--faserf-accent)] text-on-accent"
                  : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)]"
              }`}
            >
              {k}
            </button>
          ))}
          </div>
        </div>
      }
    >
      {items.length === 0 ? (
        <div className="w-full rounded-2xl border border-dashed border-[var(--faserf-glass-border)] p-4 text-xs text-[var(--faserf-text-muted)]">
          Connect Jellyseerr / Overseerr to discover and request movies &amp; shows.
        </div>
      ) : (
        items.map((item) => (
          <div key={`${item.media_type}-${item.id}`} className="w-40 shrink-0 space-y-1.5">
            <ArtworkCard
              title={item.title}
              subtitle={item.media_type.toUpperCase()}
              artwork={item.poster_url || item.backdrop_url}
              shape="square"
              badge={item.status && item.status >= 3 ? "Requested" : undefined}
              fallbackIcon={<Film className="h-5 w-5" />}
              onClick={() => onRequest(item)}
            />
            <button
              type="button"
              onClick={() => onRequest(item)}
              className="w-full rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] py-1 text-[11px] font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
            >
              + Request
            </button>
          </div>
        ))
      )}
    </HorizontalShelf>
  );
}
