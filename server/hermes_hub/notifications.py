"""Push notification delivery engine: WebSocket push to Windows & Android, Web Push (VAPID), and action handling."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
import uuid
from datetime import UTC, datetime, timedelta
from typing import Any
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from aiohttp import web

from .calls import _send_web_push_sync
from .mobile_link import (
    _NOTIFICATIONS,
    _WS_CONNECTIONS,
    _append_ring,
    _check_mobile_auth,
    _log_event,
    approve_session,
    normalize_device_id,
)
from .webhooks import TOPIC_OFFICE, _send_telegram

log = logging.getLogger("hub.notifications")
notification_routes = web.RouteTableDef()


def _berlin_hour(dt_utc: datetime) -> int:
    """Convert a UTC datetime to Europe/Berlin hour (with EU DST fallback if tzdata is absent)."""
    try:
        return dt_utc.astimezone(ZoneInfo("Europe/Berlin")).hour
    except ZoneInfoNotFoundError:
        y = dt_utc.year
        mar31 = datetime(y, 3, 31, 1, 0, tzinfo=UTC)
        dst_start = mar31 - timedelta(days=(mar31.weekday() + 1) % 7)
        oct31 = datetime(y, 10, 31, 1, 0, tzinfo=UTC)
        dst_end = oct31 - timedelta(days=(oct31.weekday() + 1) % 7)
        offset = 2 if dst_start <= dt_utc < dst_end else 1
        return (dt_utc + timedelta(hours=offset)).hour


def evaluate_interruption_policy(
    priority: int = 3,
    category: str = "general",
    hour_utc: int | None = None,
    now_utc: datetime | None = None,
) -> dict[str, Any]:
    """Compute interruption cost & quiet-hours gating (22:00-07:00 Europe/Berlin) (C6)."""
    if now_utc is not None:
        dt_utc = now_utc if now_utc.tzinfo is not None else now_utc.replace(tzinfo=UTC)
    elif hour_utc is not None:
        dt_utc = datetime.now(UTC).replace(hour=int(hour_utc) % 24)
    else:
        dt_utc = datetime.now(UTC)
    berlin_hour = _berlin_hour(dt_utc)
    is_quiet_hours = berlin_hour >= 22 or berlin_hour < 7
    is_urgent = priority >= 5 or category in ("security", "critical", "call", "alarm")
    deliver_now = is_urgent or not is_quiet_hours
    return {
        "deliver_now": deliver_now,
        "quiet_hours": is_quiet_hours,
        "batch_to_digest": not deliver_now,
        "interruption_score": 1.0 if is_urgent else (0.2 if is_quiet_hours else 0.6),
    }


async def dispatch_push_notification(
    target: str = "all",
    title: str = "Hermes Agent",
    body: str = "",
    actions: list[dict[str, str]] | None = None,
    category: str = "general",
    session_id: str = "",
    data: dict[str, Any] | None = None,
    notify_telegram: bool = False,
) -> dict[str, Any]:
    """Dispatch push notification to Android, Windows, and Web Push subscribers."""
    notif_id = f"notif_{uuid.uuid4().hex[:10]}"
    actions = actions or []
    data = data or {}
    ts = int(time.time())

    record = {
        "id": notif_id,
        "title": title,
        "body": body,
        "actions": actions,
        "category": category,
        "session_id": session_id,
        "data": data,
        "timestamp": ts,
    }
    _append_ring(_NOTIFICATIONS, record)

    # 1. Dispatch over real-time WebSockets (Windows Desktop & Android Mobile)
    frame = {
        "jsonrpc": "2.0",
        "method": "push_notification",
        "params": record,
    }
    ws_targets: list[tuple[str, web.WebSocketResponse]] = []
    norm_target = normalize_device_id(target) if target != "all" else "all"

    for did, ws in list(_WS_CONNECTIONS.items()):
        if not ws.closed and (norm_target == "all" or normalize_device_id(did) == norm_target):
            ws_targets.append((did, ws))

    ws_delivered = 0
    for did, ws in ws_targets:
        try:
            await ws.send_json(frame)
            _log_event(did, "push_notification_sent", f"{title}: {body[:100]}")
            ws_delivered += 1
        except Exception as exc:
            log.warning("WebSocket push failed for %s: %s", did, exc)

    # 2. Dispatch via Web Push (VAPID) to browser clients
    webpush_sent = 0
    try:
        loop = asyncio.get_running_loop()
        webpush_payload = json.dumps(
            {
                "title": title,
                "body": body,
                "icon": "/icon-192.png",
                "badge": "/icon-192.png",
                "tag": notif_id,
                "data": {"id": notif_id, "session_id": session_id, "actions": actions, "category": category, **data},
                "actions": [{"action": a.get("id", ""), "title": a.get("title", "")} for a in actions[:3]],
            }
        )
        webpush_sent = await loop.run_in_executor(None, _send_web_push_sync, webpush_payload)
    except Exception as exc:
        log.warning("Web Push delivery failed: %s", exc)

    # 3. Optional Telegram dispatch (disabled by default; internal WebSockets/WebPush only unless explicitly enabled)
    if notify_telegram and os.getenv("FORWARD_DEVICE_NOTIFICATIONS_TO_TELEGRAM", "false").lower() == "true":
        btn_line = " | ".join(f"[{a.get('title')}]" for a in actions) if actions else ""
        msg = f"🔔 <b>{title}</b>\n\n{body}"
        if btn_line:
            msg += f"\n\n<i>Actions: {btn_line}</i>"
        _send_telegram(msg, thread_id=TOPIC_OFFICE)

    return {
        "ok": True,
        "notification_id": notif_id,
        "target": target,
        "ws_delivered_count": ws_delivered,
        "webpush_delivered_count": webpush_sent,
        "total_targets_reached": ws_delivered + webpush_sent,
    }


@notification_routes.post("/api/v1/notifications/push")
@notification_routes.post("/api/v1/mobile/notify")
async def api_push_notification(request: web.Request) -> web.Response:
    """REST endpoint to trigger high-priority push notifications to devices."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    target = str(body.get("target") or body.get("device_id") or "all").strip()
    title = str(body.get("title") or "Hermes Notification").strip()
    msg = str(body.get("body") or body.get("message") or body.get("text") or "").strip()
    actions = body.get("actions") if isinstance(body.get("actions"), list) else []
    category = str(body.get("category") or "general")
    session_id = str(body.get("session_id") or "").strip()
    data = body.get("data") if isinstance(body.get("data"), dict) else {}
    notify_tg = bool(body.get("notify_telegram", False))

    res = await dispatch_push_notification(
        target=target,
        title=title,
        body=msg,
        actions=actions,
        category=category,
        session_id=session_id,
        data=data,
        notify_telegram=notify_tg,
    )
    return web.json_response(res)


