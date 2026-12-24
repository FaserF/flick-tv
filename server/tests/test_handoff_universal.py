# SPDX-License-Identifier: GPL-3.0-only
"""Tests for unified multi-protocol handoff models, hub deduplication, Trust Zone, and routes."""

from __future__ import annotations

import asyncio
from pathlib import Path
from types import SimpleNamespace
from typing import Any
from unittest.mock import AsyncMock, MagicMock, patch

from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.media_hub.auth import AuthManager, AuthPrincipal
from server.media_hub.cast import HybridCastManager, is_routable_lan_or_public_host
from server.media_hub.handoff_hub import HandoffHub, classify_trust_zone
from server.media_hub.handoff_models import (
    HandoffContentKind,
    HandoffDispatchRequest,
    HandoffProtocol,
    HandoffTargetInfo,
    TrustZone,
    UniversalHandoffPayload,
)
from server.media_hub.playback_ws import PlaybackRealtimeHub, build_playback_ws_router
from server.media_hub.routes_handoff import build_handoff_router
from server.media_hub.routes_public import build_public_router
from server.media_hub.together_rooms import TogetherRoomManager


def _make_state(tmp_path: Path) -> SimpleNamespace:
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
        pass_receiver=None,
        playback_state=lambda: {"state": "playing", "track": {"id": "t1", "title": "Track 1"}, "position_ms": 12000},
    )
    st.playback_hub = PlaybackRealtimeHub(st)
    st.handoff_hub = HandoffHub(st)
    return st


def _make_client(state: SimpleNamespace) -> TestClient:
    app = FastAPI()

    def _get_user() -> AuthPrincipal:
        return AuthPrincipal(user_id="owner", role="owner", display_name="Owner")

    app.include_router(build_handoff_router(state, _get_user))
    app.include_router(build_playback_ws_router(state))
    app.include_router(build_public_router(state))
    return TestClient(app)


def test_all_universal_payload_kinds_validate() -> None:
    for kind in HandoffContentKind:
        p = UniversalHandoffPayload(kind=kind, title=f"Sample {kind.value}", stream_url="https://example.org/a")
        assert p.kind == kind


def test_trust_zone_classification_rfc1918_vs_cgnat_and_public() -> None:
    assert classify_trust_zone("127.0.0.1") == TrustZone.HOME_LAN
    assert classify_trust_zone("::1") == TrustZone.HOME_LAN
    assert classify_trust_zone("192.168.1.42") == TrustZone.HOME_LAN
    assert classify_trust_zone("10.0.0.5") == TrustZone.HOME_LAN
    assert classify_trust_zone("172.20.1.9") == TrustZone.HOME_LAN
    assert classify_trust_zone("169.254.1.2") == TrustZone.HOME_LAN
    # RFC 6598 CGNAT range must always require receiver approval
    assert classify_trust_zone("100." + "64.0.1") == TrustZone.REMOTE_WAN
    assert classify_trust_zone("100." + "127.255.254") == TrustZone.REMOTE_WAN
    assert classify_trust_zone("203.0.113.10") == TrustZone.REMOTE_WAN


