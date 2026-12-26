# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for verbatim relay_protocol.json v2 WebSocket relay and trackers vault."""

from __future__ import annotations

import base64
import json
from pathlib import Path

from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.media_hub.auth import AuthPrincipal
from server.media_hub.routes_cinema_vault import CinemaTrackersVault, build_cinema_vault_router
from server.media_hub.watch_party_relay import (
    ERR_NOT_HOST,
    ERR_ROOM_FULL,
    ERR_ROOM_NOT_FOUND,
    MAX_ROOM_SIZE,
    PROTOCOL_VERSION,
    RECONNECT_TOKEN_BYTES,
    build_watch_party_relay_router,
)


class _DummyVault:
    def __init__(self, root: Path) -> None:
        self.vault_file = root / "provider_vault.enc"


class _DummyAuth:
    _secret = b"unit-test-secret-bytes-32-chars!"


class _DummyState:
    def __init__(self, root: Path) -> None:
        self.vault = _DummyVault(root)
        self.auth = _DummyAuth()


def _build_app(tmp_path: Path) -> FastAPI:
    app = FastAPI()
    state = _DummyState(tmp_path)
    app.include_router(build_watch_party_relay_router(state))
    app.include_router(build_cinema_vault_router(state, lambda: AuthPrincipal(user_id="u1", display_name="Tester", is_admin=True)))
    return app


def test_relay_v2_create_join_broadcast_transfer_and_resume(tmp_path: Path) -> None:
    app = _build_app(tmp_path)
    with TestClient(app) as client:
        with client.websocket_connect("/v2/relay") as ws1, client.websocket_connect("/api/ws/watch-party/v2") as ws2:
            ws1.send_text(json.dumps({
                "type": "create",
                "protocolVersion": PROTOCOL_VERSION,
                "peerId": "host-1",
                "displayName": "Alice",
                "capabilities": ["hostTransfer"],
            }))
            created = ws1.receive_json()
            assert created["type"] == "created"
            sid = created["sessionId"]
            assert len(sid) == 6
            tok_host = created["reconnectToken"]
            raw_tok = base64.urlsafe_b64decode(tok_host + "=" * (-len(tok_host) % 4))
            assert len(raw_tok) == RECONNECT_TOKEN_BYTES

            ws2.send_text(json.dumps({"type": "join", "sessionId": sid, "peerId": "guest-1", "displayName": "Bob"}))
            joined = ws2.receive_json()
            assert joined["type"] == "joined"
            tok_guest = joined["reconnectToken"]
            assert ws1.receive_json()["type"] == "peerJoined"
            elig = ws1.receive_json()
            assert elig["type"] == "hostTransferEligibility"
            assert elig["eligible"] is True

            ws1.send_text(json.dumps({"type": "broadcast", "sessionId": sid, "payload": {"action": "play", "posMs": 1200}}))
            msg = ws2.receive_json()
            assert msg["type"] == "message"
            assert msg["fromPeerId"] == "host-1"
            assert msg["payload"]["action"] == "play"

            # Non-host transferHost rejected
            ws2.send_text(json.dumps({"type": "transferHost", "sessionId": sid, "targetPeerId": "guest-1"}))
            assert ws2.receive_json()["code"] == ERR_NOT_HOST

            # Host transfers ownership
            ws1.send_text(json.dumps({"type": "transferHost", "sessionId": sid, "targetPeerId": "guest-1"}))
            hc1 = ws1.receive_json()
            hc2 = ws2.receive_json()
            assert hc1["type"] == "hostChanged" and hc2["hostPeerId"] == "guest-1"

            # Reconnect resume using 32-byte token
            with client.websocket_connect("/v2/relay") as ws3:
                ws3.send_text(json.dumps({"type": "resume", "sessionId": sid, "peerId": "guest-1", "reconnectToken": tok_guest}))
                resumed = ws3.receive_json()
                assert resumed["type"] == "resumed"
                assert resumed["hostPeerId"] == "guest-1"


def test_relay_v2_room_not_found_and_max_room_size(tmp_path: Path) -> None:
    app = _build_app(tmp_path)
    with TestClient(app) as client:
        with client.websocket_connect("/v2/relay") as ws:
            ws.send_text(json.dumps({"type": "join", "sessionId": "NOPE99", "peerId": "p1"}))
            assert ws.receive_json()["code"] == ERR_ROOM_NOT_FOUND

        sockets = []
        try:
            ws_host = client.websocket_connect("/v2/relay").__enter__()
            sockets.append(ws_host)
            ws_host.send_text(json.dumps({"type": "create", "peerId": "h0"}))
            sid = ws_host.receive_json()["sessionId"]
            for i in range(1, MAX_ROOM_SIZE):
                s = client.websocket_connect("/v2/relay").__enter__()
                sockets.append(s)
                s.send_text(json.dumps({"type": "join", "sessionId": sid, "peerId": f"p{i}"}))
                assert s.receive_json()["type"] == "joined"
            extra = client.websocket_connect("/v2/relay").__enter__()
            sockets.append(extra)
            extra.send_text(json.dumps({"type": "join", "sessionId": sid, "peerId": "overflow"}))
            assert extra.receive_json()["code"] == ERR_ROOM_FULL
        finally:
            for s in sockets:
                s.__exit__(None, None, None)


def test_cinema_trackers_vault_encrypts_and_masks(tmp_path: Path) -> None:
    vault = CinemaTrackersVault(tmp_path / "cinema_trackers_vault.enc", b"secret-key-bytes")
    entry = vault.upsert("opensubtitles", {"api_key": "os-super-secret-value"})
    assert entry["configured"] is True
    assert "os-super-secret-value" not in json.dumps(entry)
    assert "os-super-secret-value" not in (tmp_path / "cinema_trackers_vault.enc").read_text(encoding="utf-8")
    assert vault.get_raw("opensubtitles")["api_key"] == "os-super-secret-value"
    assert vault.delete("opensubtitles") is True
