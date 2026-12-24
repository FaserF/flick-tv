import React from "react";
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
  const [copied, setCopied] = React.useState(false);
  const [showInfo, setShowInfo] = React.useState(false);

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

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-label={item.title}
      onClick={onClose}
    >
      <div
        className="w-full max-w-sm space-y-2 rounded-2xl border border-white/15 bg-zinc-900 p-4 text-sm text-white shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between gap-2 border-b border-white/10 pb-2">
          <div className="min-w-0">
            <div className="truncate font-semibold">{item.title}</div>
            <div className="truncate text-xs text-zinc-400">{item.artist || item.provider || ""}</div>
          </div>
          <button type="button" onClick={onClose} className="rounded-lg p-1 text-zinc-400 hover:bg-white/10" aria-label="Close">
            <X className="h-4 w-4" />
          </button>
        </div>

        <button
          type="button"
          onClick={() => {
            onPlayFromStart(item);
            onClose();
          }}
          className="flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left hover:bg-white/10"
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
              className="flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left hover:bg-white/10"
            >
              <Check className="h-4 w-4 text-sky-400" /> Mark as Watched
            </button>
            <button
              type="button"
              onClick={() => {
                onToggleWatched(item, false);
                onClose();
              }}
              className="flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left hover:bg-white/10"
            >
              <RotateCcw className="h-4 w-4 text-amber-400" /> Mark as Unwatched
            </button>
          </>
        )}

        <button
          type="button"
          onClick={() => setShowInfo((v) => !v)}
          className="flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left hover:bg-white/10"
        >
          <Info className="h-4 w-4 text-zinc-300" /> File Info
        </button>

        {showInfo && (
          <div className="rounded-xl bg-black/40 p-2.5 text-xs text-zinc-300">
            <div>ID: {item.id}</div>
            <div>Provider: {item.provider || "default"}</div>
            <div>Codec: {item.codec || "Auto"} {item.bitrate_kbps ? `· ${item.bitrate_kbps} kbps` : ""}</div>
            {item.sample_rate_hz && <div>Sample Rate: {Math.round(item.sample_rate_hz / 1000)} kHz</div>}
          </div>
        )}

        <button
          type="button"
          onClick={handleCopy}
          className="flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left hover:bg-white/10"
        >
          <Copy className="h-4 w-4 text-zinc-300" /> {copied ? "Deep Link Copied" : "Copy Deep Link"}
        </button>
      </div>
    </div>
  );
}
