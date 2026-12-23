"""Streaming SSE, edit/branch, and feedback routes for Hermes Chat Sync."""

from __future__ import annotations

import asyncio
import json
import logging
from typing import Any

from aiohttp import web

from .auth import request_user
from .live_sync import publish_sync_event
from .telegram_sync_db import get_message_record, update_message_feedback_record

log = logging.getLogger("hub.telegram_sync.stream")
telegram_sync_stream_routes = web.RouteTableDef()


@telegram_sync_stream_routes.post("/api/v1/chats/threads/{tid}/stream")
async def api_stream_thread_message(request: web.Request) -> web.StreamResponse:
    """Stream live assistant thought/tool/delta/artifact/sources SSE events and persist on finish."""
    from . import telegram_sync as sync_mod

    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    tid = request.match_info["tid"]
    thread = await asyncio.to_thread(sync_mod._get_thread_sync, tid, uid)
    if not thread:
        return web.json_response({"error": "thread not found"}, status=404)
    try:
        body = await request.json()
    except ValueError, TypeError:
        return web.json_response({"error": "invalid json"}, status=400)

    text = str(body.get("message") or "").strip()
    if not text:
        return web.json_response({"error": "empty message"}, status=400)

    origin_dev = str(request.get("auth_device_id") or body.get("origin_device_id") or "app")
    model = str(body.get("model") or "")
    image_b64 = str(body.get("image_b64") or "") or None
    attachments = body.get("attachments") if isinstance(body.get("attachments"), list) else []
    reply_to_id = str(body.get("reply_to_id") or "")
    branch_group = str(body.get("branch_group") or "")

    user_msg = None
    if not bool(body.get("skip_user_insert", False)):
        user_msg = await asyncio.to_thread(
            sync_mod.append_thread_message_sync,
            tid,
            uid,
            "user",
            text,
            origin_dev,
            parent_msg_id=reply_to_id,
            attachments=attachments,
            model=model,
        )
        await publish_sync_event(uid, "chat.message", user_msg, origin_device_id=origin_dev)
        if thread.get("mirror_to_telegram") and not thread.get("private_app_only"):
            await sync_mod._mirror_to_telegram(
                str(thread.get("telegram_chat_id") or uid),
                int(thread.get("telegram_topic_id") or 0),
                f"[{origin_dev}] {text}",
            )

    resp = web.StreamResponse(
        status=200,
        headers={
            "Content-Type": "text/event-stream",
            "Cache-Control": "no-cache",
            "X-Accel-Buffering": "no",
        },
    )
    await resp.prepare(request)

    async def _send_sse(ev: str, payload: dict[str, Any]) -> None:
        raw = f"event: {ev}\ndata: {json.dumps(payload, ensure_ascii=False)}\n\n"
        await resp.write(raw.encode("utf-8"))

    if user_msg:
        await _send_sse("user_message", user_msg)

    thoughts: list[str] = []
    deltas: list[str] = []
    tools: list[dict[str, Any]] = []
    sources: list[dict[str, Any]] = []
    action_card: dict[str, Any] | None = None

    try:
        routed = None
        if not image_b64:
            from .chat_router import dispatch_smart_chat_route

            origin_plat = str(body.get("origin_platform") or ("android" if "pixel" in origin_dev.lower() else "web"))
            routed = await dispatch_smart_chat_route(
                message=text,
                user_id=uid,
                origin_device_id=origin_dev,
                origin_platform=origin_plat,
                is_voice=False,
            )
        if routed:
            deltas.append(routed["text"])
            await _send_sse("delta", {"delta": routed["text"]})
            action_card = routed.get("action")
            if action_card:
                await _send_sse("action", action_card)
        else:
            sid = str(thread.get("hermes_session_id") or tid)
            async for ev_type, payload in sync_mod._stream_upstream_events(
                sid,
                text,
                model=model or None,
                image_b64=image_b64,
            ):
                if ev_type == "thought" and payload.get("delta"):
                    thoughts.append(str(payload["delta"]))
                elif ev_type == "delta" and payload.get("delta"):
                    deltas.append(str(payload["delta"]))
                elif ev_type == "tool":
                    tools.append(payload)
                elif ev_type == "sources" and isinstance(payload.get("sources"), list):
                    sources.extend(payload["sources"])
                await _send_sse(ev_type, payload)
    except ConnectionResetError, asyncio.CancelledError:
        log.info("Client disconnected mid-stream on thread %s; saving partial output", tid)

    full_text = "".join(deltas).strip() or f"Received: {text}"
    full_thought = "".join(thoughts).strip()
    bot_msg = await asyncio.to_thread(
        sync_mod.append_thread_message_sync,
        tid,
        uid,
        "assistant",
        full_text,
        "hermes",
        parent_msg_id=(user_msg["msg_id"] if user_msg else reply_to_id),
        branch_group=branch_group,
        thought_text=full_thought,
        tools=tools,
        sources=sources,
        model=model,
    )
    await publish_sync_event(uid, "chat.message", bot_msg, origin_device_id="hermes")
    if thread.get("mirror_to_telegram") and not thread.get("private_app_only"):
        await sync_mod._mirror_to_telegram(
            str(thread.get("telegram_chat_id") or uid),
            int(thread.get("telegram_topic_id") or 0),
            full_text,
        )
    try:
        await _send_sse("done", {"assistant_message": bot_msg})
        await resp.write_eof()
    except ConnectionResetError:
        pass
    return resp


