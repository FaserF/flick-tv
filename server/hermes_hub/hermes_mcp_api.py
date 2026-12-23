"""Internal REST bridge for the Hermes Gemini MCP server (1:1 Telegram feature parity)."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
import uuid
from typing import Any

from aiohttp import web

from . import config as cfg
from . import timers
from .a2a_bridge import _TASK_STORE, A2A_NODES, _a2a_task_response
from .assistant_context import fetch_ha_areas, get_assistant_context, update_assistant_context
from .auth import request_user, verify_agent_token
from .chat_router import cancel_or_list_timers_for_chat
from .hermes_mcp_helpers import (
    list_hermes_skills,
    read_cron_jobs_fallback,
    read_hermes_doc,
    read_hermes_skill,
    read_telegram_history,
    resolve_topic_meta,
)
from .hermes_mcp_memory import memory_forget, memory_list, memory_remember, rag_hybrid_search
from .hermes_profiles import PROFILE_TO_TOPIC, resolve_session_alias
from .notifications import dispatch_push_notification
from .smart_home import try_execute_instant_smarthome
from .summary import get_summary
from .telegram_notify import convert_hermes_card_for_telegram
from .telemetry import get_diagnostics_report, get_recent_logs
from .timers import parse_duration_seconds, schedule_cross_device_timer
from .upstream import UpstreamError, upstream

log = logging.getLogger("hub.hermes_mcp_api")
hermes_mcp_routes = web.RouteTableDef()

_BACKGROUND_DELEGATIONS: dict[str, dict[str, Any]] = {}


def _owner_uid() -> str:
    return (cfg.ALLOWED_USER_ID.split(",")[0].strip() if cfg.ALLOWED_USER_ID else "") or "649657901"


def _require_internal_auth(request: web.Request) -> str:
    x_secret = request.headers.get("X-Jarvis-Secret", "").strip()
    if x_secret and verify_agent_token(x_secret):
        return _owner_uid()
    uid = request_user(request)
    if not uid:
        raise web.HTTPUnauthorized(text=json.dumps({"error": "unauthorized"}), content_type="application/json")
    return uid


async def _parse_json(request: web.Request) -> dict[str, Any]:
    if not request.can_read_body:
        return {}
    try:
        data = await request.json()
        return data if isinstance(data, dict) else {}
    except (ValueError, TypeError) as exc:
        raise web.HTTPBadRequest(text=json.dumps({"error": "invalid json"}), content_type="application/json") from exc


async def _send_telegram_raw(
    text: str,
    topic_id: int = 0,
    silent: bool = False,
    parse_mode: str = "Markdown",
) -> dict[str, Any]:
    token = cfg.BOT_TOKEN or os.getenv("TELEGRAM_BOT_TOKEN", "")
    if not token:
        return {"ok": False, "error": "TELEGRAM_BOT_TOKEN not configured"}
    clean_text, reply_markup = convert_hermes_card_for_telegram(text)
    payload: dict[str, Any] = {
        "chat_id": _owner_uid(),
        "text": clean_text[:4000],
        "disable_notification": bool(silent),
        "link_preview_options": {"is_disabled": True},
    }
    if parse_mode and parse_mode.lower() not in ("plain", "none"):
        payload["parse_mode"] = parse_mode
    if topic_id > 0:
        payload["message_thread_id"] = topic_id
    if reply_markup:
        payload["reply_markup"] = reply_markup

    if upstream.http is None:
        return {"ok": False, "error": "HTTP client not initialized"}
    url = f"https://api.telegram.org/bot{token}/sendMessage"
    async with upstream.http.post(url, json=payload) as resp:
        data = await resp.json(content_type=None)
        if resp.status >= 400 and payload.get("parse_mode"):
            payload.pop("parse_mode", None)
            async with upstream.http.post(url, json=payload) as retry_resp:
                data = await retry_resp.json(content_type=None)
        msg_id = str(((data.get("result") or {}) if isinstance(data, dict) else {}).get("message_id") or "")
        return {"ok": bool(data.get("ok")) if isinstance(data, dict) else False, "message_id": msg_id, "raw": data}


@hermes_mcp_routes.get("/api/internal/hermes/bootstrap")
async def internal_bootstrap(request: web.Request) -> web.Response:
    uid = _require_internal_auth(request)
    soul = read_hermes_doc("SOUL.md", max_chars=5000)
    user_profile = read_hermes_doc("USER.md", max_chars=4000)
    core_memory = read_hermes_doc("MEMORY.md", max_chars=5000)
    ctx = get_assistant_context(uid)
    now = int(time.time())
    active_timers = [
        {**t, "remaining_seconds": max(0, int(t["fires_at"]) - now)}
        for t in timers._ACTIVE_TIMERS.values()
        if t.get("status") == "running"
    ]
    fleet_summary: dict[str, Any] = {}
    try:
        summ = await asyncio.wait_for(get_summary(force=False, user_id=uid), timeout=3.5)
        fleet_summary = {"summary": summ.get("summary", ""), "stats": summ.get("stats", {})}
    except Exception as exc:
        log.debug("Bootstrap summary skipped: %s", exc)

    specialists = [{"slug": slug, "topic_id": tid, "title": title} for slug, (tid, title) in PROFILE_TO_TOPIC.items()]
    return web.json_response(
        {
            "ok": True,
            "soul": soul,
            "user_profile": user_profile,
            "core_memory": core_memory,
            "assistant_context": ctx,
            "active_timers": active_timers,
            "specialists": specialists,
            "a2a_nodes": list(A2A_NODES.keys()),
            "fleet_summary": fleet_summary,
        }
    )


@hermes_mcp_routes.post("/api/internal/hermes/rag/search")
async def internal_rag_search(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    body = await _parse_json(request)
    query = str(body.get("query") or "").strip()
    if not query:
        return web.json_response({"error": "query is required"}, status=400)
    source_type = str(body.get("source_type") or "").strip()
    limit = int(body.get("limit") or 8)
    return web.json_response(await rag_hybrid_search(query, source_type=source_type, limit=limit))


@hermes_mcp_routes.get("/api/internal/hermes/memory")
async def internal_memory_list(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    q = request.query.get("q", "")
    category = request.query.get("category", "")
    limit = int(request.query.get("limit") or 30)
    core_text = read_hermes_doc("MEMORY.md", max_chars=12000)
    return web.json_response(await memory_list(query=q, category=category, limit=limit, core_memory_text=core_text))


@hermes_mcp_routes.post("/api/internal/hermes/memory/remember")
async def internal_memory_remember(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    body = await _parse_json(request)
    content = str(body.get("content") or "").strip()
    if not content:
        return web.json_response({"error": "content is required"}, status=400)
    res = await memory_remember(
        content=content,
        category=str(body.get("category") or "general"),
        key=str(body.get("key") or ""),
        confidence=float(body.get("confidence") or 0.95),
    )
    return web.json_response(res)


@hermes_mcp_routes.post("/api/internal/hermes/memory/forget")
async def internal_memory_forget(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    body = await _parse_json(request)
    ident = str(body.get("identifier") or "").strip()
    if not ident:
        return web.json_response({"error": "identifier is required"}, status=400)
    return web.json_response(await memory_forget(ident))


@hermes_mcp_routes.get("/api/internal/hermes/telegram/history")
async def internal_telegram_history(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    topic = request.query.get("topic", "")
    q = request.query.get("q", "")
    limit = int(request.query.get("limit") or 20)
    msgs = await read_telegram_history(topic=topic, query=q, limit=limit)
    tid, prof, title = resolve_topic_meta(topic)
    return web.json_response({"ok": True, "topic_id": tid, "profile": prof, "title": title, "messages": msgs})


@hermes_mcp_routes.post("/api/internal/hermes/telegram/send")
async def internal_telegram_send(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    body = await _parse_json(request)
    text = str(body.get("text") or "").strip()
    if not text:
        return web.json_response({"error": "text is required"}, status=400)
    topic = str(body.get("topic") or "main")
    tid, _, title = resolve_topic_meta(topic)
    silent = bool(body.get("silent", False))
    parse_mode = str(body.get("parse_mode") or "Markdown")
    res = await _send_telegram_raw(text, topic_id=tid, silent=silent, parse_mode=parse_mode)
    return web.json_response({**res, "topic_id": tid, "topic": title})


@hermes_mcp_routes.post("/api/internal/hermes/notify")
async def internal_notify(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    body = await _parse_json(request)
    title = str(body.get("title") or "Hermes").strip()
    message = str(body.get("message") or "").strip()
    if not message:
        return web.json_response({"error": "message is required"}, status=400)
    silent = bool(body.get("silent", False))
    tg_res = await _send_telegram_raw(f"**{title}**\n{message}", topic_id=0, silent=silent)
    push_res: dict[str, Any] = {}
    try:
        push_res = await dispatch_push_notification(
            target=str(body.get("target") or "all"),
            title=title,
            body=message,
            category=str(body.get("priority") or "general"),
            notify_telegram=False,
        )
    except Exception as exc:
        log.debug("Push notification skipped: %s", exc)
    return web.json_response({"ok": True, "telegram": tg_res, "push": push_res})


@hermes_mcp_routes.get("/api/internal/hermes/skills")
async def internal_skills_list(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    skills = await asyncio.to_thread(list_hermes_skills)
    return web.json_response({"ok": True, "count": len(skills), "skills": skills})


@hermes_mcp_routes.get("/api/internal/hermes/skills/{name}")
async def internal_skill_read(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    name = request.match_info.get("name", "")
    try:
        data = await asyncio.to_thread(read_hermes_skill, name)
        return web.json_response({"ok": True, **data})
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)
    except FileNotFoundError as exc:
        return web.json_response({"error": str(exc)}, status=404)


@hermes_mcp_routes.get("/api/internal/hermes/cron")
@hermes_mcp_routes.post("/api/internal/hermes/cron")
async def internal_cron(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    body = await _parse_json(request) if request.method == "POST" else {}
    action = str(body.get("action") or "list").strip().lower()
    job_id = str(body.get("job_id") or "").strip()
    payload = body.get("payload") if isinstance(body.get("payload"), dict) else {}

    try:
        if action == "list":
            try:
                data = await upstream.hermes("GET", "/api/jobs?include_disabled=true")
                return web.json_response({"ok": True, "jobs": data.get("jobs", [])})
            except UpstreamError:
                jobs = await asyncio.to_thread(read_cron_jobs_fallback)
                return web.json_response({"ok": True, "jobs": jobs, "fallback": True})
        if action in ("run", "pause", "resume"):
            if not job_id:
                return web.json_response({"error": "job_id required"}, status=400)
            data = await upstream.hermes("POST", f"/api/jobs/{job_id}/{action}", {})
            return web.json_response({"ok": True, **data})
        if action == "create":
            data = await upstream.hermes("POST", "/api/jobs", payload)
            return web.json_response({"ok": True, **data})
        if action == "delete":
            if not job_id:
                return web.json_response({"error": "job_id required"}, status=400)
            data = await upstream.hermes("DELETE", f"/api/jobs/{job_id}")
            return web.json_response({"ok": True, **data})
        return web.json_response({"error": f"Unsupported cron action '{action}'"}, status=400)
    except UpstreamError as exc:
        return web.json_response({"ok": False, "error": str(exc)}, status=502)


@hermes_mcp_routes.get("/api/internal/hermes/timers")
@hermes_mcp_routes.post("/api/internal/hermes/timers")
async def internal_timers(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    body = await _parse_json(request) if request.method == "POST" else {}
    action = str(body.get("action") or "list").strip().lower()
    now = int(time.time())

    if action == "list":
        items = [
            {**t, "remaining_seconds": max(0, int(t["fires_at"]) - now)}
            for t in timers._ACTIVE_TIMERS.values()
            if t.get("status") == "running"
        ]
        return web.json_response({"ok": True, "timers": items})
    if action == "cancel":
        res = cancel_or_list_timers_for_chat(str(body.get("query") or "stop"))
        return web.json_response({"ok": True, **(res or {"text": "No active timers."})})
    if action == "create":
        secs = int(body.get("seconds") or 0)
        if secs <= 0:
            secs = parse_duration_seconds(str(body.get("duration") or body.get("query") or "")) or 0
        if secs <= 0:
            return web.json_response({"error": "Valid duration or seconds required"}, status=400)
        label = str(body.get("label") or "Gemini Timer").strip()
        rec = schedule_cross_device_timer(seconds=secs, label=label, origin_device_id="gemini", origin_platform="web")
        return web.json_response({"ok": True, "timer": rec})
    return web.json_response({"error": f"Unsupported timer action '{action}'"}, status=400)


@hermes_mcp_routes.post("/api/internal/hermes/smarthome")
async def internal_smarthome(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    body = await _parse_json(request)
    cmd = str(body.get("command") or "").strip()
    room = str(body.get("room") or "").strip()
    if not cmd:
        return web.json_response({"error": "command is required"}, status=400)
    if cmd.lower() in ("list_areas", "areas", "rooms"):
        return web.json_response({"ok": True, "areas": await fetch_ha_areas()})
    result = await try_execute_instant_smarthome(cmd, room_hint=room)
    return web.json_response({"ok": bool(result), "result": result or "No matching instant smart home action."})


@hermes_mcp_routes.post("/api/internal/hermes/delegate")
async def internal_delegate(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    body = await _parse_json(request)
    specialist = str(body.get("specialist") or "").strip().lower()
    prompt = str(body.get("prompt") or "").strip()
    if not specialist or specialist not in PROFILE_TO_TOPIC:
        return web.json_response(
            {"error": f"Unknown specialist '{specialist}'. Valid: {sorted(PROFILE_TO_TOPIC.keys())}"},
            status=400,
        )
    if not prompt:
        return web.json_response({"error": "prompt is required"}, status=400)

    tid, title = PROFILE_TO_TOPIC[specialist]
    sid = resolve_session_alias(str(tid))
    async_mode = bool(body.get("async_mode", True))
    mirror = bool(body.get("mirror_to_telegram", True))
    task_id = f"del_{uuid.uuid4().hex[:10]}"

    async def _run_delegation() -> str:
        chunks: list[str] = []
        async for raw in upstream.hermes_stream(sid, prompt, profile=specialist):
            for line in raw.decode("utf-8", errors="ignore").splitlines():
                s = line.strip()
                if not s.startswith("data:") or s[5:].strip() == "[DONE]":
                    continue
                try:
                    obj = json.loads(s[5:].strip())
                    if isinstance(obj, dict) and obj.get("delta"):
                        chunks.append(str(obj["delta"]))
                except ValueError:
                    continue
        reply = "".join(chunks).strip() or "Delegation finished with empty output."
        _BACKGROUND_DELEGATIONS[task_id] = {"status": "completed", "specialist": specialist, "reply": reply[:2000]}
        if mirror:
            await _send_telegram_raw(f"🤖 **[{title} · Gemini Delegation]**\n{reply[:3500]}", topic_id=tid)
        return reply

    if async_mode:
        _BACKGROUND_DELEGATIONS[task_id] = {"status": "running", "specialist": specialist}
        asyncio.create_task(_run_delegation())
        return web.json_response(
            {"ok": True, "status": "dispatched", "task_id": task_id, "specialist": specialist, "topic_id": tid}
        )

    try:
        reply = await asyncio.wait_for(_run_delegation(), timeout=45.0)
        return web.json_response({"ok": True, "status": "completed", "task_id": task_id, "reply": reply})
    except (TimeoutError, UpstreamError) as exc:
        return web.json_response({"ok": False, "error": str(exc)}, status=504)


@hermes_mcp_routes.post("/api/internal/hermes/a2a")
async def internal_a2a(request: web.Request) -> web.Response:
    _require_internal_auth(request)
    body = await _parse_json(request)
    action = str(body.get("action") or "list").strip().lower()

    if action == "list":
        nodes = {k: {"name": v["name"], "capabilities": v["capabilities"]} for k, v in A2A_NODES.items()}
        return web.json_response({"ok": True, "nodes": nodes})
    if action == "status":
        tid = str(body.get("task_id") or "").strip()
        if tid:
            task = _TASK_STORE.get(tid)
            return web.json_response({"ok": bool(task), "task": task}, status=200 if task else 404)
        return web.json_response({"ok": True, "tasks": list(_TASK_STORE.values())[-20:]})
    if action != "dispatch":
        return web.json_response({"error": f"Unsupported action '{action}'"}, status=400)

    target = str(body.get("target") or "").strip().lower()
    prompt = str(body.get("prompt") or "").strip()
    if target not in A2A_NODES:
        return web.json_response({"error": f"Unknown A2A node '{target}'"}, status=400)
    if not prompt:
        return web.json_response({"error": "prompt is required"}, status=400)

    if target == "gaming":
        if not bool(body.get("user_commanded")):
            return web.json_response(
                {
                    "ok": False,
                    "error": "GAMING_PC_APPROVAL_REQUIRED: Gaming PC actions require explicit user_commanded=true from Owner's direct prompt.",
                },
                status=403,
            )
        await _send_telegram_raw(f"🖥️ **Gemini App -> Gaming PC Audit:** {prompt[:240]}", topic_id=307361, silent=True)

    task_id = f"a2a_{uuid.uuid4().hex[:10]}"
    ctx_id = uuid.uuid4().hex[:10]
    try:
        res = await upstream.mcphub_call_tool(
            "compute-workers",
            "worker_spawn_agent",
            {
                "target": target,
                "title": prompt[:60],
                "prompt": prompt,
                "role": "code",
                "workspace": A2A_NODES[target].get("default_workspace", "/opt/docker"),
                "task_size": "medium",
            },
        )
        wrapped = _a2a_task_response(task_id, ctx_id, "COMPLETED", json.dumps(res, ensure_ascii=False))
        return web.json_response({"ok": True, "task_id": task_id, "target": target, **wrapped})
    except UpstreamError as exc:
        wrapped = _a2a_task_response(task_id, ctx_id, "FAILED", str(exc))
        return web.json_response({"ok": False, "error": str(exc), **wrapped}, status=502)


@hermes_mcp_routes.get("/api/internal/hermes/quick/{cmd}")
async def internal_quick(request: web.Request) -> web.Response:
    uid = _require_internal_auth(request)
    cmd = request.match_info.get("cmd", "").strip().lower()
    if cmd == "status":
        data = await get_summary(force=False, user_id=uid)
        return web.json_response({"ok": True, "command": "status", **data})
    if cmd == "quota":
        return web.json_response({"ok": True, "command": "quota", **(await upstream.omniroute_quotas())})
    if cmd == "logs":
        limit = min(int(request.query.get("limit") or 40), 150)
        return web.json_response({"ok": True, "command": "logs", "logs": get_recent_logs(limit=limit)})
    if cmd == "health":
        servers = await upstream.mcphub_servers()
        return web.json_response(
            {
                "ok": True,
                "command": "health",
                "diagnostics": get_diagnostics_report(),
                "mcphub_servers_count": len(servers),
                "mcphub_disconnected": [s["name"] for s in servers if s.get("status") != "connected"],
                "env_port": os.getenv("HUB_PORT", "8090"),
            }
        )
    return web.json_response({"error": f"Unknown quick command '{cmd}'"}, status=400)


@hermes_mcp_routes.get("/api/internal/hermes/settings")
@hermes_mcp_routes.post("/api/internal/hermes/settings")
async def internal_settings(request: web.Request) -> web.Response:
    uid = _require_internal_auth(request)
    if request.method == "GET":
        ctx = get_assistant_context(uid)
        mem = await memory_list(limit=15, core_memory_text=read_hermes_doc("MEMORY.md", max_chars=8000))
        return web.json_response({"ok": True, "context": ctx, "recent_memory": mem})
    body = await _parse_json(request)
    patch: dict[str, Any] = {}
    if isinstance(body.get("user_profile"), dict):
        patch["preferences"] = body["user_profile"]
    if isinstance(body.get("preferences"), dict):
        patch["preferences"] = body["preferences"]
    if isinstance(body.get("environment_context"), dict):
        patch["device_rooms"] = body["environment_context"]
    updated = update_assistant_context(uid, patch) if patch else get_assistant_context(uid)
    new_fact = str(body.get("new_fact") or "").strip()
    mem_res = await memory_remember(new_fact, category="general") if new_fact else None
    return web.json_response({"ok": True, "message": "Settings updated", "context": updated, "memory": mem_res})
