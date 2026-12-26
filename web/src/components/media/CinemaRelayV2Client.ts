// SPDX-License-Identifier: GPL-3.0-only
/**
 * Browser WebSocket client speaking verbatim relay_protocol.json v2 (/v2/relay).
 */

export const RELAY_PROTOCOL_VERSION = 2;
export const PUBLIC_OWP_RELAY_URL = "wss://relay.openwatch.party/v2/relay";

export interface RelayPeer {
  peerId: string;
  displayName: string;
  isHost?: boolean;
  connected?: boolean;
}

export interface RelayRoomSnapshot {
  sessionId: string;
  peerId: string;
  hostPeerId: string;
  locked: boolean;
  peers: RelayPeer[];
  reconnectToken?: string;
}

export interface RelayPlaybackPayload {
  kind: "playback";
  action: "play" | "pause" | "seek";
  positionMs: number;
}

type FrameListener = (frame: Record<string, unknown>) => void;

export class CinemaRelayV2Client {
  private ws: WebSocket | null = null;
  private listeners = new Set<FrameListener>();
  public reconnectToken: string | undefined;
  public room: RelayRoomSnapshot | null = null;

  constructor(
    public relayUrl: string,
    public peerId: string,
    public displayName: string,
  ) {}

  static resolveWsUrl(rawUrl: string): string {
    const trimmed = rawUrl.trim();
    if (trimmed.startsWith("ws://") || trimmed.startsWith("wss://")) return trimmed;
    if (trimmed.startsWith("/")) {
      const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
      return `${proto}//${window.location.host}${trimmed}`;
    }
    return trimmed.replace(/^http/, "ws").replace(/\/$/, "") + "/v2/relay";
  }

  subscribe(listener: FrameListener): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  connect(): void {
    this.disconnect();
    const socket = new WebSocket(CinemaRelayV2Client.resolveWsUrl(this.relayUrl));
    socket.onmessage = (ev) => {
      try {
        const msg = JSON.parse(String(ev.data)) as Record<string, unknown>;
        this.applyFrame(msg);
        for (const fn of this.listeners) fn(msg);
      } catch {
        return;
      }
    };
    this.ws = socket;
  }

  disconnect(): void {
    if (this.ws) {
      this.ws.close(1000, "client_close");
      this.ws = null;
    }
  }

  private send(frame: Record<string, unknown>): boolean {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) return false;
    this.ws.send(JSON.stringify({ ...frame, protocolVersion: RELAY_PROTOCOL_VERSION }));
    return true;
  }

  create(sessionId?: string, locked = false): boolean {
    return this.send({
      type: "create",
      sessionId: sessionId || undefined,
      peerId: this.peerId,
      displayName: this.displayName,
      maxRoomSize: 8,
      locked,
      capabilities: ["hostTransfer"],
    });
  }

  join(sessionId: string): boolean {
    return this.send({
      type: "join",
      sessionId: sessionId.trim().toUpperCase(),
      peerId: this.peerId,
      displayName: this.displayName,
      capabilities: ["hostTransfer"],
    });
  }

  resume(sessionId: string, token?: string): boolean {
    const tok = token || this.reconnectToken;
    if (!tok) return false;
    return this.send({ type: "resume", sessionId, peerId: this.peerId, reconnectToken: tok });
  }

  broadcast(payload: Record<string, unknown>): boolean {
    if (!this.room) return false;
    return this.send({ type: "broadcast", sessionId: this.room.sessionId, payload });
  }

  broadcastPlayback(action: "play" | "pause" | "seek", positionMs: number): boolean {
    return this.broadcast({ kind: "playback", action, positionMs: Math.max(0, Math.round(positionMs)) });
  }

  transferHost(targetPeerId: string): boolean {
    if (!this.room) return false;
    return this.send({ type: "transferHost", sessionId: this.room.sessionId, targetPeerId });
  }

  leave(): boolean {
    if (!this.room) return false;
    const ok = this.send({ type: "leave", sessionId: this.room.sessionId });
    this.room = null;
    return ok;
  }

  private applyFrame(msg: Record<string, unknown>): void {
    const type = String(msg.type || "");
    if (type === "created" || type === "joined" || type === "resumed") {
      if (typeof msg.reconnectToken === "string") this.reconnectToken = msg.reconnectToken;
      this.room = {
        sessionId: String(msg.sessionId || ""),
        peerId: String(msg.peerId || this.peerId),
        hostPeerId: String(msg.hostPeerId || this.peerId),
        locked: Boolean(msg.locked),
        peers: Array.isArray(msg.peers) ? (msg.peers as RelayPeer[]) : [],
        reconnectToken: this.reconnectToken,
      };
    } else if (type === "peerJoined" && this.room && msg.peer && typeof msg.peer === "object") {
      const incoming = msg.peer as RelayPeer;
      this.room = {
        ...this.room,
        peers: [...this.room.peers.filter((p) => p.peerId !== incoming.peerId), incoming],
      };
    } else if (type === "peerLeft" && this.room) {
      this.room = { ...this.room, peers: this.room.peers.filter((p) => p.peerId !== String(msg.peerId || "")) };
    } else if (type === "hostChanged" && this.room) {
      const hostId = String(msg.hostPeerId || this.room.hostPeerId);
      this.room = {
        ...this.room,
        hostPeerId: hostId,
        peers: this.room.peers.map((p) => ({ ...p, isHost: p.peerId === hostId })),
      };
    } else if (type === "left" || type === "ended") {
      this.room = null;
    }
  }
}

let sharedClient: CinemaRelayV2Client | null = null;
export function getSharedRelayV2Client(relayUrl = "/v2/relay", displayName = "Web Viewer"): CinemaRelayV2Client {
  if (!sharedClient || sharedClient.relayUrl !== relayUrl) {
    sharedClient?.disconnect();
    sharedClient = new CinemaRelayV2Client(relayUrl, `web-${Math.random().toString(36).slice(2, 10)}`, displayName);
  }
  return sharedClient;
}
