import React from "react";
import { createPortal } from "react-dom";
import { Check, Copy, Info, Play, RotateCcw, X } from "lucide-react";
import type { MediaTrack } from "../../media/mediaTypes";

export interface MediaContextMenuProps {
  item: MediaTrack | null;
  onClose: () => void;
  onPlayFromStart: (item: MediaTrack) => void;
  onToggleWatched?: (item: MediaTrack, watched: boolean) => void;
}

/**
 * Right-click / overflow context modal for Web media cards offering
 * Mark Watched/Unwatched, Play from Beginning, File Info, and Deep-Link copy.
 */
export function MediaContextMenuModal({
  item,
  onClose,
  onPlayFromStart,
  onToggleWatched,
}: MediaContextMenuProps) {
  const titleId = React.useId();
  const [copied, setCopied] = React.useState(false);
  const [showInfo, setShowInfo] = React.useState(false);

  React.useEffect(() => {
    if (!item) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [item, onClose]);

  if (!item) return null;

  const deepLink = `faserf-app://media/play?id=${encodeURIComponent(item.id)}`;

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(deepLink);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1800);
    } catch {
      setCopied(false);
    }
  };

  if (typeof document === "undefined") return null;

  return createPortal(
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-[var(--faserf-overlay,rgba(0,0,0,0.6))] p-4 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={onClose}
    >
      <div
        className="w-full max-w-sm space-y-2 rounded-2xl border border-[var(--faserf-border-strong)] bg-[var(--faserf-surface)] p-4 text-sm text-[var(--faserf-text)] shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between gap-2 border-b border-[var(--faserf-border)] pb-2">
          <div className="min-w-0">
            <div id={titleId} className="truncate font-semibold">{item.title}</div>
            <div className="truncate text-xs text-[var(--faserf-text-muted)]">{item.artist || item.provider || ""}</div>
          </div>
          <button type="button" onClick={onClose} className="rounded-lg p-1 text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]" aria-label="Close">
            <X className="h-4 w-4" />
          </button>
        </div>

        <button
          type="button"
          onClick={() => {
            onPlayFromStart(item);
            onClose();
          }}
          className="flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left hover:bg-[var(--faserf-surface-2)]"
        >
          <Play className="h-4 w-4 text-emerald-400" /> Play from Beginning
        </button>

        {onToggleWatched && (
          <>
            <button
              type="button"
              onClick={() => {
                onToggleWatched(item, true);
                onClose();
              }}
              className="flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left hover:bg-[var(--faserf-surface-2)]"
            >
              <Check className="h-4 w-4 text-sky-400" /> Mark as Watched
            </button>
            <button
              type="button"
              onClick={() => {
                onToggleWatched(item, false);
                onClose();
              }}
              className="flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left hover:bg-[var(--faserf-surface-2)]"
            >
              <RotateCcw className="h-4 w-4 text-amber-400" /> Mark as Unwatched
            </button>
          </>
        )}

        <button
          type="button"
          onClick={() => setShowInfo((v) => !v)}
          className="flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left hover:bg-[var(--faserf-surface-2)]"
        >
          <Info className="h-4 w-4 text-[var(--faserf-text-muted)]" /> File Info
        </button>

        {showInfo && (
          <div className="rounded-xl bg-[var(--faserf-surface-2)] p-2.5 text-xs text-[var(--faserf-text-muted)]">
            <div>ID: {item.id}</div>
            <div>Provider: {item.provider || "default"}</div>
            <div>Codec: {item.codec || "Auto"} {item.bitrate_kbps ? `· ${item.bitrate_kbps} kbps` : ""}</div>
            {item.sample_rate_hz && <div>Sample Rate: {Math.round(item.sample_rate_hz / 1000)} kHz</div>}
          </div>
        )}

        <button
          type="button"
          onClick={handleCopy}
          className="flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left hover:bg-[var(--faserf-surface-2)]"
        >
          <Copy className="h-4 w-4 text-[var(--faserf-text-muted)]" /> {copied ? "Deep Link Copied" : "Copy Deep Link"}
        </button>
      </div>
    </div>,
    document.body,
  );
}
