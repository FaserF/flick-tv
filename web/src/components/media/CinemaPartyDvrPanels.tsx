// SPDX-License-Identifier: GPL-3.0-only
import { LogOut, Plus, Radio, Trash2, Users } from "lucide-react";
import type { DvrTimer, WatchPartyRoom } from "../../media/cinemaApi";

export interface CinemaPartyDvrPanelsProps {
  watchParties: WatchPartyRoom[];
  activeParty: WatchPartyRoom | null;
  joinCode: string;
  dvrTimers: DvrTimer[];
  onJoinCodeChange: (code: string) => void;
  onCreateParty: () => void;
  onJoinParty: (code: string) => void;
  onLeaveParty: () => void;
  onDeleteTimer: (timerId: string) => void;
}

export function CinemaPartyDvrPanels({
  watchParties,
  activeParty,
  joinCode,
  dvrTimers,
  onJoinCodeChange,
  onCreateParty,
  onJoinParty,
  onLeaveParty,
  onDeleteTimer,
}: CinemaPartyDvrPanelsProps) {
  return (
    <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
      <section className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
        <div className="flex items-center justify-between gap-2">
          <h3 className="flex items-center gap-2 text-sm font-semibold text-[var(--faserf-text)]">
            <Users className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
            Watch Party v2 (Room Code)
          </h3>
          <button
            type="button"
            onClick={onCreateParty}
            className="inline-flex items-center gap-1 rounded-full bg-[var(--faserf-accent)] px-3.5 py-1.5 text-xs font-semibold text-white hover:brightness-110"
          >
            <Plus className="h-3.5 w-3.5" aria-hidden="true" /> Create Room
          </button>
        </div>

        {activeParty && (
          <div className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border border-[var(--faserf-accent)]/35 bg-[color-mix(in_oklch,var(--faserf-accent)_12%,transparent)] px-3.5 py-2.5 text-xs">
            <div>
              <div className="font-mono text-sm font-bold text-[var(--faserf-text)]">{activeParty.code}</div>
              <div className="text-[11px] text-[var(--faserf-text-muted)]">
                {activeParty.title || "Cinema Session"} · {activeParty.peer_count}/{activeParty.max_peers} peers
              </div>
            </div>
            <button
              type="button"
              onClick={onLeaveParty}
              className="inline-flex items-center gap-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 py-1 text-[var(--faserf-text)]"
            >
              <LogOut className="h-3.5 w-3.5" aria-hidden="true" /> Leave
            </button>
          </div>
        )}

        <div className="flex gap-2">
          <input
            value={joinCode}
            onChange={(e) => onJoinCodeChange(e.target.value.toUpperCase())}
            maxLength={6}
            placeholder="6-char room code…"
            aria-label="Watch party room code"
            className="flex-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)]/60 px-4 py-2 font-mono text-xs uppercase text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)]"
          />
          <button
            type="button"
            onClick={() => onJoinParty(joinCode)}
            className="rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 py-2 text-xs font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
          >
            Join
          </button>
        </div>

        {watchParties.length > 0 && (
          <ul className="space-y-1.5">
            {watchParties.map((room) => (
              <li
                key={room.code}
                className="flex items-center justify-between rounded-2xl bg-[var(--faserf-glass-surface-2)] px-3 py-2 text-xs"
              >
                <span className="truncate text-[var(--faserf-text)]">
                  <span className="font-mono font-bold text-[var(--faserf-accent)]">{room.code}</span> ·{" "}
                  {room.title || "Cinema Room"} ({room.peer_count}/{room.max_peers})
                </span>
                <button
                  type="button"
                  onClick={() => onJoinParty(room.code)}
                  className="font-semibold text-[var(--faserf-accent)]"
                >
                  Join
                </button>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
        <h3 className="flex items-center gap-2 text-sm font-semibold text-[var(--faserf-text)]">
          <Radio className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
          DVR Recording Timers ({dvrTimers.length})
        </h3>
        {dvrTimers.length === 0 ? (
          <p className="rounded-2xl border border-dashed border-[var(--faserf-glass-border)] p-4 text-xs text-[var(--faserf-text-muted)]">
            No active DVR timers. Schedule recordings directly from the Live TV 2D EPG.
          </p>
        ) : (
          <ul className="space-y-2">
            {dvrTimers.map((tm) => {
              const tid = tm.Id || tm.id || tm.Name || "timer";
              return (
                <li
                  key={tid}
                  className="flex items-center justify-between gap-2 rounded-2xl bg-[var(--faserf-glass-surface-2)] px-3.5 py-2.5 text-xs"
                >
                  <div className="min-w-0">
                    <div className="truncate font-semibold text-[var(--faserf-text)]">
                      {tm.Name || tm.name || "Scheduled Recording"}
                    </div>
                    <div className="truncate text-[11px] text-[var(--faserf-text-muted)]">
                      {tm.ChannelName || "Live TV"} {tm.Status ? `· ${tm.Status}` : ""}
                    </div>
                  </div>
                  <button
                    type="button"
                    aria-label={`Cancel DVR timer ${tm.Name || tid}`}
                    onClick={() => onDeleteTimer(tid)}
                    className="grid min-h-[34px] min-w-[34px] place-items-center rounded-full text-[var(--faserf-err)] hover:bg-[var(--faserf-glass-surface-3)]"
                  >
                    <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                  </button>
                </li>
              );
            })}
          </ul>
        )}
      </section>
    </div>
  );
}
