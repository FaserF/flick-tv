"""Unified Agent & Task Gateway service for OmniRoute, Paseo and Jules fleets.

Provides cached, single-hop agent status, load-based quota synthesis, and intelligent
auto-cascade dispatching across compute nodes (Oracle VM, Dell Precision, HA, Jules).
"""

from __future__ import annotations

import asyncio
import logging
import os
import time
from typing import Any

from aiohttp import ClientTimeout

from .config import OMNIROUTE_ADMIN_KEY, OMNIROUTE_URL
from .upstream import record_upstream_call, upstream

log = logging.getLogger("hub.agents_unified")

_CACHE_TTL = 3.0
_cache_lock = asyncio.Lock()
_cached_data: dict[str, Any] = {}
_cached_time: float = 0.0

# Node priority weights & constraints based on fleet topology
# Note: Google Jules is scheduled for deprecation/sunset on November 11, 2026.
JULES_SUNSET_ENABLED = os.getenv("JULES_SUNSET_ENABLED", "true").lower() == "true"

NODE_CAPACITIES = {
    "oracle": {"max_tasks": 3, "power_cost": "free", "ram_gb": 24, "priority": 1 if JULES_SUNSET_ENABLED else 2},
    "dell": {"max_tasks": 10, "power_cost": "medium", "ram_gb": 32, "priority": 1 if JULES_SUNSET_ENABLED else 2},
    "gaming": {"max_tasks": 4, "power_cost": "high", "ram_gb": 16, "priority": 2},
    "lenovo": {"max_tasks": 2, "power_cost": "low", "ram_gb": 8, "priority": 2},
    "ha": {"max_tasks": 2, "power_cost": "low", "ram_gb": 4, "priority": 3},
    "jules": {
        "max_tasks": 0 if JULES_SUNSET_ENABLED else 12,
        "power_cost": "free",
        "ram_gb": 64,
        "priority": 99 if JULES_SUNSET_ENABLED else 1,
    },
}


async def get_omniroute_cloud_agents() -> list[dict[str, Any]]:
    """Fetch health and active tasks of registered cloud agents directly from OmniRoute."""
    if not upstream.http:
        return []
    base = OMNIROUTE_URL.rsplit("/v1", 1)[0]
    headers = (
        {"Authorization": f"Bearer {OMNIROUTE_ADMIN_KEY}", "User-Agent": "Mozilla/5.0"} if OMNIROUTE_ADMIN_KEY else {}
    )
    t0 = time.perf_counter()
    try:
        async with upstream.http.get(
            f"{base}/api/v1/agents/health",
            headers=headers,
            timeout=ClientTimeout(total=8),
        ) as r:
            dur = (time.perf_counter() - t0) * 1000
            record_upstream_call("omniroute", "/api/v1/agents/health", r.status, dur)
            if r.status >= 400:
                return []
            res = await r.json(content_type=None)
            return res.get("providers", []) if isinstance(res, dict) else []
    except Exception as exc:
        record_upstream_call("omniroute", "/api/v1/agents/health", 502, (time.perf_counter() - t0) * 1000, str(exc))
        log.debug("OmniRoute /api/v1/agents/health unreachable: %s", exc)
        return []


async def get_omniroute_cloud_tasks(limit: int = 25) -> list[dict[str, Any]]:
    """Fetch recent async cloud agent tasks from OmniRoute."""
    if not upstream.http:
        return []
    base = OMNIROUTE_URL.rsplit("/v1", 1)[0]
    headers = (
        {"Authorization": f"Bearer {OMNIROUTE_ADMIN_KEY}", "User-Agent": "Mozilla/5.0"} if OMNIROUTE_ADMIN_KEY else {}
    )
    t0 = time.perf_counter()
    try:
        async with upstream.http.get(
            f"{base}/api/v1/agents/tasks?limit={limit}",
            headers=headers,
            timeout=ClientTimeout(total=8),
        ) as r:
            dur = (time.perf_counter() - t0) * 1000
            record_upstream_call("omniroute", "/api/v1/agents/tasks", r.status, dur)
            if r.status >= 400:
                return []
            res = await r.json(content_type=None)
            return res.get("data", []) if isinstance(res, dict) else []
    except Exception as exc:
        record_upstream_call("omniroute", "/api/v1/agents/tasks", 502, (time.perf_counter() - t0) * 1000, str(exc))
        log.debug("OmniRoute /api/v1/agents/tasks unreachable: %s", exc)
        return []


def calculate_load_quota(running_count: int, max_tasks: int) -> dict[str, Any]:
    """Calculate synthetic quota representation based on live node utilization."""
    if running_count >= max_tasks:
        available_percent = 0
    else:
        available_percent = max(0, int(((max_tasks - running_count) / max_tasks) * 100))
    return {
        "tokens_free": available_percent,
        "token_limit": 100,
        "utilization_pct": 100 - available_percent,
        "is_available": available_percent > 0,
        "running_tasks": running_count,
        "max_capacity": max_tasks,
    }


