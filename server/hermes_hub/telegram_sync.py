"""Bidirectional live chat sync across Web, Android, and Telegram (10 canonical topics)."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import sqlite3
import time
import uuid
from collections.abc import AsyncIterator
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import BOT_TOKEN, DATA_DIR
from .hermes_profiles import (
    get_session_profile,
    get_specialist_messages,
    resolve_session_alias,
)
from .live_sync import publish_sync_event
from .telegram_sync_db import (
    append_message_record,
    filter_threads_by_query,
    list_thread_messages_record,
    open_sync_db,
)
from .telegram_sync_ops import (
    consume_sse_chat_events,
    delete_thread_record,
    insert_thread_record,
    update_thread_record,
)
from .telegram_sync_sse import broadcast_thread_event
from .upstream import UpstreamError, upstream
from .users import can_access_session
from .users_context import detect_topic_slug, get_canonical_topics

log = logging.getLogger("hub.telegram_sync")
telegram_sync_routes = web.RouteTableDef()

SYNC_DB_PATH = os.path.join(DATA_DIR, "hub_sync.db")
SPECIALISTS_FILE = os.path.join(DATA_DIR, "specialists.json")


def _db() -> sqlite3.Connection:
    return open_sync_db(SYNC_DB_PATH)


def load_specialists_catalog(user_id: str | None = None) -> list[dict[str, Any]]:
    """Load configured Specialist definitions or the 10 canonical Hermes topics."""
    _ = user_id
    if os.path.isfile(SPECIALISTS_FILE):
        try:
            with open(SPECIALISTS_FILE, encoding="utf-8") as f:
                raw = json.load(f)
                if isinstance(raw, list) and raw:
                    return raw
        except (OSError, ValueError) as exc:
            log.warning("Failed reading specialists.json: %s", exc)
    return get_canonical_topics()


def _decorate_thread(row: dict[str, Any]) -> dict[str, Any]:
    slug = str(row.get("specialist_slug") or "assistant")
    meta = next((t for t in get_canonical_topics() if t["slug"] == slug), None)
    return {
        **row,
        "topic_slug": slug,
        "badge": meta["badge"] if meta else "✨ Assistenz",
        "persona": meta["persona"] if meta else "Hermes",
        "unread_count": int(row.get("unread_count") or 0),
        "rbac_role": str(row.get("rbac_role") or "member"),
        "pinned_card": row.get("pinned_card"),
    }


def _ensure_canonical_threads_sync(user_id: str) -> list[dict[str, Any]]:
    now = time.time()
    specialists = load_specialists_catalog(user_id)
    with _db() as conn:
        for sp in specialists:
            slug = str(sp.get("slug") or sp.get("id") or "").strip()
            if not slug:
                continue
            tid = f"sp_{user_id}_{slug}"
            topic_id = int(sp.get("telegram_topic_id") or 0)
            sess_id = resolve_session_alias(f"topic_{slug}") if slug else tid
            conn.execute(
                """
                INSERT OR IGNORE INTO chat_threads
                (thread_id, user_id, title, specialist_slug, telegram_chat_id, telegram_topic_id,
                 hermes_session_id, mirror_to_telegram, private_app_only, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 0, ?)
                """,
                (tid, str(user_id), str(sp.get("title") or slug), slug, str(user_id), topic_id, sess_id, now),
            )
        rows = conn.execute(
            "SELECT * FROM chat_threads WHERE user_id = ? ORDER BY updated_at DESC",
            (str(user_id),),
        ).fetchall()
    return [_decorate_thread(dict(r)) for r in rows]


def append_thread_message_sync(
    thread_id: str,
    user_id: str,
    role: str,
    content: str,
    origin_client_id: str = "",
    telegram_message_id: str = "",
    **kwargs: Any,
) -> dict[str, Any]:
    return append_message_record(
        SYNC_DB_PATH,
        thread_id,
        user_id,
        role,
        content,
        origin_client_id=origin_client_id,
        telegram_message_id=telegram_message_id,
        **kwargs,
    )


def _get_thread_sync(thread_id: str, user_id: str) -> dict[str, Any] | None:
    with _db() as conn:
        row = conn.execute(
            "SELECT * FROM chat_threads WHERE thread_id = ? AND user_id = ?",
            (thread_id, str(user_id)),
        ).fetchone()
    return _decorate_thread(dict(row)) if row else None


def _get_thread_messages_sync(thread_id: str, user_id: str, limit: int = 50) -> list[dict[str, Any]]:
    return list_thread_messages_record(SYNC_DB_PATH, thread_id, user_id, limit=limit)


async def _mirror_to_telegram(chat_id: str, topic_id: int, text: str) -> str:
    if not BOT_TOKEN or not chat_id or chat_id.startswith("local_"):
        return ""
    payload: dict[str, Any] = {
        "chat_id": chat_id,
        "text": text[:4000],
        "parse_mode": "HTML",
        "disable_notification": True,
    }
    if topic_id > 0:
        payload["message_thread_id"] = topic_id
    try:
        async with upstream.http.post(f"https://api.telegram.org/bot{BOT_TOKEN}/sendMessage", json=payload) as resp:
            if resp.status < 400:
                data = await resp.json(content_type=None)
                return str((data.get("result") or {}).get("message_id") or "")
    except Exception as exc:
        log.debug("Telegram mirror skipped: %s", exc)
    return ""


async def _stream_upstream_events(
    session_id: str,
    prompt: str,
    model: str | None = None,
    image_b64: str | None = None,
) -> AsyncIterator[tuple[str, dict[str, Any]]]:
    resolved_sid = resolve_session_alias(session_id)
    profile = get_session_profile(resolved_sid)
    try:
        produced = False
        async for ev in consume_sse_chat_events(
            upstream.hermes_stream(resolved_sid, prompt, model=model, profile=profile)
        ):
            produced = True
            yield ev
        if produced:
            return
    except UpstreamError as exc:
        log.info("Hermes stream fallback to OmniRoute (%s)", exc)
    try:
        async for ev in consume_sse_chat_events(
            upstream.omniroute_stream(
                prompt=prompt,
                model=model or "chat-cascade",
                image_b64=image_b64,
                system_prompt="Du bist Hermes, ein präziser persönlicher Assistent. Antworte immer auf Du.",
            )
        ):
            yield ev
    except Exception as exc:
        log.warning("OmniRoute chat fallback failed: %s", exc)
        yield ("delta", {"delta": f"Erhalten: {prompt}"})


async def _generate_assistant_reply(session_id: str, prompt: str, user_id: str) -> str:
    _ = user_id
    chunks: list[str] = []
    async for ev_type, payload in _stream_upstream_events(session_id, prompt):
        if ev_type == "delta" and payload.get("delta"):
            chunks.append(str(payload["delta"]))
    return "".join(chunks).strip() or f"Erhalten: {prompt}"


async def _handle_list_threads(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    threads = await asyncio.to_thread(_ensure_canonical_threads_sync, uid)
    query = request.query.get("q", "").strip()
    if query:
        threads = await asyncio.to_thread(filter_threads_by_query, SYNC_DB_PATH, uid, threads, query)
    return web.json_response({"ok": True, "threads": threads})


@telegram_sync_routes.get("/api/v1/chats/threads")
async def api_list_threads(request: web.Request) -> web.Response:
    return await _handle_list_threads(request)


@telegram_sync_routes.get("/api/v1/threads")
async def api_list_threads_alias(request: web.Request) -> web.Response:
    return await _handle_list_threads(request)


@telegram_sync_routes.post("/api/v1/chats/threads")
@telegram_sync_routes.post("/api/v1/threads")
async def api_create_thread(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    title = str(body.get("title") or "Neuer Chat").strip()[:80]
    private_only = bool(body.get("private_app_only", False))
    mirror = bool(body.get("mirror_to_telegram", not private_only)) and not private_only
    tid = f"thr_{uuid.uuid4().hex[:12]}"

    def _insert() -> dict[str, Any]:
        with _db() as conn:
            return _decorate_thread(
                insert_thread_record(
                    conn,
                    tid=tid,
                    uid=uid,
                    title=title,
                    specialist_slug=str(body.get("specialist_slug") or "assistant"),
                    topic_id=int(body.get("telegram_topic_id") or 0),
                    mirror=mirror,
                    private_only=private_only,
                )
            )

    thread = await asyncio.to_thread(_insert)
    await publish_sync_event(uid, "chat.session_updated", thread)
    return web.json_response({"ok": True, "thread": thread})


@telegram_sync_routes.patch("/api/v1/chats/threads/{tid}")
async def api_update_thread(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    tid = request.match_info["tid"]
    thread = await asyncio.to_thread(_get_thread_sync, tid, uid)
    if not thread:
        return web.json_response({"error": "thread not found"}, status=404)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    title = str(body.get("title") if "title" in body else thread.get("title") or "Chat").strip()[:120]
    mirror = (
        int(bool(body["mirror_to_telegram"]))
        if "mirror_to_telegram" in body
        else int(thread.get("mirror_to_telegram") or 0)
    )
    priv = (
        int(bool(body["private_app_only"])) if "private_app_only" in body else int(thread.get("private_app_only") or 0)
    )

    def _upd() -> dict[str, Any] | None:
        with _db() as conn:
            rec = update_thread_record(conn, tid=tid, uid=uid, title=title, mirror=mirror, priv=priv)
            return _decorate_thread(rec) if rec else None

    updated = await asyncio.to_thread(_upd)
    if not updated:
        return web.json_response({"error": "thread not found"}, status=404)
    await publish_sync_event(uid, "chat.thread_updated", updated)
    return web.json_response({"ok": True, "thread": updated})


@telegram_sync_routes.delete("/api/v1/chats/threads/{tid}")
async def api_delete_thread(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    tid = request.match_info["tid"]
    if tid == f"main_{uid}" or tid.startswith(f"sp_{uid}_"):
        return web.json_response({"error": "cannot delete canonical specialist thread"}, status=400)

    def _del() -> bool:
        with _db() as conn:
            return delete_thread_record(conn, tid=tid, uid=uid)

    if not await asyncio.to_thread(_del):
        return web.json_response({"error": "thread not found"}, status=404)
    await publish_sync_event(uid, "chat.thread_deleted", {"thread_id": tid})
    return web.json_response({"ok": True, "deleted": tid})


async def _handle_thread_messages(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    tid = request.match_info["tid"]
    try:
        limit = max(1, min(200, int(request.query.get("limit", "50"))))
    except ValueError:
        limit = 50
    thread = await asyncio.to_thread(_get_thread_sync, tid, uid)
    if not thread:
        return web.json_response({"error": "thread not found"}, status=404)
    msgs = await asyncio.to_thread(_get_thread_messages_sync, tid, uid, limit)
    if not msgs and thread.get("hermes_session_id") and can_access_session(thread["hermes_session_id"], uid):
        msgs = await asyncio.to_thread(get_specialist_messages, thread["hermes_session_id"], limit) or msgs
    return web.json_response({"ok": True, "thread": thread, "messages": msgs})


@telegram_sync_routes.get("/api/v1/chats/threads/{tid}/messages")
async def api_thread_messages(request: web.Request) -> web.Response:
    return await _handle_thread_messages(request)


@telegram_sync_routes.get("/api/v1/threads/{tid}/messages")
async def api_thread_messages_alias(request: web.Request) -> web.Response:
    return await _handle_thread_messages(request)


async def _post_message_to_thread(
    request: web.Request,
    tid: str,
    body: dict[str, Any],
) -> web.StreamResponse:
    from .telegram_sync_stream import stream_thread_response

    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    thread = await asyncio.to_thread(_get_thread_sync, tid, uid)
    if not thread:
        return web.json_response({"error": "thread not found"}, status=404)
    text = str(body.get("message") or body.get("content") or body.get("text") or "").strip()
    if not text:
        return web.json_response({"error": "empty message"}, status=400)

    wants_stream = (
        "text/event-stream" in request.headers.get("Accept", "").lower()
        or request.query.get("stream", "").lower() in ("1", "true", "yes")
        or bool(body.get("stream", False))
    )
    if wants_stream:
        return await stream_thread_response(request, uid, thread, body, text)

    origin_dev = str(request.get("auth_device_id") or body.get("origin_device_id") or "app")
    model = str(body.get("model") or "")
    attachments = body.get("attachments") if isinstance(body.get("attachments"), list) else []
    user_msg = await asyncio.to_thread(
        append_thread_message_sync,
        tid,
        uid,
        "user",
        text,
        origin_dev,
        parent_msg_id=str(body.get("reply_to_id") or ""),
        attachments=attachments,
        model=model,
    )
    await broadcast_thread_event(uid, "message", user_msg)
    await publish_sync_event(uid, "chat.message", user_msg, origin_device_id=origin_dev)
    if thread.get("mirror_to_telegram") and not thread.get("private_app_only"):
        await _mirror_to_telegram(
            str(thread.get("telegram_chat_id") or uid),
            int(thread.get("telegram_topic_id") or 0),
            f"[{origin_dev}] {text}",
        )
    reply_text = await _generate_assistant_reply(str(thread.get("hermes_session_id") or tid), text, uid)
    bot_msg = await asyncio.to_thread(
        append_thread_message_sync,
        tid,
        uid,
        "assistant",
        reply_text,
        "hermes",
        parent_msg_id=user_msg["msg_id"],
        model=model,
    )
    await broadcast_thread_event(uid, "message", bot_msg)
    await publish_sync_event(uid, "chat.message", bot_msg, origin_device_id="hermes")
    if thread.get("mirror_to_telegram") and not thread.get("private_app_only"):
        await _mirror_to_telegram(
            str(thread.get("telegram_chat_id") or uid), int(thread.get("telegram_topic_id") or 0), reply_text
        )
    return web.json_response({"ok": True, **bot_msg, "user_message": user_msg, "assistant_message": bot_msg})


@telegram_sync_routes.post("/api/v1/chats/threads/{tid}/messages")
@telegram_sync_routes.post("/api/v1/threads/{tid}/messages")
@telegram_sync_routes.post("/api/v1/chats/threads/{tid}/send")
async def api_send_thread_message(request: web.Request) -> web.StreamResponse:
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    return await _post_message_to_thread(request, request.match_info["tid"], body)


@telegram_sync_routes.post("/api/v1/chat")
async def api_v1_chat_alias(request: web.Request) -> web.StreamResponse:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    text = str(body.get("message") or body.get("content") or body.get("text") or "").strip()
    threads = await asyncio.to_thread(_ensure_canonical_threads_sync, uid)
    slug = str(body.get("topic_slug") or detect_topic_slug(text))
    target = next((t for t in threads if t.get("specialist_slug") == slug), threads[0])
    return await _post_message_to_thread(request, str(target["thread_id"]), body)


@telegram_sync_routes.post("/api/v1/telegram/ingest")
async def api_telegram_ingest(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    content = str(body.get("content") or "").strip()
    if not content:
        return web.json_response({"error": "empty content"}, status=400)
    target_uid = str(body.get("user_id") or uid)
    topic_id = int(body.get("topic_id") or 0)
    threads = await asyncio.to_thread(_ensure_canonical_threads_sync, target_uid)
    matched = next((t for t in threads if int(t.get("telegram_topic_id") or 0) == topic_id), threads[0])
    msg = await asyncio.to_thread(
        append_thread_message_sync,
        matched["thread_id"],
        target_uid,
        str(body.get("role") or "user"),
        content,
        "telegram",
        str(body.get("telegram_message_id") or ""),
    )
    await broadcast_thread_event(target_uid, "message", msg)
    await publish_sync_event(target_uid, "chat.message", msg, origin_device_id="telegram")
    return web.json_response({"ok": True, "thread_id": matched["thread_id"], "message": msg})


@telegram_sync_routes.post("/api/v1/webhook/telegram-sync")
async def api_telegram_webhook_sync(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        update = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    message = update.get("message") or update.get("edited_message") or {}
    if not isinstance(message, dict):
        return web.json_response({"ok": True, "ignored": True})
    text = str(message.get("text") or message.get("caption") or "").strip()
    if not text:
        return web.json_response({"ok": True, "ignored": True})
    from_user = str((message.get("from") or {}).get("id") or uid)
    topic_id = int(message.get("message_thread_id") or 0)
    role = "assistant" if bool((message.get("from") or {}).get("is_bot")) else "user"
    threads = await asyncio.to_thread(_ensure_canonical_threads_sync, from_user)
    matched = next((t for t in threads if int(t.get("telegram_topic_id") or 0) == topic_id), threads[0])
    msg = await asyncio.to_thread(
        append_thread_message_sync,
        matched["thread_id"],
        from_user,
        role,
        text,
        "telegram",
        str(message.get("message_id") or ""),
    )
    await broadcast_thread_event(from_user, "message", msg)
    await publish_sync_event(from_user, "chat.message", msg, origin_device_id="telegram")
    return web.json_response({"ok": True, "thread_id": matched["thread_id"], "message": msg})
