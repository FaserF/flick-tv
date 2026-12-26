# SPDX-License-Identifier: GPL-3.0-only
"""Tests for the CUSM-based NexScore Gamification Engine."""

from __future__ import annotations

import json
from datetime import UTC, datetime, timedelta
from pathlib import Path
from types import SimpleNamespace

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.nexscore import (
    EXP_FACTOR,
    NexScoreGamificationService,
    NexScoreRoomManager,
    NexScoreSyncStore,
    build_nexscore_router,
    load_deck,
)
from server.nexscore.gamification_catalog import (
    AVATAR_FRAMES,
    DAILY_QUEST_TEMPLATES,
    DIGITAL_GAMES,
    PARTY_DECK_GAMES,
    SCOREBOARD_GAMES,
    SUDOKU_VARIANTS,
    UNLOCKABLE_TITLES,
)


def _build_env(tmp_path: Path) -> tuple[TestClient, NexScoreSyncStore, NexScoreGamificationService]:
    store = NexScoreSyncStore(tmp_path / "nexscore")
    service = NexScoreGamificationService(store)
    state = SimpleNamespace(
        data_dir=tmp_path,
        options={"nexscore_enabled": True, "gamification_enabled": True},
        ui_prefs={},
        nexscore_rooms=NexScoreRoomManager(),
        nexscore_sync_store=store,
        nexscore_gamification=service,
    )
    app = FastAPI()
    app.include_router(build_nexscore_router(state))
    return TestClient(app), store, service


def test_catalog_coverage_and_quadratic_curve(tmp_path: Path) -> None:
    _, _, svc = _build_env(tmp_path)
    assert EXP_FACTOR == 250
    assert len(SCOREBOARD_GAMES) == 11
    assert len(DIGITAL_GAMES) == 7
    assert len(PARTY_DECK_GAMES) == 4
    assert len(SUDOKU_VARIANTS) == 4
    assert len(DAILY_QUEST_TEMPLATES) >= 12
    assert len(UNLOCKABLE_TITLES) >= 20
    assert len(AVATAR_FRAMES) >= 10

    assert svc.calculate_level(0) == 1
    assert svc.calculate_level(249) == 1
    assert svc.calculate_level(250) == 2
    assert svc.calculate_level(1000) == 3
    assert svc.get_level_thresholds(1) == (0, 250)
    assert svc.get_level_thresholds(3) == (1000, 2250)
    assert svc.get_max_achievable_level() >= 10


def test_daily_level_cap_preserves_achievement_xp(tmp_path: Path) -> None:
    _, store, svc = _build_env(tmp_path)
    day1 = datetime(2026, 12, 20, 12, 0, tzinfo=UTC)
    day2 = day1 + timedelta(days=1)

    res = svc.evaluate_session(
        {
            "id": "cap_s1",
            "game_id": "sudoku_classic",
            "difficulty": "expert",
            "mistakes": 0,
            "duration_s": 120,
            "daily_streak": 30,
            "players": [
                {"id": "alice", "name": "Alice", "rank": 1, "won": True, "comeback": True},
                *[{"id": f"p{i}", "name": f"P{i}", "rank": i + 2, "won": False} for i in range(5)],
            ],
            "platforms": ["web", "android"],
            "client_hour": 1,
        },
        now=day1,
    )
    award = res["awards_by_player"]["alice"]
    assert award["xp_total"] >= 4000  # Exceeds Level 5 threshold with preserved achievement XP
    assert award["level_capped"] is True
    assert award["level_after"] == 4  # day_start 1 + max 3

    # Next UTC day lifts cap and advances visible level to true XP level
    profile_day2 = svc.get_profile("alice", now=day2)
    assert profile_day2["level"] == svc.calculate_level(profile_day2["xp"])
    assert profile_day2["level"] >= 5
    assert store.get_record("gamification", "alice")["xp"] == award["xp_total"]


