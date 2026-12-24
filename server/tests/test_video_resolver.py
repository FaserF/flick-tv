# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for Workstream 1B video resolver, enhancements, config, auth sync, and library sync."""

from __future__ import annotations

import asyncio
import hashlib
import json
from pathlib import Path
from types import SimpleNamespace
from typing import Any
from unittest.mock import AsyncMock, MagicMock, patch

from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.media_hub.auth import AuthPrincipal
from server.media_hub.routes_ecosystem import build_ecosystem_router
from server.media_hub.routes_video import build_video_router
from server.media_hub.sponsorblock import ALL_SPONSORBLOCK_CATEGORIES
from server.media_hub.vault import SUPPORTED_PROVIDERS, ProviderVault
from server.media_hub.video_enhancements import (
    clear_enhancement_caches,
    fetch_dearrow,
    fetch_ryd,
    fetch_sponsor_segments,
)
from server.media_hub.video_ytdlp_resolver import normalize_ytdlp_info


def _make_principal(*, user_id: str = "u1", role: str = "owner") -> AuthPrincipal:
    return AuthPrincipal(user_id=user_id, role=role)


def _build_test_app(
    tmp_path: Path,
    *,
    principal: AuthPrincipal | None = None,
    options: dict[str, Any] | None = None,
    ext_hook: Any = None,
) -> tuple[FastAPI, SimpleNamespace, list[tuple[str, dict[str, Any]]]]:
    events: list[tuple[str, dict[str, Any]]] = []

    class _FakeBus:
        async def broadcast(self, event: str, payload: dict[str, Any]) -> None:
            events.append((event, payload))

    class _FakeExtensions:
        def call_ordered(self, hook: str, payload: dict[str, Any]) -> dict[str, Any] | None:
            return ext_hook(hook, payload) if ext_hook else None

    vault = ProviderVault(tmp_path / "vault.enc", b"test-secret-bytes-123456")
    state = SimpleNamespace(
        options=options or {},
        vault=vault,
        ws_bus=_FakeBus(),
        extensions=_FakeExtensions(),
        mqtt_companion=SimpleNamespace(status=lambda: {"connected": False}),
    )
    active_principal = principal or _make_principal()

    def _get_user() -> AuthPrincipal:
        return active_principal

    app = FastAPI()
    app.include_router(build_video_router(state, _get_user))
    app.include_router(build_ecosystem_router(state, _get_user))
    return app, state, events


def _fake_response(status_code: int, payload: Any) -> MagicMock:
    resp = MagicMock()
    resp.status_code = status_code
    resp.json.return_value = payload
    return resp


def test_vault_supports_youtube_providers() -> None:
    assert "youtube" in SUPPORTED_PROVIDERS
    assert "youtube_oauth" in SUPPORTED_PROVIDERS


def test_normalize_ytdlp_info_extracts_original_audio_and_metadata() -> None:
    raw = {
        "title": "Sample Video",
        "channel": "Demo Channel",
        "duration": 125.4,
        "thumbnail": "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg",
        "is_live": False,
        "http_headers": {"User-Agent": "TestUA"},
        "formats": [
            {
                "format_id": "18",
                "url": "https://cdn.example.org/muxed.mp4",
                "ext": "mp4",
                "height": 360,
                "width": 640,
                "vcodec": "avc1",
                "acodec": "mp4a",
                "tbr": 500,
            },
            {
                "format_id": "251-en",
                "url": "https://cdn.example.org/audio_orig.webm",
                "ext": "webm",
                "vcodec": "none",
                "acodec": "opus",
                "abr": 160,
                "language": "en",
                "language_preference": 10,
                "format_note": "English original (default)",
            },
            {
                "format_id": "251-de",
                "url": "https://cdn.example.org/audio_de.webm",
                "ext": "webm",
                "vcodec": "none",
                "acodec": "opus",
                "abr": 128,
                "language": "de",
                "language_preference": -1,
                "format_note": "German dubbed",
            },
        ],
        "subtitles": {
            "en": [{"ext": "vtt", "url": "https://cdn.example.org/en.vtt", "name": "English"}],
        },
        "chapters": [
            {"title": "Intro", "start_time": 0, "end_time": 30},
            {"title": "Main", "start_time": 30, "end_time": 125},
        ],
    }
    norm = normalize_ytdlp_info(raw, "dQw4w9WgXcQ", max_height=1080)
    assert norm["source"] == "ytdlp"
    assert norm["url"] == "https://cdn.example.org/muxed.mp4"
    assert norm["duration_ms"] == 125400
    assert len(norm["audio_tracks"]) == 2
    assert norm["audio_tracks"][0]["is_original"] is True
    assert norm["audio_tracks"][0]["language"] == "en"
    assert norm["subtitles"][0]["lang"] == "en"
    assert len(norm["chapters"]) == 2

    audio_only = normalize_ytdlp_info(raw, "dQw4w9WgXcQ", audio_only=True)
    assert audio_only["url"] == "https://cdn.example.org/audio_orig.webm"
    assert audio_only["mime_type"] == "audio/webm"


