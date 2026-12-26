# SPDX-License-Identifier: GPL-3.0-only
"""Wave 2B tests: Music REST contracts, extended lyrics, ListenBrainz, AI DJ/Ask Music, QuickJS plugins & Routine Fleet Sync."""

from __future__ import annotations

import asyncio
import base64
import json
import os
import subprocess
from datetime import UTC, datetime
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

os.environ.setdefault("HUB_SESSION_SECRET", "test-session-secret-wave2b-only")

import httpx
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from fastapi import FastAPI
from fastapi.testclient import TestClient as FastApiTestClient

from server.hermes_hub.routes_routines import (
    generate_automation_rule_fallback,
    register_routine_routes,
)
from server.media_hub.audio_pipeline import AudioPipeline
from server.media_hub.auth import AuthPrincipal
from server.media_hub.cache import MediaCacheService
from server.media_hub.db import DatabaseManager
from server.media_hub.extensions.host_bindings import ExtensionHostContext
from server.media_hub.extensions.manifest import ActionDecl, NormalizedManifest
from server.media_hub.extensions.sandbox import ExtensionRuntime
from server.media_hub.listening_stats import ListeningStatsService
from server.media_hub.lossless_sources import inspect_lossless_manifest
from server.media_hub.lyrics_sources import (
    betterlyrics_fetch,
    detect_duet_lane,
    kugou_fetch,
    lrcred_fetch,
    lyricsplus_fetch,
    parse_lrc,
    parse_ruby_annotations,
    parse_ttml,
    paxsenix_ttml_fetch,
    translate_lyrics_batch,
)
from server.media_hub.music_ai_pro import generate_ai_dj_commentary
from server.media_hub.queue_history import (
    ContentFilterStore,
    QueueHistoryStore,
    SleepTimerStore,
)
from server.media_hub.routes_library import build_library_router
from server.media_hub.routes_music_pro import build_music_pro_router
from server.media_hub.routes_playback import build_playback_router
from server.media_hub.scrobbler import (
    ScrobbleQueue,
    ScrobbleTrack,
    submit_listenbrainz_now_playing,
    submit_listenbrainz_scrobble,
)
from server.media_hub.sync_revision import SyncRevisionTracker
from server.media_hub.users import UserStateManager

REPO_ROOT = Path(__file__).resolve().parent.parent.parent


def _build_media_test_app(tmp_path: Path, ext_ans: dict | None = None) -> tuple[FastAPI, SimpleNamespace]:
    db = DatabaseManager(tmp_path / "media.db")
    asyncio.run(db.initialize())
    cache = MediaCacheService(db)
    users = UserStateManager(db)

    class _FakeExts:
        def call_ordered(self, hook: str, _payload: dict) -> dict | None:
            return ext_ans if hook in ("audio-source", "download-source") else None

        def call_additive(self, _hook: str, _payload: dict) -> list:
            return []

        def emit_event(self, _ev: str, _payload: dict) -> None:
            return None

        def active_ui_look(self) -> dict:
            return {}

    audio = AudioPipeline(default_format="flac")

    async def _fake_pulse(_fmt: str | None = None):
        yield b"PULSE_FLAC_CHUNK"

    audio.stream_pulse_audio = _fake_pulse  # type: ignore[method-assign]
    state = SimpleNamespace(
        db=db, cache=cache, users=users, extensions=_FakeExts(), audio=audio,
        ui_prefs={"monochrome_enabled": False, "jiosaavn_enabled": False, "prefer_lossless": True},
        options={}, vault={}, listening_stats=ListeningStatsService(tmp_path),
        queue_history=QueueHistoryStore(tmp_path), content_filter=ContentFilterStore(tmp_path),
        sleep_timers=SleepTimerStore(), scrobble_queue=ScrobbleQueue(tmp_path),
        sync_revision=SyncRevisionTracker(tmp_path), lyrics_offsets=SimpleNamespace(snapshot=lambda: {}),
        user_likes_path=tmp_path / "user_library_likes.json", playback_state=lambda: {"state": "playing"},
    )
    principal = AuthPrincipal(user_id="user_alpha", role="owner", provider="local", account_handle="alpha")
    app = FastAPI()
    app.include_router(build_playback_router(state, lambda: principal))
    app.include_router(build_library_router(state, lambda: principal, lambda: principal))
    app.include_router(build_music_pro_router(state, lambda: principal))
    return app, state


