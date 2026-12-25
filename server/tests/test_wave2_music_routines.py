# SPDX-License-Identifier: GPL-3.0-only
"""Wave 2 contract tests: Music/Playback, Audio Extensions, and Routine Studio fleet sync."""

from __future__ import annotations

import asyncio
import json
import os
import shutil
from pathlib import Path
from types import SimpleNamespace
from typing import Any
from unittest.mock import AsyncMock, MagicMock, patch

from aiohttp import web
from aiohttp.test_utils import TestClient as AiohttpTestClient
from aiohttp.test_utils import TestServer as AiohttpTestServer
from fastapi import FastAPI
from fastapi.testclient import TestClient

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-wave2-tests-only")

from server.hermes_hub import routes_routines as hermes_routines_mod
from server.hermes_hub.music_extensions_runtime import _exec_sandbox
from server.media_hub.auth import AuthPrincipal
from server.media_hub.lyrics_sources import translate_lyrics_batch
from server.media_hub.routes_library import build_library_router
from server.media_hub.routes_music_pro import build_music_pro_router
from server.media_hub.routes_playback import build_playback_router
from server.media_hub.scrobbler import (
    ScrobbleQueue,
    ScrobbleTrack,
    submit_listenbrainz_listen,
    submit_listenbrainz_now_playing,
)
from server.media_hub.vault import ProviderVault

REPO_ROOT = Path(__file__).resolve().parents[2]
HAS_NODE = shutil.which("node") is not None


class _FakeBus:
    def __init__(self) -> None:
        self.events: list[tuple[str, dict[str, Any]]] = []

    async def broadcast(self, event: str, payload: dict[str, Any]) -> None:
        self.events.append((event, payload))


class _FakeCache:
    def __init__(self) -> None:
        self.liked: dict[str, dict[str, Any]] = {}
        self.plays: list[dict[str, Any]] = []
        self.streams: dict[str, dict[str, Any]] = {}

    async def set_liked(self, track: dict[str, Any], liked: bool) -> str:
        key = str(track.get("track_id") or track.get("id") or track.get("title") or "k")
        if liked:
            self.liked[key] = dict(track)
        else:
            self.liked.pop(key, None)
        return key

    async def get_liked_and_frequent(self) -> dict[str, list[dict[str, Any]]]:
        return {"liked": list(self.liked.values()), "frequent": list(self.plays)}

    async def record_play(self, track: dict[str, Any], provider: str = "", quality: str = "", stream_url: str = "") -> str:
        self.plays.append({"track": track, "provider": provider, "quality": quality, "url": stream_url})
        return str(track.get("id") or track.get("title") or "k")

    async def cache_stream(self, canonical_key: str, **kwargs: Any) -> None:
        self.streams[canonical_key] = dict(kwargs)

    async def get_cached_stream(self, canonical_key: str) -> dict[str, Any] | None:
        return self.streams.get(canonical_key)

    def schedule_precache(self, *_args: Any, **_kwargs: Any) -> None:
        return None


class _FakeUserState:
    def __init__(self, user_id: str, role: str) -> None:
        self.user_id = user_id
        self.role = role
        self.queue: list[dict[str, Any]] = []
        self.is_playing = False
        self.volume = 0.8
        self.active_cast_target = "browser"

    def to_dict(self) -> dict[str, Any]:
        return {"user_id": self.user_id, "role": self.role, "queue": self.queue}


class _FakeUsers:
    def __init__(self) -> None:
        self.store: dict[str, _FakeUserState] = {}

    async def get_state(self, user_id: str, role: str = "user") -> _FakeUserState:
        return self.store.setdefault(user_id, _FakeUserState(user_id, role))

    async def persist_state(self, st: _FakeUserState) -> None:
        self.store[st.user_id] = st


class _FakeExtensions:
    def __init__(self, hook_fn: Any = None) -> None:
        self._hook_fn = hook_fn

    def call_ordered(self, hook: str, payload: dict[str, Any]) -> dict[str, Any] | None:
        return self._hook_fn(hook, payload) if self._hook_fn else None

    def call_additive(self, hook: str, payload: dict[str, Any]) -> list[dict[str, Any]]:
        ans = self.call_ordered(hook, payload)
        return [ans] if ans else []

    def emit_event(self, *_args: Any, **_kwargs: Any) -> None:
        return None


