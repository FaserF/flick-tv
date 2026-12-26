// SPDX-License-Identifier: GPL-3.0-only
import { useMemo, useState } from "react";
import { Check, Pencil, Plus, RefreshCw, Trash2, Trophy, Users, X } from "lucide-react";
import { useI18n } from "../../i18n";
import { computeLeaderboards } from "../../lib/nexscore/engines";
import type { NexScoreGroup, NexScorePlayer, NexScoreSession } from "../../lib/nexscore/types";

const COLORS = [
  "var(--faserf-accent)",
  "var(--faserf-ok)",
  "var(--faserf-warn)",
  "var(--faserf-info)",
  "var(--faserf-err)",
  "var(--faserf-accent-400)",
];

function formatDuration(sec?: number): string | null {
  if (!sec || sec <= 0) return null;
  const m = Math.floor(sec / 60);
  const s = sec % 60;
  return m > 0 ? `${m}m ${s}s` : `${s}s`;
}

export function PlayersHistoryTab({
  players,
  groups,
  sessions,
  onAddPlayer,
  onUpdatePlayer,
  onDeletePlayer,
  onAddGroup,
  onDeleteGroup,
  onDeleteSession,
  onSync,
  syncNotice,
}: {
  players: NexScorePlayer[];
  groups: NexScoreGroup[];
  sessions: NexScoreSession[];
  onAddPlayer: (name: string, color: string) => void;
  onUpdatePlayer: (id: string, name: string, color: string) => void;
  onDeletePlayer: (id: string) => void;
  onAddGroup: (name: string, playerIds: string[]) => void;
  onDeleteGroup: (id: string) => void;
  onDeleteSession: (id: string) => void;
  onSync: () => Promise<void>;
  syncNotice: string | null;
}) {
  const { t } = useI18n();
  const [newName, setNewName] = useState("");
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editName, setEditName] = useState("");
  const [editColor, setEditColor] = useState(COLORS[0]);
  const [groupName, setGroupName] = useState("");
  const [groupMembers, setGroupMembers] = useState<string[]>([]);
  const [gameFilter, setGameFilter] = useState("all");
  const [syncing, setSyncing] = useState(false);

  const playerNameMap = useMemo(() => new Map(players.map((p) => [p.id, p.name])), [players]);
  const availableGames = useMemo(
    () => Array.from(new Map(sessions.map((s) => [s.gameId, s.gameTitle])).entries()),
    [sessions],
  );
  const leaderboard = useMemo(() => computeLeaderboards(players, sessions, gameFilter), [players, sessions, gameFilter]);

  const handleAddPlayer = (e: React.FormEvent) => {
    e.preventDefault();
    if (!newName.trim()) return;
    onAddPlayer(newName.trim(), COLORS[players.length % COLORS.length]);
    setNewName("");
  };

  const startEdit = (p: NexScorePlayer) => {
    setEditingId(p.id);
    setEditName(p.name);
    setEditColor(p.color);
  };

  const saveEdit = () => {
    if (editingId && editName.trim()) onUpdatePlayer(editingId, editName.trim(), editColor);
    setEditingId(null);
  };

  const toggleGroupMember = (id: string) => {
    setGroupMembers((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  };

  const handleAddGroup = (e: React.FormEvent) => {
    e.preventDefault();
    if (!groupName.trim()) return;
    const ids = groupMembers.length > 0 ? groupMembers : players.slice(0, 2).map((p) => p.id);
    onAddGroup(groupName.trim(), ids);
    setGroupName("");
    setGroupMembers([]);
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
          type="button" disabled={syncing} onClick={() => void handleSync()}
          className="inline-flex items-center gap-1.5 rounded-xl bg-sky-500 px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${syncing ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
          {t("nexscore.sync_now")}
        </button>
      </div>

      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 className="flex items-center gap-1.5 text-sm font-semibold text-text">
              <Trophy className="h-4 w-4 text-warn" aria-hidden="true" />
              Leaderboard &amp; Players
            </h2>
            {availableGames.length > 0 && (
              <select aria-label="Filter leaderboard by game" value={gameFilter} onChange={(e) => setGameFilter(e.target.value)} className="rounded-lg border border-border bg-bg px-2 py-1 text-[11px] text-text">
                <option value="all">All games</option>
                {availableGames.map(([gid, title]) => <option key={gid} value={gid}>{title}</option>)}
              </select>
            )}
          </div>
          <form onSubmit={handleAddPlayer} className="flex gap-2">
            <input value={newName} onChange={(e) => setNewName(e.target.value)} placeholder="Add player name…" aria-label="Add player name" className="flex-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text" />
            <button type="submit" className="inline-flex items-center gap-1 rounded-xl bg-emerald-500 px-3 py-1.5 text-xs font-semibold text-on-accent"><Plus className="h-3.5 w-3.5" /> Add</button>
          </form>
          <div className="space-y-1.5">
            {leaderboard.map((entry, idx) => {
              const isEditing = editingId === entry.playerId;
              const player = players.find((p) => p.id === entry.playerId);
              return (
                <div key={entry.playerId} className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs">
                  {isEditing ? (
                    <div className="flex flex-1 items-center gap-1.5">
                      <input value={editName} onChange={(e) => setEditName(e.target.value)} aria-label="Edit player name" className="flex-1 rounded border border-border bg-bg px-2 py-0.5 text-text" />
                      <select value={editColor} onChange={(e) => setEditColor(e.target.value)} aria-label="Edit player color" className="rounded border border-border bg-bg px-1 py-0.5 text-text">
                        {COLORS.map((c) => <option key={c} value={c}>{c}</option>)}
                      </select>
                      <button type="button" aria-label="Save player" onClick={saveEdit} className="text-ok"><Check className="h-3.5 w-3.5" /></button>
                      <button type="button" aria-label="Cancel edit" onClick={() => setEditingId(null)} className="text-text-muted"><X className="h-3.5 w-3.5" /></button>
                    </div>
                  ) : (
                    <>
                      <div className="flex items-center gap-2">
                        <span className="font-mono text-text-muted">#{idx + 1}</span>
                        <span className="h-2.5 w-2.5 rounded-full" style={{ backgroundColor: entry.color }} />
                        <span className="font-semibold text-text">{entry.name}</span>
                      </div>
                      <div className="flex items-center gap-2">
                        <span className="font-mono text-text-muted">{entry.wins}W / {entry.gamesPlayed}G ({entry.winRate}%)</span>
                        {player && <button type="button" aria-label={`Edit ${entry.name}`} onClick={() => startEdit(player)} className="text-text-muted hover:text-text"><Pencil className="h-3.5 w-3.5" /></button>}
                        <button type="button" aria-label={`Delete ${entry.name}`} onClick={() => onDeletePlayer(entry.playerId)} className="text-text-muted hover:text-err"><Trash2 className="h-3.5 w-3.5" /></button>
                      </div>
                    </>
                  )}
                </div>
              );
            })}
          </div>
        </div>

        <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
          <h2 className="flex items-center gap-1.5 text-sm font-semibold text-text">
            <Users className="h-4 w-4 text-accent-text" aria-hidden="true" />
            Groups &amp; Session History
          </h2>
          <form onSubmit={handleAddGroup} className="space-y-2">
            <div className="flex gap-2">
              <input value={groupName} onChange={(e) => setGroupName(e.target.value)} placeholder="New group name…" aria-label="New group name" className="flex-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text" />
              <button type="submit" className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2">Create</button>
            </div>
            <div className="flex flex-wrap gap-2 text-[11px] text-text-muted">
              {players.map((p) => (
                <label key={p.id} className="inline-flex items-center gap-1">
                  <input type="checkbox" checked={groupMembers.includes(p.id)} onChange={() => toggleGroupMember(p.id)} />
                  <span>{p.name}</span>
                </label>
              ))}
            </div>
          </form>
          {groups.length > 0 && (
            <div className="flex flex-wrap gap-1.5">
              {groups.map((g) => (
                <span key={g.id} className="inline-flex items-center gap-1.5 rounded-lg border border-border bg-bg/60 px-2.5 py-1 text-[11px] text-text">
                  <span>{g.name} ({g.playerIds.length})</span>
                  <button type="button" aria-label={`Delete group ${g.name}`} onClick={() => onDeleteGroup(g.id)} className="text-text-muted hover:text-err"><X className="h-3 w-3" /></button>
                </span>
              ))}
            </div>
          )}
          <div className="space-y-1.5">
            {sessions.length === 0 ? (
              <p className="text-xs text-text-muted">No recorded sessions yet. Save a match from any scoreboard or bot table.</p>
            ) : (
              sessions.slice(0, 12).map((s) => {
                const dur = formatDuration(s.durationSeconds);
                return (
                  <div key={s.id} className="rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs">
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-semibold text-text">{s.gameTitle}</span>
                      <div className="flex items-center gap-2">
                        {dur && <span className="rounded bg-surface-2 px-1.5 py-0.5 font-mono text-[10px] text-text-muted">{dur}</span>}
                        <span className="font-mono text-[10px] text-text-muted">{s.startedAt.slice(0, 16).replace("T", " ")}</span>
                        <button type="button" aria-label={`Delete session ${s.gameTitle}`} onClick={() => onDeleteSession(s.id)} className="text-text-muted hover:text-err"><Trash2 className="h-3 w-3" /></button>
                      </div>
                    </div>
                    <div className="mt-1 flex flex-wrap gap-2 text-[11px] text-text-muted">
                      {Object.entries(s.scores).map(([k, v]) => (
                        <span key={k} className="font-mono">{playerNameMap.get(k) ?? k}: {v}</span>
                      ))}
                    </div>
                  </div>
                );
              })
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
