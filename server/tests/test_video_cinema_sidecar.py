# SPDX-License-Identifier: GPL-3.0-only
"""Comprehensive tests for Wave 2A Video API contract, RSS feeds, Live TV aliases, and Cinema sidecar."""

from __future__ import annotations

import asyncio
import hashlib
import json
import xml.etree.ElementTree as ET
from pathlib import Path
from types import SimpleNamespace
from typing import Any
from unittest.mock import AsyncMock, MagicMock, patch

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.media_hub.auth import AuthPrincipal
from server.media_hub.routes_cinema import register_cinema_routes
from server.media_hub.routes_ecosystem import build_ecosystem_router
from server.media_hub.routes_video import build_video_router
from server.media_hub.vault import ProviderVault
from server.media_hub.video_enhancements import clear_enhancement_caches
from server.media_hub.video_proxy_helpers import (
    build_synthetic_dash_mpd,
    is_allowed_video_proxy_url,
    parse_youtube_atom_feed,
)
from server.media_hub.video_ytdlp_resolver import fetch_feed_ytdlp


def _build_app(
    tmp_path: Path,
    *,
    role: str = "owner",
    user_id: str = "u1",
    options: dict[str, Any] | None = None,
) -> tuple[FastAPI, SimpleNamespace, list[tuple[str, dict[str, Any]]]]:
    events: list[tuple[str, dict[str, Any]]] = []

    class _FakeBus:
        async def broadcast(self, event: str, payload: dict[str, Any]) -> None:
            events.append((event, payload))

    class _FakeExtensions:
        def call_ordered(self, _hook: str, _payload: dict[str, Any]) -> None:
            return None

    state = SimpleNamespace(
        options=options or {},
        vault=ProviderVault(tmp_path / "vault.enc", b"wave2a-test-secret-012345"),
        ws_bus=_FakeBus(),
        extensions=_FakeExtensions(),
        mqtt_companion=SimpleNamespace(status=lambda: {"connected": False}),
    )
    principal = AuthPrincipal(user_id=user_id, role=role)
    app = FastAPI()
    app.include_router(build_video_router(state, lambda: principal))
    app.include_router(build_ecosystem_router(state, lambda: principal))
    register_cinema_routes(app, state, lambda: principal)
    return app, state, events


def _mock_resp(status: int, payload: Any = None, *, text: str = "", headers: dict[str, str] | None = None) -> MagicMock:
    resp = MagicMock()
    resp.status_code = status
    resp.text = text
    resp.content = text.encode("utf-8") if text else (json.dumps(payload).encode("utf-8") if payload is not None else b"")
    resp.headers = headers or {"content-type": "application/json"}
    resp.json.return_value = payload
    resp.raise_for_status = MagicMock()
    return resp


