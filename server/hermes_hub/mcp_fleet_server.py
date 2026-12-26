"""Streamable-HTTP JSON-RPC 2.0 MCP server (2025-03-26) mounted at /api/mcp.

Auth: Bearer token checked via `hmac.compare_digest` against `MCP_TOKEN_SMARTHOME_LAUNCHER`.
When that env var is unset in dev, allows direct loopback-only requests (rejecting any
proxied request containing `X-Forwarded-For` or `CF-Connecting-IP`).
"""

from __future__ import annotations

import hmac
import json
import logging
import os
from typing import Any

from aiohttp import web

from .mcp_fleet_tools import TOOL_SPECS, call_fleet_tool

log = logging.getLogger("hub.mcp_fleet_server")
mcp_fleet_routes = web.RouteTableDef()

MCP_PROTOCOL_VERSION = "2025-03-26"
SERVER_INFO = {"name": "smarthome-launcher-fleet", "version": "2.0.0"}


def _is_direct_loopback(request: web.Request) -> bool:
    if request.headers.get("X-Forwarded-For") or request.headers.get("CF-Connecting-IP"):
        return False
    remote = (request.remote or "").strip()
    return remote in ("127.0.0.1", "::1", "localhost")


def is_mcp_authorized(request: web.Request) -> bool:
    """Validate Bearer token with hmac.compare_digest (loopback-only fallback when unset)."""
    expected = os.getenv("MCP_TOKEN_SMARTHOME_LAUNCHER", "").strip()
    if not expected:
        return _is_direct_loopback(request)
    auth_hdr = request.headers.get("Authorization", "")
    if not auth_hdr.startswith("Bearer "):
        return False
    provided = auth_hdr[7:].strip()
    if not provided:
        return False
    return hmac.compare_digest(provided.encode("utf-8"), expected.encode("utf-8"))


def _rpc_error(req_id: Any, code: int, message: str) -> dict[str, Any]:
    return {"jsonrpc": "2.0", "id": req_id, "error": {"code": code, "message": message}}


async def _handle_rpc_message(msg: dict[str, Any]) -> dict[str, Any] | None:
    req_id = msg.get("id")
    method = str(msg.get("method") or "")
    params = msg.get("params") if isinstance(msg.get("params"), dict) else {}

    if method == "notifications/initialized":
        return None
    if method == "ping":
        return {"jsonrpc": "2.0", "id": req_id, "result": {}}
    if method == "initialize":
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "protocolVersion": MCP_PROTOCOL_VERSION,
                "capabilities": {"tools": {"listChanged": False}},
                "serverInfo": SERVER_INFO,
            },
        }
    if method == "tools/list":
        return {"jsonrpc": "2.0", "id": req_id, "result": {"tools": TOOL_SPECS}}
    if method == "tools/call":
        tname = str(params.get("name") or "")
        targs = params.get("arguments") if isinstance(params.get("arguments"), dict) else {}
        try:
            result = await call_fleet_tool(tname, targs)
        except KeyError as exc:
            return _rpc_error(req_id, -32601, str(exc))
        except (RuntimeError, ValueError, TypeError, OSError, TimeoutError) as exc:
            log.warning("MCP tool %s error: %s", tname, exc)
            return {
                "jsonrpc": "2.0",
                "id": req_id,
                "result": {
                    "content": [{"type": "text", "text": json.dumps({"ok": False, "error": str(exc)}, ensure_ascii=False)}],
                    "isError": True,
                },
            }
        return {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {
                "content": [{"type": "text", "text": json.dumps(result, ensure_ascii=False)}],
                "isError": not bool(result.get("ok", True)) and bool(result.get("blocked")),
            },
        }
    return _rpc_error(req_id, -32601, f"Method not found: {method}")


@mcp_fleet_routes.get("/api/mcp")
async def api_mcp_info(request: web.Request) -> web.Response:
    if not is_mcp_authorized(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    return web.json_response(
        {
            "ok": True,
            "protocolVersion": MCP_PROTOCOL_VERSION,
            "serverInfo": SERVER_INFO,
            "tools": [t["name"] for t in TOOL_SPECS],
        }
    )


@mcp_fleet_routes.post("/api/mcp")
async def api_mcp_post(request: web.Request) -> web.Response:
    if not is_mcp_authorized(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        payload = await request.json()
    except (ValueError, TypeError):
        return web.json_response(_rpc_error(None, -32700, "Parse error"), status=400)

    if isinstance(payload, list):
        replies = []
        for entry in payload:
            if isinstance(entry, dict):
                reply = await _handle_rpc_message(entry)
                if reply is not None:
                    replies.append(reply)
        return web.json_response(replies) if replies else web.Response(status=202)

    if not isinstance(payload, dict):
        return web.json_response(_rpc_error(None, -32600, "Invalid Request"), status=400)

    reply = await _handle_rpc_message(payload)
    if reply is None:
        return web.Response(status=202)
    return web.json_response(reply)


@mcp_fleet_routes.delete("/api/mcp")
async def api_mcp_delete(request: web.Request) -> web.Response:
    if not is_mcp_authorized(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    return web.Response(status=204)
