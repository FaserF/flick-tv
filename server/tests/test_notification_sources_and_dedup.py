# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for Wave 5 Notification Sources, HA Domain Translators & Single-Pass Dedup."""

from __future__ import annotations

import os
import time
from typing import Any
from unittest.mock import AsyncMock, patch

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-key-for-unit-tests-only-32b")

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer

from server.hermes_hub import ha_domain_sources as ha_domains
from server.hermes_hub import ha_mail_hub_translator as mail_tx
from server.hermes_hub import ha_notification_client as ha_client
from server.hermes_hub import notification_ai_assistant as ai_assistant
from server.hermes_hub import notification_mesh as mesh
from server.hermes_hub import notification_source_registry as registry
from server.hermes_hub import notification_vector_learner as learner
from server.presets import get_preset


@pytest.fixture(autouse=True)
def _reset_wave5_state(tmp_path: Any, monkeypatch: pytest.MonkeyPatch) -> None:
    learner.reset_memory_stores()
    mesh.reset_mesh_store()
    mail_tx.reset_mail_watermarks()
    registry.reset_source_registry(register_defaults=True)
    ai_assistant.reset_triage_cache()
    monkeypatch.setattr(mesh, "MESH_FILE", str(tmp_path / "mesh.json"))
    monkeypatch.setattr(learner, "ensure_schema", AsyncMock(return_value=False))
    monkeypatch.setattr(learner, "embed_text", AsyncMock(return_value=None))


class _ReadOnlyDummySource:
    plugin_id = "test-readonly-source"

    def __init__(self) -> None:
        self.capabilities = registry.NotificationSourceCapabilities(
            access_mode="read_only",
            can_poll=True,
            can_dismiss_remote=True,
            can_execute_action=True,
            can_reply_remote=True,
            can_mark_read_remote=True,
            default_on=False,
            label="Read-Only Dummy",
            domain="dummy",
        )

    async def poll(self, user_ctx: dict[str, Any]) -> list[dict[str, Any]]:
        return [
            {
                "source": "dummy",
                "source_plugin_id": self.plugin_id,
                "dedup_key": "dummy:1",
                "os_key": "d1",
                "package_name": "test.dummy",
                "title": "Read-only alert",
                "body": "Informational event from read-only sensor",
                "skip_llm": True,
            }
        ]

    async def dismiss_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        return {"ok": True}

    async def execute_action(self, item: dict[str, Any], action_id: str, payload: dict[str, Any] | None = None) -> dict[str, Any]:
        return {"ok": True}

    async def reply_remote(self, item: dict[str, Any], text: str) -> dict[str, Any]:
        return {"ok": True}

    async def mark_read_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        return {"ok": True}


def test_core_and_opt_in_sources_registered_and_preset_defaults() -> None:
    sources = {s["plugin_id"]: s for s in registry.list_source_plugins(plugin_defaults={})}
    core_ids = {
        "source-android-os",
        "source-windows-os",
        "source-redroid",
        "source-ha-notifications",
        "source-wellbeing",
        "source-system-live",
    }
    opt_in_ids = {
        "ha-mydealz-deals",
        "ha-foodsharing-alerts",
        "ha-mail-hub-notify",
        "ha-kadermanager-events",
    }
    assert core_ids.issubset(sources.keys())
    assert opt_in_ids.issubset(sources.keys())
    for cid in core_ids:
        assert sources[cid]["default_on"] is True
        assert sources[cid]["enabled"] is True
    for oid in opt_in_ids:
        assert sources[oid]["default_on"] is False
        assert sources[oid]["enabled"] is False

    faserf_defaults = get_preset("faserf_default")["plugin_defaults"]
    for oid in opt_in_ids:
        assert faserf_defaults[oid] is True
        assert registry.is_source_enabled(oid, plugin_defaults=faserf_defaults) is True


