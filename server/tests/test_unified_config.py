"""Unit tests for centralized app-identity.json, server.config, and thin-proxy gateway."""

from __future__ import annotations

import asyncio
import json
import os
from pathlib import Path

from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer

from server.config import (
    FEATURE_FLAG_KEYS,
    IDENTITY_FILE,
    get_app_identity,
    get_feature_flags,
    get_upstream_hub_url,
)
from server.gateway import create_gateway_app

ROOT = Path(__file__).resolve().parent.parent.parent


def test_identity_json_exists_and_has_required_keys() -> None:
    assert IDENTITY_FILE.is_file()
    raw = json.loads(IDENTITY_FILE.read_text(encoding="utf-8"))
    for key in (
        "displayName",
        "shortName",
        "subtitle",
        "description",
        "slug",
        "serviceId",
        "imageRepo",
        "repoSlug",
        "packageId",
        "defaultPort",
    ):
        assert raw.get(key), f"Missing identity key: {key}"


def test_identity_env_overrides() -> None:
    saved = {k: os.environ.get(k) for k in ("APP_DISPLAY_NAME", "APP_SLUG", "APP_SERVICE_ID")}
    try:
        os.environ["APP_DISPLAY_NAME"] = "Custom Hub"
        os.environ["APP_SLUG"] = "custom-hub"
        os.environ["APP_SERVICE_ID"] = "custom-hub-service"
        ident = get_app_identity()
        assert ident.display_name == "Custom Hub"
        assert ident.slug == "custom-hub"
        assert ident.service_id == "custom-hub-service"
    finally:
        for k, v in saved.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v


def test_feature_flag_keys_match_dict() -> None:
    flags = get_feature_flags()
    assert len(FEATURE_FLAG_KEYS) == len(flags) == 10
    for key in ("media", "hermes", "webhooks", "calls", "finance", "ocr", "shop", "switchcraft", "morphe", "nexscore"):
        assert key in flags


def test_upstream_hub_url_strips_trailing_slash() -> None:
    prev = os.environ.get("HUB_UPSTREAM_URL")
    try:
        os.environ["HUB_UPSTREAM_URL"] = " https://hub.example.test/ "
        assert get_upstream_hub_url() == "https://hub.example.test"
    finally:
        if prev is None:
            os.environ.pop("HUB_UPSTREAM_URL", None)
        else:
            os.environ["HUB_UPSTREAM_URL"] = prev


def test_gateway_thin_proxy_mode_forwards_health_and_api() -> None:
    async def run() -> None:
        upstream = web.Application()

        async def up_health(_req: web.Request) -> web.Response:
            return web.json_response({"status": "ok"})

        async def up_echo(req: web.Request) -> web.Response:
            return web.json_response({"proxied_path": req.path, "q": req.query_string})

        upstream.router.add_get("/api/health", up_health)
        upstream.router.add_get("/api/v1/radio/favorites", up_echo)

        async with TestServer(upstream) as up_srv:
            up_url = str(up_srv.make_url("")).rstrip("/")
            gw = create_gateway_app(upstream_url=up_url)
            async with TestClient(TestServer(gw)) as client:
                h = await client.get("/api/health")
                assert h.status == 200
                payload = await h.json()
                assert payload["mode"] == "thin-proxy"
                assert payload["status"] == "ok"
                assert payload["canonical_name"] == get_app_identity().slug
                assert payload["upstreams"]["hub"]["ok"] is True

                r = await client.get("/api/v1/radio/favorites?limit=5")
                assert r.status == 200
                echoed = await r.json()
                assert echoed == {"proxied_path": "/api/v1/radio/favorites", "q": "limit=5"}

    asyncio.run(run())


def test_manifest_and_identity_stay_in_sync() -> None:
    ident = json.loads((ROOT / "app-identity.json").read_text(encoding="utf-8"))
    manifest = json.loads((ROOT / "web" / "public" / "manifest.webmanifest").read_text(encoding="utf-8"))
    assert manifest["name"] == ident["displayName"]
    assert manifest["short_name"] == ident["shortName"]
