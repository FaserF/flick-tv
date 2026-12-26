"""Assistant preferences, household facts, and device-to-HA-room bindings."""

from __future__ import annotations

import asyncio
import logging
import os
import time
from typing import Any

from aiohttp import web

from .auth import is_allowed, request_user
from .config import ALLOWED_USER_ID, DATA_DIR
from .live_sync import publish_sync_event
from .pg_state import read_namespace_map, register_state_file, write_namespace_map
from .upstream import upstream

log = logging.getLogger("hub.assistant_context")
assistant_context_routes = web.RouteTableDef()

CONTEXT_NAMESPACE = "assistant_context"
CONTEXT_FILE = os.path.join(DATA_DIR, "assistant_context.json")
register_state_file(CONTEXT_NAMESPACE, CONTEXT_FILE)

DEFAULT_PREFERENCES: dict[str, Any] = {
    "assistant_name": "Hermes",
    "response_language": "de",
    "temperature_unit": "C",
    "time_format": "24h",
    "timezone": "Europe/Berlin",
    "voice_continuation_enabled": True,
    "voice_continuation_seconds": 8,
    "transcript_retention_hours": 6,
}

_HA_AREAS_CACHE: tuple[float, list[dict[str, str]]] = (0.0, [])
_HA_AREAS_TTL_SEC = 120.0


def _default_uid() -> str:
    return ALLOWED_USER_ID.split(",")[0].strip() if ALLOWED_USER_ID else "default"


def _load_store() -> dict[str, Any]:
    data = read_namespace_map(CONTEXT_NAMESPACE, CONTEXT_FILE)
    return data if isinstance(data, dict) else {}


def _save_store(data: dict[str, Any]) -> None:
    write_namespace_map(CONTEXT_NAMESPACE, CONTEXT_FILE, data)


def get_assistant_context(user_id: str | None = None) -> dict[str, Any]:
    """Return normalized preferences, household_facts, and device_rooms for [user_id]."""
    uid = str(user_id or _default_uid())
    store = _load_store()
    raw = store.get(uid) if isinstance(store.get(uid), dict) else {}

    raw_prefs = raw.get("preferences") if isinstance(raw.get("preferences"), dict) else {}
    prefs = {**DEFAULT_PREFERENCES}
    for k, default_val in DEFAULT_PREFERENCES.items():
        if k in raw_prefs and raw_prefs[k] is not None:
            if isinstance(default_val, bool):
                prefs[k] = bool(raw_prefs[k])
            elif isinstance(default_val, int):
                try:
                    prefs[k] = int(raw_prefs[k])
                except (TypeError, ValueError):
                    prefs[k] = default_val
            else:
                val = str(raw_prefs[k]).strip()
                if val:
                    prefs[k] = val
    prefs["voice_continuation_seconds"] = max(2, min(30, int(prefs["voice_continuation_seconds"])))
    prefs["transcript_retention_hours"] = max(0, min(720, int(prefs["transcript_retention_hours"])))

    raw_facts = raw.get("household_facts")
    if isinstance(raw_facts, list):
        facts = [str(f).strip() for f in raw_facts if str(f).strip()]
    elif isinstance(raw_facts, str):
        facts = [line.strip() for line in raw_facts.splitlines() if line.strip()]
    else:
        facts = []

    raw_rooms = raw.get("device_rooms") if isinstance(raw.get("device_rooms"), dict) else {}
    device_rooms: dict[str, dict[str, str]] = {}
    for dev_id, room_cfg in raw_rooms.items():
        if not isinstance(room_cfg, dict):
            continue
        area_name = str(room_cfg.get("area_name") or "").strip()
        area_id = str(room_cfg.get("area_id") or "").strip()
        if area_name or area_id:
            device_rooms[str(dev_id).strip()] = {
                "area_id": area_id or area_name.lower().replace(" ", "_"),
                "area_name": area_name or area_id,
                "default_speaker_entity": str(room_cfg.get("default_speaker_entity") or "").strip(),
            }

    return {
        "user_id": uid,
        "preferences": prefs,
        "household_facts": facts[:50],
        "device_rooms": device_rooms,
        "updated_at": raw.get("updated_at", 0),
    }


