# SPDX-License-Identifier: GPL-3.0-only
"""Tests for shared OmniRoute adapter (caching, think/fence stripping) and StreamHub Cinema endpoints."""

from __future__ import annotations

import asyncio
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import httpx
from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.media_hub.auth import AuthPrincipal
from server.media_hub.cinema_streamhub import clear_streamhub_caches
from server.media_hub.routes_cinema import build_cinema_router
from server.media_hub.vault import ProviderVault
from server.shared_omniroute import (
    TTLLRUCache,
    omniroute_chat_json,
    parse_llm_json,
    strip_think_tags,
)


def _make_cinema_app(tmp_path: Path, *, configured: bool = True) -> FastAPI:
    vault = ProviderVault(tmp_path / "vault.json", b"test-vault-secret")
    options = {}
    if configured:
        options = {
            "cinema_servers": [
                {
                    "id": "jf1",
                    "name": "Home Jellyfin",
                    "type": "jellyfin",
                    "url": "https://cinema.example.org",
                    "api_key": "test-key",
                    "is_primary": True,
                }
            ]
        }
    state = SimpleNamespace(vault=vault, options=options, ui_prefs={})
    app = FastAPI()

    def _get_user() -> AuthPrincipal:
        return AuthPrincipal(user_id="u1", role="owner")

    app.include_router(build_cinema_router(state, _get_user))
    return app


def test_shared_omniroute_parsing_and_ttl_cache() -> None:
    raw = "<think>reasoning step</think>\n```json\n{\"items\": [{\"title\": \"Song A\"}]}\n```"
    assert "<think>" not in strip_think_tags(raw)
    assert parse_llm_json(raw) == {"items": [{"title": "Song A"}]}
    assert parse_llm_json("prefix [1, 2, 3] suffix") == [1, 2, 3]

    calls = 0

    def _handler(_req: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        return httpx.Response(
            200,
            json={"choices": [{"message": {"content": "<think>ok</think>```json\n{\"ok\": true, \"n\": 1}\n```"}}]},
        )

    cache = TTLLRUCache(max_entries=16, default_ttl_seconds=86_400.0)

    async def _run() -> tuple[dict, dict]:
        async with httpx.AsyncClient(transport=httpx.MockTransport(_handler)) as http:
            first = await omniroute_chat_json(
                "https://ai.example.org/v1",
                [{"role": "user", "content": "music picks"}],
                cache=cache,
                cache_ttl_seconds=86_400.0,
                httpx_client=http,
            )
            second = await omniroute_chat_json(
                "https://ai.example.org/v1",
                [{"role": "user", "content": "music picks"}],
                cache=cache,
                cache_ttl_seconds=86_400.0,
                httpx_client=http,
            )
            return first, second

    r1, r2 = asyncio.run(_run())
    assert r1 == {"ok": True, "n": 1}
    assert r2 == {"ok": True, "n": 1}
    assert calls == 1


def test_streamhub_evening_feed_swr_digest_and_newsletter_prefs(tmp_path: Path) -> None:
    clear_streamhub_caches()
    feed_calls = 0

    async def _fake_request(self, method: str, url: str, **kwargs):  # type: ignore[no-untyped-def]
        nonlocal feed_calls
        req = httpx.Request(method, url)
        if "/Users" in url:
            return httpx.Response(200, json=[{"Id": "jf-user-1", "Name": "Viewer"}], request=req)
        if "/StreamHub/Recommendations/EveningFeed" in url:
            feed_calls += 1
            return httpx.Response(
                200,
                json={
                    "generatedAt": "2026-12-25T18:00:00Z",
                    "presetId": str((kwargs.get("params") or {}).get("preset") or "all"),
                    "availablePresets": [],
                    "items": [{"id": "m1", "title": "Night Film", "mediaType": "movie", "score": 0.91, "genres": [], "isAnime": False}],
                    "catchUpEpisodes": [],
                },
                request=req,
            )
        if "/StreamHub/Newsletter/Digest" in url:
            return httpx.Response(
                200,
                json={"headline": "This Week", "summary": "3 new picks", "topPicks": [], "catchUpHighlights": []},
                request=req,
            )
        if "/StreamHub/Newsletter/Me" in url:
            if method == "PUT":
                body = kwargs.get("json") or {}
                return httpx.Response(
                    200,
                    json={"ok": True, "includeWatchedOrInProgress": bool(body.get("includeWatchedOrInProgress"))},
                    request=req,
                )
            return httpx.Response(200, json={"includeWatchedOrInProgress": False}, request=req)
        return httpx.Response(404, request=req)

    app = _make_cinema_app(tmp_path, configured=True)
    client = TestClient(app)

    with patch.object(httpx.AsyncClient, "request", _fake_request):
        r1 = client.get("/api/v1/cinema/evening-feed", params={"preset": "movie_night"})
        assert r1.status_code == 200 and r1.json()["fromCache"] is False
        r2 = client.get("/api/v1/cinema/evening-feed", params={"preset": "movie_night"})
        assert r2.status_code == 200 and r2.json()["fromCache"] is True
        assert feed_calls == 1
        r3 = client.get("/api/v1/cinema/evening-feed", params={"preset": "movie_night", "force_refresh": "true"})
        assert r3.status_code == 200 and r3.json()["fromCache"] is False
        assert feed_calls == 2

        digest = client.get("/api/v1/cinema/weekly-digest")
        assert digest.status_code == 200 and digest.json()["headline"] == "This Week"

        prefs_get = client.get("/api/v1/cinema/newsletter-prefs")
        assert prefs_get.status_code == 200 and prefs_get.json()["includeWatchedOrInProgress"] is False

        prefs_put = client.put("/api/v1/cinema/newsletter-prefs", json={"includeWatchedOrInProgress": True})
        assert prefs_put.status_code == 200 and prefs_put.json()["includeWatchedOrInProgress"] is True


def test_streamhub_missing_plugin_returns_clean_fallback(tmp_path: Path) -> None:
    clear_streamhub_caches()

    async def _fake_404(self, method: str, url: str, **kwargs):  # type: ignore[no-untyped-def]
        req = httpx.Request(method, url)
        if "/Users" in url:
            return httpx.Response(200, json=[{"Id": "u1"}], request=req)
        return httpx.Response(404, json={"error": "Not found"}, request=req)

    app = _make_cinema_app(tmp_path, configured=True)
    client = TestClient(app)

    with patch.object(httpx.AsyncClient, "request", _fake_404):
        ev = client.get("/api/v1/cinema/evening-feed")
        assert ev.status_code == 200 and ev.json()["plugin_available"] is False and ev.json()["fallback"] is True

        dg = client.get("/api/v1/cinema/weekly-digest")
        assert dg.status_code == 200 and dg.json()["plugin_available"] is False and dg.json()["fallback"] is True

        pg = client.get("/api/v1/cinema/newsletter-prefs")
        assert pg.status_code == 200 and pg.json()["plugin_available"] is False and pg.json()["includeWatchedOrInProgress"] is False

        pp = client.put("/api/v1/cinema/newsletter-prefs", json={"includeWatchedOrInProgress": True})
        assert pp.status_code == 404 and pp.json()["plugin_available"] is False