def test_resolve_fallback_order_extension_ytdlp_piped(tmp_path: Path) -> None:
    clear_enhancement_caches()
    vid = "dQw4w9WgXcQ"
    mock_sb = [{"category": "sponsor", "segment": [10.0, 25.0], "UUID": "u1"}]
    mock_dearrow = {"titles": [{"title": "Clean Title", "original": False, "votes": 3}]}
    mock_ryd = {"likes": 100, "dislikes": 5, "rating": 4.8, "viewCount": 5000}

    async def fake_get(url: str, *args: Any, **kwargs: Any) -> MagicMock:
        if "skipSegments" in url:
            return _fake_response(200, mock_sb)
        if "branding" in url:
            return _fake_response(200, mock_dearrow)
        if "returnyoutubedislikeapi" in url:
            return _fake_response(200, mock_ryd)
        if "/streams/" in url:
            return _fake_response(
                200,
                {
                    "title": "Piped Title",
                    "uploader": "Piped Channel",
                    "duration": 90,
                    "hls": "https://piped.example.org/master.m3u8",
                    "audioStreams": [],
                },
            )
        return _fake_response(404, {})

    # 1) Extension wins
    app_ext, _, _ = _build_test_app(
        tmp_path,
        ext_hook=lambda hook, _p: {"result": {"url": "https://ext.example.org/stream.mp4", "mime_type": "video/mp4"}}
        if hook == "video-source"
        else None,
    )
    with (
        patch("server.media_hub.routes_video.httpx.AsyncClient.get", new=AsyncMock(side_effect=fake_get)),
        patch("server.media_hub.routes_video.resolve_video_ytdlp", new=AsyncMock(return_value=None)),
    ):
        resp = TestClient(app_ext).get(f"/api/v1/video/resolve?id={vid}")
        assert resp.status_code == 200
        body = resp.json()
        assert body["source_tier"] == "extension"
        assert body["stream_url"] == "https://ext.example.org/stream.mp4"
        assert body["sponsor_segments"][0]["category"] == "sponsor"
        assert body["dearrow"]["title"] == "Clean Title"
        assert body["ryd"]["dislikes"] == 5

    # 2) yt-dlp wins when extension misses
    app_no_ext, _, _ = _build_test_app(tmp_path)
    ytdlp_payload = {
        "url": "https://ytdlp.example.org/adaptive.m3u8",
        "mime_type": "application/x-mpegURL",
        "title": "YTDLP Title",
        "channel_name": "YTDLP Ch",
        "duration_ms": 60000,
        "formats": [{"format_id": "22"}],
        "audio_tracks": [{"format_id": "140", "is_original": True}],
        "subtitles": [],
        "chapters": [{"title": "Ch1", "start_sec": 0, "end_sec": 60}],
        "is_live": False,
    }
    with (
        patch("server.media_hub.routes_video.httpx.AsyncClient.get", new=AsyncMock(side_effect=fake_get)),
        patch("server.media_hub.routes_video.resolve_video_ytdlp", new=AsyncMock(return_value=ytdlp_payload)),
    ):
        resp = TestClient(app_no_ext).get(f"/api/v1/video/resolve?id={vid}")
        assert resp.status_code == 200
        body = resp.json()
        assert body["source_tier"] == "ytdlp"
        assert body["title"] == "YTDLP Title"
        assert len(body["audio_tracks"]) == 1
        assert len(body["chapters"]) == 1

    # 3) Piped wins when both extension and yt-dlp miss
    with (
        patch("server.media_hub.routes_video.httpx.AsyncClient.get", new=AsyncMock(side_effect=fake_get)),
        patch("server.media_hub.routes_video.resolve_video_ytdlp", new=AsyncMock(return_value=None)),
    ):
        resp = TestClient(app_no_ext).get(f"/api/v1/video/resolve?id={vid}")
        assert resp.status_code == 200
        body = resp.json()
        assert body["source_tier"] == "piped"
        assert body["stream_url"] == "https://piped.example.org/master.m3u8"


