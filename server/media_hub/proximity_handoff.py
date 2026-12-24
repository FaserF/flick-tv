# SPDX-License-Identifier: GPL-3.0-only
"""Proximity-aware handoff engine driven by HA room, BLE, and Wi-Fi presence updates."""

from __future__ import annotations

import logging
import time
from typing import Any

from .handoff_models import (
    HandoffDispatchRequest,
    ProximityEvent,
    RoomAutoHandoffRule,
)

_LOGGER = logging.getLogger("media_hub.proximity_handoff")


def _norm_room(raw: str) -> str:
    return raw.strip().lower().replace(" ", "_")


class ProximityHandoffEngine:
    """Tracks user room transitions and emits suggestions or auto-switches playback."""

    def __init__(self) -> None:
        self._user_rooms: dict[str, dict[str, Any]] = {}
        self._rules: dict[str, RoomAutoHandoffRule] = {}
        self._last_trigger_ts: dict[str, float] = {}
        self._last_suggestion: dict[str, Any] | None = None

    def set_rule(self, rule: RoomAutoHandoffRule) -> dict[str, Any]:
        key = _norm_room(rule.room)
        normalized = rule.model_copy(update={"room": key})
        self._rules[key] = normalized
        return normalized.model_dump()

    def delete_rule(self, room: str) -> bool:
        return self._rules.pop(_norm_room(room), None) is not None

    def list_rules(self) -> list[dict[str, Any]]:
        return [r.model_dump() for r in self._rules.values()]

    def status(self) -> dict[str, Any]:
        return {
            "user_rooms": dict(self._user_rooms),
            "rules": self.list_rules(),
            "last_suggestion": self._last_suggestion,
        }

    async def process_event(
        self,
        event: ProximityEvent,
        *,
        playback_hub: Any,
        handoff_hub: Any,
        client_ip: str = "127.0.0.1",
    ) -> dict[str, Any]:
        """Record a room presence transition and emit suggestion or auto-dispatch."""
        room_key = _norm_room(event.room)
        prev = self._user_rooms.get(event.user_id)
        prev_room = prev.get("room") if isinstance(prev, dict) else None
        self._user_rooms[event.user_id] = {
            "room": room_key,
            "source": event.source,
            "confidence": event.confidence,
            "tracker_entity": event.tracker_entity,
            "ts_ms": event.ts_ms,
        }
        result: dict[str, Any] = {
            "ok": True,
            "user_id": event.user_id,
            "room": room_key,
            "previous_room": prev_room,
            "action": "recorded",
        }
        if prev_room == room_key:
            result["action"] = "unchanged_room"
            return result

        rule = self._rules.get(room_key)
        target_id = rule.primary_target_id if (rule and rule.enabled) else ""
        if not target_id:
            groups = await handoff_hub.list_targets(refresh=False)
            for group in groups:
                if _norm_room(str(group.get("room") or "")) == room_key:
                    target_id = str(group.get("preferred_target_id") or "")
                    break
        if not target_id:
            result["action"] = "no_room_target"
            return result

        if rule is not None and event.confidence < rule.min_confidence:
            result["action"] = "low_confidence"
            return result

        cooldown_key = f"{event.user_id}:{room_key}"
        now = time.monotonic()
        cooldown = rule.cooldown_seconds if rule is not None else 60
        last_ts = self._last_trigger_ts.get(cooldown_key, 0.0)
        if last_ts and (now - last_ts) < cooldown:
            result["action"] = "cooldown_active"
            return result

        snap = playback_hub.snapshot() if playback_hub is not None else {}
        active_source = str(snap.get("active_device_id") or "")
        is_active = snap.get("state") == "playing" or any(
            bool(d.get("is_playing")) for d in (snap.get("devices") or []) if isinstance(d, dict)
        )
        if not is_active and not snap.get("track"):
            result["action"] = "no_active_playback"
            return result
        if active_source and active_source == target_id:
            result["action"] = "already_on_target"
            return result

        self._last_trigger_ts[cooldown_key] = now
        if rule is not None and rule.auto_switch:
            req = HandoffDispatchRequest(
                target_id=target_id,
                source_device=active_source,
                room_id=room_key,
                client_ip=client_ip,
            )
            dispatched = await handoff_hub.dispatch(
                req,
                user_id=event.user_id,
                base_url="",
            )
            result["action"] = "auto_switched"
            result["handoff"] = dispatched
            return result

        suggestion = {
            "user_id": event.user_id,
            "room": room_key,
            "target_id": target_id,
            "source_device": active_source,
            "track": snap.get("track"),
            "position_ms": int(snap.get("position_ms") or 0),
            "confidence": event.confidence,
            "source": event.source,
            "ts_ms": event.ts_ms,
        }
        self._last_suggestion = suggestion
        if playback_hub is not None and hasattr(playback_hub, "broadcast_event"):
            sent = await playback_hub.broadcast_event("proximity_suggestion", {"suggestion": suggestion})
            result["ws_broadcast_clients"] = sent
        result["action"] = "suggested"
        result["suggestion"] = suggestion
        _LOGGER.debug("Emitted proximity_suggestion for %s -> %s (%s)", event.user_id, room_key, target_id)
        return result
