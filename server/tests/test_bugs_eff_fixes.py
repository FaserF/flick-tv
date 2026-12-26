"""Regression tests for bugs, lifecycle, and efficiency fixes."""

from __future__ import annotations

import asyncio
import logging
import os
import sys
import threading
import types
from pathlib import Path
from unittest.mock import AsyncMock, MagicMock, patch

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from hermes_hub import (  # noqa: E402
    mobile_link_events,
    mobile_link_helpers,
    pg_pool,
    pwa_inspector,
    voice_talker,
)
from media_hub import routes_ha_bridge  # noqa: E402


class _FakeSock:
    def __init__(self, fail_close: bool = False) -> None:
        self.closed = False
        self.fail_close = fail_close

    def close(self) -> None:
        self.closed = True
        if self.fail_close:
            raise OSError("close boom")


def test_pg_conn_close_closes_socket_and_logs_errors(caplog: pytest.LogCaptureFixture) -> None:
    conn = object.__new__(pg_pool.WirePGConnection)
    conn.host, conn.port, conn.dbname = "localhost", 5432, "testdb"
    conn.closed = False
    conn._lock = threading.Lock()
    conn._sock = _FakeSock(fail_close=True)
    conn._send_msg = MagicMock(side_effect=OSError("send boom"))

    with caplog.at_level(logging.DEBUG, logger="pg_pool"):
        conn.close()
        conn.close()  # idempotent

    assert conn.closed is True
    assert conn._sock.closed is True
    assert "send boom" in caplog.text
    assert "close boom" in caplog.text


def test_pg_conn_simple_query_marks_closed_on_wire_error() -> None:
    conn = object.__new__(pg_pool.WirePGConnection)
    conn.host, conn.port, conn.dbname = "localhost", 5432, "testdb"
    conn.closed = False
    conn._lock = threading.Lock()
    conn._sock = _FakeSock()
    conn._send_msg = MagicMock()
    conn._read_msg = MagicMock(side_effect=ConnectionError("truncated"))

    with pytest.raises(ConnectionError, match="truncated"):
        conn.simple_query("SELECT 1")

    assert conn.closed is True
    assert conn._sock.closed is True
    with pytest.raises(ConnectionError, match="closed"):
        conn.simple_query("SELECT 1")


def test_get_pooled_pg_skips_health_check_when_lock_held() -> None:
    conn = object.__new__(pg_pool.WirePGConnection)
    conn.closed = False
    conn._lock = threading.Lock()
    conn.simple_query = MagicMock(side_effect=AssertionError("must not interrupt active query"))

    old = pg_pool._SHARED_CONNS.get("test_busy_db")
    pg_pool._SHARED_CONNS["test_busy_db"] = conn
    try:
        assert conn._lock.acquire(blocking=False)
        try:
            got = pg_pool.get_pooled_pg("test_busy_db")
            assert got is conn
            conn.simple_query.assert_not_called()
        finally:
            conn._lock.release()
    finally:
        if old is None:
            pg_pool._SHARED_CONNS.pop("test_busy_db", None)
        else:
            pg_pool._SHARED_CONNS["test_busy_db"] = old


def test_mobile_link_helpers_closes_owned_client_session() -> None:
    fake_session = MagicMock()
    fake_session.get = MagicMock(side_effect=RuntimeError("network down"))
    fake_session.close = AsyncMock()

    async def _run() -> None:
        from hermes_hub import upstream as upstream_mod

        with (
            patch.object(upstream_mod.upstream, "http", None),
            patch.object(mobile_link_helpers.aiohttp, "ClientSession", return_value=fake_session),
        ):
            res = await mobile_link_helpers.check_github_apk_update_fallback("pixel_9", {"channel": "beta"})
            assert res is None

    asyncio.run(_run())
    fake_session.close.assert_awaited_once()


def test_mobile_link_helpers_does_not_close_shared_session() -> None:
    shared_session = MagicMock()
    shared_session.get = MagicMock(side_effect=RuntimeError("network down"))
    shared_session.close = AsyncMock()

    async def _run() -> None:
        from hermes_hub import upstream as upstream_mod

        with (
            patch.object(upstream_mod.upstream, "http", shared_session),
            patch.object(mobile_link_helpers.aiohttp, "ClientSession") as ctor,
        ):
            res = await mobile_link_helpers.check_github_apk_update_fallback("pixel_9", {"channel": "beta"})
            assert res is None
            ctor.assert_not_called()

    asyncio.run(_run())
    shared_session.close.assert_not_awaited()


