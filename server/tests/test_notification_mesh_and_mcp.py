"""Unit tests for Wave 3 Notification Mesh, AI Assistant, Wellbeing, Redroid, ADB lease & MCP."""

from __future__ import annotations

import asyncio
import json
import os
from typing import Any
from unittest.mock import AsyncMock, patch

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-key-for-unit-tests-only-32b")

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer, make_mocked_request

from server.hermes_hub import (
    mcp_fleet_server,
    mcp_fleet_tools,
    mobile_link_events,
)
from server.hermes_hub import notification_ai_assistant as ai_assistant
from server.hermes_hub import notification_mesh as mesh
from server.hermes_hub import notification_vector_learner as learner
from server.hermes_hub import redroid_notifications as redroid
from server.hermes_hub import tv_remote_adb as adb
from server.hermes_hub import wellbeing_routes as wellbeing


@pytest.fixture(autouse=True)
def _clean_state(tmp_path: Any, monkeypatch: pytest.MonkeyPatch) -> None:
    learner.reset_memory_stores()
    mesh.reset_mesh_store()
    redroid.reset_redroid_state()
    wellbeing.reset_wellbeing_state()
    monkeypatch.setattr(mesh, "MESH_FILE", str(tmp_path / "mesh.json"))
    monkeypatch.setattr(wellbeing, "WELLBEING_FILE", str(tmp_path / "wellbeing.json"))
    # Disable real PG/ONNX HTTP calls during unit tests
    monkeypatch.setattr(learner, "ensure_schema", AsyncMock(return_value=False))
    monkeypatch.setattr(learner, "embed_text", AsyncMock(return_value=None))
    adb._ADB_LEASE_REFCOUNTS.clear()
    for t in list(adb._ADB_LEASE_TIMERS.values()):
        t.cancel()
    adb._ADB_LEASE_TIMERS.clear()


class _FakeWS:
    def __init__(self) -> None:
        self.closed = False
        self.sent: list[dict[str, Any]] = []

    async def send_json(self, frame: dict[str, Any]) -> None:
        self.sent.append(frame)


@pytest.mark.asyncio
async def test_mesh_dedup_origin_keys_dismiss_restore_feedback_and_7d_purge() -> None:
    ws_phone = _FakeWS()
    ws_win = _FakeWS()
    now = 1_700_000_000.0

    with (
        patch.dict(mesh._WS_CONNECTIONS, {"pixel-10-pro": ws_phone, "windows-pc": ws_win}, clear=True),
        patch.object(mesh, "publish_sync_event", AsyncMock()),
    ):
        first = await mesh.ingest_mesh_notification(
            {
                "device_id": "pixel-10-pro",
                "os_key": "android_key_1",
                "package_name": "com.example.chat",
                "title": "Project update",
                "body": "Can we finalize the release schedule before tomorrow evening?",
                "can_reply": True,
                "aicore_category": "work",
                "aicore_priority": 4,
                "aicore_soft_dismiss": True,
                "aicore_draft_reply": "Yes, I will send the finalized schedule tonight.",
            },
            allow_llm=False,
            now=now,
        )
        assert first["duplicate"] is False
        item = first["item"]
        mid = item["id"]
        assert item["state"] == "dismissed_ai"
        assert item["auto_send"] is False
        assert item["ai_draft_reply"] == "Yes, I will send the finalized schedule tonight."

        # Restore from AI soft-dismiss records negative weight feedback
        restored = await mesh.restore_mesh_notification(mid, user_id="u1", now=now + 10)
        assert restored is not None
        assert restored["item"]["state"] == "active"
        assert restored["feedback_recorded"] is True
        assert restored["allow_next_time_prompt"] is True
        weight = await learner.get_preference_weight("com.example.chat", "work")
        assert weight["weight"] < 0.0

        # Second device posts identical notification -> merged origin_os_keys
        dup = await mesh.ingest_mesh_notification(
            {
                "device_id": "windows-pc",
                "os_key": "win_key_9",
                "package_name": "com.example.chat",
                "title": "Project update",
                "body": "Can we finalize the release schedule before tomorrow evening?",
            },
            allow_llm=False,
            now=now + 20,
        )
        assert dup["duplicate"] is True
        assert dup["item"]["origin_os_keys"] == {
            "pixel-10-pro": "android_key_1",
            "windows-pc": "win_key_9",
        }

        # Manual user dismiss broadcasts native OS cancel to ALL origin_os_keys
        dismissed = await mesh.dismiss_mesh_notification(mid, mode="user", user_id="u1", now=now + 30)
        assert dismissed is not None
        assert dismissed["item"]["state"] == "dismissed_user"
        assert len(dismissed["os_dismiss_broadcasts"]) == 2
        assert ws_phone.sent[0]["type"] == "notification_dismiss_os"
        assert ws_phone.sent[0]["data"]["os_key"] == "android_key_1"
        assert ws_win.sent[0]["data"]["os_key"] == "win_key_9"

        # Within 7 days still listed under dismissed tab
        assert len(mesh.list_mesh_notifications(tab="dismissed", now=now + 6 * 86400)) == 1
        # Past 7 days purged
        assert len(mesh.list_mesh_notifications(tab="dismissed", now=now + 8 * 86400)) == 0


