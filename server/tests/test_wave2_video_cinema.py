# SPDX-License-Identifier: GPL-3.0-only
"""Wave 2 contract tests: Video API unification, SSRF proxy, DASH MPD, RSS feed, and Cinema proxy."""

from __future__ import annotations

import asyncio
import xml.etree.ElementTree as ET
from pathlib import Path
from types import SimpleNamespace
from typing import Any
from unittest.mock import AsyncMock, MagicMock, patch

from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.gateway import resolve_upstream
from server.media_hub.auth import AuthPrincipal
from server.media_hub.routes_cinema import build_cinema_router
from server.media_hub.routes_ecosystem import build_ecosystem_router
from server.media_hub.routes_video import build_video_router
from server.media_hub.scrobbler import ScrobbleQueue
from server.media_hub.vault import ProviderVault
from server.media_hub.video_proxy import is_allowed_video_proxy_url
from server.media_hub.video_ytdlp_resolver import fetch_feed_ytdlp


class _FakeBus:
    def __init__(self) -> None:
        self.events: list[tuple[str, dict[str, Any]]] = []

    async def broadcast(self, event: str, payload: dict[str, Any]) -> None:
        self.events.append((event, payload))


class _FakeExtensions:
    def __init__(self, hook_fn: Any = None) -> None:
        self._hook_fn = hook_fn

    def call_ordered(self, hook: str, payload: dict[str, Any]) -> dict[str, Any] | None:
        return self._hook_fn(hook, payload) if self._hook_fn else None


def _build_state(tmp_path: Path, *, options: dict[str, Any] | None = None, ext_hook: Any = None) -> SimpleNamespace:
    return SimpleNamespace(
        options=options or {},
        ui_prefs={},
        vault=ProviderVault(tmp_path / "vault.enc", b"wave2-secret-bytes-123456"),
        ws_bus=_FakeBus(),
        extensions=_FakeExtensions(ext_hook),
        scrobble_queue=ScrobbleQueue(tmp_path),
    )


def _mock_resp(status_code: int = 200, json_data: Any = None, text: str = "") -> MagicMock:
    r = MagicMock()
    r.status_code = status_code
    r.json.return_value = json_data if json_data is not None else {}
    r.text = text
    r.content = b"{}" if json_data is not None else b""
    r.headers = {}
    r.raise_for_status = MagicMock()
    return r


def test_video_routes_playback_comments_feed_preview_config_and_manifest(tmp_path: Path, monkeypatch: Any) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    vid = "dQw4w9WgXcQ"
    state = _build_state(
        tmp_path,
        ext_hook=lambda hook, _p: {
            "result": {
                "url": "https://rr1---sn.googlevideo.com/videoplayback?id=1",
                "mime_type": "video/mp4",
                "title": "Wave2 Demo",
                "channel_name": "FaserF",
                "duration_ms": 120000,
                "formats": [
                    {
                        "format_id": "137",
                        "url": "https://rr1---sn.googlevideo.com/v1080.mp4",
                        "mime_type": "video/mp4",
                        "width": 1920,
                        "height": 1080,
                        "tbr": 4500,
                        "vcodec": "avc1.640028",
                        "acodec": "none",
                        "is_muxed": False,
                        "is_audio_only": False,
                    }
                ],
                "audio_tracks": [
                    {
                        "format_id": "251",
                        "url": "https://rr1---sn.googlevideo.com/a160.webm",
                        "mime_type": "audio/webm",
                        "bitrate_kbps": 160,
                    }
                ],
            }
        }
        if hook == "video-source"
        else None,
    )
    principal = AuthPrincipal(user_id="alice", role="owner")
    app = FastAPI()
    app.include_router(build_video_router(state, lambda: principal))
    client = TestClient(app)

    pb = client.get(f"/api/v1/video/playback/{vid}")
    assert pb.status_code == 200
    assert pb.json()["video_id"] == vid
    assert pb.json()["dash_manifest_url"] == f"/api/v1/video/manifest/{vid}.mpd"

    with patch("server.media_hub.routes_video.fetch_comments", new=AsyncMock(return_value={"video_id": vid, "comments": []})):
        cm = client.get(f"/api/v1/video/comments/{vid}")
        assert cm.status_code == 200 and cm.json()["video_id"] == vid

    prev = client.get(f"/api/v1/video/preview?id={vid}")
    assert prev.status_code == 200 and prev.json()["video_id"] == vid

    cfg = client.get("/api/v1/video/config")
    assert cfg.status_code == 200
    import json as _json
    assert _json.loads(cfg.json()["payload"]) == cfg.json()["config"]
    assert cfg.json()["sha256"]

    mpd = client.get(f"/api/v1/video/manifest/{vid}.mpd")
    assert mpd.status_code == 200 and "application/dash+xml" in mpd.headers["content-type"]
    assert ET.fromstring(mpd.text).tag.endswith("MPD")
    assert "/api/v1/video/proxy?url=" in mpd.text

    for method in ("put", "patch", "post"):
        assert getattr(client, method)("/api/v1/video/library", json={"watch_later": [vid]}).status_code == 200
        assert getattr(client, method)("/api/v1/video/settings", json={"method_used": method}).status_code == 200

    assert client.get("/api/v1/video/auth/status").json()["signed_in"] is False
    start = client.post("/api/v1/video/auth/sync", json={"action": "start"})
    assert start.status_code == 200 and start.json()["action"] == "start"
    saved = client.post("/api/v1/video/auth/sync", json={"access_token": "tok_abc"})
    assert saved.status_code == 200 and client.get("/api/v1/video/auth/status").json()["signed_in"] is True
    out = client.post("/api/v1/video/auth/sync", json={"action": "sign_out"})
    assert out.status_code == 200 and out.json()["signed_in"] is False

    with patch("server.media_hub.routes_video.fetch_feed_ytdlp", new=AsyncMock(return_value=[])) as mocked_feed:
        resp_sub = client.get("/api/v1/video/feed?browse_id=FEsubscriptions")
        assert resp_sub.status_code == 200 and resp_sub.json()["kind"] == "subscriptions"
        assert mocked_feed.await_args.args[0] == "subscriptions"