def test_video_resolve_and_playback_contract_and_dash_mpd(tmp_path: Path) -> None:
    clear_enhancement_caches()
    app, _, _ = _build_app(tmp_path)
    vid = "dQw4w9WgXcQ"
    ytdlp_data = {
        "url": "https://rr1---sn-abc.googlevideo.com/videoplayback?id=1",
        "mime_type": "video/mp4",
        "title": "4K Demo",
        "channel_name": "DemoCh",
        "channel_id": "UC1234567890123456789012",
        "duration_ms": 180000,
        "formats": [
            {
                "format_id": "313",
                "url": "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=313",
                "mime_type": "video/webm",
                "height": 2160,
                "width": 3840,
                "fps": 60,
                "tbr": 15000,
                "vcodec": "vp09.00.51.08",
                "acodec": "none",
                "is_muxed": False,
                "is_audio_only": False,
            },
            {
                "format_id": "399",
                "url": "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=399",
                "mime_type": "video/mp4",
                "height": 1080,
                "width": 1920,
                "fps": 60,
                "tbr": 4200,
                "vcodec": "av01.0.08M.08",
                "acodec": "none",
                "is_muxed": False,
                "is_audio_only": False,
            },
        ],
        "audio_tracks": [
            {
                "format_id": "251",
                "url": "https://rr1---sn-abc.googlevideo.com/videoplayback?itag=251",
                "language": "en",
                "label": "English (original)",
                "mime_type": "audio/webm",
                "bitrate_kbps": 160,
                "is_original": True,
                "is_default": True,
            },
        ],
        "subtitles": [{"lang": "en", "label": "English", "url": "https://www.youtube.com/api/timedtext?v=1", "ext": "vtt", "is_auto": False}],
        "chapters": [],
        "is_live": False,
    }
    with (
        patch("server.media_hub.routes_video.resolve_video_ytdlp", new=AsyncMock(return_value=ytdlp_data)),
        patch("server.media_hub.routes_video.fetch_sponsor_segments", new=AsyncMock(return_value=[])),
        patch("server.media_hub.routes_video.fetch_dearrow", new=AsyncMock(return_value={"title": "Clean 4K", "thumbnail_url": ""})),
        patch("server.media_hub.routes_video.fetch_ryd", new=AsyncMock(return_value={"likes": 10, "dislikes": 1})),
    ):
        client = TestClient(app)
        r1 = client.get(f"/api/v1/video/resolve?id={vid}&quality=1080p&codec=av1&original_audio=true")
        assert r1.status_code == 200
        b1 = r1.json()
        assert b1["max_height"] == 1080
        assert b1["codec"] == "av1"
        assert b1["original_audio"] is True
        assert b1["audio_only"] is False
        assert len(b1["video_streams"]) == 1 and b1["video_streams"][0]["format_id"] == "399"
        assert b1["dash_manifest_url"] == f"/api/v1/video/manifest/{vid}.mpd"
        assert b1["dashManifestUrl"] == b1["dash_manifest_url"]
        assert b1["videoId"] == vid and b1["durationSec"] == 180
        assert b1["proxy_stream_url"].startswith("/api/v1/video/proxy?url=")

        r2 = client.get(f"/api/v1/video/playback/{vid}?max_height=2160")
        assert r2.status_code == 200
        assert r2.json()["videoId"] == vid and len(r2.json()["videoStreams"]) == 2

        mpd_resp = client.get(f"/api/v1/video/manifest/{vid}.mpd")
        assert mpd_resp.status_code == 200
        assert "application/dash+xml" in mpd_resp.headers["content-type"]
        root = ET.fromstring(mpd_resp.text)
        assert root.tag.endswith("MPD")
        assert "/api/v1/video/proxy?url=" in mpd_resp.text


def test_video_comments_both_routes_sort_replies_and_preview(tmp_path: Path) -> None:
    app, _, _ = _build_app(tmp_path)
    vid = "dQw4w9WgXcQ"
    sample = {
        "video_id": vid,
        "source": "ytdlp",
        "nextpage": "tok_2",
        "comments": [
            {"id": "c1", "author": "A", "text": "Old popular", "likes": 50, "published_at": "2026-01-01", "pinned": False, "parent": "root"},
            {"id": "c2", "author": "B", "text": "Newest", "likes": 2, "published_at": "2026-12-20", "pinned": False, "parent": "root"},
            {"id": "c1r1", "author": "C", "text": "Reply to c1", "likes": 5, "published_at": "2026-01-02", "pinned": False, "parent": "c1"},
        ],
    }
    with patch("server.media_hub.routes_video.fetch_comments", new=AsyncMock(return_value=sample)):
        client = TestClient(app)
        top = client.get(f"/api/v1/video/comments?id={vid}&sort=top&include_replies=true").json()
        assert top["comments"][0]["id"] == "c1"
        assert len(top["comments"][0]["replies"]) == 1
        assert top["continuation"] == "tok_2"

        newest = client.get(f"/api/v1/video/comments/{vid}?sort=new").json()
        assert newest["comments"][0]["id"] == "c2"

        preview = client.get(f"/api/v1/video/preview?id={vid}")
        assert preview.status_code == 200
        pbody = preview.json()
        assert pbody["video_id"] == vid and len(pbody["frames"]) >= 3 and pbody["storyboard"]["cols"] == 2


