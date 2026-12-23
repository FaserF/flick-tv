"""Hermes cron-job and Jules session routes (split out of routes.py)."""

import contextlib
import json
import logging
import time
from typing import Any

from aiohttp import web

from .routes import _err, _id, _require_perm, _uid
from .upstream import UpstreamError, upstream
from .users import has_perm

log = logging.getLogger("hub.routes.jobs")
jobs_routes = web.RouteTableDef()

_JOBS_CACHE: dict[str, Any] = {"data": [], "ts": 0.0}
_JOBS_CACHE_TTL = 15.0


@jobs_routes.get("/api/hermes/jobs")
async def hermes_jobs(request: web.Request):
    if not has_perm(_uid(request), "view_telemetry"):
        return web.json_response({"jobs": []})
    now = time.time()
    if _JOBS_CACHE["data"] and (now - _JOBS_CACHE["ts"]) < _JOBS_CACHE_TTL:
        return web.json_response({"jobs": _JOBS_CACHE["data"]})
    try:
        data = await upstream.hermes("GET", "/api/jobs?include_disabled=true")
        jobs = data.get("jobs", [])
        if jobs:
            _JOBS_CACHE["data"], _JOBS_CACHE["ts"] = jobs, now
        return web.json_response({"jobs": jobs})
    except UpstreamError as exc:
        return web.json_response({"jobs": _JOBS_CACHE["data"]}) if _JOBS_CACHE["data"] else _err(exc)


@jobs_routes.post("/api/hermes/jobs/{jid}/{action}")
async def hermes_job_action(request: web.Request):
    _require_perm(request, "manage_cron")
    jid, action = _id(request, "jid"), request.match_info["action"]
    if action not in ("run", "pause", "resume"):
        raise web.HTTPBadRequest(text="invalid action")
    try:
        return web.json_response(await upstream.hermes("POST", f"/api/jobs/{jid}/{action}", {}))
    except UpstreamError as exc:
        return _err(exc)


# ---------------- Paseo / Jules ----------------
@jobs_routes.get("/api/jules/sessions")
async def jules_sessions(request: web.Request):
    """List recent Jules coding sessions via MCPHub google-jules tool or OmniRoute/HMAS."""
    if not has_perm(_uid(request), "manage_paseo"):
        return web.json_response({"sessions": []})
    sessions: list = []
    try:
        data = await upstream.mcphub_call_tool("google-jules", "jules_list_sessions", {})
        if isinstance(data, dict):
            for item in data.get("content", []):
                if isinstance(item, dict) and item.get("type") == "text":
                    with contextlib.suppress(Exception):
                        parsed = json.loads(item.get("text", "{}"))
                        sessions.extend(parsed.get("sessions", []) if isinstance(parsed, dict) else parsed)
            if "sessions" in data and isinstance(data["sessions"], list):
                sessions.extend(data["sessions"])
        elif isinstance(data, list):
            sessions.extend(data)
    except Exception as exc:
        log.debug("MCPHub google-jules list_sessions fallback: %s", exc)

    if not sessions:
        try:
            from .agents_unified import get_omniroute_cloud_tasks

            for t in await get_omniroute_cloud_tasks(limit=15):
                if t.get("provider_id") == "jules" or "jules" in str(t.get("model", "")).lower():
                    sessions.append(
                        {
                            "id": t.get("id") or t.get("task_id"),
                            "title": t.get("title") or t.get("prompt", "Jules Coding Session")[:60],
                            "status": t.get("status", "active"),
                            "repo": t.get("repo", "Google Cloud Swarm"),
                            "updatedAt": t.get("updated_at") or t.get("created_at", ""),
                        }
                    )
        except Exception as exc:
            log.debug("OmniRoute cloud tasks fallback: %s", exc)
    return web.json_response({"sessions": sessions})