def _build_media_state(tmp_path: Path, *, ext_hook: Any = None) -> SimpleNamespace:
    vault = ProviderVault(tmp_path / "vault.enc", b"wave2-secret-bytes-123456")
    return SimpleNamespace(
        options={},
        ui_prefs={},
        vault=vault,
        ws_bus=_FakeBus(),
        cache=_FakeCache(),
        users=_FakeUsers(),
        extensions=_FakeExtensions(ext_hook),
        scrobble_queue=ScrobbleQueue(tmp_path),
        sync_revision=SimpleNamespace(bump=lambda _r: 1, revision=1, updated_at=0, status=lambda: {"revision": 1}),
        audio=SimpleNamespace(default_format="mp3", stream_pulse_audio=lambda _f: iter([b"PULSE"])),
    )


def _mock_resp(status_code: int = 200, json_data: Any = None) -> MagicMock:
    r = MagicMock()
    r.status_code = status_code
    r.json.return_value = json_data if json_data is not None else {}
    r.content = b"{}" if json_data is not None else b""
    r.headers = {}
    r.raise_for_status = MagicMock()
    return r


def test_music_playback_likes_queue_lyrics_translate_meaning_scrobble(tmp_path: Path) -> None:
    def ext_hook(hook: str, _payload: dict[str, Any]) -> dict[str, Any] | None:
        if hook in ("audio-source", "download-source"):
            return {
                "extension_id": "test.music",
                "result": {
                    "url": "https://cdn.example.org/track.flac",
                    "codec": "flac",
                    "bitrate": 1411,
                    "quality": "lossless",
                },
            }
        return None

    state = _build_media_state(tmp_path, ext_hook=ext_hook)
    state.vault.set_secret("listenbrainz", "lb-token-xyz")
    principal = AuthPrincipal(user_id="bob", role="owner")
    app = FastAPI()
    app.include_router(build_playback_router(state, lambda: principal))
    app.include_router(build_library_router(state, lambda: principal, lambda: principal))
    app.include_router(build_music_pro_router(state, lambda: principal))
    client = TestClient(app)

    with patch("server.media_hub.routes_playback.resolve_waterfall_async", new=AsyncMock(return_value=None)):
        r_redir = client.get(
            "/api/v1/playback/stream?track_id=t1&source=spotify&quality_kbps=320&redirect=true",
            follow_redirects=False,
        )
        assert r_redir.status_code == 302
        assert r_redir.headers["location"] == "https://cdn.example.org/track.flac"

        mock_stream = MagicMock()
        mock_stream.status_code = 200
        mock_stream.headers = {"content-type": "audio/flac"}

        async def _aiter(chunk_size: int = 65536):
            yield b"FLACBYTES"

        mock_stream.aiter_bytes = _aiter
        mock_stream.aclose = AsyncMock()
        with patch("server.media_hub.routes_playback.httpx.AsyncClient.send", new=AsyncMock(return_value=mock_stream)):
            r_audio = client.get("/api/v1/audio/stream?track_id=t1")
            assert r_audio.status_code == 200
            assert r_audio.content == b"FLACBYTES"

    assert client.post("/api/v1/user/like", json={"track_id": "trk_1", "title": "Song 1"}).status_code == 200
    assert client.post("/api/v1/user/like", json={"id": "trk_2", "title": "Song 2"}).status_code == 200
    liked = client.get("/api/v1/user/liked")
    assert liked.status_code == 200 and len(liked.json()["items"]) == 2

    q1 = client.post("/api/v1/user/queue", json=[{"id": "1"}, {"id": "2"}])
    assert q1.status_code == 200 and q1.json()["queue_length"] == 2
    q2 = client.post("/api/v1/user/queue", json={"items": [{"id": "3"}]})
    assert q2.status_code == 200 and q2.json()["queue_length"] == 1

    dl = client.post("/api/v1/resolve/download", json={"title": "Echo", "artist": "Artist", "quality": "flac"})
    assert dl.status_code == 200
    assert dl.json()["download_descriptor"]["codec"] == "flac"
    assert dl.json()["download_descriptor"]["tag_embed"]["strategy"] == "flac_vorbis"

    tr_fb = client.post("/api/v1/resolve/lyrics/translate", json={"lines": ["Hallo Welt"], "target_lang": "en"})
    assert tr_fb.status_code == 200 and tr_fb.json()["fallback"] is True
    with patch(
        "server.media_hub.lyrics_sources.httpx.AsyncClient.post",
        new=AsyncMock(return_value=_mock_resp(200, json_data={"choices": [{"message": {"content": '["Hello World"]'}}]})),
    ):
        tr_ok = asyncio.run(translate_lyrics_batch(["Hallo Welt"], "en", omniroute_url="https://omni.example.org/v1", api_key="k"))
        assert tr_ok["translated"] is True and tr_ok["lines"] == ["Hello World"]

    with patch(
        "server.media_hub.routes_music_pro.fetch_song_meaning",
        new=AsyncMock(return_value={"found": False, "title": "Echo", "annotations": []}),
    ):
        mn = client.get("/api/v1/resolve/meaning?title=Echo&artist=Artist")
        assert mn.status_code == 200 and mn.json()["title"] == "Echo"

    assert client.get("/api/v1/scrobble/status").json()["listenbrainz_configured"] is True
    with patch("server.media_hub.scrobbler.httpx.AsyncClient.post", new=AsyncMock(return_value=_mock_resp(200, json_data={"status": "ok"}))):
        np_r = client.post("/api/v1/scrobble/now-playing", json={"title": "Echo", "artist": "Artist", "duration_sec": 180})
        assert np_r.status_code == 200 and np_r.json()["listenbrainz"] is True
        sb_r = client.post(
            "/api/v1/scrobble/submit",
            json={"title": "Echo", "artist": "Artist", "duration_sec": 180, "listened_sec": 120},
        )
        assert sb_r.status_code == 200 and sb_r.json()["listenbrainz"] is True
        assert asyncio.run(submit_listenbrainz_now_playing(ScrobbleTrack("A", "B"), token="t")) is True
        assert asyncio.run(submit_listenbrainz_listen(ScrobbleTrack("A", "B"), token="t")) is True


