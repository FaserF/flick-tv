# SPDX-License-Identifier: GPL-3.0-only
"""Paired Windows Companion registry and HTTP long-poll Web-to-Windows relay dispatcher."""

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
        "winget_list",
        "winget_validate",
        "brute_force_help",
        "launch_sandbox",
        "sap_admin",
    }
)

DEFAULT_HEARTBEAT_TTL_S = 120.0
DEFAULT_RELAY_TIMEOUT_S = 25.0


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
    """Tracks online Windows Companion nodes and awaits real long-poll relay results."""

    def __init__(self, *, heartbeat_ttl_s: float = DEFAULT_HEARTBEAT_TTL_S) -> None:
        self._ttl_s = max(5.0, float(heartbeat_ttl_s))
        self._lock = threading.Lock()
        self._agents: dict[str, WindowsAgentRecord] = {}
        self._pending: dict[str, list[dict[str, Any]]] = {}
        self._results: dict[str, dict[str, Any]] = {}
        self._result_waiters: dict[str, tuple[asyncio.AbstractEventLoop, asyncio.Event]] = {}
        self._task_waiters: dict[str, list[tuple[asyncio.AbstractEventLoop, asyncio.Event]]] = {}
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
            self._task_waiters.pop(agent_id, None)
            return removed

    def list_online(self) -> list[WindowsAgentRecord]:
        cutoff = time.time() - self._ttl_s
        with self._lock:
            expired = [aid for aid, rec in self._agents.items() if rec.last_seen < cutoff]
            for aid in expired:
                self._agents.pop(aid, None)
                self._pending.pop(aid, None)
                self._task_waiters.pop(aid, None)
            return sorted(self._agents.values(), key=lambda r: r.last_seen, reverse=True)

    def has_online_agent(self) -> bool:
        return bool(self.list_online())

    def _notify_task_waiters_locked(self, agent_id: str) -> None:
        waiters = self._task_waiters.pop(agent_id, [])
        for loop, evt in waiters:
            if not loop.is_closed():
                loop.call_soon_threadsafe(evt.set)

    def poll_tasks(self, agent_id: str) -> list[dict[str, Any]]:
        """Immediately return and clear pending tasks for ``agent_id`` (also updates heartbeat)."""
        with self._lock:
            if agent_id in self._agents:
                self._agents[agent_id].last_seen = time.time()
            tasks = self._pending.pop(agent_id, [])
            return list(tasks)

    async def poll_tasks_async(self, agent_id: str, wait_s: float = 0.0) -> list[dict[str, Any]]:
        """Return pending tasks for ``agent_id``, optionally long-polling up to ``wait_s``."""
        tasks = self.poll_tasks(agent_id)
        if tasks or wait_s <= 0:
            return tasks
        loop = asyncio.get_running_loop()
        event = asyncio.Event()
        with self._lock:
            if agent_id in self._agents:
                self._agents[agent_id].last_seen = time.time()
            existing = self._pending.pop(agent_id, [])
            if existing:
                return list(existing)
            self._task_waiters.setdefault(agent_id, []).append((loop, event))
        try:
            await asyncio.wait_for(event.wait(), timeout=wait_s)
        except TimeoutError:
            return []
        finally:
            with self._lock:
                waiters = self._task_waiters.get(agent_id, [])
                self._task_waiters[agent_id] = [(lp, ev) for lp, ev in waiters if ev is not event]
                if not self._task_waiters[agent_id]:
                    self._task_waiters.pop(agent_id, None)
        return self.poll_tasks(agent_id)

    def submit_result(self, task_id: str, result: dict[str, Any]) -> bool:
        """Store ``result`` for ``task_id`` and wake any awaiting relay caller."""
        with self._lock:
            self._results[task_id] = dict(result)
            waiter = self._result_waiters.pop(task_id, None)
        if waiter is not None:
            loop, event = waiter
            if not loop.is_closed():
                loop.call_soon_threadsafe(event.set)
            return True
        return False

    async def dispatch(
        self,
        action: str,
        payload: dict[str, Any],
        *,
        preferred_agent_id: str | None = None,
        timeout_s: float = DEFAULT_RELAY_TIMEOUT_S,
    ) -> tuple[int, dict[str, Any]]:
        """Dispatch ``action`` to an online Windows agent and await its result via Event.

        Returns ``(http_status_code, response_envelope)``.
        """
        online = self.list_online()
        if not online:
            return (
                503,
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
                    503,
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
                200,
                {
                    "ok": True,
                    "agent_id": agent.agent_id,
                    "action": action,
                    "result": res,
                },
            )

        task_id = uuid.uuid4().hex[:16]
        loop = asyncio.get_running_loop()
        event = asyncio.Event()
        with self._lock:
            self._result_waiters[task_id] = (loop, event)
            self._pending.setdefault(agent.agent_id, []).append(
                {
                    "task_id": task_id,
                    "action": action,
                    "payload": dict(payload),
                    "created_at": time.time(),
                }
            )
            self._notify_task_waiters_locked(agent.agent_id)

        try:
            await asyncio.wait_for(event.wait(), timeout=max(0.05, float(timeout_s)))
        except TimeoutError:
            with self._lock:
                self._result_waiters.pop(task_id, None)
                self._results.pop(task_id, None)
            return (
                504,
                {
                    "ok": False,
                    "error": "relay_timeout",
                    "task_id": task_id,
                    "agent_id": agent.agent_id,
                    "action": action,
                    "message": f"Timed out waiting for agent '{agent.agent_id}' result.",
                },
            )

        with self._lock:
            result_data = self._results.pop(task_id, {})
        return (
            200,
            {
                "ok": True,
                "status": "completed",
                "task_id": task_id,
                "agent_id": agent.agent_id,
                "action": action,
                "result": result_data,
            },
        )
