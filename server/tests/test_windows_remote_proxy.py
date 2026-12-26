# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for authenticated Windows Desktop Remote Agent proxy routes."""

from __future__ import annotations

import json
from types import SimpleNamespace
from typing import Any

import httpx
import pytest
from fastapi import FastAPI, HTTPException, Request
from fastapi.testclient import TestClient

from server.gateway import MEDIA_HUB_PREFIXES, resolve_upstream
from server.media_hub.auth import AuthPrincipal
from server.media_hub.windows_remote_routes import (
    build_windows_remote_router,
    validate_remote_endpoint,
)
from server.switchcraft.windows_relay import WindowsAgentRegistry


def _build_test_app(
    *,
    hosts: dict[str, Any] | None = None,
    transport: httpx.MockTransport | None = None,
    authenticated: bool = True,
    use_switchcraft_registry: bool = False,
) -> tuple[TestClient, SimpleNamespace]:
    state = SimpleNamespace(
        options={},
        windows_remote_hosts=hosts if hosts is not None else {},
        windows_remote_http_client=(
            httpx.AsyncClient(transport=transport, follow_redirects=False)
            if transport is not None
            else None
        ),
        switchcraft_agents=WindowsAgentRegistry() if use_switchcraft_registry else None,
    )

    def _get_user(_request: Request) -> AuthPrincipal:
        if not authenticated:
            raise HTTPException(status_code=401, detail="Authentication required")
        return AuthPrincipal(user_id="owner", role="owner", display_name="Owner")

    app = FastAPI()
    app.include_router(build_windows_remote_router(state, _get_user))
    return TestClient(app), state


