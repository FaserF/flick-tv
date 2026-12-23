"""Agora Multi-Agent Team & Motion REST API routes for Hermes Agent Hub.

Proxies and manages Agora plugin endpoints (`/api/agora/*`):
- Projects: list, start, stop, heartbeat
- Motions: active, closed, details, messages
- Teams & Workers: templates, active profiles, roles
"""

from __future__ import annotations

import logging
import os
from typing import Any

import aiohttp
from aiohttp import web

from .auth import request_user
from .upstream import upstream

log = logging.getLogger("hub.agora_routes")
agora_routes = web.RouteTableDef()

HERMES_URL = os.getenv("HERMES_API_URL", "http://hermes:8642").rstrip("/")


def _auth_gate(request: web.Request) -> bool:
    return request_user(request) is not None


async def _proxy_hermes_agora(method: str, path: str, payload: dict[str, Any] | None = None) -> web.Response:
    """Forward requests to Hermes Agent's internal Agora plugin API."""
    if not upstream.http:
        return web.json_response({"error": "Upstream client uninitialized"}, status=503)

    url = f"{HERMES_URL}/api/plugins/agora/{path.lstrip('/')}"
    headers = {"Content-Type": "application/json"}
    api_key = os.getenv("HERMES_API_KEY", "")
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"

    try:
        async with upstream.http.request(
            method, url, json=payload, headers=headers, timeout=aiohttp.ClientTimeout(total=15)
        ) as resp:
            data = await resp.json()
            return web.json_response(data, status=resp.status)
    except aiohttp.ClientConnectorError:
        # Fallback simulated response if Agora plugin is still initializing
        log.debug("Hermes Agora proxy connector fallback for %s", path)
        return web.json_response(
            {
                "status": "offline_fallback",
                "message": "Hermes Agora daemon initializing or running locally",
                "path": path,
            },
            status=200,
        )
    except Exception as exc:
        log.warning("Hermes Agora proxy error: %s", exc)
        return web.json_response({"error": str(exc)}, status=502)


@agora_routes.get("/api/agora/projects")
async def agora_list_projects(request: web.Request) -> web.Response:
    """List all Agora projects and their heartbeat state."""
    if not _auth_gate(request):
        return web.json_response({"error": "Unauthorized"}, status=401)
    return await _proxy_hermes_agora("GET", "projects")


@agora_routes.get("/api/agora/projects/{name}")
async def agora_get_project(request: web.Request) -> web.Response:
    """Get project details."""
    if not _auth_gate(request):
        return web.json_response({"error": "Unauthorized"}, status=401)
    name = request.match_info["name"]
    return await _proxy_hermes_agora("GET", f"projects/{name}")


@agora_routes.post("/api/agora/projects")
async def agora_create_project(request: web.Request) -> web.Response:
    """Start or create an Agora multi-agent project."""
    if not _auth_gate(request):
        return web.json_response({"error": "Unauthorized"}, status=401)
    try:
        data = await request.json()
    except Exception:
        data = {}
    return await _proxy_hermes_agora("POST", "projects", payload=data)


@agora_routes.post("/api/agora/projects/{name}/trigger")
async def agora_trigger_project(request: web.Request) -> web.Response:
    """Trigger an immediate heartbeat cycle for a project."""
    if not _auth_gate(request):
        return web.json_response({"error": "Unauthorized"}, status=401)
    name = request.match_info["name"]
    return await _proxy_hermes_agora("POST", f"projects/{name}/trigger")


@agora_routes.get("/api/agora/projects/{name}/motions")
async def agora_project_motions(request: web.Request) -> web.Response:
    """List motions (debates, votes) inside an Agora project."""
    if not _auth_gate(request):
        return web.json_response({"error": "Unauthorized"}, status=401)
    name = request.match_info["name"]
    return await _proxy_hermes_agora("GET", f"projects/{name}/motions")


@agora_routes.get("/api/agora/projects/{name}/chat")
async def agora_project_chat(request: web.Request) -> web.Response:
    """Retrieve team channel message stream for a project."""
    if not _auth_gate(request):
        return web.json_response({"error": "Unauthorized"}, status=401)
    name = request.match_info["name"]
    return await _proxy_hermes_agora("GET", f"projects/{name}/chat")


@agora_routes.post("/api/agora/projects/{name}/chat")
async def agora_post_project_chat(request: web.Request) -> web.Response:
    """Post an operator instruction to the Agora project team channel."""
    if not _auth_gate(request):
        return web.json_response({"error": "Unauthorized"}, status=401)
    name = request.match_info["name"]
    try:
        data = await request.json()
    except Exception:
        data = {}
    return await _proxy_hermes_agora("POST", f"projects/{name}/chat", payload=data)


@agora_routes.get("/api/agora/workers")
async def agora_list_workers(request: web.Request) -> web.Response:
    """List worker templates and active profiles."""
    if not _auth_gate(request):
        return web.json_response({"error": "Unauthorized"}, status=401)
    return await _proxy_hermes_agora("GET", "workers")


@agora_routes.get("/api/agora/teams")
async def agora_list_teams(request: web.Request) -> web.Response:
    """List formed multi-agent teams."""
    if not _auth_gate(request):
        return web.json_response({"error": "Unauthorized"}, status=401)
    return await _proxy_hermes_agora("GET", "teams")
