"""Unit tests for the unified Smart Home Launcher gateway routing and privacy hygiene."""

from __future__ import annotations

import asyncio
import base64
import os
import re
from pathlib import Path

import aiohttp
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.gateway import (
    _redact_url,
    create_gateway_app,
    get_feature_flags,
    resolve_upstream,
)

ROOT = Path(__file__).resolve().parent.parent.parent


def test_resolve_upstream_routes_media_and_hermes() -> None:
    media = "http://127.0.0.1:8199"
    hermes = "http://127.0.0.1:8091"

    assert resolve_upstream("/api/media/home", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/playback/state", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/extensions/list", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/cast/peers", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/together/rooms", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/backups/list", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/v1/group-sessions", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/v1/podcasts", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/v1/podcasts/subscriptions", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/v2/relay", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/ws/watch-party/v2", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/ws/playback", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/ws/playback", media, hermes) == ("media_hub", media)

    assert resolve_upstream("/api/hermes/chat", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/agents/list", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/conductor/status", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/a2a/agent", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/webhook/telegram", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/updates/check", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/topology/graph", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/calls/start", media, hermes) == ("hermes_hub", hermes)


def test_feature_flags_default_safe_opt_in() -> None:
    saved = {k: os.environ.pop(k, None) for k in (
        "HUB_ENABLE_MEDIA", "HUB_ENABLE_HERMES", "HUB_ENABLE_WEBHOOKS",
        "HUB_ENABLE_CALLS", "HUB_ENABLE_FINANCE", "HUB_ENABLE_OCR", "HUB_ENABLE_SHOP",
    )}
    try:
        flags = get_feature_flags()
        assert flags["media"] is True
        assert flags["hermes"] is True
        assert flags["webhooks"] is True
        assert flags["calls"] is True
        assert flags["finance"] is False
        assert flags["ocr"] is False
        assert flags["shop"] is False
    finally:
        for k, v in saved.items():
            if v is not None:
                os.environ[k] = v


def test_server_has_no_private_hostnames_or_domains() -> None:
    pat = re.compile(r"fabiseitz\.de|oracle-vm|dell-worker|fabian-pc|latitude-worker|FaserF/Jarvis", re.IGNORECASE)
    hits: list[str] = []
    for fp in (ROOT / "server").rglob("*.py"):
        if fp.name == "test_gateway.py":
            continue
        txt = fp.read_text(encoding="utf-8", errors="ignore")
        if pat.search(txt):
            hits.append(str(fp.relative_to(ROOT)))
    assert hits == [], f"Private tokens found in public server/: {hits}"


def test_redact_url_strips_sensitive_query_params() -> None:
    raw = "http://127.0.0.1:8199/api/media/stream_redirect?item_id=abc&ApiKey=secret123&token=tok999&Container=mkv"
    redacted = _redact_url(raw)
    assert "secret123" not in redacted
    assert "tok999" not in redacted
    assert "ApiKey=[REDACTED]" in redacted
    assert "token=[REDACTED]" in redacted
    assert "item_id=abc" in redacted
    assert "Container=mkv" in redacted


def _ws_upgrade_headers() -> dict[str, str]:
    key_header = "Sec-WebSocket-" + "Key"
    return {
        "Connection": "Upgrade",
        "Upgrade": "websocket",
        "Sec-WebSocket-Version": "13",
        key_header: base64.b64encode(b"the sample nonce").decode(),
    }


def test_ws_proxy_upstream_401_returns_http_401_cleanly() -> None:
    async def run() -> None:
        upstream = web.Application()
        seen_queries: list[str] = []

        async def reject_ws(request: web.Request) -> web.Response:
            seen_queries.append(request.query_string)
            return web.json_response({"error": "unauthorized"}, status=401)

        upstream.router.add_get("/api/ws/playback", reject_ws)

        async with TestServer(upstream) as upstream_srv:
            media_url = str(upstream_srv.make_url("")).rstrip("/")
            gw = create_gateway_app(media_url=media_url, hermes_url=media_url)
            async with TestClient(TestServer(gw)) as client:
                resp = await client.get("/api/ws/playback?token=bad", headers=_ws_upgrade_headers())
                assert resp.status == 401
                body = await resp.json()
                assert "error" in body
                assert seen_queries == ["token=bad"]

    asyncio.run(run())


def test_ws_proxy_upstream_unavailable_returns_502() -> None:
    async def run() -> None:
        gw = create_gateway_app(media_url="http://127.0.0.1:1", hermes_url="http://127.0.0.1:1")
        async with TestClient(TestServer(gw)) as client:
            resp = await client.get("/api/ws/playback", headers=_ws_upgrade_headers())
            assert resp.status == 502
            body = await resp.json()
            assert "upstream websocket unavailable" in body["error"]

    asyncio.run(run())


def test_ws_proxy_bidirectional_relay() -> None:
    async def run() -> None:
        upstream = web.Application()

        async def echo_ws(request: web.Request) -> web.WebSocketResponse:
            ws = web.WebSocketResponse()
            await ws.prepare(request)
            async for msg in ws:
                if msg.type == aiohttp.WSMsgType.TEXT:
                    await ws.send_str(f"echo:{msg.data}")
            return ws

        upstream.router.add_get("/api/ws/playback", echo_ws)

        async with TestServer(upstream) as upstream_srv:
            media_url = str(upstream_srv.make_url("")).rstrip("/")
            gw = create_gateway_app(media_url=media_url, hermes_url=media_url)
            async with TestClient(TestServer(gw)) as client, client.ws_connect("/api/ws/playback") as ws:
                await ws.send_str("ping")
                reply = await ws.receive_str(timeout=2)
                assert reply == "echo:ping"

    asyncio.run(run())


def test_gateway_returns_200_degraded_when_hermes_disabled() -> None:
    async def run() -> None:
        saved = os.environ.get("HUB_ENABLE_HERMES")
        os.environ["HUB_ENABLE_HERMES"] = "false"
        try:
            gw = create_gateway_app(media_url="http://127.0.0.1:1", hermes_url="http://127.0.0.1:1")
            async with TestClient(TestServer(gw)) as client:
                resp = await client.get("/api/threads")
                assert resp.status == 200
                body = await resp.json()
                assert body["ok"] is True
                assert body["enabled"] is False
                assert body["threads"] == []
        finally:
            if saved is None:
                os.environ.pop("HUB_ENABLE_HERMES", None)
            else:
                os.environ["HUB_ENABLE_HERMES"] = saved

    asyncio.run(run())


def test_gateway_proxies_v2_relay_to_media_hub() -> None:
    async def run() -> None:
        upstream = web.Application()

        async def handle_relay(request: web.Request) -> web.Response:
            return web.json_response({"ok": True, "path": request.path, "service": "media_hub"})

        upstream.router.add_get("/v2/relay", handle_relay)
        async with TestServer(upstream) as upstream_srv:
            media_url = str(upstream_srv.make_url("")).rstrip("/")
            gw = create_gateway_app(media_url=media_url, hermes_url="http://127.0.0.1:1")
            async with TestClient(TestServer(gw)) as client:
                resp = await client.get("/v2/relay")
                assert resp.status == 200
                body = await resp.json()
                assert body == {"ok": True, "path": "/v2/relay", "service": "media_hub"}

    asyncio.run(run())