def test_session_xp_breakdown_bots_spam_and_idempotency(tmp_path: Path) -> None:
    _, _, svc = _build_env(tmp_path)
    # Party base 30, rank 1 +60, 4 players 1.3x, streak 11 -> 1.5x cap, win streak 7 -> +50 cap
    bd = svc.compute_session_xp(
        game_id="sipdeck",
        rank=1,
        won=True,
        player_count=4,
        play_streak=15,
        win_streak=9,
    )
    assert bd["base_xp"] == 30
    assert bd["placement_bonus"] == 60
    assert bd["multiplayer_scale"] == 1.30
    assert bd["play_streak_multiplier"] == 1.5
    assert bd["win_streak_bonus"] == 50
    assert bd["total_xp"] == round((30 + 60) * 1.30 * 1.5) + 50

    # Sudoku expert base 150
    sb = svc.compute_session_xp(game_id="sudoku", rank=1, won=True, player_count=1, play_streak=1, win_streak=1, difficulty="expert")
    assert sb["base_xp"] == 150

    # Rapid spam (<30s) skipped
    spam = svc.evaluate_session({"id": "fast", "game_id": "uno", "duration_s": 12, "players": [{"id": "p1"}]})
    assert spam["skipped"] is True
    assert spam["reason"] == "session_too_short"

    # Bots excluded, double-submit idempotent
    sess = {
        "id": "match_42",
        "game_id": "blackjack",
        "duration_s": 90,
        "players": [
            {"id": "human1", "name": "Human", "rank": 1, "won": True},
            {"id": "bot1", "name": "Bot", "rank": 2, "won": False, "isBot": True},
            {"id": "bot2", "name": "Bot2", "rank": 3, "won": False, "is_bot": True},
        ],
    }
    first = svc.evaluate_session(sess)
    assert list(first["awards_by_player"].keys()) == ["human1"]
    second = svc.evaluate_session(sess)
    assert second["awards_by_player"]["human1"]["skipped"] is True
    assert second["awards_by_player"]["human1"]["reason"] == "duplicate_session"


def test_streaks_and_md5_anti_repeat_daily_quests(tmp_path: Path) -> None:
    _, _, svc = _build_env(tmp_path)
    day1 = datetime(2026, 12, 10, 14, 0, tzinfo=UTC)
    day2 = day1 + timedelta(days=1)

    p = svc._load_profile("p1")
    q_d1_a = svc.get_or_generate_daily_quests("p1", p, now=day1)
    q_d1_b = svc.get_or_generate_daily_quests("p1", p, now=day1)
    assert [q["id"] for q in q_d1_a] == [q["id"] for q in q_d1_b]
    assert len(q_d1_a) == 2

    q_d2 = svc.get_or_generate_daily_quests("p1", p, now=day2)
    assert len(q_d2) == 2
    assert {q["id"] for q in q_d1_a}.isdisjoint(q["id"] for q in q_d2)

    svc.evaluate_session({"id": "s1", "game_id": "uno", "players": [{"id": "p1", "rank": 1, "won": True}]}, now=day1)
    r2 = svc.evaluate_session({"id": "s2", "game_id": "uno", "players": [{"id": "p1", "rank": 1, "won": True}]}, now=day2)
    assert r2["awards_by_player"]["p1"]["play_streak"] == 2
    assert r2["awards_by_player"]["p1"]["win_streak"] == 2


