# SPDX-License-Identifier: GPL-3.0-only
"""Paired Windows Companion registration, HTTP long-poll tasks, and relay routes."""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse

from .windows_relay import DEFAULT_RELAY_TIMEOUT_S, RELAY_ACTIONS, WindowsAgentRegistry


def register_windows_relay_routes(
    router: APIRouter,
    agents: WindowsAgentRegistry,
    auth_deps: list[Any],
    gate_fn: Any,
) -> None:
    """Attach Windows Companion registration, long-poll task/result, and relay endpoints."""

    @router.post("/windows-agent/register", dependencies=auth_deps)
    async def register_windows_agent(request: Request) -> Any:
        if (resp := gate_fn()) is not None:
            return resp
        body = await request.json()
        try:
            rec = agents.register(
                agent_id=str(body.get("agent_id") or ""),
                hostname=str(body.get("hostname") or ""),
                platform=str(body.get("platform") or "windows"),
                version=str(body.get("version") or ""),
                capabilities=list(body.get("capabilities") or []),
                endpoint=str(body.get("endpoint") or ""),
            )
            return {"ok": True, "agent": rec.to_dict()}
        except ValueError as exc:
            return JSONResponse({"error": "invalid_agent", "message": str(exc)}, status_code=400)

    @router.get("/windows-agent/status", dependencies=auth_deps)
    async def windows_agent_status() -> Any:
        online = [rec.to_dict() for rec in agents.list_online()]
        return {"ok": True, "windows_agent_online": bool(online), "agents": online}

    @router.get("/windows-agent/tasks/{agent_id}", dependencies=auth_deps)
    async def poll_windows_agent_tasks(agent_id: str, wait_s: float = 0.0) -> Any:
        if (resp := gate_fn()) is not None:
            return resp
        clamped_wait = max(0.0, min(float(wait_s), 25.0))
        tasks = await agents.poll_tasks_async(agent_id, wait_s=clamped_wait)
        return {"ok": True, "agent_id": agent_id, "tasks": tasks}

    @router.post("/windows-agent/results/{task_id}", dependencies=auth_deps)
    async def submit_windows_agent_result(task_id: str, request: Request) -> Any:
        if (resp := gate_fn()) is not None:
            return resp
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"ok": False, "error": "invalid_json"}, status_code=400)
        payload = body if isinstance(body, dict) else {"value": body}
        result_obj = payload.get("result") if "result" in payload and isinstance(payload["result"], dict) else payload
        matched = agents.submit_result(task_id, result_obj)
        return {"ok": True, "task_id": task_id, "matched": matched}

    @router.post("/windows-relay/{action}", dependencies=auth_deps)
    async def windows_relay(action: str, request: Request) -> Any:
        if (resp := gate_fn()) is not None:
            return resp
        norm_action = action.strip().lower()
        if norm_action not in RELAY_ACTIONS:
            return JSONResponse(
                {
                    "ok": False,
                    "error": "unsupported_relay_action",
                    "action": norm_action,
                    "allowed_actions": sorted(RELAY_ACTIONS),
                },
                status_code=400,
            )
        try:
            payload = await request.json()
        except ValueError:
            payload = {}
        if not isinstance(payload, dict):
            payload = {}
        raw_timeout = payload.get("timeout_s", DEFAULT_RELAY_TIMEOUT_S)
        try:
            timeout_s = max(0.05, min(float(raw_timeout), 60.0))
        except (TypeError, ValueError):
            timeout_s = DEFAULT_RELAY_TIMEOUT_S
        status_code, envelope = await agents.dispatch(
            norm_action,
            payload,
            preferred_agent_id=str(payload.get("agent_id") or "").strip() or None,
            timeout_s=timeout_s,
        )
        return JSONResponse(envelope, status_code=status_code)