def test_video_proxy_ssrf_allowlist_and_range_passthrough(tmp_path: Path) -> None:
    assert is_allowed_video_proxy_url("https://rr2---sn-4g5e6nzz.googlevideo.com/videoplayback?id=1")
    assert is_allowed_video_proxy_url("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg")
    for bad in (
        "http://rr2---sn-abc.googlevideo.com/videoplayback",
        "https://127.0.0.1/secret",
        "https://169.254.169.254/latest/meta-data/",
        "https://localhost/admin",
        "https://evil.example.org/stream.mp4",
        "https://user:pass@rr1.googlevideo.com/videoplayback",
        "https://rr1.googlevideo.com:8443/videoplayback",
    ):
        assert not is_allowed_video_proxy_url(bad), f"Should block {bad}"

    app, _, _ = _build_app(tmp_path)
    client = TestClient(app)
    blocked = client.get("/api/v1/video/proxy?url=https://evil.example.org/video.mp4")
    assert blocked.status_code == 403

    captured: dict[str, Any] = {}

    class _FakeUpstream:
        status_code = 206
        headers = {
            "content-type": "video/mp4",
            "content-length": "10",
            "content-range": "bytes 0-9/100",
            "accept-ranges": "bytes",
        }

        async def aiter_bytes(self, _chunk_size: int = 65536):
            yield b"0123456789"

        async def aclose(self) -> None:
            return None

    class _FakeClient:
        def __init__(self, **_kwargs: Any) -> None:
            pass

        def build_request(self, method: str, url: str, headers: dict[str, str] | None = None) -> dict[str, Any]:
            captured["method"] = method
            captured["url"] = url
            captured["headers"] = headers or {}
            return {"method": method, "url": url}

        async def send(self, _req: Any, stream: bool = False) -> _FakeUpstream:
            captured["stream"] = stream
            return _FakeUpstream()

        async def aclose(self) -> None:
            return None

    with patch("server.media_hub.video_proxy_helpers.httpx.AsyncClient", _FakeClient):
        resp = client.get(
            "/api/v1/video/proxy?url=https://rr1---sn-abc.googlevideo.com/videoplayback?itag=18",
            headers={"Range": "bytes=0-9"},
        )
        assert resp.status_code == 206
        assert resp.content == b"0123456789"
        assert resp.headers["content-range"] == "bytes 0-9/100"
        assert resp.headers["access-control-allow-origin"] == "*"
        assert captured["headers"].get("Range") == "bytes=0-9"


