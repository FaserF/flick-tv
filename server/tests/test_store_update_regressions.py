# SPDX-License-Identifier: GPL-3.0-only
"""Regression tests for Store, Update, Plugin Sync & Archive Safety fixes."""

from __future__ import annotations

import io
import os
import zipfile
from pathlib import Path
from unittest.mock import AsyncMock, MagicMock, patch

import pytest

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

from server.hermes_hub.updates import _is_newer_version, load_local_plugin_manifests
from server.media_hub import integration_installer
from server.media_hub.routes_plugin_sync import bridge_media_hub_extensions


def test_is_newer_version_semver() -> None:
    assert _is_newer_version("0.5.7", "0.5.6") is True
    assert _is_newer_version("v1.0.0", "0.9.9") is True
    assert _is_newer_version("0.8.9-dev0", "0.5.6") is True
    assert _is_newer_version("0.5.6", "0.8.9-dev0") is False
    assert _is_newer_version("0.5.6", "0.5.6") is False


def test_load_local_plugin_manifests_finds_monorepo_plugins() -> None:
    catalog = load_local_plugin_manifests()
    assert len(catalog) >= 9
    slugs = {str(p.get("slug") or p.get("id") or "") for p in catalog}
    assert all(slugs), "Every plugin manifest should carry a slug or id"


def test_bridge_media_hub_extensions_strips_audio_prefix() -> None:
    from types import SimpleNamespace

    ext_mgr = MagicMock()
    ext_mgr.extensions = {"ytmusic": SimpleNamespace(enabled=True, manifest=SimpleNamespace(version="1.0.0"))}
    ledger = {
        "entries": {
            "audio:ytmusic": {
                "slug": "audio:ytmusic",
                "kind": "AUDIO_EXTENSION",
                "version": "1.0.0",
                "enabled": False,
                "options": {},
                "updated_at_ms": 2000,
            }
        },
        "tombstones": {},
    }
    bridge_media_hub_extensions(ledger, ext_mgr)
    ext_mgr.set_enabled.assert_called_once_with("ytmusic", False)


@pytest.mark.asyncio
async def test_integration_installer_blocks_zip_slip(tmp_path: Path) -> None:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("repo-main/custom_components/smarthome_launcher/manifest.json", '{"version":"1.0.0"}')
        zf.writestr("repo-main/custom_components/smarthome_launcher/../../escaped.txt", "evil")
    zip_bytes = buf.getvalue()

    dl_resp = MagicMock(status_code=200, content=zip_bytes)
    dl_resp.raise_for_status = MagicMock()

    mock_client = AsyncMock()
    mock_client.get.return_value = dl_resp
    mock_client.__aenter__.return_value = mock_client
    mock_client.__aexit__.return_value = None

    ha_config = tmp_path / "ha_config"
    ha_config.mkdir()
    rel_body = b'{"tag_name": "v1.0.0", "zipball_url": "https://example.test/a.zip"}'
    with (
        patch("server.media_hub.integration_installer._CANDIDATE_ROOTS", (ha_config,)),
        patch("server.media_hub.integration_installer.httpx.AsyncClient", return_value=mock_client),
        patch(
            "server.media_hub.integration_installer.async_httpx_addon_github_get",
            new=AsyncMock(return_value=(200, rel_body, {}, "live")),
        ),
    ):
        res = await integration_installer.ensure_ha_mediahub_integration()

    assert res["status"] == "installed"
    assert (ha_config / "custom_components" / "smarthome_launcher" / "manifest.json").exists()
    assert not (ha_config / "escaped.txt").exists()
    assert not (ha_config / "custom_components" / "escaped.txt").exists()
