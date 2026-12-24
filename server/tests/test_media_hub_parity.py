# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests verifying Phase 1 Media Hub backend parity, MCP server, auth claim, Pass QR, Radio & Genius."""

from __future__ import annotations

import asyncio
import json
import os
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import MagicMock

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from server.gateway import resolve_upstream
from server.media_hub.ha_addon_base.github_api import (
    normalize_github_path,
    reset_sentinel_backoff,
)
from server.media_hub.ha_addon_base.mcp_core import McpServerCore
from server.media_hub.lyrics_meaning import fetch_song_meaning
from server.media_hub.pass_receiver import (
    PASS_INFO_ALIASES,
    PassReceiver,
    _hkdf_sha256_expand_one,
)
from server.media_hub.routes_auth_helpers import (
    build_native_claim_response,
    build_native_intent_link,
)
from server.media_hub.routes_mcp import (
    register_launcher_and_ecosystem_tools,
    register_media_tools,
)
from server.media_hub.routes_radio import (
    _is_https_url,
    _sanitize_station,
    load_radio_favorites,
    save_radio_favorites,
)


def test_gateway_routes_all_media_hub_prefixes() -> None:
    media = "http://127.0.0.1:8199"
    hermes = "http://127.0.0.1:8091"
    for path in (
        "/api/mcp",
        "/api/v1/auth/native-claim",
        "/api/v1/playback/command",
        "/api/v1/audio/stream",
        "/api/v1/library/home",
        "/api/v1/home",
        "/api/v1/search",
        "/api/v1/radio/top",
        "/api/v1/lyrics/meaning",
        "/api/v1/user/like",
        "/api/v1/resolve/trackinfo",
        "/api/v1/cache/clear",
        "/api/v1/pass/qr",
        "/api/v1/vault/entries",
        "/api/v1/video/resolve",
    ):
        svc, _url = resolve_upstream(path, media, hermes)
        assert svc == "media_hub", f"Expected media_hub for {path}, got {svc}"

    # Verify hermes_hub routes are NOT hijacked
    for path in ("/api/v1/accounts", "/api/v1/chats/threads", "/api/v1/chat", "/api/v1/tv/screensaver"):
        svc, _url = resolve_upstream(path, media, hermes)
        assert svc == "hermes_hub", f"Expected hermes_hub for {path}, got {svc}"


def test_mcp_registers_all_19_tools_and_enforces_read_only() -> None:
    core = McpServerCore("media-hub", "2.0.0")
    dummy_state = SimpleNamespace(
        options={},
        status_payload=lambda: {"ok": True},
        playback_state=lambda: {"playing": False},
        extensions=SimpleNamespace(call_additive=lambda *a, **k: [], private_capabilities_status=dict, list_extensions_summary=list),
        together_rooms=SimpleNamespace(list_rooms=list),
        group_sessions=SimpleNamespace(sessions={}),
        pass_receiver=SimpleNamespace(last_transfer=None),
        mqtt_companion=SimpleNamespace(status=dict),
        cast=SimpleNamespace(list_devices=list),
    )
    register_media_tools(core, dummy_state)
    register_launcher_and_ecosystem_tools(core, dummy_state)
    assert len(core.tool_names) == 19
    assert "media_get_status" in core.tool_names
    assert "media_extensions_list" in core.tool_names

    ro_tools = {t["name"] for t in core.list_tools(read_only=True)}
    assert "media_get_status" in ro_tools
    assert "media_control" not in ro_tools

    blocked = asyncio.run(
        core.handle_jsonrpc(
            {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "media_control", "arguments": {"action": "pause"}}},
            read_only=True,
        )
    )
    assert isinstance(blocked, dict)
    assert blocked["result"]["isError"] is True


def test_native_intent_link_and_json_claim() -> None:
    link = build_native_intent_link("abc123")
    assert "package=de.fabiseitz.launcher" in link
    assert "scheme=mediahub" in link

    principal = SimpleNamespace(
        user_id="oidc:u1",
        role="owner",
        provider="oidc",
        account_handle="u1",
        display_name="Alice",
    )
    fake_state = SimpleNamespace(auth=MagicMock(issue_session_cookie=lambda _p: "tok_xyz"))
    resp = build_native_claim_response(fake_state, (principal, "/media"), fmt="json")
    assert resp.status_code == 200
    body = json.loads(resp.body.decode("utf-8"))
    assert body["ok"] is True
    assert body["access_token"] == "tok_xyz"
    assert body["next"] == "/media"

    expired = build_native_claim_response(fake_state, None, fmt="json")
    assert expired.status_code == 401


def test_pass_receiver_accepts_both_hkdf_info_labels() -> None:
    receiver = PassReceiver(port=8198)
    for info_label in PASS_INFO_ALIASES:
        session = receiver.create_session(host_override="198.51.100.10")
        sender_priv = ec.generate_private_key(ec.SECP256R1())
        sender_pub_der = sender_priv.public_key().public_bytes(
            serialization.Encoding.DER,
            serialization.PublicFormat.SubjectPublicKeyInfo,
        )
        shared = sender_priv.exchange(ec.ECDH(), session.private_key.public_key())
        key = _hkdf_sha256_expand_one(session.token, shared, info_label)
        nonce = os.urandom(12)
        plaintext = json.dumps({"from": "Test Phone", "cookies": ["c1"], "extensions": []}).encode("utf-8")
        box = AESGCM(key).encrypt(nonce, plaintext, session.token)
        payload = receiver.open_sealed_box(sender_pub_der, nonce, box)
        assert payload["from"] == "Test Phone"


def test_prelude_exposes_myspoti_orpheon_and_mediahub() -> None:
    prelude = Path(__file__).resolve().parent.parent / "media_hub" / "extensions" / "prelude.js"
    src = prelude.read_text(encoding="utf-8")
    for alias in ("'myspoti'", "'orpheon'", "'mediahub'"):
        assert alias in src


def test_radio_https_validation_and_favorites(tmp_path: Path) -> None:
    assert _is_https_url("https://stream.example.org/radio.mp3") is True
    assert _is_https_url("http://insecure.example.org/radio.mp3") is False
    assert _sanitize_station({"name": "Insecure", "url": "http://bad.example.org/s.mp3"}) is None
    good = _sanitize_station({"stationuuid": "s1", "name": "Chill FM", "url": "https://radio.example.org/chill.mp3", "bitrate": 192})
    assert good is not None
    assert good["codec"] == "MP3"

    fav_file = tmp_path / "radio_favs.json"
    save_radio_favorites([good], path=fav_file)
    loaded = load_radio_favorites(path=fav_file)
    assert len(loaded) == 1
    assert loaded[0]["stationuuid"] == "s1"


def test_genius_meaning_empty_title_and_github_path_helper() -> None:
    res = asyncio.run(fetch_song_meaning("", "Artist"))
    assert res["found"] is False
    assert res["source"] == "genius"
    assert normalize_github_path("https://api.github.com/repos/FaserF/ha-smarthome-launcher/releases/latest") == (
        "/repos/FaserF/ha-smarthome-launcher/releases/latest"
    )
    reset_sentinel_backoff()