def test_video_sync_methods_auth_actions_and_config_schema(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    app, _, _ = _build_app(tmp_path)
    client = TestClient(app)

    # POST, PATCH, PUT, DELETE on /library + /settings (no HTTP 405!)
    assert client.post("/api/v1/video/library", json={"list": "watch_later", "item": {"video_id": "dQw4w9WgXcQ", "title": "V1"}}).status_code == 200
    assert client.patch("/api/v1/video/library", json={"queue": [{"video_id": "dQw4w9WgXcQ"}]}).status_code == 200
    lib = client.get("/api/v1/video/library").json()
    assert len(lib["watch_later"]) == 1 and len(lib["queue"]) == 1
    assert client.request("DELETE", "/api/v1/video/library", json={"list": "watch_later", "item": {"video_id": "dQw4w9WgXcQ"}}).status_code == 200
    assert client.get("/api/v1/video/library").json()["watch_later"] == []

    assert client.post("/api/v1/video/settings", json={"deArrowEnabled": False, "qualityCap": "1080p"}).status_code == 200
    assert client.patch("/api/v1/video/settings", json={"hideShorts": True}).status_code == 200
    cfg_res = client.get("/api/v1/video/settings").json()
    assert cfg_res["deArrowEnabled"] is False and cfg_res["settings"]["hideShorts"] is True

    # Auth status & actions: start, poll, sync, sign_out
    assert client.get("/api/v1/video/auth/status").json()["authenticated"] is False
    started = client.post("/api/v1/video/auth/sync", json={"action": "start"}).json()
    assert started["user_code"] and started["verification_url"] == "https://www.google.com/device"
    polled = client.post("/api/v1/video/auth/sync", json={"action": "poll"}).json()
    assert polled["authenticated"] is False and polled["user_code"] == started["user_code"]
    saved = client.post("/api/v1/video/auth/sync", json={"action": "sync", "token_json": '{"t":"ok"}', "account_name": "Tester"}).json()
    assert saved["authenticated"] is True and "oauth_json" not in saved
    assert client.get("/api/v1/video/auth/status").json()["authenticated"] is True
    signed_out = client.post("/api/v1/video/auth/sync", json={"action": "sign_out"}).json()
    assert signed_out["authenticated"] is False and signed_out["deleted"] is True

    # /config payload + profiles + SHA-256 compatibility
    vcfg = client.get("/api/v1/video/config").json()
    assert hashlib.sha256(vcfg["payload"].encode("utf-8")).hexdigest() == vcfg["sha256"]
    assert [p["id"] for p in vcfg["profiles"]] == ["TVHTML5", "IOS", "ANDROID_VR", "WEB_REMIX", "WEB"]


def test_ytdlp_feed_curated_and_subscriptions_rss_bridge() -> None:
    targets_seen: list[str] = []

    async def fake_extract(target: str, **_kwargs: Any) -> dict[str, Any]:
        targets_seen.append(target)
        return {"entries": [{"id": "abcdefghijk", "title": "Curated Pick", "channel": "Ch", "duration": 60}]}

    with patch("server.media_hub.video_ytdlp_resolver._run_extract", new=AsyncMock(side_effect=fake_extract)):
        for kind in ("for_you", "recommended", "home", "trending", "popular"):
            items = asyncio.run(fetch_feed_ytdlp(kind, "DE", 10))
            assert len(items) == 1 and items[0]["video_id"] == "abcdefghijk"
    assert all("ytsearch" not in t for t in targets_seen)
    assert all("youtube.com/feed/trending" in t for t in targets_seen)

    atom_xml = """<?xml version="1.0" encoding="UTF-8"?>
    <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom">
      <entry>
        <yt:videoId>vid12345678</yt:videoId>
        <yt:channelId>UC1234567890123456789012</yt:channelId>
        <title>RSS Video New</title>
        <author><name>RSS Author</name></author>
        <published>2026-12-25T10:00:00+00:00</published>
        <media:group><media:thumbnail url="https://i.ytimg.com/vi/vid12345678/hqdefault.jpg"/></media:group>
      </entry>
    </feed>"""
    assert parse_youtube_atom_feed("<!DOCTYPE foo><feed/>") == []

    async def fake_http_get(url: str, **_kwargs: Any) -> MagicMock:
        if "/api/youtubePlugin/channels" in url:
            return _mock_resp(200, [{"channel_id": "UC1234567890123456789012"}])
        if "feeds/videos.xml" in url:
            return _mock_resp(200, text=atom_xml)
        return _mock_resp(404, {})

    with patch("server.media_hub.video_proxy_helpers.httpx.AsyncClient.get", new=AsyncMock(side_effect=fake_http_get)):
        subs = asyncio.run(
            fetch_feed_ytdlp("subscriptions", "DE", 10, jellyfin_url="https://jf.example.org", jellyfin_api_key="k1")
        )
        assert len(subs) == 1
        assert subs[0]["video_id"] == "vid12345678"
        assert subs[0]["source"] == "youtube_rss"


def test_livetv_aliases_and_cinema_proxy_and_watch_party_v2(tmp_path: Path) -> None:
    app, _, events = _build_app(
        tmp_path,
        options={"jellyfin_url": "https://jf.example.org", "jellyfin_api_key": "secret-jf-key"},
    )
    client = TestClient(app)

    async def fake_jf_get(url: str, *args: Any, **kwargs: Any) -> MagicMock:
        if url.endswith("/LiveTv/Channels"):
            return _mock_resp(200, {"Items": [{"Id": "ch1", "Number": "1", "Name": "ARD", "CurrentProgram": {"Name": "News"}, "UserData": {"IsFavorite": True}}]})
        if url.endswith("/LiveTv/Programs"):
            return _mock_resp(200, {"Items": [{"Id": "p1", "ChannelId": "ch1", "Name": "News"}]})
        if url.endswith("/Library/VirtualFolders"):
            return _mock_resp(200, [{"ItemId": "lib1", "Name": "Movies", "CollectionType": "movies"}])
        if url.endswith("/Users"):
            return _mock_resp(200, [{"Id": "u_jf"}])
        if "/Items/Resume" in url:
            return _mock_resp(200, {"Items": [{"Id": "m1", "Name": "Inception", "Type": "Movie", "RunTimeTicks": 1000, "UserData": {"PlaybackPositionTicks": 250}}]})
        if url.endswith("/Items/m1"):
            return _mock_resp(200, {"Id": "m1", "Name": "Inception", "Type": "Movie", "Genres": ["Sci-Fi"]})
        if "/AiSearch/Search" in url:
            return _mock_resp(200, {"Items": [{"Id": "m1", "Name": "Inception", "Type": "Movie"}]})
        if url.endswith("/LiveTv/Timers"):
            return _mock_resp(200, {"Items": [{"Id": "t1", "Name": "Record News"}]})
        return _mock_resp(404, {})

    async def fake_jf_post(url: str, *args: Any, **kwargs: Any) -> MagicMock:
        if "/PlaybackInfo" in url:
            return _mock_resp(200, {"PlaySessionId": "ps1", "MediaSources": [{"SupportsDirectPlay": True, "MediaStreams": [{"Type": "Audio", "Language": "eng"}]}]})
        if "/Sessions/Playing" in url:
            return _mock_resp(204, {})
        if url.endswith("/LiveTv/Timers"):
            return _mock_resp(200, {"Id": "t2"})
        return _mock_resp(404, {})

    async def fake_jf_request(method: str, url: str, *args: Any, **kwargs: Any) -> MagicMock:
        return _mock_resp(200, {"ok": True, "method": method, "url": url})

    with (
        patch("server.media_hub.routes_ecosystem.httpx.AsyncClient.get", new=AsyncMock(side_effect=fake_jf_get)),
        patch("server.media_hub.routes_cinema.httpx.AsyncClient.get", new=AsyncMock(side_effect=fake_jf_get)),
        patch("server.media_hub.routes_cinema.httpx.AsyncClient.post", new=AsyncMock(side_effect=fake_jf_post)),
        patch("server.media_hub.routes_cinema.httpx.AsyncClient.delete", new=AsyncMock(return_value=_mock_resp(204, {}))),
        patch("server.media_hub.routes_cinema.httpx.AsyncClient.request", new=AsyncMock(side_effect=fake_jf_request)),
    ):
        # Live TV aliases in routes_ecosystem
        for path in ("/api/v1/ecosystem/livetv/channels", "/api/media/livetv/channels"):
            r = client.get(path)
            assert r.status_code == 200
            assert r.json()["channels"][0]["program_title"] == "News"
            assert r.json()["channels"][0]["is_favorite"] is True
        for path in ("/api/v1/ecosystem/livetv/epg", "/api/media/livetv/epg"):
            assert client.get(path).status_code == 200

        # Cinema proxy routes
        srvs = client.get("/api/v1/cinema/servers").json()
        assert srvs["configured"] is True and "api_key" not in srvs["servers"][0]
        assert client.get("/api/v1/cinema/libraries").json()["libraries"][0]["name"] == "Movies"
        cw = client.get("/api/v1/cinema/continue-watching").json()
        assert cw["items"][0]["progress_pct"] == 25.0
        assert client.get("/api/v1/cinema/items/m1").json()["item"]["genres"] == ["Sci-Fi"]
        assert client.get("/api/v1/cinema/search?q=dreams").json()["source"] == "ai_search"
        pb = client.get("/api/v1/cinema/playback/m1").json()
        assert pb["play_session_id"] == "ps1" and len(pb["audio_streams"]) == 1
        assert client.post("/api/v1/cinema/playstate", json={"item_id": "m1", "action": "progress", "position_ticks": 500}).status_code == 200
        assert client.get("/api/v1/cinema/dvr/timers").json()["timers"][0]["Id"] == "t1"
        assert client.post("/api/v1/cinema/dvr/timers", json={"ProgramId": "p1"}).status_code == 200
        assert client.delete("/api/v1/cinema/dvr/timers/t1").status_code == 200

        # FaserF plugin passthrough + traversal guard
        for p in ("/api/v1/cinema/AiSearch/status", "/api/v1/cinema/StreamHub/resolve?tmdbId=1", "/api/v1/cinema/api/youtubePlugin/channels"):
            pr = client.get(p)
            assert pr.status_code == 200 and pr.json()["ok"] is True
        assert client.get("/api/v1/cinema/AiSearch/..%2FUsers").status_code == 400

    # Watch Party v2: 6-char code, max 8 peers, atomic host transfer & leave promotion
    created = client.post("/api/v1/cinema/watch-party", json={"item_id": "m1", "title": "Inception", "peer_id": "host1"}).json()
    code = created["room"]["code"]
    assert len(code) == 6 and created["room"]["host_peer_id"] == "host1"

    for i in range(2, 9):
        jr = client.post(f"/api/v1/cinema/watch-party/{code}/join", json={"peer_id": f"peer{i}"})
        assert jr.status_code == 200
    assert client.post(f"/api/v1/cinema/watch-party/{code}/join", json={"peer_id": "peer9"}).status_code == 409

    # Explicit atomic transfer
    tr = client.post(f"/api/v1/cinema/watch-party/{code}/transfer-host", json={"peer_id": "host1", "target_peer_id": "peer2"}).json()
    assert tr["room"]["host_peer_id"] == "peer2" and tr["room"]["host_epoch"] == 2

    # Host leaves -> atomic promotion to earliest remaining peer (host1)
    lv = client.post(f"/api/v1/cinema/watch-party/{code}/leave?peer_id=peer2").json()
    assert lv["closed"] is False and lv["room"]["host_peer_id"] == "host1" and lv["room"]["host_epoch"] == 3
    assert any(ev == "cinema_watch_party_updated" for ev, _ in events)
    assert build_synthetic_dash_mpd("dQw4w9WgXcQ", [], []) == ""
