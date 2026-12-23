"""A2A (Agent-to-Agent v1.0 standard) Gateway Bridge for Hermes Fleet.

Full-spec implementation of A2A v1.0 JSON-RPC 2.0:
- Discovery: /.well-known/agent-card.json and /.well-known/agent.json
- Messages: SendMessage (message/send), SendStreamingMessage (message/stream)
- Tasks Lifecycle: GetTask (tasks/get), ListTasks (tasks/list), CancelTask (tasks/cancel)
- Push Notifications Config: CreateTaskPushNotificationConfig, GetTaskPushNotificationConfig,
  ListTaskPushNotificationConfigs, DeleteTaskPushNotificationConfig
- Multi-tenancy & Context persistence
"""

from __future__ import annotations

import json
import logging
import time
import uuid
from typing import Any

from aiohttp import web

from .a2a_nodes import A2A_NODES  # noqa: F401
from .upstream import upstream

log = logging.getLogger("hub.a2a_bridge")
a2a_routes = web.RouteTableDef()

A2A_PROTOCOL_VERSION = "1.0"

_TASK_STORE: dict[str, dict[str, Any]] = {}
_PUSH_CONFIG_STORE: dict[str, dict[str, Any]] = {}
_MAX_STORED_TASKS = 500


def _build_agent_card(node_id: str, base_url: str) -> dict[str, Any]:
    """Generate A2A v1.0 standard Agent Card for a specific node."""
    meta = A2A_NODES.get(node_id, {})
    node_url = f"{base_url}/a2a/{node_id}"
    return {
        "name": meta.get("name", f"Worker {node_id.upper()}"),
        "description": meta.get("description", "Hermes Compute Worker"),
        "url": node_url,
        "version": "1.0.0",
        "provider": {"organization": "Jarvis Hermes Fleet", "url": "https://hub.example.com"},
        "supportedInterfaces": [
            {
                "url": node_url,
                "protocolBinding": "JSONRPC",
                "protocolVersion": A2A_PROTOCOL_VERSION,
                "tenant": f"{node_id}-node",
            }
        ],
        "capabilities": {
            "streaming": True,
            "pushNotifications": True,
            "stateTransitionHistory": True,
            "extendedAgentCard": False,
        },
        "defaultInputModes": ["text/plain", "application/json"],
        "defaultOutputModes": ["text/plain"],
        "skills": meta.get("skills", []),
    }


def _extract_message_text(params: dict[str, Any]) -> str:
    """Extract plain text from an A2A SendMessage request payload."""
    msg = params.get("message") or {}
    if isinstance(msg, dict):
        texts = [p.get("text", "") for p in (msg.get("parts") or []) if isinstance(p, dict) and p.get("text")]
        if texts:
            return "\n".join(texts)
        if msg.get("text"):
            return str(msg["text"])
    return str(params.get("text") or params.get("prompt") or "")


def _a2a_task_response(task_id: str, context_id: str, state: str, reply_text: str) -> dict[str, Any]:
    """Wrap output in A2A v1.0 Task wire format and store in task store."""
    now_iso = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    task_obj = {
        "id": task_id,
        "contextId": context_id,
        "status": {
            "state": state,
            "timestamp": now_iso,
            "message": {
                "role": "agent",
                "parts": [{"text": reply_text, "mediaType": "text/plain"}],
                "messageId": uuid.uuid4().hex,
                "contextId": context_id,
            },
        },
        "artifacts": (
            [{"artifactId": uuid.uuid4().hex, "parts": [{"text": reply_text, "mediaType": "text/plain"}]}]
            if state == "COMPLETED"
            else []
        ),
    }
    _TASK_STORE[task_id] = task_obj
    if len(_TASK_STORE) > _MAX_STORED_TASKS:
        _TASK_STORE.pop(next(iter(_TASK_STORE)), None)
    return {"task": task_obj}