def update_assistant_context(user_id: str | None, patch: dict[str, Any]) -> dict[str, Any]:
    """Update preferences, household_facts, or device_rooms and persist."""
    uid = str(user_id or _default_uid())
    current = get_assistant_context(uid)
    prefs = dict(current["preferences"])
    facts = list(current["household_facts"])
    device_rooms = dict(current["device_rooms"])

    if isinstance(patch.get("preferences"), dict):
        for k, v in patch["preferences"].items():
            if k in DEFAULT_PREFERENCES and v is not None:
                prefs[k] = v

    if "household_facts" in patch:
        raw_facts = patch["household_facts"]
        if isinstance(raw_facts, list):
            facts = [str(f).strip() for f in raw_facts if str(f).strip()][:50]
        elif isinstance(raw_facts, str):
            facts = [line.strip() for line in raw_facts.splitlines() if line.strip()][:50]

    if isinstance(patch.get("device_rooms"), dict):
        for dev_id, room_cfg in patch["device_rooms"].items():
            key = str(dev_id).strip()
            if not key:
                continue
            if room_cfg is None or room_cfg == {}:
                device_rooms.pop(key, None)
            elif isinstance(room_cfg, dict):
                area_name = str(room_cfg.get("area_name") or "").strip()
                area_id = str(room_cfg.get("area_id") or "").strip()
                if not area_name and not area_id:
                    device_rooms.pop(key, None)
                else:
                    device_rooms[key] = {
                        "area_id": area_id or area_name.lower().replace(" ", "_"),
                        "area_name": area_name or area_id,
                        "default_speaker_entity": str(room_cfg.get("default_speaker_entity") or "").strip(),
                    }

    store = _load_store()
    store[uid] = {
        "preferences": prefs,
        "household_facts": facts,
        "device_rooms": device_rooms,
        "updated_at": int(time.time()),
    }
    _save_store(store)
    updated = get_assistant_context(uid)
    try:
        loop = asyncio.get_running_loop()
        loop.create_task(publish_sync_event(uid, "assistant.context_updated", updated))
    except RuntimeError:
        pass
    except Exception as exc:
        log.debug("assistant.context_updated sync publish skipped: %s", exc)
    return updated


def get_device_room(user_id: str | None = None, device_id: str | None = None) -> dict[str, str]:
    """Return bound HA area metadata for [device_id], or empty dict if unbound."""
    dev = str(device_id or "").strip()
    if not dev:
        return {}
    ctx = get_assistant_context(user_id)
    rooms = ctx.get("device_rooms", {})
    if dev in rooms:
        return rooms[dev]
    for k, v in rooms.items():
        if k.lower() == dev.lower():
            return v
    return {}


def build_assistant_system_clause(user_id: str | None = None, device_id: str | None = None) -> str:
    """Build a compact system-prompt clause with preferences, room binding, and household facts."""
    ctx = get_assistant_context(user_id)
    prefs = ctx["preferences"]
    parts = [
        f"Assistant Name: {prefs['assistant_name']}.",
        f"Units: °{prefs['temperature_unit']}, Time: {prefs['time_format']}, Timezone: {prefs['timezone']}.",
    ]
    room = get_device_room(user_id, device_id)
    if room.get("area_name"):
        parts.append(
            f"Current Device Room (Home Assistant Area): {room['area_name']} "
            f"(default to this room for implicit smart-home commands)."
        )
    facts = ctx.get("household_facts") or []
    if facts:
        parts.append("Household Facts: " + "; ".join(facts[:15]))
    return " ".join(parts)


async def fetch_ha_areas() -> list[dict[str, str]]:
    """Fetch Home Assistant areas via MCPHub with short TTL cache."""
    global _HA_AREAS_CACHE
    now = time.time()
    if now - _HA_AREAS_CACHE[0] < _HA_AREAS_TTL_SEC and _HA_AREAS_CACHE[1]:
        return _HA_AREAS_CACHE[1]

    areas: list[dict[str, str]] = []
    try:
        res = await upstream.mcphub_call_tool("home-assistant", "ha_list_floors_areas", {})
        if isinstance(res, dict):
            raw_areas = res.get("areas") or res.get("items") or []
            if isinstance(raw_areas, list):
                for a in raw_areas:
                    if isinstance(a, dict) and (a.get("area_id") or a.get("name")):
                        areas.append(
                            {
                                "area_id": str(a.get("area_id") or a.get("id") or a.get("name")),
                                "name": str(a.get("name") or a.get("area_id")),
                            }
                        )
        elif isinstance(res, list):
            for a in res:
                if isinstance(a, dict) and (a.get("area_id") or a.get("name")):
                    areas.append(
                        {
                            "area_id": str(a.get("area_id") or a.get("id") or a.get("name")),
                            "name": str(a.get("name") or a.get("area_id")),
                        }
                    )
    except Exception as exc:
        log.debug("HA areas fetch failed: %s", exc)

    if areas:
        _HA_AREAS_CACHE = (now, areas)
    return areas or _HA_AREAS_CACHE[1]


@assistant_context_routes.get("/api/v1/assistant/context")
async def api_get_assistant_context(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not is_allowed(uid):
        return web.json_response({"error": "unauthorized"}, status=401)
    ctx = get_assistant_context(uid or _default_uid())
    areas = await fetch_ha_areas()
    return web.json_response({"ok": True, **ctx, "ha_areas": areas})


@assistant_context_routes.put("/api/v1/assistant/context")
async def api_put_assistant_context(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not is_allowed(uid):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object expected"}, status=400)
    updated = update_assistant_context(uid or _default_uid(), body)
    return web.json_response({"ok": True, **updated})
