"""Kanban REST API routes for Hermes Agent Hub."""

from __future__ import annotations

import logging
from typing import Any

from aiohttp import web

from .auth import request_user
from .kanban import (
    create_kanban_task,
    delete_kanban_task,
    get_kanban_board,
    get_kanban_stats,
    update_kanban_task,
)
from .users import has_perm

log = logging.getLogger("hub.kanban_routes")
kanban_routes = web.RouteTableDef()


@kanban_routes.get("/api/kanban/board")
async def kanban_board_endpoint(request: web.Request) -> web.Response:
    """Return all kanban cards grouped by columns."""
    board = get_kanban_board()
    return web.json_response(board)


@kanban_routes.get("/api/kanban/stats")
async def kanban_stats_endpoint(request: web.Request) -> web.Response:
    """Return kanban status and assignee statistics."""
    stats = get_kanban_stats()
    return web.json_response(stats)


def _parse_priority(raw: Any) -> int:
    if isinstance(raw, (int, float)):
        return int(raw)
    s = str(raw or "").strip().lower()
    if s in ("urgent", "critical"):
        return 3
    if s == "high":
        return 2
    if s in ("medium", "normal"):
        return 1
    if s in ("", "low"):
        return 0
    try:
        return int(s)
    except ValueError:
        return 0


@kanban_routes.post("/api/kanban/tasks")
async def kanban_create_task_endpoint(request: web.Request) -> web.Response:
    """Create a persistent Kanban task."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    title = str(body.get("title") or "").strip()
    if not title:
        return web.json_response({"error": "title required"}, status=400)
    res = create_kanban_task(
        title=title,
        body=str(body.get("body") or body.get("description") or ""),
        assignee=str(body.get("assignee") or body.get("department") or "unassigned"),
        status=str(body.get("status") or "todo"),
        priority=_parse_priority(body.get("priority")),
    )
    return web.json_response(res, status=201 if res.get("ok") else 500)


@kanban_routes.patch("/api/kanban/tasks/{tid}")
async def kanban_update_task_endpoint(request: web.Request) -> web.Response:
    """Update Kanban task status, title, assignee, priority, or notes."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    tid = request.match_info["tid"]
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    res = update_kanban_task(tid, body if isinstance(body, dict) else {})
    status = 200 if res.get("ok") else (404 if "not found" in str(res.get("error", "")).lower() else 400)
    return web.json_response(res, status=status)


@kanban_routes.delete("/api/kanban/tasks/{tid}")
async def kanban_delete_task_endpoint(request: web.Request) -> web.Response:
    """Delete a Kanban task (owner/maintainer or paired mobile token only)."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    if uid != "hermes" and not has_perm(uid, "manage_users"):
        return web.json_response({"error": "forbidden"}, status=403)
    tid = request.match_info["tid"]
    res = delete_kanban_task(tid)
    return web.json_response(res, status=200 if res.get("ok") else 404)
