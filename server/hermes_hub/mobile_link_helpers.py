"""Pure helper functions for Hermes Link mobile companion discovery, pairing, logs, and update fallback."""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import json
import logging
import os
import time
import uuid
from typing import Any

import aiohttp
from aiohttp import web

from . import __version__, auth
from .devices import normalize_device_id

log = logging.getLogger("hub.mobile_link")


def get_server_fingerprint() -> str:
    """Generate deterministic SHA-256 fingerprint for peer mutual authentication."""
    secret = os.getenv("MOBILE_LINK_TOKEN") or os.getenv("HUB_SHARED_SECRET", "")
    return hashlib.sha256(f"HERMES_LINK_SALT:{secret}".encode()).hexdigest()


def build_discover_payload(devices: dict[str, dict[str, Any]]) -> dict[str, Any]:
    """Sort linked devices by priority and construct discovery response payload."""
    dev_list = list(devices.values())

    def _dev_prio(d: dict[str, Any]) -> tuple[int, int, float]:
        did = str(d.get("device_id", "")).lower()
        is_tv = "tv" in did
        is_ws = 1 if d.get("ws_connected") else 0
        return (1 if is_tv else 0, -is_ws, -float(d.get("last_seen", 0)))

    dev_list.sort(key=_dev_prio)
    recommended = dev_list[0].get("device_id") if dev_list else "pixel-10-pro"
    return {
        "ok": True,
        "server": "hermes-agent-hub",
        "server_fingerprint": get_server_fingerprint(),
        "devices": dev_list,
        "recommended_device_id": recommended,
        "timestamp": int(time.time()),
    }


def build_pair_payload(client_id: str, device_id: str | None) -> dict[str, Any]:
    """Construct mutual HMAC handshake proof for desktop/mobile peer pairing."""
    target_device = normalize_device_id(device_id)
    secret = os.getenv("MOBILE_LINK_TOKEN") or os.getenv("HUB_SHARED_SECRET", "")
    now = int(time.time())
    proof = hmac.new(secret.encode("utf-8"), f"{client_id}:{target_device}:{now}".encode(), hashlib.sha256).hexdigest()
    return {
        "ok": True,
        "paired": True,
        "client_id": client_id,
        "device_id": target_device,
        "server_fingerprint": get_server_fingerprint(),
        "auth_ticket": proof,
        "issued_at": now,
        "expires_in": 86400,
    }


def filter_debug_logs(
    debug_logs: list[dict[str, Any]],
    device_id: str | None,
    level: str,
    query: str,
    limit: int,
) -> list[dict[str, Any]]:
    """Filter hub in-memory mobile debug logs by device ID, severity level, and search query."""
    filtered: list[dict[str, Any]] = []
    norm_req = normalize_device_id(device_id) if device_id else None
    for entry in reversed(debug_logs):
        if norm_req and normalize_device_id(entry.get("device_id")) != norm_req:
            continue
        entry_str = f"[{entry.get('ts')}] [{entry.get('type')}] {entry.get('summary', '')}"
        if level and f"[{level}]" not in entry_str.upper() and entry.get("type", "").upper() != level:
            continue
        if query and query not in entry_str.lower():
            continue
        filtered.append(entry)
        if len(filtered) >= limit:
            break
    return filtered


def apply_rpc_result_to_state(
    target_id: str,
    result: dict[str, Any],
    *,
    sms_messages: list[dict[str, Any]],
    call_logs: list[dict[str, Any]],
    notifications: list[dict[str, Any]],
    ensure_device_fn: Any,
    handle_incoming_event_fn: Any,
) -> None:
    """Sync returned RPC snapshots into in-memory ring buffers and device records."""
    if isinstance(result.get("sms"), list) and result["sms"]:
        sms_messages[:] = result["sms"][:30]
    if isinstance(result.get("calls"), list) and result["calls"]:
        call_logs[:] = result["calls"][:30]
    if isinstance(result.get("notifications"), list):
        notifications[:] = result["notifications"][:50]
    if isinstance(result.get("photos"), list):
        ensure_device_fn(target_id, {"media_items": result["photos"][:30]})
    for k in ("dnd_mode", "ringer_mode", "torch_enabled", "music_active"):
        if k in result:
            ensure_device_fn(target_id, {k: result[k]})
    if isinstance(result.get("telemetry"), dict):
        handle_incoming_event_fn(target_id, "telemetry_report", result["telemetry"])