def test_audio_extension_scripts_exist_and_run_in_sandbox() -> None:
    index_path = REPO_ROOT / "plugins" / "audio-extensions" / "index.json"
    data = json.loads(index_path.read_text(encoding="utf-8"))
    exts = data["extensions"]
    assert len(exts) >= 6
    for entry in exts:
        script_rel = entry.get("script")
        assert script_rel, f"Missing script field on {entry['id']}"
        script_file = index_path.parent / script_rel
        assert script_file.is_file(), f"Missing script file {script_file}"
        code = script_file.read_text(encoding="utf-8")
        assert "GPL-3.0-only" in code
        assert "module.exports" in code
        if HAS_NODE:
            manifest = {"id": entry["id"], "name": entry["name"], "main": script_file.name, "actions": []}
            res = asyncio.run(_exec_sandbox(manifest, code, "describe", {}, {}, {}, "en"))
            assert res["ok"] is True, f"Sandbox failed for {entry['id']}: {res}"
            assert res["result"]["id"] == entry["id"]


def test_hermes_routine_studio_sync_generate_and_trigger(tmp_path: Path, monkeypatch: Any) -> None:
    monkeypatch.setattr(hermes_routines_mod, "DATA_DIR", str(tmp_path))
    monkeypatch.setattr(hermes_routines_mod, "_require_uid", lambda _req: "owner1")
    monkeypatch.delenv("OMNIROUTE_URL", raising=False)

    from server.hermes_hub import routines_routes as base_routines_mod

    monkeypatch.setattr(base_routines_mod, "DATA_DIR", str(tmp_path))
    monkeypatch.setattr(base_routines_mod, "ROUTINES_FILE_CANDIDATES", [str(tmp_path / "learned_routines.json")])

    async def _run() -> None:
        app = web.Application()
        app.router.add_routes(hermes_routines_mod.routine_studio_routes)
        async with AiohttpTestClient(AiohttpTestServer(app)) as client:
            r_get = await client.get("/api/v1/launcher/routines/sync")
            assert r_get.status == 200
            d_get = await r_get.json()
            assert d_get["ok"] is True and d_get["revision"] == 1

            r_gen = await client.post("/api/v1/launcher/routines/generate", json={"prompt": "Starte meinen Kino Abend"})
            assert r_gen.status == 200
            d_gen = await r_gen.json()
            assert d_gen["fallback"] is True
            routine = d_gen["routine"]
            assert routine["name"] == "Cinema Evening"

            r_put = await client.put(
                "/api/v1/launcher/routines/sync",
                json={"device_id": "tv1", "routines": [routine]},
            )
            assert r_put.status == 200
            d_put = await r_put.json()
            assert d_put["revision"] == 2 and d_put["count"] == 1

            r_dry = await client.post(
                "/api/v1/launcher/routines/trigger",
                json={"routine_id": routine["routine_id"], "dry_run": True},
            )
            assert r_dry.status == 200 and (await r_dry.json())["status"] == "dry_run"

            r_trig = await client.post(
                "/api/v1/launcher/routines/trigger",
                json={"routine_id": routine["routine_id"]},
            )
            assert r_trig.status == 200 and (await r_trig.json())["status"] == "triggered"

            r_miss = await client.post("/api/v1/launcher/routines/trigger", json={"routine_id": "does_not_exist"})
            assert r_miss.status == 404

    asyncio.run(_run())
