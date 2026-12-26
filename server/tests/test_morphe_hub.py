# SPDX-License-Identifier: GPL-3.0-only
"""Tests for the integrated Morphe Hub backend router."""

from __future__ import annotations

import time
from pathlib import Path
from types import SimpleNamespace
from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.morphe import build_morphe_router, load_morphe_core


def _build_app(tmp_path: Path, *, enabled: bool = True, **opts: Any) -> tuple[TestClient, SimpleNamespace]:
    options: dict[str, Any] = {
        "morphe_enabled": enabled,
        "morphe_storage_mode": "local",
        "morphe_local_dir": str(tmp_path / "apks"),
        "morphe_base_url": "/api/v1/morphe/download",
    }
    options.update(opts)
    state = SimpleNamespace(data_dir=tmp_path, options=options, ui_prefs={})
    app = FastAPI()
    app.include_router(build_morphe_router(state))
    return TestClient(app), state


def _seed_manifest(local_dir: Path) -> None:
    assert load_morphe_core() is True
    from faserf_morphe.engine.update_checker import make_entry_key, save_manifest
    from faserf_morphe.models import BuildManifestEntry

    local_dir.mkdir(parents=True, exist_ok=True)
    apk_path = local_dir / "sample-app-1.0.0.apk"
    apk_path.write_bytes(b"PK\x03\x04fake-apk-bytes")

    key = make_entry_key("SampleApp", "morphe", "arm64-v8a")
    entry = BuildManifestEntry(
        key=key,
        app_name="SampleApp",
        source="morphe",
        arch="arm64-v8a",
        apk="sample-app-1.0.0.apk",
        built_version="1.0.0",
        package_name="com.example.sample",
        version_code=100,
        sha256="b" * 64,
        size=apk_path.stat().st_size,
        added_ms=1700000000000,
    )
    save_manifest(local_dir / "manifest.json", {key: entry})


