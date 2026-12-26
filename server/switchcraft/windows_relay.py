# SPDX-License-Identifier: GPL-3.0-only
"""Paired Windows Companion registry and Web-to-Windows relay dispatcher."""

from __future__ import annotations

import asyncio
import inspect
import threading
import time
import uuid
from collections.abc import Callable
from dataclasses import dataclass, field
from typing import Any

RELAY_ACTIONS: frozenset[str] = frozenset(
    {
        "detect",
        "sign",
        "winget_install",
        "winget_validate",
        "brute_force_help",
        "launch_sandbox",
        "sap_admin",
    }
)

DEFAULT_HEARTBEAT_TTL_S = 120.0


@dataclass
class WindowsAgentRecord:
    """Live registration entry for a paired Windows Companion node."""

    agent_id: str
    hostname: str = ""
    platform: str = "windows"
    version: str = ""
    capabilities: list[str] = field(default_factory=list)
    endpoint: str = ""
    last_seen: float = field(default_factory=time.time)

    def to_dict(self) -> dict[str, Any]:
        return {
            "agent_id": self.agent_id,
            "hostname": self.hostname,
            "platform": self.platform,
            "version": self.version,
            "capabilities": list(self.capabilities),
            "last_seen": self.last_seen,
        }


class WindowsAgentRegistry:
    """Tracks online paired Windows Companion nodes and dispatches relay actions."""

    def __init__(self, *, heartbeat_ttl_s: float = DEFAULT_HEARTBEAT_TTL_S) -> None:
        self._ttl_s = max(5.0, float(heartbeat_ttl_s))
        self._lock = threading.Lock()
        self._agents: dict[str, WindowsAgentRecord] = {}
        self._pending: dict[str, list[dict[str, Any]]] = {}
        self._results: dict[str, dict[str, Any]] = {}
        self._dispatcher: Callable[[WindowsAgentRecord, str, dict[str, Any]], Any] | None = None

    def set_dispatcher(
        self,
        dispatcher: Callable[[WindowsAgentRecord, str, dict[str, Any]], Any] | None,
    ) -> None:
        """Attach an optional sync/async executor used when an online agent is selected."""
        self._dispatcher = dispatcher

    def register(
        self,
        *,
        agent_id: str,
        hostname: str = "",
        platform: str = "windows",
        version: str = "",
        capabilities: list[str] | None = None,
        endpoint: str = "",
    ) -> WindowsAgentRecord:
        clean_id = agent_id.strip()[:128]
        if not clean_id:
            raise ValueError("agent_id is required")
        record = WindowsAgentRecord(
            agent_id=clean_id,
            hostname=hostname.strip()[:128],
            platform=platform.strip()[:32] or "windows",
            version=version.strip()[:32],
            capabilities=[str(c) for c in (capabilities or []) if str(c).strip()],
            endpoint=endpoint.strip()[:256],
            last_seen=time.time(),
        )
        with self._lock:
            self._agents[clean_id] = record
        return record

    def unregister(self, agent_id: str) -> bool:
        with self._lock:
            removed = self._agents.pop(agent_id, None) is not None
            self._pending.pop(agent_id, None)
            return removed

    def list_online(self) -> list[WindowsAgentRecord]:
        cutoff = time.time() - self._ttl_s
        with self._lock:
            expired = [aid for aid, rec in self._agents.items() if rec.last_seen < cutoff]
            for aid in expired:
                self._agents.pop(aid, None)
                self._pending.pop(aid, None)
            return sorted(self._agents.values(), key=lambda r: r.last_seen, reverse=True)

    def has_online_agent(self) -> bool:
        return bool(self.list_online())

    def poll_tasks(self, agent_id: str) -> list[dict[str, Any]]:
        with self._lock:
            if agent_id in self._agents:
                self._agents[agent_id].last_seen = time.time()
            tasks = self._pending.pop(agent_id, [])
            return list(tasks)

    def submit_result(self, task_id: str, result: dict[str, Any]) -> None:
        with self._lock:
            self._results[task_id] = dict(result)

    async def dispatch(
        self,
        action: str,
        payload: dict[str, Any],
        *,
        preferred_agent_id: str | None = None,
    ) -> tuple[bool, dict[str, Any]]:
        """Dispatch ``action`` to an online Windows agent or return offline envelope."""
        online = self.list_online()
        if not online:
            return (
                False,
                {
                    "ok": False,
                    "error": "paired_windows_required",
                    "action": action,
                    "message": (
                        f"Action '{action}' requires an online paired Windows Companion node."
                    ),
                },
            )

        agent = online[0]
        if preferred_agent_id:
            match = next((rec for rec in online if rec.agent_id == preferred_agent_id), None)
            if match is None:
                return (
                    False,
                    {
                        "ok": False,
                        "error": "paired_windows_required",
                        "action": action,
                        "message": f"Requested Windows agent '{preferred_agent_id}' is offline.",
                    },
                )
            agent = match

        if self._dispatcher is not None:
            res = self._dispatcher(agent, action, payload)
            if inspect.isawaitable(res):
                res = await res
            return (
                True,
                {
                    "ok": True,
                    "agent_id": agent.agent_id,
                    "action": action,
                    "result": res,
                },
            )

        task_id = uuid.uuid4().hex[:16]
        with self._lock:
            self._pending.setdefault(agent.agent_id, []).append(
                {
                    "task_id": task_id,
                    "action": action,
                    "payload": dict(payload),
                    "created_at": time.time(),
                }
            )
        await asyncio.sleep(0)
        return (
            True,
            {
                "ok": True,
                "status": "queued",
                "task_id": task_id,
                "agent_id": agent.agent_id,
                "action": action,
            },
        )
