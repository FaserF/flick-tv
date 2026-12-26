// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Clapperboard, Compass, Disc3, PlaySquare, Radio, Search, X } from "lucide-react";
import { fetchLiveTvChannels, searchCinemaCatalog } from "../media/cinemaApi";
import { searchMediaCatalog } from "../media/mediaHubApi";
import { searchVideos } from "../media/videoApi";
import type { MediaTrack } from "../media/mediaTypes";
import type { MediaSuiteTab } from "../lib/routeResolver";

export interface PaletteNavCommand {
  id: string;
  title: string;
  group: string;
  onSelect: () => void;
}

interface PaletteResultItem {
  id: string;
  title: string;
  subtitle?: string;
  group: "Cinema" | "Video" | "Music" | "Live TV" | string;
  kind: "cinema" | "video" | "music" | "livetv" | "nav";
  onSelect: () => void;
}

export interface GlobalCommandPaletteProps {
  open: boolean;
  onClose: () => void;
  navCommands: PaletteNavCommand[];
  onGoMedia: (tab: MediaSuiteTab) => void;
  onPlayMusicTrack?: (track: MediaTrack) => void;
}

const GROUP_ICON = {
  cinema: Clapperboard,
  video: PlaySquare,
  music: Disc3,
  livetv: Radio,
  nav: Compass,
} as const;