async def check_github_apk_update_fallback(target_id: str, params: dict[str, Any]) -> dict[str, Any] | None:
    """Fallback GitHub Releases check when an Android/TV device has no live WebSocket."""
    from .upstream import upstream

    ch = str(params.get("channel") or "beta").lower()
    is_tv = "tv" in str(target_id).lower()
    owns_session = upstream.http is None
    client: aiohttp.ClientSession | None = None
    try:
        client = aiohttp.ClientSession() if owns_session else upstream.http
        async with client.get(
            "https://api.github.com/repos/FaserF/smarthome-launcher/releases",
            headers={"User-Agent": "Hub-Updater", "Accept": "application/vnd.github.v3+json"},
            timeout=aiohttp.ClientTimeout(total=8),
        ) as r:
            if r.status == 200:
                rels = await r.json()
                cands = (
                    [
                        x
                        for x in rels
                        if not x.get("prerelease")
                        and not any(k in x.get("tag_name", "").lower() for k in ("beta", "b", "dev"))
                    ]
                    if ch == "stable"
                    else [x for x in rels if "dev" not in x.get("tag_name", "").lower()]
                )
                latest = (cands or rels or [{}])[0]
                tag = latest.get("tag_name", "").lstrip("vV")
                assets = latest.get("assets", [])
                asset = next(
                    (
                        a
                        for a in assets
                        if ("tv" in a.get("name", "").lower() if is_tv else "tv" not in a.get("name", "").lower())
                        and a.get("name", "").endswith(".apk")
                    ),
                    None,
                )
                return {
                    "ok": True,
                    "device_id": target_id,
                    "has_update": bool(tag and tag != __version__),
                    "current_version": __version__,
                    "latest_version": tag,
                    "channel": ch,
                    "download_url": asset.get("browser_download_url") if asset else latest.get("html_url", ""),
                    "asset_name": asset.get("name")
                    if asset
                    else ("Hermes-Agent-TV.apk" if is_tv else "Hermes-Agent-Mobile.apk"),
                    "release_name": latest.get("name", tag),
                    "source": "hub_github_fallback",
                }
    except Exception as e:
        log.warning("Hub check_update fallback failed: %s", e)
    finally:
        if owns_session and client is not None:
            await client.close()
    return None


def resolve_filter_script(base_file: str) -> str:
    """Resolve the path to phone_webhook_filter.py across local and container layouts."""
    filter_script = os.environ.get(
        "HERMES_PHONE_FILTER_SCRIPT",
        os.path.join(
            os.path.dirname(os.path.dirname(base_file)), "personal", "hermes", "scripts", "phone_webhook_filter.py"
        ),
    )
    if not os.path.exists(filter_script):
        alt = os.path.join(
            os.environ.get("HERMES_DATA_DIR", "/hermes-data"), "scripts", "phone_webhook_filter.py"
        )
        if os.path.exists(alt):
            filter_script = alt
    return filter_script


def check_mobile_auth(request: web.Request) -> bool:
    """Validate cryptographic device token, Bearer token, X-Mobile-Token, or hub session."""
    if auth.request_user(request):
        return True
    token = (
        request.headers.get("X-Mobile-Token")
        or request.query.get("token")
        or request.headers.get("Authorization", "").replace("Bearer ", "").strip()
    )
    if not token or token == "desktop-tailnet-peer":
        return False
    expected = os.getenv("MOBILE_LINK_TOKEN") or os.getenv("HUB_SHARED_SECRET", "")
    if expected and hmac.compare_digest(token, expected):
        return True
    from .pairing import verify_device_token

    if verify_device_token(token):
        return True
    return auth.verify_agent_token(token)