def test_deduplicate_and_rank_protocol_priority_and_video_filter(tmp_path: Path) -> None:
    hub = _make_state(tmp_path).handoff_hub
    targets = [
        HandoffTargetInfo(
            target_id="media_player.living_tv", name="Living TV", protocol=HandoffProtocol.HOME_ASSISTANT, host="192.168.1.50"
        ),
        HandoffTargetInfo(
            target_id="dlna:tv-1", name="Living TV", protocol=HandoffProtocol.DLNA_UPNP, host="192.168.1.50"
        ),
        HandoffTargetInfo(
            target_id="airplay:tv-1", name="Living TV", protocol=HandoffProtocol.AIRPLAY_2, host="192.168.1.50"
        ),
        HandoffTargetInfo(
            target_id="matter:tv-1", name="Living TV", protocol=HandoffProtocol.MATTER_CASTING, host="192.168.1.50"
        ),
        HandoffTargetInfo(
            target_id="cast-uuid-1", name="Living TV", protocol=HandoffProtocol.GOOGLE_CAST, host="192.168.1.50"
        ),
        HandoffTargetInfo(
            target_id="tv-peer-1", name="Living TV", protocol=HandoffProtocol.FASERF_PEER, host="192.168.1.50"
        ),
        HandoffTargetInfo(
            target_id="dlna:kitchen-spk",
            name="Kitchen Speaker",
            protocol=HandoffProtocol.DLNA_UPNP,
            host="192.168.1.60",
            supports_video=False,
        ),
    ]
    all_groups = hub.deduplicate_and_rank(targets)
    assert len(all_groups) == 2
    tv = all_groups[0]
    assert tv.preferred_protocol == HandoffProtocol.FASERF_PEER
    assert [r.protocol for r in tv.routes] == [
        HandoffProtocol.FASERF_PEER,
        HandoffProtocol.GOOGLE_CAST,
        HandoffProtocol.MATTER_CASTING,
        HandoffProtocol.AIRPLAY_2,
        HandoffProtocol.DLNA_UPNP,
        HandoffProtocol.HOME_ASSISTANT,
    ]

    video_groups = hub.deduplicate_and_rank(targets, kind=HandoffContentKind.CINEMA_VIDEO)
    assert [g.name for g in video_groups] == ["Living TV"]


def test_routable_url_resolver_rejects_loopback_and_supervisor_internal(tmp_path: Path) -> None:
    auth = AuthManager(tmp_path)
    assert not is_routable_lan_or_public_host("127.0.0.1")
    assert not is_routable_lan_or_public_host("localhost")
    assert not is_routable_lan_or_public_host("172." + "30.32.2")
    assert is_routable_lan_or_public_host("192.168.1.10")

    cast = HybridCastManager(auth, public_url="", port=8198)
    with patch("server.media_hub.cast.detect_lan_ipv4", return_value="192.168.1.25"):
        assert cast.resolve_external_base_url("http://127.0.0.1:8198") == "http://192.168.1.25:8198"
        assert cast.resolve_external_base_url("http://172." + "30.32.1:8198") == "http://192.168.1.25:8198"
        signed = cast.create_signed_stream_url(
            user_id="owner", track_url="https://example.org/song.mp3", base_url="http://127.0.0.1:8198"
        )
        assert "192.168.1.25:8198" in signed["stream_url"]
        assert "127.0.0.1" not in signed["stream_url"]


