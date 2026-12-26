// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";
import { Users, X } from "lucide-react";

interface TogetherRoomModalProps {
  open: boolean;
  onClose: () => void;
  trackId?: string;
  trackTitle?: string;
  positionSec?: number;
  isPlaying?: boolean;
}

export function TogetherRoomModal({
  open,
  onClose,
  trackId = "",
  trackTitle = "",
  positionSec = 0,
  isPlaying = false,
}: TogetherRoomModalProps) {
  const [roomId, setRoomId] = useState("");
  const [activeRoom, setActiveRoom] = useState("");
  const [peers, setPeers] = useState<string[]>([]);
  const [status, setStatus] = useState("Disconnected");
  const wsRef = useRef<WebSocket | null>(null);

  const disconnect = () => {
    wsRef.current?.close();
    wsRef.current = null;
    setActiveRoom("");
    setPeers([]);
    setStatus("Disconnected");
  };

  useEffect(() => {
    return () => {
      wsRef.current?.close();
      wsRef.current = null;
    };
  }, []);

  if (!open) return null;

  const connect = (targetId: string) => {
    const clean = targetId.trim().toUpperCase() || Math.random().toString(36).slice(2, 8).toUpperCase();
    disconnect();
    const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
    const wsUrl = `${proto}//${window.location.host}/api/ws/together/${encodeURIComponent(clean)}`;
    setStatus("Connecting…");
    try {
      const ws = new WebSocket(wsUrl);
      wsRef.current = ws;
      ws.onopen = () => {
        setActiveRoom(clean);
        setStatus("Connected");
        ws.send(
          JSON.stringify({
            type: "sync",
            track_id: trackId,
            track_title: trackTitle,
            position_ms: Math.round(positionSec * 1000),
            is_playing: isPlaying,
          }),
        );
      };
      ws.onmessage = (ev) => {
        try {
          const msg = JSON.parse(String(ev.data)) as { room?: { members?: string[]; peers?: string[] } };
          const list = msg.room?.members ?? msg.room?.peers ?? [];
          if (Array.isArray(list)) setPeers(list);
        } catch {
          // ignore malformed frame
        }
      };
      ws.onerror = () => setStatus("Connection error");
      ws.onclose = () => {
        setStatus("Disconnected");
        setActiveRoom("");
      };
    } catch {
      setStatus("WebSocket unavailable");
    }
  };

  const broadcastSync = () => {
    wsRef.current?.send(
      JSON.stringify({
        type: "sync",
        track_id: trackId,
        track_title: trackTitle,
        position_ms: Math.round(positionSec * 1000),
        is_playing: isPlaying,
      }),
    );
  };

  return (
    // @allow-inline-overlay — room modal overlay scoped inside media player shell
    <div className="fixed inset-0 z-50 grid place-items-center bg-black/60 p-4 backdrop-blur-md">
      <div className="w-full max-w-md space-y-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] p-6 shadow-2xl">
        <div className="flex items-center justify-between">
          <h3 className="flex items-center gap-2 text-base font-bold text-[var(--faserf-text)]">
            <Users className="h-4 w-4 text-[var(--faserf-accent)]" /> Listen Together
          </h3>
          <button type="button" onClick={onClose} aria-label="Close" className="rounded-full p-1 text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]">
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="text-xs text-[var(--faserf-text-muted)]">Status: {status}</div>

        {!activeRoom ? (
          <div className="flex gap-2">
            <input
              value={roomId}
              onChange={(e) => setRoomId(e.target.value)}
              placeholder="Room code (blank to create)"
              className="flex-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)] px-4 py-2 text-xs text-[var(--faserf-text)]"
            />
            <button
              type="button"
              onClick={() => connect(roomId)}
              className="rounded-full bg-[var(--faserf-accent)] px-4 py-2 text-xs font-semibold text-on-accent"
            >
              Join / Create
            </button>
          </div>
        ) : (
          <div className="space-y-3 text-xs">
            <div className="rounded-2xl bg-[var(--faserf-glass-surface-2)] p-3">
              <div className="font-bold text-[var(--faserf-accent)]">Room: {activeRoom}</div>
              <div className="mt-1 text-[var(--faserf-text-muted)]">
                Peers: {peers.length > 0 ? peers.join(", ") : "Waiting for friends…"}
              </div>
            </div>
            <div className="flex gap-2">
              <button
                type="button"
                onClick={broadcastSync}
                className="flex-1 rounded-full bg-[var(--faserf-accent)] py-2 font-semibold text-on-accent"
              >
                Sync Current Track
              </button>
              <button
                type="button"
                onClick={disconnect}
                className="rounded-full border border-[var(--faserf-glass-border)] px-4 py-2 font-semibold text-[var(--faserf-text)]"
              >
                Leave
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
