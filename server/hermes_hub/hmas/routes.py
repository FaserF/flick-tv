"""REST API endpoints for HMAS (Hierarchical Multi-Agent System)."""

from __future__ import annotations

import logging
import time

from aiohttp import web

from .bootstrap import create_hmas_enterprise
from .core.checkpoint import checkpoint_store
from .governance.watchdog import watchdog
from .memory.engine import memory_engine

log = logging.getLogger("hub.hmas_routes")
hmas_routes = web.RouteTableDef()

_hmas_ceo = None
_hmas_loop = None


def get_hmas_instances():
    global _hmas_ceo, _hmas_loop
    if _hmas_ceo is None or _hmas_loop is None:
        _hmas_ceo, _hmas_loop = create_hmas_enterprise()
    return _hmas_ceo, _hmas_loop


@hmas_routes.get("/api/hmas/status")
async def hmas_status_endpoint(_request: web.Request) -> web.Response:
    """Return live status of the HMAS enterprise and Watchdog governance."""
    ceo, loop = get_hmas_instances()
    return web.json_response(
        {
            "status": "ONLINE",
            "ceo": ceo.name,
            "departments": [dh.domain for dh in ceo.department_heads.values()],
            "watchdog": {
                "circuit_breaker_tripped": watchdog.circuit_breaker_tripped,
                "hourly_tokens": watchdog.hourly_tokens,
                "daily_cost": watchdog.daily_cost,
            },
            "heartbeat_loop_running": loop.is_running,
            "waiting_tasks_count": len(checkpoint_store.list_waiting()),
        }
    )


@hmas_routes.post("/api/hmas/dispatch")
async def hmas_dispatch_endpoint(request: web.Request) -> web.Response:
    """Ingest a new task for the HMAS enterprise."""
    try:
        data = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON"}, status=400)

    prompt = (data.get("prompt") or "").strip()
    if not prompt:
        return web.json_response({"error": "Prompt is required"}, status=400)

    task_id = data.get("task_id") or f"task_{int(time.time())}"
    context = data.get("context", {})

    ceo, _ = get_hmas_instances()
    try:
        result = await ceo.handle_user_request(task_id=task_id, prompt=prompt, context=context)
        return web.json_response(result)
    except Exception as exc:
        log.error("HMAS dispatch failed: %s", exc, exc_info=True)
        return web.json_response({"error": str(exc)}, status=500)


@hmas_routes.post("/api/hmas/approval")
async def hmas_approval_endpoint(request: web.Request) -> web.Response:
    """Telegram / WebApp HITL callback for critical task approval/rejection."""
    try:
        data = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON"}, status=400)

    task_id = data.get("task_id")
    approved = data.get("approved", False)
    feedback = data.get("feedback", "")

    if not task_id:
        return web.json_response({"error": "task_id is required"}, status=400)

    ceo, _ = get_hmas_instances()
    try:
        # Record human feedback in continuous learning engine
        memory_engine.record_human_feedback(
            task_id=task_id,
            approach="HITL decision gate",
            approved=approved,
            feedback=feedback,
        )

        res = await ceo.resume_task(task_id=task_id, approved=approved, feedback=feedback)
        return web.json_response(res)
    except Exception as exc:
        log.error("HMAS approval handling failed: %s", exc, exc_info=True)
        return web.json_response({"error": str(exc)}, status=500)


@hmas_routes.get("/api/hmas/memory/preferences")
async def hmas_preferences_endpoint(_request: web.Request) -> web.Response:
    """Return learned semantic preferences."""
    prefs = memory_engine.get_relevant_preferences()
    failures = memory_engine.get_past_failures_or_lessons()
    return web.json_response({"preferences": prefs, "past_lessons": failures})


@hmas_routes.post("/api/hmas/watchdog/reset")
async def hmas_watchdog_reset_endpoint(_request: web.Request) -> web.Response:
    """Reset the Watchdog circuit breaker."""
    watchdog.reset_circuit_breaker()
    return web.json_response({"status": "RESET", "circuit_breaker_tripped": False})