@notification_routes.post("/api/v1/notifications/action")
async def api_notification_action(request: web.Request) -> web.Response:
    """Callback endpoint invoked when a user clicks an interactive notification action button."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    action_id = str(body.get("action_id") or body.get("action") or "").strip().lower()
    session_id = str(body.get("session_id") or body.get("notification_id") or "").strip()
    device_id = str(body.get("device_id") or "unknown_client")
    notif_id = str(body.get("notification_id") or "")

    _log_event(device_id, "notification_action", f"Action: {action_id} for session {session_id}")

    session_approved = False
    if action_id in ("approve", "grant", "allow", "confirm") and session_id:
        approve_session(session_id)
        session_approved = True
        _send_telegram(
            f"✅ <b>Session Approved via Notification Action</b>\n"
            f"<b>Device:</b> <code>{device_id}</code>\n"
            f"<b>Session ID:</b> <code>{session_id}</code>",
            thread_id=TOPIC_OFFICE,
        )

    return web.json_response(
        {
            "ok": True,
            "action_id": action_id,
            "notification_id": notif_id,
            "session_id": session_id,
            "session_approved": session_approved,
        }
    )


def get_recent_notifications(limit: int = 30) -> list[dict[str, Any]]:
    """Return the most recent notifications up to the given limit."""
    items = list(_NOTIFICATIONS)
    return items[-limit:] if limit > 0 else items


@notification_routes.get("/api/v1/notifications")
async def api_list_notifications(request: web.Request) -> web.Response:
    """List recent in-memory notifications (delegates to notification_router in full Hub app)."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    limit = min(int(request.query.get("limit", 30)), 100)
    items = get_recent_notifications(limit)
    return web.json_response({"ok": True, "count": len(items), "notifications": items})


@notification_routes.get("/api/v1/notifications/history")
async def api_notification_history(request: web.Request) -> web.Response:
    """Query persistent historical notifications across Windows and Android devices."""
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    from .notification_store import query_notifications

    limit = int(request.query.get("limit", 50))
    app_filter = request.query.get("app")
    platform_filter = request.query.get("platform")
    search_filter = request.query.get("search")
    items = query_notifications(limit=limit, app=app_filter, platform=platform_filter, search=search_filter)
    return web.json_response({"ok": True, "count": len(items), "notifications": items})