@pytest.mark.asyncio
async def test_semantic_dedup_and_reflex_playbook() -> None:
    vec = [1.0] + [0.0] * 383
    await learner.upsert_ledger_entry(
        {
            "id": "nm_existing",
            "package_name": "com.example.mail",
            "title": "Server backup completed",
            "body": "Daily encrypted snapshot finished successfully on node one.",
            "state": "active",
        },
        embedding=vec,
    )
    hit = await learner.find_semantic_duplicate(
        "com.example.mail",
        "Backup finished",
        "Encrypted snapshot done",
        query_embedding=vec,
    )
    assert hit is not None
    assert hit["id"] == "nm_existing"

    rule = await learner.save_reflex_playbook("com.example.alerts", "doorbell", action="allow")
    assert rule["enabled"] is True
    triage = await ai_assistant.triage_notification(
        {"package_name": "com.example.alerts", "title": "Front doorbell", "body": "Motion detected"},
        allow_llm=False,
    )
    assert triage["tier"] == "tier0_reflex"
    assert triage["soft_dismiss"] is False


def test_substantive_draft_filter_rules() -> None:
    long_ctx = "Hey, can you confirm whether we are still meeting at 19:00 tonight?"
    assert ai_assistant.filter_substantive_draft("Short ping", "Yes I will be there at seven.") is None
    assert ai_assistant.filter_substantive_draft(long_ctx, "ok") is None
    assert ai_assistant.filter_substantive_draft(long_ctx, "thanks") is None
    assert ai_assistant.filter_substantive_draft(long_ctx, "danke") is None
    assert ai_assistant.filter_substantive_draft(long_ctx, "super") is None
    assert ai_assistant.filter_substantive_draft(long_ctx, "ok thanks so") is None
    assert ai_assistant.filter_substantive_draft(long_ctx, "Yes I am ready") == "Yes I am ready"


@pytest.mark.asyncio
async def test_ai_cascade_tier2_omniroute_fallback() -> None:
    llm_payload = {
        "category": "chat",
        "priority": 4,
        "summary": "Dinner timing question",
        "soft_dismiss": False,
        "draft_reply": "I can be there around seven thirty tonight.",
    }
    with patch.object(ai_assistant, "omniroute_chat_json", AsyncMock(return_value=llm_payload)) as mock_llm:
        res = await ai_assistant.triage_notification(
            {
                "package_name": "com.example.msg",
                "title": "Dinner plans tonight",
                "body": "Are we still meeting downtown around seven for dinner?",
                "can_reply": True,
            },
            allow_llm=True,
        )
    assert res["tier"] == "tier2_omniroute:auto/fast"
    assert res["ai_draft_reply"] == "I can be there around seven thirty tonight."
    assert res["auto_send"] is False
    assert mock_llm.call_count == 1


