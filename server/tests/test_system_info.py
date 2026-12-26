# SPDX-License-Identifier: GPL-3.0-only
"""Tests for sanitized GET /api/v1/system/info endpoint."""

from __future__ import annotations

import json
import re
from types import SimpleNamespace

from fastapi import FastAPI, HTTPException
from fastapi.params import Depends as DependsParam
from fastapi.testclient import TestClient

from server.media_hub.system_info_routes import build_system_info_router


def _make_state() -> SimpleNamespace:
    ext_mgr = SimpleNamespace(
        extensions={"demo": object(), "radio": object()},
        private_capabilities_status=lambda: {"private_plugins_loaded": 1},
    )
    return SimpleNamespace(
        db=SimpleNamespace(backend="sqlite"),
        cache=SimpleNamespace(max_mb=256),
        extensions=ext_mgr,
        cdp=SimpleNamespace(connected=False),
        novnc_enabled=True,
        group_sessions=SimpleNamespace(sessions={"s1": object()}),
        status_payload=lambda: {"version": "0.8.0"},
    )


def _make_client(authenticated: bool = True) -> TestClient:
    app = FastAPI()

    def _auth() -> dict[str, str]:
        if not authenticated:
            raise HTTPException(status_code=401, detail="Unauthorized")
        return {"user_id": "tester", "role": "owner"}

    app.include_router(build_system_info_router(_make_state(), _auth))
    return TestClient(app)


def test_system_info_returns_sanitized_runtime_telemetry(monkeypatch) -> None:
    monkeypatch.setenv("HUB_ENABLE_MEDIA", "true")
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")
    monkeypatch.setenv("GIT_COMMIT", "abc1234deadbeef")
    monkeypatch.setenv("ADDON_API_TOKEN", "super-secret-token-value")

    client = _make_client(authenticated=True)
    resp = client.get("/api/v1/system/info")
    assert resp.status_code == 200
    body = resp.json()

    assert body["ok"] is True
    assert body["hub_version"] == "0.8.0"
    assert body["commit_id"] == "abc1234"
    assert isinstance(body["uptime_seconds"], int) and body["uptime_seconds"] >= 0
    assert body["runtime"]["python"]
    assert body["runtime"]["fastapi"]
    assert body["runtime"]["pydantic"]
    assert body["runtime"]["uvicorn"]
    assert body["platform"]["os"]
    assert body["platform"]["arch"]
    assert "media" in body["enabled_subapps"]
    assert "switchcraft" in body["enabled_subapps"]
    assert body["plugins"] == {"installed_count": 2, "private_loaded_count": 1}
    assert body["storage"]["db_backend"] == "sqlite"
    assert body["storage"]["cache_max_mb"] == 256
    assert body["capabilities"]["active_group_sessions"] == 1

    serialized = json.dumps(body)
    assert "super-secret-token-value" not in serialized
    assert "hostname" not in serialized.lower()
    assert "public_url" not in serialized.lower()
    assert not re.search(r"\b(?:100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])|192\.168|10\.)\.\d{1,3}\b", serialized)


def test_system_info_requires_hub_auth() -> None:
    client = _make_client(authenticated=False)
    resp = client.get("/api/v1/system/info")
    assert resp.status_code == 401


def test_system_info_dependency_uses_fastapi_depends() -> None:
    def _user() -> str:
        return "ok"

    router = build_system_info_router(_make_state(), _user)
    route = next(r for r in router.routes if getattr(r, "path", None) == "/api/v1/system/info")
    assert route.dependencies
    assert isinstance(route.dependencies[0], DependsParam)
