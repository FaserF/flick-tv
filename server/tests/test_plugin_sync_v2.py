# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Plugin Sync v2 schema, soft-uninstall, platform overrides, pwa_apps LWW, and sandbox v2 hooks."""

from __future__ import annotations

import asyncio
import os
import shutil
from pathlib import Path
from types import SimpleNamespace

import pytest

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

from server.hermes_hub.music_extensions_runtime import _exec_sandbox
from server.media_hub.routes_plugin_sync import (
    PluginSyncLedgerPayload,
    build_plugin_sync_router,
    empty_ledger,
    load_ledger,
    merge_ledgers,
    save_ledger,
)

HAS_NODE = shutil.which("node") is not None


def test_empty_ledger_and_v1_backward_compat() -> None:
    empty = empty_ledger()
    assert empty["pwa_apps"] == []
    assert empty["entries"] == {}

    v1_server = {
        "custom_repos": [],
        "entries": {
            "legacy-ext": {
                "slug": "legacy-ext",
                "version": "1.0.0",
                "enabled": True,
                "updated_at_ms": 1000,
            }
        },
        "tombstones": {},
    }
    merged = merge_ledgers(v1_server, {"entries": {}, "tombstones": {}})
    entry = merged["entries"]["legacy-ext"]
    assert entry["schema_version"] == "2.0"
    assert entry["installed"] is True
    assert entry["kind"] == ""
    assert entry["platforms"] == []
    assert entry["platform_overrides"] == {}
    assert merged["pwa_apps"] == []


def test_v2_soft_uninstall_and_reinstall_roundtrip() -> None:
    installed = {
        "entries": {
            "pwa-apps": {
                "slug": "pwa-apps",
                "schema_version": "2.0",
                "kind": "system_feature",
                "version": "1.0.0",
                "installed": True,
                "enabled": True,
                "platforms": ["android_tv", "android_phone", "windows", "web"],
                "platform_overrides": {"web": True},
                "updated_at_ms": 1000,
            }
        },
        "tombstones": {},
    }
    soft_removed = merge_ledgers(
        installed,
        {
            "entries": {
                "pwa-apps": {
                    "slug": "pwa-apps",
                    "schema_version": "2.0",
                    "kind": "system_feature",
                    "version": "1.0.0",
                    "installed": False,
                    "enabled": False,
                    "platforms": ["android_tv", "android_phone", "windows", "web"],
                    "platform_overrides": {"windows": False},
                    "updated_at_ms": 2000,
                }
            },
            "tombstones": {},
        },
    )
    entry = soft_removed["entries"]["pwa-apps"]
    assert entry["installed"] is False
    assert entry["enabled"] is False
    assert entry["platform_overrides"] == {"web": True, "windows": False}

    reinstalled = merge_ledgers(
        soft_removed,
        {
            "entries": {
                "pwa-apps": {
                    "slug": "pwa-apps",
                    "schema_version": "2.0",
                    "kind": "system_feature",
                    "version": "1.0.0",
                    "installed": True,
                    "enabled": True,
                    "platform_overrides": {"web": True},
                    "updated_at_ms": 3000,
                }
            },
            "tombstones": {},
        },
    )
    re_entry = reinstalled["entries"]["pwa-apps"]
    assert re_entry["installed"] is True
    assert re_entry["enabled"] is True
    assert re_entry["platforms"] == ["android_tv", "android_phone", "windows", "web"]
    assert re_entry["platform_overrides"] == {"web": True, "windows": False}


def test_platform_overrides_merge_and_v1_metadata_preservation() -> None:
    v2_server = {
        "entries": {
            "omnidesk-peripherals": {
                "slug": "omnidesk-peripherals",
                "schema_version": "2.0",
                "kind": "system_feature",
                "version": "1.0.0",
                "installed": True,
                "enabled": True,
                "platforms": ["windows"],
                "platform_overrides": {"windows": True},
                "updated_at_ms": 1000,
            }
        },
        "tombstones": {},
    }
    v1_incoming = {
        "entries": {
            "omnidesk-peripherals": {
                "slug": "omnidesk-peripherals",
                "schema_version": "1.0",
                "version": "1.1.0",
                "enabled": True,
                "platform_overrides": {"android_phone": False},
                "updated_at_ms": 2000,
            }
        },
        "tombstones": {},
    }
    merged = merge_ledgers(v2_server, v1_incoming)
    entry = merged["entries"]["omnidesk-peripherals"]
    assert entry["version"] == "1.1.0"
    assert entry["schema_version"] == "2.0"
    assert entry["kind"] == "system_feature"
    assert entry["platforms"] == ["windows"]
    assert entry["platform_overrides"] == {"windows": True, "android_phone": False}