def test_video_proxy_ssrf_guard_and_ytdlp_feed_no_bogus_ytsearch(tmp_path: Path) -> None:
    assert is_allowed_video_proxy_url("https://rr1---sn.googlevideo.com/videoplayback") is True
    assert is_allowed_video_proxy_url("https://i.ytimg.com/vi/abc/hqdefault.jpg") is True
    assert is_allowed_video_proxy_url("http://127.0.0.1:8080/secret") is False
    assert is_allowed_video_proxy_url("http://169.254.169.254/latest/meta-data") is False
    assert is_allowed_video_proxy_url("https://evil.example.org/stream.mp4") is False

    state = _build_state(tmp_path)
    principal = AuthPrincipal(user_id="alice", role="owner")
    app = FastAPI()
    app.include_router(build_video_router(state, lambda: principal))
    client = TestClient(app)
    assert client.get("/api/v1/video/proxy?url=http://127.0.0.1:8080/x").status_code == 403
    assert client.get("/api/v1/video/proxy?url=https://evil.example.org/x").status_code == 403

    targets: list[str] = []

    async def fake_run(target: str, **_kwargs: Any) -> dict[str, Any]:
        targets.append(target)
        return {"entries": []}

    with patch("server.media_hub.video_ytdlp_resolver._run_extract", new=AsyncMock(side_effect=fake_run)):
        for kind in ("recommended", "for_you", "home"):
            asyncio.run(fetch_feed_ytdlp(kind, "DE", 10))
        assert all(not t.startswith("ytsearch") for t in targets), targets
        assert asyncio.run(fetch_feed_ytdlp("subscriptions", "DE", 10)) == []

    atom_xml = """<?xml version="1.0" encoding="UTF-8"?>
    <feed xmlns="http://www.w3.org/2005/Atom" xmlns:yt="http://www.youtube.com/xml/schemas/2015">
      <entry>
        <yt:videoId>dQw4w9WgXcQ</yt:videoId>
        <title>RSS Upload</title>
        <author><name>DemoCh</name></author>
        <published>2026-12-01T10:00:00+00:00</published>
      </entry>
    </feed>"""
    with patch("httpx.AsyncClient.get", new=AsyncMock(return_value=_mock_resp(200, text=atom_xml))):
        rss_items = asyncio.run(fetch_feed_ytdlp("subscriptions", "DE", 10, channel_ids=["UC1234567890123456789012"]))
        assert len(rss_items) == 1 and rss_items[0]["title"] == "RSS Upload"