def test_sponsorblock_9cat_dearrow_ryd_caching() -> None:
    clear_enhancement_caches()
    calls: list[str] = []

    class _FakeClient:
        async def get(self, url: str) -> MagicMock:
            calls.append(url)
            if "skipSegments" in url:
                return _fake_response(200, [{"category": "filler", "segment": [1, 5], "UUID": "f1"}])
            if "branding" in url:
                return _fake_response(200, {"titles": [{"title": "No Clickbait", "original": False, "votes": 2}]})
            if "returnyoutubedislikeapi" in url:
                return _fake_response(200, {"likes": 42, "dislikes": 3, "rating": 4.7, "viewCount": 900})
            return _fake_response(404, {})

    async def _run() -> None:
        client: Any = _FakeClient()
        sb1 = await fetch_sponsor_segments(client, "abc123def45")
        sb2 = await fetch_sponsor_segments(client, "abc123def45")
        assert sb1 == sb2 and sb1[0]["category"] == "filler"
        sb_url = calls[0]
        for cat in ALL_SPONSORBLOCK_CATEGORIES:
            assert cat in sb_url
        assert len(ALL_SPONSORBLOCK_CATEGORIES) == 9

        da1 = await fetch_dearrow(client, "abc123def45")
        da2 = await fetch_dearrow(client, "abc123def45")
        assert da1["title"] == "No Clickbait" and da2 == da1

        ryd1 = await fetch_ryd(client, "abc123def45")
        ryd2 = await fetch_ryd(client, "abc123def45")
        assert ryd1["likes"] == 42 and ryd2 == ryd1

        assert len(calls) == 3

    asyncio.run(_run())


def test_signed_runtime_config_and_health(tmp_path: Path) -> None:
    app, _, _ = _build_test_app(tmp_path, options={"bgutil_pot_base_url": "http://127.0.0.1:4416"})
    client = TestClient(app)
    resp = client.get("/api/v1/video/config")
    assert resp.status_code == 200
    body = resp.json()
    expected_sha = hashlib.sha256(
        json.dumps(body["config"], sort_keys=True, separators=(",", ":")).encode("utf-8")
    ).hexdigest()
    assert body["sha256"] == expected_sha
    assert body["pot_provider_configured"] is True
    client_ids = [c["id"] for c in body["config"]["clients"]]
    assert client_ids == ["TVHTML5", "IOS", "ANDROID_VR", "WEB_REMIX", "WEB"]

    health = client.get("/api/v1/video/health")
    assert health.status_code == 200
    assert health.json()["config_sha256"] == expected_sha
    assert len(health.json()["sponsorblock_categories"]) == 9