def is_virtual_device_id(device_id: str) -> bool:
    return any(k in device_id.lower() for k in ("virtual", "redroid", "google-hermes"))


def is_windows_device_target(target_id: str, devices: dict[str, dict[str, Any]]) -> bool:
    """Return True when the target device is a physical Windows desktop/PC."""
    low = (target_id or "").lower()
    if any(k in low for k in ("windows", "win32", "desktop", "gaming-pc", "workstation", "laptop", "notebook")):
        return True
    dev = devices.get(normalize_device_id(target_id)) or {}
    plat = str(dev.get("platform") or "").lower()
    dcls = str(dev.get("device_class") or "").lower()
    return plat == "windows" or dcls == "windows"


def is_verified_owner_request(request: web.Request) -> bool:
    """Return True for authenticated interactive owner sessions or paired device tokens (never AI/MCP tokens)."""
    uid = auth.request_user(request)
    if uid:
        from .users import has_perm

        if has_perm(uid, "admin") or has_perm(uid, "manage_users"):
            return True
    token = (
        request.headers.get("X-Device-Token")
        or request.headers.get("X-Mobile-Token")
        or request.headers.get("Authorization", "").replace("Bearer ", "").strip()
    )
    if not token or token == "desktop-tailnet-peer":
        return False
    from .pairing import verify_device_token

    return bool(verify_device_token(token))


def is_paired_owner_bypass_allowed(
    target_id: str,
    params: dict[str, Any],
    devices: dict[str, dict[str, Any]],
) -> bool:
    """Allow direct control only for verified interactive owner calls targeting non-Windows devices."""
    if params.get("_owner_authenticated") is not True:
        return False
    caller = str(params.get("caller") or "").strip().lower()
    if caller in ("mcp", "agent", "bot", "webhook", "ai"):
        return False
    return not is_windows_device_target(target_id, devices)


def find_matching_ws_connection(
    target_id: str,
    is_virtual: bool,
    ws_connections: dict[str, web.WebSocketResponse],
) -> tuple[web.WebSocketResponse | None, str]:
    """Resolve an active WebSocket connection matching target_id within the same virtual/physical class."""
    ws = ws_connections.get(target_id)
    if ws is not None and not ws.closed:
        return ws, target_id
    for cid, conn in ws_connections.items():
        if is_virtual != is_virtual_device_id(cid):
            continue
        if not conn.closed and (
            cid in target_id
            or target_id in cid
            or ("pixel" in cid and "pixel" in target_id)
            or (not is_virtual and "windows" not in cid and "tv" not in target_id)
        ):
            return conn, cid
    return None, target_id


def build_session_gate_block(
    target_id: str,
    action: str,
    category: str,
    session_id: str,
    devices: dict[str, dict[str, Any]],
    send_telegram_fn: Any,
    topic_office: int,
) -> dict[str, Any]:
    """Emit Telegram authorization card and build safety-gate block response."""
    sid = session_id or f"hermes_mob_{uuid.uuid4().hex[:8]}"
    dev_meta = devices.get(target_id, {})
    target_name = dev_meta.get("name") or dev_meta.get("model") or target_id
    alert_html = (
        f"🛡️ <b>[Hermes Gate] Session Required</b>\n"
        f"<b>Device:</b> <code>{target_name} ({target_id})</code>\n"
        f"<b>Category:</b> <code>{category}</code> • <b>Action:</b> <code>{action}</code>\n"
        f"<b>Session:</b> <code>{sid}</code>"
    )
    markup = {"inline_keyboard": [[{"text": "✅ Authorize Session Now", "callback_data": f"sg:approve:{sid}"}]]}
    send_telegram_fn(alert_html, thread_id=topic_office, reply_markup=markup)
    return {
        "ok": False,
        "blocked": True,
        "status": "TELEGRAM_APPROVAL_REQUIRED",
        "session_id": sid,
        "device_id": target_id,
        "category": category,
        "reason": f"SAFETY_GATE: Approval required for '{action}' on '{target_id}'.",
    }


