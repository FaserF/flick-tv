// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";
import { Radio, Wifi, WifiOff } from "lucide-react";
import { useI18n } from "../../i18n";
import { connectRoomSocket, createOrJoinRoom, type RoomSocketHandle } from "../../lib/nexscore/api";
import { NEXSCORE_CATALOG, type NexScoreRoom } from "../../lib/nexscore/types";

export function MultiplayerTab() {
  const { t } = useI18n();
  const [hostName, setHostName] = useState("Player");
  const [gameId, setGameId] = useState(NEXSCORE_CATALOG[0].id);
  const [joinCode, setJoinCode] = useState("");
  const [room, setRoom] = useState<NexScoreRoom | null>(null);
  const [wsConnected, setWsConnected] = useState(false);
  const [log, setLog] = useState<string[]>([]);
  const socketRef = useRef<RoomSocketHandle | null>(null);

  useEffect(() => {
    return () => {
      socketRef.current?.close();
      socketRef.current = null;
    };
  }, []);

  const connectWs = (code: string) => {
    socketRef.current?.close();
    socketRef.current = connectRoomSocket(code, {
      onOpen: () => {
        setWsConnected(true);
        setLog((prev) => [`Connected to room ${code} WebSocket.`, ...prev].slice(0, 8));
      },
      onClose: () => setWsConnected(false),
      onError: () => {
        setWsConnected(false);
        setLog((prev) => [`WebSocket offline — running local room ${code}.`, ...prev].slice(0, 8));
      },
      onMessage: (msg) => {
        setLog((prev) => [`RX: ${JSON.stringify(msg)}`, ...prev].slice(0, 8));
      },
    });
  };

  const handleRoom = async (action: "create" | "join") => {
    if (action === "join" && joinCode.trim().length < 5) return;
    const created = await createOrJoinRoom({
      action,
      code: action === "join" ? joinCode.trim() : undefined,
      gameId,
      hostName: hostName.trim() || "Player",
    });
    setRoom(created);
    setLog((prev) => [
      `${action === "create" ? "Created" : "Joined"} room ${created.code}${created.localOnly ? " (local fallback)" : ""}.`,
      ...prev,
    ]);
    if (!created.localOnly) connectWs(created.code);
  };

  const sendPing = () => {
    if (!room) return;
    socketRef.current?.sendState({ ping: Date.now(), from: hostName });
    setLog((prev) => [`TX: state ping to ${room.code}`, ...prev].slice(0, 8));
  };

  return (
    <div className="space-y-4">
      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
          <h2 className="text-sm font-semibold text-text">{t("nexscore.room_create_title")}</h2>
          <input
            value={hostName}
            onChange={(e) => setHostName(e.target.value)}
            placeholder="Your display name"
            aria-label="Your display name"
            className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text"
          />
          <select
            value={gameId}
            aria-label="Room game"
            onChange={(e) => setGameId(e.target.value)}
            className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text"
          >
            {NEXSCORE_CATALOG.map((g) => (
              <option key={g.id} value={g.id}>{g.title}</option>
            ))}
          </select>
          <button
            type="button"
            onClick={() => void handleRoom("create")}
            className="w-full rounded-xl bg-sky-500 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400"
          >
            {t("nexscore.room_create")}
          </button>
        </div>

        <div className="space-y-3 rounded-2xl border border-border bg-surface/50 p-4">
          <h2 className="text-sm font-semibold text-text">{t("nexscore.room_join_title")}</h2>
          <input
            value={joinCode}
            maxLength={5}
            onChange={(e) => setJoinCode(e.target.value.replace(/[^0-9A-Za-z]/g, "").toUpperCase())}
            placeholder="5-digit code (e.g. 48291)"
            aria-label="5-digit room code"
            className="w-full rounded-xl border border-border bg-bg/70 px-3 py-2 font-mono text-sm tracking-widest text-text"
          />
          <button
            type="button"
            disabled={joinCode.trim().length < 5}
            onClick={() => void handleRoom("join")}
            className="w-full rounded-xl bg-emerald-500 py-2 text-xs font-semibold text-on-accent hover:bg-emerald-400 disabled:opacity-50"
          >
            {t("nexscore.room_join")}
          </button>
        </div>
      </div>

      {room && (
        <div className="space-y-3 rounded-2xl border border-sky-400/30 bg-surface/60 p-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <Radio className="h-4 w-4 text-accent-text" aria-hidden="true" />
              <span className="font-mono text-lg font-bold tracking-widest text-text">{room.code}</span>
              <span className="text-xs text-text-muted">({room.gameId})</span>
            </div>
            <span
              className={`inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[11px] font-medium ${
                wsConnected ? "bg-emerald-500/15 text-ok" : "bg-surface-2 text-text-muted"
              }`}
            >
              {wsConnected ? <Wifi className="h-3 w-3" aria-hidden="true" /> : <WifiOff className="h-3 w-3" aria-hidden="true" />}
              {wsConnected ? "WS Live" : "Local Fallback"}
            </span>
          </div>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              onClick={sendPing}
              className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2"
            >
              Send State Ping
            </button>
            <button
              type="button"
              onClick={() => {
                socketRef.current?.close();
                setRoom(null);
                setWsConnected(false);
              }}
              className="rounded-xl border border-rose-500/30 bg-rose-950/40 px-3 py-1.5 text-xs text-err"
            >
              Leave Room
            </button>
          </div>
          <ul className="space-y-1 rounded-xl border border-border bg-bg/70 p-3 font-mono text-[11px] text-text-muted">
            {log.map((l, i) => (
              <li key={i}>{l}</li>
            ))}
          </ul>
        </div>
      )}
    </div>
  );
}
