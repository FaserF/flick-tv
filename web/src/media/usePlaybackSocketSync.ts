import { useEffect, useRef, useState } from "react";
import { apiUrl, isPreviewMode } from "../lib/api";
import { hasSessionAuth } from "../lib/sessionAuth";

export type SocketPhase = "idle" | "connecting" | "connected" | "reconnecting" | "offline";

export interface RemotePlaybackSnapshot {
  is_playing?: boolean;
  position_ms?: number;
  duration_ms?: number;
  volume?: number;
  track?: { id?: string; title?: string; artist?: string; artwork?: string } | null;
}

export function usePlaybackSocketSync({
  enabled,
  onRemoteState,
}: {
  enabled: boolean;
  onRemoteState?: (snapshot: RemotePlaybackSnapshot) => void;
}) {
  const [phase, setPhase] = useState<SocketPhase>("idle");
  const wsRef = useRef<WebSocket | null>(null);
  const onRemoteRef = useRef(onRemoteState);
  onRemoteRef.current = onRemoteState;

  useEffect(() => {
    if (!enabled || typeof window === "undefined" || typeof WebSocket === "undefined") {
      setPhase("idle");
      return;
    }
    let cancelled = false;
    let retryTimer: number | undefined;
    let attempt = 0;

    const connect = () => {
      if (cancelled) return;
      void Promise.all([isPreviewMode(), hasSessionAuth()]).then(([preview, authed]) => {
        if (cancelled) return;
        if (preview || !authed) {
          setPhase("offline");
          return;
        }
        startSocket();
      });
    };

    const startSocket = () => {
      if (cancelled) return;
      setPhase(attempt === 0 ? "connecting" : "reconnecting");
      const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
      const relPath = apiUrl("/api/ws/playback").replace(/^\.\//, "");
      const baseDir = window.location.pathname.endsWith("/")
        ? window.location.pathname
        : window.location.pathname.replace(/[^/]*$/, "");
      const wsUrl = `${proto}//${window.location.host}${baseDir}${relPath}`;
      try {
        const ws = new WebSocket(wsUrl);
        wsRef.current = ws;
        ws.onopen = () => {
          attempt = 0;
          setPhase("connected");
        };
        ws.onmessage = (evt) => {
          try {
            const msg = JSON.parse(String(evt.data)) as { type?: string; state?: RemotePlaybackSnapshot };
            if (msg.state && typeof msg.state === "object") {
              onRemoteRef.current?.(msg.state);
            }
          } catch {
            // Ignore malformed socket frames
          }
        };
        ws.onerror = () => {
          setPhase("offline");
        };
        ws.onclose = () => {
          if (cancelled) return;
          attempt += 1;
          setPhase("offline");
          const delay = Math.min(15000, 1000 * 2 ** Math.min(attempt, 4));
          retryTimer = window.setTimeout(connect, delay);
        };
      } catch {
        setPhase("offline");
      }
    };

    connect();
    return () => {
      cancelled = true;
      if (retryTimer !== undefined) window.clearTimeout(retryTimer);
      wsRef.current?.close();
      wsRef.current = null;
    };
  }, [enabled]);

  const sendCommand = (cmd: Record<string, unknown>, onRollback?: () => void) => {
    const ws = wsRef.current;
    if (!ws || ws.readyState !== WebSocket.OPEN) {
      onRollback?.();
      return false;
    }
    try {
      ws.send(JSON.stringify({ type: "command", ...cmd }));
      return true;
    } catch {
      onRollback?.();
      return false;
    }
  };

  return { phase, sendCommand };
}
