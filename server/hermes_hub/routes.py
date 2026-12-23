"""JSON API routes for the dashboard, Mini App, Voice Call Mode, and Incoming Call signaling."""

import asyncio
import json
import logging
import re
import time
import uuid

from aiohttp import web

from .calls import get_vapid_keys
from .config import ALLOWED_USER_ID, HERMES_DASHBOARD_URL, PASEO_WEB_URL, PUBLIC_URL
from .ha_notify_failover import handle_ha_notify_failover
from .hermes_profiles import (
    get_session_profile,
    get_specialist_messages,
    resolve_session_alias,
)
from .routes_helpers import (  # noqa: F401
    _extract_sse_deltas,
    build_models_payload,
    merge_hermes_sessions_for_user,
    stream_hermes_with_omniroute_fallback,
)
from .summary import get_summary
from .upstream import UpstreamError, upstream
from .users import (
    can_access_session,
    get_local_sessions,
    get_user_profile,
    has_perm,
    list_all_users,
    record_local_session,
    set_user_role,
)

log = logging.getLogger("hub.routes")
routes = web.RouteTableDef()
SAFE_ID = re.compile(r"^[A-Za-z0-9_.:-]{1,128}$")


def _uid(request: web.Request) -> str:
    return str(request.get("user_id") or ALLOWED_USER_ID.split(",")[0].strip())


def _require_perm(request: web.Request, perm: str) -> None:
    if not has_perm(_uid(request), perm):
        raise web.HTTPForbidden(
            text=json.dumps({"error": f"Access denied: {perm} required"}), content_type="application/json"
        )


def _id(request: web.Request, key: str) -> str:
    value = request.match_info[key]
    if not SAFE_ID.match(value):
        raise web.HTTPBadRequest(text="invalid id")
    return value


def _err(exc: Exception, status: int = 502) -> web.Response:
    log.warning("upstream error: %s", exc)
    return web.json_response({"error": str(exc)}, status=status)


@routes.get("/api/health")
async def health(_request):
    return web.json_response({"ok": True})


routes.post("/api/ha/notify")(handle_ha_notify_failover)


@routes.get("/api/config")
async def config(request: web.Request):
    uid = _uid(request)
    profile = get_user_profile(uid)
    perms = profile["permissions"]
    return web.json_response(
        {
            "paseo_web_url": PASEO_WEB_URL if perms["manage_paseo"] else "",
            "hermes_dashboard_url": HERMES_DASHBOARD_URL if perms["view_all_sessions"] else "",
            "public_url": PUBLIC_URL,
            "user_id": uid,
            "user": profile,
            "vapid_public_key": get_vapid_keys().get("public_key", ""),
        }
    )


@routes.get("/api/users")
async def users_list(request: web.Request):
    _require_perm(request, "manage_users")
    return web.json_response({"users": list_all_users()})


@routes.post("/api/users/{uid}/role")
async def users_set_role(request: web.Request):
    _require_perm(request, "manage_users")
    target_uid = _id(request, "uid")
    try:
        body = await request.json()
        updated = set_user_role(target_uid, str(body.get("role", "")).strip().lower())
        return web.json_response({"ok": True, "user": updated, "users": list_all_users()})
    except (ValueError, Exception) as exc:
        return web.json_response({"error": str(exc)}, status=400)


@routes.get("/api/summary")
async def summary(request: web.Request):
    try:
        return web.json_response(await get_summary(force=request.query.get("refresh") == "1", user_id=_uid(request)))
    except Exception as exc:
        return _err(exc)


@routes.get("/api/suggestions")
@routes.get("/api/v1/suggestions")
async def suggestions_endpoint(request: web.Request):
    """Return lightweight, personalized smart action suggestions for Android Assist Overlay & clients."""
    try:
        data = await get_summary(force=False, user_id=_uid(request))
        dyn = data.get("context") or data.get("dynamic") or {}
        return web.json_response(
            {
                "ok": True,
                "suggestions": dyn.get("suggestions", []),
                "greeting": dyn.get("greeting", "Hallo Owner"),
                "phase": dyn.get("phase", "day"),
                "mode": dyn.get("mode", "standard"),
            }
        )
    except Exception as exc:
        return _err(exc)


@routes.get("/api/quota")
async def quota(request: web.Request):
    _require_perm(request, "view_quota")
    try:
        return web.json_response(await upstream.omniroute_quotas())
    except Exception as exc:
        return _err(exc)


@routes.get("/api/models")
async def models_list(_request: web.Request):
    """Return available OmniRoute models and cascades dynamically with fast-cascade as default."""
    try:
        return web.json_response(await build_models_payload())
    except Exception as exc:
        return _err(exc)