@pytest.mark.asyncio
async def test_read_only_enforcement_blocks_remote_but_allows_local_dismiss() -> None:
    ro = _ReadOnlyDummySource()
    registry.register_source_plugin(ro)
    item = {"id": "nm_ro", "source_plugin_id": ro.plugin_id, "os_key": "d1"}

    for res in (
        await registry.dispatch_source_dismiss(ro.plugin_id, item),
        await registry.dispatch_source_action(ro.plugin_id, item, "ack"),
        await registry.dispatch_source_reply(ro.plugin_id, item, "hello"),
        await registry.dispatch_source_mark_read(ro.plugin_id, item),
    ):
        assert res["ok"] is False
        assert res["error"] == "read_only_source"

    with patch.object(mesh, "publish_sync_event", AsyncMock()):
        ingested = await mesh.ingest_mesh_notification(
            {
                "source": "dummy",
                "source_plugin_id": ro.plugin_id,
                "access_mode": "read_only",
                "dedup_key": "dummy:1",
                "package_name": "test.dummy",
                "title": "Read-only alert",
                "body": "Local archive still works",
                "skip_llm": True,
            },
            allow_llm=False,
        )
        mid = ingested["item"]["id"]
        dismissed = await mesh.dismiss_mesh_notification(mid, mode="user", user_id="u1")
        assert dismissed is not None
        assert dismissed["ok"] is True
        assert dismissed["item"]["state"] == "dismissed_user"
        assert dismissed["remote_dismiss"]["error"] == "read_only_source"


@pytest.mark.asyncio
async def test_ha_sso_binding_and_persistent_notification_dismiss() -> None:
    fake_states = [
        {
            "entity_id": "person.alex",
            "state": "home",
            "attributes": {"friendly_name": "Alex", "user_id": "ha-uid-42"},
        },
        {
            "entity_id": "persistent_notification.backup_warn",
            "state": "notifying",
            "attributes": {"notification_id": "backup_warn", "title": "Backup warning", "message": "Disk usage high"},
        },
        {
            "entity_id": "sensor.alex_targeted_alert",
            "state": "active",
            "attributes": {"is_notification": True, "target_user": "alex", "title": "Gate open", "message": "Side gate left open"},
        },
        {
            "entity_id": "sensor.other_targeted_alert",
            "state": "active",
            "attributes": {"is_notification": True, "target_user": "other", "title": "Ignore", "message": "Not for alex"},
        },
    ]
    ctx = await ha_client.resolve_ha_user_context(
        "u1",
        oidc_claims={"sub": "ha-uid-42", "preferred_username": "alex", "email": "alex@example.org"},
        states=fake_states,
        ha_config={"location_name": "Test Home", "version": "2026.12.0"},
    )
    assert ctx["slug"] == "alex"
    assert ctx["person_entity"] == "person.alex"
    assert ctx["ha_location_name"] == "Test Home"

    ha_src = registry.get_source_plugin("source-ha-notifications")
    assert ha_src is not None
    with (
        patch.object(registry, "ha_get_states", AsyncMock(return_value=fake_states)),
        patch.object(registry, "ha_call_service", AsyncMock(return_value={"ok": True})) as mock_svc,
    ):
        items = await ha_src.poll(ctx)
        assert len(items) == 2
        assert {it["title"] for it in items} == {"Backup warning", "Gate open"}

        dismiss_res = await ha_src.dismiss_remote(items[0])
        assert dismiss_res["ok"] is True
        mock_svc.assert_awaited_once_with("persistent_notification", "dismiss", {"notification_id": "backup_warn"})


