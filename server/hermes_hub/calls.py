"""Voice pipeline (STT/TTS), incoming call signaling (SSE + Web Push), and Hermes trigger."""

import asyncio
import hmac
import json
import logging
import re
import time
import uuid

from aiohttp import web

from .calls_push import (  # noqa: F401
    HALLUCINATION_RE,
    SUBS_FILE,
    VAPID_CLAIMS,
    VAPID_FILE,
    _send_web_push_sync,
    _vapid_cache,
    add_subscription,
    filter_stt_hallucination,
    get_vapid_keys,
    load_subscriptions,
    strip_markdown_for_speech,
)
from .config import ALLOWED_USER_ID, BOT_TOKEN, HERMES_KEY, PUBLIC_URL, SUMMARY_MODEL
from .upstream import UpstreamError, upstream

log = logging.getLogger("hub.calls")
voice_routes = web.RouteTableDef()

_calls: dict[str, dict] = {}
_subscribers: set[asyncio.Queue] = set()
_active_user_presence_ts: float = 0.0


def record_user_presence() -> None:
    """Record heartbeat of active focused web user session."""
    global _active_user_presence_ts
    _active_user_presence_ts = time.time()


def is_user_actively_present(timeout_seconds: float = 45.0) -> bool:
    """Check if Owner has the web dashboard active and focused."""
    return (time.time() - _active_user_presence_ts) < timeout_seconds


def subscribe_events() -> asyncio.Queue:
    q: asyncio.Queue = asyncio.Queue(maxsize=32)
    _subscribers.add(q)
    return q


def unsubscribe_events(q: asyncio.Queue) -> None:
    _subscribers.discard(q)


def broadcast_event(event: str, payload: dict) -> None:
    for q in list(_subscribers):
        try:
            q.put_nowait({"event": event, "data": payload})
        except asyncio.QueueFull:
            log.debug("SSE subscriber queue full; dropping %s event", event)


def notify_server_restarting() -> None:
    """Inform active SSE listeners with an explicit server_restarting frame."""
    broadcast_event("server_restarting", {"reason": "graceful_shutdown", "timestamp": int(time.time())})


async def _notify_telegram_call(call: dict) -> None:
    if not BOT_TOKEN or not ALLOWED_USER_ID or not upstream.http:
        return
    primary_id = next((u.strip() for u in ALLOWED_USER_ID.split(",") if u.strip()), "")
    if not primary_id:
        return
    url = f"{PUBLIC_URL}/?call={call['id']}"
    text = f"📞 *Incoming Call from Hermes Agent*\n*{call['title']}*\n\n{call['message']}"
    payload = {
        "chat_id": int(primary_id),
        "text": text,
        "parse_mode": "Markdown",
        "reply_markup": {"inline_keyboard": [[{"text": "📞 Accept Call (Hermes Agent Hub)", "web_app": {"url": url}}]]},
    }
    try:
        async with upstream.http.post(f"https://api.telegram.org/bot{BOT_TOKEN}/sendMessage", json=payload) as r:
            await r.read()
    except Exception as exc:
        log.warning("telegram call alert failed: %s", exc)