export function GlobalCommandPalette({
  open,
  onClose,
  navCommands,
  onGoMedia,
  onPlayMusicTrack,
}: GlobalCommandPaletteProps) {
  const [query, setQuery] = useState("");
  const [activeIdx, setActiveIdx] = useState(0);
  const [loading, setLoading] = useState(false);
  const [remoteItems, setRemoteItems] = useState<PaletteResultItem[]>([]);
  const inputRef = useRef<HTMLInputElement | null>(null);

  useEffect(() => {
    if (!open) return;
    setQuery("");
    setActiveIdx(0);
    setRemoteItems([]);
    window.setTimeout(() => inputRef.current?.focus(), 0);
  }, [open]);

  useEffect(() => {
    if (!open) return;
    const trimmed = query.trim();
    if (trimmed.length < 2) {
      setRemoteItems([]);
      setLoading(false);
      return;
    }

    let cancelled = false;
    setLoading(true);
    const timer = window.setTimeout(async () => {
      const lower = trimmed.toLowerCase();
      const [cinemaRes, videoRes, musicRes, tvRes] = await Promise.allSettled([
        searchCinemaCatalog(trimmed, { limit: 4 }),
        searchVideos(trimmed, 4),
        searchMediaCatalog(trimmed, { limit: 4 }),
        fetchLiveTvChannels(60),
      ]);
      if (cancelled) return;

      const out: PaletteResultItem[] = [];
      if (cinemaRes.status === "fulfilled") {
        for (const item of (cinemaRes.value.items ?? []).slice(0, 4)) {
          out.push({
            id: `cinema:${item.id}`,
            title: item.title,
            subtitle: item.series_name || (item.production_year ? String(item.production_year) : item.type),
            group: "Cinema",
            kind: "cinema",
            onSelect: () => onGoMedia("cinema"),
          });
        }
      }
      if (videoRes.status === "fulfilled") {
        for (const item of (videoRes.value.items ?? []).slice(0, 4)) {
          out.push({
            id: `video:${item.video_id}`,
            title: item.title,
            subtitle: item.channel_name,
            group: "Video",
            kind: "video",
            onSelect: () => onGoMedia("video"),
          });
        }
      }
      if (musicRes.status === "fulfilled") {
        for (const track of (musicRes.value.items ?? []).slice(0, 4)) {
          out.push({
            id: `music:${track.id}`,
            title: track.title,
            subtitle: track.artist,
            group: "Music",
            kind: "music",
            onSelect: () => {
              onGoMedia("discover");
              onPlayMusicTrack?.(track);
            },
          });
        }
      }
      if (tvRes.status === "fulfilled") {
        const channels = tvRes.value.channels ?? tvRes.value.items ?? [];
        for (const ch of channels
          .filter((c) => c.name.toLowerCase().includes(lower) || (c.program_title ?? "").toLowerCase().includes(lower))
          .slice(0, 4)) {
          out.push({
            id: `tv:${ch.id}`,
            title: ch.name,
            subtitle: ch.program_title || ch.current_program || "Live TV",
            group: "Live TV",
            kind: "livetv",
            onSelect: () => onGoMedia("live_offline"),
          });
        }
      }

      setRemoteItems(out);
      setLoading(false);
    }, 220);

    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [open, query, onGoMedia, onPlayMusicTrack]);

  const items = useMemo<PaletteResultItem[]>(() => {
    const q = query.trim().toLowerCase();
    const matchedNav: PaletteResultItem[] = navCommands
      .filter((c) => !q || c.title.toLowerCase().includes(q) || c.group.toLowerCase().includes(q))
      .map((c) => ({
        id: c.id,
        title: c.title,
        group: c.group,
        kind: "nav",
        onSelect: c.onSelect,
      }));
    return [...remoteItems, ...matchedNav];
  }, [navCommands, query, remoteItems]);

  useEffect(() => {
    setActiveIdx(0);
  }, [query, remoteItems.length]);

  if (!open || typeof document === "undefined") return null;

  const choose = (item: PaletteResultItem | undefined) => {
    if (!item) return;
    item.onSelect();
    onClose();
  };

  return createPortal(
    <div
      className="fixed inset-0 z-50 flex items-start justify-center bg-black/60 p-4 pt-20 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-label="Global Command Palette"
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div className="w-full max-w-xl overflow-hidden rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] shadow-2xl">
        <div className="flex items-center gap-2 border-b border-[var(--faserf-glass-border)] px-4 py-3">
          <Search className="h-4 w-4 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />
          <input
            ref={inputRef}
            type="search"
            role="combobox"
            aria-expanded="true"
            aria-controls="global-palette-list"
            aria-activedescendant={items[activeIdx]?.id}
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Escape") {
                onClose();
              } else if (e.key === "ArrowDown") {
                e.preventDefault();
                setActiveIdx((i) => Math.min(items.length - 1, i + 1));
              } else if (e.key === "ArrowUp") {
                e.preventDefault();
                setActiveIdx((i) => Math.max(0, i - 1));
              } else if (e.key === "Enter") {
                e.preventDefault();
                choose(items[activeIdx]);
              }
            }}
            placeholder="Search Cinema, Video, Music, Live TV, or navigate…"
            className="w-full bg-transparent text-sm text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)] focus:outline-none"
          />
          <button
            type="button"
            aria-label="Close command palette"
            onClick={onClose}
            className="grid h-7 w-7 shrink-0 place-items-center rounded-full text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)]"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        <div id="global-palette-list" role="listbox" className="max-h-80 overflow-y-auto p-2">
          {loading && (
            <div className="px-3 py-2 text-xs text-[var(--faserf-text-muted)]">Searching across media hubs…</div>
          )}
          {!loading && items.length === 0 && (
            <div className="px-3 py-4 text-center text-xs text-[var(--faserf-text-muted)]">No matching results.</div>
          )}
          {items.map((item, idx) => {
            const Icon = GROUP_ICON[item.kind];
            const selected = idx === activeIdx;
            return (
              <button
                key={item.id}
                id={item.id}
                role="option"
                aria-selected={selected}
                type="button"
                onMouseEnter={() => setActiveIdx(idx)}
                onClick={() => choose(item)}
                className={`flex w-full items-center justify-between gap-3 rounded-2xl px-3 py-2 text-left text-xs transition ${
                  selected
                    ? "bg-[color-mix(in_oklch,var(--faserf-accent)_18%,transparent)] text-[var(--faserf-text)]"
                    : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)]"
                }`}
              >
                <span className="flex min-w-0 items-center gap-2.5">
                  <Icon className="h-3.5 w-3.5 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />
                  <span className="min-w-0">
                    <span className="block truncate font-semibold text-[var(--faserf-text)]">{item.title}</span>
                    {item.subtitle && <span className="block truncate text-[11px] text-[var(--faserf-text-subtle)]">{item.subtitle}</span>}
                  </span>
                </span>
                <span className="shrink-0 rounded-full bg-[var(--faserf-glass-surface-2)] px-2 py-0.5 text-[10px] font-medium">
                  {item.group}
                </span>
              </button>
            );
          })}
        </div>
      </div>
    </div>,
    document.body,
  );
}
