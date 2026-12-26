# SPDX-License-Identifier: GPL-3.0-only
"""Real-time 5-digit room-code Host/Join WebSocket manager for NexScore multiplayer."""

from __future__ import annotations

import logging
import re
import secrets
import time
from dataclasses import dataclass, field
from typing import Any

from fastapi import WebSocket

_LOGGER = logging.getLogger("nexscore.rooms")
_ROOM_CODE_RE = re.compile(r"^\d{5}$")

ROOM_TTL_MS = 4 * 60 * 60 * 1000
MAX_ROOMS = 500
MAX_PLAYERS_PER_ROOM = 32
MAX_ROOM_EVENTS = 50


def _now_ms() -> int:
    return int(time.time() * 1000)


def normalize_room_code(code: str) -> str:
    """Validate and return a 5-digit numeric room code."""
    cleaned = str(code or "").strip()
    if not _ROOM_CODE_RE.match(cleaned):
        return ""
    return cleaned


@dataclass
class PlayerEntry:
    """Participant metadata inside a NexScore multiplayer room."""

    id: str
    name: str
    is_host: bool = False
    joined_at_ms: int = field(default_factory=_now_ms)
    last_seen_ms: int = field(default_factory=_now_ms)
    connected: bool = False

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "name": self.name,
            "is_host": self.is_host,
            "joined_at_ms": self.joined_at_ms,
            "last_seen_ms": self.last_seen_ms,
            "connected": self.connected,
        }


@dataclass
class Room:
    """In-memory state container for a single 5-digit NexScore room."""

    code: str
    game_type: str
    host_id: str
    host_name: str
    created_at_ms: int = field(default_factory=_now_ms)
    updated_at_ms: int = field(default_factory=_now_ms)
    state: dict[str, Any] = field(default_factory=dict)
    players: dict[str, PlayerEntry] = field(default_factory=dict)
    events: list[dict[str, Any]] = field(default_factory=list)
    sockets: dict[WebSocket, str] = field(default_factory=dict)

    def to_dict(self, *, include_events: bool = True) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "code": self.code,
            "game_type": self.game_type,
            "host_id": self.host_id,
            "host_name": self.host_name,
            "created_at_ms": self.created_at_ms,
            "updated_at_ms": self.updated_at_ms,
            "state": dict(self.state),
            "players": [p.to_dict() for p in self.players.values()],
            "player_count": len(self.players),
            "connected_count": len(self.sockets),
        }
        if include_events:
            payload["events"] = list(self.events)
        return payload