async def get_unified_agents_snapshot(include_archived: bool = False) -> dict[str, Any]:
    """Return an aggregated, cached snapshot of all agents with real-time upstream quotas."""
    global _cached_data, _cached_time
    now = time.time()
    if _cached_data and (now - _cached_time) < _CACHE_TTL:
        return _cached_data

    async with _cache_lock:
        if _cached_data and (time.time() - _cached_time) < _CACHE_TTL:
            return _cached_data

        paseo_task = upstream.paseo("list_agents", {"limit": 30, "includeArchived": include_archived})
        jules_task = get_omniroute_cloud_agents()
        cloud_tasks = get_omniroute_cloud_tasks(limit=15)

        paseo_res, jules_res, tasks_res = await asyncio.gather(
            paseo_task, jules_task, cloud_tasks, return_exceptions=True
        )

        agents: list[dict[str, Any]] = []
        running_by_node: dict[str, int] = {"oracle": 0, "dell": 0, "gaming": 0, "lenovo": 0, "ha": 0}

        if isinstance(paseo_res, dict):
            raw_p = paseo_res.get("agents", [])
            if isinstance(raw_p, list):
                for a in raw_p:
                    item = dict(a)
                    item["agentType"] = "Paseo"
                    status = item.get("status")
                    target = str(item.get("target") or "oracle").lower()
                    if target in ("gaming-pc", "desktop-node"):
                        target = "gaming"
                    elif target in ("notebook-worker", "lenovo-laptop", "notebook", "latitude", "laptop-worker"):
                        target = "lenovo"
                    elif target == "build-worker":
                        target = "dell"
                    if target in running_by_node and status == "running":
                        running_by_node[target] += 1
                    agents.append(item)

        jules_health: dict[str, Any] = {}
        if isinstance(jules_res, list):
            for p in jules_res:
                pid = p.get("id")
                if pid == "jules":
                    jules_health = p
                agents.append(
                    {
                        "id": f"cloud_{pid}",
                        "title": f"Cloud Agent: {p.get('name', pid)}",
                        "status": "connected" if p.get("connected") else "disconnected",
                        "provider": pid,
                        "role": "cloud-agent",
                        "agentType": "CloudAgent",
                        "latencyMs": p.get("latencyMs", 0),
                        "error": p.get("error"),
                    }
                )

        quotas = {
            node: calculate_load_quota(running_by_node[node], NODE_CAPACITIES[node]["max_tasks"])
            for node in ("oracle", "dell", "gaming", "lenovo", "ha")
        }

        # Derive Jules quota from real upstream health, active cloud tasks and API probe latency
        jules_connected = bool(jules_health.get("connected", False))
        jules_latency = int(jules_health.get("latencyMs", 0))

        active_jules_tasks = 0
        if isinstance(tasks_res, list):
            for t in tasks_res:
                if t.get("provider_id") == "jules" and t.get("status") in ("running", "planning", "awaiting_approval"):
                    active_jules_tasks += 1

        jules_max_capacity = NODE_CAPACITIES["jules"]["max_tasks"]
        if not jules_connected:
            jules_free_pct = 0
            jules_available = False
        elif active_jules_tasks >= jules_max_capacity:
            jules_free_pct = 0
            jules_available = False
        else:
            jules_free_pct = max(0, int(((jules_max_capacity - active_jules_tasks) / jules_max_capacity) * 100))
            jules_available = True

        quotas["jules"] = {
            "tokens_free": jules_free_pct,
            "token_limit": 100,
            "utilization_pct": 100 - jules_free_pct,
            "is_available": jules_available,
            "running_tasks": active_jules_tasks,
            "max_capacity": jules_max_capacity,
            "connected": jules_connected,
            "latencyMs": jules_latency,
            "error": jules_health.get("error"),
        }

        snapshot = {
            "agents": agents,
            "cloud_providers": jules_res if isinstance(jules_res, list) else [],
            "cloud_tasks": tasks_res if isinstance(tasks_res, list) else [],
            "quotas": quotas,
            "timestamp": time.time(),
        }
        _cached_data = snapshot
        _cached_time = time.time()
        return snapshot


async def select_optimal_agent_target(
    prompt: str,
    task_size: str = "auto",
    repo: str = "Jarvis",
) -> tuple[str, str]:
    """Smart cascade decision: picks the optimal node based on prompt, load & electricity costs.

    Returns: (target_node: "oracle" | "dell" | "gaming" | "lenovo" | "ha" | "jules", role: "code" | "plan")
    """
    snap = await get_unified_agents_snapshot()
    quotas = snap.get("quotas", {})

    prompt_lower = prompt.lower()
    is_ha_task = any(
        k in prompt_lower for k in ("home assistant", "ha-config", "automation.yaml", "blueprint", "esphome")
    )
    if is_ha_task:
        return "ha", "code"

    if any(k in prompt_lower for k in ("rtx", "3060", "vram", "cuda", "win32", "winui", "gaming-pc", "desktop-node")):
        return "gaming", "code"

    if any(
        k in prompt_lower for k in ("lenovo", "thinkpad", "latitude", "laptop-worker", "notebook-worker", "notebook")
    ):
        return "lenovo", "code"

    is_large = (
        task_size == "large"
        or any(k in prompt_lower for k in ("docker build", "dind", "test suite", "multi-arch", "e2e", "refactor all"))
        or len(prompt) > 800
    )

    if is_large:
        # Large workloads must always be dispatched to Dell Precision (DinD + 32GB RAM)
        return "dell", "code"

    is_cloud_fit = (
        not JULES_SUNSET_ENABLED
        and task_size != "small"
        and any(k in prompt_lower for k in ("pull request", "github issue", "pr review", "jules"))
    )
    if is_cloud_fit and quotas.get("jules", {}).get("is_available"):
        return "jules", "code"

    # Default cascade: Prefer Oracle VM (24/7 free cloud compute) if load allows
    oracle_quota = quotas.get("oracle", {})
    if oracle_quota.get("is_available") and oracle_quota.get("tokens_free", 0) >= 33:
        return "oracle", "code"

    # Fallback to Dell Precision Worker if Oracle is loaded
    return "dell", "code"
