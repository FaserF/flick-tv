"""Smart active-device notification router, per-category matrix, and cross-device state sync."""

from __future__ import annotations

import json
import logging
import os
import time
import uuid
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import DATA_DIR
from .live_sync import get_active_device, publish_sync_event
from .notifications import evaluate_interruption_policy

log = logging.getLogger("hub.notification_router")
notification_router_routes = web.RouteTableDef()

PREFS_FILE = os.path.join(DATA_DIR, "notification_preferences.json")
INBOX_FILE = os.path.join(DATA_DIR, "notification_inbox.json")
MAX_INBOX_PER_USER = 100


def _load_json(path: str) -> dict[str, Any]:
    if not os.path.isfile(path):
        return {}
    try:
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
            return data if isinstance(data, dict) else {}
    except (OSError, ValueError) as exc:
        log.warning("Failed reading %s: %s", path, exc)
        return {}


def _save_json(path: str, data: dict[str, Any]) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = f"{path}.tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2, ensure_ascii=False)
    os.replace(tmp, path)


def get_notification_prefs(user_id: str) -> dict[str, Any]:
    """Return user notification routing preferences & category matrix."""
    all_prefs = _load_json(PREFS_FILE)
    uid = str(user_id)
    stored = all_prefs.get(uid, {})
    return {
        "smart_active_routing": bool(stored.get("smart_active_routing", True)),
        "quiet_hours_enabled": bool(stored.get("quiet_hours_enabled", True)),
        "quiet_start_hour": int(stored.get("quiet_start_hour", 22)),
        "quiet_end_hour": int(stored.get("quiet_end_hour", 7)),
        "escalate_after_seconds": int(stored.get("escalate_after_seconds", 90)),
        "telegram_mirror_urgent": bool(stored.get("telegram_mirror_urgent", True)),
        "categories": stored.get(
            "categories",
            {
                "general": {"enabled": True, "priority": 3},
                "chat": {"enabled": True, "priority": 4},
                "security": {"enabled": True, "priority": 5},
                "automation": {"enabled": True, "priority": 2},
                "system": {"enabled": True, "priority": 3},
            },
        ),
        "muted_devices": list(stored.get("muted_devices", [])),
    }


def save_notification_prefs(user_id: str, patch: dict[str, Any]) -> dict[str, Any]:
    all_prefs = _load_json(PREFS_FILE)
    cur = get_notification_prefs(user_id)
    for k in (
        "smart_active_routing",
        "quiet_hours_enabled",
        "quiet_start_hour",
        "quiet_end_hour",
        "escalate_after_seconds",
        "telegram_mirror_urgent",
        "categories",
        "muted_devices",
    ):
        if k in patch:
            cur[k] = patch[k]
    all_prefs[str(user_id)] = cur
    _save_json(PREFS_FILE, all_prefs)
    return cur


async def route_user_notification(
    user_id: str,
    title: str,
    body: str,
    category: str = "general",
    priority: int = 3,
    target_device: str = "auto",
    actions: list[dict[str, str]] | None = None,
) -> dict[str, Any]:
    """Route notification to the active device first (or target), respecting quiet hours."""
    uid = str(user_id)
    prefs = get_notification_prefs(uid)
    cat_cfg = prefs["categories"].get(category, {"enabled": True, "priority": priority})
    if not cat_cfg.get("enabled", True) and priority < 5:
        return {"ok": True, "suppressed": True, "reason": "category_disabled"}

    policy = evaluate_interruption_policy(priority=priority, category=category)
    if prefs["quiet_hours_enabled"] and not policy["deliver_now"]:
        delivery_mode = "digest_quiet"
    else:
        delivery_mode = "immediate"

    resolved_target = target_device
    if target_device == "auto" and prefs["smart_active_routing"]:
        active = get_active_device(uid)
        if active and active["device_id"] not in prefs["muted_devices"]:
            resolved_target = str(active["device_id"])
        else:
            resolved_target = "all"

    notif = {
        "id": f"ntf_{uuid.uuid4().hex[:10]}",
        "user_id": uid,
        "title": title[:160],
        "body": body[:1000],
        "category": category,
        "priority": priority,
        "target_device": resolved_target,
        "delivery_mode": delivery_mode,
        "state": "unread",
        "actions": actions or [],
        "created_at": time.time(),
        "updated_at": time.time(),
    }

    inbox_all = _load_json(INBOX_FILE)
    user_list = list(inbox_all.get(uid, []))
    user_list.append(notif)
    inbox_all[uid] = user_list[-MAX_INBOX_PER_USER:]
    _save_json(INBOX_FILE, inbox_all)

    await publish_sync_event(uid, "notification.created", notif)
    try:
        from .notification_mesh import enqueue_mesh_ingest_background

        enqueue_mesh_ingest_background(
            {
                "device_id": resolved_target if resolved_target != "all" else "hub",
                "source": "hub",
                "os_key": notif["id"],
                "package_name": "hermes.hub",
                "app_name": "Hermes Hub",
                "title": notif["title"],
                "body": notif["body"],
                "category": notif["category"],
                "priority": notif["priority"],
            }
        )
    except Exception as exc:
        log.debug("Mesh ingest enqueue skipped: %s", exc)
    return {"ok": True, "notification": notif}


