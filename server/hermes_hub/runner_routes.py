"""Runner Lease API Routes for Google Colab, Dell DinD, and GPU Worker Nodes."""

from __future__ import annotations

import logging

from aiohttp import web

from .runner_pool import runner_coordinator

log = logging.getLogger("runner_routes")
runner_routes = web.RouteTableDef()


@runner_routes.post("/api/runners/register")
async def register_runner_endpoint(request: web.Request) -> web.Response:
    """Register or refresh runner capabilities."""
    try:
        data = await request.json()
    except Exception:
        data = {}

    name = data.get("name", "generic-runner")
    capabilities = data.get("capabilities", [])
    metadata = data.get("metadata", {})

    node = runner_coordinator.register_runner(name, capabilities, metadata)
    return web.json_response(
        {
            "ok": True,
            "runner_id": node.runner_id,
            "name": node.name,
            "status": node.status.value,
        }
    )


@runner_routes.post("/api/runners/heartbeat")
async def runner_heartbeat_endpoint(request: web.Request) -> web.Response:
    """Renew runner lease heartbeat."""
    try:
        data = await request.json()
    except Exception:
        data = {}

    runner_id = data.get("runner_id", "")
    alive = runner_coordinator.heartbeat(runner_id)
    return web.json_response({"ok": alive, "runner_id": runner_id})


@runner_routes.post("/api/runners/pull")
async def pull_job_endpoint(request: web.Request) -> web.Response:
    """Pull the next available job for this runner based on its capabilities."""
    try:
        data = await request.json()
    except Exception:
        data = {}

    runner_id = data.get("runner_id", "")
    job = runner_coordinator.match_and_lease(runner_id)
    if not job:
        return web.json_response({"job": None})

    return web.json_response(
        {
            "job": {
                "job_id": job.job_id,
                "task_type": job.task_type,
                "payload": job.payload,
                "lease_id": job.lease_id,
                "lease_expires_at": job.lease_expires_at,
                "checkpoint": job.checkpoint,
            }
        }
    )


@runner_routes.post("/api/runners/checkpoint")
async def checkpoint_job_endpoint(request: web.Request) -> web.Response:
    """Save execution checkpoint."""
    try:
        data = await request.json()
    except Exception:
        data = {}

    runner_id = data.get("runner_id", "")
    job_id = data.get("job_id", "")
    checkpoint = data.get("checkpoint", {})

    ok = runner_coordinator.update_checkpoint(runner_id, job_id, checkpoint)
    return web.json_response({"ok": ok})


@runner_routes.post("/api/runners/complete")
async def complete_job_endpoint(request: web.Request) -> web.Response:
    """Report job completion."""
    try:
        data = await request.json()
    except Exception:
        data = {}

    runner_id = data.get("runner_id", "")
    job_id = data.get("job_id", "")
    result = data.get("result", {})

    ok = runner_coordinator.complete_job(runner_id, job_id, result)
    return web.json_response({"ok": ok})


@runner_routes.post("/api/runners/fail")
async def fail_job_endpoint(request: web.Request) -> web.Response:
    """Report job failure and request retry/re-queue."""
    try:
        data = await request.json()
    except Exception:
        data = {}

    runner_id = data.get("runner_id", "")
    job_id = data.get("job_id", "")
    error = data.get("error", "Unknown error")

    ok = runner_coordinator.fail_job(runner_id, job_id, error)
    return web.json_response({"ok": ok})