async def initiate_call(title: str, message: str, urgency: str = "high", session_id: str | None = None) -> dict:
    """Create a ringing call session, seed Hermes context, broadcast to SSE + Web Push + Telegram."""
    if not session_id:
        try:
            created = await upstream.hermes(
                "POST",
                "/api/sessions",
                {
                    "title": f"📞 Call: {title[:50]}",
                    "source": "api_server",
                    "system_prompt": (
                        f"Du bist Hermes und führst gerade ein echtes Live-Telefonat mit Owner. "
                        f"Du hast Owner aktiv angerufen wegen: '{title}' — '{message}'. "
                        f"Sprich direkt, natürlich und prägnant (1-3 Sätze auf Deutsch, ohne Markdown/Aufzählungszeichen) wie am Telefon."
                    ),
                },
            )
            session_id = created.get("id") or created.get("session_id") or created.get("session", {}).get("id")
        except Exception as exc:
            log.warning("call session creation failed: %s", exc)
    if session_id:
        try:
            from .users import record_local_session

            primary_uid = next((int(u.strip()) for u in ALLOWED_USER_ID.split(",") if u.strip().isdigit()), 0)
            record_local_session(
                session_id=str(session_id),
                user_id=primary_uid,
                title=f"📞 Call: {title[:50]}",
                preview=message[:100],
                source="api_server",
                append_exchange=("[Anruf angenommen]", message),
            )
        except Exception as exc:
            log.debug("call local session seed skipped: %s", exc)

    call_id = str(uuid.uuid4())[:12]
    call = {
        "id": call_id,
        "title": title or "Urgent Alert from Hermes",
        "message": message,
        "urgency": urgency,
        "session_id": session_id,
        "status": "ringing",
        "created_at": time.time(),
        "seeded": False,
    }
    if len(_calls) > 200:
        cutoff = time.time() - 3600
        for cid in [k for k, v in _calls.items() if v.get("created_at", 0) < cutoff or v.get("status") != "ringing"][
            :100
        ]:
            _calls.pop(cid, None)
    _calls[call_id] = call
    broadcast_event("call.incoming", call)

    try:
        from . import mobile_link

        ws_frame = {
            "jsonrpc": "2.0",
            "method": "call.incoming",
            "params": {
                "id": call_id,
                "caller": "Hermes",
                "title": title or "Urgent Alert from Hermes",
                "message": message,
                "topic": title or "Urgent Alert from Hermes",
                "urgency": urgency,
                "session_id": session_id,
            },
        }
        for _dev_id, ws_conn in list(mobile_link._WS_CONNECTIONS.items()):
            if ws_conn and not ws_conn.closed:
                asyncio.create_task(ws_conn.send_json(ws_frame))
        if not any("pixel" in d and c and not c.closed for d, c in mobile_link._WS_CONNECTIONS.items()):
            from .ntfy import publish_ntfy, wake_mobile_device

            asyncio.create_task(wake_mobile_device("pixel-10-pro", reason=f"Incoming Call: {call['title']}"))
            asyncio.create_task(
                publish_ntfy(
                    topic="hermes_link_alerts",
                    title=f"📞 Hermes Call: {call['title']}",
                    message=message[:240],
                    priority=5,
                    tags=["phone", "rotating_light"],
                    click_url=f"{PUBLIC_URL}/?call={call_id}",
                )
            )
    except Exception as exc:
        log.warning("mobile_link ws call broadcast failed: %s", exc)

    push_payload = json.dumps(
        {
            "type": "call.incoming",
            "call": call,
            "title": f"📞 J.A.R.V.I.S. Call: {call['title']}",
            "body": message[:240],
            "url": f"/?call={call_id}",
        }
    )
    push_sent = await asyncio.get_running_loop().run_in_executor(None, _send_web_push_sync, push_payload)
    await _notify_telegram_call(call)
    return {**call, "push_sent": push_sent, "live_clients": len(_subscribers)}


async def summarize_call_transcript(title: str, turns: list[dict]) -> str:
    """Generate a concise Teams-style executive call recap via OmniRoute fast-cascade."""
    if not turns:
        return "No dialogue turns recorded."
    dialogue = "\n".join(
        f"{'Owner' if t.get('speaker') == 'user' else 'J.A.R.V.I.S.'}: {t.get('text', '')}" for t in turns[-20:]
    )
    prompt = (
        f"Generate a concise, professional call recap (English, Markdown) "
        f"for the conversation '{title}':\n"
        f"- **Key Topics** (1-2 bullet points)\n"
        f"- **Executed Actions / Decisions**\n"
        f"- **Open To-Dos**\n\nTranscript:\n{dialogue}"
    )
    return await upstream.llm(
        SUMMARY_MODEL,
        "You are J.A.R.V.I.S. Executive Call Scribe. Generate precise call meeting recaps in English.",
        prompt,
        max_tokens=350,
    )


def get_pending_calls() -> list[dict]:
    cutoff = time.time() - 300
    return [c for c in _calls.values() if c["status"] == "ringing" and c["created_at"] >= cutoff]


def get_call(call_id: str) -> dict | None:
    return _calls.get(call_id)


