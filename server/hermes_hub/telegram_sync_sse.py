"""Live SSE event hub and Bot API 9.x sendMessageDraft relay for thread chats."""

from __future__ import annotations

import asyncio
import json
import logging
import time
import uuid
from collections import defaultdict
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import BOT_TOKEN
from .upstream import upstream

log = logging.getLogger("hub.telegram_sync.sse")
telegram_sync_sse_routes = web.RouteTableDef()

# user_id -> set of asyncio.Queue[(event_name, payload)]
_SSE_SUBSCRIBERS: dict[str, set[asyncio.Queue[tuple[str, dict[str, Any]]]]] = defaultdict(set)


async def broadcast_thread_event(user_id: str, event_name: str, payload: dict[str, Any]) -> int:
    """Publish a canonical SSE event (`draft`, `message`, `action_sync`, `pin_update`) to subscribers."""
    uid = str(user_id)
    queues = list(_SSE_SUBSCRIBERS.get(uid, ()))
    delivered = 0
    for q in queues:
        try:
            q.put_nowait((event_name, payload))
            delivered += 1
        except asyncio.QueueFull:
            log.debug("Dropping slow SSE frame %s for user %s", event_name, uid)
    return delivered


async def relay_telegram_draft(
    *,
    chat_id: str,
    topic_id: int,
    text: str,
    draft_id: int | None = None,
) -> bool:
    """Best-effort Bot API 9.x `sendMessageDraft` relay for streaming replies."""
    if not BOT_TOKEN or not chat_id or chat_id.startswith("local_") or not text.strip():
        return False
    payload: dict[str, Any] = {
        "chat_id": int(chat_id) if chat_id.lstrip("-").isdigit() else chat_id,
        "draft_id": draft_id or (int(time.time() * 1000) % 2_000_000_000),
        "text": text[:4000],
        "parse_mode": "HTML",
    }
    if topic_id > 0:
        payload["message_thread_id"] = topic_id
    try:
        async with upstream.http.post(
            f"https://api.telegram.org/bot{BOT_TOKEN}/sendMessageDraft",
            json=payload,
        ) as resp:
            return resp.status < 400
    except Exception as exc:
        log.debug("sendMessageDraft relay skipped: %s", exc)
        return False


def format_sse_frame(event_name: str, payload: dict[str, Any]) -> bytes:
    """Serialize an SSE frame using explicit UTF-8 encoding."""
    return f"event: {event_name}\ndata: {json.dumps(payload, ensure_ascii=False)}\n\n".encode()


async def _serve_sse_stream(request: web.Request) -> web.StreamResponse:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    thread_filter = request.query.get("thread_id", "").strip()
    queue: asyncio.Queue[tuple[str, dict[str, Any]]] = asyncio.Queue(maxsize=128)
    _SSE_SUBSCRIBERS[str(uid)].add(queue)

    resp = web.StreamResponse(
        status=200,
        headers={
            "Content-Type": "text/event-stream; charset=utf-8",
            "Cache-Control": "no-cache",
            "X-Accel-Buffering": "no",
        },
    )
    await resp.prepare(request)
    await resp.write(format_sse_frame("connected", {"id": uuid.uuid4().hex[:8], "ts": time.time()}))
    try:
        while True:
            try:
                ev_name, payload = await asyncio.wait_for(queue.get(), timeout=20.0)
            except TimeoutError:
                await resp.write(b": keepalive\n\n")
                continue
            if thread_filter and str(payload.get("thread_id") or "") not in ("", thread_filter):
                continue
            await resp.write(format_sse_frame(ev_name, payload))
    except (ConnectionResetError, asyncio.CancelledError):
        log.debug("SSE client disconnected for user %s", uid)
    finally:
        _SSE_SUBSCRIBERS[str(uid)].discard(queue)
    return resp


@telegram_sync_sse_routes.get("/api/v1/chats/threads/stream")
async def api_threads_sse_stream(request: web.Request) -> web.StreamResponse:
    """Canonical live SSE stream emitting `draft`, `message`, `action_sync`, `pin_update`."""
    return await _serve_sse_stream(request)


@telegram_sync_sse_routes.get("/api/v1/threads/stream")
async def api_threads_sse_stream_alias(request: web.Request) -> web.StreamResponse:
    """Backwards-compatible alias for `/api/v1/chats/threads/stream`."""
    return await _serve_sse_stream(request)
