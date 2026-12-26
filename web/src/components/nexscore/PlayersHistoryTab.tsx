// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Plus, RefreshCw, Trophy, Users } from "lucide-react";
import { useI18n } from "../../i18n";
import { computeLeaderboards } from "../../lib/nexscore/engines";
import type { NexScoreGroup, NexScorePlayer, NexScoreSession } from "../../lib/nexscore/types";

const COLORS = ["#38bdf8", "#34d399", "#f59e0b", "#a78bfa", "#fb7185", "#22d3ee"];

export function PlayersHistoryTab({
  players,
  groups,
  sessions,
  onAddPlayer,
  onAddGroup,
  onSync,
  syncNotice,
}: {
  players: NexScorePlayer[];
  groups: NexScoreGroup[];
  sessions: NexScoreSession[];
  onAddPlayer: (name: string, color: string) => void;
  onAddGroup: (name: string, playerIds: string[]) => void;
  onSync: () => Promise<void>;
  syncNotice: string | null;
}) {
  const { t } = useI18n();
  const [newName, setNewName] = useState("");
  const [groupName, setGroupName] = useState("");
  const [syncing, setSyncing] = useState(false);

  const leaderboard = computeLeaderboards(players, sessions);

  const handleAddPlayer = (e: React.FormEvent) => {
    e.preventDefault();
    if (!newName.trim()) return;
    onAddPlayer(newName.trim(), COLORS[players.length % COLORS.length]);
    setNewName("");
  };

  const handleAddGroup = (e: React.FormEvent) => {
    e.preventDefault();
    if (!groupName.trim()) return;
    onAddGroup(groupName.trim(), players.slice(0, 4).map((p) => p.id));
    setGroupName("");
  };

  const handleSync = async () => {
    setSyncing(true);
    try {
      await onSync();
    } finally {
      setSyncing(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="text-xs text-text-muted">
          {players.length} players · {groups.length} groups · {sessions.length} sessions
          {syncNotice && <span className="ml-2 text-accent-text">{syncNotice}</span>}
        </div>
        <button
          type="button"
          disabled={syncing}
          onClick={() => void handleSync()}
          className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500 px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${syncing ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
          {t("nexscore.sync_now")}
        </button>
      </div>

      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
          <h2 className="flex items-center gap-1.5 text-sm font-semibold text-text">
            <Trophy className="h-4 w-4 text-warn" aria-hidden="true" />
            Leaderboard & Players
          </h2>
          <form onSubmit={handleAddPlayer} className="flex gap-2">
            <input
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
              placeholder="Add player name…"
              aria-label="Add player name"
              className="flex-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text"
            />
            <button
              type="submit"
              className="inline-flex items-center gap-1 rounded-xl bg-emerald-500 px-3 py-1.5 text-xs font-semibold text-on-accent"
            >
              <Plus className="h-3.5 w-3.5" aria-hidden="true" /> Add
            </button>
          </form>
          <div className="space-y-1.5">
            {leaderboard.map((entry, idx) => (
              <div key={entry.playerId} className="flex items-center justify-between rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs">
                <div className="flex items-center gap-2">
                  <span className="font-mono text-text-muted">#{idx + 1}</span>
                  <span className="h-2.5 w-2.5 rounded-full" style={{ backgroundColor: entry.color }} />
                  <span className="font-semibold text-text">{entry.name}</span>
                </div>
                <span className="font-mono text-text-muted">
                  {entry.wins}W / {entry.gamesPlayed}G ({entry.winRate}%)
                </span>
              </div>
            ))}
          </div>
        </div>

        <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
          <h2 className="flex items-center gap-1.5 text-sm font-semibold text-text">
            <Users className="h-4 w-4 text-accent-text" aria-hidden="true" />
            Groups & Session History
          </h2>
          <form onSubmit={handleAddGroup} className="flex gap-2">
            <input
              value={groupName}
              onChange={(e) => setGroupName(e.target.value)}
              placeholder="New group name…"
              aria-label="New group name"
              className="flex-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text"
            />
            <button
              type="submit"
              className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2"
            >
              Create
            </button>
          </form>
          {groups.length > 0 && (
            <div className="flex flex-wrap gap-1.5">
              {groups.map((g) => (
                <span key={g.id} className="rounded-lg border border-border bg-bg/60 px-2.5 py-1 text-[11px] text-text">
                  {g.name} ({g.playerIds.length})
                </span>
              ))}
            </div>
          )}
          <div className="space-y-1.5">
            {sessions.length === 0 ? (
              <p className="text-xs text-text-muted">No recorded sessions yet. Save a match from any scoreboard or bot table.</p>
            ) : (
              sessions.slice(0, 8).map((s) => (
                <div key={s.id} className="rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs">
                  <div className="flex items-center justify-between">
                    <span className="font-semibold text-text">{s.gameTitle}</span>
                    <span className="font-mono text-[10px] text-text-muted">{s.startedAt.slice(0, 16).replace("T", " ")}</span>
                  </div>
                  <div className="mt-1 flex flex-wrap gap-2 text-[11px] text-text-muted">
                    {Object.entries(s.scores).map(([k, v]) => (
                      <span key={k} className="font-mono">{k}: {v}</span>
                    ))}
                  </div>
                </div>
              ))
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
