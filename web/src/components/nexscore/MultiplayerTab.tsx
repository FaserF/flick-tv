// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { Lock, Radio, RefreshCw, Trash2, Unlock, Wifi, WifiOff } from "lucide-react";
import { useI18n } from "../../i18n";
import { createOrJoinRoom, deleteRoom, listRooms } from "../../lib/nexscore/api";
import type { RoomLiveState } from "../../lib/nexscore/syncEngine";
import { NEXSCORE_CATALOG, type NexScoreRoom } from "../../lib/nexscore/types";

export function MultiplayerTab({
  liveRoom,
  onConnectRoom,
  onLeaveRoom,
  onSendState,
}: {
  liveRoom: RoomLiveState | null;
  onConnectRoom: (room: NexScoreRoom, playerName: string) => void;
  onLeaveRoom: () => void;
  onSendState: (state: Record<string, unknown>, opts?: { lockedClients?: string[] }) => void;
}) {
  const { t } = useI18n();
  const [hostName, setHostName] = useState("Player");
  const [gameId, setGameId] = useState(NEXSCORE_CATALOG[0].id);
  const [joinCode, setJoinCode] = useState("");
  const [activeRooms, setActiveRooms] = useState<NexScoreRoom[]>([]);
  const [loadingRooms, setLoadingRooms] = useState(false);

  const refreshRooms = async () => {
    setLoadingRooms(true);
    try {
      setActiveRooms(await listRooms());
    } finally {
      setLoadingRooms(false);
    }
  };

  useEffect(() => {
    void refreshRooms();
  }, []);

  const handleRoom = async (action: "create" | "join", codeOverride?: string) => {
    const targetCode = codeOverride ?? joinCode.trim();
    if (action === "join" && targetCode.length < 5) return;
    const created = await createOrJoinRoom({
      action,
      code: action === "join" ? targetCode : undefined,
      gameId,
      hostName: hostName.trim() || "Player",
    });
    onConnectRoom(created, hostName.trim() || "Player");
    void refreshRooms();
  };

  const handleCloseRoom = async (code: string) => {
    await deleteRoom(code);
    if (liveRoom?.room.code === code) onLeaveRoom();
    void refreshRooms();
  };

  const clientsLocked = Boolean(liveRoom && liveRoom.lockedClients.length > 0);

  return (
    <div className="space-y-4">
      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
          <h2 className="text-sm font-semibold text-text">{t("nexscore.room_create_title")}</h2>
          <input value={hostName} onChange={(e) => setHostName(e.target.value)} placeholder="Your display name" aria-label="Your display name" className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text" />
          <select value={gameId} aria-label="Room game" onChange={(e) => setGameId(e.target.value)} className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text">
            {NEXSCORE_CATALOG.map((g) => <option key={g.id} value={g.id}>{g.title}</option>)}
          </select>
          <button type="button" onClick={() => void handleRoom("create")} className="w-full rounded-xl bg-sky-500 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400">{t("nexscore.room_create")}</button>
        </div>

        <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
          <h2 className="text-sm font-semibold text-text">{t("nexscore.room_join_title")}</h2>
          <input value={joinCode} maxLength={5} onChange={(e) => setJoinCode(e.target.value.replace(/[^0-9A-Za-z]/g, "").toUpperCase())} placeholder="5-digit code (e.g. 48291)" aria-label="5-digit room code" className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 font-mono text-sm tracking-widest text-text" />
          <button type="button" disabled={joinCode.trim().length < 5} onClick={() => void handleRoom("join")} className="w-full rounded-xl bg-emerald-500 py-2 text-xs font-semibold text-on-accent hover:bg-emerald-400 disabled:opacity-50">{t("nexscore.room_join")}</button>
        </div>
      </div>

      {liveRoom && (
        <div className="space-y-3 rounded-2xl border border-sky-400/30 bg-surface/60 p-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <Radio className="h-4 w-4 text-accent-text" aria-hidden="true" />
              <span className="font-mono text-lg font-bold tracking-widest text-text">{liveRoom.room.code}</span>
              <span className="text-xs text-text-muted">({liveRoom.room.gameId}) v{liveRoom.version} · {liveRoom.room.participants.join(", ")}</span>
            </div>
            <span className={`inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[11px] font-medium ${liveRoom.wsConnected ? "bg-emerald-500/15 text-ok" : "bg-surface-2 text-text-muted"}`}>
              {liveRoom.wsConnected ? <Wifi className="h-3 w-3" aria-hidden="true" /> : <WifiOff className="h-3 w-3" aria-hidden="true" />}
              {liveRoom.wsConnected ? "WS Live" : "Local Fallback"}
            </span>
          </div>
          <div className="flex flex-wrap gap-2">
            <button type="button" onClick={() => onSendState({ ping: Date.now(), from: hostName })} className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2">Send State Update</button>
            <button type="button" onClick={() => onSendState(liveRoom.remoteState, { lockedClients: clientsLocked ? [] : ["*"] })} className="inline-flex items-center gap-1 rounded-xl border border-amber-400/35 bg-amber-500/15 px-3 py-1.5 text-xs font-medium text-warn">
              {clientsLocked ? <Unlock className="h-3.5 w-3.5" /> : <Lock className="h-3.5 w-3.5" />}
              {clientsLocked ? "Unlock Clients" : "Lock Clients"}
            </button>
            <button type="button" onClick={onLeaveRoom} className="rounded-xl border border-rose-500/30 bg-rose-500/15 px-3 py-1.5 text-xs text-err">Leave Room</button>
          </div>
          <ul className="space-y-1 rounded-xl border border-border bg-bg/70 p-3 font-mono text-[11px] text-text-muted">
            {liveRoom.events.map((l, i) => <li key={i}>{l}</li>)}
          </ul>
        </div>
      )}

      <div className="space-y-2 rounded-2xl border border-border bg-surface/50 p-4 text-xs">
        <div className="flex items-center justify-between">
          <h3 className="font-semibold text-text">Active Hub Rooms ({activeRooms.length})</h3>
          <button type="button" disabled={loadingRooms} onClick={() => void refreshRooms()} className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg/70 px-2 py-1 text-text-muted hover:text-text">
            <RefreshCw className={`h-3 w-3 ${loadingRooms ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" /> Refresh
          </button>
        </div>
        {activeRooms.length === 0 ? (
          <p className="text-text-muted">No active rooms found on hub.</p>
        ) : (
          <div className="space-y-1.5">
            {activeRooms.map((r) => (
              <div key={r.code} className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 px-3 py-2">
                <div>
                  <span className="font-mono font-bold text-text">{r.code}</span>
                  <span className="ml-2 text-text-muted">{r.gameId} · Host: {r.hostName} · {r.playerCount ?? r.participants.length} players</span>
                </div>
                <div className="flex items-center gap-1.5">
                  <button type="button" onClick={() => void handleRoom("join", r.code)} className="rounded-lg bg-emerald-500/20 px-2.5 py-1 font-semibold text-ok">Join</button>
                  <button type="button" aria-label={`Close room ${r.code}`} onClick={() => void handleCloseRoom(r.code)} className="rounded-lg border border-border p-1 text-text-muted hover:text-err"><Trash2 className="h-3.5 w-3.5" /></button>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}
