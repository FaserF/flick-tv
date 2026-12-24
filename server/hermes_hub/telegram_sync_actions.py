"""Cross-platform inline button action handler syncing Telegram, Web SPA, and Android."""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import logging
import os
import time
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import BOT_TOKEN
from .live_sync import publish_sync_event
from .telegram_sync_db import get_message_record, update_message_resolution_record
from .telegram_sync_sse import broadcast_thread_event
from .upstream import upstream

log = logging.getLogger("hub.telegram_sync.actions")
telegram_sync_action_routes = web.RouteTableDef()

_CONFIRM_SECRET = (os.getenv("HUB_SESSION_SECRET") or os.getenv("HERMES_API_KEY") or "hermes-confirm").encode("utf-8")
_DESTRUCTIVE_PREFIXES = ("delete:", "purge:", "ban:", "restart_all:", "wipe:", "destructive:")


def make_confirm_token(thread_id: str, message_id: str, action_id: str, user_id: str) -> str:
    """Create a short-lived HMAC-SHA256 confirmation token for destructive actions."""
    bucket = int(time.time() // 300)
    raw = f"{thread_id}:{message_id}:{action_id}:{user_id}:{bucket}".encode()
    return hmac.new(_CONFIRM_SECRET, raw, hashlib.sha256).hexdigest()[:24]


def verify_confirm_token(token: str, thread_id: str, message_id: str, action_id: str, user_id: str) -> bool:
    """Verify confirmation token against current or previous 5-minute window."""
    if not token:
        return False
    now_bucket = int(time.time() // 300)
    for bucket in (now_bucket, now_bucket - 1):
        raw = f"{thread_id}:{message_id}:{action_id}:{user_id}:{bucket}".encode()
        expected = hmac.new(_CONFIRM_SECRET, raw, hashlib.sha256).hexdigest()[:24]
        if hmac.compare_digest(token, expected):
            return True
    return False


async def _sync_telegram_reply_markup(
    chat_id: str,
    telegram_message_id: str,
    resolved_label: str,
) -> bool:
    """Replace inline keyboard on Telegram message with resolved status badge."""
    if not BOT_TOKEN or not chat_id or not telegram_message_id or not telegram_message_id.isdigit():
        return False
    payload: dict[str, Any] = {
        "chat_id": int(chat_id) if chat_id.lstrip("-").isdigit() else chat_id,
        "message_id": int(telegram_message_id),
        "reply_markup": {"inline_keyboard": [[{"text": f"✅ {resolved_label[:48]}", "callback_data": "noop:resolved"}]]},
    }
    try:
        async with upstream.http.post(
            f"https://api.telegram.org/bot{BOT_TOKEN}/editMessageReplyMarkup",
            json=payload,
        ) as resp:
            return resp.status < 400
    except Exception as exc:
        log.debug("editMessageReplyMarkup sync skipped: %s", exc)
        return False


def _feedback_label(action_id: str) -> str:
    if action_id.startswith(("fb:up", "fb:helpful", "fb:useful")):
        return "Hilfreich"
    if action_id.startswith(("fb:snooze", "snooze:")):
        return "2h pausiert"
    if action_id.startswith(("fb:less", "mute:")):
        return "Weniger davon"
    if action_id.startswith(("ack:", "confirm:")):
        return "Bestätigt"
    return action_id[:32]


async def _execute_thread_action(request: web.Request) -> web.Response:
    from . import telegram_sync as sync_mod

    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    tid = request.match_info["thread_id"]
    thread = await asyncio.to_thread(sync_mod._get_thread_sync, tid, uid)
    if not thread:
        return web.json_response({"error": "thread not found"}, status=404)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)

    action_id = str(body.get("action_id") or body.get("callback_data") or body.get("action") or "").strip()
    message_id = str(body.get("message_id") or body.get("msg_id") or "").strip()
    confirm_token = str(body.get("confirm_token") or "").strip()
    resolved_by = str(body.get("resolved_by") or request.get("auth_device_id") or "web").strip()[:64]
    if not action_id:
        return web.json_response({"error": "missing action_id"}, status=400)

    if action_id.startswith(_DESTRUCTIVE_PREFIXES) and not verify_confirm_token(
        confirm_token, tid, message_id, action_id, uid
    ):
        token = make_confirm_token(tid, message_id, action_id, uid)
        return web.json_response(
            {
                "ok": False,
                "requires_confirmation": True,
                "confirm_token": token,
                "message": None,
                "resolved_by": "",
            },
            status=200,
        )

    label = _feedback_label(action_id)
    updated_msg = None
    if message_id:
        existing = await asyncio.to_thread(get_message_record, sync_mod.SYNC_DB_PATH, tid, uid, message_id)
        if existing:
            updated_msg = await asyncio.to_thread(
                update_message_resolution_record,
                sync_mod.SYNC_DB_PATH,
                tid,
                uid,
                message_id,
                f"{resolved_by}:{label}",
            )
            tg_mid = str(existing.get("telegram_message_id") or "")
            if tg_mid:
                await _sync_telegram_reply_markup(str(thread.get("telegram_chat_id") or uid), tg_mid, label)

    sync_payload = {
        "thread_id": tid,
        "message_id": message_id,
        "action_id": action_id,
        "label": label,
        "resolved_by": f"{resolved_by}:{label}",
        "message": updated_msg,
        "ts": time.time(),
    }
    await broadcast_thread_event(uid, "action_sync", sync_payload)
    await publish_sync_event(uid, "chat.action_sync", sync_payload, origin_device_id=resolved_by)

    return web.json_response(
        {
            "ok": True,
            "requires_confirmation": False,
            "confirm_token": None,
            "message": updated_msg,
            "resolved_by": f"{resolved_by}:{label}",
        }
    )


@telegram_sync_action_routes.post("/api/v1/chats/threads/{thread_id}/actions")
async def api_thread_action(request: web.Request) -> web.Response:
    """Canonical action endpoint syncing button resolution across Telegram, Web, and Android."""
    return await _execute_thread_action(request)


@telegram_sync_action_routes.post("/api/v1/threads/{thread_id}/actions")
async def api_thread_action_alias(request: web.Request) -> web.Response:
    """Backwards-compatible alias for `/api/v1/chats/threads/{thread_id}/actions`."""
    return await _execute_thread_action(request)
