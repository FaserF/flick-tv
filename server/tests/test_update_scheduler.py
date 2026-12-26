"""Unit tests for Hub update scheduler, settings API, and changelog aggregation."""

from __future__ import annotations

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer

from server.hermes_hub import update_engine_api, update_scheduler


@pytest.fixture(autouse=True)
def isolated_settings(tmp_path):
    update_scheduler.set_settings_path_override(tmp_path / "update_settings.json")
    yield
    update_scheduler.set_settings_path_override(None)


def test_defaults_are_stable_24h():
    cfg = update_scheduler.get_update_settings()
    assert cfg["channel"] == "stable"
    assert cfg["check_interval_hours"] == 24
    assert cfg["auto_update_policy"] == "check_notify"
    assert cfg["silent_install"] is True


def test_switching_to_dev_auto_sets_4h_interval():
    saved = update_scheduler.update_settings({"channel": "dev"})
    assert saved["channel"] == "dev"
    assert saved["check_interval_hours"] == 4

    # Explicit override is honored.
    overridden = update_scheduler.update_settings({"channel": "dev", "check_interval_hours": 12})
    assert overridden["check_interval_hours"] == 12

    # Switching from stable with explicit interval respects explicit value.
    update_scheduler.update_settings({"channel": "stable", "check_interval_hours": 24})
    explicit = update_scheduler.update_settings({"channel": "dev", "check_interval_hours": 6})
    assert explicit["check_interval_hours"] == 6


def test_matches_channel_filters_prereleases():
    assert update_scheduler.matches_channel("v1.2.0", False, "stable") is True
    assert update_scheduler.matches_channel("v1.2.0-beta.1", True, "stable") is False
    assert update_scheduler.matches_channel("v1.2.0-beta.1", True, "beta") is True
    assert update_scheduler.matches_channel("v1.2.0-dev.5", True, "beta") is False
    assert update_scheduler.matches_channel("v1.2.0-dev.5", True, "dev") is True


def test_aggregate_changelog_categorizes_multiple_releases():
    releases = [
        {
            "tag_name": "v2.0.0",
            "prerelease": False,
            "draft": False,
            "published_at": "2026-12-20T10:00:00Z",
            "html_url": "https://example.invalid/v2",
            "body": "## Highlights\n- New OS updater\n## Fixes\n- Fixed crash on boot",
        },
        {
            "tag_name": "v1.5.0",
            "prerelease": False,
            "draft": False,
            "published_at": "2026-12-10T10:00:00Z",
            "html_url": "https://example.invalid/v1.5",
            "body": "## Features\n- Added channel selector\n- Breaking: renamed config key",
        },
        {
            "tag_name": "v1.0.0",
            "prerelease": False,
            "draft": False,
            "published_at": "2026-11-01T10:00:00Z",
            "html_url": "https://example.invalid/v1",
            "body": "- Old release",
        },
    ]
    agg = update_scheduler.aggregate_changelog(releases, from_version="1.0.0", to_version="2.0.0", channel="stable")
    assert [e["tag"] for e in agg["entries"]] == ["v2.0.0", "v1.5.0"]
    assert "New OS updater" in agg["categories"]["highlights"]
    assert "Fixed crash on boot" in agg["categories"]["fixes"]
    assert "Added channel selector" in agg["categories"]["features"]
    assert "Breaking: renamed config key" in agg["categories"]["breaking"]


@pytest.mark.asyncio
async def test_settings_rest_api_auth_and_persistence(monkeypatch):
    authed = {"user": None}
    monkeypatch.setattr(update_engine_api, "request_user", lambda _req: authed["user"])

    app = web.Application()
    app.router.add_routes(update_engine_api.update_engine_routes)

    async with TestClient(TestServer(app)) as client:
        r_unauth_get = await client.get("/api/v1/updates/settings")
        assert r_unauth_get.status == 401

        r_unauth = await client.put("/api/v1/updates/settings", json={"channel": "dev"})
        assert r_unauth.status == 401

        authed["user"] = {"id": "tester"}
        r_get = await client.get("/api/v1/updates/settings")
        assert r_get.status == 200
        data = await r_get.json()
        assert data["settings"]["channel"] == "stable"
        assert data["settings"]["check_interval_hours"] == 24

        r_put = await client.put("/api/v1/updates/settings", json={"channel": "dev"})
        assert r_put.status == 200
        put_data = await r_put.json()
        assert put_data["settings"]["channel"] == "dev"
        assert put_data["settings"]["check_interval_hours"] == 4