@telegram_sync_stream_routes.post("/api/v1/chats/threads/{tid}/messages/{mid}/branch")
async def api_branch_message(request: web.Request) -> web.Response:
    """Edit/regenerate a message creating a new sibling branch version (< 1 / 2 >)."""
    from . import telegram_sync as sync_mod

    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    tid = request.match_info["tid"]
    mid = request.match_info["mid"]
    thread = await asyncio.to_thread(sync_mod._get_thread_sync, tid, uid)
    target = await asyncio.to_thread(get_message_record, sync_mod.SYNC_DB_PATH, tid, uid, mid)
    if not thread or not target:
        return web.json_response({"error": "message not found"}, status=404)
    try:
        body = await request.json()
    except ValueError, TypeError:
        body = {}

    model = str(body.get("model") or target.get("model") or "")
    edited_prompt = str(body.get("edited_content") or "").strip()
    bgroup = str(target.get("branch_group") or target["msg_id"])

    if target["role"] == "user":
        prompt_text = edited_prompt or target["content"]
        user_branch = await asyncio.to_thread(
            sync_mod.append_thread_message_sync,
            tid,
            uid,
            "user",
            prompt_text,
            "app",
            branch_group=bgroup,
            parent_msg_id=str(target.get("parent_msg_id") or ""),
            model=model,
        )
        reply_text = await sync_mod._generate_assistant_reply(
            str(thread.get("hermes_session_id") or tid),
            prompt_text,
            uid,
        )
        bot_msg = await asyncio.to_thread(
            sync_mod.append_thread_message_sync,
            tid,
            uid,
            "assistant",
            reply_text,
            "hermes",
            parent_msg_id=user_branch["msg_id"],
            model=model,
        )
        await publish_sync_event(uid, "chat.message", user_branch, origin_device_id="app")
        await publish_sync_event(uid, "chat.message", bot_msg, origin_device_id="hermes")
        return web.json_response({"ok": True, "user_message": user_branch, "assistant_message": bot_msg})

    parent_id = str(target.get("parent_msg_id") or "")
    parent = (
        await asyncio.to_thread(get_message_record, sync_mod.SYNC_DB_PATH, tid, uid, parent_id) if parent_id else None
    )
    prompt_text = edited_prompt or (parent["content"] if parent else "Regenerate the previous answer more concisely.")
    reply_text = await sync_mod._generate_assistant_reply(str(thread.get("hermes_session_id") or tid), prompt_text, uid)
    bot_msg = await asyncio.to_thread(
        sync_mod.append_thread_message_sync,
        tid,
        uid,
        "assistant",
        reply_text,
        "hermes",
        parent_msg_id=parent_id,
        branch_group=bgroup,
        model=model,
    )
    await publish_sync_event(uid, "chat.message", bot_msg, origin_device_id="hermes")
    return web.json_response({"ok": True, "assistant_message": bot_msg})


@telegram_sync_stream_routes.post("/api/v1/chats/threads/{tid}/messages/{mid}/feedback")
async def api_message_feedback(request: web.Request) -> web.Response:
    """Record thumbs up/down feedback on a message."""
    from . import telegram_sync as sync_mod

    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    tid = request.match_info["tid"]
    mid = request.match_info["mid"]
    try:
        body = await request.json()
    except ValueError, TypeError:
        return web.json_response({"error": "invalid json"}, status=400)
    feedback = str(body.get("feedback") or "")
    updated = await asyncio.to_thread(update_message_feedback_record, sync_mod.SYNC_DB_PATH, tid, uid, mid, feedback)
    if not updated:
        return web.json_response({"error": "message not found"}, status=404)
    return web.json_response({"ok": True, "message": updated})
