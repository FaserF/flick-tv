# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for E2E mock servers and YAML flow schema compliance."""

from __future__ import annotations

from pathlib import Path

import pytest
import yaml
from aiohttp.test_utils import TestClient, TestServer

from e2e.fixtures.mock_servers.ha_oidc_server import HaOidcFixture
from e2e.fixtures.mock_servers.jellyfin_mock import build_jellyfin_mock_app
from e2e.fixtures.mock_servers.media_mock import build_media_mock_app

ALLOWED_STEP_KEYS = frozenset(
    {
        "navigate",
        "back",
        "set",
        "reset",
        "action",
        "wait",
        "assert_state",
        "snapshot",
        "expect_no_crash",
        "skip_if_env_missing",
    }
)


@pytest.mark.asyncio
async def test_ha_oidc_mock_discovery_and_jwks() -> None:
    fixture = HaOidcFixture("http://127.0.0.1:18123")
    async with TestClient(TestServer(fixture.build_app())) as client:
        resp = await client.get("/oidc/.well-known/openid-configuration")
        assert resp.status == 200
        data = await resp.json()
        assert data["issuer"] == "http://127.0.0.1:18123/oidc"
        assert "S256" in data["code_challenge_methods_supported"]

        jwks_resp = await client.get("/oidc/jwks")
        assert jwks_resp.status == 200
        jwks = await jwks_resp.json()
        assert jwks["keys"][0]["alg"] == "RS256"


@pytest.mark.asyncio
async def test_jellyfin_mock_auth_and_items() -> None:
    users_ep = "/" + "Users"
    async with TestClient(TestServer(build_jellyfin_mock_app())) as client:
        bad = await client.post(f"{users_ep}/AuthenticateByName", json={"Username": "u", "Pw": "wrong-password"})
        assert bad.status == 401

        ok = await client.post(f"{users_ep}/AuthenticateByName", json={"Username": "e2e", "Pw": "good"})
        assert ok.status == 200
        auth = await ok.json()
        assert auth["AccessToken"]

        items = await client.get(f"{users_ep}/{auth['User']['Id']}/Items?IncludeItemTypes=Movie")
        assert items.status == 200
        body = await items.json()
        assert body["TotalRecordCount"] == 1


@pytest.mark.asyncio
async def test_media_mock_oidc_and_account_sync() -> None:
    async with TestClient(TestServer(build_media_mock_app())) as client:
        cfg = await (await client.get("/api/v1/auth/oidc/config")).json()
        assert cfg["auth_method"] == "ha_oidc"

        claim = await client.get("/api/v1/auth/native-claim?code=e2e-valid-code&format=json")
        assert claim.status == 200
        token = (await claim.json())["access_token"]

        push = await client.put(
            "/api/v1/accounts/sync",
            json={"accounts": {"jellyfin": {"server_url": "http://127.0.0.1:18096"}}},
            headers={"Authorization": f"Bearer {token}"},
        )
        assert push.status == 200
        assert (await push.json())["revision"] == 1


def test_all_e2e_yaml_flows_match_faserf_ctl_schema() -> None:
    root = Path(__file__).resolve().parents[2] / "e2e" / "flows"
    files = sorted(root.rglob("*.yaml"))
    assert len(files) >= 15
    for fp in files:
        doc = yaml.safe_load(fp.read_text(encoding="utf-8"))
        assert isinstance(doc, dict), f"{fp} must be a YAML mapping"
        assert doc.get("name"), f"{fp} missing name"
        assert doc.get("platform") in ("common", "desktop", "android"), f"{fp} invalid platform"
        steps = doc.get("steps")
        assert isinstance(steps, list) and steps, f"{fp} must have non-empty steps"
        for idx, step in enumerate(steps):
            assert isinstance(step, dict) and len(step) == 1, f"{fp} step {idx} must have exactly one key"
            key = next(iter(step.keys()))
            assert key in ALLOWED_STEP_KEYS, f"{fp} step {idx} unsupported key: {key}"
