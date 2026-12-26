# SPDX-License-Identifier: GPL-3.0-only
"""Wave 5 regression tests: proxy auth bypass, sandbox escape/SSRF, agy modes, and gateway prefixes."""

from __future__ import annotations

import asyncio
import json
import shutil
from pathlib import Path
from types import SimpleNamespace

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer

from server.gateway import MEDIA_HUB_PREFIXES, create_gateway_app, resolve_upstream
from server.hermes_hub import agy_routes
from server.hermes_hub.music_extensions_runtime import _exec_sandbox
from server.media_hub.auth import AuthManager

HAS_NODE = shutil.which("node") is not None


def _fake_request(headers: dict[str, str], client_host: str = "127.0.0.1") -> SimpleNamespace:
    return SimpleNamespace(headers=headers, cookies={}, client=SimpleNamespace(host=client_host))


def test_gateway_strips_and_overwrites_proxy_headers_http_and_ws() -> None:
    async def run() -> None:
        captured: list[dict[str, str]] = []
        upstream = web.Application()

        async def echo_http(request: web.Request) -> web.Response:
            captured.append(dict(request.headers))
            return web.json_response({"ok": True})

        async def echo_ws(request: web.Request) -> web.WebSocketResponse:
            captured.append(dict(request.headers))
            ws = web.WebSocketResponse()
            await ws.prepare(request)
            await ws.send_json({"ok": True})
            await ws.close()
            return ws

        upstream.router.add_get("/api/media/probe", echo_http)
        upstream.router.add_get("/api/ws/playback", echo_ws)

        async with TestServer(upstream) as up_srv:
            base = str(up_srv.make_url("")).rstrip("/")
            gw = create_gateway_app(media_url=base, hermes_url=base)
            spoof = {
                "X-Ingress-Path": "/api/hassio_ingress/spoof",
                "X-Forwarded-Prefix": "/api/hassio_ingress/spoof",
                "X-Forwarded-For": "203.0.113.77",
                "X-Forwarded-Host": "evil.example",
                "X-Forwarded-Proto": "https",
            }
            async with TestClient(TestServer(gw)) as client:
                resp = await client.get("/api/media/probe", headers=spoof)
                assert resp.status == 200
                async with client.ws_connect("/api/ws/playback", headers=spoof) as ws:
                    msg = await ws.receive_json(timeout=2)
                    assert msg == {"ok": True}

        assert len(captured) == 2
        for hdrs in captured:
            low = {k.lower(): v for k, v in hdrs.items()}
            assert "x-ingress-path" not in low
            assert "x-forwarded-prefix" not in low
            assert low.get("x-forwarded-for") == "127.0.0.1"
            assert low.get("x-forwarded-host") != "evil.example"
            assert low.get("x-forwarded-proto") == "http"

    asyncio.run(run())


def test_media_hub_auth_rejects_untrusted_xff_on_loopback(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("ADDON_API_TOKEN", raising=False)
    monkeypatch.delenv("TRUSTED_PROXY_IPS", raising=False)
    mgr = AuthManager(tmp_path)

    # Loopback with untrusted X-Forwarded-For must NOT get via_ingress or Local Owner.
    spoof_ingress = _fake_request(
        {
            "X-Ingress-Path": "/api/hassio_ingress/abc",
            "X-Forwarded-For": "203.0.113.99",
        },
        client_host="127.0.0.1",
    )
    assert mgr.resolve_request(spoof_ingress) is None

    spoof_local = _fake_request({"X-Forwarded-For": "198.51.100.42"}, client_host="127.0.0.1")
    assert mgr.resolve_request(spoof_local) is None


@pytest.mark.skipif(not HAS_NODE, reason="node not available on PATH")
def test_sandbox_blocks_constructor_escape_and_encoded_ipv6_ssrf() -> None:
    manifest = {
        "id": "org.example.escape2",
        "name": "Escape Guard",
        "main": "main.js",
        "actions": [{"name": "network", "hosts": ["*"], "why": "Security probe"}],
    }
    escape_code = """
    module.exports = {
      probe: function (_input, api) {
        const attempts = [];
        for (const fn of [api.storage.get, api.fetch, console.log]) {
          try {
            const proc = fn.constructor.constructor("return process")();
            attempts.push(Boolean(proc));
          } catch (e) {
            attempts.push(false);
          }
        }
        return { escaped: attempts.some(Boolean), attempts };
      }
    };
    """
    res = asyncio.run(_exec_sandbox(manifest, escape_code, "probe", {}, {}, {}, "en"))
    assert res["ok"] is True
    assert res["result"]["escaped"] is False

    ssrf_code = """
    module.exports = {
      probeSsrf: async function (input, api) {
        await api.fetch(input.url);
        return { reached: true };
      }
    };
    """
    for blocked in (
        "http://[::ffff:7f00:1]/health",
        "http://[64:ff9b::7f00:1]/health",
        "http://[2002:7f00:0001::]/health",
    ):
        s_res = asyncio.run(_exec_sandbox(manifest, ssrf_code, "probeSsrf", {"url": blocked}, {}, {}, "en"))
        assert s_res["ok"] is False, f"Expected SSRF block for {blocked}"
        assert s_res["network"] is True


def test_agy_modes_and_switch_without_node(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    overview = tmp_path / "agy_overview.json"
    modes = tmp_path / "agy_modes.json"
    overview.write_text(
        json.dumps({"nodes": {"oracle": {"node": "oracle", "active_account": "old@example.com"}}}),
        encoding="utf-8",
    )
    monkeypatch.setattr(agy_routes, "OVERVIEW_FILE", overview)
    monkeypatch.setattr(agy_routes, "MODES_FILE", modes)

    async def run() -> None:
        app = web.Application()
        app.router.add_routes(agy_routes.agy_routes)
        async with TestClient(TestServer(app)) as client:
            r0 = await client.get("/api/agy/modes")
            assert r0.status == 200
            d0 = await r0.json()
            assert d0["ok"] is True

            r1 = await client.post(
                "/api/agy/modes",
                json={"default_mode": "ultra", "relay_fallback": "omniroute"},
            )
            assert r1.status == 200
            d1 = await r1.json()
            assert d1["default_mode"] == "ultra"
            assert d1["relay_fallback"] == "omniroute"

            r2 = await client.get("/api/agy/modes")
            d2 = await r2.json()
            assert d2["default_mode"] == "ultra"
            assert d2["relay_fallback"] == "omniroute"

            sw = await client.post("/api/agy/switch", json={"account": "new@example.com"})
            assert sw.status == 200
            sw_data = await sw.json()
            assert sw_data["ok"] is True
            assert "oracle" in sw_data["nodes"]

        updated = json.loads(overview.read_text(encoding="utf-8"))
        assert updated["nodes"]["oracle"]["active_account"] == "new@example.com"

    asyncio.run(run())


def test_gateway_media_hub_prefixes_complete() -> None:
    expected = (
        "/api/v1/connect/",
        "/api/v1/mesh/",
        "/api/v1/sessions",
        "/api/ws/sessions/",
        "/api/ws/together/",
        "/api/ws/ha-bridge",
        "/api/v1/music/",
        "/api/v1/sponsorblock/",
        "/api/v1/catalog/",
        "/api/v1/debug/",
        "/api/v1/accounts/sync",
    )
    for prefix in expected:
        assert prefix in MEDIA_HUB_PREFIXES
        svc, _ = resolve_upstream(prefix.rstrip("/") + "/test", "http://m", "http://h")
        assert svc == "media_hub", f"{prefix} misrouted to {svc}"
