"""Unified LiveSync WebSocket multiplexer, monotonic seq delta catch-up, and device presence."""

from __future__ import annotations

import json
import logging
import time
import uuid
from collections import defaultdict, deque
from typing import Any

import aiohttp
from aiohttp import web

from .auth import request_user

log = logging.getLogger("hub.live_sync")
live_sync_routes = web.RouteTableDef()

MAX_DELTA_LOG = 500

# user_id -> monotonic sequence counter
_SEQ_COUNTERS: dict[str, int] = defaultdict(int)
# user_id -> bounded deque of {seq, id, type, ts, origin_device_id, payload}
_DELTA_LOGS: dict[str, deque[dict[str, Any]]] = defaultdict(lambda: deque(maxlen=MAX_DELTA_LOG))
# user_id -> {client_key: WebSocketResponse}
_SYNC_SOCKETS: dict[str, dict[str, web.WebSocketResponse]] = defaultdict(dict)
# user_id -> {device_id: presence_dict}
_DEVICE_PRESENCE: dict[str, dict[str, dict[str, Any]]] = defaultdict(dict)


def _next_seq(user_id: str) -> int:
    _SEQ_COUNTERS[user_id] += 1
    return _SEQ_COUNTERS[user_id]


def get_sync_deltas(user_id: str, since_seq: int = 0) -> dict[str, Any]:
    """Return all buffered events strictly newer than since_seq for a given user."""
    uid = str(user_id)
    events = [ev for ev in _DELTA_LOGS[uid] if int(ev.get("seq", 0)) > since_seq]
    return {
        "ok": True,
        "current_seq": _SEQ_COUNTERS[uid],
        "events": events,
        "presence": list(_DEVICE_PRESENCE[uid].values()),
    }


def update_device_presence(
    user_id: str,
    device_id: str,
    platform: str = "unknown",
    foreground: bool = True,
    active_app: str = "",
    battery_saver: bool = False,
) -> dict[str, Any]:
    """Record live presence & power-saver hints for smart active-device routing."""
    uid = str(user_id)
    dev_id = str(device_id or "unknown")[:80]
    rec = {
        "device_id": dev_id,
        "platform": str(platform or "unknown")[:32],
        "foreground": bool(foreground),
        "active_app": str(active_app or "")[:64],
        "battery_saver": bool(battery_saver),
        "last_active_ts": time.time(),
    }
    _DEVICE_PRESENCE[uid][dev_id] = rec
    return rec


def get_active_device(user_id: str, max_age_seconds: float = 90.0) -> dict[str, Any] | None:
    """Return the most recently active foreground device for Smart Active-Device Routing."""
    uid = str(user_id)
    now = time.time()
    candidates = [
        p
        for p in _DEVICE_PRESENCE[uid].values()
        if p.get("foreground") and (now - float(p.get("last_active_ts", 0))) <= max_age_seconds
    ]
    if not candidates:
        return None
    return max(candidates, key=lambda p: float(p.get("last_active_ts", 0)))


async def publish_sync_event(
    user_id: str,
    event_type: str,
    payload: dict[str, Any],
    origin_device_id: str = "",
) -> dict[str, Any]:
    """Append a typed delta event and broadcast it live to all connected user clients."""
    uid = str(user_id)
    envelope = {
        "seq": _next_seq(uid),
        "id": uuid.uuid4().hex[:12],
        "type": event_type,
        "ts": time.time(),
        "origin_device_id": origin_device_id,
        "payload": payload,
    }
    _DELTA_LOGS[uid].append(envelope)

    sockets = list(_SYNC_SOCKETS.get(uid, {}).items())
    for cid, ws in sockets:
        if ws.closed:
            _SYNC_SOCKETS[uid].pop(cid, None)
            continue
        try:
            await ws.send_json({"kind": "event", **envelope})
        except (ConnectionResetError, RuntimeError, aiohttp.ClientError) as exc:
            log.debug("LiveSync socket %s drop: %s", cid, exc)
            _SYNC_SOCKETS[uid].pop(cid, None)
    return envelope