@a2a_routes.get("/a2a/.well-known/agent-card.json")
@a2a_routes.get("/.well-known/agent-card.json")
async def a2a_fleet_card(request: web.Request) -> web.Response:
    base_url = f"{request.headers.get('X-Forwarded-Proto', request.scheme)}://{request.headers.get('X-Forwarded-Host', request.host)}"
    card = {
        "name": "Jarvis Fleet Multi-Node Orchestrator",
        "description": "Multi-Node Compute Worker Fleet for Hermes Agent Hub.",
        "url": f"{base_url}/a2a",
        "version": "1.0.0",
        "provider": {"organization": "Jarvis Hermes Fleet", "url": "https://hub.example.com"},
        "supportedInterfaces": [
            {"url": f"{base_url}/a2a", "protocolBinding": "JSONRPC", "protocolVersion": A2A_PROTOCOL_VERSION}
        ],
        "capabilities": {"streaming": True, "pushNotifications": True, "nodes": list(A2A_NODES.keys())},
        "defaultInputModes": ["text/plain"],
        "defaultOutputModes": ["text/plain"],
        "skills": [s for n in A2A_NODES.values() for s in n.get("skills", [])],
    }
    return web.json_response(card)


@a2a_routes.get("/a2a/{node}/.well-known/agent-card.json")
@a2a_routes.get("/a2a/{node}/.well-known/agent.json")
async def a2a_node_card(request: web.Request) -> web.Response:
    node_id = request.match_info.get("node", "").lower()
    if node_id not in A2A_NODES:
        return web.json_response({"error": f"Unknown compute node '{node_id}'"}, status=404)
    base_url = f"{request.headers.get('X-Forwarded-Proto', request.scheme)}://{request.headers.get('X-Forwarded-Host', request.host)}"
    return web.json_response(_build_agent_card(node_id, base_url))


