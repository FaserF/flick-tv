"""Regression tests for Track 2D: AegisBot notify routing, surface-deliver, autopilot, Komodo webhook, pg_pool, on_demand, and tv_screensaver."""

from __future__ import annotations

import json
import os
from typing import Any, Self
from unittest.mock import AsyncMock, MagicMock, patch

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-key-for-unit-tests-only-32b")

import pytest
from aiohttp.test_utils import make_mocked_request

from server.hermes_hub import (
    aegisbot_client,
    autopilot,
    on_demand,
    pg_async_pool,
    surface_deliver,
    tv_screensaver,
)
from server.hermes_hub.webhooks_extra import komodo_webhook
from server.hermes_hub.webhooks_extra_helpers import format_komodo_webhook_event


def test_aegisbot_sync_emergency_gate_and_routing(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("AEGISBOT_URL", raising=False)
    monkeypatch.delenv("AEGISBOT_INTERNAL_URL", raising=False)
    monkeypatch.setenv("TELEGRAM_BOT_TOKEN", "dummy-token")
    monkeypatch.setenv("TELEGRAM_ALLOWED_USER_ID", "123456")

    # Non-emergency is suppressed when AegisBot is unconfigured
    res_normal = aegisbot_client.send_via_aegisbot_sync("Hallo Du", triage_tier="normal")
    assert res_normal["ok"] is False
    assert res_normal["skipped"] is True

    # Emergency uses minimal direct fallback
    mock_resp = MagicMock()
    mock_resp.read.return_value = json.dumps({"ok": True, "result": {"message_id": 77}}).encode("utf-8")
    mock_cm = MagicMock()
    mock_cm.__enter__.return_value = mock_resp
    mock_cm.__exit__.return_value = False
    with patch("urllib.request.urlopen", return_value=mock_cm) as urlopen_mock:
        res_em = aegisbot_client.send_via_aegisbot_sync("CRITICAL: Disk < 50GB", is_emergency=True)
    assert res_em["ok"] is True
    assert res_em["via"] == "emergency_fallback"
    assert urlopen_mock.call_count == 1


@pytest.mark.asyncio
async def test_aegisbot_async_routes_via_aegisbot(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AEGISBOT_URL", "http://aegisbot.local:8077")
    monkeypatch.setenv("AEGISBOT_CONNECTOR_TOKEN", "ab-tok")
    captured: list[tuple[str, dict[str, Any]]] = []

    class _FakeResp:
        status = 200

        async def json(self, **_kwargs: Any) -> dict[str, Any]:
            return {"ok": True, "message_id": 901}

        async def __aenter__(self) -> Self:
            return self

        async def __aexit__(self, *_args: object) -> bool:
            return False

    class _FakeSession:
        def __init__(self, **_kwargs: Any) -> None:
            pass

        def post(self, url: str, json: dict[str, Any], headers: dict[str, str]) -> _FakeResp:
            assert headers.get("Authorization") == "Bearer ab-tok"
            captured.append((url, json))
            return _FakeResp()

        async def __aenter__(self) -> Self:
            return self

        async def __aexit__(self, *_args: object) -> bool:
            return False

    with patch("aiohttp.ClientSession", _FakeSession):
        res = await aegisbot_client.send_via_aegisbot("Deploy fertig", thread_id=312249, tag="ci:1")
    assert res["ok"] is True
    assert res["via"] == "aegisbot"
    assert captured[0][0] == "http://aegisbot.local:8077/api/v1/hermes-connector/notify"
    assert captured[0][1]["thread_id"] == 312249


@pytest.mark.asyncio
async def test_surface_deliver_endpoint_auth_and_delivery(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("HUB_SHARED_SECRET", "surf-secret")
    unauth_req = make_mocked_request("POST", "/api/v1/internal/surface-deliver")
    unauth_resp = await surface_deliver.api_internal_surface_deliver(unauth_req)
    assert unauth_resp.status == 401

    req = make_mocked_request(
        "POST",
        "/api/v1/internal/surface-deliver",
        headers={"Authorization": "Bearer surf-secret"},
    )
    req.json = AsyncMock(  # type: ignore[method-assign]
        return_value={
            "surface": "all",
            "title": "Waschmaschine",
            "message": "Waschgang abgeschlossen",
            "topic": "smarthome",
            "triage_tier": "normal",
        }
    )
    with (
        patch.object(surface_deliver, "route_user_notification", AsyncMock(return_value={"ok": True})),
        patch.object(surface_deliver, "dispatch_push_notification", AsyncMock(return_value={"ok": True})),
        patch.object(surface_deliver, "publish_ntfy", AsyncMock(return_value=True)),
        patch.object(surface_deliver, "maybe_publish_tv_hud_mqtt", AsyncMock(return_value=True)),
    ):
        resp = await surface_deliver.api_internal_surface_deliver(req)
    assert resp.status == 200
    data = json.loads(resp.text)
    assert data["ok"] is True
    assert set(data["delivered"].keys()) >= {"inbox", "push", "ntfy", "tv_hud_mqtt"}


@pytest.mark.asyncio
async def test_autopilot_badge_and_mode() -> None:
    req = make_mocked_request("POST", "/api/autopilot/mode")
    req.json = AsyncMock(return_value={"mode": "safe"})  # type: ignore[method-assign]
    mode_resp = await autopilot.autopilot_set_mode(req)
    assert mode_resp.status == 200
    assert json.loads(mode_resp.text)["mode"] == "safe"

    with patch.object(
        autopilot,
        "get_autopilot_snapshot",
        AsyncMock(
            return_value={
                "passive_income": {
                    "youtube_shorts_factory": {"pending_approval_count": 1},
                    "gumroad_digital_studio": {"pending_review_count": 0},
                },
                "mail_and_office": {"pending_reply_drafts_count": 2},
            }
        ),
    ):
        badge_resp = await autopilot.autopilot_badge(make_mocked_request("GET", "/api/autopilot/badge"))
    badge = json.loads(badge_resp.text)
    assert badge["ok"] is True
    assert badge["mode"] == "safe"
    assert badge["pending_approvals"] == 3


@pytest.mark.asyncio
async def test_komodo_webhook_formats_and_routes(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("KOMODO_WEBHOOK_SECRET", "kom-sec")
    stack, tier, html_txt, notify = format_komodo_webhook_event(
        {"event": "StackBuildFailed", "stack": "jarvis", "status": "failed", "message": "OOM"}
    )
    assert stack == "jarvis"
    assert tier == "urgent"
    assert notify is True
    assert "Komodo [jarvis]" in html_txt

    req = make_mocked_request(
        "POST",
        "/api/webhook/komodo",
        headers={"Authorization": "Bearer kom-sec"},
    )
    req.text = AsyncMock(  # type: ignore[method-assign]
        return_value=json.dumps({"event": "DeployStack", "stack": "jarvis", "status": "ok"})
    )
    with patch("server.hermes_hub.webhooks_extra._send_telegram") as send_mock:
        resp = await komodo_webhook(req)
    assert resp.status == 200
    assert json.loads(resp.text)["triage_tier"] == "normal"
    assert send_mock.call_count == 1


@pytest.mark.asyncio
async def test_pg_pool_safe_fallback(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("POSTGRES_URL", raising=False)
    monkeypatch.delenv("HERMES_PG_DSN", raising=False)
    monkeypatch.delenv("DATABASE_URL", raising=False)
    monkeypatch.setattr(pg_async_pool, "POSTGRES_URL", "")
    monkeypatch.setattr(pg_async_pool, "_SHARED_POOL", None)
    with patch.object(pg_async_pool.pg_state, "get_pg_pool", return_value=None):
        assert await pg_async_pool.ensure_shared_pg_pool() is None
        assert await pg_async_pool.pg_fetch("SELECT 1") == []
        assert await pg_async_pool.pg_execute("SELECT 1") is False


def test_on_demand_android_virtual_targets_oracle_vm() -> None:
    cfg = on_demand.ON_DEMAND_STACKS["android-virtual"]
    assert cfg["backend"] == "oracle_vm"
    assert "Remote VM" in cfg["description"]


@pytest.mark.asyncio
async def test_tv_screensaver_enriches_kitchen_cards() -> None:
    with (
        patch.object(tv_screensaver, "_fetch_dwd_weather", AsyncMock(return_value={"location": "Local", "condition": "sunny"})),
        patch.object(
            tv_screensaver,
            "query_ha_lifestyle_snapshot",
            AsyncMock(
                return_value={
                    "states": {
                        "power_watts": "210",
                        "washing_machine": "Spinning",
                        "airfryer_timer": "4",
                    }
                }
            ),
        ),
        patch.object(tv_screensaver, "query_live_ha_context", AsyncMock(return_value={"lights": ["Küche"], "media": []})),
        patch.object(tv_screensaver, "get_summary", AsyncMock(return_value={"summary": "Alles OK", "stats": {}})),
        patch.object(tv_screensaver, "_fetch_s6_departures", AsyncMock(return_value={"summary": ""})),
        patch.object(tv_screensaver, "fetch_personalized_google_news", AsyncMock(return_value=[])),
        patch.object(tv_screensaver, "get_launcher_wallpaper_items", AsyncMock(return_value=[])),
        patch.object(tv_screensaver, "harvest_wallpapers", AsyncMock(return_value=[{"url": "https://example.com/1.jpg", "title": "T"}])),
        patch.object(tv_screensaver, "load_active_open_loops", return_value=[]),
        patch.object(
            tv_screensaver,
            "_synthesize_gemini_ambient_briefing",
            AsyncMock(return_value={"greeting": "Hallo", "narrative": "Alles ruhig"}),
        ),
    ):
        payload = await tv_screensaver._compute_tv_screensaver_payload()
    assert payload["ok"] is True
    assert len(payload["appliances"]) >= 2
    assert any(c["id"] == "airfryer" for c in payload["appliances"])
    assert payload["autopilot"]["active"] is True
    assert any(card["category"] == "KÜCHE & GERÄTE LIVE" for card in payload["insights"])