def test_five_leaderboard_modes_tie_ranks_and_gdpr_reciprocity(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("NEXSCORE_ENABLED", raising=False)
    client, _, svc = _build_env(tmp_path)
    now = datetime(2026, 12, 26, 10, 0, tzinfo=UTC)

    # Give alice and bob identical XP/level via identical session
    for pid, name in (("alice", "Alice"), ("bob", "Bob")):
        svc.evaluate_session(
            {"id": f"tie_{pid}", "game_id": "darts", "players": [{"id": pid, "name": name, "rank": 1, "won": True}]},
            now=now,
        )
    # Give carol lower XP
    svc.evaluate_session(
        {"id": "low_carol", "game_id": "darts", "players": [{"id": "carol", "name": "Carol", "rank": 2, "won": False}]},
        now=now,
    )
    # Give dave high XP then opt him out via preferences cascade
    svc.evaluate_session(
        {"id": "dave_big", "game_id": "volleyball", "players": [{"id": "dave", "name": "Dave", "rank": 1, "won": True}]},
        now=now,
    )
    pref_resp = client.patch("/api/v1/nexscore/gamification/preferences/dave", json={"gamification_enabled": False})
    assert pref_resp.status_code == 200
    assert pref_resp.json()["privacy"]["leaderboard_opted_in"] is False

    alltime = client.get("/api/v1/nexscore/gamification/leaderboard?mode=alltime&requester_id=alice").json()
    assert alltime["leaderboard_visible"] is True
    ranks = [(r["player_id"], r["rank"]) for r in alltime["rankings"]]
    assert ranks == [("alice", 1), ("bob", 1), ("carol", 3)]

    # Reciprocity: opted-out Dave gets empty leaderboard
    dave_lb = client.get("/api/v1/nexscore/gamification/leaderboard?mode=alltime&requester_id=dave").json()
    assert dave_lb["leaderboard_visible"] is False
    assert dave_lb["rankings"] == []

    # Other 4 modes all work cleanly
    for q in ("mode=season", "mode=recent30d", "mode=efficiency", "mode=game&game_id=darts", "mode=game:darts"):
        resp = client.get(f"/api/v1/nexscore/gamification/leaderboard?{q}&requester_id=alice")
        assert resp.status_code == 200
        assert resp.json()["leaderboard_visible"] is True
        assert len(resp.json()["rankings"]) >= 1

    # Invalid title rejected
    bad_title = client.patch("/api/v1/nexscore/gamification/preferences/alice", json={"selected_title": "apex"})
    assert bad_title.status_code == 400


def test_retroactive_backfill_and_ws_session_ended_awards(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("NEXSCORE_ENABLED", raising=False)
    client, store, svc = _build_env(tmp_path)

    # Insert historical session directly into sessions.json
    store.put_record(
        "sessions",
        "hist_1",
        {
            "id": "hist_1",
            "game_id": "volleyball",
            "duration_s": 600,
            "players": [{"id": "eve", "name": "Eve", "rank": 1, "won": True}],
        },
    )
    prof = client.get("/api/v1/nexscore/gamification/profile/eve").json()
    assert prof["xp"] > 0
    assert prof["stats"]["games_played"] == 1
    assert prof["unlocked_count"] >= 1

    # Retroactive check runs at most once per UTC day
    _, extra = svc.run_retroactive_check("eve")
    assert extra == []

    # WS session_ended triggers gamification_awards broadcast
    room_resp = client.post("/api/v1/nexscore/rooms", json={"game_id": "wizard", "host_name": "Host", "host_id": "h1"})
    code = room_resp.json()["room"]["code"]
    with client.websocket_connect(f"/api/v1/nexscore/rooms/{code}/ws?player_name=Host&player_id=h1") as ws:
        ws.receive_json()  # room_snapshot
        ws.send_json(
            {
                "type": "event",
                "event": "session_ended",
                "payload": {
                    "id": "ws_sess_1",
                    "game_id": "wizard",
                    "is_room": True,
                    "host_id": "h1",
                    "duration_s": 300,
                    "players": [{"id": "h1", "name": "Host", "rank": 1, "won": True, "is_host": True}],
                },
            }
        )
        ev = ws.receive_json()
        assert ev["type"] == "event"
        assert ev["event"] == "session_ended"
        awards = ws.receive_json()
        assert awards["type"] == "gamification_awards"
        assert awards["session_id"] == "ws_sess_1"
        assert awards["awards_by_player"]["h1"]["xp_gained"] > 0

    # REST session-complete idempotency check
    dup = client.post(
        "/api/v1/nexscore/gamification/session-complete",
        json={"id": "ws_sess_1", "game_id": "wizard", "players": [{"id": "h1", "rank": 1, "won": True}]},
    )
    assert dup.status_code == 200
    assert dup.json()["awards_by_player"]["h1"]["skipped"] is True


def test_sync_tombstones_and_gamification_monotonic_merge(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("NEXSCORE_ENABLED", raising=False)
    client, _, _ = _build_env(tmp_path)

    client.post(
        "/api/v1/nexscore/sync",
        json={
            "players": [{"id": "p1", "name": "Alice", "updated_at_ms": 1000}],
            "active_saves": [{"id": "save1", "game_id": "sudoku", "updated_at_ms": 1000}],
            "gamification": [
                {
                    "id": "p1",
                    "xp": 1200,
                    "level": 3,
                    "stats": {"games_played": 10, "wins": 6},
                    "play_streak": {"current": 4, "best": 8},
                    "win_streak": {"current": 2, "best": 5},
                    "unlocked_achievements": {"a1": "2026-01-01T00:00:00Z", "a2": "2026-01-05T00:00:00Z"},
                    "privacy": {"gamification_enabled": True, "leaderboard_opted_in": True},
                    "cosmetics": {"selected_title": "rookie"},
                    "updated_at_ms": 2000,
                }
            ],
        },
    )

    del_resp = client.delete("/api/v1/nexscore/sync/players/p1?updated_at_ms=2500")
    assert del_resp.status_code == 200
    assert del_resp.json()["deleted"] is True

    client.post("/api/v1/nexscore/sync", json={"players": [{"id": "p1", "name": "Stale", "updated_at_ms": 2000}]})
    assert client.get("/api/v1/nexscore/sync").json()["players"][0]["deleted"] is True
    snap_live = client.get("/api/v1/nexscore/sync?include_deleted=false").json()
    assert snap_live["players"] == []
    assert len(snap_live["active_saves"]) == 1

    client.post(
        "/api/v1/nexscore/sync",
        json={
            "gamification": [
                {
                    "id": "p1",
                    "xp": 500,
                    "level": 2,
                    "stats": {"games_played": 14, "wins": 2},
                    "play_streak": {"current": 1, "best": 3},
                    "win_streak": {"current": 0, "best": 9},
                    "unlocked_achievements": {"a1": "2026-02-01T00:00:00Z", "a3": "2026-02-02T00:00:00Z"},
                    "privacy": {"gamification_enabled": False, "leaderboard_opted_in": False},
                    "cosmetics": {"selected_title": "apex"},
                    "updated_at_ms": 3000,
                }
            ]
        },
    )
    g = client.get("/api/v1/nexscore/sync").json()["gamification"][0]
    assert g["xp"] == 1200
    assert g["level"] == 3
    assert g["stats"]["games_played"] == 14
    assert g["stats"]["wins"] == 6
    assert g["play_streak"]["best"] == 8
    assert g["win_streak"]["best"] == 9
    assert g["unlocked_achievements"] == {
        "a1": "2026-01-01T00:00:00Z",
        "a2": "2026-01-05T00:00:00Z",
        "a3": "2026-02-02T00:00:00Z",
    }
    assert g["privacy"]["leaderboard_opted_in"] is False
    assert g["cosmetics"]["selected_title"] == "apex"


def test_deck_include_adult_tag_filtering(tmp_path: Path) -> None:
    deck_file = tmp_path / "sipdeck.json"
    deck_file.write_text(
        json.dumps(
            {
                "deck": "sipdeck",
                "adultOnly": False,
                "part": 1,
                "totalParts": 1,
                "cards": [
                    {"id": "c1", "en": "Safe", "de": "Sicher", "adultOnly": False, "tags": ["fun"]},
                    {"id": "c2", "en": "Flag", "de": "Flagge", "adultOnly": True, "tags": []},
                    {"id": "c3", "en": "Tag", "de": "Marke", "adultOnly": False, "tags": ["18+"]},
                    {"id": "c4", "en": "Alt", "de": "Alt", "adult": True},
                ],
            }
        ),
        encoding="utf-8",
    )
    filtered = load_deck("sipdeck", include_adult=False, lang="de", decks_dir=tmp_path)
    assert filtered["lang"] == "de"
    assert filtered["cardCount"] == 1
    assert filtered["cards"][0]["id"] == "c1"
