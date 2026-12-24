# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Phase 7 continuity: proximity, clipboard privacy, drop vault, live activities, together, calls, webrtc."""

from __future__ import annotations

import asyncio
import os
import time
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.hermes_hub import calls as hub_calls
from server.media_hub.auth import AuthManager, AuthPrincipal
from server.media_hub.cast import HybridCastManager
from server.media_hub.clipboard_drop import (
    ClipboardBuffer,
    FileDropVault,
    check_clipboard_privacy,
)
from server.media_hub.handoff_hub import HandoffHub
from server.media_hub.handoff_models import ProximityEvent, RoomAutoHandoffRule
from server.media_hub.playback_ws import PlaybackRealtimeHub, build_playback_ws_router
from server.media_hub.proximity_handoff import ProximityHandoffEngine
from server.media_hub.routes_handoff import build_handoff_router
from server.media_hub.together_rooms import TogetherRoomManager


def _make_app(tmp_path: Path) -> tuple[SimpleNamespace, TestClient]:
    auth = AuthManager(tmp_path)
    cast = HybridCastManager(auth, public_url="https://hub.example.org", port=8198)
    audio = MagicMock()
    audio.discover_chromecasts.return_value = []
    audio._cast_devices = {}
    st = SimpleNamespace(
        auth=auth,
        cast=cast,
        audio=audio,
        public_url="https://hub.example.org",
        port=8198,
        options={},
        together_rooms=TogetherRoomManager(),
        drop_vault=FileDropVault(tmp_path / "drop", ttl_seconds=60, max_bytes=1024 * 1024),
        clipboard_buffer=ClipboardBuffer(max_items=20),
        proximity_engine=ProximityHandoffEngine(),
        playback_state=lambda: {"state": "playing", "track": {"id": "t1", "title": "Song"}, "position_ms": 5000},
    )
    st.playback_hub = PlaybackRealtimeHub(st)
    st.handoff_hub = HandoffHub(st)
    app = FastAPI()

    def _get_user() -> AuthPrincipal:
        return AuthPrincipal(user_id="owner", role="owner", display_name="Owner")

    app.include_router(build_handoff_router(st, _get_user))
    app.include_router(build_playback_ws_router(st))
    return st, TestClient(app)


def test_clipboard_privacy_filter_and_ring_buffer() -> None:
    blocked_samples = [
        "sk-1234567890abcdef123456",
        "ghp_1234567890abcdefghij123456",
        "AKIAIOSFODNN7EXAMPLE",
        "Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.aaa.bbb",
        "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjMifQ.signature123456",
        "password=supersecret",
        "Your OTP code is 482910",
    ]
    for sample in blocked_samples:
        allowed, reason = check_clipboard_privacy(sample)
        assert allowed is False, f"Expected secret sample to be blocked: {sample}"
        assert reason.startswith("sensitive_pattern_detected:")

    assert check_clipboard_privacy("hello", is_sensitive=True)[0] is False
    assert check_clipboard_privacy("hello", kids_mode=True)[0] is False
    assert check_clipboard_privacy("https://example.org/watch?v=123")[0] is True

    buf = ClipboardBuffer(max_items=20)
    for i in range(25):
        entry, err = buf.push(content=f"safe note {i}", source_device_id="phone")
        assert entry is not None and err == ""
    entries = buf.list_entries()
    assert len(entries) == 20
    assert entries[0]["content"] == "safe note 24"
    assert entries[-1]["content"] == "safe note 5"


def test_drop_vault_upload_range_download_and_expiry(tmp_path: Path) -> None:
    state, client = _make_app(tmp_path)
    up = client.post(
        "/api/v1/handoff/file",
        files={"file": ("hello.txt", b"0123456789abcdef", "text/plain")},
        data={"source_device_id": "phone", "target_ids": "desktop"},
    )
    assert up.status_code == 200
    tok = up.json()["token"]

    full = client.get(f"/api/v1/handoff/file/{tok}")
    assert full.status_code == 200
    assert full.content == b"0123456789abcdef"

    partial = client.get(f"/api/v1/handoff/file/{tok}", headers={"Range": "bytes=2-5"})
    assert partial.status_code == 206
    assert partial.content == b"2345"
    assert partial.headers["content-range"] == "bytes 2-5/16"

    oob = client.get(f"/api/v1/handoff/file/{tok}", headers={"Range": "bytes=99-120"})
    assert oob.status_code == 416

    # Force expiry and confirm automatic pruning + 404.
    state.drop_vault._entries[tok]["expires_at"] = time.time() - 1
    gone = client.get(f"/api/v1/handoff/file/{tok}")
    assert gone.status_code == 404


