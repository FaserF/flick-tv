"""Internal multi-surface notification delivery endpoint (`POST /api/v1/internal/surface-deliver`)."""

from __future__ import annotations

import hmac
import json
import logging
import os
import time
import uuid
from typing import Any

from aiohttp import web

from .auth import request_user
from .notification_router import route_user_notification
from .notifications import dispatch_push_notification
from .ntfy import publish_ntfy
from .telegram_notify_state import maybe_publish_tv_hud_mqtt, record_sent_notification
from .users_context import load_topic_thread_map

log = logging.getLogger("hub.surface_deliver")
surface_deliver_routes = web.RouteTableDef()


def _is_internal_authorized(request: web.Request) -> bool:
    if request_user(request):
        return True
    auth_hdr = request.headers.get("Authorization", "")
    token = auth_hdr[7:].strip() if auth_hdr.lower().startswith("bearer ") else ""
    if not token:
        token = (
            request.headers.get("X-Mobile-Token", "").strip()
            or request.headers.get("X-Api-Key", "").strip()
        )
    if not token:
        return False
    for key in (
        "HUB_SHARED_SECRET",
        "HERMES_API_KEY",
        "MOBILE_LINK_TOKEN",
        "AEGISBOT_CONNECTOR_TOKEN",
        "AEGISBOT_TOKEN",
    ):
        expected = os.getenv(key, "").strip()
        if expected and hmac.compare_digest(token, expected):
            return True
    return False


@surface_deliver_routes.post("/api/v1/internal/surface-deliver")
async def api_internal_surface_deliver(request: web.Request) -> web.Response:
    """Deliver a unified notification envelope across Web, Android (ntfy), Desktop, and TV/HA."""
    if not _is_internal_authorized(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
        if not isinstance(body, dict):
            return web.json_response({"error": "invalid json object"}, status=400)
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)

    title = str(body.get("title") or "Hermes").strip()
    message = str(body.get("message") or body.get("body") or "").strip()
    if not title and not message:
        return web.json_response({"error": "title or message required"}, status=400)

    surface = str(body.get("surface") or "all").strip().lower()
    target = str(body.get("target_device") or body.get("target") or "all").strip()
    topic = str(body.get("topic") or "smarthome").strip().lower()
    triage_tier = str(body.get("triage_tier") or "normal").strip().lower()
    replace_tag = str(body.get("replace_tag") or body.get("tag") or "").strip()
    notice_id = str(body.get("id") or replace_tag or f"surf_{uuid.uuid4().hex[:10]}")
    actions = body.get("actions") if isinstance(body.get("actions"), list) else []
    user_id = str(
        body.get("user_id")
        or request_user(request)
        or (os.getenv("TELEGRAM_ALLOWED_USER_ID", "").split(",")[0].strip())
        or "owner"
    )
    priority_map = {"critical": 5, "urgent": 5, "normal": 3, "ambient": 2, "silent": 1}
    priority = int(body.get("priority") or priority_map.get(triage_tier, 3))

    topic_map = load_topic_thread_map()
    record_sent_notification(
        notice_id=notice_id,
        title=title,
        body=message,
        topic_id=int(topic_map.get(topic, 0) or 0),
        tag=replace_tag,
        triage_tier=triage_tier,
    )

    delivered: dict[str, Any] = {"notice_id": notice_id, "surface": surface, "ts": time.time()}

    if surface in ("all", "web", "desktop", "android"):
        delivered["inbox"] = await route_user_notification(
            user_id=user_id,
            title=title,
            body=message,
            category=topic,
            priority=priority,
            target_device=target if target != "all" else "auto",
            actions=actions,
        )
        delivered["push"] = await dispatch_push_notification(
            target=target,
            title=title,
            body=message,
            actions=actions,
            category=topic,
            session_id=str(body.get("session_id") or ""),
            data={
                "id": notice_id,
                "replace_tag": replace_tag,
                "topic": topic,
                "triage_tier": triage_tier,
                "expandable_details": str(body.get("expandable_details") or ""),
                "live_card": body.get("live_card"),
                "url": str(body.get("url") or ""),
            },
            notify_telegram=False,
        )

    if surface in ("all", "android") and body.get("ntfy", True):
        ntfy_topic = str(body.get("ntfy_topic") or os.getenv("NTFY_DEFAULT_TOPIC", "hermes_link_alerts"))
        ntfy_payload = json.dumps(
            {
                "id": notice_id,
                "replace_tag": replace_tag,
                "topic": topic,
                "title": title,
                "message": message,
                "triage_tier": triage_tier,
                "actions": actions,
            },
            ensure_ascii=False,
        )
        delivered["ntfy"] = await publish_ntfy(
            topic=ntfy_topic,
            title=title,
            message=ntfy_payload,
            priority=priority,
            click_url=str(body.get("url") or ""),
        )

    if surface in ("all", "tv", "ha") or body.get("notify_ha"):
        delivered["tv_hud_mqtt"] = await maybe_publish_tv_hud_mqtt(
            notice_id=notice_id,
            title=title,
            message=message,
            triage_tier=triage_tier,
            occurrence_count=int(body.get("occurrence_count") or 1),
            expandable_details=str(body.get("expandable_details") or ""),
        )

    return web.json_response({"ok": True, "delivered": delivered})