def update_call_status(call_id: str, status: str) -> dict | None:
    call = _calls.get(call_id)
    if not call:
        return None
    call["status"] = status
    broadcast_event(f"call.{status}", call)
    try:
        from . import mobile_link

        ws_frame = {
            "jsonrpc": "2.0",
            "method": f"call.{status}",
            "params": {"id": call_id, "status": status, "session_id": call.get("session_id")},
        }
        for _dev_id, ws_conn in list(mobile_link._WS_CONNECTIONS.items()):
            if ws_conn and not ws_conn.closed:
                asyncio.create_task(ws_conn.send_json(ws_frame))
    except Exception as exc:
        log.warning("mobile_link ws call.%s broadcast failed: %s", status, exc)
    return call


def transfer_call(call_id: str, target_device_id: str, *, source_device_id: str = "") -> dict | None:
    """Signal live voice/call continuity transfer to another paired device."""
    call = _calls.get(call_id)
    if not call:
        return None
    target = target_device_id.strip()
    if not target:
        return None
    prev_device = source_device_id.strip() or str(call.get("active_device_id") or "")
    call["active_device_id"] = target
    call["transferred_from"] = prev_device
    call["transferred_at"] = time.time()
    payload = {
        "id": call_id,
        "session_id": call.get("session_id"),
        "source_device_id": prev_device,
        "target_device_id": target,
        "status": call.get("status", "answered"),
    }
    broadcast_event("call.transferred", payload)
    try:
        from . import mobile_link

        ws_frame = {"jsonrpc": "2.0", "method": "call.transfer", "params": payload}
        for _dev_id, ws_conn in list(mobile_link._WS_CONNECTIONS.items()):
            if ws_conn and not ws_conn.closed:
                asyncio.create_task(ws_conn.send_json(ws_frame))
    except Exception as exc:
        log.warning("mobile_link ws call.transfer broadcast failed: %s", exc)
    return {**call, "transfer": payload}


def verify_internal_or_user(headers, user_id: str | None) -> bool:
    """Allow either an authenticated user or Hermes internal bearer key."""
    if user_id:
        return True
    auth_hdr = headers.get("Authorization", "")
    return bool(HERMES_KEY and hmac.compare_digest(auth_hdr, f"Bearer {HERMES_KEY}"))


@voice_routes.post("/api/voice/stt")
async def voice_stt(request: web.Request):
    """Accept multipart audio or raw audio body and transcribe via OmniRoute stt-latest."""
    try:
        ctype = request.headers.get("Content-Type", "")
        if "multipart/" in ctype:
            reader = await request.multipart()
            field = await reader.next()
            if not field:
                return web.json_response({"error": "missing audio file"}, status=400)
            filename = getattr(field, "filename", None) or "speech.webm"
            part_type = field.headers.get("Content-Type", "audio/webm")
            audio_bytes = await field.read(decode=False)
        else:
            audio_bytes = await request.read()
            filename = "speech.webm"
            part_type = ctype or "audio/webm"
        if not audio_bytes:
            return web.json_response({"error": "empty audio"}, status=400)
        return web.json_response({"text": await upstream.stt(audio_bytes, filename=filename, content_type=part_type)})
    except UpstreamError as exc:
        return web.json_response({"error": str(exc)}, status=502)
    except Exception as exc:
        log.warning("voice stt error: %s", exc)
        return web.json_response({"error": str(exc)}, status=500)


