"""Hermes Link: Autonomous Android Companion & 1:1 Windows Phone Link Backend."""

from __future__ import annotations

import asyncio
import logging
import time
import uuid
from typing import Any

import aiohttp
from aiohttp import web

from . import mobile_link_events
from .cloud_storage import get_cloud_storage_status
from .devices import (
    _DEVICES,
    ensure_device_record,
    get_all_registered_devices,
    normalize_device_id,
)
from .mobile_link_events import classify_mobile_action
from .mobile_link_helpers import (  # noqa: F401
    apply_rpc_result_to_state,
    build_discover_payload,
    build_mobile_status_payload,
    build_pair_payload,
    build_session_gate_block,
    check_github_apk_update_fallback,
    dispatch_batcher_frame,
    drain_ws_connections,
    filter_debug_logs,
    find_matching_ws_connection,
    get_server_fingerprint,
    handle_ws_text_frame,
    is_paired_owner_bypass_allowed,
    is_verified_owner_request,
    is_virtual_device_id,
    resolve_filter_script,
)
from .mobile_link_helpers import check_mobile_auth as _check_mobile_auth
from .notification_batcher import NotificationBatcher
from .ntfy import wake_mobile_device
from .webhooks import TOPIC_OFFICE, _send_telegram

log = logging.getLogger("hub.mobile_link")
mobile_routes = web.RouteTableDef()

# Connected WebSocket sessions: device_id -> WebSocketResponse
_WS_CONNECTIONS: dict[str, web.WebSocketResponse] = {}
# Pending RPC futures: req_id -> asyncio.Future
_PENDING_RPCS: dict[str, asyncio.Future[dict[str, Any]]] = {}

# Persistent / in-memory device ring buffers
_NOTIFICATIONS: list[dict[str, Any]] = []
_SMS_MESSAGES: list[dict[str, Any]] = []
_CALL_LOGS: list[dict[str, Any]] = []
_DEBUG_LOGS: list[dict[str, Any]] = []

MAX_RING_SIZE = 100
FILTER_SCRIPT = resolve_filter_script(__file__)


def _append_ring(ring: list[dict[str, Any]], item: dict[str, Any]) -> None:
    ring.append(item)
    if len(ring) > MAX_RING_SIZE:
        del ring[: len(ring) - MAX_RING_SIZE]


def _log_event(device_id: str, event_type: str, summary: str) -> None:
    _append_ring(
        _DEBUG_LOGS,
        {
            "ts": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
            "device_id": device_id,
            "type": event_type,
            "summary": summary[:300],
        },
    )


def _ensure_device(device_id: str, meta: dict[str, Any] | None = None) -> dict[str, Any]:
    return ensure_device_record(device_id, meta, _WS_CONNECTIONS)


def get_all_devices() -> list[dict[str, Any]]:
    return get_all_registered_devices(_WS_CONNECTIONS)


def _passes_notification_filter(payload: dict[str, Any]) -> bool:
    return mobile_link_events.passes_notification_filter(payload, FILTER_SCRIPT)


async def _batcher_dispatch(payload: dict[str, Any], channel: str) -> None:
    await dispatch_batcher_frame(payload, channel, _WS_CONNECTIONS)


_NOTIFICATION_BATCHER = NotificationBatcher(dispatch_fn=_batcher_dispatch)


def _handle_incoming_event(device_id: str, event_type: str, data: dict[str, Any]) -> dict[str, Any]:
    return mobile_link_events.handle_incoming_event(
        device_id=device_id,
        event_type=event_type,
        data=data,
        ws_connections=_WS_CONNECTIONS,
        notifications=_NOTIFICATIONS,
        sms_messages=_SMS_MESSAGES,
        call_logs=_CALL_LOGS,
        debug_logs=_DEBUG_LOGS,
        ensure_device_fn=_ensure_device,
        log_event_fn=_log_event,
        send_telegram_fn=_send_telegram,
        filter_fn=_passes_notification_filter,
        append_ring_fn=_append_ring,
        batcher=_NOTIFICATION_BATCHER,
    )


_APPROVED_SESSIONS: dict[str, float] = {}
SESSION_TTL_SECONDS = 1800.0


def is_session_approved(session_id: str) -> bool:
    if not session_id or session_id not in _APPROVED_SESSIONS:
        return False
    if time.time() - _APPROVED_SESSIONS[session_id] > SESSION_TTL_SECONDS:
        _APPROVED_SESSIONS.pop(session_id, None)
        return False
    return True


def approve_session(session_id: str) -> None:
    if session_id:
        _APPROVED_SESSIONS[session_id] = time.time()


