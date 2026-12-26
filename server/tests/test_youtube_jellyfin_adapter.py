# SPDX-License-Identifier: GPL-3.0-only
"""Tests for opt-in Jellyfin YouTube plugin delegation vs builtin default."""

from __future__ import annotations

import asyncio
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

from server.media_hub.youtube_jellyfin_adapter import (
    resolve_youtube_backend,
    try_plugin_resolve,
    try_plugin_search,
)


def _fake_resp(status: int, payload: object) -> MagicMock:
    resp = MagicMock()
    resp.status_code = status
    resp.content = b"{}"
    resp.json.return_value = payload
    return resp


def test_resolve_youtube_backend_defaults_to_builtin() -> None:
    assert resolve_youtube_backend(SimpleNamespace(options={})) == "builtin"
    assert resolve_youtube_backend(SimpleNamespace(options={"youtube_backend": "builtin"})) == "builtin"
    assert resolve_youtube_backend(SimpleNamespace(options={"youtube_backend": "jellyfin_plugin"})) == "jellyfin_plugin"
    assert resolve_youtube_backend(SimpleNamespace(options={"youtube_backend": "jellyfin"})) == "jellyfin_plugin"


def test_try_plugin_resolve_skips_when_builtin() -> None:
    state = SimpleNamespace(options={"youtube_backend": "builtin", "jellyfin_url": "http://jf:8096", "jellyfin_api_key": "k"})
    assert asyncio.run(try_plugin_resolve(state, "dQw4w9WgXcQ")) is None


def test_try_plugin_resolve_delegates_when_opted_in() -> None:
    state = SimpleNamespace(
        options={"youtube_backend": "jellyfin_plugin", "jellyfin_url": "http://jf:8096", "jellyfin_api_key": "k"}
    )

    async def _fake_get(url: str, **_kwargs: object) -> MagicMock:
        if "/stream/" in url:
            return _fake_resp(200, {"title": "Test Video", "channelTitle": "Chan", "durationSeconds": 120})
        if "/sponsorblock/" in url:
            return _fake_resp(200, [{"category": "sponsor", "segment": [0, 10]}])
        if "/ryd/" in url:
            return _fake_resp(200, {"likes": 100, "dislikes": 2})
        return _fake_resp(404, {})

    with patch("server.media_hub.youtube_jellyfin_adapter.httpx.AsyncClient") as mock_client:
        mock_client.return_value.__aenter__.return_value.get.side_effect = _fake_get
        result = asyncio.run(try_plugin_resolve(state, "dQw4w9WgXcQ"))

    assert result is not None
    assert result["backend"] == "jellyfin_plugin"
    assert result["title"] == "Test Video"
    assert result["hls_url"].endswith("/master.m3u8")
    assert len(result["sponsorblock"]) == 1


def test_try_plugin_search_delegates_and_normalizes() -> None:
    state = SimpleNamespace(
        options={"youtube_backend": "jellyfin_plugin", "jellyfin_url": "http://jf:8096", "jellyfin_api_key": "k"}
    )

    async def _fake_get(_url: str, **_kwargs: object) -> MagicMock:
        return _fake_resp(200, {"items": [{"videoId": "abc123def45", "title": "Trailer", "channelTitle": "Studio"}]})

    with patch("server.media_hub.youtube_jellyfin_adapter.httpx.AsyncClient") as mock_client:
        mock_client.return_value.__aenter__.return_value.get.side_effect = _fake_get
        items = asyncio.run(try_plugin_search(state, "trailer", limit=5))

    assert items is not None
    assert len(items) == 1
    assert items[0]["video_id"] == "abc123def45"
    assert items[0]["backend"] == "jellyfin_plugin"