def test_cinema_proxy_routes_and_gateway_routing(tmp_path: Path) -> None:
    assert resolve_upstream("/api/media/livetv/channels", "http://m:8199", "http://h:8091")[0] == "media_hub"
    assert resolve_upstream("/api/v1/cinema/browse", "http://m:8199", "http://h:8091")[0] == "media_hub"
    assert resolve_upstream("/api/v1/launcher/routines/sync", "http://m:8199", "http://h:8091")[0] == "hermes_hub"

    principal = AuthPrincipal(user_id="alice", role="owner")
    unconf_state = _build_state(tmp_path)
    app_u = FastAPI()
    app_u.include_router(build_cinema_router(unconf_state, lambda: principal))
    app_u.include_router(build_ecosystem_router(unconf_state, lambda: principal))
    cu = TestClient(app_u)
    assert cu.get("/api/media/livetv/channels").json()["configured"] is False
    assert cu.get("/api/media/livetv/epg").json()["configured"] is False
    assert cu.get("/api/v1/cinema/AiSearch/../../etc/passwd").status_code in (400, 404)

    cfg_state = _build_state(
        tmp_path,
        options={"jellyfin_url": "https://jf.example.org", "jellyfin_api_key": "jfkey", "jellyfin_iptv_enabled": True},
    )
    app = FastAPI()
    app.include_router(build_cinema_router(cfg_state, lambda: principal))
    app.include_router(build_ecosystem_router(cfg_state, lambda: principal))
    client = TestClient(app)

    async def fake_get(url: str, **_kwargs: Any) -> MagicMock:
        if "/LiveTv/Channels" in url:
            return _mock_resp(200, json_data={"Items": [{"Id": "ch1", "Number": "1", "Name": "Das Erste", "CurrentProgram": {"Name": "News"}}]})
        if "/LiveTv/Programs" in url:
            return _mock_resp(200, json_data={"Items": [{"Id": "p1", "ChannelId": "ch1", "Name": "News"}]})
        if "/LiveTv/Timers" in url:
            return _mock_resp(200, json_data={"Items": [{"Id": "tm1"}]})
        if url.endswith("/Users"):
            return _mock_resp(200, json_data=[{"Id": "u1"}])
        if "/Library/VirtualFolders" in url:
            return _mock_resp(200, json_data=[{"ItemId": "lib1", "Name": "Movies", "CollectionType": "movies"}])
        if "/Items/Resume" in url:
            return _mock_resp(200, json_data={"Items": [{"Id": "it1", "Name": "Movie"}]})
        if "/Items/it1" in url:
            return _mock_resp(200, json_data={"Id": "it1", "Name": "Movie", "MediaSources": [{"Id": "ms1", "MediaStreams": [{"Type": "Subtitle", "Index": 2, "Language": "de"}]}]})
        if "/Items" in url:
            return _mock_resp(200, json_data={"Items": [{"Id": "it1", "Name": "Movie"}]})
        if "/AiSearch/" in url or "/StreamHub/" in url:
            return _mock_resp(200, json_data={"ok": True, "version": "2.0"})
        return _mock_resp(200, json_data={})

    async def fake_request(_m: str, u: str, **kw: Any) -> MagicMock:
        return await fake_get(u, **kw)

    with (
        patch("server.media_hub.routes_cinema.httpx.AsyncClient.get", new=AsyncMock(side_effect=fake_get)),
        patch("server.media_hub.routes_ecosystem.httpx.AsyncClient.get", new=AsyncMock(side_effect=fake_get)),
        patch("server.media_hub.routes_cinema.httpx.AsyncClient.post", new=AsyncMock(return_value=_mock_resp(200, json_data={"MediaSources": [{"Id": "ms1", "MediaStreams": [{"Type": "Subtitle", "Index": 2, "Language": "de"}]}]}))),
        patch("server.media_hub.routes_cinema.httpx.AsyncClient.request", new=AsyncMock(side_effect=fake_request)),
        patch("server.media_hub.routes_cinema.httpx.AsyncClient.delete", new=AsyncMock(return_value=_mock_resp(204))),
    ):
        assert client.get("/api/media/livetv/channels").json()["channels"][0]["name"] == "Das Erste"
        assert client.get("/api/media/livetv/epg").json()["programs"][0]["title"] == "News"
        assert client.get("/api/v1/cinema/servers").json()["servers"][0]["id"] == "jellyfin-primary"
        assert client.get("/api/v1/cinema/libraries").json()["libraries"][0]["id"] == "lib1"
        assert client.get("/api/v1/cinema/continue-watching").json()["items"][0]["id"] == "it1"
        assert client.get("/api/v1/cinema/items/it1").json()["item"]["title"] == "Movie"
        assert client.get("/api/v1/cinema/search?q=Movie&use_ai=false").json()["items"][0]["id"] == "it1"
        pb_info = client.get("/api/v1/cinema/playback/it1").json()
        assert pb_info["configured"] is True and pb_info["subtitle_streams"][0]["Language"] == "de"
        assert client.post("/api/v1/cinema/playstate", json={"item_id": "it1", "action": "progress", "position_ticks": 100}).json()["ok"] is True
        assert client.get("/api/v1/cinema/dvr/timers").json()["timers"][0]["Id"] == "tm1"
        assert client.post("/api/v1/cinema/dvr/timers", json={"Name": "Rec"}).json()["ok"] is True
        assert client.delete("/api/v1/cinema/dvr/timers/tm1").json()["ok"] is True
        assert client.get("/api/v1/cinema/StreamHub/Status").status_code == 200
