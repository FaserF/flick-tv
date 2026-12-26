// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { Monitor, Tv, X } from "lucide-react";
import { TvRemoteCard } from "../TvRemoteCard";
import { WindowsPcRemoteCard, type WindowsPcRemoteCardProps } from "./WindowsPcRemoteCard";

export type FloatingRemoteMode = "tv" | "pc";

export interface FloatingRemoteDrawerProps {
  open: boolean;
  onClose: () => void;
  initialMode?: FloatingRemoteMode;
  tvEntity: string;
  onChangeTvEntity: (entityId: string) => void;
  onTvCommand: (command: string) => void;
  onTvSendText?: (text: string) => void;
  pcRemoteProps?: WindowsPcRemoteCardProps;
}

/**
 * Translucent floating remote drawer uniting TV D-Pad controls and Windows PC remote
 * actions across web views without interrupting active media playback.
 */
export function FloatingRemoteDrawer({
  open,
  onClose,
  initialMode = "tv",
  tvEntity,
  onChangeTvEntity,
  onTvCommand,
  onTvSendText,
  pcRemoteProps,
}: FloatingRemoteDrawerProps) {
  const [mode, setMode] = useState<FloatingRemoteMode>(initialMode);

  useEffect(() => {
    if (open) setMode(initialMode);
  }, [open, initialMode]);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, onClose]);

  if (!open) return null;

  return (
    <div
      // @allow-inline-overlay — floating remote drawer backdrop overlay
      className="fixed inset-0 z-50 flex items-end justify-end bg-black/45 p-4 backdrop-blur-sm sm:items-center"
      role="dialog"
      aria-modal="true"
      aria-label="Floating Remote"
      onClick={onClose}
    >
      <div
        className="w-full max-w-md space-y-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)]/95 p-5 shadow-2xl backdrop-blur-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between gap-2">
          <div className="inline-flex rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-1">
            <button
              type="button"
              onClick={() => setMode("tv")}
              aria-pressed={mode === "tv"}
              className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1.5 text-xs font-semibold transition ${
                mode === "tv"
                  ? "bg-[var(--faserf-accent)] text-white"
                  : "text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
              }`}
            >
              <Tv className="h-3.5 w-3.5" aria-hidden="true" />
              <span>TV</span>
            </button>
            <button
              type="button"
              onClick={() => setMode("pc")}
              aria-pressed={mode === "pc"}
              className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1.5 text-xs font-semibold transition ${
                mode === "pc"
                  ? "bg-[var(--faserf-accent)] text-white"
                  : "text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
              }`}
            >
              <Monitor className="h-3.5 w-3.5" aria-hidden="true" />
              <span>PC</span>
            </button>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close remote drawer"
            className="grid h-9 w-9 place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] text-[var(--faserf-text-muted)] transition hover:text-[var(--faserf-text)]"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        {mode === "tv" ? (
          <TvRemoteCard
            remoteEntity={tvEntity}
            onChangeEntity={onChangeTvEntity}
            onCommand={onTvCommand}
            onSendText={onTvSendText}
          />
        ) : pcRemoteProps ? (
          <WindowsPcRemoteCard {...pcRemoteProps} />
        ) : (
          <div className="rounded-2xl border border-dashed border-[var(--faserf-glass-border)] p-6 text-center text-xs text-[var(--faserf-text-muted)]">
            No Windows PC companion endpoint configured.
          </div>
        )}
      </div>
    </div>
  );
}
