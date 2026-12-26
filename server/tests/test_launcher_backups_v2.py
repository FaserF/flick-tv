"""Tests for single-latest-per-device JSON & ZIP v2 backup API."""

from __future__ import annotations

from pathlib import Path
from types import SimpleNamespace

from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.media_hub.routes_backups import build_backups_router


def _client(tmp_path: Path, max_count: int | None = None) -> TestClient:
    app = FastAPI()
    options = {} if max_count is None else {"launcher_backup_max_count": max_count}
    state = SimpleNamespace(options=options)
    app.include_router(build_backups_router(state, lambda: {"user_id": "tester"}, tmp_path))
    return TestClient(app)


def test_single_latest_json_and_zip_dedup_and_devices(tmp_path: Path) -> None:
    client = _client(tmp_path)

    r1 = client.post(
        "/api/v1/launcher/backups",
        data={
            "device_id": "pixel-10-pro",
            "platform": "android_phone",
            "app_version": "1.0.0",
            "content_sha256": "a" * 64,
            "auto": "true",
        },
        files={"archive": ("latest.json", b'{"meta":{"schemaVersion":2},"sections":{}}', "application/json")},
    )
    assert r1.status_code == 200
    assert r1.json()["unchanged"] is False
    assert r1.json()["backup"]["backup_id"] == "latest"
    assert r1.json()["backup"]["format"] == "json"

    r2 = client.post(
        "/api/v1/launcher/backups",
        data={
            "device_id": "pixel-10-pro",
            "platform": "android_phone",
            "app_version": "1.0.0",
            "content_sha256": "a" * 64,
            "auto": "true",
        },
        files={"archive": ("latest.json", b'{"meta":{"schemaVersion":2},"sections":{}}', "application/json")},
    )
    assert r2.status_code == 200
    assert r2.json()["unchanged"] is True

    # Upload a different ZIP snapshot; must overwrite latest and leave count == 1
    r3 = client.post(
        "/api/v1/launcher/backups",
        data={
            "device_id": "pixel-10-pro",
            "platform": "android_phone",
            "app_version": "1.0.1",
            "content_sha256": "b" * 64,
            "auto": "true",
        },
        files={"archive": ("latest.zip", b"PK\x03\x04dummy", "application/zip")},
    )
    assert r3.status_code == 200
    assert r3.json()["unchanged"] is False
    assert r3.json()["backup"]["format"] == "zip"

    # Also upload a second client
    r_tv = client.post(
        "/api/v1/launcher/backups",
        data={"device_id": "wohnzimmer_tv", "platform": "android_tv", "content_sha256": "c" * 64},
        files={"archive": ("latest.json", b'{"tv":true}', "application/json")},
    )
    assert r_tv.status_code == 200

    assert len(client.get("/api/v1/launcher/backups?device_id=pixel-10-pro").json()["backups"]) == 1
    meta = client.get("/api/v1/launcher/backups/latest/meta?device_id=pixel-10-pro")
    assert meta.status_code == 200
    assert meta.json()["backup"]["content_sha256"] == "b" * 64

    dl = client.get("/api/v1/launcher/backups/latest?device_id=pixel-10-pro")
    assert dl.status_code == 200
    assert dl.headers["content-type"] == "application/zip"
    assert dl.headers["x-backup-sha256"] == "b" * 64
    assert dl.headers["x-backup-platform"] == "android_phone"

    devices = client.get("/api/v1/launcher/backups/devices").json()["devices"]
    assert {d["device_id"] for d in devices} == {"pixel-10-pro", "wohnzimmer_tv"}


def test_rejects_bad_device_id(tmp_path: Path) -> None:
    client = _client(tmp_path)
    r = client.get("/api/v1/launcher/backups?device_id=../bad")
    assert r.status_code == 400