async def disconnect_device_sockets(device_id: str) -> int:
    """Force-close active LiveSync sockets for a revoked device_id."""
    closed = 0
    for uid, sock_map in list(_SYNC_SOCKETS.items()):
        for cid, ws in list(sock_map.items()):
            if cid.startswith(f"{device_id}:") and not ws.closed:
                await ws.close(code=4001, message=b"Device revoked")
                sock_map.pop(cid, None)
                closed += 1
        _DEVICE_PRESENCE[uid].pop(device_id, None)
    return closed


@live_sync_routes.get("/api/v1/sync/delta")
async def api_sync_delta(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        since_seq = int(request.query.get("since_seq", "0"))
    except ValueError:
        since_seq = 0
    return web.json_response(get_sync_deltas(uid, since_seq=since_seq))


@live_sync_routes.post("/api/v1/sync/presence")
async def api_sync_presence(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    dev_id = str(request.get("auth_device_id") or body.get("device_id") or "web-client")
    rec = update_device_presence(
        user_id=uid,
        device_id=dev_id,
        platform=str(body.get("platform") or "web"),
        foreground=bool(body.get("foreground", True)),
        active_app=str(body.get("active_app") or ""),
        battery_saver=bool(body.get("battery_saver", False)),
    )
    await publish_sync_event(uid, "device.presence", rec, origin_device_id=dev_id)
    return web.json_response({"ok": True, "presence": rec})


@live_sync_routes.get("/api/v1/sync/ws")
async def api_sync_ws(request: web.Request) -> web.StreamResponse:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)

    device_id = str(
        request.get("auth_device_id")
        or request.query.get("device_id")
        or request.headers.get("X-Device-Id")
        or f"client_{uuid.uuid4().hex[:6]}"
    )[:80]
    platform = str(request.query.get("platform") or "web")[:32]
    try:
        since_seq = int(request.query.get("since_seq", "0"))
    except ValueError:
        since_seq = 0

    ws = web.WebSocketResponse(heartbeat=30.0, max_msg_size=4 * 1024**2)
    await ws.prepare(request)

    conn_key = f"{device_id}:{uuid.uuid4().hex[:6]}"
    _SYNC_SOCKETS[uid][conn_key] = ws
    presence = update_device_presence(uid, device_id, platform=platform, foreground=True)

    await ws.send_json(
        {
            "kind": "hello",
            "user_id": uid,
            "device_id": device_id,
            "current_seq": _SEQ_COUNTERS[uid],
            "deltas": get_sync_deltas(uid, since_seq=since_seq)["events"] if since_seq >= 0 else [],
        }
    )
    await publish_sync_event(uid, "device.presence", presence, origin_device_id=device_id)

    try:
        async for msg in ws:
            if msg.type != aiohttp.WSMsgType.TEXT:
                continue
            try:
                frame = json.loads(msg.data)
            except ValueError:
                continue
            if not isinstance(frame, dict):
                continue
            kind = str(frame.get("kind") or frame.get("type") or "")
            if kind == "ping":
                await ws.send_json({"kind": "pong", "ts": time.time(), "current_seq": _SEQ_COUNTERS[uid]})
            elif kind == "presence":
                rec = update_device_presence(
                    user_id=uid,
                    device_id=device_id,
                    platform=str(frame.get("platform") or platform),
                    foreground=bool(frame.get("foreground", True)),
                    active_app=str(frame.get("active_app") or ""),
                    battery_saver=bool(frame.get("battery_saver", False)),
                )
                await publish_sync_event(uid, "device.presence", rec, origin_device_id=device_id)
    finally:
        _SYNC_SOCKETS[uid].pop(conn_key, None)
        offline = update_device_presence(uid, device_id, platform=platform, foreground=False)
        await publish_sync_event(uid, "device.presence", offline, origin_device_id=device_id)
    return ws