async def dispatch_mobile_command(
    action: str,
    params: dict[str, Any] | None = None,
    device_id: str | None = None,
    timeout: float = 15.0,
) -> dict[str, Any]:
    """Send a JSON-RPC command to the connected Android phone via WebSocket."""
    params = params or {}
    first_known = next(iter(_WS_CONNECTIONS.keys()), next(iter(_DEVICES.keys()), "hermes-client-1"))
    target_id = normalize_device_id(device_id) if device_id else first_known
    session_id = str(params.get("session_id") or "").strip()
    is_crit, cat = classify_mobile_action(action, params)
    is_virtual = is_virtual_device_id(target_id)
    owner_direct = is_paired_owner_bypass_allowed(target_id, params, _DEVICES)

    if is_crit and not is_virtual and not owner_direct and not (session_id and is_session_approved(session_id)):
        return build_session_gate_block(target_id, action, cat, session_id, _DEVICES, _send_telegram, TOPIC_OFFICE)

    wire_params = {k: v for k, v in params.items() if k != "_owner_authenticated"}
    ws, target_id = find_matching_ws_connection(target_id, is_virtual, _WS_CONNECTIONS)

    req_id = f"rpc_{uuid.uuid4().hex[:10]}"
    frame = {"jsonrpc": "2.0", "id": req_id, "method": action, "params": wire_params}

    if ws is not None and not ws.closed:
        loop = asyncio.get_running_loop()
        fut: asyncio.Future[dict[str, Any]] = loop.create_future()
        _PENDING_RPCS[req_id] = fut
        try:
            await ws.send_json(frame)
            _log_event(target_id, f"rpc:{action}", f"Dispatched {req_id}")
            result = await asyncio.wait_for(fut, timeout=timeout)
            if isinstance(result, dict):
                apply_rpc_result_to_state(
                    target_id,
                    result,
                    sms_messages=_SMS_MESSAGES,
                    call_logs=_CALL_LOGS,
                    notifications=_NOTIFICATIONS,
                    ensure_device_fn=_ensure_device,
                    handle_incoming_event_fn=_handle_incoming_event,
                )
            return {"ok": True, "device_id": target_id, "transport": "websocket", "result": result}
        except TimeoutError:
            return {"ok": False, "device_id": target_id, "error": f"RPC timeout after {timeout}s"}
        finally:
            _PENDING_RPCS.pop(req_id, None)

    if action == "check_update":
        fallback = await check_github_apk_update_fallback(target_id, params)
        if fallback is not None:
            return fallback

    asyncio.create_task(wake_mobile_device(target_id, reason=f"RPC action: {action}"))
    return {
        "ok": False,
        "device_id": target_id,
        "offline": True,
        "wake_triggered": True,
        "error": f"Device '{target_id}' has no active WebSocket stream. Sent ntfy UnifiedPush wake-sync ping.",
    }


@mobile_routes.get("/api/v1/mobile/link")
async def mobile_link_ws(request: web.Request) -> web.StreamResponse:
    """Bidirectional WebSocket channel for Hermes Link Android app (over Tailnet or HA)."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)

    device_id = normalize_device_id(
        request.query.get("device_id") or request.headers.get("X-Device-Id") or "hermes-client-1"
    )
    ws = web.WebSocketResponse(heartbeat=45.0, max_msg_size=10 * 1024**2)
    await ws.prepare(request)

    if (old_ws := _WS_CONNECTIONS.get(device_id)) is not None and not old_ws.closed:
        await old_ws.close()
    _WS_CONNECTIONS[device_id] = ws
    dev = _ensure_device(device_id, {"ws_connected": True})
    _log_event(device_id, "ws_connected", f"Connected from {request.remote}")
    log.info("Hermes Link connected: device=%s remote=%s", device_id, request.remote)

    await ws.send_json(
        {
            "type": "hello.ack",
            "device_id": device_id,
            "server": "hermes-agent-hub",
            "home_tailscale_server": "localhost",
            "timestamp": int(time.time()),
        }
    )

    try:
        async for msg in ws:
            if msg.type == aiohttp.WSMsgType.TEXT:
                await handle_ws_text_frame(device_id, msg.data, dev, ws, _PENDING_RPCS, _handle_incoming_event)
            elif msg.type == aiohttp.WSMsgType.ERROR:
                log.warning("Hermes Link WS error (%s): %s", device_id, ws.exception())
    finally:
        if _WS_CONNECTIONS.get(device_id) is ws:
            _WS_CONNECTIONS.pop(device_id, None)
        dev["ws_connected"] = False
        _log_event(device_id, "ws_disconnected", "WebSocket closed")
        log.info("Hermes Link disconnected: device=%s", device_id)

    return ws


@mobile_routes.post("/api/webhook/mobile")
@mobile_routes.post("/api/v1/mobile/webhook")
async def mobile_event_webhook(request: web.Request) -> web.Response:
    """Ultra-low-battery HTTP webhook receiver for instant event pushes."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    device_id = normalize_device_id(
        str(body.get("device_id") or request.headers.get("X-Device-Id") or "hermes-client-1")
    )
    ev_type = str(body.get("event") or body.get("type") or "telemetry_report")
    data = body.get("data") if isinstance(body.get("data"), dict) else body
    return web.json_response(_handle_incoming_event(device_id, ev_type, data))


