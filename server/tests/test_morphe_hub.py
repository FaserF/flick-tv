# SPDX-License-Identifier: GPL-3.0-only
"""Tests for the integrated Morphe Hub backend router."""

from __future__ import annotations

import time
from datetime import datetime
from pathlib import Path
from types import SimpleNamespace
from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.morphe import build_morphe_router, load_morphe_core


def _build_app(
    tmp_path: Path,
    *,
    enabled: bool = True,
    get_user: Any | None = None,
    **opts: Any,
) -> tuple[TestClient, SimpleNamespace]:
    options: dict[str, Any] = {
        "morphe_enabled": enabled,
        "morphe_storage_mode": "local",
        "morphe_local_dir": str(tmp_path / "apks"),
        "morphe_base_url": "/api/v1/morphe/download",
    }
    options.update(opts)
    state = SimpleNamespace(data_dir=tmp_path, options=options, ui_prefs={})
    app = FastAPI()
    app.include_router(build_morphe_router(state, get_user=get_user))
    return TestClient(app), state


def _seed_manifest(local_dir: Path) -> None:
    assert load_morphe_core() is True
    from faserf_morphe.engine.update_checker import make_entry_key, save_manifest
    from faserf_morphe.models import BuildManifestEntry

    local_dir.mkdir(parents=True, exist_ok=True)
    apk_path = local_dir / "sample-app-1.0.0.apk"
    apk_path.write_bytes(b"PK\x03\x04fake-apk-bytes")

    latest_dir = local_dir / "latest"
    latest_dir.mkdir(parents=True, exist_ok=True)
    (latest_dir / "sample-app-1.0.0.apk").write_bytes(b"PK\x03\x04tagged-apk-bytes")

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


def _wait_for_run(client: TestClient, run_id: str, timeout_s: float = 5.0) -> dict[str, Any]:
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        runs = client.get("/api/v1/morphe/runs").json()["runs"]
        match = next((r for r in runs if r["run_id"] == run_id), None)
        if match and match["status"] in ("succeeded", "failed"):
            return match
        time.sleep(0.05)
    raise AssertionError(f"Run {run_id} did not finish within {timeout_s}s")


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
    assert body["has_keystore"] is False

    for path in ("/catalog.json", "/repo/index-v2.json", "/check-updates", "/runs", "/download/app.apk", "/download/latest/app.apk"):
        resp = client.get(f"/api/v1/morphe{path}")
        assert resp.status_code == 503
        assert resp.json()["error"] == "morphe_disabled"

    assert client.post("/api/v1/morphe/run", json={}).status_code == 503