@voice_routes.post("/api/voice/tts")
async def voice_tts(request: web.Request):
    """Synthesize speech via OmniRoute tts-latest (Gemini 3.1/2.5 Flash Neural TTS)."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "invalid payload"}, status=400)
    raw_text = str(body.get("text", "")).strip()
    if not raw_text:
        return web.json_response({"error": "empty text"}, status=400)
    try:
        audio_bytes, content_type = await upstream.tts(
            strip_markdown_for_speech(raw_text), voice=str(body.get("voice", "")).strip()
        )
        return web.Response(body=audio_bytes, content_type=content_type)
    except (UpstreamError, Exception) as exc:
        log.debug("voice tts upstream fallback (%s)", exc)
        import io
        import struct
        import wave

        buf = io.BytesIO()
        with wave.open(buf, "wb") as wf:
            wf.setnchannels(1)
            wf.setsampwidth(2)
            wf.setframerate(16000)
            wf.writeframes(struct.pack("<" + "h" * 1600, *([0] * 1600)))
        return web.Response(body=buf.getvalue(), content_type="audio/wav")


@voice_routes.post("/api/push/subscribe")
async def push_subscribe(request: web.Request):
    from .auth import request_user

    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        sub = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(sub, dict) or not sub.get("endpoint"):
        return web.json_response({"error": "invalid subscription"}, status=400)
    enriched = {
        **sub,
        "user_id": str(uid),
        "device_id": str(request.get("auth_device_id") or sub.get("device_id") or ""),
    }
    return web.json_response({"ok": True, "subscriptions": add_subscription(enriched)})


@voice_routes.get("/api/calls/pending")
async def calls_pending(_request: web.Request):
    return web.json_response({"calls": get_pending_calls()})


@voice_routes.post("/api/calls/incoming")
async def calls_incoming(request: web.Request):
    """Triggered by Hermes (or user test) to ring Owner's phone/browser."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "invalid payload"}, status=400)
    message = str(body.get("message") or "").strip()
    if not message:
        return web.json_response({"error": "message required"}, status=400)
    call = await initiate_call(
        title=str(body.get("title") or "Dringende Meldung von Hermes").strip(),
        message=message,
        urgency=str(body.get("urgency") or "high").strip(),
        session_id=body.get("session_id"),
    )
    return web.json_response({"ok": True, "call": call})


@voice_routes.post("/api/calls/{cid}/{action}")
async def calls_action(request: web.Request):
    cid = re.sub(r"[^A-Za-z0-9_-]", "", request.match_info["cid"])
    action = request.match_info["action"]
    if action == "transfer":
        try:
            body = await request.json()
        except Exception:
            return web.json_response({"error": "invalid json"}, status=400)
        target_id = str((body or {}).get("target_device_id") or "").strip() if isinstance(body, dict) else ""
        if not target_id:
            return web.json_response({"error": "target_device_id required"}, status=400)
        source_id = str((body or {}).get("source_device_id") or "").strip() if isinstance(body, dict) else ""
        call = transfer_call(cid, target_id, source_device_id=source_id)
        if not call:
            return web.json_response({"error": "call not found"}, status=404)
        return web.json_response({"ok": True, "call": call})
    if action not in ("answer", "dismiss", "end"):
        raise web.HTTPBadRequest(text="invalid call action")
    call = update_call_status(cid, {"answer": "answered", "dismiss": "dismissed", "end": "ended"}[action])
    if not call:
        return web.json_response({"error": "call not found"}, status=404)
    return web.json_response({"ok": True, "call": call})


@voice_routes.post("/api/calls/summary")
async def calls_summary(request: web.Request):
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "invalid payload"}, status=400)
    turns = body.get("turns") if isinstance(body.get("turns"), list) else []
    try:
        return web.json_response(
            {"summary": await summarize_call_transcript(str(body.get("title") or "Hermes Call").strip(), turns)}
        )
    except UpstreamError as exc:
        return web.json_response({"error": str(exc)}, status=502)


@voice_routes.get("/api/events")
async def events_stream(request: web.Request):
    """Real-time SSE channel for incoming calls and system events."""
    resp = web.StreamResponse(
        headers={"Content-Type": "text/event-stream", "Cache-Control": "no-cache", "X-Accel-Buffering": "no"}
    )
    await resp.prepare(request)
    q = subscribe_events()
    try:
        for pending in get_pending_calls():
            await resp.write(f"event: call.incoming\ndata: {json.dumps(pending)}\n\n".encode())
        while True:
            record_user_presence()
            try:
                item = await asyncio.wait_for(q.get(), timeout=25.0)
                await resp.write(f"event: {item['event']}\ndata: {json.dumps(item['data'])}\n\n".encode())
            except TimeoutError:
                await resp.write(b": keepalive\n\n")
    except (ConnectionResetError, asyncio.CancelledError):
        log.debug("SSE client disconnected from /api/events")
    finally:
        unsubscribe_events(q)
    return resp