def test_gateway_routes_remote_prefix_to_media_hub() -> None:
    media = "http://127.0.0.1:8199"
    hermes = "http://127.0.0.1:8091"
    assert "/api/v1/remote/" in MEDIA_HUB_PREFIXES
    assert resolve_upstream("/api/v1/remote/windows/pc-1/status", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/v1/remote/windows/pc-1/system/lock", media, hermes) == ("media_hub", media)


def test_auth_required_on_all_proxy_routes() -> None:
    client, _ = _build_test_app(
        hosts={"pc-1": {"endpoint": "http://127.0.0.1:8765"}},
        authenticated=False,
    )
    assert client.get("/api/v1/remote/windows/hosts").status_code == 401
    assert client.get("/api/v1/remote/windows/pc-1/status").status_code == 401
    assert client.post("/api/v1/remote/windows/pc-1/shell", json={"command": "whoami"}).status_code == 401
    assert client.post("/api/v1/remote/windows/pc-1/system/lock", json={}).status_code == 401


@pytest.mark.parametrize(
    "bad_url",
    [
        "http://169.254.169.254/latest/meta-data",
        "http://169.254.0.1:8765",
        "http://[::ffff:169.254.169.254]:8765",
        "http://[fe80::1]:8765",
        "http://metadata.google.internal",
        "http://metadata.goog",
        "http://0.0.0.0:8765",
        "file:///etc/passwd",
        "ftp://127.0.0.1:8765",
        "http://user:pass@127.0.0.1:8765",
        "http://127.0.0.1:8765?foo=bar",
    ],
)
def test_ssrf_endpoints_are_blocked(bad_url: str) -> None:
    with pytest.raises(ValueError):
        validate_remote_endpoint(bad_url)

    client, _ = _build_test_app(hosts={"evil-pc": {"endpoint": bad_url}})
    resp = client.get("/api/v1/remote/windows/evil-pc/status")
    assert resp.status_code == 403
    assert resp.json()["detail"]["error"] == "blocked_ssrf_endpoint"


def test_unregistered_and_invalid_host_ids_rejected() -> None:
    client, _ = _build_test_app(hosts={"pc-1": {"endpoint": "http://127.0.0.1:8765"}})
    assert client.get("/api/v1/remote/windows/unknown-pc/status").status_code == 404
    assert client.get("/api/v1/remote/windows/..%2Fetc/status").status_code in (400, 404)
    assert client.post("/api/v1/remote/windows/pc-1/system/bad!action", json={}).status_code == 400


def test_tier2_403_and_401_passed_through_transparently() -> None:
    seen: list[tuple[str, str, str | None, dict[str, Any]]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content.decode("utf-8")) if request.content else {}
        seen.append((request.method, request.url.path, request.headers.get("Authorization"), body))
        if request.url.path == "/api/v1/info":
            return httpx.Response(401, json={"ok": False, "error": "Unauthorized"})
        if request.url.path == "/api/v1/system/lock" and not body.get("telegram_approved"):
            return httpx.Response(
                403,
                json={
                    "ok": False,
                    "blocked": True,
                    "telegram_approval_required": True,
                    "status": "TELEGRAM_APPROVAL_REQUIRED",
                },
            )
        if request.url.path == "/api/v1/remote/frame" and request.url.params.get("approved") != "1":
            return httpx.Response(
                403,
                json={"ok": False, "blocked": True, "status": "TELEGRAM_APPROVAL_REQUIRED"},
            )
        return httpx.Response(200, json={"ok": True})

    client, _ = _build_test_app(
        hosts={"pc-1": {"endpoint": "http://127.0.0.1:8765"}},
        transport=httpx.MockTransport(handler),
    )

    r_unauth = client.get("/api/v1/remote/windows/pc-1/status", headers={"Authorization": "Bearer bad"})
    assert r_unauth.status_code == 401
    assert r_unauth.json()["error"] == "Unauthorized"

    r_lock = client.post(
        "/api/v1/remote/windows/pc-1/system/lock",
        headers={"Authorization": "Bearer paired-tok"},
        json={"telegram_approved": False},
    )
    assert r_lock.status_code == 403
    assert r_lock.json()["status"] == "TELEGRAM_APPROVAL_REQUIRED"

    r_shot = client.get(
        "/api/v1/remote/windows/pc-1/screenshot",
        headers={"Authorization": "Bearer paired-tok"},
    )
    assert r_shot.status_code == 403
    assert r_shot.json()["blocked"] is True

    # Ensure proxy never injected telegram_approved=true or altered Bearer auth.
    assert seen[0] == ("GET", "/api/v1/info", "Bearer bad", {})
    assert seen[1] == ("POST", "/api/v1/system/lock", "Bearer paired-tok", {"telegram_approved": False})


def test_happy_path_proxy_endpoints_and_registry_listing() -> None:
    calls: list[tuple[str, str, str | None, str]] = []

    def handler(request: httpx.Request) -> httpx.Response:
        calls.append((request.method, str(request.url), request.headers.get("Authorization"), request.content.decode("utf-8")))
        if request.url.path == "/api/v1/remote/frame":
            return httpx.Response(200, content=b"\xff\xd8\xff\xe0jpeg", headers={"Content-Type": "image/jpeg"})
        return httpx.Response(200, json={"ok": True, "path": request.url.path})

    client, state = _build_test_app(
        transport=httpx.MockTransport(handler),
        use_switchcraft_registry=True,
    )
    state.switchcraft_agents.register(
        agent_id="workstation-1",
        hostname="WORKSTATION-1",
        version="8.7.0",
        capabilities=["remote", "mcp"],
        endpoint="http://127.0.0.1:8765",
    )

    hdrs = {"Authorization": "Bearer pc-token-123"}

    hosts_resp = client.get("/api/v1/remote/windows/hosts")
    assert hosts_resp.status_code == 200
    assert hosts_resp.json()["hosts"][0]["host_id"] == "workstation-1"

    assert client.get("/api/v1/remote/windows/workstation-1/status", headers=hdrs).status_code == 200
    assert client.get("/api/v1/remote/windows/workstation-1/vitals", headers=hdrs).status_code == 200

    shot = client.get("/api/v1/remote/windows/workstation-1/screenshot?approved=1", headers=hdrs)
    assert shot.status_code == 200
    assert shot.headers["content-type"].startswith("image/jpeg")
    assert shot.content.startswith(b"\xff\xd8")

    assert client.post(
        "/api/v1/remote/windows/workstation-1/input",
        headers=hdrs,
        json={"action": "click", "x": 10, "y": 20, "telegram_approved": True},
    ).status_code == 200
    assert client.get("/api/v1/remote/windows/workstation-1/windows", headers=hdrs).status_code == 200
    assert client.get("/api/v1/remote/windows/workstation-1/processes", headers=hdrs).status_code == 200
    assert client.get("/api/v1/remote/windows/workstation-1/files?path=C:/Temp", headers=hdrs).status_code == 200
    assert client.post(
        "/api/v1/remote/windows/workstation-1/shell",
        headers=hdrs,
        json={"command": "Get-Date", "telegram_approved": True},
    ).status_code == 200
    assert client.get("/api/v1/remote/windows/workstation-1/clipboard", headers=hdrs).status_code == 200
    assert client.post(
        "/api/v1/remote/windows/workstation-1/notify",
        headers=hdrs,
        json={"title": "Hello", "message": "World"},
    ).status_code == 200
    assert client.post(
        "/api/v1/remote/windows/workstation-1/system/lock",
        headers=hdrs,
        json={"telegram_approved": True},
    ).status_code == 200
    assert client.get("/api/v1/remote/windows/workstation-1/policy", headers=hdrs).status_code == 200
    assert client.get("/api/v1/remote/windows/workstation-1/audit", headers=hdrs).status_code == 200

    assert all(auth == "Bearer pc-token-123" for _m, _u, auth, _b in calls)
    assert any(path.endswith("/api/v1/remote/shell") for _m, path, _a, _b in calls)
    assert any(path.endswith("/api/v1/remote/audit") for _m, path, _a, _b in calls)
