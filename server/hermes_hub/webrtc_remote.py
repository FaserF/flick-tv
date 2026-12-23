"""On-demand omni-directional WebRTC screen & input signaling across all user devices."""

from __future__ import annotations

import logging
import time
import uuid
from typing import Any

from aiohttp import web

from .auth import request_user
from .device_settings import _assert_device_owner
from .live_sync import publish_sync_event
from .mobile_link import dispatch_mobile_command, is_session_approved
from .tv_remote_adb import dispatch_adb_tv_command
from .users import has_perm
from .webhooks import TOPIC_OFFICE, _send_telegram

log = logging.getLogger("hub.webrtc_remote")
webrtc_remote_routes = web.RouteTableDef()

_REMOTE_SESSIONS: dict[str, dict[str, Any]] = {}


def _requires_telegram_gate(target_device_id: str) -> bool:
    low = target_device_id.lower()
    if any(k in low for k in ("virtual", "redroid", "testbed", "google-hermes")):
        return False
    return True


@webrtc_remote_routes.post("/api/v1/remote/webrtc/session")
async def api_start_remote_webrtc(request: web.Request) -> web.Response:
    """Request an on-demand peer-to-peer WebRTC display + DataChannel input session."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except ValueError, TypeError:
        return web.json_response({"error": "invalid json"}, status=400)

    target_id = str(body.get("target_device_id") or "").strip()
    if not target_id:
        return web.json_response({"error": "target_device_id required"}, status=400)
    if not _assert_device_owner(uid, target_id):
        return web.json_response({"error": "forbidden"}, status=403)

    session_id = str(body.get("session_id") or f"rtc_{uuid.uuid4().hex[:10]}")
    approved = is_session_approved(session_id)

    if _requires_telegram_gate(target_id) and not approved:
        markup = {
            "inline_keyboard": [[{"text": "✅ Authorize Remote Display", "callback_data": f"sg:approve:{session_id}"}]]
        }
        _send_telegram(
            f"🛡️ <b>[Hermes Gate] Remote Display Request</b>\n<b>Target:</b> <code>{target_id}</code>\n<b>Session:</b> <code>{session_id}</code>",
            thread_id=TOPIC_OFFICE,
            reply_markup=markup,
        )
        return web.json_response(
            {
                "ok": False,
                "blocked": True,
                "status": "TELEGRAM_APPROVAL_REQUIRED",
                "session_id": session_id,
                "target_device_id": target_id,
            },
            status=403,
        )

    controller_id = str(request.get("auth_device_id") or body.get("controller_device_id") or "hub-ui")
    rec = {
        "session_id": session_id,
        "user_id": uid,
        "controller_device_id": controller_id,
        "target_device_id": target_id,
        "mode": str(body.get("mode") or "webrtc_with_webp_fallback"),
        "status": "negotiating",
        "created_at": time.time(),
    }
    _REMOTE_SESSIONS[session_id] = rec
    await publish_sync_event(uid, "webrtc.session_requested", rec, origin_device_id=controller_id)
    return web.json_response({"ok": True, "session": rec})


@webrtc_remote_routes.post("/api/v1/remote/webrtc/signal")
async def api_relay_webrtc_signal(request: web.Request) -> web.Response:
    """Relay SDP offer/answer, ICE candidates, or stop signals between paired user devices."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except ValueError, TypeError:
        return web.json_response({"error": "invalid json"}, status=400)

    session_id = str(body.get("session_id") or "").strip()
    signal_type = str(body.get("signal_type") or "").strip().lower()
    if signal_type not in ("offer", "answer", "ice", "stop", "fallback_frame"):
        return web.json_response({"error": "invalid signal_type"}, status=400)

    sess = _REMOTE_SESSIONS.get(session_id)
    if not sess or str(sess.get("user_id")) != str(uid):
        return web.json_response({"error": "remote session not found"}, status=404)

    if signal_type == "stop":
        sess["status"] = "stopped"
    elif signal_type in ("offer", "answer"):
        sess["status"] = "active"

    origin = str(request.get("auth_device_id") or body.get("sender_device_id") or "client")
    envelope = {
        "session_id": session_id,
        "signal_type": signal_type,
        "target_device_id": str(body.get("target_device_id") or sess["target_device_id"]),
        "payload": body.get("payload") or {},
    }
    await publish_sync_event(uid, "webrtc.signal", envelope, origin_device_id=origin)
    return web.json_response({"ok": True, "status": sess["status"]})


@webrtc_remote_routes.post("/api/v1/remote/input")
async def api_remote_input_fallback(request: web.Request) -> web.Response:
    """Fallback input relay (tap/swipe/mouse/keyboard/dpad) when WebRTC DataChannel is inactive."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except ValueError, TypeError:
        return web.json_response({"error": "invalid json"}, status=400)
    target_id = str(body.get("target_device_id") or "").strip()
    action = str(body.get("action") or "").strip()
    if not target_id or not action:
        return web.json_response({"error": "target_device_id and action required"}, status=400)
    if target_id.startswith("adb:"):
        if not has_perm(uid, "manage_users"):
            return web.json_response({"error": "forbidden"}, status=403)
        params = body.get("params") if isinstance(body.get("params"), dict) else {}
        res = await dispatch_adb_tv_command(target_id[4:], action, params)
        return web.json_response(res, status=403 if res.get("blocked") else 200)

    if not _assert_device_owner(uid, target_id):
        return web.json_response({"error": "forbidden"}, status=403)

    params = body.get("params") if isinstance(body.get("params"), dict) else {}
    res = await dispatch_mobile_command(action=action, params=params, device_id=target_id)
    status = 403 if res.get("blocked") else 200
    return web.json_response(res, status=status)