@pytest.mark.asyncio
async def test_mydealz_and_foodsharing_domain_sources() -> None:
    pepper_states = [
        {
            "entity_id": "sensor.mydealz_freshest_deal",
            "state": "1",
            "attributes": {"deals": [{"id": "d100", "title": "USB-C Dock 49€", "price": "49€", "temperature": 310, "keyword": "dock"}]},
        },
        {
            "entity_id": "sensor.mydealz_keyword_alerts",
            "state": "1",
            "attributes": {"deals": [{"id": "d100", "title": "USB-C Dock 49€"}]},  # duplicate id
        },
        {
            "entity_id": "binary_sensor.mydealz_price_error_available",
            "state": "on",
            "attributes": {"id": "d200", "title": "Price Error Monitor", "temperature": 950},
        },
    ]
    pepper = ha_domains.HaMyDealzDealsSource()
    with (
        patch.object(ha_domains, "ha_get_states", AsyncMock(return_value=pepper_states)),
        patch.object(ha_domains, "ha_call_service", AsyncMock(return_value={"ok": True})) as mock_svc,
    ):
        deals = await pepper.poll({"slug": "alex"})
        assert len(deals) == 2  # d100 deduped
        assert (await pepper.execute_action(deals[0], "refresh"))["ok"] is True
        assert (await pepper.execute_action(deals[0], "set_search_query", {"query": "ssd"}))["ok"] is True
        mute = await pepper.execute_action(deals[0], "mute_keyword")
        assert mute["ok"] is True and mute["keyword"] == "dock"
        assert mock_svc.await_count == 2
        assert len(await learner.list_reflex_playbooks("ha.pepper")) == 1

    fs_states = [
        {
            "entity_id": "sensor.foodsharing_account_main_unread_messages",
            "state": "1",
            "attributes": {"items": [{"id": "m1", "title": "Pickup message", "message": "Can you come at 18:00?"}]},
        },
        {
            "entity_id": "sensor.foodsharing_account_main_upcoming_pickups",
            "state": "1",
            "attributes": {"items": [{"id": "p1", "title": "Bakery pickup", "message": "Tonight 20:00"}]},
        },
        {
            "entity_id": "sensor.location_home_baskets",
            "state": "2",
            "attributes": {
                "baskets": [
                    {"id": "b1", "title": "Apples basket"},
                    {"id": "b1", "title": "Apples basket duplicate"},
                ]
            },
        },
    ]
    fs = ha_domains.HaFoodsharingAlertsSource()
    with (
        patch.object(ha_domains, "ha_get_states", AsyncMock(return_value=fs_states)),
        patch.object(ha_domains, "ha_call_service", AsyncMock(return_value={"ok": True})) as mock_svc,
    ):
        fs_items = await fs.poll({"slug": "alex"})
        assert len(fs_items) == 3  # basket b1 deduped
        basket_item = next(x for x in fs_items if x["metadata"]["type"] == "basket")
        assert (await fs.execute_action(basket_item, "request_basket", {"message": "On my way"}))["ok"] is True
        assert (await fs.execute_action(basket_item, "close_basket"))["ok"] is True
        assert mock_svc.await_count == 2


@pytest.mark.asyncio
async def test_mail_hub_zero_token_filter_watermark_thread_coalescing_and_fallback() -> None:
    mail_src = ha_domains.HaMailHubNotifySource()
    fake_states = [
        {
            "entity_id": "binary_sensor.mail_work_authentication_required",
            "state": "on",
            "attributes": {"account_id": "work"},
        }
    ]
    unread_batch = [
        {
            "account_id": "personal",
            "uid": "101",
            "from": "newsletter@shop.example",
            "subject": "Weekly Digest #42 - Big Sale 50% off",
            "snippet": "Check our deals and unsubscribe anytime.",
            "headers": {"List-Unsubscribe": "<mailto:unsub@shop.example>"},
        },
        {
            "account_id": "personal",
            "uid": "102",
            "from": "bob@example.org",
            "subject": "[Team] Dinner plans Friday",
            "snippet": "Are we still meeting around seven thirty at the Italian place?",
            "headers": {},
        },
        {
            "account_id": "personal",
            "uid": "103",
            "from": "bob@example.org",
            "subject": "Re: [Team] Dinner plans Friday",
            "snippet": "Let me know if you prefer eight instead so I can reserve.",
            "headers": {},
        },
    ]

    with (
        patch.object(mail_tx, "ha_get_states", AsyncMock(return_value=fake_states)),
        patch.object(mail_tx, "ha_get_json", AsyncMock(return_value=None)),  # triggers service fallback
        patch.object(mail_tx, "ha_call_service", AsyncMock(return_value={"ok": True, "data": {"service_response": {"messages": unread_batch}}})) as mock_svc,
        patch.object(ai_assistant, "omniroute_chat_json", AsyncMock(return_value=None)) as mock_llm,
    ):
        items = await mail_src.poll({"slug": "alex"})
        # 1 auth alert + 1 newsletter (dismissed_ai) + 1 coalesced thread (102 + 103)
        assert len(items) == 3
        auth_item = next(i for i in items if i["dedup_key"] == "mail_hub:auth:work")
        promo_item = next(i for i in items if i["category"] == "promo")
        thread_item = next(i for i in items if i["metadata"].get("thread_count") == 2)

        assert auth_item["priority"] == 5
        assert promo_item["state"] == "dismissed_ai"
        assert promo_item["skip_llm"] is True
        assert promo_item["llm_tokens"] == 0
        assert thread_item["can_reply"] is True
        assert {a["id"] for a in thread_item["actions"]} == {"mark_read", "delete_message", "draft_reply"}

        # Ingest newsletter -> 0 LLM calls
        res = await mesh.ingest_mesh_notification(promo_item, allow_llm=True)
        assert res["item"]["state"] == "dismissed_ai"
        assert mock_llm.call_count == 0

        # Watermark check: polling same batch again yields NO duplicate mail translations
        second_poll = await mail_src.poll({"slug": "alex"})
        assert all(i["dedup_key"] == "mail_hub:auth:work" for i in second_poll)

        # Remote actions route to mail_hub services
        assert (await mail_src.execute_action(thread_item, "mark_read"))["ok"] is True
        assert (await mail_src.execute_action(thread_item, "delete_message"))["ok"] is True
        assert (await mail_src.execute_action(thread_item, "draft_reply", {"text": "Eight o clock works great for me."}))["ok"] is True
        called_services = [(c.args[0], c.args[1]) for c in mock_svc.await_args_list]
        assert ("mail_hub", "list_unread") in called_services
        assert ("mail_hub", "mark_read") in called_services
        assert ("mail_hub", "delete_message") in called_services
        assert ("mail_hub", "send_mail") in called_services


