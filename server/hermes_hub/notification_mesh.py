"""Cross-device Notification Sync Mesh with 7-day retention & OS-wide dismiss broadcast.

States: `active`, `ai_digest`, `snoozed`, `dismissed_ai`, `dismissed_user`.
- AI Soft-Dismiss moves an item to `dismissed_ai`.
- Manual User Dismiss broadcasts native OS cancellation across ALL `origin_os_keys`
  and moves the item to `dismissed_user` for 7 days.
- Restore revives an item to `active` and records negative PG18 feedback when restoring
  from `dismissed_ai`, returning an `"Allow next time?"` reflex prompt cue.
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
import uuid
from typing import Any

from aiohttp import web

from . import notification_ai_assistant as ai_assistant
from . import notification_vector_learner as learner
from .auth import request_user
from .config import DATA_DIR
from .live_sync import publish_sync_event
from .mobile_link import (
    _WS_CONNECTIONS,
    _check_mobile_auth,
    dispatch_mobile_command,
    normalize_device_id,
)
from .notification_source_registry import (  # noqa: F401
    dispatch_source_dismiss,
    notification_source_routes,
)

log = logging.getLogger("hub.notification_mesh")
notification_mesh_routes = web.RouteTableDef()

MESH_FILE = os.path.join(DATA_DIR, "notification_mesh.json")
RETENTION_SECONDS = 7 * 86400.0
MAX_ITEMS = 500
VALID_STATES = frozenset({"active", "ai_digest", "snoozed", "dismissed_ai", "dismissed_user"})
TAB_STATES: dict[str, set[str]] = {
    "active": {"active"},
    "digest": {"ai_digest"},
    "snoozed": {"snoozed"},
    "dismissed": {"dismissed_ai", "dismissed_user"},
    "all": set(VALID_STATES),
}

_MESH_ITEMS: dict[str, dict[str, Any]] = {}


def reset_mesh_store() -> None:
    """Clear in-memory mesh items & triage fingerprint cache (intended for unit tests)."""
    _MESH_ITEMS.clear()
    ai_assistant.reset_triage_cache()


def _load_mesh() -> None:
    if _MESH_ITEMS or not os.path.isfile(MESH_FILE):
        return
    try:
        with open(MESH_FILE, encoding="utf-8") as fh:
            raw = json.load(fh)
        if isinstance(raw, dict):
            _MESH_ITEMS.update({str(k): v for k, v in raw.items() if isinstance(v, dict)})
    except (OSError, ValueError) as exc:
        log.warning("Failed to load notification mesh store: %s", exc)


def _save_mesh() -> None:
    try:
        os.makedirs(os.path.dirname(MESH_FILE), exist_ok=True)
        tmp = f"{MESH_FILE}.tmp"
        with open(tmp, "w", encoding="utf-8") as fh:
            json.dump(_MESH_ITEMS, fh, indent=2, ensure_ascii=False)
        os.replace(tmp, MESH_FILE)
    except OSError as exc:
        log.debug("Failed to persist notification mesh store: %s", exc)


def _infer_source(device_id: str, explicit: str = "") -> str:
    if explicit:
        return explicit.strip().lower()
    low = (device_id or "").lower()
    if any(k in low for k in ("redroid", "virtual", "google-hermes")):
        return "redroid"
    if "windows" in low or "pc" in low or "desktop" in low:
        return "windows"
    if "tv" in low:
        return "tv"
    return "phone"


def purge_expired_dismissed(now: float | None = None) -> int:
    """Remove dismissed items older than the 7-day retention window."""
    ts = time.time() if now is None else float(now)
    cutoff = ts - RETENTION_SECONDS
    removed = 0
    for mid, item in list(_MESH_ITEMS.items()):
        if item.get("state") in ("dismissed_ai", "dismissed_user"):
            dismissed_at = float(item.get("dismissed_at") or item.get("updated_at") or 0.0)
            if dismissed_at <= cutoff:
                _MESH_ITEMS.pop(mid, None)
                removed += 1
    if removed:
        _save_mesh()
    return removed


def _merge_origin_keys(target: dict[str, str], device_id: str, os_key: str) -> None:
    if device_id and os_key:
        target[normalize_device_id(device_id)] = str(os_key)


def _find_exact_duplicate(package_name: str, title: str, body: str, fingerprint: str = "") -> dict[str, Any] | None:
    pkg = package_name.strip().lower()
    t_low = title.strip().lower()
    b_low = body.strip().lower()
    for item in _MESH_ITEMS.values():
        if item.get("state") not in ("active", "ai_digest", "snoozed"):
            continue
        if fingerprint and item.get("content_fingerprint") == fingerprint:
            return item
        if (
            str(item.get("package_name") or "").lower() == pkg
            and str(item.get("title") or "").strip().lower() == t_low
            and str(item.get("body") or "").strip().lower() == b_low
        ):
            return item
    return None


async def ingest_mesh_notification(
    payload: dict[str, Any],
    *,
    allow_llm: bool = True,
    now: float | None = None,
) -> dict[str, Any]:
    """Ingest a notification into the cross-device mesh with dedup & 3-tier AI triage."""
    _load_mesh()
    ts = time.time() if now is None else float(now)
    purge_expired_dismissed(ts)

    device_id = normalize_device_id(str(payload.get("device_id") or "phone"))
    source = _infer_source(device_id, str(payload.get("source") or ""))
    os_key = str(payload.get("os_key") or payload.get("key") or payload.get("id") or f"os_{uuid.uuid4().hex[:8]}")
    pkg = str(payload.get("package_name") or payload.get("package") or "").strip().lower()
    title = str(payload.get("title") or "").strip()
    body = str(payload.get("body") or payload.get("text") or "").strip()
    src_plugin = str(payload.get("source_plugin_id") or f"source-{source}").strip().lower()
    dedup_key = str(payload.get("dedup_key") or os_key).strip()
    fingerprint = str(payload.get("content_fingerprint") or ai_assistant.compute_content_fingerprint(src_plugin, dedup_key, title, body))

    existing = _find_exact_duplicate(pkg, title, body, fingerprint=fingerprint)
    if existing is None:
        sem_dup = await learner.find_semantic_duplicate(pkg, title, body)
        if sem_dup is not None:
            existing = _MESH_ITEMS.get(str(sem_dup.get("id") or ""))

    if existing is not None:
        origin_keys = existing.setdefault("origin_os_keys", {})
        _merge_origin_keys(origin_keys, device_id, os_key)
        existing["updated_at"] = ts
        _save_mesh()
        return {"ok": True, "duplicate": True, "item": existing}

    effective_allow_llm = allow_llm and not bool(payload.get("skip_llm", False)) and payload.get("llm_tokens") != 0
    triage = await ai_assistant.triage_notification({**payload, "source_plugin_id": src_plugin, "dedup_key": dedup_key, "content_fingerprint": fingerprint}, allow_llm=effective_allow_llm)
    state = "dismissed_ai" if triage.get("soft_dismiss") else str(payload.get("state") or "active")
    if state not in VALID_STATES:
        state = "active"

    mid = str(payload.get("mesh_id") or f"nm_{uuid.uuid4().hex[:10]}")
    origin_keys = dict(payload.get("origin_os_keys") or {}) if isinstance(payload.get("origin_os_keys"), dict) else {}
    _merge_origin_keys(origin_keys, device_id, os_key)

    item: dict[str, Any] = {
        "id": mid,
        "schema_version": "2.0",
        "source": source,
        "source_plugin_id": src_plugin,
        "dedup_key": dedup_key,
        "content_fingerprint": fingerprint,
        "thread_id": str(payload.get("thread_id") or ""),
        "access_mode": str(payload.get("access_mode") or "full_access"),
        "device_id": device_id,
        "package_name": pkg,
        "app_name": str(payload.get("app_name") or payload.get("app") or pkg),
        "title": title,
        "body": body,
        "category": str(triage.get("category") or payload.get("category") or "general"),
        "priority": int(triage.get("priority") or payload.get("priority") or 3),
        "state": state,
        "can_reply": bool(payload.get("can_reply", False)),
        "actions": list(payload.get("actions") or []),
        "metadata": dict(payload.get("metadata") or {}),
        "origin_os_keys": origin_keys,
        "ai_tier": triage.get("tier"),
        "ai_summary": triage.get("summary") or title,
        "ai_draft_reply": triage.get("ai_draft_reply"),
        "auto_send": False,
        "llm_tokens": 0 if triage.get("skipped_llm") else triage.get("llm_tokens"),
        "dismiss_reason": "ai_soft_dismiss" if state == "dismissed_ai" else "",
        "dismissed_at": ts if state == "dismissed_ai" else 0.0,
        "created_at": ts,
        "updated_at": ts,
    }
    _MESH_ITEMS[mid] = item
    if len(_MESH_ITEMS) > MAX_ITEMS:
        oldest = sorted(_MESH_ITEMS.values(), key=lambda x: float(x.get("updated_at") or 0.0))
        for drop in oldest[: len(_MESH_ITEMS) - MAX_ITEMS]:
            _MESH_ITEMS.pop(drop["id"], None)

    await learner.upsert_ledger_entry(item)
    _save_mesh()
    return {"ok": True, "duplicate": False, "item": item}


def list_mesh_notifications(
    *,
    tab: str = "active",
    source: str = "all",
    limit: int = 100,
    now: float | None = None,
) -> list[dict[str, Any]]:
    """List mesh items filtered by tab and source after purging expired 7d dismissals."""
    _load_mesh()
    purge_expired_dismissed(now)
    allowed_states = TAB_STATES.get((tab or "active").lower(), TAB_STATES["active"])
    src = (source or "all").strip().lower()
    items = [
        it
        for it in _MESH_ITEMS.values()
        if it.get("state") in allowed_states and (src == "all" or str(it.get("source") or "").lower() == src)
    ]
    items.sort(key=lambda x: float(x.get("updated_at") or 0.0), reverse=True)
    return items[: max(1, min(int(limit), 200))]


async def _broadcast_os_dismiss(item: dict[str, Any]) -> list[dict[str, str]]:
    """Broadcast native OS cancellation frames across ALL `origin_os_keys`."""
    broadcasts: list[dict[str, str]] = []
    origin_keys = item.get("origin_os_keys") or {}
    for dev_id, os_key in list(origin_keys.items()):
        entry = {"device_id": dev_id, "os_key": str(os_key)}
        broadcasts.append(entry)
        ws = _WS_CONNECTIONS.get(dev_id)
        if ws is not None and not getattr(ws, "closed", True):
            frame = {
                "type": "notification_dismiss_os",
                "data": {"id": item["id"], "key": str(os_key), "os_key": str(os_key), "device_id": dev_id},
            }
            try:
                await ws.send_json(frame)
            except (ConnectionResetError, RuntimeError, OSError) as exc:
                log.debug("OS dismiss WS send skipped for %s: %s", dev_id, exc)
    return broadcasts


async def dismiss_mesh_notification(
    mid: str,
    *,
    mode: str = "user",
    reason: str = "",
    user_id: str = "system",
    now: float | None = None,
) -> dict[str, Any] | None:
    """Dismiss a mesh item (`ai` -> soft-dismiss; `user` -> OS-wide cancel + 7d retention)."""
    _load_mesh()
    item = _MESH_ITEMS.get(mid)
    if item is None:
        return None
    ts = time.time() if now is None else float(now)
    is_ai = mode.strip().lower() == "ai"
    item["state"] = "dismissed_ai" if is_ai else "dismissed_user"
    item["dismiss_reason"] = reason or ("ai_soft_dismiss" if is_ai else "user_dismiss")
    item["dismissed_at"] = ts
    item["updated_at"] = ts

    broadcasts: list[dict[str, str]] = []
    remote_result: dict[str, Any] | None = None
    if not is_ai:
        broadcasts = await _broadcast_os_dismiss(item)
        src_plugin = str(item.get("source_plugin_id") or "")
        if src_plugin and src_plugin not in ("source-android-os", "source-windows-os", "source-redroid"):
            remote_result = await dispatch_source_dismiss(src_plugin, item)
        await publish_sync_event(
            user_id,
            "notification_mesh.dismissed",
            {"id": mid, "state": "dismissed_user", "origin_os_keys": item.get("origin_os_keys", {})},
        )
    await learner.upsert_ledger_entry(item)
    _save_mesh()
    return {"ok": True, "item": item, "os_dismiss_broadcasts": broadcasts, "remote_dismiss": remote_result}


async def restore_mesh_notification(
    mid: str,
    *,
    user_id: str = "system",
    now: float | None = None,
) -> dict[str, Any] | None:
    """Restore a dismissed item to `active` and log negative feedback if previously AI-dismissed."""
    _load_mesh()
    item = _MESH_ITEMS.get(mid)
    if item is None:
        return None
    ts = time.time() if now is None else float(now)
    was_ai = item.get("state") == "dismissed_ai"
    item["state"] = "active"
    item["dismiss_reason"] = ""
    item["dismissed_at"] = 0.0
    item["updated_at"] = ts

    feedback: dict[str, Any] | None = None
    if was_ai:
        feedback = await learner.record_restore_feedback(
            str(item.get("package_name") or ""),
            str(item.get("category") or "general"),
            notif_id=mid,
        )
    await learner.upsert_ledger_entry(item)
    await publish_sync_event(user_id, "notification_mesh.restored", {"id": mid, "was_ai_dismissed": was_ai})
    _save_mesh()
    return {
        "ok": True,
        "item": item,
        "feedback_recorded": feedback is not None,
        "feedback": feedback,
        "allow_next_time_prompt": was_ai,
    }


def _authorized_user(request: web.Request) -> str | None:
    uid = request_user(request)
    if uid:
        return uid
    if _check_mobile_auth(request):
        return str(request.headers.get("X-Device-Id") or "mobile")
    return None


@notification_mesh_routes.get("/api/v1/notifications/mesh")
async def api_mesh_list(request: web.Request) -> web.Response:
    if not _authorized_user(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    tab = str(request.query.get("tab") or "active")
    source = str(request.query.get("source") or "all")
    limit = int(request.query.get("limit") or 100)
    items = list_mesh_notifications(tab=tab, source=source, limit=limit)
    return web.json_response({"ok": True, "tab": tab, "source": source, "count": len(items), "items": items})


@notification_mesh_routes.post("/api/v1/notifications/mesh/ingest")
async def api_mesh_ingest(request: web.Request) -> web.Response:
    if not _authorized_user(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    res = await ingest_mesh_notification(body if isinstance(body, dict) else {})
    return web.json_response(res)


@notification_mesh_routes.post("/api/v1/notifications/mesh/{id}/dismiss")
async def api_mesh_dismiss(request: web.Request) -> web.Response:
    uid = _authorized_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json() if request.can_read_body else {}
    except (ValueError, TypeError):
        body = {}
    mode = str((body or {}).get("mode") or "user")
    reason = str((body or {}).get("reason") or "")
    res = await dismiss_mesh_notification(request.match_info["id"], mode=mode, reason=reason, user_id=uid)
    if res is None:
        return web.json_response({"error": "not found"}, status=404)
    return web.json_response(res)


@notification_mesh_routes.post("/api/v1/notifications/mesh/{id}/restore")
async def api_mesh_restore(request: web.Request) -> web.Response:
    uid = _authorized_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    res = await restore_mesh_notification(request.match_info["id"], user_id=uid)
    if res is None:
        return web.json_response({"error": "not found"}, status=404)
    return web.json_response(res)


@notification_mesh_routes.post("/api/v1/notifications/mesh/{id}/send_draft")
async def api_mesh_send_draft(request: web.Request) -> web.Response:
    uid = _authorized_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    _load_mesh()
    mid = request.match_info["id"]
    item = _MESH_ITEMS.get(mid)
    if item is None:
        return web.json_response({"error": "not found"}, status=404)
    try:
        body = await request.json() if request.can_read_body else {}
    except (ValueError, TypeError):
        body = {}
    text = str((body or {}).get("text") or item.get("ai_draft_reply") or "").strip()
    if not text:
        return web.json_response({"error": "no draft reply text provided"}, status=400)
    origin_keys = item.get("origin_os_keys") or {}
    target_dev = str((body or {}).get("device_id") or next(iter(origin_keys.keys()), item.get("device_id") or ""))
    os_key = origin_keys.get(target_dev, "")
    dispatch = await dispatch_mobile_command(
        "notification_reply",
        {"key": os_key, "text": text, "notification_id": mid, "_owner_authenticated": True},
        device_id=target_dev,
    )
    item["last_reply"] = text
    item["updated_at"] = time.time()
    _save_mesh()
    await publish_sync_event(uid, "notification_mesh.replied", {"id": mid, "device_id": target_dev})
    return web.json_response({"ok": bool(dispatch.get("ok")), "id": mid, "dispatch": dispatch})


@notification_mesh_routes.post("/api/v1/notifications/mesh/{id}/reflex")
async def api_mesh_reflex(request: web.Request) -> web.Response:
    uid = _authorized_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    _load_mesh()
    mid = request.match_info["id"]
    item = _MESH_ITEMS.get(mid)
    if item is None:
        return web.json_response({"error": "not found"}, status=404)
    try:
        body = await request.json() if request.can_read_body else {}
    except (ValueError, TypeError):
        body = {}
    pattern = str((body or {}).get("pattern") or item.get("title") or "").strip()
    action = str((body or {}).get("action") or "allow").strip().lower()
    rule = await learner.save_reflex_playbook(
        str(item.get("package_name") or "*"),
        pattern,
        action=action,
        metadata={"origin_mesh_id": mid, "created_by": uid},
    )
    if (body or {}).get("restore", True) and item.get("state") == "dismissed_ai":
        await restore_mesh_notification(mid, user_id=uid)
    return web.json_response({"ok": True, "reflex": rule})


def enqueue_mesh_ingest_background(payload: dict[str, Any]) -> None:
    """Best-effort fire-and-forget mesh ingest when an event loop is running."""
    try:
        loop = asyncio.get_running_loop()
        loop.create_task(ingest_mesh_notification(payload, allow_llm=False))
    except RuntimeError:
        log.debug("No running loop for background mesh ingest")