def test_mobile_link_events_dhl_uses_argv_and_reaps_subprocess() -> None:
    captured: list[tuple[list[str], dict[str, object]]] = []
    done = threading.Event()

    def _fake_run(cmd: list[str], **kwargs: object) -> None:
        captured.append((cmd, kwargs))
        done.set()

    malicious_sender = "123'); import os; os.system('id') #"
    malicious_dev = "dev'); raise SystemExit(1) #"

    with patch.object(mobile_link_events.subprocess, "run", side_effect=_fake_run):
        res_sms = mobile_link_events.handle_incoming_event(
            device_id=malicious_dev,
            event_type="sms_received",
            data={"sender": malicious_sender, "body": "Ihr DHL Paket ist unterwegs"},
            ws_connections={},
            notifications=[],
            sms_messages=[],
            call_logs=[],
            debug_logs=[],
            ensure_device_fn=lambda d, p=None: {"device_id": d},
            log_event_fn=lambda *a: None,
            send_telegram_fn=lambda *a, **k: None,
        )
        assert res_sms["ok"] is True
        assert done.wait(timeout=2.0)

        done.clear()
        res_notif = mobile_link_events.handle_incoming_event(
            device_id=malicious_dev,
            event_type="notification_posted",
            data={"title": "DHL Sendung", "text": "Lieferung heute", "package_name": "de.dhl.paket"},
            ws_connections={},
            notifications=[],
            sms_messages=[],
            call_logs=[],
            debug_logs=[],
            ensure_device_fn=lambda d, p=None: {"device_id": d},
            log_event_fn=lambda *a: None,
            send_telegram_fn=lambda *a, **k: None,
            filter_fn=lambda _p: True,
        )
        assert res_notif["ok"] is True
        assert done.wait(timeout=2.0)

    assert len(captured) == 2
    sms_cmd, sms_kw = captured[0]
    notif_cmd, notif_kw = captured[1]
    assert sms_cmd[:5] == ["docker", "exec", "hermes", "python3", "-c"]
    assert "sys.argv[1]" in sms_cmd[5] and "sys.argv[2]" in sms_cmd[5]
    assert malicious_sender not in sms_cmd[5]
    assert sms_cmd[6] == "Ihr DHL Paket ist unterwegs"
    assert sms_cmd[7] == f"sms:{malicious_sender}"
    assert sms_kw.get("timeout") == 30

    assert "sys.argv[1]" in notif_cmd[5] and "sys.argv[2]" in notif_cmd[5]
    assert malicious_dev not in notif_cmd[5]
    assert notif_cmd[7].startswith("phone:")
    assert notif_kw.get("timeout") == 30


def test_voice_talker_tracks_and_cleans_bg_tasks() -> None:
    gate = asyncio.Event()
    observed_in_set: list[bool] = []

    async def _slow_worker(_sid: str | None, _prompt: str) -> None:
        observed_in_set.append(len(voice_talker._bg_tasks) >= 1)
        await gate.wait()

    async def _run() -> None:
        voice_talker._bg_tasks.clear()
        task = asyncio.create_task(_slow_worker(None, "refactor repo"))
        voice_talker._bg_tasks.add(task)
        task.add_done_callback(voice_talker._bg_tasks.discard)
        await asyncio.sleep(0)
        assert task in voice_talker._bg_tasks
        gate.set()
        await task
        await asyncio.sleep(0)
        assert task not in voice_talker._bg_tasks

    asyncio.run(_run())
    assert observed_in_set == [True]


def test_pwa_inspector_probe_json_logs_error(caplog: pytest.LogCaptureFixture) -> None:
    fake_session = MagicMock()
    fake_session.get = MagicMock(side_effect=RuntimeError("boom-probe"))

    async def _run() -> tuple[dict | None, str]:
        return await pwa_inspector._probe_json(fake_session, "https://example.invalid/manifest.json")

    with caplog.at_level(logging.DEBUG, logger="hub.pwa_inspector"):
        data, etag = asyncio.run(_run())

    assert data is None and etag == ""
    assert "boom-probe" in caplog.text


def test_ha_bridge_digest_ignores_ts_and_ws_sends_only_deltas() -> None:
    s1 = {"type": "state_snapshot", "ts": 100, "palette_hex": "#112233"}
    s2 = {"type": "state_snapshot", "ts": 102, "palette_hex": "#112233"}
    s3 = {"type": "state_snapshot", "ts": 104, "palette_hex": "#445566"}

    assert routes_ha_bridge._snapshot_digest(s1) == routes_ha_bridge._snapshot_digest(s2)
    assert routes_ha_bridge._snapshot_digest(s1) != routes_ha_bridge._snapshot_digest(s3)

    state = types.SimpleNamespace(active_palette_hex="#112233", active_rgb_color=(17, 34, 51))
    app = FastAPI()
    app.include_router(routes_ha_bridge.build_ha_bridge_router(state))

    from starlette.websockets import WebSocketDisconnect

    client = TestClient(app)
    with pytest.raises(WebSocketDisconnect):
        with client.websocket_connect("/api/ws/ha-bridge"):
            pass

    state.auth = types.SimpleNamespace(resolve_request=lambda *_a, **_kw: {"user_id": "owner"}, verify_token=lambda _t: None)
    sleep_calls = 0

    async def _fast_sleep(_sec: float) -> None:
        nonlocal sleep_calls
        sleep_calls += 1
        if sleep_calls == 2:
            state.active_palette_hex = "#445566"
        elif sleep_calls >= 3:
            raise RuntimeError("stop-test-loop")

    with patch.object(routes_ha_bridge.asyncio, "sleep", side_effect=_fast_sleep):
        with client.websocket_connect("/api/ws/ha-bridge") as ws:
            first = ws.receive_json()
            second = ws.receive_json()

    assert first["palette_hex"] == "#112233"
    assert second["palette_hex"] == "#445566"
    assert sleep_calls == 3