@pytest.mark.asyncio
async def test_wellbeing_merge_escalation_suppression_ack_snooze() -> None:
    uid = "u_wb"
    assert wellbeing.compute_escalation_tier(10, 20) is None
    assert wellbeing.compute_escalation_tier(20, 20, step_minutes=10) == "ambient"
    assert wellbeing.compute_escalation_tier(31, 20, step_minutes=10) == "standard"
    assert wellbeing.compute_escalation_tier(42, 20, step_minutes=10) == "nagging"
    assert wellbeing.compute_escalation_tier(55, 20, step_minutes=10) == "critical_overlay"

    with (
        patch.object(wellbeing, "_auth_uid", return_value=uid),
        patch.object(wellbeing, "publish_sync_event", AsyncMock()),
    ):
        req1 = make_mocked_request("POST", "/api/v1/wellbeing/heartbeat")
        req1.json = AsyncMock(
            return_value={
                "device_id": "tv-living",
                "platform": "tv",
                "active_minutes_delta": 25,
                "shorts_minutes_delta": 12,
            }
        )
        r1 = await wellbeing.api_wellbeing_heartbeat(req1)
        assert r1.status == 200

        req2 = make_mocked_request("POST", "/api/v1/wellbeing/heartbeat")
        req2.json = AsyncMock(
            return_value={
                "device_id": "phone-1",
                "platform": "phone",
                "active_minutes_delta": 25,
                "shorts_minutes_delta": 20,
            }
        )
        r2 = await wellbeing.api_wellbeing_heartbeat(req2)
        snap = json.loads(r2.text)
        assert snap["total_screen_minutes"] == 50.0
        assert snap["shorts_minutes"] == 32.0
        assert snap["by_platform"]["tv"] == 25.0
        assert snap["by_platform"]["phone"] == 25.0
        assert snap["reminders"]["stand_up"]["due"] is True
        assert snap["reminders"]["shorts_limit"]["due"] is True

        # Suppression via cinema mode
        req_sup = make_mocked_request("POST", "/api/v1/wellbeing/heartbeat")
        req_sup.json = AsyncMock(
            return_value={"device_id": "win-1", "platform": "windows", "suppression_context": {"cinema_mode": True}}
        )
        r_sup = await wellbeing.api_wellbeing_heartbeat(req_sup)
        snap_sup = json.loads(r_sup.text)
        assert snap_sup["suppressed"] is True
        assert "cinema" in snap_sup["suppression_reasons"]
        assert snap_sup["reminders"]["stand_up"]["due"] is False

        # Snooze & Ack
        req_cfg = make_mocked_request("PATCH", "/api/v1/wellbeing/config")
        req_cfg.json = AsyncMock(return_value={"preset": "strict"})
        r_cfg = await wellbeing.api_wellbeing_patch_config(req_cfg)
        assert json.loads(r_cfg.text)["config"]["max_tier"] == "critical_overlay"

        req_ack = make_mocked_request("POST", "/api/v1/wellbeing/ack")
        req_ack.json = AsyncMock(return_value={"reminder_type": "all"})
        r_ack = await wellbeing.api_wellbeing_ack(req_ack)
        snap_ack = json.loads(r_ack.text)
        assert snap_ack["total_screen_minutes"] == 0.0
        assert snap_ack["shorts_minutes"] == 0.0


@pytest.mark.asyncio
async def test_redroid_isolation_rules_and_roundtrip() -> None:
    physical_ring: list[dict[str, Any]] = []
    ws_map: dict[str, Any] = {"pixel-10-pro": _FakeWS()}

    res = mobile_link_events.handle_incoming_event(
        device_id="redroid-testbed-1",
        event_type="notification_posted",
        data={
            "key": "rd_k1",
            "package": "com.example.sandbox",
            "title": "Build finished",
            "text": "APK ready for verification",
            "can_reply": True,
        },
        ws_connections=ws_map,
        notifications=physical_ring,
        sms_messages=[],
        call_logs=[],
        debug_logs=[],
        ensure_device_fn=lambda did, meta: {"device_id": did},
        log_event_fn=lambda *args: None,
        send_telegram_fn=lambda *args, **kwargs: None,
    )
    assert res["isolated"] is True
    assert res["source"] == "redroid"
    assert res["envelope"]["schema_version"] == "2.0"
    assert physical_ring == []
    assert ws_map["pixel-10-pro"].sent == []
    assert len(redroid.list_redroid_notifications()) == 1

    redroid.set_redroid_app_rule("com.example.noisy", "mute")
    muted = redroid.handle_redroid_notification("redroid-testbed-1", {"package": "com.example.noisy", "title": "Spam"})
    assert muted["filtered"] is True

    with patch("server.hermes_hub.mobile_link.dispatch_mobile_command", AsyncMock(return_value={"ok": True})) as disp:
        rep = await redroid.redroid_reply_notification("redroid-testbed-1", "rd_k1", "Confirmed")
        act = await redroid.redroid_invoke_action("redroid-testbed-1", "rd_k1", "open")
        dis = await redroid.redroid_dismiss_notification("redroid-testbed-1", "rd_k1")
        assert rep["ok"] and act["ok"] and dis["ok"]
        assert dis["removed_local"] is True
        assert disp.call_count == 3


@pytest.mark.asyncio
async def test_adb_ephemeral_lease_auto_disconnects() -> None:
    calls: list[list[str]] = []

    async def _fake_run_adb(args: list[str], timeout: float = 10.0) -> tuple[int, str, str]:
        calls.append(args)
        return 0, "ok", ""

    with patch.object(adb, "_run_adb", side_effect=_fake_run_adb):
        async with adb.with_adb_lease("127.0.0.1:5555", ttl_seconds=0.05, connect=True):
            assert calls == [["connect", "127.0.0.1:5555"]]
            assert adb.active_adb_leases()["127.0.0.1:5555"] == 1
        # Still before idle disconnect
        assert all(c[0] != "devices" for c in calls)
        await asyncio.sleep(0.12)
        assert ["disconnect", "127.0.0.1:5555"] in calls
        assert adb.active_adb_leases() == {}