def test_catalog_fdroid_feed_token_and_async_auth(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("MORPHE_ENABLED", "true")
    monkeypatch.setenv("MORPHE_FEED_TOKEN", "super-secret-feed-token")
    client, _ = _build_app(tmp_path, enabled=True)
    _seed_manifest(tmp_path / "apks")

    assert client.get("/api/v1/morphe/status").json()["has_feed_token"] is True
    catalog = client.get("/api/v1/morphe/catalog.json")
    assert catalog.status_code == 200
    assert catalog.json()["apps"][0]["package_name"] == "com.example.sample"

    assert client.get("/api/v1/morphe/repo/index-v2.json").status_code == 401
    assert client.get("/api/v1/morphe/repo/index-v2.json", headers={"X-Feed-Token": "wrong"}).status_code == 401

    ok_idx = client.get("/api/v1/morphe/repo/index-v2.json", headers={"X-Feed-Token": "super-secret-feed-token"})
    assert ok_idx.status_code == 200
    assert "com.example.sample" in ok_idx.json()["packages"]

    # Async get_user without feed token must be awaited cleanly
    monkeypatch.delenv("MORPHE_FEED_TOKEN", raising=False)
    auth_calls: list[str] = []

    async def _async_user(request: Any = None) -> dict[str, str]:
        auth_calls.append("called")
        return {"user": "tester"}

    async_client, _ = _build_app(tmp_path, enabled=True, get_user=_async_user)
    idx_async = async_client.get("/api/v1/morphe/repo/index-v2.json")
    assert idx_async.status_code == 200
    assert len(auth_calls) >= 1


def test_download_tagged_and_path_traversal_protection(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("MORPHE_ENABLED", "true")
    monkeypatch.delenv("MORPHE_STORAGE_MODE", raising=False)
    client, state = _build_app(tmp_path, enabled=True)
    local_dir = tmp_path / "apks"
    _seed_manifest(local_dir)

    outside = tmp_path / "secret.txt"
    outside.write_text("TOP SECRET", encoding="utf-8")
    (local_dir / "escape.apk").symlink_to(outside)
    (local_dir / "latest" / "escape-tagged.apk").symlink_to(outside)

    # Single-segment legacy URL
    good = client.get("/api/v1/morphe/download/sample-app-1.0.0.apk")
    assert good.status_code == 200 and good.content == b"PK\x03\x04fake-apk-bytes"

    # Tagged LocalVolumePublisher URL
    tagged = client.get("/api/v1/morphe/download/latest/sample-app-1.0.0.apk")
    assert tagged.status_code == 200 and tagged.content == b"PK\x03\x04tagged-apk-bytes"

    for bad_path in (
        "../secret.txt",
        "..%2Fsecret.txt",
        "latest/../secret.txt",
        "latest/..%2Fsecret.txt",
        "bad!tag/sample-app-1.0.0.apk",
        "escape.apk",
        "latest/escape-tagged.apk",
    ):
        resp = client.get(f"/api/v1/morphe/download/{bad_path}")
        assert resp.status_code in (400, 404), f"Expected rejection for {bad_path}, got {resp.status_code}"

    state.options["morphe_storage_mode"] = "r2"
    assert client.get("/api/v1/morphe/download/latest/sample-app-1.0.0.apk").status_code == 404


def test_check_updates_and_registry_run(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("MORPHE_ENABLED", "true")
    monkeypatch.delenv("MORPHE_STORAGE_MODE", raising=False)
    client, _ = _build_app(tmp_path, enabled=True)
    _seed_manifest(tmp_path / "apks")

    upd = client.get("/api/v1/morphe/check-updates")
    assert upd.status_code == 200
    upd_body = upd.json()
    assert upd_body["ok"] is True
    assert upd_body["count"] >= 1
    assert any(item["app_name"] == "youtube" for item in upd_body["to_rebuild"])

    # Unknown app_id -> 404
    assert client.post("/api/v1/morphe/run", json={"app_id": "nonexistent-app"}).status_code == 404

    # Known app_id without explicit paths queues via registry (202)
    r_yt = client.post("/api/v1/morphe/run", json={"app_id": "youtube"})
    assert r_yt.status_code == 202
    assert r_yt.json()["run"]["app_id"] == "youtube"
    assert r_yt.json()["run"]["id"] == r_yt.json()["run"]["run_id"]
    datetime.fromisoformat(r_yt.json()["run"]["started_at"])
    datetime.fromisoformat(r_yt.json()["run"]["created_at"])

    # Empty {} defaults to all enabled apps from registry (202)
    r_all = client.post("/api/v1/morphe/run", json={})
    assert r_all.status_code == 202
    assert len(r_all.json()["runs"]) >= 1


def test_run_queue_signing_and_persistence(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("MORPHE_ENABLED", "true")
    monkeypatch.delenv("MORPHE_STORAGE_MODE", raising=False)
    client, state = _build_app(tmp_path, enabled=True)

    assert client.post("/api/v1/morphe/run", json={"app_name": "Sample"}).status_code == 400

    cli_jar = tmp_path / "cli.jar"
    patches_file = tmp_path / "patches.rvp"
    input_apk = tmp_path / "in.apk"
    cli_jar.write_bytes(b"jar")
    patches_file.write_bytes(b"rvp")
    input_apk.write_bytes(b"apk")

    def _fake_runner(cmd: list[str]) -> tuple[int, str, str]:
        for idx, part in enumerate(cmd):
            if part in ("-o", "--out") and idx + 1 < len(cmd):
                out_path = Path(cmd[idx + 1])
                out_path.parent.mkdir(parents=True, exist_ok=True)
                out_path.write_bytes(b"PK\x03\x04patched")
        return 0, "ok", ""

    ks_path = tmp_path / "test.keystore"
    ks_path.write_bytes(b"ks-bytes")
    sign_calls: list[list[str]] = []

    def _fake_signer(cmd: list[str], env: Any = None) -> tuple[int, str, str]:
        sign_calls.append(list(cmd))
        # Produce zipaligned or signed file if referenced
        for arg in cmd:
            if arg.endswith(".apk") and "signed" in arg:
                Path(arg).write_bytes(b"PK\x03\x04signed")
        return 0, "signed ok", ""

    state.morphe_command_runner = _fake_runner
    state.morphe_signer_runner = _fake_signer
    state.options.update(
        morphe_keystore_path=str(ks_path),
        morphe_keystore_password="secret",
        morphe_key_alias="release",
    )

    resp = client.post(
        "/api/v1/morphe/run",
        json={
            "app_name": "SampleApp", "source": "morphe",
            "cli_jar": str(cli_jar), "patches_file": str(patches_file), "input_apk": str(input_apk),
            "version": "1.0.0", "publish": True,
        },
    )
    assert resp.status_code == 202
    run_id = resp.json()["run_id"]
    final_status = _wait_for_run(client, run_id)
    assert final_status["status"] == "succeeded", final_status
    assert final_status["signed"] is True
    assert final_status["artifact_url"].endswith(".apk")
    assert len(sign_calls) >= 1
    assert final_status["id"] == final_status["run_id"]
    assert final_status["app_id"] == final_status["app_name"]
    datetime.fromisoformat(final_status["started_at"])
    datetime.fromisoformat(final_status["created_at"])

    # LocalVolumePublisher URL must download with HTTP 200
    rel = final_status["artifact_url"].split("/api/v1/morphe/download/", 1)[1]
    assert client.get(f"/api/v1/morphe/download/{rel}").status_code == 200

    # Sign required without keystore fails clearly
    state.options.update(morphe_keystore_path="", morphe_keystore_b64="", morphe_sign_required=True)
    r_fail = client.post(
        "/api/v1/morphe/run",
        json={
            "app_name": "SampleApp", "source": "morphe",
            "cli_jar": str(cli_jar), "patches_file": str(patches_file), "input_apk": str(input_apk),
            "publish": False,
        },
    )
    assert r_fail.status_code == 202
    fail_status = _wait_for_run(client, r_fail.json()["run_id"])
    assert fail_status["status"] == "failed"
    assert fail_status["error_type"] == "SigningKeystoreMissing"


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
        tmp_path, enabled=True, morphe_storage_mode="private_github", morphe_release_repo="FaserF/smarthome-launcher",
    )
    state.morphe_http_session = _FakeSession()

    resp = client.post(
        "/api/v1/morphe/run",
        json={
            "app_name": "SampleApp", "source": "morphe",
            "cli_jar": str(tmp_path / "cli.jar"), "patches_file": str(tmp_path / "patches.rvp"),
            "input_apk": str(tmp_path / "in.apk"), "publish": True,
        },
    )
    assert resp.status_code == 403 and resp.json()["error"] == "public_repo_refused"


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
        json={"targets": [{"name": "testbed", "transport": "mcphub_adb", "endpoint": "https://mcphub.example.test/mcp", "device_id": "emulator-5554"}]},
    )
    assert resp.status_code == 200 and resp.json()["ok"] is True and len(calls) >= 2