@routes.get("/api/mcphub/servers")
async def mcphub_servers(request: web.Request):
    _require_perm(request, "view_mcphub")
    try:
        return web.json_response({"servers": await upstream.mcphub_servers()})
    except Exception as exc:
        return _err(exc)


# ---------------- Hermes ----------------
@routes.get("/api/hermes/sessions")
async def hermes_sessions(request: web.Request):
    uid = _uid(request)
    limit = min(int(request.query.get("limit", "40")), 100)
    remote_items = []
    show_cron = request.query.get("cron") == "1" and has_perm(uid, "manage_cron")
    try:
        if show_cron:
            data = await upstream.hermes("GET", f"/api/sessions?limit={limit}")
            remote_items = data.get("data", [])
        else:
            t_data = await upstream.hermes("GET", f"/api/sessions?source=telegram&limit={limit}")
            a_data = await upstream.hermes("GET", f"/api/sessions?source=api_server&limit={limit}")
            t_items = t_data.get("data", []) if isinstance(t_data, dict) else []
            a_items = a_data.get("data", []) if isinstance(a_data, dict) else []
            remote_items = list({str(s.get("id")): s for s in t_items + a_items}.values())
    except UpstreamError as exc:
        log.info("Upstream hermes sessions unavailable (%s), using local session store", exc)

    filtered = await merge_hermes_sessions_for_user(uid, remote_items, request.query.get("topic_id"))
    return web.json_response({"sessions": filtered})


@routes.get("/api/hermes/sessions/{sid}/messages")
async def hermes_messages(request: web.Request):
    uid = _uid(request)
    raw_sid = _id(request, "sid")
    sid = resolve_session_alias(raw_sid)
    if not can_access_session(sid, uid) and not can_access_session(raw_sid, uid):
        return web.json_response({"error": "Access to this session denied"}, status=403)

    target_profile = get_session_profile(sid) or get_session_profile(raw_sid)
    endpoint = (
        f"/p/{target_profile}/api/sessions/{sid}/messages?limit=60&order=latest"
        if target_profile
        else f"/api/sessions/{sid}/messages?limit=60&order=latest"
    )
    try:
        data = await upstream.hermes("GET", endpoint)
        msgs = [m for m in data.get("data", []) if m.get("role") in ("user", "assistant") and m.get("content")]
        if msgs:
            return web.json_response({"messages": msgs})
    except UpstreamError as exc:
        log.debug("Upstream hermes messages lookup skipped for %s: %s", sid, exc)

    try:
        specialist_msgs = await asyncio.to_thread(get_specialist_messages, sid, 80)
        if specialist_msgs:
            return web.json_response({"messages": specialist_msgs})
    except Exception as exc:
        log.debug("Specialist messages lookup error: %s", exc)

    for s in get_local_sessions(uid):
        if str(s.get("id")) in (sid, raw_sid):
            return web.json_response({"messages": s.get("messages", [])})
    return web.json_response({"messages": []})


@routes.post("/api/hermes/sessions")
async def hermes_new_session(request: web.Request):
    uid = _uid(request)
    profile = get_user_profile(uid)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "Malformed JSON payload"}, status=400)
    title = str(body.get("title") or "Hub Chat")[:80]
    topic_id = body.get("topic_id")
    payload: dict = {"title": title, "source": "api_server"}
    if profile["role"] != "owner":
        payload["system_prompt"] = (
            f"You are Hermes assisting {profile['first_name']} (Telegram ID: {uid}, Role: {profile['role_title']}). "
            f"Reply in English. Important security rule: {profile['first_name']} is NOT the primary system owner. "
            f"Do NOT execute destructive server/Docker/SSH commands or expose private personal messages of Owner."
        )
    sid = None
    try:
        data = await upstream.hermes("POST", "/api/sessions", payload)
        sid = data.get("id") or data.get("session_id") or data.get("session", {}).get("id")
    except UpstreamError as exc:
        if "already in use" in str(exc) or "invalid_title" in str(exc):
            try:
                payload["title"] = f"{title[:65]} ({uuid.uuid4().hex[:4]})"
                data = await upstream.hermes("POST", "/api/sessions", payload)
                sid = data.get("id") or data.get("session_id") or data.get("session", {}).get("id")
            except UpstreamError:
                sid = f"chat_{int(time.time())}_{uuid.uuid4().hex[:6]}"
        else:
            sid = f"chat_{int(time.time())}_{uuid.uuid4().hex[:6]}"

    if sid:
        record_local_session(
            session_id=str(sid),
            user_id=uid,
            title=title,
            source="api_server",
            topic_id=int(topic_id) if topic_id is not None else None,
        )
    return web.json_response({"id": sid})