def test_playback_stream_ssrf_range_and_audio_stream_routing(tmp_path: Path) -> None:
    ext = {"extension_id": "test.src", "result": {"url": "https://cdn.example.org/track.flac", "codec": "flac", "bitrate": 1411}}
    app, _state = _build_media_test_app(tmp_path, ext_ans=ext)
    client = FastApiTestClient(app)

    # SSRF guard blocks loopback and RFC1918 targets
    for bad in ("http://127.0.0.1:8080/x.mp3", "http://localhost/x.mp3", "http://10.0.0.5/x.mp3"):
        r_bad = client.get("/api/v1/playback/stream", params={"url": bad})
        assert r_bad.status_code == 400

    # Mock upstream Range response
    async def _fake_stream(url: str, request):
        from fastapi.responses import Response

        rng = request.headers.get("range", "")
        if rng:
            return Response(b"01234567", status_code=206, media_type="audio/flac", headers={"content-range": "bytes 0-7/100", "accept-ranges": "bytes"})
        return Response(b"FULL_AUDIO", status_code=200, media_type="audio/flac", headers={"accept-ranges": "bytes"})

    with patch("server.media_hub.routes_playback._proxy_resolved_url", side_effect=_fake_stream):
        r_range = client.get("/api/v1/playback/stream", params={"track_id": "trk1", "bitrate": "320"}, headers={"Range": "bytes=0-7"})
        assert r_range.status_code == 206
        assert r_range.headers["content-range"] == "bytes 0-7/100"
        assert r_range.content == b"01234567"

        # /api/v1/audio/stream WITH track_id routes to track resolution (NOT PulseAudio)
        r_audio_track = client.get("/api/v1/audio/stream", params={"track_id": "trk1"})
        assert r_audio_track.status_code == 200
        assert r_audio_track.content == b"FULL_AUDIO"

    # /api/v1/audio/stream WITHOUT track_id preserves PulseAudio stream
    r_pulse = client.get("/api/v1/audio/stream")
    assert r_pulse.status_code == 200
    assert r_pulse.content == b"PULSE_FLAC_CHUNK"


def test_likes_queue_and_download_remux_tag_pipeline(tmp_path: Path) -> None:
    ext = {
        "extension_id": "monochrome",
        "result": {"url": "https://cdn.example.org/master.mpd", "codec": "alac", "bitrate": 1411, "lossless": True},
    }
    app, _state = _build_media_test_app(tmp_path, ext_ans=ext)
    client = FastApiTestClient(app)

    # Canonical likes contract: body track_id+liked AND id+?liked=...
    r1 = client.post("/api/v1/user/like", json={"track_id": "t_one", "title": "Alpha", "artist": "Beta", "liked": True})
    assert r1.status_code == 200 and r1.json()["liked"] is True
    r2 = client.post("/api/v1/user/like?liked=true", json={"id": "t_two", "title": "Gamma", "artist": "Delta"})
    assert r2.status_code == 200 and r2.json()["liked"] is True
    listed = client.get("/api/v1/user/likes").json()
    assert listed["count"] >= 2
    r_unlike = client.post("/api/v1/user/like", json={"track_id": "t_one", "title": "Alpha", "artist": "Beta", "liked": False})
    assert r_unlike.json()["liked"] is False
    assert all(it.get("track_id") != "t_one" for it in client.get("/api/v1/user/likes").json()["items"])

    # Queue accepts BOTH top-level array AND {"items": [...]}
    q_arr = client.post("/api/v1/user/queue", json=[{"id": "q1", "title": "One"}, {"id": "q2", "title": "Two"}])
    assert q_arr.status_code == 200 and q_arr.json()["queue_length"] == 2
    q_obj = client.post("/api/v1/user/queue", json={"items": [{"id": "q3", "title": "Three"}]})
    assert q_obj.status_code == 200 and q_obj.json()["queue_length"] == 1

    # Download pipeline: DASH -> FLAC remux + ID3/Vorbis/MP4 embedded lyrics/artwork tags
    dl = client.post(
        "/api/v1/resolve/download",
        json={
            "title": "Skyline",
            "artist": "Synthwave",
            "album": "Night Drive",
            "quality": "flac",
            "artwork_url": "https://cdn.example.org/cover.jpg",
            "lyrics_lines": [{"start_ms": 1000, "original": "Driving through the neon lights"}],
        },
    )
    assert dl.status_code == 200
    body = dl.json()
    assert body["lossless"] is True
    assert body["remux_pipeline"]["mode"] == "dash_to_flac"
    assert "-c:a" in body["remux_pipeline"]["ffmpeg_args"] and "flac" in body["remux_pipeline"]["ffmpeg_args"]
    tags = body["tag_pipeline"]
    assert tags["id3"]["USLT"] and tags["id3"]["SYLT"] and tags["id3"]["APIC"]["url"].endswith("cover.jpg")
    assert tags["vorbis"]["LYRICS"] and tags["vorbis"]["PICTURE"]
    assert tags["mp4"]["\u00a9lyr"]

    meta = inspect_lossless_manifest({"manifestMimeType": "application/dash+xml", "url": "https://cdn.example.org/a.mpd"})
    assert meta["needs_remux"] is True and meta["container"] == "mpd"


