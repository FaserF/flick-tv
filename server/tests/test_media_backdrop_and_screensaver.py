"""Tests for `/api/v1/media/backdrop` and rich screensaver insight formatting."""

from __future__ import annotations

import asyncio
from unittest.mock import AsyncMock, patch

from server.hermes_hub import media_backdrop
from server.hermes_hub.tv_screensaver_insights import (
    build_screensaver_insights_and_kpis,
)


def test_media_backdrop_caches_and_resolves_fallback() -> None:
    media_backdrop._CACHE.clear()
    fake_res = {
        "ok": True,
        "backdrop_url": "https://cdn.example/band_fanart.jpg",
        "artwork_url": "https://cdn.example/band_thumb.jpg",
        "source": "theaudiodb",
        "artist_name": "Example Band",
        "is_widescreen": True,
    }
    with patch.object(media_backdrop, "_resolve_theaudiodb", new=AsyncMock(return_value=fake_res)) as mock_tadb:
        first = asyncio.run(media_backdrop.resolve_media_backdrop(artist="Example Band", title="Song"))
        second = asyncio.run(media_backdrop.resolve_media_backdrop(artist="Example Band", title="Song"))
        assert first == fake_res
        assert second == fake_res
        assert mock_tadb.await_count == 1


def test_media_backdrop_direct_fallback_when_providers_empty() -> None:
    media_backdrop._CACHE.clear()
    with (
        patch.object(media_backdrop, "_resolve_theaudiodb", new=AsyncMock(return_value=None)),
        patch.object(media_backdrop, "_resolve_deezer_artist", new=AsyncMock(return_value=None)),
        patch.object(media_backdrop, "_resolve_itunes_artwork", new=AsyncMock(return_value=None)),
    ):
        res = asyncio.run(
            media_backdrop.resolve_media_backdrop(
                artist="Unknown Artist",
                artwork_url="https://cdn.example/cover.jpg",
            )
        )
        assert res["ok"] is True
        assert res["backdrop_url"] == "https://cdn.example/cover.jpg"
        assert res["source"] == "direct_fallback"


def test_screensaver_insights_rich_warning_and_calendar_no_hardcoded_city() -> None:
    insights, _kpis, _counts = build_screensaver_insights_and_kpis(
        ai_briefing={"greeting": "Hello", "narrative": "All good"},
        weather={
            "location": "Sample City",
            "dwd_warning": "DAUERREGEN",
            "dwd_warning_headline": "Amtliche WARNUNG vor DAUERREGEN",
            "dwd_warning_detail": "Es tritt ergiebiger Dauerregen mit 45 l/m2 auf.",
            "dwd_warning_instruction": "Überflutete Unterführungen meiden.",
            "dwd_warning_timeframe": "14:00–22:00",
            "dwd_warning_level": 2,
            "dwd_warning_region": "Sample District",
            "next_calendar_event": "Dentist (24.12.2026 · 15:00–16:00 Uhr)",
            "next_calendar_detail": "Main Street 4 · Annual checkup · Danach: Dinner",
        },
        news_items=[],
        open_loops=[{"title": "Check backups"}],
        media_recs=[],
        s6_data={},
        headline="Fleet OK",
        summary_bullets=[],
        stats={"containers": 10, "containers_down": 0},
        power_str="120 W",
        lights_on=[],
        appliances=[],
        media_playing=[],
        pc_on=False,
    )
    warn_card = next(c for c in insights if c["category"] == "WETTERWARNUNG")
    assert "Stufe 2" in warn_card["title"]
    assert "14:00–22:00" in warn_card["title"]
    assert "45 l/m2" in warn_card["subtitle"]
    assert "Hinweis:" in warn_card["subtitle"]
    assert "Zorneding" not in warn_card["subtitle"]

    cal_card = next(c for c in insights if c["category"] == "TERMINE & AUFGABEN")
    assert "15:00–16:00" in cal_card["title"]
    assert "Main Street 4" in cal_card["subtitle"]
    assert "Danach: Dinner" in cal_card["subtitle"]