@mobile_routes.post("/api/v1/mobile/register")
@mobile_routes.post("/api/v1/clients/register")
async def client_register_api(request: web.Request) -> web.Response:
    """Dynamic self-registration endpoint for any Hermes Client."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    device_id = normalize_device_id(str(body.get("device_id") or request.headers.get("X-Device-Id") or "").strip())
    if not device_id:
        return web.json_response({"error": "device_id required"}, status=400)
    dev = _ensure_device(device_id, body)
    _log_event(device_id, "client_registered", f"Registered: {dev.get('name')} ({dev.get('app_version')})")
    return web.json_response({"ok": True, "device": dev})


@mobile_routes.get("/api/v1/mobile/status")
async def mobile_status(request: web.Request) -> web.Response:
    """Return status, telemetry, notifications, SMS, and call state for all linked phones."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    for did in list(_DEVICES.keys()):
        _ensure_device(did)
    req_dev = normalize_device_id(str(request.query.get("device_id") or "").strip())
    cloud_storage = await get_cloud_storage_status()
    return web.json_response(
        build_mobile_status_payload(
            req_dev, _DEVICES, _NOTIFICATIONS, _SMS_MESSAGES, _CALL_LOGS, _DEBUG_LOGS, cloud_storage
        )
    )


@mobile_routes.get("/api/v1/mobile/logs")
@mobile_routes.get("/api/mobile/logs")
async def mobile_logs_api(request: web.Request) -> web.Response:
    """Query, search, or fetch in-memory and on-device logs."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)

    device_id = request.query.get("device_id")
    level = (request.query.get("level") or "").upper().strip()
    query = (request.query.get("query") or "").lower().strip()
    limit = min(int(request.query.get("limit", 50)), 100)

    if device_id:
        norm_id = normalize_device_id(device_id)
        if norm_id in _WS_CONNECTIONS and not _WS_CONNECTIONS[norm_id].closed:
            try:
                rpc_res = await dispatch_mobile_command(
                    action="get_logs",
                    params={"level": level, "query": query, "limit": limit},
                    device_id=norm_id,
                    timeout=8.0,
                )
                if rpc_res.get("ok"):
                    res_data = rpc_res.get("result") or rpc_res
                    return web.json_response(
                        {
                            "ok": True,
                            "source": f"device:{norm_id}",
                            "device_id": norm_id,
                            "level": level or "ALL",
                            "query": query,
                            "logs": res_data.get("logs", []),
                            "count": res_data.get("count", 0),
                        }
                    )
            except Exception as e:
                log.warning("Failed to fetch on-device logs from %s: %s", norm_id, e)

    filtered = filter_debug_logs(_DEBUG_LOGS, device_id, level, query, limit)
    return web.json_response(
        {
            "ok": True,
            "source": "hub_buffer",
            "level": level or "ALL",
            "query": query,
            "logs": filtered,
            "count": len(filtered),
            "total_available": len(_DEBUG_LOGS),
        }
    )


@mobile_routes.post("/api/v1/mobile/command")
async def mobile_command_api(request: web.Request) -> web.Response:
    """Dispatch a remote control action to the smartphone."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    action = str(body.get("action") or body.get("method") or "").strip()
    if not action:
        return web.json_response({"error": "missing action"}, status=400)
    raw_params = body.get("params") if isinstance(body.get("params"), dict) else body
    params = {k: v for k, v in raw_params.items() if k != "_owner_authenticated"}
    if body.get("caller"):
        params["caller"] = body["caller"]
    if is_verified_owner_request(request):
        params["_owner_authenticated"] = True
    res = await dispatch_mobile_command(
        action=action, params=params, device_id=body.get("device_id"), timeout=float(body.get("timeout", 15.0))
    )
    return web.json_response(res, status=403 if res.get("blocked") else (200 if res.get("ok") else 502))


@mobile_routes.post("/api/v1/mobile/session_approve")
async def mobile_session_approve(request: web.Request) -> web.Response:
    """Explicitly authorize a session ID for critical/privacy mobile operations."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    session_id = str(body.get("session_id") or "").strip()
    if not session_id:
        return web.json_response({"error": "missing session_id"}, status=400)
    approve_session(session_id)
    return web.json_response({"ok": True, "session_id": session_id, "status": "APPROVED"})


@mobile_routes.get("/api/v1/mobile/discover")
async def mobile_discover(request: web.Request) -> web.Response:
    """Autonomous zero-configuration discovery endpoint for Hermes Link peers."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    for did in list(_DEVICES.keys()):
        _ensure_device(did)
    return web.json_response(build_discover_payload(_DEVICES))


@mobile_routes.post("/api/v1/mobile/pair")
async def mobile_pair(request: web.Request) -> web.Response:
    """Cryptographic mutual handshake verification for Android & Windows desktop peers."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    client_id = str(body.get("client_id") or "windows-desktop").strip()
    return web.json_response(build_pair_payload(client_id, body.get("device_id")))


@mobile_routes.get("/api/v1/cloud_storage")
@mobile_routes.get("/api/cloud_storage")
async def cloud_storage_api(request: web.Request) -> web.Response:
    """Query aggregated Google Drive rclone cloud storage quota."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    return web.json_response(await get_cloud_storage_status())


async def drain_mobile_connections() -> None:
    """Gracefully close all active mobile WebSocket connections with code 1001 (Going Away)."""
    await drain_ws_connections(_WS_CONNECTIONS, _NOTIFICATION_BATCHER)