@pytest.mark.asyncio
async def test_kadermanager_auto_degrades_read_only_and_upgrades_full_access() -> None:
    soon_iso = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() + 3600))
    far_iso = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() + 10 * 86400))
    states = [
        {
            "entity_id": "sensor.kadermanager_training_fri",
            "state": "open",
            "attributes": {
                "event_id": "ev_1",
                "friendly_name": "Friday Training",
                "no_response_players": ["Alex"],
                "start_time": far_iso,
                "url": "https://example.org/events/ev_1",
            },
        },
        {
            "entity_id": "sensor.kadermanager_match_sat",
            "state": "open",
            "attributes": {
                "event_id": "ev_2",
                "friendly_name": "Saturday Match",
                "no_response_players": [],
                "start_time": soon_iso,
                "new_comments": ["Meet 30m earlier"],
                "url": "https://example.org/events/ev_2",
            },
        },
        {
            "entity_id": "sensor.kadermanager_future_event",
            "state": "open",
            "attributes": {"event_id": "ev_3", "no_response_players": ["Other"], "start_time": far_iso},
        },
    ]

    km = ha_domains.HaKadermanagerEventsSource()
    # Sensor-only HA instance -> degrades to read_only
    with (
        patch.object(ha_domains, "ha_get_services", AsyncMock(return_value=[{"domain": "light", "services": {"turn_on": {}}}])),
        patch.object(ha_domains, "ha_get_states", AsyncMock(return_value=states)),
    ):
        items = await km.poll({"slug": "alex", "username": "alex"})
        assert km.capabilities.access_mode == "read_only"
        assert len(items) == 2
        assert all(i["actions"] == [{"id": "open_event", "label": "Open Event / RSVP", "type": "link", "url": i["metadata"]["url"]}] for i in items)
        denied = await km.execute_action(items[0], "rsvp_yes")
        assert denied["ok"] is False and denied["error"] == "read_only_source"

    # Write service detected -> upgrades to full_access
    with (
        patch.object(ha_domains, "ha_get_services", AsyncMock(return_value=[{"domain": "kadermanager", "services": {"rsvp": {}}}])),
        patch.object(ha_domains, "ha_get_states", AsyncMock(return_value=states)),
        patch.object(ha_domains, "ha_call_service", AsyncMock(return_value={"ok": True})) as mock_svc,
    ):
        items_rw = await km.poll({"slug": "alex", "username": "alex"})
        assert km.capabilities.access_mode == "full_access"
        assert (await km.execute_action(items_rw[0], "rsvp_yes"))["ok"] is True
        mock_svc.assert_awaited_once()