def test_remote_wan_handoff_requires_approval_then_approve_and_remember(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    client = _make_client(state)

    resp = client.post(
        "/api/v1/handoff",
        json={"target_ids": ["living-tv"], "title": "Movie", "kind": "cinema_video", "client_ip": "203.0.113.55"},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["status"] == "pending_approval"
    assert body["trust_zone"] == "remote_wan"
    hid = body["handoff_id"]

    approve = client.post(f"/api/v1/handoff/{hid}/approve", json={"remember_device": True, "reason": "ok"})
    assert approve.status_code == 200
    assert approve.json()["handoff"]["approval_status"] == "approved"

    # Remembered remote device now dispatches without approval prompt.
    resp2 = client.post(
        "/api/v1/handoff",
        json={"target_ids": ["living-tv"], "title": "Next", "kind": "music_audio", "client_ip": "203.0.113.55"},
    )
    assert resp2.status_code == 200
    assert resp2.json()["status"] == "dispatched"


def test_dispatch_fallback_chain_and_multi_room(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    hub = state.handoff_hub
    hub._last_targets = {
        "cast:tv": HandoffTargetInfo(target_id="cast:tv", name="TV", protocol=HandoffProtocol.GOOGLE_CAST, host="192.168.1.5"),
        "dlna:tv": HandoffTargetInfo(target_id="dlna:tv", name="TV", protocol=HandoffProtocol.DLNA_UPNP, host="192.168.1.5"),
        "airplay:spk": HandoffTargetInfo(target_id="airplay:spk", name="SPK", protocol=HandoffProtocol.AIRPLAY_2, host="192.168.1.9"),
    }
    hub.google_extra.cast_media = AsyncMock(return_value={"ok": False, "error": "cast timeout"})
    hub.dlna.play_uri = AsyncMock(return_value={"ok": True, "protocol": "dlna_upnp"})
    hub.airplay.play_url = AsyncMock(return_value={"ok": True, "protocol": "airplay_2"})

    req = HandoffDispatchRequest(
        target_ids=["cast:tv", "airplay:spk"],
        payload=UniversalHandoffPayload(
            kind=HandoffContentKind.MUSIC_AUDIO,
            title="Song",
            stream_url="https://example.org/song.mp3",
        ),
        client_ip="192.168.1.10",
    )
    res = asyncio.run(hub.dispatch(req, user_id="owner", base_url="https://hub.example.org"))
    assert res["ok"] is True
    assert len(res["results"]) == 2
    assert res["results"][0]["protocol"] == "dlna_upnp"
    assert res["results"][1]["protocol"] == "airplay_2"


def test_receiver_session_token_is_single_use(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    client = _make_client(state)
    mint = client.post("/api/v1/handoff/receiver-session", json={"title": "Demo", "stream_url": "https://example.org/v.mp4"})
    assert mint.status_code == 200
    tok = mint.json()["token"]
    ex1 = client.get(f"/api/v1/handoff/receiver-session/{tok}")
    assert ex1.status_code == 200
    assert ex1.json()["payload"]["title"] == "Demo"
    ex2 = client.get(f"/api/v1/handoff/receiver-session/{tok}")
    assert ex2.status_code == 404


def test_signed_cast_stream_range_options_and_dlna_headers(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    client = _make_client(state)
    signed = state.cast.create_signed_stream_url(
        user_id="owner",
        track_url="https://example.org/audio.mp3",
        base_url="https://hub.example.org",
    )
    tok = signed["token"]

    opt = client.options(f"/api/v1/cast/stream/{tok}")
    assert opt.status_code == 204
    assert opt.headers["access-control-allow-origin"] == "*"
    assert opt.headers["transfermode.dlna.org"] == "Streaming"
    assert "content-features.dlna.org" in opt.headers

    class _FakeResp:
        status_code = 206

        def __init__(self) -> None:
            self.headers = {"content-type": "audio/mpeg", "content-range": "bytes 0-3/10", "content-length": "4"}

        async def aiter_bytes(self, chunk_size: int = 65536) -> Any:
            yield b"abcd"

        async def aclose(self) -> None:
            return

    fake_client = MagicMock()
    fake_client.build_request.return_value = MagicMock()
    fake_client.send = AsyncMock(return_value=_FakeResp())
    fake_client.aclose = AsyncMock()
    with patch("httpx.AsyncClient", return_value=fake_client):
        resp = client.get(f"/api/v1/cast/stream/{tok}", headers={"Range": "bytes=0-3"})
    assert resp.status_code == 206
    assert resp.content == b"abcd"
    assert resp.headers["content-range"] == "bytes 0-3/10"
    assert resp.headers["transfermode.dlna.org"] == "Streaming"


def test_deduplicate_keeps_distinct_web_tabs_separate(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    hub = state.handoff_hub
    targets = [
        HandoffTargetInfo(
            target_id="web-a",
            name="Web Hub",
            protocol=HandoffProtocol.FASERF_PEER,
            device_type="web",
            supports_video=True,
            supports_audio=True,
            supports_virtual_app=True,
        ),
        HandoffTargetInfo(
            target_id="web-b",
            name="Web Hub",
            protocol=HandoffProtocol.FASERF_PEER,
            device_type="web",
            supports_video=True,
            supports_audio=True,
            supports_virtual_app=True,
        ),
    ]
    groups = hub.deduplicate_and_rank(targets)
    assert len(groups) == 2
    assert {g.preferred_target_id for g in groups} == {"web-a", "web-b"}
