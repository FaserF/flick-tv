# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for server.media_hub.http_resilience caching and ban protection."""

from __future__ import annotations

import asyncio
import json

import httpx

from server.config import get_app_identity
from server.media_hub.http_resilience import (
    HostCircuitGuard,
    SqliteJsonCache,
    default_user_agent,
    fetch_json_resilient,
)


def test_default_user_agent_uses_central_identity() -> None:
    ident = get_app_identity()
    ua = default_user_agent()
    assert ident.slug in ua
    assert ident.repo_slug in ua


def test_fetch_json_resilient_uses_etag_304_and_serves_cached() -> None:
    calls: list[dict[str, str]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        calls.append(dict(request.headers))
        if request.headers.get("if-none-match") == '"r1"':
            return httpx.Response(304)
        return httpx.Response(200, json=[{"name": "Station A"}], headers={"ETag": '"r1"'})

    async def run() -> None:
        cache = SqliteJsonCache(default_ttl_s=0.0)
        guard = HostCircuitGuard()
        transport = httpx.MockTransport(handler)
        async with httpx.AsyncClient(transport=transport) as client:
            first = await fetch_json_resilient(
                "https://api.example.test/stations", ttl_s=0.0, cache=cache, guard=guard, client=client
            )
            second = await fetch_json_resilient(
                "https://api.example.test/stations", ttl_s=60.0, cache=cache, guard=guard, client=client
            )
            third = await fetch_json_resilient(
                "https://api.example.test/stations", ttl_s=60.0, cache=cache, guard=guard, client=client
            )
        assert first == second == third == [{"name": "Station A"}]
        assert len(calls) == 2
        assert calls[1].get("if-none-match") == '"r1"'
        assert get_app_identity().slug in calls[0].get("user-agent", "")

    asyncio.run(run())


def test_circuit_guard_serves_stale_on_open_circuit() -> None:
    cache = SqliteJsonCache(default_ttl_s=0.0)
    guard = HostCircuitGuard(threshold=1, max_backoff_s=60.0)
    url = "https://api.example.test/feed"
    key = cache.build_key(url)
    cache.put(key, json.dumps({"stale": True}), '"e1"', ttl_s=0.0)
    guard.record("api.example.test", 429, {"Retry-After": "60"})

    async def run() -> None:
        res = await fetch_json_resilient(url, cache=cache, guard=guard)
        assert res == {"stale": True}

    asyncio.run(run())
