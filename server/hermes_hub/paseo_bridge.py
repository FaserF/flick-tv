"""Paseo multi-node WebSocket event forwarder for Hermes Agent Hub.

Maintains resilient WebSocket event streams to Paseo nodes configured via
server-config.yaml (``fleet.nodes``) or ``PASEO_WS_URL`` / ``PASEO_URL``.

High-signal events (completion, errors, permission requests) are forwarded
directly to the Paseo webhook pipeline and configured notification topics.
"""

import asyncio
import json
import logging
import os
from typing import Any

import aiohttp
from aiohttp import WSMsgType, web

from server.bootstrap_config import get_configured_fleet_nodes

from .config import PASEO_KEY, PASEO_URL
from .webhooks import process_paseo_event

log = logging.getLogger("hub.paseo_bridge")


def _load_paseo_nodes() -> list[dict[str, str]]:
    configured = [
        {"name": str(n.get("id") or n.get("name")), "url": str(n.get("ws_url") or "")}
        for n in get_configured_fleet_nodes()
        if isinstance(n, dict) and n.get("ws_url")
    ]
    if configured:
        return configured
    nodes = [
        {
            "name": "primary-paseo",
            "url": os.getenv("PASEO_WS_URL")
            or os.getenv("PRIMARY_PASEO_WS_URL")
            or (PASEO_URL.replace("http://", "ws://").replace("https://", "wss://") + "/ws"),
        }
    ]
    for env_name, node_name in (
        ("HA_PASEO_WS_URL", "ha-paseo"),
        ("BUILD_PASEO_WS_URL", "build-worker"),
        ("GPU_PASEO_WS_URL", "gpu-worker"),
        ("NOTEBOOK_PASEO_WS_URL", "notebook-worker"),
    ):
        url = os.getenv(env_name, "").strip()
        if url:
            nodes.append({"name": node_name, "url": url})
    return nodes


PASEO_NODES = _load_paseo_nodes()

SUBSCRIPTION_EVENTS = [
    "agent_attention_required",
    "agent_permission_request",
    "agent_permission_resolved",
    "terminal_attention_required",
    "hub.execution.agent.update",
]


