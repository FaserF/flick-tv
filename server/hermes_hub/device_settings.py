"""Schema-driven cross-device Settings Shadow for live & offline remote configuration."""

from __future__ import annotations

import logging
import os
import time
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import DATA_DIR
from .live_sync import get_sync_deltas, publish_sync_event
from .pairing import list_paired_devices
from .pg_state import read_namespace_map, register_state_file, write_namespace_map
from .users import has_perm

log = logging.getLogger("hub.device_settings")
device_settings_routes = web.RouteTableDef()

SHADOW_NAMESPACE = "device_settings_shadow"
SHADOW_FILE = os.path.join(DATA_DIR, "device_settings_shadow.json")
register_state_file(SHADOW_NAMESPACE, SHADOW_FILE)


def _load_shadows() -> dict[str, dict[str, Any]]:
    data = read_namespace_map(SHADOW_NAMESPACE, SHADOW_FILE)
    return data if isinstance(data, dict) else {}


def _save_shadows(data: dict[str, dict[str, Any]]) -> None:
    write_namespace_map(SHADOW_NAMESPACE, SHADOW_FILE, data)


def _is_device_online(user_id: str, device_id: str) -> bool:
    deltas = get_sync_deltas(user_id, since_seq=0)
    for p in deltas.get("presence", []):
        if str(p.get("device_id")) == device_id and p.get("foreground"):
            return True
    from .mobile_link import _WS_CONNECTIONS

    ws = _WS_CONNECTIONS.get(device_id)
    return ws is not None and not ws.closed


def _assert_device_owner(user_id: str, device_id: str) -> bool:
    if has_perm(user_id, "manage_users"):
        return True
    devices = list_paired_devices(user_id, include_all=False)
    if any(d.get("device_id") == device_id and not d.get("revoked") for d in devices):
        return True
    shadows = _load_shadows()
    existing = shadows.get(device_id)
    if isinstance(existing, dict):
        return str(existing.get("user_id") or "") == str(user_id)
    return device_id.startswith(("android-", "androidTv-", "windows-", "linux-", "macos-", "web-", f"user_{user_id}"))


@device_settings_routes.get("/api/v1/devices")
async def api_list_user_devices(request: web.Request) -> web.Response:
    """List paired devices owned by the requesting user enriched with live online status."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    is_admin = has_perm(uid, "manage_users")
    paired = list_paired_devices(uid, include_all=is_admin)
    presence_map = {str(p.get("device_id")): p for p in get_sync_deltas(uid, 0).get("presence", [])}
    out = []
    for dev in paired:
        if dev.get("revoked"):
            continue
        did = str(dev.get("device_id"))
        pres = presence_map.get(did, {})
        out.append(
            {
                **dev,
                "online": _is_device_online(uid, did),
                "foreground": bool(pres.get("foreground", False)),
                "battery_saver": bool(pres.get("battery_saver", False)),
                "last_active_ts": pres.get("last_active_ts", dev.get("last_seen", 0)),
            }
        )
    return web.json_response({"ok": True, "devices": out})


@device_settings_routes.put("/api/v1/devices/{device_id}/schema")
async def api_register_device_schema(request: web.Request) -> web.Response:
    """Register a device's self-describing settings schema and current reported values."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    device_id = request.match_info["device_id"]
    if not _assert_device_owner(uid, device_id):
        return web.json_response({"error": "forbidden"}, status=403)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)

    shadows = _load_shadows()
    cur = shadows.get(device_id, {"user_id": uid, "schema": {}, "reported": {}, "desired": {}, "pending_sync": False})
    cur["user_id"] = uid
    if isinstance(body.get("schema"), dict):
        cur["schema"] = body["schema"]
    if isinstance(body.get("reported"), dict):
        cur["reported"].update(body["reported"])
    cur["online_only"] = bool(body.get("online_only", cur.get("online_only", False)))
    cur["updated_at"] = int(time.time())
    shadows[device_id] = cur
    _save_shadows(shadows)
    return web.json_response({"ok": True, "shadow": cur})


