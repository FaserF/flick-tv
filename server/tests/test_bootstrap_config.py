# SPDX-License-Identifier: GPL-3.0-only
"""Tests for one-time server bootstrap config import, secret stripping, session secret, and API."""

from __future__ import annotations

import asyncio
import importlib
import json
import os
from pathlib import Path
from unittest.mock import AsyncMock, patch

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer

from server.bootstrap_config import (
    build_client_bootstrap_payload,
    load_server_config_state,
    run_startup_bootstrap_import,
)


def test_yaml_import_merges_sections_and_moves_to_processed(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    pytest.importorskip("yaml")
    monkeypatch.setenv("TEST_HA_TOKEN", "expanded-from-env")
    imp_dir = tmp_path / "import"
    imp_dir.mkdir(parents=True)
    cfg_file = imp_dir / "server-config.yaml"
    cfg_file.write_text(
        "\n".join(
            [
                "schema_version: 1",
                "preset: default",
                "instance:",
                "  instance_name: Acme Home Hub",
                "  default_locale: de",
                "features:",
                "  hermes: true",
                "integrations:",
                "  home_assistant:",
                "    url: http://ha.local:8123",
                "    token: ${TEST_HA_TOKEN}",
                "smarthome:",
                "  entities:",
                "    kitchen_light: light.kitchen",
                "  custom_integrations:",
                "    - custom_solar",
                "  systemd_allowlist:",
                "    - smart-hub.service",
                "fleet:",
                "  nodes:",
                "    - id: worker-1",
                "      url: http://worker-1:6767",
                "client_defaults:",
                "  common:",
                "    topic_prefix: acme",
                "automations:",
                "  - id: custom_morning",
                "    name: Custom Morning",
                "    enabled: true",
            ]
        ),
        encoding="utf-8",
    )

    res = run_startup_bootstrap_import(data_dir=tmp_path)
    assert res["ok"] is True
    assert res["imported"] is True
    assert res["preset"] == "default"
    assert not cfg_file.exists()

    moved = Path(res["moved_to"])
    assert moved.is_file()
    assert moved.parent == imp_dir / "processed"
    assert ".imported.yaml" in moved.name

    state = load_server_config_state(tmp_path)
    assert state["instance"]["instance_name"] == "Acme Home Hub"
    assert state["features"]["hermes"] is True
    assert state["integrations"]["home_assistant"]["token"] == "expanded-from-env"
    assert state["smarthome"]["entities"]["kitchen_light"] == "light.kitchen"
    assert state["smarthome"]["custom_integrations"] == ["custom_solar"]
    assert state["smarthome"]["systemd_allowlist"] == ["smart-hub.service"]
    assert state["fleet"] == [{"id": "worker-1", "url": "http://worker-1:6767"}]
    assert state["client_defaults"]["common"]["topic_prefix"] == "acme"
    assert state["automations"][0]["id"] == "custom_morning"
    assert (tmp_path / "instance_config.json").is_file()
    assert (tmp_path / "learned_routines.json").is_file()

    # Idempotent second boot: nothing left in import/
    res2 = run_startup_bootstrap_import(data_dir=tmp_path)
    assert res2 == {"ok": True, "imported": False, "reason": "no_config_file"}


def test_json_import_and_plaintext_secret_warning(tmp_path: Path) -> None:
    imp_dir = tmp_path / "import"
    imp_dir.mkdir(parents=True)
    cfg_file = imp_dir / "server-config.json"
    cfg_file.write_text(
        json.dumps(
            {
                "schema_version": 1,
                "preset": "minimal_standalone",
                "instance": {"instance_name": "Minimal Hub"},
                "integrations": {"demo": {"api_key": "plaintext-oops"}},
                "client_defaults": {
                    "common": {
                        "topic_prefix": "min",
                        "api_token": "should-be-stripped",
                        "nested": {"oauth_secret": "gone", "safe_flag": True},
                    }
                },
                "automations": [
                    {"id": "a1", "name": "Safe", "private_key": "strip-me"},
                ],
            }
        ),
        encoding="utf-8",
    )

    res = run_startup_bootstrap_import(data_dir=tmp_path)
    assert res["ok"] is True
    assert res["imported"] is True
    assert any("Plaintext secret-like field" in w for w in res["warnings"])
    assert Path(res["moved_to"]).name.endswith(".imported.json")

    payload = build_client_bootstrap_payload(
        capabilities={"chats": True},
        instance_cfg={"instance_name": "Minimal Hub", "default_locale": "en"},
        data_dir=tmp_path,
    )
    assert payload["ok"] is True
    assert payload["preset"] == "minimal_standalone"
    assert payload["client_defaults"]["common"]["topic_prefix"] == "min"
    assert "api_token" not in payload["client_defaults"]["common"]
    assert "oauth_secret" not in payload["client_defaults"]["common"]["nested"]
    assert payload["client_defaults"]["common"]["nested"]["safe_flag"] is True
    assert "private_key" not in payload["automation_templates"][0]
    assert "integrations" not in payload


@pytest.mark.parametrize(
    ("filename", "content"),
    [
        ("server-config.json", "{invalid json"),
        ("server-config.json", json.dumps({"schema_version": 99, "preset": "default"})),
        ("server-config.json", json.dumps({"schema_version": 1, "preset": "does_not_exist"})),
        ("server-config.yaml", "schema_version: [unclosed"),
    ],
)
def test_invalid_config_moves_to_failed_with_error_file(tmp_path: Path, filename: str, content: str) -> None:
    if filename.endswith(".yaml"):
        pytest.importorskip("yaml")
    imp_dir = tmp_path / "import"
    imp_dir.mkdir(parents=True)
    cfg_file = imp_dir / filename
    cfg_file.write_text(content, encoding="utf-8")

    res = run_startup_bootstrap_import(data_dir=tmp_path)
    assert res["ok"] is False
    assert res["imported"] is False
    assert not cfg_file.exists()

    failed_file = Path(res["moved_to"])
    assert failed_file.is_file()
    assert ".failed." in failed_file.name
    err_file = failed_file.with_name(failed_file.name[: -len(failed_file.suffix)] + ".error.txt")
    assert err_file.is_file()
    assert err_file.read_text(encoding="utf-8").strip()


def test_session_secret_autogenerated_and_persisted(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("HUB_SESSION_SECRET", raising=False)
    monkeypatch.setenv("HUB_DATA_DIR", str(tmp_path))

    import server.hermes_hub.config as cfg_mod

    try:
        reloaded = importlib.reload(cfg_mod)
        secret_file = tmp_path / ".session_secret"
        assert secret_file.is_file()
        first_secret = reloaded.SESSION_SECRET
        assert len(first_secret) >= 32
        assert secret_file.read_text(encoding="utf-8").strip() == first_secret.decode("utf-8")

        reloaded_again = importlib.reload(cfg_mod)
        assert reloaded_again.SESSION_SECRET == first_secret
    finally:
        # Restore env to avoid leaking tmp_path into subsequent tests
        os.environ.pop("HUB_DATA_DIR", None)
        importlib.reload(cfg_mod)


def test_client_bootstrap_endpoint(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("HUB_DATA_DIR", str(tmp_path))
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    imp_dir = tmp_path / "import"
    imp_dir.mkdir(parents=True)
    (imp_dir / "server-config.json").write_text(
        json.dumps(
            {
                "schema_version": 1,
                "preset": "default",
                "instance": {"instance_name": "Endpoint Hub", "default_locale": "en"},
                "client_defaults": {"common": {"topic_prefix": "ep", "secret_key": "never-expose"}},
            }
        ),
        encoding="utf-8",
    )
    assert run_startup_bootstrap_import(data_dir=tmp_path)["ok"] is True

    from server.hermes_hub import instance_config

    async def run() -> None:
        app = web.Application()
        app.add_routes(instance_config.instance_routes)
        with (
            patch.object(
                instance_config,
                "detect_capabilities_live",
                AsyncMock(return_value={"capabilities": {"chats": True, "home_assistant": True}}),
            ),
            patch.object(instance_config, "INSTANCE_CONFIG_FILE", str(tmp_path / "instance_config.json")),
        ):
            async with TestClient(TestServer(app)) as client:
                resp = await client.get("/api/v1/client-bootstrap")
                assert resp.status == 200
                body = await resp.json()
                assert body["ok"] is True
                assert body["preset"] == "default"
                assert body["instance_name"] == "Endpoint Hub"
                assert body["capabilities"] == {"chats": True, "home_assistant": True}
                assert body["client_defaults"]["common"]["topic_prefix"] == "ep"
                assert "secret_key" not in body["client_defaults"]["common"]

    asyncio.run(run())
