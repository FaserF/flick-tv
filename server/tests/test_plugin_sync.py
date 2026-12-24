# SPDX-License-Identifier: GPL-3.0-only
"""Tests for bidirectional Launcher <-> Media Hub Plugin Sync API."""

from __future__ import annotations

import asyncio
import os
from pathlib import Path
from types import SimpleNamespace

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

from server.media_hub.routes_plugin_sync import (
    PluginSyncLedgerPayload,
    bridge_media_hub_extensions,
    build_plugin_sync_router,
    merge_ledgers,
    parse_semver,
)


def test_parse_semver_orders_correctly() -> None:
    assert parse_semver("1.2.0") > parse_semver("1.1.9")
    assert parse_semver("v2.0.0") > parse_semver("1.99.99")
    assert parse_semver("1.2.0") > parse_semver("1.2.0-beta.1")
    assert parse_semver("0.0.1") > parse_semver("")


def test_merge_highest_semver_always_wins_and_preserves_secrets() -> None:
    server = {
        "custom_repos": ["https://repo-a.example/index.json"],
        "entries": {
            "ext.audio": {
                "slug": "ext.audio",
                "kind": "AUDIO_EXTENSION",
                "version": "1.5.0",
                "repo_url": "https://repo-a.example/index.json",
                "enabled": True,
                "options": {"quality": "high"},
                "encrypted_secrets_blob": "ENC:v1:opaque-secret-blob",
                "approved_domains": ["api.music.example"],
                "updated_at_ms": 1000,
            }
        },
        "tombstones": {},
    }
    # Incoming has OLDER SemVer even with newer timestamp -> server 1.5.0 wins
    incoming_older = {
        "custom_repos": ["https://repo-b.example/index.json"],
        "entries": {
            "ext.audio": {
                "slug": "ext.audio",
                "kind": "AUDIO_EXTENSION",
                "version": "1.4.0",
                "enabled": False,
                "options": {},
                "encrypted_secrets_blob": "",
                "updated_at_ms": 5000,
            }
        },
        "tombstones": {},
    }
    merged = merge_ledgers(server, incoming_older)
    assert merged["custom_repos"] == [
        "https://repo-a.example/index.json",
        "https://repo-b.example/index.json",
    ]
    assert merged["entries"]["ext.audio"]["version"] == "1.5.0"
    assert merged["entries"]["ext.audio"]["encrypted_secrets_blob"] == "ENC:v1:opaque-secret-blob"

    # Incoming has HIGHER SemVer even with older timestamp and empty secret blob -> upgrade wins, secret preserved
    incoming_upgrade = {
        "custom_repos": [],
        "entries": {
            "ext.audio": {
                "slug": "ext.audio",
                "kind": "AUDIO_EXTENSION",
                "version": "2.0.0",
                "enabled": True,
                "options": {"quality": "lossless"},
                "encrypted_secrets_blob": "",
                "updated_at_ms": 900,
            }
        },
        "tombstones": {},
    }
    upgraded = merge_ledgers(merged, incoming_upgrade)
    assert upgraded["entries"]["ext.audio"]["version"] == "2.0.0"
    assert upgraded["entries"]["ext.audio"]["options"] == {"quality": "lossless"}
    assert upgraded["entries"]["ext.audio"]["encrypted_secrets_blob"] == "ENC:v1:opaque-secret-blob"


def test_merge_tombstone_delete_and_reinstall_after_uninstall() -> None:
    installed = {
        "custom_repos": [],
        "entries": {
            "ext.lyrics": {
                "slug": "ext.lyrics",
                "kind": "AUDIO_EXTENSION",
                "version": "1.0.0",
                "enabled": True,
                "updated_at_ms": 1000,
            }
        },
        "tombstones": {},
    }
    # Newer tombstone deletes entry
    delete_req = {"entries": {}, "tombstones": {"ext.lyrics": 2000}}
    deleted = merge_ledgers(installed, delete_req)
    assert "ext.lyrics" not in deleted["entries"]
    assert deleted["tombstones"]["ext.lyrics"] == 2000

    # Stale install cannot resurrect tombstoned plugin
    stale_reinstall = {
        "entries": {
            "ext.lyrics": {
                "slug": "ext.lyrics",
                "kind": "AUDIO_EXTENSION",
                "version": "3.0.0",
                "enabled": True,
                "updated_at_ms": 1500,
            }
        },
        "tombstones": {},
    }
    still_deleted = merge_ledgers(deleted, stale_reinstall)
    assert "ext.lyrics" not in still_deleted["entries"]
    assert still_deleted["tombstones"]["ext.lyrics"] == 2000

    # Newer install resurrects and clears tombstone
    reinstall = {
        "entries": {
            "ext.lyrics": {
                "slug": "ext.lyrics",
                "kind": "AUDIO_EXTENSION",
                "version": "1.1.0",
                "enabled": True,
                "updated_at_ms": 3000,
            }
        },
        "tombstones": {},
    }
    resurrected = merge_ledgers(still_deleted, reinstall)
    assert resurrected["entries"]["ext.lyrics"]["version"] == "1.1.0"
    assert "ext.lyrics" not in resurrected["tombstones"]


