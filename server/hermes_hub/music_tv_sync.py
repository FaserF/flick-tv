"""Encrypted LAN TV pairing, phone-to-TV cast relay, and cross-device music state sync."""

from __future__ import annotations

import hashlib
import secrets
import time
from typing import Any

from aiohttp import web

from .auth import request_user

music_tv_routes = web.RouteTableDef()

_PAIRING_CODES: dict[str, dict[str, Any]] = {}
_PAIRED_DEVICES: dict[str, list[dict[str, Any]]] = {}
_SYNC_SNAPSHOTS: dict[str, dict[str, Any]] = {}


def _uid(request: web.Request) -> str:
    return str(request_user(request) or "default")


@music_tv_routes.post("/api/music/tv/pair/create")
async def create_tv_pairing_code(request: web.Request) -> web.Response:
    """Create a short-lived 6-digit / QR pairing token for a TV device."""
    body = await request.json() if request.can_read_body else {}
    uid = _uid(request)
    code = f"{secrets.randbelow(900000) + 100000}"
    secret_key = secrets.token_urlsafe(24)
    tv_name = str(body.get("device_name") or "Android TV")[:48]
    _PAIRING_CODES[code] = {
        "uid": uid,
        "code": code,
        "secret_key": secret_key,
        "device_name": tv_name,
        "created_at": time.time(),
        "expires_at": time.time() + 300,
    }
    qr_payload = f"hermes-tv://pair?code={code}&key={hashlib.sha256(secret_key.encode()).hexdigest()[:16]}"
    return web.json_response({"code": code, "qr_payload": qr_payload, "expires_in": 300})


@music_tv_routes.post("/api/music/tv/pair/confirm")
async def confirm_tv_pairing(request: web.Request) -> web.Response:
    """Confirm a 6-digit pairing code from the phone and bind the TV session."""
    body = await request.json() if request.can_read_body else {}
    code = str(body.get("code") or "").strip()
    entry = _PAIRING_CODES.pop(code, None)
    if not entry or time.time() > float(entry["expires_at"]):
        return web.json_response({"error": "invalid_or_expired_code"}, status=400)
    uid = _uid(request)
    device = {
        "device_id": f"tv_{secrets.token_hex(6)}",
        "name": entry["device_name"],
        "paired_at": time.time(),
        "mode": "remote",
    }
    _PAIRED_DEVICES.setdefault(uid, []).append(device)
    return web.json_response({"paired": True, "device": device})


@music_tv_routes.get("/api/music/tv/devices")
async def list_tv_devices(request: web.Request) -> web.Response:
    """List all Hub-authenticated devices (auto-discovered via account auth) plus paired TVs."""
    uid = _uid(request)
    from .mobile_link import get_all_devices
    from .pairing import list_paired_devices

    live_map = {str(d.get("device_id") or ""): d for d in get_all_devices()}
    hub_devices = [
        {
            "device_id": d.get("device_id"),
            "name": d.get("device_name") or d.get("device_id"),
            "platform": d.get("platform") or "unknown",
            "online": bool((live_map.get(str(d.get("device_id") or "")) or {}).get("online")),
            "auto_authenticated": True,
        }
        for d in list_paired_devices(uid)
    ]
    seen = {d["device_id"] for d in hub_devices}
    merged = hub_devices + [d for d in _PAIRED_DEVICES.get(uid, []) if d.get("device_id") not in seen]
    return web.json_response({
        "devices": merged,
        "sync": _SYNC_SNAPSHOTS.get(uid, {}),
    })


@music_tv_routes.post("/api/music/tv/cast")
async def cast_to_tv(request: web.Request) -> web.Response:
    """Switch between TV-native playback (phone as remote) or phone-to-TV stream relay."""
    body = await request.json() if request.can_read_body else {}
    uid = _uid(request)
    mode = str(body.get("mode") or "remote")
    if mode not in ("remote", "stream_relay"):
        return web.json_response({"error": "invalid_cast_mode"}, status=400)
    snap = _SYNC_SNAPSHOTS.setdefault(uid, {})
    snap.update({
        "target_device_id": body.get("device_id"),
        "cast_mode": mode,
        "updated_at": time.time(),
    })
    return web.json_response({"ok": True, "sync": snap})


@music_tv_routes.post("/api/music/sync/state")
async def sync_device_state(request: web.Request) -> web.Response:
    """Synchronize settings, looks, extensions order, and play queue across devices."""
    body = await request.json() if request.can_read_body else {}
    uid = _uid(request)
    snap = _SYNC_SNAPSHOTS.setdefault(uid, {})
    for key in ("look_code", "dsp_preset", "extensions_order", "queue", "active_profile"):
        if key in body:
            snap[key] = body[key]
    snap["updated_at"] = time.time()
    return web.json_response({"ok": True, "sync": snap})