@pytest.mark.asyncio
async def test_mcp_fleet_server_auth_tools_redaction_and_gates(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("MCP_TOKEN_SMARTHOME_LAUNCHER", "test-mcp-token-xyz")
    app = web.Application()
    app.router.add_routes(mcp_fleet_server.mcp_fleet_routes)

    async with TestClient(TestServer(app)) as client:
        # Unauthorized without Bearer token
        r_unauth = await client.post("/api/mcp", json={"jsonrpc": "2.0", "id": 1, "method": "ping"})
        assert r_unauth.status == 401

        hdrs = {"Authorization": "Bearer test-mcp-token-xyz"}
        r_init = await client.post("/api/mcp", headers=hdrs, json={"jsonrpc": "2.0", "id": 1, "method": "initialize"})
        init_body = await r_init.json()
        assert init_body["result"]["protocolVersion"] == "2025-03-26"

        r_list = await client.post("/api/mcp", headers=hdrs, json={"jsonrpc": "2.0", "id": 2, "method": "tools/list"})
        tools = (await r_list.json())["result"]["tools"]
        tool_names = {t["name"] for t in tools}
        assert len(tools) == 13
        assert {
            "launcher_devices_list",
            "launcher_device_vitals",
            "launcher_ui_tree",
            "launcher_ui_action",
            "launcher_screenshot",
            "launcher_app_control",
            "launcher_device_shell",
            "launcher_files_transfer",
            "launcher_notifications_query",
            "launcher_notifications_send",
            "launcher_notifications_act",
            "launcher_wellbeing_control",
            "launcher_assistant_run",
        } == tool_names

        # Shell command safety gate blocks without session_id
        r_shell = await client.post(
            "/api/mcp",
            headers=hdrs,
            json={
                "jsonrpc": "2.0",
                "id": 3,
                "method": "tools/call",
                "params": {"name": "launcher_device_shell", "arguments": {"device_id": "pixel-10-pro", "command": "id"}},
            },
        )
        shell_payload = json.loads((await r_shell.json())["result"]["content"][0]["text"])
        assert shell_payload["blocked"] is True

        # UI tree redacts secrets/passwords/OTPs
        fake_tree = {
            "ok": True,
            "result": {
                "text": "Login",
                "children": [
                    {"text": "my-secret-pw", "is_password": True},
                    {"text": "Your OTP code is 123456"},
                    {"text": "Regular button label"},
                ],
            },
        }
        with patch.object(mcp_fleet_tools, "dispatch_mobile_command", AsyncMock(return_value=fake_tree)):
            r_tree = await client.post(
                "/api/mcp",
                headers=hdrs,
                json={
                    "jsonrpc": "2.0",
                    "id": 4,
                    "method": "tools/call",
                    "params": {"name": "launcher_ui_tree", "arguments": {"device_id": "pixel-10-pro"}},
                },
            )
        tree_res = json.loads((await r_tree.json())["result"]["content"][0]["text"])
        children = tree_res["result"]["children"]
        assert children[0]["text"] == "[REDACTED]"
        assert children[1]["text"] == "[REDACTED]"
        assert children[2]["text"] == "Regular button label"

        # Screenshot falls back to 15s ADB lease if Companion fails
        with (
            patch.object(mcp_fleet_tools, "dispatch_mobile_command", AsyncMock(return_value={"ok": False, "offline": True})),
            patch.object(mcp_fleet_tools, "dispatch_adb_tv_command", AsyncMock(return_value={"ok": True, "image_b64": "abc"})),
            patch.object(adb, "_run_adb", AsyncMock(return_value=(0, "ok", ""))),
        ):
            r_shot = await client.post(
                "/api/mcp",
                headers=hdrs,
                json={
                    "jsonrpc": "2.0",
                    "id": 5,
                    "method": "tools/call",
                    "params": {"name": "launcher_screenshot", "arguments": {"device_id": "tv-1", "adb_serial": "127.0.0.1:5555"}},
                },
            )
        shot_res = json.loads((await r_shot.json())["result"]["content"][0]["text"])
        assert shot_res["ok"] is True
        assert shot_res["transport"] == "adb_lease_15s"

    # Loopback-only fallback rejects proxied requests when token is unset
    monkeypatch.delenv("MCP_TOKEN_SMARTHOME_LAUNCHER", raising=False)
    req_proxied = make_mocked_request("POST", "/api/mcp", headers={"X-Forwarded-For": "203.0.113.5"})
    assert mcp_fleet_server.is_mcp_authorized(req_proxied) is False
