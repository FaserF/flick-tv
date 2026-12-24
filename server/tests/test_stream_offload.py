# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for STREAM_GATEWAY_URL offload configuration and health flag."""

from __future__ import annotations

import asyncio
import os

from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer

from server.config import get_stream_gateway_url
from server.gateway import create_gateway_app


def test_stream_gateway_url_normalization() -> None:
    prev = os.environ.get("STREAM_GATEWAY_URL")
    try:
        os.environ["STREAM_GATEWAY_URL"] = " https://stream.example.test:8097/ "
        assert get_stream_gateway_url() == "https://stream.example.test:8097"
        os.environ.pop("STREAM_GATEWAY_URL", None)
        assert get_stream_gateway_url() == ""
    finally:
        if prev is None:
            os.environ.pop("STREAM_GATEWAY_URL", None)
        else:
            os.environ["STREAM_GATEWAY_URL"] = prev


def test_health_exposes_stream_gateway_flag_without_leaking_url() -> None:
    async def run() -> None:
        upstream = web.Application()
        upstream.router.add_get("/api/health", lambda _r: web.json_response({"status": "ok"}))
        prev = os.environ.get("STREAM_GATEWAY_URL")
        try:
            os.environ["STREAM_GATEWAY_URL"] = "http://secret-internal-host:8097"
            async with TestServer(upstream) as up_srv:
                up_url = str(up_srv.make_url("")).rstrip("/")
                gw = create_gateway_app(upstream_url=up_url)
                async with TestClient(TestServer(gw)) as client:
                    resp = await client.get("/api/health")
                    assert resp.status == 200
                    text = await resp.text()
                    data = await resp.json()
                    assert data["stream_gateway_configured"] is True
                    assert "secret-internal-host" not in text
        finally:
            if prev is None:
                os.environ.pop("STREAM_GATEWAY_URL", None)
            else:
                os.environ["STREAM_GATEWAY_URL"] = prev

    asyncio.run(run())
