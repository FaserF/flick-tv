// SPDX-License-Identifier: GPL-3.0-only
import { createPortal } from "react-dom";
import { Lock, Radio } from "lucide-react";
import type { RoomLiveState } from "../../lib/nexscore/syncEngine";

export function MultiplayerClientOverlay({
  live,
  onLeave,
}: {
  live: RoomLiveState;
  onLeave: () => void;
}) {
  const scores = live.remoteState.scores && typeof live.remoteState.scores === "object"
    ? (live.remoteState.scores as Record<string, number>)
    : null;

  const content = (
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Host locked scoreboard"
      className="fixed inset-0 z-50 flex items-center justify-center bg-bg/90 p-4 backdrop-blur-md"
    >
      <div className="w-full max-w-md space-y-4 rounded-3xl border border-sky-400/40 bg-surface p-6 shadow-2xl">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Lock className="h-5 w-5 text-warn" aria-hidden="true" />
            <h2 className="text-base font-bold text-text">Host Display Active</h2>
          </div>
          <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/15 px-2.5 py-0.5 text-[11px] font-medium text-ok">
            <Radio className="h-3 w-3" aria-hidden="true" />
            Room {live.room.code}
          </span>
        </div>

        <p className="text-xs text-text-muted">
          Your screen is locked to follow <b>{live.room.hostName}</b>&apos;s live game ({live.room.gameId}, v{live.version}).
        </p>

        {scores ? (
          <div className="space-y-1.5 rounded-2xl border border-border bg-bg/60 p-3">
            {Object.entries(scores)
              .sort((a, b) => b[1] - a[1])
              .map(([name, pts]) => (
                <div key={name} className="flex items-center justify-between text-xs">
                  <span className="font-medium text-text">{name}</span>
                  <span className="font-mono font-bold text-accent-text">{pts}</span>
                </div>
              ))}
          </div>
        ) : (
          <div className="rounded-2xl border border-border bg-bg/60 p-4 text-center text-xs text-text-muted">
            Waiting for host score update…
          </div>
        )}

        <button
          type="button"
          onClick={onLeave}
          className="w-full rounded-xl border border-rose-500/35 bg-rose-500/15 py-2 text-xs font-semibold text-err hover:bg-rose-500/25"
        >
          Leave Room
        </button>
      </div>
    </div>
  );

  if (typeof document !== "undefined") {
    return createPortal(content, document.body);
  }
  return content;
}
