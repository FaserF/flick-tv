# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Shorts PG18 pgvector personalization, wellbeing sync, companion resolver, and gateway routing."""

from __future__ import annotations

import json
import os
from typing import Any, Self
from unittest.mock import AsyncMock, patch

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-key-for-unit-tests-only-32b")

import pytest
from aiohttp.test_utils import make_mocked_request

from server.gateway import resolve_upstream
from server.hermes_hub import shorts_vector_routes as vec_mod
from server.media_hub import routes_shorts as media_mod


class _FakeCursor:
    def __init__(self, sink: list[tuple[str, Any]], rows: list[tuple[Any, ...]] | None = None) -> None:
        self.sink = sink
        self._rows = rows or []

    def __enter__(self) -> Self:
        return self

    def __exit__(self, *_args: object) -> None:
        pass

    def execute(self, sql: str, params: Any = None) -> None:
        self.sink.append((sql, params))

    def fetchall(self) -> list[tuple[Any, ...]]:
        return self._rows


class _FakePg:
    def __init__(self) -> None:
        self.queries: list[tuple[str, Any]] = []

    def cursor(self) -> _FakeCursor:
        return _FakeCursor(self.queries)


def test_gateway_routes_shorts_vector_to_hermes_and_resolve_to_media() -> None:
    svc, _ = resolve_upstream("/api/v1/shorts/vector/signal", "http://media:8199", "http://hermes:8091")
    assert svc == "hermes_hub"
    svc, _ = resolve_upstream("/api/v1/shorts/wellbeing/sync", "http://media:8199", "http://hermes:8091")
    assert svc == "hermes_hub"
    svc, _ = resolve_upstream("/api/v1/shorts/resolve", "http://media:8199", "http://hermes:8091")
    assert svc == "media_hub"


@pytest.mark.asyncio
async def test_shorts_vector_signal_and_rank_pg18_flow() -> None:
    fake_pg = _FakePg()
    fake_vec = [0.05] * 384
    fake_tok = "sk-" + "1234567890abcdef"
    vec_mod._SCHEMA_READY = False
    req = make_mocked_request("POST", "/api/v1/shorts/vector/signal")
    req.json = AsyncMock(  # type: ignore[method-assign]
        return_value={
            "profile_id": "fabian",
            "item_key": "youtube:dQw4w9WgXcQ",
            "provider": "youtube",
            "creator_id": "ch_kotlin",
            "title": f"Kotlin Compose Flow Tips {fake_tok}",
            "hashtags": ["#kotlin", "#android"],
            "signal_weight": 1.2,
        }
    )
    with (
        patch.object(vec_mod, "_require_auth", return_value="fabian"),
        patch.object(vec_mod, "get_pooled_pg", return_value=fake_pg),
        patch.object(vec_mod, "_fetch_query_embedding", AsyncMock(return_value=fake_vec)),
    ):
        resp = await vec_mod.ingest_short_signal(req)

    body = json.loads(resp.text)
    assert resp.status == 200
    assert body["ok"] is True
    assert body["backend"] == "pg18_pgvector"
    assert body["embedded"] is True
    sql_dump = "\n".join(q[0] for q in fake_pg.queries)
    assert "CREATE TABLE IF NOT EXISTS shorts_item_vectors" in sql_dump
    assert "CREATE TABLE IF NOT EXISTS shorts_user_taste" in sql_dump
    assert fake_tok not in str(fake_pg.queries)
    assert "[REDACTED_SECRET]" in str(fake_pg.queries)


@pytest.mark.asyncio
async def test_shorts_resolve_handles_native_and_auth_required_honestly() -> None:
    assert media_mod._is_supported_short_url("https://www.instagram.com/reel/C12345/")
    assert media_mod._is_supported_short_url("https://vm.tiktok.com/ZGeAbCd1/")
    assert not media_mod._is_supported_short_url("https://evil.example/video")
    assert media_mod._is_allowed_short_cdn_url("https://scontent.cdninstagram.com/v/clip.mp4")
    assert not media_mod._is_allowed_short_cdn_url("http://127.0.0.1/secret.mp4")

    mock_info = {
        "url": "https://scontent.cdninstagram.com/v/clip.mp4",
        "title": "Coffee Pour #coffee #barista",
        "uploader": "Barista",
        "duration": 18,
        "http_headers": {"User-Agent": "Mozilla/5.0"},
    }
    with patch.object(media_mod, "_run_ytdlp_json", AsyncMock(return_value=(mock_info, ""))):
        ok = await media_mod.resolve_short_url("https://www.instagram.com/reel/C12345/")
    assert ok["ok"] is True
    assert ok["playback_mode"] == "native_media3"
    assert "coffee" in ok["hashtags"]

    with patch.object(media_mod, "_run_ytdlp_json", AsyncMock(return_value=(None, "ERROR: Please sign in to view"))):
        blocked = await media_mod.resolve_short_url("https://www.instagram.com/reel/C12345/")
    assert blocked["ok"] is False
    assert blocked["playback_mode"] == "auth_required"