def update_notification_state_sync(
    user_id: str,
    notif_id: str,
    new_state: str,
    snooze_until: float = 0.0,
) -> dict[str, Any] | None:
    uid = str(user_id)
    inbox_all = _load_json(INBOX_FILE)
    user_list = list(inbox_all.get(uid, []))
    updated_item: dict[str, Any] | None = None
    for item in user_list:
        if item.get("id") == notif_id:
            item["state"] = new_state
            item["updated_at"] = time.time()
            if snooze_until > 0:
                item["snooze_until"] = snooze_until
            updated_item = item
            break
    if updated_item is None:
        return None
    inbox_all[uid] = user_list
    _save_json(INBOX_FILE, inbox_all)
    return updated_item


@notification_router_routes.get("/api/v1/notifications")
async def api_list_notifications(request: web.Request) -> web.Response:
    from .mobile_link import _check_mobile_auth
    from .notifications import get_recent_notifications

    uid = request_user(request)
    if not uid and not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    inbox_all = _load_json(INBOX_FILE)
    inbox_items = list(reversed(inbox_all.get(str(uid), []))) if uid else []
    seen_ids = {str(n.get("id")) for n in inbox_items if n.get("id")}
    pushed_items = [n for n in reversed(get_recent_notifications(limit=100)) if str(n.get("id")) not in seen_ids]
    merged = inbox_items + pushed_items
    limit = int(request.query.get("limit", 100))
    if limit > 0:
        merged = merged[:limit]
    return web.json_response({"ok": True, "count": len(merged), "notifications": merged})


@notification_router_routes.post("/api/v1/notifications/send")
async def api_send_notification(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    res = await route_user_notification(
        user_id=uid,
        title=str(body.get("title") or "Hermes"),
        body=str(body.get("body") or ""),
        category=str(body.get("category") or "general"),
        priority=int(body.get("priority") or 3),
        target_device=str(body.get("target_device") or "auto"),
        actions=body.get("actions") if isinstance(body.get("actions"), list) else None,
    )
    return web.json_response(res)


@notification_router_routes.post("/api/v1/notifications/{nid}/state")
async def api_update_notification_state(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    nid = request.match_info["nid"]
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    new_state = str(body.get("state") or "dismissed").strip().lower()
    if new_state not in ("read", "unread", "dismissed", "snoozed", "replied"):
        return web.json_response({"error": "invalid state"}, status=400)
    snooze_sec = int(body.get("snooze_seconds") or 0)
    snooze_until = time.time() + snooze_sec if snooze_sec > 0 else 0.0
    updated = update_notification_state_sync(uid, nid, new_state, snooze_until=snooze_until)
    if not updated:
        from .notifications import get_recent_notifications

        for item in get_recent_notifications(limit=100):
            if str(item.get("id")) == str(nid):
                item["state"] = new_state
                item["updated_at"] = time.time()
                if snooze_until > 0:
                    item["snooze_until"] = snooze_until
                updated = item
                break
    if not updated:
        return web.json_response({"error": "notification not found"}, status=404)
    origin = str(request.get("auth_device_id") or body.get("origin_device_id") or "app")
    await publish_sync_event(
        uid,
        "notification.state_changed",
        {"id": nid, "state": new_state, "snooze_until": snooze_until},
        origin_device_id=origin,
    )
    return web.json_response({"ok": True, "notification": updated})


@notification_router_routes.get("/api/v1/notifications/preferences")
async def api_get_notification_prefs(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    return web.json_response({"ok": True, "preferences": get_notification_prefs(uid)})


@notification_router_routes.patch("/api/v1/notifications/preferences")
async def api_patch_notification_prefs(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    prefs = save_notification_prefs(uid, body)
    await publish_sync_event(uid, "notification.preferences_updated", prefs)
    return web.json_response({"ok": True, "preferences": prefs})


@notification_router_routes.post("/api/v1/notifications/mark-all-read")
async def api_mark_all_notifications_read(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    from .notifications import get_recent_notifications

    inbox_all = _load_json(INBOX_FILE)
    user_list = list(inbox_all.get(str(uid), []))
    updated_count = 0
    now = time.time()
    for item in user_list:
        if item.get("state", "unread") == "unread":
            item["state"] = "read"
            item["updated_at"] = now
            updated_count += 1
    inbox_all[str(uid)] = user_list
    _save_json(INBOX_FILE, inbox_all)

    for item in get_recent_notifications(limit=100):
        if item.get("state", "unread") == "unread":
            item["state"] = "read"
            item["updated_at"] = now
            updated_count += 1

    await publish_sync_event(uid, "notifications.marked_all_read", {"updated": updated_count})
    return web.json_response({"ok": True, "updated": updated_count})