class PaseoBridge:
    def __init__(self) -> None:
        self._running = False
        self._tasks: list[asyncio.Task] = []
        self._session: aiohttp.ClientSession | None = None
        self._ws_connections: dict[str, aiohttp.ClientWebSocketResponse] = {}

    async def start(self) -> None:
        """Start listener tasks for all configured Paseo nodes."""
        if self._running:
            return
        self._running = True
        self._session = aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=None, connect=5))
        for node in PASEO_NODES:
            task = asyncio.create_task(
                self._node_loop(node["name"], node["url"]),
                name=f"paseo-bridge-{node['name']}",
            )
            self._tasks.append(task)
        log.info("PaseoBridge started for nodes: %s", [n["name"] for n in PASEO_NODES])

    async def stop(self) -> None:
        """Stop all listener tasks, close WebSockets with code 1001, and close the client session."""
        self._running = False
        for node_name, ws in list(self._ws_connections.items()):
            try:
                if not ws.closed:
                    await ws.close(code=aiohttp.WSCloseCode.GOING_AWAY, message=b"Server restarting")
            except Exception as exc:
                log.debug("[%s] Error closing Paseo bridge WS: %s", node_name, exc)
        self._ws_connections.clear()
        for task in self._tasks:
            task.cancel()
        if self._tasks:
            await asyncio.gather(*self._tasks, return_exceptions=True)
        self._tasks.clear()
        if self._session and not self._session.closed:
            await self._session.close()
        self._session = None
        log.info("PaseoBridge stopped")

    async def _node_loop(self, node_name: str, ws_url: str) -> None:
        """Connect and maintain a persistent WebSocket stream to a Paseo node."""
        backoff = 5
        while self._running:
            try:
                assert self._session is not None
                log.debug("[%s] Connecting to %s...", node_name, ws_url)
                async with self._session.ws_connect(
                    ws_url,
                    timeout=aiohttp.ClientWSTimeout(ws_receive=60, ws_close=5),
                    heartbeat=20,
                ) as ws:
                    self._ws_connections[node_name] = ws
                    log.info("[%s] Connected to Paseo stream at %s", node_name, ws_url)
                    backoff = 5

                    # 1. Send Hello handshake
                    hello_payload = {
                        "type": "hello",
                        "clientId": f"hermes-agent-hub-{node_name}",
                        "clientType": "hub",
                        "protocolVersion": 1,
                        "auth": {"kind": "password", "password": PASEO_KEY},
                    }
                    await ws.send_json(hello_payload)

                    # 2. Wait for initial session greeting
                    initial_msg = await ws.receive_json(timeout=5)
                    log.debug("[%s] Handshake accepted: %s", node_name, initial_msg.get("type"))

                    # 3. Subscribe to high-signal attention and execution events
                    sub_payload = {
                        "type": "session",
                        "message": {
                            "type": "session.events.set_subscription.request",
                            "requestId": f"sub-{node_name}",
                            "events": SUBSCRIPTION_EVENTS,
                            "notifications": True,
                        },
                    }
                    await ws.send_json(sub_payload)

                    # 4. Ingest and dispatch events
                    try:
                        async for msg in ws:
                            if not self._running:
                                break
                            if msg.type == WSMsgType.TEXT:
                                try:
                                    data = json.loads(msg.data)
                                    self._dispatch_message(node_name, data)
                                except json.JSONDecodeError:
                                    log.warning("[%s] Non-JSON message: %r", node_name, msg.data[:120])
                            elif msg.type in (WSMsgType.CLOSED, WSMsgType.ERROR):
                                log.info("[%s] WebSocket closed: %s", node_name, ws.exception())
                                break
                    finally:
                        if self._ws_connections.get(node_name) is ws:
                            self._ws_connections.pop(node_name, None)

            except (TimeoutError, aiohttp.ClientError, ConnectionRefusedError, OSError) as exc:
                if not self._running:
                    break
                log.debug(
                    "[%s] Paseo node unavailable (%s). Retrying in %ds...",
                    node_name,
                    exc,
                    backoff,
                )
            except Exception as exc:
                if not self._running:
                    break
                log.error("[%s] Unexpected bridge error: %s", node_name, exc, exc_info=True)

            if self._running:
                await asyncio.sleep(backoff)
                backoff = min(backoff * 1.5, 60)

    def _dispatch_message(self, node_name: str, data: dict[str, Any]) -> None:
        """Inspect inbound Paseo session message and route attention events."""
        msg = data.get("message") if data.get("type") == "session" else data
        if not isinstance(msg, dict):
            return

        msg_type = msg.get("type", "")
        payload = msg.get("payload") or {}

        # 1. Agent Attention Required (finished, error, permission)
        if msg_type in ("agent_attention_required", "agent_stream"):
            notif = payload.get("notification") or {}
            notif_data = notif.get("data") or {}
            reason = payload.get("reason") or notif_data.get("reason") or ""
            agent_id = payload.get("agentId") or notif_data.get("agentId") or ""

            if reason == "finished":
                event_type = "agent.completed"
            elif reason == "error":
                event_type = "agent.failed"
            elif reason == "permission":
                event_type = "permission.requested"
            else:
                event_type = f"agent.{reason}" if reason else "agent.attention"

            agent_name = payload.get("agentName") or agent_id or "agent"
            prompt_text = payload.get("prompt") or reason or ""
            try:
                from .omni_hud import push_omni_event

                push_omni_event(
                    source=f"PASEO-{node_name.upper().replace('-WORKER', '')}",
                    target="CONDUCTOR",
                    message=f"{agent_name}: {event_type} - {prompt_text[:90]}",
                    level="ERROR"
                    if event_type == "agent.failed"
                    else ("WARN" if event_type == "permission.requested" else "INFO"),
                    protocol="WS-BRIDGE",
                )
            except Exception as exc:
                log.debug("Failed pushing omni event: %s", exc)

            process_paseo_event(
                {
                    "node": node_name,
                    "event": event_type,
                    "agent_id": str(agent_id),
                    "agent_name": notif.get("title") or "Paseo Agent",
                    "prompt": notif.get("body") or "",
                    "error": notif.get("body") if event_type == "agent.failed" else "",
                    "payload": payload,
                }
            )

        # 2. Direct Permission Request
        elif msg_type == "agent_permission_request":
            perm = payload.get("permission") or payload
            aid = str(payload.get("agentId") or "")
            req_id = str(perm.get("requestId") or perm.get("id") or aid)
            tool_name = str(perm.get("name") or perm.get("tool") or "")
            cmd_str = json.dumps(perm.get("input") or perm.get("args") or {}, ensure_ascii=False)
            try:
                from .voice_oversight import register_pending_approval

                register_pending_approval(
                    source="paseo",
                    summary=f"[{node_name}] {tool_name}: {cmd_str[:140]}",
                    agent_id=aid,
                    request_id=req_id,
                    instance=node_name,
                    risk_level="high",
                    approval_id=f"paseo:{node_name}:{aid}:{req_id}",
                )
            except Exception as exc:
                log.debug("Failed registering Paseo approval in voice_oversight: %s", exc)
            process_paseo_event(
                {
                    "node": node_name,
                    "event": "permission.requested",
                    "agent_id": aid,
                    "tool": tool_name,
                    "command": cmd_str,
                    "payload": payload,
                }
            )

        # 3. Terminal Attention Required
        elif msg_type == "terminal_attention_required":
            notif = payload.get("notification") or {}
            process_paseo_event(
                {
                    "node": node_name,
                    "event": "terminal.attention",
                    "agent_name": notif.get("title") or "Terminal Alert",
                    "prompt": notif.get("body") or "",
                    "payload": payload,
                }
            )


paseo_bridge = PaseoBridge()


async def start_paseo_bridge(app: web.Application) -> None:
    """Startup hook to attach the Paseo event bridge to the aiohttp application."""
    await paseo_bridge.start()


async def stop_paseo_bridge(app: web.Application) -> None:
    """Cleanup hook to cancel bridge connections cleanly."""
    await paseo_bridge.stop()