def test_auth_sync_and_ecosystem_bootstrap_redaction(tmp_path: Path) -> None:
    admin_app, state, events = _build_test_app(tmp_path, principal=_make_principal(user_id="admin1", role="owner"))
    admin_client = TestClient(admin_app)

    save = admin_client.post(
        "/api/v1/video/auth/sync",
        json={
            "oauth_json": {"token": "oauth_tok"},
            "access_token": "ya29.secret_access",
            "refresh_token": "1//secret_refresh",
            "expires_at": 1999999999,
            "client_id": "cid-123",
            "account_name": "Fabian",
            "account_email": "user@example.org",
        },
    )
    assert save.status_code == 200
    assert save.json()["configured"] is True
    assert "access_token" not in save.json()
    assert events and events[-1][0] == "video_auth_updated"

    # Masked GET by default even for admin
    masked = admin_client.get("/api/v1/video/auth/sync")
    assert masked.status_code == 200
    assert "access_token" not in masked.json()

    # Admin with include_secrets=true gets full OAuth credentials
    full_admin = admin_client.get("/api/v1/video/auth/sync?include_secrets=true")
    assert full_admin.status_code == 200
    assert full_admin.json()["access_token"] == "ya29.secret_access"
    assert full_admin.json()["refresh_token"] == "1//secret_refresh"
    assert full_admin.json()["client_id"] == "cid-123"

    boot_admin = admin_client.get("/api/v1/ecosystem/bootstrap?include_secrets=true")
    assert boot_admin.status_code == 200
    yt_admin = boot_admin.json()["youtube"]
    assert yt_admin["configured"] is True
    assert yt_admin["account_name"] == "Fabian"
    assert yt_admin["access_token"] == "ya29.secret_access"

    # Non-admin MUST NOT receive secrets even when requesting include_secrets=true
    user_app = FastAPI()
    regular = _make_principal(user_id="member1", role="user")
    user_app.include_router(build_video_router(state, lambda: regular))
    user_app.include_router(build_ecosystem_router(state, lambda: regular))
    user_client = TestClient(user_app)

    yt_sync_user = user_client.get("/api/v1/video/auth/sync?include_secrets=true").json()
    assert yt_sync_user["configured"] is True
    assert "access_token" not in yt_sync_user
    assert "refresh_token" not in yt_sync_user

    boot_user = user_client.get("/api/v1/ecosystem/bootstrap?include_secrets=true").json()
    assert boot_user["youtube"]["configured"] is True
    assert "access_token" not in boot_user["youtube"]

    # Delete clears session and emits event
    deleted = admin_client.delete("/api/v1/video/auth/sync")
    assert deleted.status_code == 200
    assert deleted.json()["deleted"] is True
    assert events[-1][0] == "video_auth_updated"
    assert events[-1][1]["action"] == "deleted"


def test_library_and_settings_round_trip(tmp_path: Path, monkeypatch: Any) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    app, _, _ = _build_test_app(tmp_path, principal=_make_principal(user_id="u_alice", role="owner"))
    client = TestClient(app)

    put_lib = client.put(
        "/api/v1/video/library",
        json={
            "subscriptions": [{"channel_id": "UC123", "name": "Tech"}],
            "watch_later": ["dQw4w9WgXcQ"],
            "bookmarks": [{"video_id": "dQw4w9WgXcQ", "timestamp_sec": 42, "label": "Drop"}],
        },
    )
    assert put_lib.status_code == 200
    get_lib = client.get("/api/v1/video/library")
    assert get_lib.status_code == 200
    assert get_lib.json()["subscriptions"][0]["channel_id"] == "UC123"
    assert get_lib.json()["bookmarks"][0]["timestamp_sec"] == 42
    assert get_lib.json()["playlists"] == []

    # Shared scope is isolated from per-user scope
    shared_lib = client.get("/api/v1/video/library?shared=true")
    assert shared_lib.json()["subscriptions"] == []

    put_cfg = client.put(
        "/api/v1/video/settings",
        json={"dearrow_enabled": True, "sponsorblock_enabled": True, "preferred_max_height": 2160},
    )
    assert put_cfg.status_code == 200
    get_cfg = client.get("/api/v1/video/settings")
    assert get_cfg.status_code == 200
    assert get_cfg.json()["settings"]["dearrow_enabled"] is True
    assert get_cfg.json()["settings"]["preferred_max_height"] == 2160
