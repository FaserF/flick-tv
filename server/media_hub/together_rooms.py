# SPDX-License-Identifier: GPL-3.0-only
"""Self-hosted Together Mode synchronized listening/watching rooms manager."""

from __future__ import annotations

import secrets
import time
from dataclasses import dataclass, field
from typing import Any

VALID_MEDIA_KINDS = frozenset({"music", "cinema", "youtube", "live_tv"})


@dataclass(slots=True)
class TogetherRoom:
    room_id: str
    host_user_id: str
    name: str
    queue_mode: str = "host_only"  # host_only | open_guest
    media_kind: str = "music"  # music | cinema | youtube | live_tv
    track_id: str = ""
    position_sec: float = 0.0
    playing: bool = False
    server_ts_ms: int = field(default_factory=lambda: int(time.time() * 1000))
    participants: set[str] = field(default_factory=set)
    reactions: list[dict[str, Any]] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return {
            "room_id": self.room_id,
            "host_user_id": self.host_user_id,
            "name": self.name,
            "queue_mode": self.queue_mode,
            "media_kind": self.media_kind,
            "track_id": self.track_id,
            "position_sec": self.position_sec,
            "playing": self.playing,
            "server_ts_ms": self.server_ts_ms,
            "participants": sorted(self.participants),
            "participant_count": len(self.participants),
            "invite_code": self.room_id,
        }


class TogetherRoomManager:
    """Manages active Together Mode rooms, RTT clock drift sync payloads, and reactions."""

    def __init__(self) -> None:
        self._rooms: dict[str, TogetherRoom] = {}
        self._sockets: dict[str, set[Any]] = {}

    def register_socket(self, room_id: str, websocket: Any) -> None:
        key = room_id.strip().upper()
        self._sockets.setdefault(key, set()).add(websocket)

    def unregister_socket(self, room_id: str, websocket: Any) -> None:
        key = room_id.strip().upper()
        bucket = self._sockets.get(key)
        if not bucket:
            return
        bucket.discard(websocket)
        if not bucket:
            self._sockets.pop(key, None)

    def get_room(self, room_id: str) -> TogetherRoom | None:
        return self._rooms.get(room_id.strip().upper())

    async def broadcast(self, room_id: str, payload: dict[str, Any]) -> None:
        key = room_id.strip().upper()
        sockets = list(self._sockets.get(key, ()))
        for ws in sockets:
            try:
                await ws.send_json(payload)
            except (RuntimeError, OSError):
                self.unregister_socket(key, ws)

    def create_room(
        self,
        host_user_id: str,
        name: str = "Listening Room",
        queue_mode: str = "open_guest",
        media_kind: str = "music",
        item_id: str = "",
    ) -> TogetherRoom:
        room_id = secrets.token_urlsafe(6).replace("-", "").replace("_", "")[:8].upper()
        while room_id in self._rooms:
            room_id = secrets.token_urlsafe(6).replace("-", "").replace("_", "")[:8].upper()
        norm_kind = media_kind if media_kind in VALID_MEDIA_KINDS else "music"
        room = TogetherRoom(
            room_id=room_id,
            host_user_id=host_user_id,
            name=name.strip() or "Listening Room",
            queue_mode=queue_mode if queue_mode in ("host_only", "open_guest") else "open_guest",
            media_kind=norm_kind,
            track_id=item_id.strip(),
            participants={host_user_id},
        )
        self._rooms[room_id] = room
        return room

    def join_room(self, room_id: str, user_id: str) -> TogetherRoom | None:
        room = self._rooms.get(room_id.strip().upper())
        if not room:
            return None
        room.participants.add(user_id)
        return room

    def leave_room(self, room_id: str, user_id: str) -> None:
        room = self._rooms.get(room_id.strip().upper())
        if not room:
            return
        room.participants.discard(user_id)
        if not room.participants:
            self._rooms.pop(room.room_id, None)

    def sync_state(
        self,
        room_id: str,
        *,
        track_id: str,
        position_sec: float,
        playing: bool,
        media_kind: str | None = None,
        client_ts_ms: int | None = None,
    ) -> dict[str, Any] | None:
        room = self._rooms.get(room_id.strip().upper())
        if not room:
            return None
        now_ms = int(time.time() * 1000)
        room.track_id = track_id
        room.position_sec = max(0.0, float(position_sec))
        room.playing = bool(playing)
        if media_kind and media_kind in VALID_MEDIA_KINDS:
            room.media_kind = media_kind
        room.server_ts_ms = now_ms
        data = room.to_dict()
        if client_ts_ms is not None:
            drift_ms = now_ms - int(client_ts_ms)
            data["client_ts_ms"] = int(client_ts_ms)
            data["clock_offset_ms"] = drift_ms
            data["rtt_estimate_ms"] = max(0, abs(drift_ms))
        return data

    def add_reaction(self, room_id: str, user_id: str, emoji: str) -> dict[str, Any] | None:
        room = self._rooms.get(room_id.strip().upper())
        if not room:
            return None
        event = {"user_id": user_id, "emoji": emoji[:8], "ts_ms": int(time.time() * 1000)}
        room.reactions.append(event)
        room.reactions = room.reactions[-30:]
        return event

    def list_rooms(self) -> list[dict[str, Any]]:
        return [r.to_dict() for r in self._rooms.values()]