def test_proximity_suggests_and_auto_switches(tmp_path: Path) -> None:
    state, _ = _make_app(tmp_path)
    eng = state.proximity_engine
    eng.set_rule(RoomAutoHandoffRule(room="Office", primary_target_id="desk-pc", auto_switch=False, cooldown_seconds=60))
    res1 = asyncio.run(
        eng.process_event(
            ProximityEvent(user_id="owner", room="office", confidence=0.95),
            playback_hub=state.playback_hub,
            handoff_hub=state.handoff_hub,
        )
    )
    assert res1["action"] == "suggested"
    assert res1["suggestion"]["target_id"] == "desk-pc"

    # Low confidence ignored on room switch.
    eng.set_rule(RoomAutoHandoffRule(room="living", primary_target_id="living-tv", auto_switch=True, min_confidence=0.8))
    low = asyncio.run(
        eng.process_event(
            ProximityEvent(user_id="owner", room="living", confidence=0.4),
            playback_hub=state.playback_hub,
            handoff_hub=state.handoff_hub,
        )
    )
    assert low["action"] == "low_confidence"

    # High confidence auto-switches.
    eng.set_rule(RoomAutoHandoffRule(room="kitchen", primary_target_id="kitchen-spk", auto_switch=True, cooldown_seconds=5))
    auto = asyncio.run(
        eng.process_event(
            ProximityEvent(user_id="owner", room="kitchen", confidence=0.95),
            playback_hub=state.playback_hub,
            handoff_hub=state.handoff_hub,
        )
    )
    assert auto["action"] == "auto_switched"
    assert auto["handoff"]["ok"] is True


def test_together_media_kind_clock_drift_and_ws_events(tmp_path: Path) -> None:
    _, client = _make_app(tmp_path)
    with client.websocket_connect("/api/ws/playback") as ws:
        snap = ws.receive_json()
        act = ws.receive_json()
        assert snap["type"] == "snapshot"
        assert act["type"] == "activity_snapshot"

        ws.send_json({"type": "register", "device_id": "phone-1", "device_type": "phone", "room": "living", "capabilities": ["video"]})
        assert ws.receive_json()["type"] == "state"
        assert ws.receive_json()["type"] == "activity_snapshot"

        # Live activity CRUD
        la = client.post("/api/v1/handoff/live-activities", json={"activity_id": "timer-1", "kind": "timer", "title": "Tea"})
        assert la.status_code == 200
        assert ws.receive_json()["type"] == "live_activities"

        # Clipboard sync
        cb = client.post("/api/v1/handoff/clipboard", json={"text": "Public recipe link", "source_device_id": "phone-1"})
        assert cb.status_code == 200
        assert ws.receive_json()["type"] == "clipboard_sync"

        # Together Mode create + sync with RTT clock drift + react
        room_resp = client.post("/api/v1/handoff/together", json={"name": "Movie Night", "media_kind": "cinema", "item_id": "mov-9"})
        assert room_resp.status_code == 200
        rid = room_resp.json()["room"]["room_id"]
        assert room_resp.json()["room"]["media_kind"] == "cinema"
        assert ws.receive_json()["type"] == "together_sync"

        client_ts = int(time.time() * 1000) - 25
        sync_resp = client.post(
            "/api/v1/handoff/together/sync",
            json={"room_id": rid, "track_id": "mov-9", "position_sec": 42.5, "playing": True, "media_kind": "cinema", "client_ts_ms": client_ts},
        )
        assert sync_resp.status_code == 200
        sroom = sync_resp.json()["room"]
        assert sroom["clock_offset_ms"] >= 0
        assert "rtt_estimate_ms" in sroom
        assert ws.receive_json()["type"] == "together_sync"

        pull = client.post("/api/v1/handoff/pull", json={"requester_device_id": "tv-1", "requester_device_name": "TV"})
        assert pull.status_code == 200
        assert ws.receive_json()["type"] == "pull_request"


def test_call_transfer_hook() -> None:
    hub_calls._calls["c-test"] = {"id": "c-test", "status": "answered", "session_id": "s-1", "active_device_id": "phone-1"}
    try:
        res = hub_calls.transfer_call("c-test", "desktop-1", source_device_id="phone-1")
        assert res is not None
        assert res["active_device_id"] == "desktop-1"
        assert res["transfer"]["target_device_id"] == "desktop-1"
        assert res["transfer"]["source_device_id"] == "phone-1"
    finally:
        hub_calls._calls.pop("c-test", None)


def test_webrtc_continuity_camera_mode() -> None:
    from aiohttp import web
    from aiohttp.test_utils import make_mocked_request

    from server.hermes_hub import webrtc_remote

    req = make_mocked_request("POST", "/api/v1/remote/webrtc/session")
    req["auth_device_id"] = "desktop-1"
    req.json = AsyncMock(return_value={"target_device_id": "virtual-phone", "mode": "continuity_camera"})
    with (
        patch.object(webrtc_remote, "request_user", return_value="owner"),
        patch.object(webrtc_remote, "_assert_device_owner", return_value=True),
        patch.object(webrtc_remote, "publish_sync_event", new=AsyncMock()) as pub_mock,
        patch.object(webrtc_remote, "dispatch_mobile_command", new=AsyncMock()) as disp_mock,
    ):
        resp: web.Response = asyncio.run(webrtc_remote.api_start_remote_webrtc(req))
    assert resp.status == 200
    assert pub_mock.await_args.args[1] == "webrtc.continuity_requested"
    assert disp_mock.call_args.args[0] == "continuity_camera_start"