@pytest.mark.asyncio
async def test_single_pass_fingerprint_and_semantic_dedup_zero_duplicate_llm() -> None:
    payload = {
        "source_plugin_id": "ha-mail-hub-notify",
        "dedup_key": "mail:1",
        "package_name": "ha.mail_hub",
        "title": "Invoice ready",
        "body": "Your monthly cloud invoice is available for review in the portal.",
    }
    llm_resp = {"category": "invoice", "priority": 3, "summary": "Invoice ready", "soft_dismiss": False, "draft_reply": None}
    with patch.object(ai_assistant, "omniroute_chat_json", AsyncMock(return_value=llm_resp)) as mock_llm:
        first = await ai_assistant.triage_notification(payload, allow_llm=True)
        second = await ai_assistant.triage_notification(payload, allow_llm=True)
        assert mock_llm.call_count == 1
        assert first["tier"] == "tier2_omniroute:auto/fast"
        assert second["tier"] == "tier0_fingerprint_cache"
        assert second["skipped_llm"] is True
        assert second["llm_tokens"] == 0

    # Semantic duplicate >= 0.94 skips LLM completely
    vec = [1.0] + [0.0] * 383
    await learner.upsert_ledger_entry(
        {"id": "nm_sem", "package_name": "ha.mail_hub", "title": "Parcel delivered", "body": "DHL package left at front door.", "state": "active"},
        embedding=vec,
    )
    with (
        patch.object(learner, "embed_text", AsyncMock(return_value=vec)),
        patch.object(ai_assistant, "omniroute_chat_json", AsyncMock(return_value=llm_resp)) as mock_llm2,
    ):
        sem = await ai_assistant.triage_notification(
            {"source_plugin_id": "ha-mail-hub-notify", "dedup_key": "mail:2", "package_name": "ha.mail_hub", "title": "DHL delivery", "body": "Package delivered at door"},
            allow_llm=True,
        )
        assert sem["tier"] == "tier0_dedup"
        assert sem["skipped_llm"] is True
        assert sem["llm_tokens"] == 0
        assert mock_llm2.call_count == 0


@pytest.mark.asyncio
async def test_sources_http_routes_and_state_hash_delta_skip() -> None:
    app = web.Application()
    app.router.add_routes(registry.notification_source_routes)

    with (
        patch.object(registry, "_authorized_user", return_value="u1"),
        patch.object(
            registry,
            "resolve_ha_user_context",
            AsyncMock(return_value={"user_id": "u1", "slug": "alex", "person_entity": "person.alex"}),
        ),
        patch.object(
            registry,
            "ha_get_states",
            AsyncMock(
                return_value=[
                    {
                        "entity_id": "persistent_notification.test_1",
                        "state": "notifying",
                        "attributes": {"notification_id": "test_1", "title": "Update", "message": "Core updated"},
                    }
                ]
            ),
        ),
        patch.object(ai_assistant, "omniroute_chat_json", AsyncMock(return_value=None)) as mock_llm,
    ):
        async with TestClient(TestServer(app)) as client:
            r_list = await client.get("/api/v1/notifications/sources")
            assert r_list.status == 200
            data = await r_list.json()
            assert data["ok"] is True
            assert data["count"] >= 10

            r_sync1 = await client.post("/api/v1/notifications/sources/sync", json={"source_ids": ["source-ha-notifications"], "allow_llm": True})
            s1 = await r_sync1.json()
            assert s1["ok"] is True
            assert s1["ingested"] == 1
            assert s1["sources"]["source-ha-notifications"]["skipped"] is False

            # Second sync with unchanged HA state hash skips completely (0 LLM tokens!)
            llm_calls_after_first = mock_llm.call_count
            r_sync2 = await client.post("/api/v1/notifications/sources/sync", json={"source_ids": ["source-ha-notifications"], "allow_llm": True})
            s2 = await r_sync2.json()
            assert s2["ok"] is True
            assert s2["ingested"] == 0
            assert s2["sources"]["source-ha-notifications"]["skipped"] is True
            assert s2["sources"]["source-ha-notifications"]["llm_tokens"] == 0
            assert mock_llm.call_count == llm_calls_after_first
