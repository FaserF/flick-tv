"""Hermes cron-job routes (split out of routes.py)."""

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