def test_extended_lyrics_ttml_ruby_duet_providers_and_translation() -> None:
    clean, ruby = parse_ruby_annotations("東京《とうきょう》と<ruby>夢<rt>ゆめ</rt></ruby>")
    assert clean == "東京と夢" and len(ruby) == 2

    lane_v2, txt_v2 = detect_duet_lane("v2: Singing together")
    assert lane_v2 == "secondary" and txt_v2 == "Singing together"
    lane_bg, _ = detect_duet_lane("(ooh yeah)")
    assert lane_bg == "background"

    lrc_lines = parse_lrc("[00:01.00]v2: 漢字《かんじ》\n[00:04.00](echo)")
    assert lrc_lines[0]["lane"] == "secondary" and lrc_lines[0]["ruby"][0]["reading"] == "かんじ"
    assert lrc_lines[1]["lane"] == "background"

    ttml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
      <body><div>
        <p begin="00:01.000" end="00:04.000" ttm:agent="v1">
          <span begin="00:01.000" end="00:02.000">Hello</span>
          <span begin="00:02.000" end="00:03.500">world</span>
          <span ttm:role="x-bg">(echo)</span>
        </p>
        <p begin="00:05.000" end="00:08.000" ttm:agent="v2">Duets shine</p>
      </div></body></tt>"""
    ttml_lines = parse_ttml(ttml)
    assert len(ttml_lines) == 2
    assert len(ttml_lines[0]["syllables"]) == 2
    assert ttml_lines[0]["background"] == "(echo)"
    assert ttml_lines[1]["lane"] == "secondary"

    # Mock all 5 new clean-room providers + OmniRoute & LibreTranslate batch translation
    def _handler(req: httpx.Request) -> httpx.Response:
        u = str(req.url)
        if "/v2/lyrics/get" in u:
            return httpx.Response(200, json={"lyrics": [{"time": 1000, "duration": 2000, "text": "Plus line", "element": {"singer": "v2"}, "syllabus": [{"time": 1000, "duration": 500, "text": "Plus"}]}]})
        if "/getLyrics" in u:
            return httpx.Response(200, json={"ttml": ttml})
        if "/apple-music/lyrics" in u:
            return httpx.Response(200, text=ttml, headers={"content-type": "application/xml"})
        if "lyrics.kugou.com/search" in u:
            return httpx.Response(200, json={"candidates": [{"id": "1", "accesskey": "abc"}]})
        if "lyrics.kugou.com/download" in u:
            return httpx.Response(200, json={"content": base64.b64encode(b"[00:02.00]Kugou line").decode("ascii")})
        if "/api/lyrics" in u:
            return httpx.Response(200, json={"lrc": "[00:03.00]LrcRed line"})
        if "/chat/completions" in u:
            return httpx.Response(200, json={"choices": [{"message": {"content": '["Hallo Welt", "Zweite Zeile"]'}}]})
        if "/translate" in u:
            return httpx.Response(200, json={"translatedText": ["Hola mundo"]})
        return httpx.Response(404)

    async def _run_all() -> None:
        async with httpx.AsyncClient(transport=httpx.MockTransport(_handler)) as http:
            lp = await lyricsplus_fetch("Song", "Art", client=http)
            assert lp and lp["provider"] == "lyricsplus" and lp["lines"][0]["lane"] == "secondary"
            bl = await betterlyrics_fetch("Song", "Art", client=http)
            assert bl and bl["provider"] == "betterlyrics" and len(bl["lines"]) == 2
            px = await paxsenix_ttml_fetch("Song", "Art", client=http)
            assert px and px["provider"] == "paxsenix_ttml" and len(px["lines"]) == 2
            kg = await kugou_fetch("Song", "Art", client=http)
            assert kg and kg["provider"] == "kugou" and kg["lines"][0]["original"] == "Kugou line"
            lr = await lrcred_fetch("Song", "Art", client=http)
            assert lr and lr["provider"] == "lrcred" and lr["lines"][0]["original"] == "LrcRed line"

            tr_omni = await translate_lyrics_batch(["Hello world", "Second line"], "de", omniroute_url="https://ai.example.org/v1", client=http)
            assert tr_omni["translated"] is True and tr_omni["provider"] == "omniroute" and tr_omni["lines"][0] == "Hallo Welt"
            with patch.dict(os.environ, {"OMNIROUTE_URL": "", "OMNIROUTE_API_KEY": "", "LIBRETRANSLATE_URL": ""}):
                tr_lt = await translate_lyrics_batch(["Hello world"], "es", libretranslate_url="https://lt.example.org", client=http)
                assert tr_lt["translated"] is True and tr_lt["provider"] == "libretranslate" and tr_lt["lines"] == ["Hola mundo"]
                tr_off = await translate_lyrics_batch(["Offline line"], "de", omniroute_url="", libretranslate_url="")
                assert tr_off["fallback"] is True and tr_off["lines"] == ["Offline line"]

    asyncio.run(_run_all())


def test_listenbrainz_queue_replay_ask_music_and_ai_dj(tmp_path: Path) -> None:
    q = ScrobbleQueue(tmp_path)
    q.enqueue(ScrobbleTrack("Track LFM", "Artist 1", duration_sec=200), target="lastfm")
    q.enqueue(ScrobbleTrack("Track LB", "Artist 2", duration_sec=210), target="listenbrainz")
    assert q.pending_count == 2
    assert q.pending_count_for("lastfm") == 1 and q.pending_count_for("listenbrainz") == 1

    seen_payloads: list[dict] = []

    def _lb_handler(req: httpx.Request) -> httpx.Response:
        seen_payloads.append(json.loads(req.content.decode("utf-8")))
        assert req.headers.get("Authorization") == "Token lb_tok_123"
        return httpx.Response(200, json={"status": "ok"})

    async def _run_lb() -> None:
        async with httpx.AsyncClient(transport=httpx.MockTransport(_lb_handler)) as http:
            assert await submit_listenbrainz_now_playing(ScrobbleTrack("Now", "Art", duration_sec=180), token="lb_tok_123", client=http)
            assert await submit_listenbrainz_scrobble(ScrobbleTrack("Done", "Art", duration_sec=180), token="lb_tok_123", client=http)
            flushed = await q.flush_listenbrainz(token="lb_tok_123", client=http)
            assert flushed == 1

    asyncio.run(_run_lb())
    assert q.pending_count_for("listenbrainz") == 0
    assert q.pending_count_for("lastfm") == 1
    assert any(p.get("listen_type") == "import" for p in seen_payloads)

    # Replay, Ask Music, and AI DJ endpoints
    app, state = _build_media_test_app(tmp_path)
    ts_2026 = datetime(2026, 6, 15, 21, 0, tzinfo=UTC).timestamp()
    state.listening_stats.record(track_id="s1", title="Neon", artist="Pulse", album="Glow", listened_sec=240, played_at=ts_2026)
    state.listening_stats.record(track_id="s1", title="Neon", artist="Pulse", album="Glow", listened_sec=240, played_at=ts_2026 + 86400)
    client = FastApiTestClient(app)

    replay = client.get("/api/v1/stats/replay", params={"year": 2026}).json()
    assert replay["year"] == 2026 and replay["play_count"] == 2 and replay["longest_streak_days"] == 2
    assert replay["top_artists"][0]["artist"] == "Pulse"

    with patch.dict(os.environ, {"OMNIROUTE_URL": "", "OMNIROUTE_API_KEY": "", "AI_DJ_TTS_URL": "", "TTS_ENDPOINT_URL": ""}):
        ask = client.post("/api/v1/music/ask", json={"prompt": "Build a late night synth mix", "create_playlist": True}).json()
        assert ask["ok"] is True and ask["answer"]

        dj = client.post(
            "/api/v1/music/ai-dj/commentary",
            json={"current_track": {"title": "Neon", "artist": "Pulse"}, "next_track": {"title": "Dawn", "artist": "Wave"}, "include_tts": False},
        ).json()
        assert dj["ok"] is True and "Neon" in dj["script"] and dj["tts_available"] is False

    # Verify AI DJ TTS audio synthesis via mocked HTTP client
    def _tts_handler(_req: httpx.Request) -> httpx.Response:
        return httpx.Response(200, content=b"ID3_FAKE_MP3", headers={"content-type": "audio/mpeg"})

    async def _run_tts() -> dict:
        async with httpx.AsyncClient(transport=httpx.MockTransport(_tts_handler)) as http:
            return await generate_ai_dj_commentary(
                current_track={"title": "A", "artist": "B"},
                next_track={"title": "C", "artist": "D"},
                tts_url="https://tts.example.org/v1/audio/speech",
                client=http,
            )

    tts_res = asyncio.run(_run_tts())
    assert tts_res["tts_available"] is True and base64.b64decode(tts_res["audio_base64"]) == b"ID3_FAKE_MP3"


def test_quickjs_audio_extension_scripts_execute_in_sandbox_and_standalone(tmp_path: Path) -> None:
    index_path = REPO_ROOT / "plugins" / "audio-extensions" / "index.json"
    catalog = json.loads(index_path.read_text(encoding="utf-8"))
    exts = catalog["extensions"]
    assert len(exts) == 6

    for entry in exts:
        rel = entry.get("script_path")
        assert rel and rel.startswith("scripts/") and rel.endswith(".js")
        script_file = index_path.parent / rel
        assert script_file.is_file(), f"Missing script: {script_file}"

        # 1. Standalone evaluation (QuickJsExtensionRuntime contract: NO module, NO mediahub)
        node_check = (
            "const fs=require('fs'), vm=require('vm');"
            "const ctx=vm.createContext({}); ctx.globalThis=ctx;"
            f"const out=vm.runInContext(fs.readFileSync({json.dumps(str(script_file))},'utf8'),ctx);"
            "const meta=JSON.parse(out);"
            "if(!ctx.extension || ctx.extension.manifest.id !== meta.id) throw new Error('manifest mismatch');"
            "console.log(JSON.stringify({id:meta.id, status:ctx.extension.status()}));"
        )
        proc = subprocess.run(["node", "-e", node_check], capture_output=True, text=True, timeout=10, check=True)
        parsed = json.loads(proc.stdout.strip())
        assert parsed["id"] == entry["id"] and parsed["status"]["ok"] is True

        # 2. Server Media Hub ExtensionSandbox execution (with prelude.js + mediahub.provide)
        manifest = NormalizedManifest(
            id=f"com.faserf.{entry['id'].replace('-', '_')}", name=entry["name"], version=entry["version"],
            version_code=1, api_version=1, author="FaserF", description=entry["description"], main=rel,
            category="audio", actions={"storage": ActionDecl("storage", "test")}, settings=[],
            replaces=[], conflicts_with=[], ui=None, welcome=None, translations={}, tags=[],
        )
        host = ExtensionHostContext(manifest, storage_path=tmp_path / f"{entry['id']}.json")
        sb = ExtensionRuntime(manifest, script_file, host)
        try:
            assert sb.has_hook("status") is True
            st = sb.call_hook("status", {})
            assert st["outcome"] == "found" and st["result"]["ok"] is True and st["result"]["id"] == entry["id"]
        finally:
            sb.close()


def test_routine_fleet_sync_conflict_isolation_generate_and_ha_trigger(tmp_path: Path) -> None:
    # Offline deterministic AutomationRule v2 generation check
    rule = generate_automation_rule_fallback("At 07:30 turn on living room lights and enable DND with private DNS")
    assert rule["v"] == 2 and rule["domain"] == "HOME_ASSISTANT"
    assert rule["triggers"][0]["t"] == "cron" and rule["triggers"][0]["expr"] == "07:30"
    action_types = {a["t"] for a in rule["actions"]}
    assert {"ha", "audio", "dns"}.issubset(action_types)

    async def _run_aiohttp() -> None:
        app = web.Application()
        register_routine_routes(app, data_dir=tmp_path, allow_header_uid=True)
        async with TestClient(TestServer(app)) as cli:
            hdr_a = {"X-User-Id": "alice"}
            hdr_b = {"X-User-Id": "bob"}

            # Initial GET for Alice is revision 0
            g0 = await cli.get("/api/v1/launcher/routines/sync", headers=hdr_a)
            assert g0.status == 200
            d0 = await g0.json()
            assert d0["revision"] == 0 and d0["user_id"] == "alice"

            # PUT encrypted fleet envelope for Alice -> revision 1
            p1 = await cli.put(
                "/api/v1/launcher/routines/sync",
                headers=hdr_a,
                json={
                    "base_revision": 0,
                    "device_id": "pixel-9",
                    "encryption": {"alg": "AES-256-GCM", "key_id": "k1"},
                    "envelope_ciphertext": "ZW5jcnlwdGVkX2FsaWNl",
                    "envelope_iv": "aXZfMTIzNDU2Nzg5MDEy",
                    "rule_count": 3,
                },
            )
            assert p1.status == 200
            dp1 = await p1.json()
            assert dp1["revision"] == 1 and dp1["envelope_sha256"] and dp1["rule_count"] == 3

            # Per-user isolation: Bob still sees revision 0 and empty ciphertext
            gb = await cli.get("/api/v1/launcher/routines/sync", headers=hdr_b)
            db_json = await gb.json()
            assert db_json["revision"] == 0 and db_json["envelope_ciphertext"] == ""

            # Revision conflict handling: stale base_revision=0 returns HTTP 409
            p_conflict = await cli.put(
                "/api/v1/launcher/routines/sync",
                headers=hdr_a,
                json={"base_revision": 0, "envelope_ciphertext": "c3RhbGU="},
            )
            assert p_conflict.status == 409
            c_json = await p_conflict.json()
            assert c_json["conflict"] is True and c_json["server_revision"] == 1

            # Retry with base_revision=1 succeeds -> revision 2
            p2 = await cli.put(
                "/api/v1/launcher/routines/sync",
                headers=hdr_a,
                json={"base_revision": 1, "envelope_ciphertext": "dXBkYXRlZF9hbGljZQ==", "rule_count": 4},
            )
            assert p2.status == 200 and (await p2.json())["revision"] == 2

            # Generate AutomationRule via HTTP endpoint (offline deterministic fallback)
            with patch.dict(os.environ, {"OMNIROUTE_URL": "", "OMNIROUTE_API_KEY": ""}):
                gen = await cli.post(
                    "/api/v1/launcher/routines/generate",
                    headers=hdr_a,
                    json={"prompt": "When alarm rings turn on bedroom lights and play morning radio"},
                )
            assert gen.status == 200
            g_json = await gen.json()
            assert g_json["ok"] is True and g_json["rule"]["v"] == 2
            assert g_json["rule"]["triggers"][0]["t"] == "alarm"

            # Trigger generated rule with HA bridge dry_run & live dispatch
            trig = await cli.post(
                "/api/v1/launcher/routines/trigger",
                headers=hdr_a,
                json={"rule": g_json["rule"], "dry_run": True},
            )
            assert trig.status == 200
            t_json = await trig.json()
            assert t_json["ok"] is True and t_json["status"] == "dry_run"
            assert any(d["service"] == "light.turn_on" for d in t_json["ha_dispatches"])

            # Live HA dispatch mock
            mock_ha = AsyncMock(return_value={"service": "light.turn_on", "dispatched": True, "status_code": 200})
            with patch("server.hermes_hub.routes_routines._dispatch_ha_service", mock_ha):
                trig_live = await cli.post(
                    "/api/v1/launcher/routines/trigger",
                    headers=hdr_a,
                    json={"rule": g_json["rule"], "dry_run": False},
                )
                assert trig_live.status == 200
                tl_json = await trig_live.json()
                assert tl_json["status"] == "triggered"
                assert tl_json["ha_dispatches"][0]["dispatched"] is True

    asyncio.run(_run_aiohttp())
