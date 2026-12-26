# SPDX-License-Identifier: GPL-3.0-only
"""Verbatim relay_protocol.json v2 WebSocket relay server for Watch Party rooms."""

from __future__ import annotations

import asyncio
import base64
import json
import logging
import re
import secrets
import time
from dataclasses import dataclass, field
from typing import Any

from fastapi import APIRouter, WebSocket, WebSocketDisconnect

_LOGGER = logging.getLogger("media_hub.watch_party_relay")

PROTOCOL_VERSION = 2
LEGACY_PROTOCOL_VERSION = 0
MAX_ROOM_SIZE = 8
MAX_MESSAGE_SIZE = 65536
MAX_SESSION_ID_LENGTH = 64
MAX_PEER_ID_LENGTH = 128
RECONNECT_TOKEN_BYTES = 32
_ID_PATTERN = re.compile(r"^[A-Za-z0-9_-]+$")
_ROOM_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
_ROOM_CODE_LEN = 6

# Error codes matching relay_protocol.json verbatim
ERR_RATE_LIMITED = "rate_limited"
ERR_INVALID_MESSAGE = "invalid_message"
ERR_ROOM_EXISTS = "room_exists"
ERR_ROOM_NOT_FOUND = "room_not_found"
ERR_ROOM_FULL = "room_full"
ERR_NOT_IN_ROOM = "not_in_room"
ERR_ALREADY_IN_ROOM = "already_in_room"
ERR_PEER_ID_UNAVAILABLE = "peer_id_unavailable"
ERR_PROTOCOL_MISMATCH = "protocol_mismatch"
ERR_NOT_HOST = "not_host"
ERR_PEER_NOT_FOUND = "peer_not_found"
ERR_HOST_TRANSFER_UNAVAILABLE = "host_transfer_unavailable"


def _valid_id(raw: Any, max_len: int) -> str | None:
    if not isinstance(raw, str):
        return None
    clean = raw.strip()
    if not clean or len(clean) > max_len or not _ID_PATTERN.match(clean):
        return None
    return clean


def _new_room_code(existing: set[str]) -> str:
    for _ in range(32):
        code = "".join(secrets.choice(_ROOM_CODE_ALPHABET) for _ in range(_ROOM_CODE_LEN))
        if code not in existing:
            return code
    return secrets.token_hex(4).upper()[:8]


def _new_reconnect_token() -> str:
    return base64.urlsafe_b64encode(secrets.token_bytes(RECONNECT_TOKEN_BYTES)).rstrip(b"=").decode("ascii")


@dataclass
class RelayPeer:
    peer_id: str
    display_name: str
    reconnect_token: str
    websocket: WebSocket | None
    capabilities: list[str] = field(default_factory=list)
    connected: bool = True
    joined_at: float = field(default_factory=time.time)

    def to_public(self, host_peer_id: str) -> dict[str, Any]:
        return {"peerId": self.peer_id, "displayName": self.display_name, "isHost": self.peer_id == host_peer_id, "connected": self.connected}


@dataclass
class RelayRoom:
    session_id: str
    host_peer_id: str
    max_room_size: int = MAX_ROOM_SIZE
    locked: bool = False
    epoch: int = 1
    peers: dict[str, RelayPeer] = field(default_factory=dict)

    def public_peers(self) -> list[dict[str, Any]]:
        return [p.to_public(self.host_peer_id) for p in self.peers.values()]

    def host_transfer_candidates(self) -> list[str]:
        return [pid for pid, peer in self.peers.items() if pid != self.host_peer_id and peer.connected]


