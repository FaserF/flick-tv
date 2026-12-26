# SPDX-License-Identifier: GPL-3.0-only
"""Tests for subdomain-aware PWA Sub-App gateway routing, manifests, icons, SW, and SSO cookie rewriting."""

from __future__ import annotations

import json
from pathlib import Path

import pytest
from aiohttp.test_utils import TestClient, TestServer

from server.gateway import create_gateway_app
from server.subapps import (
    SUBAPP_CATALOG,
    SubAppConfig,
    build_subapp_manifest,
    find_subapp,
    inject_subapp_head,
    load_subapp_config,
    render_subapp_icon_svg,
    resolve_subapp_from_host,
    rewrite_sso_set_cookie,
)


def test_catalog_contains_25_virtual_apps_plus_3_plugins() -> None:
    assert len(SUBAPP_CATALOG) == 28
    core = [s for s in SUBAPP_CATALOG if s.has_system_alias]
    assert len(core) == 13
    assert find_subapp("music") is not None
    assert find_subapp("webapps") is not None
    assert find_subapp("webapps").id == "pwa_host"
    assert find_subapp("messages").id == "messaging_hub"


def test_resolve_subapp_wildcard_and_override(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("SUBAPP_BASE_DOMAIN", "example.com")
    monkeypatch.setenv("SUBAPP_DOMAINS_JSON", json.dumps({"hermes": "ai.example.com"}))
    cfg = load_subapp_config()
    assert resolve_subapp_from_host("music.example.com", cfg).id == "music"
    assert resolve_subapp_from_host("ai.example.com", cfg).id == "hermes"
    assert resolve_subapp_from_host("music.localhost:8198", cfg).id == "music"
    assert resolve_subapp_from_host("example.com", cfg) is None
    assert resolve_subapp_from_host("deep.sub.example.com", cfg) is None


def test_rewrite_sso_set_cookie() -> None:
    raw = "hub_session=abc123; Path=/; HttpOnly; Secure"
    out = rewrite_sso_set_cookie(raw, "example.com")
    assert "Domain=.example.com" in out
    assert "SameSite=Lax" in out
    assert "HttpOnly" in out
    other = "other_cookie=1; Path=/"
    assert rewrite_sso_set_cookie(other, "example.com") == other


def test_manifest_icon_and_head_injection() -> None:
    spec = find_subapp("media")
    assert spec is not None
    manifest = build_subapp_manifest(spec)
    assert manifest["id"] == "faserf-subapp-media"
    assert manifest["display"] == "standalone"
    assert "window-controls-overlay" in manifest["display_override"]
    assert "share_target" in manifest
    svg = render_subapp_icon_svg(spec)
    assert svg.startswith("<svg")
    assert spec.title in svg
    injected = inject_subapp_head(
        "<html><head><title>Hub</title></head><body></body></html>",
        spec,
        SubAppConfig(base_domain="example.com", launcher_origin="https://example.com"),
    )
    assert "<title>Media</title>" in injected
    assert "window.__FASERF_SUBAPP__" in injected


@pytest.mark.asyncio
async def test_gateway_serves_dynamic_subapp_manifest_icon_sw_and_html(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    static_dir = tmp_path / "dist"
    static_dir.mkdir()
    (static_dir / "index.html").write_text("<html><head><title>Launcher Hub</title></head><body>ok</body></html>", encoding="utf-8")
    (static_dir / "manifest.webmanifest").write_text(json.dumps({"name": "Launcher Hub"}), encoding="utf-8")

    monkeypatch.setenv("SUBAPP_BASE_DOMAIN", "example.com")
    monkeypatch.setenv("SUBAPP_SSO_COOKIE_DOMAIN", ".example.com")
    app = create_gateway_app(static_dir=static_dir, upstream_url="")

    async with TestClient(TestServer(app)) as client:
        # Main hub host keeps hub manifest
        resp = await client.get("/manifest.webmanifest", headers={"X-Forwarded-Host": "example.com"})
        assert resp.status == 200
        assert (await resp.json())["name"] == "Launcher Hub"

        # Sub-app host gets dynamic manifest, SW, icon, and injected HTML
        m_resp = await client.get("/manifest.webmanifest", headers={"X-Forwarded-Host": "music.example.com"})
        assert m_resp.status == 200
        manifest = await m_resp.json()
        assert manifest["id"] == "faserf-subapp-music"
        assert manifest["name"] == "Music"

        sw_resp = await client.get("/sw.js", headers={"X-Forwarded-Host": "music.example.com"})
        assert sw_resp.status == 200
        assert 'SUBAPP_ID = "music"' in await sw_resp.text()

        icon_resp = await client.get("/subapp-icon/music.svg")
        assert icon_resp.status == 200
        assert "<svg" in await icon_resp.text()

        html_resp = await client.get("/", headers={"X-Forwarded-Host": "music.example.com"})
        assert html_resp.status == 200
        body = await html_resp.text()
        assert "<title>Music</title>" in body
        assert '"id": "music"' in body

        cfg_resp = await client.get("/api/v1/subapps/config", headers={"X-Forwarded-Host": "music.example.com"})
        assert cfg_resp.status == 200
        cfg = await cfg_resp.json()
        assert cfg["activeSubAppId"] == "music"
        assert cfg["ssoEnabled"] is True
        assert cfg["links"]["hermes"] == "https://hermes.example.com"