def test_bridge_media_hub_extensions_syncs_toggle_uninstall_and_discovery() -> None:
    calls: list[tuple[str, object]] = []

    class FakeExtMgr:
        def __init__(self) -> None:
            self.extensions = {
                "ext.keep": SimpleNamespace(
                    manifest=SimpleNamespace(version="1.2.0", network_hosts=["api.example.com"]),
                    enabled=True,
                    settings={},
                    repo_url="https://repo.example",
                    sha256="abc",
                ),
                "ext.drop": SimpleNamespace(
                    manifest=SimpleNamespace(version="1.0.0", network_hosts=[]),
                    enabled=True,
                    settings={},
                    repo_url="",
                    sha256="",
                ),
                "ext.local": SimpleNamespace(
                    manifest=SimpleNamespace(version="0.5.0", network_hosts=[]),
                    enabled=True,
                    settings={"mode": "fast"},
                    repo_url="",
                    sha256="def",
                ),
            }

        def uninstall_extension(self, slug: str) -> None:
            calls.append(("uninstall", slug))
            self.extensions.pop(slug, None)

        def set_enabled(self, slug: str, enabled: bool) -> None:
            calls.append(("toggle", (slug, enabled)))
            self.extensions[slug].enabled = enabled

        def update_settings(self, slug: str, opts: dict) -> None:
            calls.append(("settings", (slug, opts)))
            self.extensions[slug].settings = dict(opts)

    mgr = FakeExtMgr()
    ledger = {
        "custom_repos": [],
        "entries": {
            "ext.keep": {
                "slug": "ext.keep",
                "kind": "AUDIO_EXTENSION",
                "version": "1.2.0",
                "enabled": False,
                "options": {"lang": "en"},
                "encrypted_secrets_blob": "ENC:blob",
                "approved_domains": ["api.example.com"],
                "updated_at_ms": 1000,
            }
        },
        "tombstones": {"ext.drop": 2000},
    }
    out = bridge_media_hub_extensions(ledger, mgr)
    assert ("uninstall", "ext.drop") in calls
    assert ("toggle", ("ext.keep", False)) in calls
    assert ("settings", ("ext.keep", {"lang": "en"})) in calls
    assert "ext.local" in out["entries"]
    assert out["entries"]["ext.local"]["version"] == "0.5.0"
    assert out["entries"]["ext.keep"]["encrypted_secrets_blob"] == "ENC:blob"


def test_plugin_sync_fastapi_requires_auth_and_roundtrips(tmp_path: Path) -> None:
    from fastapi import FastAPI, HTTPException, Request
    from fastapi.testclient import TestClient

    from server.media_hub.auth import AuthPrincipal

    def _get_user(request: Request) -> AuthPrincipal:
        if request.headers.get("Authorization") != "Bearer valid-test-token":
            raise HTTPException(status_code=401, detail="Authentication required")
        return AuthPrincipal(user_id="user_1", role="owner", provider="oidc")

    _get_user.__annotations__ = {"request": Request, "return": AuthPrincipal}

    app = FastAPI()
    state = SimpleNamespace(extensions=None, ws_bus=None)
    app.include_router(build_plugin_sync_router(state, _get_user, tmp_path))
    client = TestClient(app)

    assert client.get("/api/v1/launcher/plugins/sync").status_code == 401
    assert client.post("/api/v1/launcher/plugins/sync", json={}).status_code == 401

    headers = {"Authorization": "Bearer valid-test-token"}
    payload = PluginSyncLedgerPayload(
        custom_repos=["https://plugins.example/index.json"],
        entries={
            "ext.demo": {
                "slug": "ext.demo",
                "kind": "AUDIO_EXTENSION",
                "version": "1.0.0",
                "encrypted_secrets_blob": "ENC:xyz",
                "updated_at_ms": 1000,
            }
        },
    ).model_dump()
    post_resp = client.post("/api/v1/launcher/plugins/sync", json=payload, headers=headers)
    assert post_resp.status_code == 200
    assert post_resp.json()["entries"]["ext.demo"]["encrypted_secrets_blob"] == "ENC:xyz"

    get_resp = client.get("/api/v1/launcher/plugins/sync", headers=headers)
    assert get_resp.status_code == 200
    assert get_resp.json()["custom_repos"] == ["https://plugins.example/index.json"]


def test_hermes_hub_plugin_sync_requires_auth() -> None:
    from aiohttp.test_utils import TestClient, TestServer

    from server.hermes_hub.main import create_app

    async def _run() -> None:
        app = create_app()
        async with TestClient(TestServer(app)) as client:
            resp_get = await client.get("/api/v1/launcher/plugins/sync")
            resp_post = await client.post("/api/v1/launcher/plugins/sync", json={})
            assert resp_get.status == 401
            assert resp_post.status == 401

    asyncio.run(_run())
