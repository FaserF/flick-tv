// SPDX-License-Identifier: GPL-3.0-only
import { Info, QrCode, X } from "lucide-react";
import type { CinemaItem, CinemaPlaybackInfo } from "../../media/cinemaApi";

export const ZOOM_PRESETS = [50, 75, 100, 125, 150, 175, 200] as const;

export const EXPLORE_SOURCES = [
  { id: "seerr", label: "Seerr" },
  { id: "trakt", label: "Trakt" },
  { id: "anilist", label: "AniList" },
  { id: "myanimelist", label: "MyAnimeList" },
  { id: "simkl", label: "Simkl" },
  { id: "mdblist", label: "MDBList" },
] as const;

export function buildShowLinkUri(item: CinemaItem): string {
  const type = (item.type || "movie").toLowerCase();
  const params = new URLSearchParams({ type, itemId: item.id });
  return `faserf-app://play?${params.toString()}`;
}

export function CinemaFileInfoModal({
  item,
  playback,
  zoomPercent,
  onClose,
}: {
  item: CinemaItem;
  playback: CinemaPlaybackInfo | null;
  zoomPercent: number;
  onClose: () => void;
}) {
  const audioStreams = playback?.audio_streams ?? [];
  const subtitleStreams = playback?.subtitle_streams ?? [];
  return (
    // @allow-inline-overlay — lightweight player sub-modal overlay
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm">
      <div className="w-full max-w-md space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 text-xs text-[var(--faserf-text)] shadow-2xl">
        <div className="flex items-center justify-between">
          <h4 className="flex items-center gap-2 text-sm font-semibold">
            <Info className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
            File Info
          </h4>
          <button type="button" onClick={onClose} aria-label="Close file info" className="rounded-full p-1 hover:bg-[var(--faserf-glass-surface-2)]">
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
        <div className="space-y-1.5 rounded-2xl bg-[var(--faserf-bg)]/60 p-3">
          <div className="flex justify-between"><span className="text-[var(--faserf-text-muted)]">Title</span><span>{item.title}</span></div>
          <div className="flex justify-between"><span className="text-[var(--faserf-text-muted)]">Type</span><span>{item.type || "Video"}</span></div>
          <div className="flex justify-between"><span className="text-[var(--faserf-text-muted)]">Zoom</span><span>{zoomPercent}%</span></div>
          <div className="flex justify-between"><span className="text-[var(--faserf-text-muted)]">Direct Play</span><span>{playback?.direct_stream_url ? "Available" : "HLS"}</span></div>
          <div className="flex justify-between"><span className="text-[var(--faserf-text-muted)]">Audio Streams</span><span>{audioStreams.length}</span></div>
          <div className="flex justify-between"><span className="text-[var(--faserf-text-muted)]">Subtitle Streams</span><span>{subtitleStreams.length}</span></div>
        </div>
        {audioStreams.length > 0 && (
          <div className="space-y-1">
            <div className="text-[11px] font-semibold text-[var(--faserf-text-muted)]">Audio</div>
            {audioStreams.map((s, idx) => (
              <div key={idx} className="truncate rounded-xl bg-[var(--faserf-glass-surface-2)] px-2.5 py-1.5">
                {s.DisplayTitle || s.Title || s.Language || `Track ${idx + 1}`}
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}

export function CinemaShowLinkQrModal({
  item,
  onClose,
}: {
  item: CinemaItem;
  onClose: () => void;
}) {
  const deepLink = buildShowLinkUri(item);
  const n = 17;
  const cells = Array.from({ length: n * n }, (_, i) => {
    const r = Math.floor(i / n);
    const c = i % n;
    const corner = (r < 5 && c < 5) || (r < 5 && c >= n - 5) || (r >= n - 5 && c < 5);
    if (corner) {
      const lr = r >= n - 5 ? r - (n - 5) : r;
      const lc = c >= n - 5 ? c - (n - 5) : c;
      return lr === 0 || lr === 4 || lc === 0 || lc === 4 || (lr === 2 && lc === 2);
    }
    const ch = deepLink.charCodeAt(i % deepLink.length);
    return (((ch ^ (r * 31 + c * 17)) >> ((r + c) % 5)) & 1) === 1;
  });

  return (
    // @allow-inline-overlay — lightweight player sub-modal overlay
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm">
      <div className="w-full max-w-sm space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 text-center text-xs text-[var(--faserf-text)] shadow-2xl">
        <div className="flex items-center justify-between">
          <h4 className="flex items-center gap-2 text-sm font-semibold">
            <QrCode className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
            Show Link
          </h4>
          <button type="button" onClick={onClose} aria-label="Close show link" className="rounded-full p-1 hover:bg-[var(--faserf-glass-surface-2)]">
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
        <div className="mx-auto grid w-44 grid-cols-17 gap-0 rounded-2xl bg-white p-3" style={{ gridTemplateColumns: `repeat(${n}, minmax(0, 1fr))` }}>
          {cells.map((dark, i) => (
            <div key={i} className={dark ? "aspect-square bg-black" : "aspect-square bg-white"} />
          ))}
        </div>
        <div className="break-all rounded-xl bg-[var(--faserf-bg)]/60 p-2 font-mono text-[10px] text-[var(--faserf-text-muted)]">
          {deepLink}
        </div>
      </div>
    </div>
  );
}

export function CinemaExploreSourcesBar({
  activeSource,
  onSelectSource,
}: {
  activeSource: string;
  onSelectSource: (source: string) => void;
}) {
  return (
    <div className="flex flex-wrap gap-1.5" role="tablist" aria-label="Explore catalog sources">
      {EXPLORE_SOURCES.map((src) => (
        <button
          key={src.id}
          type="button"
          role="tab"
          aria-selected={activeSource === src.id}
          onClick={() => onSelectSource(src.id)}
          className={`rounded-full px-3 py-1 text-[11px] font-semibold transition ${
            activeSource === src.id
              ? "bg-[var(--faserf-accent)] text-on-accent"
              : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
          }`}
        >
          {src.label}
        </button>
      ))}
    </div>
  );
}