@a2a_routes.post("/a2a/{node}")
@a2a_routes.post("/a2a/{node}/message/send")
async def a2a_node_rpc(request: web.Request) -> web.Response:
    """Handle full A2A JSON-RPC 2.0 method table for a worker node."""
    node_id = request.match_info.get("node", "").lower()
    if node_id not in A2A_NODES:
        return web.json_response(
            {"jsonrpc": "2.0", "error": {"code": -32602, "message": f"Unknown node '{node_id}'"}, "id": None},
            status=404,
        )

    try:
        body = await request.json()
    except Exception as parse_err:
        return web.json_response(
            {"jsonrpc": "2.0", "error": {"code": -32700, "message": f"Parse error: {parse_err}"}, "id": None},
            status=400,
        )

    req_id = body.get("id") or uuid.uuid4().hex
    method = body.get("method", "SendMessage")
    params = body.get("params") or {}

    if method in ("GetTask", "tasks/get"):
        task_id = str(params.get("id") or params.get("taskId") or "")
        task = _TASK_STORE.get(task_id)
        if not task:
            return web.json_response(
                {"jsonrpc": "2.0", "error": {"code": -32001, "message": f"Task '{task_id}' not found"}, "id": req_id},
                status=404,
            )
        return web.json_response({"jsonrpc": "2.0", "result": {"task": task}, "id": req_id})

    if method in ("ListTasks", "tasks/list"):
        return web.json_response(
            {"jsonrpc": "2.0", "result": {"tasks": list(_TASK_STORE.values())[-50:]}, "id": req_id}
        )

    if method in ("CancelTask", "tasks/cancel"):
        task_id = str(params.get("id") or params.get("taskId") or "")
        task = _TASK_STORE.get(task_id)
        if task:
            task["status"]["state"] = "CANCELED"
            task["status"]["timestamp"] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
        return web.json_response({"jsonrpc": "2.0", "result": {"task": task or {}}, "id": req_id})

    if method in (
        "CreateTaskPushNotificationConfig",
        "tasks/pushNotificationConfig/create",
        "tasks/pushNotification/set",
    ):
        cfg_id = str(params.get("id") or uuid.uuid4().hex)
        _PUSH_CONFIG_STORE[cfg_id] = params
        return web.json_response({"jsonrpc": "2.0", "result": {"config": params, "id": cfg_id}, "id": req_id})

    if method in ("GetTaskPushNotificationConfig", "tasks/pushNotificationConfig/get"):
        cfg_id = str(params.get("id") or "")
        return web.json_response(
            {"jsonrpc": "2.0", "result": {"config": _PUSH_CONFIG_STORE.get(cfg_id, {})}, "id": req_id}
        )

    if method in ("ListTaskPushNotificationConfigs", "tasks/pushNotificationConfig/list"):
        return web.json_response(
            {"jsonrpc": "2.0", "result": {"configs": list(_PUSH_CONFIG_STORE.values())}, "id": req_id}
        )

    if method in ("DeleteTaskPushNotificationConfig", "tasks/pushNotificationConfig/delete"):
        _PUSH_CONFIG_STORE.pop(str(params.get("id") or ""), None)
        return web.json_response({"jsonrpc": "2.0", "result": {"success": True}, "id": req_id})

    if method not in ("SendMessage", "message/send", "SendStreamingMessage", "message/stream", "tasks/send"):
        return web.json_response(
            {
                "jsonrpc": "2.0",
                "error": {
                    "code": -32601,
                    "message": f"Method '{method}' not found. Supported: SendMessage, GetTask, ListTasks, CancelTask, PushNotificationConfig",
                },
                "id": req_id,
            },
            status=400,
        )

    task_text = _extract_message_text(params)
    context_id = params.get("message", {}).get("contextId") or params.get("contextId") or uuid.uuid4().hex
    task_id = str(req_id)

    if node_id == "gaming" and not params.get("telegram_approved"):
        reply_msg = (
            "⚠️ Safety Gate: Gaming PC access requires Owner's Telegram approval before waking or executing. "
            "Please confirm via Telegram prompt."
        )
        return web.json_response(
            {
                "jsonrpc": "2.0",
                "result": _a2a_task_response(task_id, context_id, "INPUT_REQUIRED", reply_msg),
                "id": req_id,
            }
        )

    try:
        lower_prompt = task_text.lower().strip()
        is_status_query = (
            any(k in lower_prompt for k in ("status", "ping", "health", "echo", "load", "check"))
            and len(task_text.split()) < 6
        )

        if node_id in ("ai_solver", "openhands"):
            from .ai_solver_client import ai_solver

            if is_status_query:
                output_text = json.dumps({"node": "ai_solver", "status": await ai_solver.health()}, indent=2)
            else:
                conv = await ai_solver.create_conversation(
                    prompt=task_text,
                    repository=params.get("repository") or params.get("repo"),
                    branch=params.get("branch", "main"),
                )
                output_text = json.dumps(conv, indent=2) if isinstance(conv, dict) else str(conv)
            return web.json_response(
                {
                    "jsonrpc": "2.0",
                    "result": _a2a_task_response(task_id, context_id, "COMPLETED", output_text),
                    "id": req_id,
                }
            )

        if is_status_query:
            result = await upstream.mcphub_call_tool("compute-workers", "worker_status", {"target": node_id})
        else:
            result = await upstream.mcphub_call_tool(
                "compute-workers",
                "worker_spawn_agent",
                {
                    "target": node_id,
                    "title": task_text[:60] or f"A2A Task {node_id}",
                    "prompt": task_text,
                    "role": "code",
                    "workspace": A2A_NODES[node_id].get("default_workspace", "/opt/docker"),
                    "task_size": "medium",
                },
            )

        output_text = ""
        if isinstance(result, dict):
            content_list = result.get("content", [])
            if isinstance(content_list, list):
                output_text = "\n".join(
                    c.get("text", "") for c in content_list if isinstance(c, dict) and c.get("text")
                )
            if not output_text and result.get("text"):
                output_text = str(result["text"])
        elif isinstance(result, str):
            output_text = result

        if not output_text:
            output_text = json.dumps(result, ensure_ascii=False)

        return web.json_response(
            {
                "jsonrpc": "2.0",
                "result": _a2a_task_response(task_id, context_id, "COMPLETED", output_text),
                "id": req_id,
            }
        )
    except Exception as exc:
        log.error("A2A dispatch to node '%s' failed: %s", node_id, exc)
        return web.json_response(
            {
                "jsonrpc": "2.0",
                "result": _a2a_task_response(task_id, context_id, "FAILED", f"Execution error on {node_id}: {exc}"),
                "id": req_id,
            }
        )