async def dispatch_batcher_frame(
    payload: dict[str, Any],
    channel: str,
    ws_connections: dict[str, web.WebSocketResponse],
) -> None:
    """Broadcast a batched push notification frame to matching WebSocket peers."""
    frame = {"type": "push_notification", "data": payload}
    for cid, conn in list(ws_connections.items()):
        if getattr(conn, "closed", True):
            continue
        if channel == "windows" and cid.startswith("windows-"):
            asyncio.create_task(conn.send_json(frame))
        elif channel == "android" and (
            cid.startswith("pixel") or cid.startswith("android") or "android" in cid.lower()
        ):
            asyncio.create_task(conn.send_json(frame))
        elif channel == "tv" and any(
            k in cid.lower() for k in ("tv", "beyondtv", "smart-tv", "wohnzimmer", "schlafzimmer")
        ):
            asyncio.create_task(conn.send_json(frame))


async def handle_ws_text_frame(
    device_id: str,
    raw_text: str,
    dev: dict[str, Any],
    ws: web.WebSocketResponse,
    pending_rpcs: dict[str, asyncio.Future[dict[str, Any]]],
    handle_incoming_event_fn: Any,
) -> None:
    """Process one incoming JSON text frame from a connected Hermes Link WebSocket."""
    try:
        payload = json.loads(raw_text)
    except json.JSONDecodeError:
        return
    if not isinstance(payload, dict):
        return
    dev["last_seen"] = time.time()

    rpc_id = payload.get("id")
    if rpc_id and rpc_id in pending_rpcs and ("result" in payload or "error" in payload):
        fut = pending_rpcs.get(rpc_id)
        if fut and not fut.done():
            fut.set_result(payload.get("result") or {"error": payload.get("error")})
        return

    ev_type = str(payload.get("type") or payload.get("event") or payload.get("method") or "telemetry_report")
    ev_data = payload.get("data") if isinstance(payload.get("data"), dict) else payload
    if ev_type == "ping":
        await ws.send_json({"type": "pong", "ts": int(time.time())})
        return
    res = handle_incoming_event_fn(device_id, ev_type, ev_data)
    if rpc_id:
        await ws.send_json({"jsonrpc": "2.0", "id": rpc_id, "result": res})


def build_mobile_status_payload(
    req_dev: str,
    devices: dict[str, dict[str, Any]],
    notifications: list[dict[str, Any]],
    sms_messages: list[dict[str, Any]],
    call_logs: list[dict[str, Any]],
    debug_logs: list[dict[str, Any]],
    cloud_storage: Any,
) -> dict[str, Any]:
    """Assemble the /api/v1/mobile/status JSON response payload."""
    if req_dev and req_dev in devices:
        photos = list(devices[req_dev].get("media_items") or [])
    else:
        photos = [it for dev in devices.values() for it in (dev.get("media_items") or [])]
    return {
        "ok": True,
        "cloud_storage": cloud_storage,
        "devices": list(devices.values()),
        "notifications": notifications[-30:],
        "sms": sms_messages[-30:],
        "calls": call_logs[-20:],
        "photos": photos[-20:],
        "debug_logs": debug_logs[-50:],
    }


async def drain_ws_connections(
    ws_connections: dict[str, web.WebSocketResponse],
    batcher: Any,
) -> None:
    """Flush batched notifications and gracefully close all active WebSockets (1001 Going Away)."""
    try:
        await batcher.flush_all()
    except Exception as exc:
        log.debug("Notification batcher flush skipped during drain: %s", exc)
    conns = list(ws_connections.items())
    ws_connections.clear()
    for dev_id, ws in conns:
        try:
            if not ws.closed:
                await ws.close(code=aiohttp.WSCloseCode.GOING_AWAY, message=b"Server restarting")
        except Exception as exc:
            log.debug("Error draining mobile ws for %s: %s", dev_id, exc)
