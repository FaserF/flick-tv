"""Tests for launcher_insights_routes PG18 pgvector ingestion, redaction, and closed-loop enrichment."""

from __future__ import annotations

import json
import os
import time
from typing import Any
from unittest.mock import AsyncMock, MagicMock, patch

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-key-for-unit-tests-only-32b")

import pytest
from aiohttp.test_utils import make_mocked_request

from server.hermes_hub import launcher_insights_routes as mod


class _FakeCursor:
    def __init__(self, sink: list[tuple[str, Any]], fetch_map: dict[str, list[tuple[Any, ...]]] | None = None) -> None:
        self.sink = sink
        self.fetch_map = fetch_map or {}
        self._last_sql = ""

    def __enter__(self) -> _FakeCursor:
        return self

    def __exit__(self, *_args: object) -> None:
        pass

    def execute(self, sql: str, params: Any = None) -> None:
        self._last_sql = sql
        self.sink.append((sql, params))

    def fetchall(self) -> list[tuple[Any, ...]]:
        for marker, rows in self.fetch_map.items():
            if marker in self._last_sql:
                return rows
        return []


class _FakePg:
    def __init__(self, fetch_map: dict[str, list[tuple[Any, ...]]] | None = None) -> None:
        self.queries: list[tuple[str, Any]] = []
        self.fetch_map = fetch_map or {}

    def cursor(self) -> _FakeCursor:
        return _FakeCursor(self.queries, self.fetch_map)


@pytest.mark.asyncio
async def test_ingest_filters_noise_redacts_secrets_and_writes_384_vector() -> None:
    fake_pg = _FakePg()
    fake_vec = [0.01] * 384
    fake_token = "sk-" + "1234567890abcdef"
    payload = {
        "device_id": "tcl-tv",
        "device_role": "tv",
        "items": [
            {"category": "invalid_cat", "action": "x", "summary": "should be dropped completely"},
            {"category": "temporal_routine", "action": "com.android.systemui", "summary": "noisy system ui event"},
            {
                "category": "active_context",
                "topic_key": "search_anime",
                "title": "Search anime",
                "summary": f"User searched anime with leaked {fake_token} token",
                "domain": "launcher_context",
                "action": "search",
                "weekday": 4,
                "hour": 21,
                "ttl_days": 14,
            },
            {
                "category": "wellness_feedback",
                "topic_key": "eye_care_snooze_week",
                "title": "Vacation snooze",
                "summary": "User snoozed eye_care alerts for 7 days during vacation",
                "domain": "launcher_wellness",
                "action": "snoozed_week",
                "weekday": 4,
                "hour": 22,
                "ttl_days": 7,
                "metadata": {"topic": "eye_care"},
            },
        ],
    }
    req = make_mocked_request("POST", "/api/v1/launcher/insights")
    req.json = AsyncMock(return_value=payload)  # type: ignore[method-assign]

    with (
        patch.object(mod, "_require_launcher_auth", return_value=None),
        patch.object(mod, "get_pooled_pg", return_value=fake_pg),
        patch.object(mod, "_fetch_query_embedding", AsyncMock(return_value=fake_vec)),
        patch.object(mod.memory_engine, "record_habit_event", MagicMock()) as habit_mock,
    ):
        resp = await mod.ingest_launcher_insights(req)

    body = json.loads(resp.text)
    assert resp.status == 200
    assert body["ok"] is True
    assert body["accepted"] == 2
    assert body["dropped"] == 2
    assert body["embedded"] == 2
    assert body["pg_written"] == 2
    assert habit_mock.call_count == 2

    rag_inserts = [q for q in fake_pg.queries if "INSERT INTO rag_chunks" in q[0]]
    assert len(rag_inserts) == 2
    assert fake_token not in str(rag_inserts[0][1])
    assert "[REDACTED_SECRET]" in str(rag_inserts[0][1])
    assert "INTERVAL '14 days'" in rag_inserts[0][0]
    assert "INTERVAL '7 days'" in rag_inserts[1][0]


def test_compute_enrichment_profile_returns_adaptive_offset_snooze_and_boosts() -> None:
    future_ms = int(time.time() * 1000) + 86_400_000
    fake_pg = _FakePg(
        fetch_map={
            "semantic_preferences": [
                ("eye_care.snooze.eye_care", str(future_ms)),
                ("media.evening_preset.tv", "movie_night"),
            ],
            "launcher_wellness": [
                ("quick_dismissed", 5),
                ("break_accepted", 1),
            ],
            "launcher_routine": [
                ("launcher_media", "jellyfin", 12),
                ("launcher_routine", "light.wohnzimmer", 6),
            ],
        }
    )
    with patch.object(mod, "get_pooled_pg", return_value=fake_pg):
        profile = mod.compute_enrichment_profile("tv", weekday=4, hour=21)

    assert profile["ok"] is True
    assert profile["adaptive_break_offset_min"] == 30
    assert profile["active_topic_snoozes"]["eye_care"] == future_ms
    assert profile["preferred_evening_preset"] == "movie_night"
    assert "MEDIA_CONTINUITY_AI" in profile["boosted_providers"]
    assert "SMART_HOME" in profile["boosted_providers"]