def test_pwa_apps_lww_merge_and_deleted_tombstone() -> None:
    server = {
        "entries": {},
        "tombstones": {},
        "pwa_apps": [
            {"id": "ha", "name": "HA Old", "url": "https://ha.example.invalid", "updated_at_ms": 1000},
            {"id": "nc", "name": "Nextcloud", "url": "https://nc.example.invalid", "updated_at_ms": 2000},
        ],
    }
    incoming = {
        "entries": {},
        "tombstones": {},
        "pwa_apps": [
            {"id": "ha", "name": "HA New", "url": "https://ha2.example.invalid", "updated_at_ms": 3000},
            {"id": "nc", "name": "Nextcloud", "url": "https://nc.example.invalid", "deleted": True, "updated_at_ms": 2500},
            {"id": "vault", "name": "Vault", "url": "https://vault.example.invalid", "updated_at_ms": 1500},
        ],
    }
    merged = merge_ledgers(server, incoming)
    by_id = {app["id"]: app for app in merged["pwa_apps"]}
    assert set(by_id) == {"ha", "nc", "vault"}
    assert by_id["ha"]["name"] == "HA New"
    assert by_id["nc"]["deleted"] is True
    assert by_id["vault"]["name"] == "Vault"


def test_v2_fastapi_and_disk_persistence_roundtrip(tmp_path: Path) -> None:
    from fastapi import FastAPI, HTTPException, Request
    from fastapi.testclient import TestClient
    from server.media_hub.auth import AuthPrincipal

    def _get_user(request: Request) -> AuthPrincipal:
        if request.headers.get("Authorization") != "Bearer valid-v2-token":
            raise HTTPException(status_code=401, detail="Authentication required")
        return AuthPrincipal(user_id="user_v2", role="owner", provider="oidc")

    _get_user.__annotations__ = {"request": Request, "return": AuthPrincipal}

    app = FastAPI()
    app.include_router(build_plugin_sync_router(SimpleNamespace(extensions=None, ws_bus=None), _get_user, tmp_path))
    client = TestClient(app)
    headers = {"Authorization": "Bearer valid-v2-token"}

    payload = PluginSyncLedgerPayload(
        entries={
            "soundscapes": {
                "slug": "soundscapes",
                "schema_version": "2.0",
                "kind": "system_feature",
                "version": "1.0.0",
                "installed": False,
                "enabled": False,
                "platforms": ["android_tv", "android_phone", "windows", "web"],
                "platform_overrides": {"web": True},
                "updated_at_ms": 5000,
            }
        },
        pwa_apps=[{"id": "jf", "name": "Jellyfin", "url": "https://jf.example.invalid", "updated_at_ms": 5000}],
    ).model_dump()

    resp = client.post("/api/v1/launcher/plugins/sync", json=payload, headers=headers)
    assert resp.status_code == 200
    body = resp.json()
    assert body["entries"]["soundscapes"]["installed"] is False
    assert body["entries"]["soundscapes"]["platform_overrides"] == {"web": True}
    assert body["pwa_apps"][0]["id"] == "jf"

    loaded = load_ledger(tmp_path, "user_v2")
    assert loaded["pwa_apps"][0]["name"] == "Jellyfin"
    save_ledger(tmp_path, "user_v2", loaded)
    assert load_ledger(tmp_path, "user_v2")["entries"]["soundscapes"]["kind"] == "system_feature"

    cat_resp = client.get("/api/v1/launcher/plugins/catalog", headers=headers)
    assert cat_resp.status_code == 200
    cat = cat_resp.json()
    assert len(cat["plugins"]) >= 38
    ha_entry = next(p for p in cat["plugins"] if p["slug"] == "homeassistant")
    assert ha_entry["store_url"].endswith("/store/homeassistant/")
    assert ha_entry["my_url"].endswith("/my/?redirect=plugin&slug=homeassistant")
    assert isinstance(ha_entry["changelog"], list)


@pytest.mark.skipif(not HAS_NODE, reason="node not available on PATH")
def test_sandbox_recognizes_v2_facet_hooks() -> None:
    manifest = {
        "id": "org.example.v2",
        "name": "V2 Facet Extension",
        "main": "main.js",
        "actions": [],
    }
    code = """
    module.exports = {
      onAudioSearch: (input) => ({ items: ["audio:" + input.q] }),
      onAudioResolveStream: (input) => ({ url: "https://cdn.example.invalid/" + input.id }),
      onMediaBrowse: (input) => ({ section: input.section || "home" }),
      onMediaResolveStream: (input) => ({ mediaUrl: "https://video.example.invalid/" + input.id }),
      onConnectorCards: () => ({ cards: [{ title: "OK" }] }),
    };
    """
    hooks = [
        ("onAudioSearch", {"q": "jazz"}, {"items": ["audio:jazz"]}),
        ("onAudioResolveStream", {"id": "1"}, {"url": "https://cdn.example.invalid/1"}),
        ("onMediaBrowse", {"section": "movies"}, {"section": "movies"}),
        ("onMediaResolveStream", {"id": "2"}, {"mediaUrl": "https://video.example.invalid/2"}),
        ("onConnectorCards", {}, {"cards": [{"title": "OK"}]}),
    ]
    for hook_name, payload, expected in hooks:
        res = asyncio.run(_exec_sandbox(manifest, code, hook_name, payload, {}, {}, "en"))
        assert res["ok"] is True, f"{hook_name} failed: {res}"
        assert res["outcome"] == "found"
        assert res["result"] == expected