class NexScoreRoomManager:
    """Manages Host/Join rooms, players, WebSocket fan-out, and stale room cleanup."""

    def __init__(self, *, ttl_ms: int = ROOM_TTL_MS, max_rooms: int = MAX_ROOMS) -> None:
        self._ttl_ms = max(1_000, int(ttl_ms))
        self._max_rooms = max(1, int(max_rooms))
        self._rooms: dict[str, Room] = {}

    @property
    def active_room_count(self) -> int:
        self.cleanup_stale()
        return len(self._rooms)

    def cleanup_stale(self, now_ms: int | None = None) -> int:
        """Delete idle rooms with no active WebSocket connections older than ``ttl_ms``."""
        ts = now_ms if now_ms is not None else _now_ms()
        stale_codes = [
            code
            for code, room in self._rooms.items()
            if not room.sockets and (ts - room.updated_at_ms) > self._ttl_ms
        ]
        for code in stale_codes:
            self._rooms.pop(code, None)
        return len(stale_codes)

    def _allocate_code(self) -> str:
        for _ in range(100):
            candidate = f"{10000 + secrets.randbelow(90000):05d}"
            if candidate not in self._rooms:
                return candidate
        raise RuntimeError("Unable to allocate unique 5-digit NexScore room code")

    def create_room(
        self,
        *,
        game_type: str,
        host_name: str,
        host_id: str | None = None,
        initial_state: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        """Create a new 5-digit numeric room and register the host player."""
        self.cleanup_stale()
        if len(self._rooms) >= self._max_rooms:
            oldest_code = min(
                (c for c, r in self._rooms.items() if not r.sockets),
                key=lambda c: self._rooms[c].updated_at_ms,
                default=None,
            )
            if oldest_code is None:
                raise RuntimeError("Maximum active NexScore rooms reached")
            self._rooms.pop(oldest_code, None)

        code = self._allocate_code()
        resolved_host_id = (str(host_id or "").strip() or f"p_{secrets.token_hex(6)}")[:64]
        resolved_host_name = (str(host_name or "").strip() or "Host")[:64]
        resolved_game = (str(game_type or "").strip().lower() or "generic")[:64]
        now = _now_ms()
        host = PlayerEntry(
            id=resolved_host_id,
            name=resolved_host_name,
            is_host=True,
            joined_at_ms=now,
            last_seen_ms=now,
            connected=False,
        )
        room = Room(
            code=code,
            game_type=resolved_game,
            host_id=resolved_host_id,
            host_name=resolved_host_name,
            created_at_ms=now,
            updated_at_ms=now,
            state=dict(initial_state) if isinstance(initial_state, dict) else {},
            players={resolved_host_id: host},
        )
        self._rooms[code] = room
        return room.to_dict()

    def get_room(self, code: str) -> dict[str, Any] | None:
        """Return serialized room state if the 5-digit code exists."""
        self.cleanup_stale()
        norm = normalize_room_code(code)
        room = self._rooms.get(norm)
        return room.to_dict() if room is not None else None

    def join_room(
        self,
        code: str,
        *,
        player_name: str,
        player_id: str | None = None,
    ) -> tuple[dict[str, Any], dict[str, Any]] | None:
        """Add or refresh a player inside an existing room; returns ``(room_dict, player_dict)``."""
        self.cleanup_stale()
        norm = normalize_room_code(code)
        room = self._rooms.get(norm)
        if room is None:
            return None
        resolved_id = (str(player_id or "").strip() or f"p_{secrets.token_hex(6)}")[:64]
        resolved_name = (str(player_name or "").strip() or "Player")[:64]
        now = _now_ms()
        existing = room.players.get(resolved_id)
        if existing is None:
            if len(room.players) >= MAX_PLAYERS_PER_ROOM:
                raise ValueError("Room is full")
            entry = PlayerEntry(
                id=resolved_id,
                name=resolved_name,
                is_host=(resolved_id == room.host_id),
                joined_at_ms=now,
                last_seen_ms=now,
                connected=False,
            )
            room.players[resolved_id] = entry
        else:
            existing.name = resolved_name
            existing.last_seen_ms = now
            entry = existing
        room.updated_at_ms = now
        return room.to_dict(), entry.to_dict()

    def register_ws(
        self,
        code: str,
        ws: WebSocket,
        *,
        player_id: str | None = None,
        player_name: str = "Player",
    ) -> tuple[dict[str, Any], dict[str, Any]] | None:
        """Attach a WebSocket connection to a room and mark the player connected."""
        joined = self.join_room(code, player_name=player_name, player_id=player_id)
        if joined is None:
            return None
        _, player_dict = joined
        room = self._rooms[normalize_room_code(code)]
        pid = player_dict["id"]
        room.sockets[ws] = pid
        room.players[pid].connected = True
        room.players[pid].last_seen_ms = _now_ms()
        room.updated_at_ms = _now_ms()
        return room.to_dict(), room.players[pid].to_dict()

    def unregister_ws(self, code: str, ws: WebSocket) -> dict[str, Any] | None:
        """Detach a WebSocket connection and update the player's connected status."""
        norm = normalize_room_code(code)
        room = self._rooms.get(norm)
        if room is None:
            return None
        pid = room.sockets.pop(ws, None)
        if pid is None:
            return None
        entry = room.players.get(pid)
        if entry is not None:
            entry.connected = any(bound_pid == pid for bound_pid in room.sockets.values())
            entry.last_seen_ms = _now_ms()
            room.updated_at_ms = _now_ms()
            return entry.to_dict()
        return None

    def update_state(
        self,
        code: str,
        patch: dict[str, Any],
        *,
        replace: bool = False,
        sender_id: str = "",
    ) -> dict[str, Any] | None:
        """Merge or replace the room's shared state dictionary."""
        norm = normalize_room_code(code)
        room = self._rooms.get(norm)
        if room is None:
            return None
        if replace:
            room.state = dict(patch)
        else:
            room.state.update(patch)
        room.updated_at_ms = _now_ms()
        return {
            "type": "state_updated",
            "code": room.code,
            "sender_id": sender_id,
            "replace": replace,
            "state": dict(room.state),
            "updated_at_ms": room.updated_at_ms,
        }

    def record_event(
        self,
        code: str,
        event_type: str,
        payload: dict[str, Any] | None = None,
        *,
        sender_id: str = "",
    ) -> dict[str, Any] | None:
        """Append a bounded room event and return the broadcast message envelope."""
        norm = normalize_room_code(code)
        room = self._rooms.get(norm)
        if room is None:
            return None
        now = _now_ms()
        envelope: dict[str, Any] = {
            "type": "event",
            "code": room.code,
            "event": (str(event_type or "").strip() or "custom")[:64],
            "sender_id": sender_id,
            "payload": dict(payload) if isinstance(payload, dict) else {},
            "ts_ms": now,
        }
        room.events.append(envelope)
        if len(room.events) > MAX_ROOM_EVENTS:
            del room.events[:-MAX_ROOM_EVENTS]
        room.updated_at_ms = now
        return envelope

    async def broadcast(
        self,
        code: str,
        message: dict[str, Any],
        *,
        exclude: WebSocket | None = None,
    ) -> int:
        """Fan out a JSON message to all connected sockets in the room."""
        norm = normalize_room_code(code)
        room = self._rooms.get(norm)
        if room is None:
            return 0
        sent = 0
        dead: list[WebSocket] = []
        for ws in list(room.sockets.keys()):
            if exclude is not None and ws is exclude:
                continue
            try:
                await ws.send_json(message)
                sent += 1
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Pruning dead NexScore WS in room %s (%s)", norm, type(exc).__name__)
                dead.append(ws)
        for ws in dead:
            self.unregister_ws(norm, ws)
        return sent

    def close_room(self, code: str) -> bool:
        """Remove a room immediately."""
        norm = normalize_room_code(code)
        return self._rooms.pop(norm, None) is not None