@routes.post("/api/hermes/sessions/{sid}/chat")
async def hermes_chat(request: web.Request):
    """Proxy Hermes SSE stream or fallback to OmniRoute with local session persistence."""
    uid, raw_sid = _uid(request), _id(request, "sid")
    sid = resolve_session_alias(raw_sid)
    if not can_access_session(sid, uid) and not can_access_session(raw_sid, uid):
        return web.json_response({"error": "Access to this session denied"}, status=403)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "Malformed JSON payload"}, status=400)
    message = str(body.get("message", "")).strip()
    image_b64 = str(body.get("image_b64") or body.get("imageB64") or "").strip()
    sys_context = str(body.get("system_context") or "").strip()
    raw_model = str(body.get("model", "")).strip()
    model = None if raw_model in ("", "auto", "default", "personal-gemini-fast-cascade", "fast-cascade") else raw_model
    origin_dev = str(body.get("origin_device_id") or request.headers.get("X-Device-Id") or "web").strip()
    origin_plat = str(body.get("origin_platform") or ("android" if "pixel" in origin_dev else "web")).strip()
    reply_to = body.get("reply_to")
    if isinstance(reply_to, dict) and reply_to.get("content"):
        quote_text = str(reply_to.get("content")).strip()[:300]
        sender = str(reply_to.get("sender") or "User").strip()
        message = f'> Quoted [{sender}]: "{quote_text}"\n\n{message}'
    if not message and not image_b64:
        return web.json_response({"error": "empty message"}, status=400)
    resp = web.StreamResponse(
        headers={"Content-Type": "text/event-stream", "Cache-Control": "no-cache", "X-Accel-Buffering": "no"}
    )
    await resp.prepare(request)

    async def _send_instant(text: str, prev_tag: str | None = None, action: dict | None = None) -> web.StreamResponse:
        await resp.write(f"event: message\ndata: {json.dumps({'delta': text})}\n\n".encode())
        if action:
            await resp.write(f"event: action\ndata: {json.dumps(action)}\n\n".encode())
        await resp.write(b"data: [DONE]\n\n")
        await resp.write_eof()
        record_local_session(
            session_id=sid,
            user_id=uid,
            preview=(prev_tag or message)[:80],
            append_exchange=((prev_tag or message), text),
        )
        return resp

    if message.startswith("Hallo Owner, zu dem Anruf:"):
        from .calls import _calls

        call_topic = message.split("Hallo Owner, zu dem Anruf:", 1)[1].strip()
        matched = next((c for c in reversed(list(_calls.values())) if call_topic in str(c.get("title", ""))), None) or (
            list(_calls.values())[-1] if _calls else None
        )
        spoken = (
            str(matched.get("message") or "").strip()
            if matched
            else f"Hallo Owner, hier ist Hermes. Ich rufe dich an wegen: {call_topic}."
        )
        return await _send_instant(spoken, "[Anruf angenommen]")

    from .assistant_context import build_assistant_system_clause
    from .chat_router import dispatch_smart_chat_route

    is_desktop_copilot = origin_dev == "windows-desktop" or sid.startswith("desktop")
    is_voice = sid.startswith("voice_") or origin_plat in ("android", "android-tv")

    if not image_b64 and not is_desktop_copilot:
        routed = await dispatch_smart_chat_route(
            message=message,
            user_id=uid,
            origin_device_id=origin_dev,
            origin_platform=origin_plat,
            is_voice=is_voice,
        )
        if routed:
            return await _send_instant(routed["text"], action=routed.get("action"))

    assistant_clause = build_assistant_system_clause(uid, origin_dev)
    if assistant_clause:
        sys_context = f"{assistant_clause}\n{sys_context}".strip()

    voice_instruction = (
        " You are in live voice conversation mode. Reply naturally, fluidly, and concisely (1-3 sentences). Never use markdown formatting, asterisks, bullet points, or emojis."
        if is_voice
        else ""
    )
    use_fast_voice_stream = (
        is_voice and not is_desktop_copilot and not bool(image_b64) and len(message) < 280 and "```tsv" not in message
    )
    target_profile = get_session_profile(sid) or get_session_profile(raw_sid)
    streamed_successfully, assistant_buf = await stream_hermes_with_omniroute_fallback(
        resp,
        sid=sid,
        uid=uid,
        message=message,
        model=model,
        raw_model=raw_model,
        target_profile=target_profile,
        sys_context=sys_context,
        voice_instruction=voice_instruction,
        is_voice=is_voice,
        use_fast_voice_stream=use_fast_voice_stream,
        image_b64=image_b64,
    )
    if streamed_successfully:
        record_local_session(
            session_id=sid, user_id=uid, preview=message[:80], append_exchange=(message, "".join(assistant_buf).strip())
        )
    try:
        await resp.write_eof()
    except (ConnectionResetError, asyncio.CancelledError) as eof_exc:
        log.debug("Client closed stream before EOF: %s", eof_exc)
    return resp