@device_settings_routes.get("/api/v1/devices/{device_id}/settings")
async def api_get_device_settings(request: web.Request) -> web.Response:
    """Retrieve schema, reported state, desired state, and online status for any authorized device."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    device_id = request.match_info["device_id"]
    if not _assert_device_owner(uid, device_id):
        return web.json_response({"error": "forbidden"}, status=403)

    shadows = _load_shadows()
    cur = shadows.get(
        device_id,
        {
            "user_id": uid,
            "schema": {
                "groups": [
                    {
                        "id": "general",
                        "title": "General",
                        "fields": [
                            {
                                "key": "theme_mode",
                                "type": "select",
                                "options": ["dark", "oled", "light", "telegramAdaptive"],
                                "default": "dark",
                            },
                            {"key": "locale", "type": "select", "options": ["en", "de"], "default": "en"},
                            {
                                "key": "energy_profile",
                                "type": "select",
                                "options": ["balanced", "powerSaver", "performance"],
                                "default": "balanced",
                            },
                        ],
                    }
                ]
            },
            "reported": {},
            "desired": {},
            "pending_sync": False,
            "online_only": False,
        },
    )
    return web.json_response(
        {
            "ok": True,
            "device_id": device_id,
            "online": _is_device_online(uid, device_id),
            **cur,
        }
    )


@device_settings_routes.patch("/api/v1/devices/{device_id}/settings")
async def api_patch_device_settings(request: web.Request) -> web.Response:
    """Mutate desired settings for a target device from any authorized device of the same user."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    device_id = request.match_info["device_id"]
    if not _assert_device_owner(uid, device_id):
        return web.json_response({"error": "forbidden"}, status=403)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)

    patch = body.get("desired") if isinstance(body.get("desired"), dict) else body
    if not isinstance(patch, dict) or not patch:
        return web.json_response({"error": "settings patch object required"}, status=400)

    online = _is_device_online(uid, device_id)
    shadows = _load_shadows()
    cur = shadows.get(device_id, {"user_id": uid, "schema": {}, "reported": {}, "desired": {}, "online_only": False})
    require_online = bool(body.get("online_only", cur.get("online_only", False)))
    if require_online and not online:
        return web.json_response({"error": "device_offline", "device_id": device_id}, status=409)

    cur.setdefault("desired", {}).update(patch)
    cur["pending_sync"] = not online
    cur["updated_at"] = int(time.time())
    shadows[device_id] = cur
    _save_shadows(shadows)

    origin = str(request.get("auth_device_id") or "hub-ui")
    await publish_sync_event(
        uid,
        "device.settings_desired",
        {"device_id": device_id, "desired": cur["desired"], "patch": patch},
        origin_device_id=origin,
    )
    return web.json_response({"ok": True, "device_id": device_id, "online": online, "shadow": cur})


@device_settings_routes.post("/api/v1/devices/{device_id}/reported")
async def api_ack_device_reported(request: web.Request) -> web.Response:
    """Acknowledge applied settings from the target device and notify other open clients."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    device_id = request.match_info["device_id"]
    if not _assert_device_owner(uid, device_id):
        return web.json_response({"error": "forbidden"}, status=403)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)

    reported = body.get("reported") if isinstance(body.get("reported"), dict) else body
    shadows = _load_shadows()
    cur = shadows.get(device_id, {"user_id": uid, "schema": {}, "reported": {}, "desired": {}})
    cur.setdefault("reported", {}).update(reported)
    cur["pending_sync"] = False
    cur["updated_at"] = int(time.time())
    shadows[device_id] = cur
    _save_shadows(shadows)

    await publish_sync_event(
        uid,
        "device.settings_reported",
        {"device_id": device_id, "reported": cur["reported"]},
        origin_device_id=device_id,
    )
    return web.json_response({"ok": True, "shadow": cur})