def test_disabled_gate(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    for key in ("MORPHE_ENABLED", "MORPHE_FEED_TOKEN", "MORPHE_STORAGE_MODE", "MORPHE_RELEASE_REPO"):
        monkeypatch.delenv(key, raising=False)
    client, _ = _build_app(tmp_path, enabled=False)

    st = client.get("/api/v1/morphe/status")
    assert st.status_code == 200
    body = st.json()
    assert body["enabled"] is False
    assert body["storage_mode"] == "local"
    assert isinstance(body["java_available"], bool)
    assert body["has_feed_token"] is False

    for path in ("/catalog.json", "/repo/index-v2.json", "/runs", "/download/app.apk"):
        resp = client.get(f"/api/v1/morphe{path}")
        assert resp.status_code == 503
        assert resp.json()["error"] == "morphe_disabled"

    run_resp = client.post("/api/v1/morphe/run", json={})
    assert run_resp.status_code == 503
    assert run_resp.json()["error"] == "morphe_disabled"


def test_catalog_fdroid_and_feed_token(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("MORPHE_ENABLED", "true")
    monkeypatch.setenv("MORPHE_FEED_TOKEN", "super-secret-feed-token")
    client, _ = _build_app(tmp_path, enabled=True)
    _seed_manifest(tmp_path / "apks")

    st = client.get("/api/v1/morphe/status")
    assert st.status_code == 200
    assert st.json()["has_feed_token"] is True

    catalog = client.get("/api/v1/morphe/catalog.json")
    assert catalog.status_code == 200
    assert catalog.json()["schema_version"] == 1
    assert catalog.json()["apps"][0]["package_name"] == "com.example.sample"

    # Missing/wrong token rejected with 401
    assert client.get("/api/v1/morphe/repo/index-v2.json").status_code == 401
    assert (
        client.get("/api/v1/morphe/repo/index-v2.json", headers={"X-Feed-Token": "wrong"}).status_code == 401
    )

    # Matching token returns F-Droid v2 index
    ok_idx = client.get(
        "/api/v1/morphe/repo/index-v2.json",
        headers={"X-Feed-Token": "super-secret-feed-token"},
    )
    assert ok_idx.status_code == 200
    idx_data = ok_idx.json()
    assert "com.example.sample" in idx_data["packages"]


def test_download_path_traversal_protection(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("MORPHE_ENABLED", "true")
    monkeypatch.delenv("MORPHE_STORAGE_MODE", raising=False)
    client, state = _build_app(tmp_path, enabled=True)
    local_dir = tmp_path / "apks"
    _seed_manifest(local_dir)

    outside = tmp_path / "secret.txt"
    outside.write_text("TOP SECRET", encoding="utf-8")
    escape_link = local_dir / "escape.apk"
    escape_link.symlink_to(outside)

    good = client.get("/api/v1/morphe/download/sample-app-1.0.0.apk")
    assert good.status_code == 200
    assert good.content == b"PK\x03\x04fake-apk-bytes"

    for bad_name in ("../secret.txt", "..%2Fsecret.txt", "sub/file.apk", "escape.apk"):
        resp = client.get(f"/api/v1/morphe/download/{bad_name}")
        assert resp.status_code in (400, 404), f"Expected rejection for {bad_name}, got {resp.status_code}"

    # Non-local mode disables direct downloads
    state.options["morphe_storage_mode"] = "r2"
    r2_resp = client.get("/api/v1/morphe/download/sample-app-1.0.0.apk")
    assert r2_resp.status_code == 404


def test_run_queue_202_and_persistence(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("MORPHE_ENABLED", "true")
    monkeypatch.delenv("MORPHE_STORAGE_MODE", raising=False)
    client, state = _build_app(tmp_path, enabled=True)

    missing = client.post("/api/v1/morphe/run", json={"app_name": "Sample"})
    assert missing.status_code == 400

    cli_jar = tmp_path / "cli.jar"
    patches_file = tmp_path / "patches.rvp"
    input_apk = tmp_path / "in.apk"
    cli_jar.write_bytes(b"jar")
    patches_file.write_bytes(b"rvp")
    input_apk.write_bytes(b"apk")

    def _fake_runner(cmd: list[str]) -> tuple[int, str, str]:
        # Produce output apk where -o points
        for idx, part in enumerate(cmd):
            if part in ("-o", "--out") and idx + 1 < len(cmd):
                out_path = Path(cmd[idx + 1])
                out_path.parent.mkdir(parents=True, exist_ok=True)
                out_path.write_bytes(b"PK\x03\x04patched")
        return 0, "ok", ""

    state.morphe_command_runner = _fake_runner
    resp = client.post(
        "/api/v1/morphe/run",
        json={
            "app_name": "SampleApp",
            "source": "morphe",
            "cli_jar": str(cli_jar),
            "patches_file": str(patches_file),
            "input_apk": str(input_apk),
            "version": "1.0.0",
            "publish": True,
        },
    )
    assert resp.status_code == 202
    run_id = resp.json()["run_id"]

    # Wait briefly for daemon worker thread
    deadline = time.time() + 5.0
    final_status = None
    while time.time() < deadline:
        runs = client.get("/api/v1/morphe/runs").json()["runs"]
        match = next((r for r in runs if r["run_id"] == run_id), None)
        if match and match["status"] in ("succeeded", "failed"):
            final_status = match
            break
        time.sleep(0.05)

    assert final_status is not None
    assert final_status["status"] == "succeeded", final_status
    assert final_status["artifact_url"] is not None
    assert (tmp_path / "morphe" / "runs.json").is_file()


def test_public_repo_refused_guardrail(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("MORPHE_ENABLED", "true")
    monkeypatch.setenv("MORPHE_STORAGE_MODE", "private_github")
    monkeypatch.setenv("MORPHE_RELEASE_REPO", "FaserF/smarthome-launcher")

    class _FakeSession:
        def get(self, url: str, **kwargs: Any) -> SimpleNamespace:
            return SimpleNamespace(status_code=200, json=lambda: {"private": False})

        def post(self, url: str, **kwargs: Any) -> SimpleNamespace:
            raise AssertionError("Must NEVER upload to forbidden/public repo!")

    client, state = _build_app(
        tmp_path,
        enabled=True,
        morphe_storage_mode="private_github",
        morphe_release_repo="FaserF/smarthome-launcher",
    )
    state.morphe_http_session = _FakeSession()

    resp = client.post(
        "/api/v1/morphe/run",
        json={
            "app_name": "SampleApp",
            "source": "morphe",
            "cli_jar": str(tmp_path / "cli.jar"),
            "patches_file": str(tmp_path / "patches.rvp"),
            "input_apk": str(tmp_path / "in.apk"),
            "publish": True,
        },
    )
    assert resp.status_code == 403
    assert resp.json()["error"] == "public_repo_refused"


def test_deploy_endpoint_mocked(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("MORPHE_ENABLED", "true")
    client, state = _build_app(tmp_path, enabled=True)
    _seed_manifest(tmp_path / "apks")

    calls: list[tuple[str, dict[str, Any]]] = []

    def _fake_post(url: str, payload: dict[str, Any], *, headers: dict[str, str], timeout: int) -> tuple[int, str, dict[str, str]]:
        calls.append((url, payload))
        return 200, '{"ok": true}', {"mcp-session-id": "sess-1"}

    state.morphe_http_post = _fake_post
    resp = client.post(
        "/api/v1/morphe/deploy",
        json={
            "targets": [
                {
                    "name": "testbed",
                    "transport": "mcphub_adb",
                    "endpoint": "https://mcphub.example.test/mcp",
                    "device_id": "emulator-5554",
                }
            ]
        },
    )
    assert resp.status_code == 200
    assert resp.json()["ok"] is True
    assert len(calls) >= 2
