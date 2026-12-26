# SPDX-License-Identifier: GPL-3.0-only
"""Tests for the integrated NexScore Hub backend router and helpers."""

from __future__ import annotations

import json
import re
import time
from pathlib import Path
from types import SimpleNamespace
from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.gateway import resolve_upstream
from server.nexscore import (
    NexScoreRoomManager,
    NexScoreSyncStore,
    build_nexscore_router,
    get_decks_dir,
    get_nexscore_options,
    is_nexscore_enabled,
    load_deck,
)
from server.presets import get_preset


def _build_app(
    tmp_path: Path,
    *,
    enabled: bool = True,
    rooms: NexScoreRoomManager | None = None,
) -> tuple[TestClient, SimpleNamespace]:
    state = SimpleNamespace(
        data_dir=tmp_path,
        options={"nexscore_enabled": enabled},
        ui_prefs={},
        nexscore_rooms=rooms or NexScoreRoomManager(),
        nexscore_sync_store=NexScoreSyncStore(tmp_path / "nexscore"),
    )
    app = FastAPI()
    app.include_router(build_nexscore_router(state))
    return TestClient(app), state


def test_disabled_gate(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("NEXSCORE_ENABLED", raising=False)
    client, _ = _build_app(tmp_path, enabled=False)

    status = client.get("/api/v1/nexscore/status")
    assert status.status_code == 200
    body = status.json()
    assert body["enabled"] is False
    assert body["pdf_engine"] == "pure_python_pdf14"

    assert client.get("/api/v1/nexscore/decks").status_code == 503
    assert client.get("/api/v1/nexscore/decks/sipdeck").status_code == 503
    assert client.post("/api/v1/nexscore/rooms", json={"game_type": "buzztap"}).status_code == 503
    assert client.get("/api/v1/nexscore/sync").status_code == 503
    assert client.post("/api/v1/nexscore/sync", json={}).status_code == 503
    assert client.post("/api/v1/nexscore/volleyball/pdf", json={"ruleset": "DVV"}).status_code == 503


def test_env_flag_overrides_option(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("NEXSCORE_ENABLED", "true")
    client, _ = _build_app(tmp_path, enabled=False)
    assert client.get("/api/v1/nexscore/status").json()["enabled"] is True
    assert client.get("/api/v1/nexscore/decks").status_code == 200


def test_all_four_decks_bundled_and_675_total(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("NEXSCORE_ENABLED", raising=False)
    decks_dir = get_decks_dir()
    assert decks_dir.name == "decks"
    assert (decks_dir / "factquest_part1.json").is_file()
    assert (decks_dir / "sipdeck_part2.json").is_file()

    client, _ = _build_app(tmp_path, enabled=True)
    resp = client.get("/api/v1/nexscore/decks")
    assert resp.status_code == 200
    data = resp.json()
    assert data["ok"] is True
    assert data["totalCards"] == 675
    counts = {item["id"]: item["cardCount"] for item in data["decks"]}
    assert counts == {
        "sipdeck": 146,
        "buzztap": 119,
        "wayquest": 50,
        "factquest": 360,
    }

    for deck_id, expected_count in counts.items():
        d_resp = client.get(f"/api/v1/nexscore/decks/{deck_id}")
        assert d_resp.status_code == 200
        deck_json = d_resp.json()
        assert deck_json["id"] == deck_id
        assert deck_json["cardCount"] == expected_count
        assert len(deck_json["cards"]) == expected_count

    filtered = load_deck("sipdeck", include_adult=False)
    assert filtered["cardCount"] < 146
    assert client.get("/api/v1/nexscore/decks/unknown").status_code == 404


def test_sync_lww_round_trip(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("NEXSCORE_ENABLED", raising=False)
    client, _ = _build_app(tmp_path, enabled=True)

    initial_payload = {
        "players": [
            {"id": "p1", "name": "Alice", "updated_at_ms": 1000},
            {"id": "p2", "name": "Bob", "updated_at_ms": 1000},
        ],
        "playerGroups": [{"id": "g1", "name": "Friday Crew", "updated_at_ms": 1200}],
        "gameSessions": [{"id": "s1", "game": "buzztap", "updated_at_ms": 1300}],
        "leaderboards": [{"id": "lb1", "game": "wayquest", "score": 42, "updated_at_ms": 1400}],
        "sudokuStats": [{"id": "sk1", "best_ms": 95000, "updated_at_ms": 1500}],
    }
    post1 = client.post("/api/v1/nexscore/sync", json=initial_payload)
    assert post1.status_code == 200
    assert post1.json()["ok"] is True
    assert post1.json()["merged"]["players"] == 2

    # Send stale update for p1 (should be skipped) and newer update for p2 (should win).
    post2 = client.post(
        "/api/v1/nexscore/sync",
        json={
            "players": [
                {"id": "p1", "name": "Alice Old", "updated_at_ms": 500},
                {"id": "p2", "name": "Bob New", "updated_at_ms": 2000},
            ]
        },
    )
    assert post2.status_code == 200
    assert post2.json()["merged"]["players"] == 1
    assert post2.json()["skipped"]["players"] == 1

    snap = client.get("/api/v1/nexscore/sync")
    assert snap.status_code == 200
    body = snap.json()
    players = {p["id"]: p for p in body["players"]}
    assert players["p1"]["name"] == "Alice"
    assert players["p2"]["name"] == "Bob New"
    assert len(body["groups"]) == 1
    assert len(body["sessions"]) == 1
    assert len(body["leaderboards"]) == 1
    assert len(body["sudoku_stats"]) == 1

    # Persisted files exist under DATA_DIR/nexscore/
    for fname in ("players.json", "groups.json", "sessions.json", "leaderboards.json", "sudoku_stats.json"):
        assert (tmp_path / "nexscore" / fname).is_file()

    # Incremental since_ms filter
    since_body = client.get("/api/v1/nexscore/sync?since_ms=1500").json()
    assert [p["id"] for p in since_body["players"]] == ["p2"]
    assert len(since_body["sudoku_stats"]) == 1
    assert since_body["groups"] == []


def test_rooms_create_join_ws_broadcast_and_cleanup(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("NEXSCORE_ENABLED", raising=False)
    rooms = NexScoreRoomManager(ttl_ms=1_000)
    client, _ = _build_app(tmp_path, enabled=True, rooms=rooms)

    create_resp = client.post(
        "/api/v1/nexscore/rooms",
        json={"game_type": "sipdeck", "host_name": "HostPlayer", "initial_state": {"round": 1}},
    )
    assert create_resp.status_code == 201
    room = create_resp.json()["room"]
    code = room["code"]
    assert re.fullmatch(r"\d{5}", code)

    fetch = client.get(f"/api/v1/nexscore/rooms/{code}")
    assert fetch.status_code == 200
    assert fetch.json()["room"]["game_type"] == "sipdeck"
    assert client.get("/api/v1/nexscore/rooms/abc").status_code == 404

    with client.websocket_connect(f"/api/v1/nexscore/rooms/{code}/ws?player_name=HostPlayer&player_id=h1") as ws_host:
        snap1 = ws_host.receive_json()
        assert snap1["type"] == "room_snapshot"
        assert snap1["you"]["id"] == "h1"

        with client.websocket_connect(f"/api/v1/nexscore/rooms/{code}/ws?player_name=Guest&player_id=g1") as ws_guest:
            snap2 = ws_guest.receive_json()
            assert snap2["type"] == "room_snapshot"
            assert snap2["room"]["player_count"] >= 2

            joined_msg = ws_host.receive_json()
            assert joined_msg["type"] == "player_joined"
            assert joined_msg["player"]["name"] == "Guest"

            ws_host.send_json({"type": "state_update", "state": {"round": 2, "card_idx": 7}})
            u_host = ws_host.receive_json()
            u_guest = ws_guest.receive_json()
            assert u_host["type"] == "state_updated"
            assert u_guest["state"] == {"round": 2, "card_idx": 7}

            ws_guest.send_json({"type": "event", "event": "buzz", "payload": {"player": "Guest"}})
            e_host = ws_host.receive_json()
            e_guest = ws_guest.receive_json()
            assert e_host["type"] == "event"
            assert e_guest["event"] == "buzz"

        left_msg = ws_host.receive_json()
        assert left_msg["type"] == "player_left"
        assert left_msg["player"]["id"] == "g1"

    # Stale cleanup removes idle room
    future_ms = int(time.time() * 1000) + 5_000
    assert rooms.cleanup_stale(now_ms=future_ms) == 1
    assert rooms.get_room(code) is None


def test_volleyball_pdf_generation_with_signatures(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("NEXSCORE_ENABLED", raising=False)
    client, _ = _build_app(tmp_path, enabled=True)

    payload = {
        "ruleset": "DVV",
        "match_id": "DVV-2026-001",
        "competition": "Regional Cup",
        "venue": "Main Arena",
        "referee": "M. Weber",
        "team_a": "TSV Alpha",
        "team_b": "VC Beta",
        "sets": [
            {"set_number": 1, "score_a": 25, "score_b": 21, "timeouts_a": 1, "timeouts_b": 2, "duration_minutes": 24},
            {"set_number": 2, "score_a": 23, "score_b": 25, "timeouts_a": 2, "timeouts_b": 1, "duration_minutes": 27},
            {"set_number": 3, "score_a": 15, "score_b": 12, "timeouts_a": 0, "timeouts_b": 1, "duration_minutes": 16},
        ],
        "summary": {"serves_a": 63, "serves_b": 58, "first_server": "TSV Alpha"},
        "signatures": {
            "captain_a": [[[0.1, 0.8], [0.4, 0.2], [0.9, 0.5]]],
            "captain_b": [[{"x": 0.1, "y": 0.3}, {"x": 0.5, "y": 0.7}, {"x": 0.8, "y": 0.4}]],
            "referee": [[[10, 40], [30, 10], [60, 30], [90, 20]]],
        },
        "notes": "Clean match with fair play.",
    }
    resp = client.post("/api/v1/nexscore/volleyball/pdf", json=payload)
    assert resp.status_code == 200
    assert resp.headers["content-type"] == "application/pdf"
    assert "DVV-2026-001" in resp.headers.get("content-disposition", "")

    pdf = resp.content
    assert pdf.startswith(b"%PDF-1.4\n")
    assert b"xref\n" in pdf
    assert b"startxref\n" in pdf
    assert pdf.rstrip().endswith(b"%%EOF")
    assert b"TSV Alpha" in pdf
    assert b"VC Beta" in pdf
    assert b"Ruleset: DVV" in pdf
    # Vector stroke operators present for all 3 signatures
    assert pdf.count(b" m\n") >= 3
    assert b" l\n" in pdf

    # Verify Beach ruleset and invalid ruleset rejection
    assert client.post("/api/v1/nexscore/volleyball/pdf", json={"ruleset": "Beach"}).status_code == 200
    assert client.post("/api/v1/nexscore/volleyball/pdf", json={"ruleset": "INVALID"}).status_code == 400


def test_gateway_and_presets_wired() -> None:
    assert resolve_upstream("/api/v1/nexscore/status", "http://m:8199", "http://h:8091") == (
        "media_hub",
        "http://m:8199",
    )
    assert resolve_upstream("/api/v1/nexscore/rooms/12345/ws", "http://m:8199", "http://h:8091") == (
        "media_hub",
        "http://m:8199",
    )
    assert get_preset("minimal_standalone")["plugin_defaults"]["nexscore"] is False
    assert get_preset("default")["plugin_defaults"]["nexscore"] is False
    assert get_preset("faserf_default")["plugin_defaults"]["nexscore"] is True


def test_deck_json_integrity_alignment_and_repo_template_parity() -> None:
    decks_dir = get_decks_dir()
    deck_files = sorted(decks_dir.glob("*.json"))
    assert len(deck_files) == 7

    cards_by_id: dict[str, dict[str, Any]] = {}
    for path in deck_files:
        raw = path.read_text(encoding="utf-8")
        assert "u0027" not in raw, f"Found literal u0027 escape in {path.name}"
        payload = json.loads(raw)
        items = payload if isinstance(payload, list) else payload.get("cards", [])
        for item in items:
            if isinstance(item, dict) and "id" in item:
                cards_by_id[str(item["id"])] = item

    expected_alignment = {
        "rf020": (("1.3 million", "Sun"), ("1,3 Millionen", "Sonne")),
        "rf022": (("Colosseum", "naval battles"), ("Kolosseum", "Seeschlachten")),
        "rf024": (("Crows", "human faces"), ("Krähen", "menschliche Gesichter")),
    }
    for card_id, (en_terms, de_terms) in expected_alignment.items():
        card = cards_by_id[card_id]
        for term in en_terms:
            assert term in card["en"], f"{card_id} EN missing {term!r}"
        for term in de_terms:
            assert term in card["de"], f"{card_id} DE missing {term!r}"
        assert card["explanationEn"] and card["explanationDe"]

    assert "naumachiae" in cards_by_id["rf022"]["explanationEn"]
    assert "Naumachien" in cards_by_id["rf022"]["explanationDe"]
    assert "University of Washington" in cards_by_id["rf024"]["explanationEn"]
    assert "University of Washington" in cards_by_id["rf024"]["explanationDe"]

    sibling_decks = (
        Path(__file__).resolve().parents[3]
        / "repo-template"
        / "android-packages"
        / "nexscore-core"
        / "src"
        / "main"
        / "resources"
        / "nexscore"
        / "decks"
    )
    if sibling_decks.is_dir():
        sibling_files = sorted(sibling_decks.glob("*.json"))
        assert [p.name for p in deck_files] == [p.name for p in sibling_files]
        for local_path, sibling_path in zip(deck_files, sibling_files, strict=True):
            assert local_path.read_bytes() == sibling_path.read_bytes(), (
                f"Deck mismatch between {local_path.name} and repo-template"
            )


def test_extension_toggle_and_options_exposed(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("NEXSCORE_ENABLED", raising=False)
    ext_entry = SimpleNamespace(
        enabled=False,
        settings={
            "adult_mode_enabled": True,
            "default_language": "de",
            "enable_tts": False,
            "enable_multiplayer_sync": True,
            "hub_ws_url": "wss://example.invalid/ws",
            "gamification_enabled": False,
        },
    )
    state = SimpleNamespace(
        data_dir=tmp_path,
        options={"nexscore_enabled": False},
        ui_prefs={},
        extensions=SimpleNamespace(extensions={"nexscore": ext_entry}),
        nexscore_rooms=NexScoreRoomManager(),
        nexscore_sync_store=NexScoreSyncStore(tmp_path / "nexscore"),
    )
    app = FastAPI()
    app.include_router(build_nexscore_router(state))
    client = TestClient(app)

    assert is_nexscore_enabled(state) is False
    assert client.get("/api/v1/nexscore/decks").status_code == 503

    ext_entry.enabled = True
    assert is_nexscore_enabled(state) is True
    assert client.get("/api/v1/nexscore/decks").status_code == 200

    status = client.get("/api/v1/nexscore/status").json()
    assert status["enabled"] is True
    assert status["gamification_enabled"] is False
    opts = status["options"]
    assert opts == {
        "adult_mode_enabled": True,
        "default_language": "de",
        "enable_tts": False,
        "enable_multiplayer_sync": True,
        "hub_ws_url": "wss://example.invalid/ws",
        "gamification_enabled": False,
    }
    assert get_nexscore_options(state)["default_language"] == "de"
    # Gamification routes honor gamification_enabled=false
    assert client.get("/api/v1/nexscore/gamification/profile/p1").status_code == 503


def test_rooms_list_delete_envelope_and_sudoku_claim(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("NEXSCORE_ENABLED", raising=False)
    client, _ = _build_app(tmp_path, enabled=True)

    c_resp = client.post(
        "/api/v1/nexscore/rooms",
        json={"game_id": "sudoku_coop", "host_name": "Ada", "host_id": "ada", "locked_clients": ["c9"]},
    )
    assert c_resp.status_code == 201
    code = c_resp.json()["room"]["code"]
    assert c_resp.json()["room"]["game_id"] == "sudoku_coop"
    assert c_resp.json()["room"]["version"] == 1

    listed = client.get("/api/v1/nexscore/rooms")
    assert listed.status_code == 200
    assert any(r["code"] == code and r["game_id"] == "sudoku_coop" for r in listed.json()["rooms"])

    with client.websocket_connect(f"/api/v1/nexscore/rooms/{code}/ws?player_name=Ada&player_id=ada") as ws1:
        ws1.receive_json()  # snapshot
        with client.websocket_connect(f"/api/v1/nexscore/rooms/{code}/ws?player_name=Bob&player_id=bob") as ws2:
            ws2.receive_json()  # snapshot
            ws1.receive_json()  # player_joined

            ws1.send_json({"type": "state_update", "state": {"turn": 2}, "locked_clients": ["bob"]})
            u1 = ws1.receive_json()
            u2 = ws2.receive_json()
            assert u1["type"] == "state_updated"
            assert u1["game_id"] == "sudoku_coop"
            assert u1["host_id"] == "ada"
            assert u1["version"] == 2
            assert u1["locked_clients"] == ["bob"]
            assert u2["version"] == 2

            ws2.send_json({"type": "sudoku_cell_claim", "row": 0, "col": 3, "value": 7})
            claim1 = ws1.receive_json()
            claim2 = ws2.receive_json()
            assert claim1["type"] == "sudoku_cell_claim"
            assert claim1["accepted"] is True
            assert claim1["cell"] == "0,3"
            assert claim2["state"]["sudoku_claims"]["0,3"]["value"] == 7

            # Another non-host client cannot overwrite Bob's claim (host Ada can)
            ws1.send_json({"type": "sudoku_cell_claim", "row": 0, "col": 3, "value": 9})
            override = ws1.receive_json()
            ws2.receive_json()
            assert override["accepted"] is True
            assert override["value"] == 9

    del_resp = client.delete(f"/api/v1/nexscore/rooms/{code}")
    assert del_resp.status_code == 200
    assert del_resp.json()["closed"] is True
    assert client.get(f"/api/v1/nexscore/rooms/{code}").status_code == 404
    assert client.delete(f"/api/v1/nexscore/rooms/{code}").status_code == 404


def test_ws_auth_enforced_when_hub_auth_configured(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("NEXSCORE_ENABLED", raising=False)
    monkeypatch.delenv("SUPERVISOR_TOKEN", raising=False)
    monkeypatch.delenv("ADDON_API_TOKEN", raising=False)
    monkeypatch.delenv("HUB_AUTH_TOKEN", raising=False)
    from starlette.websockets import WebSocketDisconnect

    state = SimpleNamespace(
        data_dir=tmp_path,
        options={"nexscore_enabled": True},
        ui_prefs={},
        auth=SimpleNamespace(verify_token=lambda tok: {"user_id": "u1"} if tok == "good-tok" else None),
        nexscore_rooms=NexScoreRoomManager(),
        nexscore_sync_store=NexScoreSyncStore(tmp_path / "nexscore"),
    )
    app = FastAPI()
    app.include_router(build_nexscore_router(state))
    client = TestClient(app)

    code = client.post("/api/v1/nexscore/rooms", json={"game_type": "buzztap"}).json()["room"]["code"]

    with (
        pytest.raises(WebSocketDisconnect) as exc_info,
        client.websocket_connect(f"/api/v1/nexscore/rooms/{code}/ws"),
    ):
        pass
    assert exc_info.value.code == 4401

    with (
        pytest.raises(WebSocketDisconnect) as exc_bad,
        client.websocket_connect(f"/api/v1/nexscore/rooms/{code}/ws?token=bad"),
    ):
        pass
    assert exc_bad.value.code == 4401

    with client.websocket_connect(f"/api/v1/nexscore/rooms/{code}/ws?token=good-tok") as ws:
        assert ws.receive_json()["type"] == "room_snapshot"

    with client.websocket_connect(
        f"/api/v1/nexscore/rooms/{code}/ws",
        headers={"Authorization": "Bearer good-tok"},
    ) as ws_hdr:
        assert ws_hdr.receive_json()["type"] == "room_snapshot"

    client.cookies.set("hub_session", "good-tok")
    with client.websocket_connect(f"/api/v1/nexscore/rooms/{code}/ws") as ws_cookie:
        assert ws_cookie.receive_json()["type"] == "room_snapshot"