class WatchPartyRelayV2Hub:
    """In-memory rooms & atomic connection registry for Open Watch Party v2 relay."""

    def __init__(self) -> None:
        self._rooms: dict[str, RelayRoom] = {}
        self._lock = asyncio.Lock()

    async def _send_safe(self, ws: WebSocket | None, payload: dict[str, Any]) -> bool:
        if ws is None:
            return False
        raw = json.dumps(payload, separators=(",", ":"))
        if len(raw.encode("utf-8")) > MAX_MESSAGE_SIZE:
            return False
        try:
            await ws.send_text(raw)
            return True
        except Exception as exc:
            _LOGGER.debug("relay send failed: %s", exc)
            return False

    async def _send_error(self, ws: WebSocket, code: str, message: str, request_type: str | None = None) -> None:
        frame: dict[str, Any] = {"type": "error", "code": code, "message": message}
        if request_type:
            frame["requestType"] = request_type
        await self._send_safe(ws, frame)

    async def _broadcast_room(self, room: RelayRoom, payload: dict[str, Any], *, exclude: str | None = None) -> None:
        targets = [p.websocket for pid, p in room.peers.items() if pid != exclude and p.connected]
        if targets:
            await asyncio.gather(*(self._send_safe(ws, payload) for ws in targets), return_exceptions=True)

    async def _emit_eligibility(self, room: RelayRoom) -> None:
        host = room.peers.get(room.host_peer_id)
        if not host or not host.connected:
            return
        candidates = room.host_transfer_candidates()
        await self._send_safe(
            host.websocket,
            {
                "type": "hostTransferEligibility",
                "sessionId": room.session_id,
                "eligible": bool(candidates),
                "candidatePeerIds": candidates,
            },
        )

    async def handle_frame(
        self,
        ws: WebSocket,
        raw_text: str,
        ctx: dict[str, str | None],
    ) -> None:
        if len(raw_text.encode("utf-8")) > MAX_MESSAGE_SIZE:
            await self._send_error(ws, ERR_INVALID_MESSAGE, "Message exceeds maxMessageSize")
            return
        try:
            msg = json.loads(raw_text)
        except ValueError:
            await self._send_error(ws, ERR_INVALID_MESSAGE, "Malformed JSON")
            return
        if not isinstance(msg, dict):
            await self._send_error(ws, ERR_INVALID_MESSAGE, "Message must be a JSON object")
            return

        msg_type = str(msg.get("type") or "").strip()
        if not msg_type:
            await self._send_error(ws, ERR_INVALID_MESSAGE, "Missing message type")
            return

        pv = msg.get("protocolVersion")
        if pv is not None and pv != PROTOCOL_VERSION:
            await self._send_error(ws, ERR_PROTOCOL_MISMATCH, f"Expected protocolVersion {PROTOCOL_VERSION}", msg_type)
            return

        if msg_type == "ping":
            await self._send_safe(ws, {"type": "pong", "id": msg.get("id"), "serverTime": int(time.time() * 1000)})
            return

        handlers = {
            "create": self._on_create,
            "join": self._on_join,
            "resume": self._on_resume,
            "broadcast": self._on_broadcast,
            "sendTo": self._on_send_to,
            "leave": self._on_leave,
            "endSession": self._on_end_session,
            "transferHost": self._on_transfer_host,
        }
        handler = handlers.get(msg_type)
        if handler is None:
            await self._send_error(ws, ERR_INVALID_MESSAGE, f"Unsupported message type: {msg_type}", msg_type)
            return
        await handler(ws, msg, ctx)

    async def _on_create(self, ws: WebSocket, msg: dict[str, Any], ctx: dict[str, str | None]) -> None:
        if ctx.get("sessionId") is not None:
            await self._send_error(ws, ERR_ALREADY_IN_ROOM, "Already in a room", "create")
            return
        peer_id = _valid_id(msg.get("peerId"), MAX_PEER_ID_LENGTH)
        if not peer_id:
            await self._send_error(ws, ERR_INVALID_MESSAGE, "Invalid peerId", "create")
            return
        display_name = str(msg.get("displayName") or peer_id).strip()[:64] or peer_id
        raw_caps = msg.get("capabilities")
        caps = [str(c) for c in raw_caps] if isinstance(raw_caps, list) else []
        raw_max = msg.get("maxRoomSize", MAX_ROOM_SIZE)
        max_size = max(1, min(MAX_ROOM_SIZE, int(raw_max))) if isinstance(raw_max, int) else MAX_ROOM_SIZE
        locked = bool(msg.get("locked", False))

        async with self._lock:
            raw_sid = msg.get("sessionId")
            if raw_sid is None or str(raw_sid).strip() == "":
                sid = _new_room_code(set(self._rooms.keys()))
            else:
                sid = _valid_id(str(raw_sid).upper(), MAX_SESSION_ID_LENGTH)
                if not sid:
                    await self._send_error(ws, ERR_INVALID_MESSAGE, "Invalid sessionId", "create")
                    return
            if sid in self._rooms:
                await self._send_error(ws, ERR_ROOM_EXISTS, f"Room {sid} already exists", "create")
                return
            tok = _new_reconnect_token()
            peer = RelayPeer(peer_id=peer_id, display_name=display_name, reconnect_token=tok, websocket=ws, capabilities=caps)
            room = RelayRoom(session_id=sid, host_peer_id=peer_id, max_room_size=max_size, locked=locked, peers={peer_id: peer})
            self._rooms[sid] = room
            ctx["sessionId"] = sid
            ctx["peerId"] = peer_id

        await self._send_safe(ws, {"type": "created", "sessionId": sid, "peerId": peer_id, "hostPeerId": peer_id, "reconnectToken": tok, "locked": locked, "peers": room.public_peers()})

    async def _on_join(self, ws: WebSocket, msg: dict[str, Any], ctx: dict[str, str | None]) -> None:
        if ctx.get("sessionId") is not None:
            await self._send_error(ws, ERR_ALREADY_IN_ROOM, "Already in a room", "join")
            return
        sid = _valid_id(str(msg.get("sessionId") or "").upper(), MAX_SESSION_ID_LENGTH)
        peer_id = _valid_id(msg.get("peerId"), MAX_PEER_ID_LENGTH)
        if not sid or not peer_id:
            await self._send_error(ws, ERR_INVALID_MESSAGE, "Invalid sessionId or peerId", "join")
            return
        display_name = str(msg.get("displayName") or peer_id).strip()[:64] or peer_id
        raw_caps = msg.get("capabilities")
        caps = [str(c) for c in raw_caps] if isinstance(raw_caps, list) else []

        async with self._lock:
            room = self._rooms.get(sid)
            if room is None:
                await self._send_error(ws, ERR_ROOM_NOT_FOUND, f"Room {sid} not found", "join")
                return
            if room.locked:
                await self._send_error(ws, ERR_INVALID_MESSAGE, f"Room {sid} is locked", "join")
                return
            if peer_id in room.peers:
                await self._send_error(ws, ERR_PEER_ID_UNAVAILABLE, f"peerId {peer_id} is unavailable", "join")
                return
            if len(room.peers) >= room.max_room_size:
                await self._send_error(ws, ERR_ROOM_FULL, f"Room {sid} is full", "join")
                return
            tok = _new_reconnect_token()
            peer = RelayPeer(peer_id=peer_id, display_name=display_name, reconnect_token=tok, websocket=ws, capabilities=caps)
            room.peers[peer_id] = peer
            ctx["sessionId"] = sid
            ctx["peerId"] = peer_id
            public_peers = room.public_peers()
            host_id = room.host_peer_id
            locked = room.locked

        await self._send_safe(ws, {"type": "joined", "sessionId": sid, "peerId": peer_id, "hostPeerId": host_id, "reconnectToken": tok, "locked": locked, "peers": public_peers})
        await self._broadcast_room(room, {"type": "peerJoined", "sessionId": sid, "peer": peer.to_public(host_id)}, exclude=peer_id)
        await self._emit_eligibility(room)

    async def _on_resume(self, ws: WebSocket, msg: dict[str, Any], ctx: dict[str, str | None]) -> None:
        if ctx.get("sessionId") is not None:
            await self._send_error(ws, ERR_ALREADY_IN_ROOM, "Already in a room", "resume")
            return
        sid = _valid_id(str(msg.get("sessionId") or "").upper(), MAX_SESSION_ID_LENGTH)
        peer_id = _valid_id(msg.get("peerId"), MAX_PEER_ID_LENGTH)
        token = str(msg.get("reconnectToken") or "").strip()
        if not sid or not peer_id or not token:
            await self._send_error(ws, ERR_INVALID_MESSAGE, "Invalid resume parameters", "resume")
            return

        async with self._lock:
            room = self._rooms.get(sid)
            if room is None:
                await self._send_error(ws, ERR_ROOM_NOT_FOUND, f"Room {sid} not found", "resume")
                return
            peer = room.peers.get(peer_id)
            if peer is None or not secrets.compare_digest(peer.reconnect_token, token):
                await self._send_error(ws, ERR_PEER_NOT_FOUND, "Invalid reconnect token", "resume")
                return
            peer.websocket = ws
            peer.connected = True
            ctx["sessionId"] = sid
            ctx["peerId"] = peer_id
            public_peers = room.public_peers()
            host_id = room.host_peer_id
            locked = room.locked

        await self._send_safe(ws, {"type": "resumed", "sessionId": sid, "peerId": peer_id, "hostPeerId": host_id, "reconnectToken": token, "locked": locked, "peers": public_peers})
        await self._emit_eligibility(room)

    async def _on_broadcast(self, ws: WebSocket, msg: dict[str, Any], ctx: dict[str, str | None]) -> None:
        sid, pid = ctx.get("sessionId"), ctx.get("peerId")
        if not sid or not pid or sid not in self._rooms:
            await self._send_error(ws, ERR_NOT_IN_ROOM, "Join a room first", "broadcast")
            return
        payload = msg.get("payload")
        if not isinstance(payload, dict):
            await self._send_error(ws, ERR_INVALID_MESSAGE, "payload must be an object", "broadcast")
            return
        room = self._rooms[sid]
        if isinstance(payload.get("roomLock"), bool) and pid == room.host_peer_id:
            room.locked = payload["roomLock"]
        await self._broadcast_room(room, {
            "type": "message",
            "sessionId": sid,
            "fromPeerId": pid,
            "payload": payload,
        }, exclude=pid)

    async def _on_send_to(self, ws: WebSocket, msg: dict[str, Any], ctx: dict[str, str | None]) -> None:
        sid, pid = ctx.get("sessionId"), ctx.get("peerId")
        if not sid or not pid or sid not in self._rooms:
            await self._send_error(ws, ERR_NOT_IN_ROOM, "Join a room first", "sendTo")
            return
        target_id = _valid_id(msg.get("toPeerId") or msg.get("targetPeerId"), MAX_PEER_ID_LENGTH)
        payload = msg.get("payload")
        if not target_id or not isinstance(payload, dict):
            await self._send_error(ws, ERR_INVALID_MESSAGE, "Invalid sendTo parameters", "sendTo")
            return
        target = self._rooms[sid].peers.get(target_id)
        if target is None or not target.connected:
            await self._send_error(ws, ERR_PEER_NOT_FOUND, f"Peer {target_id} not found", "sendTo")
            return
        await self._send_safe(target.websocket, {
            "type": "message",
            "sessionId": sid,
            "fromPeerId": pid,
            "toPeerId": target_id,
            "payload": payload,
        })

    async def _on_transfer_host(self, ws: WebSocket, msg: dict[str, Any], ctx: dict[str, str | None]) -> None:
        sid, pid = ctx.get("sessionId"), ctx.get("peerId")
        if not sid or not pid or sid not in self._rooms:
            await self._send_error(ws, ERR_NOT_IN_ROOM, "Join a room first", "transferHost")
            return
        target_id = _valid_id(msg.get("targetPeerId") or msg.get("peerId"), MAX_PEER_ID_LENGTH)
        if not target_id:
            await self._send_error(ws, ERR_INVALID_MESSAGE, "Invalid targetPeerId", "transferHost")
            return
        async with self._lock:
            room = self._rooms[sid]
            if room.host_peer_id != pid:
                await self._send_error(ws, ERR_NOT_HOST, "Only the host may transfer ownership", "transferHost")
                return
            target = room.peers.get(target_id)
            if target is None:
                await self._send_error(ws, ERR_PEER_NOT_FOUND, f"Peer {target_id} not found", "transferHost")
                return
            if not target.connected:
                await self._send_error(ws, ERR_HOST_TRANSFER_UNAVAILABLE, "Target peer is disconnected", "transferHost")
                return
            prev = room.host_peer_id
            room.host_peer_id = target_id
            room.epoch += 1
            epoch = room.epoch

        await self._broadcast_room(room, {
            "type": "hostChanged",
            "sessionId": sid,
            "previousHostPeerId": prev,
            "hostPeerId": target_id,
            "epoch": epoch,
        })
        await self._emit_eligibility(room)

    async def _on_leave(self, ws: WebSocket, _msg: dict[str, Any], ctx: dict[str, str | None]) -> None:
        sid, pid = ctx.get("sessionId"), ctx.get("peerId")
        if not sid or not pid:
            await self._send_error(ws, ERR_NOT_IN_ROOM, "Not in a room", "leave")
            return
        await self._remove_peer(sid, pid, reason="left")
        ctx["sessionId"] = None
        ctx["peerId"] = None
        await self._send_safe(ws, {"type": "left", "sessionId": sid, "reason": "left"})

    async def _on_end_session(self, ws: WebSocket, _msg: dict[str, Any], ctx: dict[str, str | None]) -> None:
        sid, pid = ctx.get("sessionId"), ctx.get("peerId")
        if not sid or not pid or sid not in self._rooms:
            await self._send_error(ws, ERR_NOT_IN_ROOM, "Not in a room", "endSession")
            return
        async with self._lock:
            room = self._rooms.get(sid)
            if room is None:
                return
            if room.host_peer_id != pid:
                await self._send_error(ws, ERR_NOT_HOST, "Only host can end session", "endSession")
                return
            self._rooms.pop(sid, None)
        await self._broadcast_room(room, {"type": "ended", "sessionId": sid, "reason": "host_ended"})
        ctx["sessionId"] = None
        ctx["peerId"] = None

    async def _remove_peer(self, sid: str, pid: str, reason: str) -> None:
        new_host: tuple[str, str, int] | None = None
        room: RelayRoom | None = None
        async with self._lock:
            room = self._rooms.get(sid)
            if room is None:
                return
            room.peers.pop(pid, None)
            if not room.peers:
                self._rooms.pop(sid, None)
                return
            if room.host_peer_id == pid:
                replacement = next(iter(room.peers.keys()))
                room.host_peer_id = replacement
                room.epoch += 1
                new_host = (pid, replacement, room.epoch)
        await self._broadcast_room(room, {"type": "peerLeft", "sessionId": sid, "peerId": pid, "reason": reason})
        if new_host is not None:
            await self._broadcast_room(room, {
                "type": "hostChanged",
                "sessionId": sid,
                "previousHostPeerId": new_host[0],
                "hostPeerId": new_host[1],
                "epoch": new_host[2],
            })
        await self._emit_eligibility(room)

    async def mark_disconnected(self, ctx: dict[str, str | None]) -> None:
        sid, pid = ctx.get("sessionId"), ctx.get("peerId")
        if not sid or not pid:
            return
        async with self._lock:
            room = self._rooms.get(sid)
            if room is None:
                return
            peer = room.peers.get(pid)
            if peer is None:
                return
            peer.connected = False
            peer.websocket = None
        await self._emit_eligibility(room)

    def get_room(self, sid: str) -> RelayRoom | None:
        return self._rooms.get(sid.upper())


def _hub(state: Any) -> WatchPartyRelayV2Hub:
    existing = getattr(state, "_watch_party_relay_v2", None)
    if not isinstance(existing, WatchPartyRelayV2Hub):
        existing = WatchPartyRelayV2Hub()
        state._watch_party_relay_v2 = existing
    return existing


def build_watch_party_relay_router(state: Any) -> APIRouter:
    router = APIRouter()

    async def _serve(websocket: WebSocket) -> None:
        await websocket.accept()
        hub = _hub(state)
        ctx: dict[str, str | None] = {"sessionId": None, "peerId": None}
        try:
            while True:
                data = await websocket.receive_text()
                await hub.handle_frame(websocket, data, ctx)
        except WebSocketDisconnect:
            await hub.mark_disconnected(ctx)

    @router.websocket("/v2/relay")
    async def relay_v2(websocket: WebSocket) -> None:
        await _serve(websocket)

    @router.websocket("/api/ws/watch-party/v2")
    async def relay_v2_alias(websocket: WebSocket) -> None:
        await _serve(websocket)

    return router
