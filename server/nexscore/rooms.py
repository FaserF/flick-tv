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
    version: int = 1
    locked_clients: list[str] = field(default_factory=list)
    state: dict[str, Any] = field(default_factory=dict)
    players: dict[str, PlayerEntry] = field(default_factory=dict)
    events: list[dict[str, Any]] = field(default_factory=list)
    sockets: dict[WebSocket, str] = field(default_factory=dict)

    def to_summary(self) -> dict[str, Any]:
        return {
            "code": self.code,
            "game_id": self.game_type,
            "game_type": self.game_type,
            "host_id": self.host_id,
            "host_name": self.host_name,
            "player_count": len(self.players),
            "connected_count": len(self.sockets),
            "version": self.version,
            "updated_at_ms": self.updated_at_ms,
        }

    def to_dict(self, *, include_events: bool = True) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "code": self.code,
            "game_type": self.game_type,
            "game_id": self.game_type,
            "host_id": self.host_id,
            "host_name": self.host_name,
            "version": self.version,
            "locked_clients": list(self.locked_clients),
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
        locked_clients: list[str] | None = None,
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
        locked = [str(c).strip()[:64] for c in (locked_clients or []) if str(c).strip()]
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
            version=1,
            locked_clients=locked,
            state=dict(initial_state) if isinstance(initial_state, dict) else {},
            players={resolved_host_id: host},
        )
        self._rooms[code] = room
        return room.to_dict()

    def list_rooms(self) -> list[dict[str, Any]]:
        """List active public room summaries sorted by most recently updated."""
        self.cleanup_stale()
        summaries = [room.to_summary() for room in self._rooms.values()]
        summaries.sort(key=lambda item: (-int(item["updated_at_ms"]), str(item["code"])))
        return summaries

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
        game_id: str | None = None,
        version: int | None = None,
        locked_clients: list[str] | None = None,
    ) -> dict[str, Any] | None:
        """Merge or replace the room's shared SyncEngine state envelope."""
        norm = normalize_room_code(code)
        room = self._rooms.get(norm)
        if room is None:
            return None
        if replace:
            room.state = dict(patch)
        else:
            room.state.update(patch)
        if game_id is not None and str(game_id).strip():
            room.game_type = str(game_id).strip().lower()[:64]
        if locked_clients is not None:
            room.locked_clients = [str(c).strip()[:64] for c in locked_clients if str(c).strip()]
        if version is not None:
            try:
                room.version = max(room.version + 1, int(version))
            except (TypeError, ValueError):
                room.version += 1
        else:
            room.version += 1
        room.updated_at_ms = _now_ms()
        return {
            "type": "state_updated",
            "code": room.code,
            "game_id": room.game_type,
            "host_id": room.host_id,
            "sender_id": sender_id,
            "version": room.version,
            "locked_clients": list(room.locked_clients),
            "replace": replace,
            "state": dict(room.state),
            "updated_at_ms": room.updated_at_ms,
        }

    def claim_sudoku_cell(
        self,
        code: str,
        *,
        cell: str | int | None = None,
        row: int | None = None,
        col: int | None = None,
        value: Any = None,
        player_id: str = "",
        release: bool = False,
    ) -> dict[str, Any] | None:
        """Apply a Co-op Sudoku per-cell claim or value update on a room."""
        norm = normalize_room_code(code)
        room = self._rooms.get(norm)
        if room is None:
            return None

        if cell is not None and str(cell).strip() != "":
            cell_key = str(cell).strip()[:16]
        elif row is not None and col is not None:
            cell_key = f"{int(row)},{int(col)}"
        else:
            return None

        claims = room.state.get("sudoku_claims")
        if not isinstance(claims, dict):
            claims = {}
        else:
            claims = dict(claims)

        existing = claims.get(cell_key)
        existing_owner = str(existing.get("player_id") or "") if isinstance(existing, dict) else ""
        now = _now_ms()
        accepted = True

        if release:
            if existing_owner in ("", player_id) or player_id == room.host_id:
                claims.pop(cell_key, None)
            else:
                accepted = False
        elif existing_owner and existing_owner != player_id and player_id != room.host_id:
            accepted = False
        else:
            claims[cell_key] = {
                "player_id": player_id,
                "value": value,
                "updated_at_ms": now,
            }

        if accepted:
            room.state["sudoku_claims"] = claims
            room.version += 1
            room.updated_at_ms = now

        return {
            "type": "sudoku_cell_claim",
            "code": room.code,
            "game_id": room.game_type,
            "host_id": room.host_id,
            "version": room.version,
            "locked_clients": list(room.locked_clients),
            "cell": cell_key,
            "row": row,
            "col": col,
            "player_id": player_id,
            "value": value,
            "release": release,
            "accepted": accepted,
            "owner": existing_owner if not accepted else ("" if release else player_id),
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
            "game_id": room.game_type,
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
