# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for unified HA OIDC SSO config and Central Account Sync API."""

from __future__ import annotations

from pathlib import Path
from types import SimpleNamespace

from fastapi import FastAPI, Request
from fastapi.testclient import TestClient

from server.media_hub.account_sync import AccountSyncStore
from server.media_hub.auth import AuthManager, AuthPrincipal, require_principal
from server.media_hub.oidc import oidc_config_summary
from server.media_hub.routes_accounts import build_accounts_router


def _build_test_app(tmp_path: Path) -> tuple[FastAPI, AuthManager, AccountSyncStore]:
    auth = AuthManager(tmp_path)
    store = AccountSyncStore(tmp_path / "account_sync.enc", auth._secret)
    state = SimpleNamespace(auth=auth, account_sync=store, ws_bus=None)

    def _get_user(request: Request) -> AuthPrincipal:
        return require_principal(auth.resolve_request(request))

    app = FastAPI()
    app.include_router(build_accounts_router(state, _get_user))
    return app, auth, store


def _auth_headers(auth: AuthManager, user_id: str, role: str = "owner") -> dict[str, str]:
    principal = AuthPrincipal(user_id=user_id, role=role, provider="oidc", account_handle=user_id)
    tok = auth.issue_session_cookie(principal)
    return {
        "Authorization": f"Bearer {tok}",
        "X-Forwarded-Host": "hub.example.test",
    }


def test_oidc_config_summary_from_env_and_ha_url(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    monkeypatch.setenv("OIDC_ENABLED", "true")
    monkeypatch.setenv("OIDC_CLIENT_ID", "smarthome-launcher-client")
    monkeypatch.setenv("HA_URL", "https://ha.example.test")
    monkeypatch.delenv("OIDC_ISSUER_URL", raising=False)

    summary = oidc_config_summary({})
    assert summary["enabled"] is True
    assert summary["auth_method"] == "ha_oidc"
    assert summary["issuer_url"] == "https://ha.example.test/oidc"
    assert summary["authorize_endpoint"] == "/api/v1/auth/oidc/login"
    assert summary["accounts_sync_endpoint"] == "/api/v1/accounts/sync"


def test_account_sync_full_crud_and_secret_masking(tmp_path: Path) -> None:
    app, auth, _store = _build_test_app(tmp_path)
    client = TestClient(app)
    hdrs = _auth_headers(auth, "oidc:alice")

    # Initial empty snapshot
    r0 = client.get("/api/v1/accounts/sync", headers=hdrs)
    assert r0.status_code == 200
    assert r0.json()["revision"] == 0
    assert r0.json()["accounts"] == {}

    # Batch push for all supported launcher providers
    payload = {
        "device_id": "win-desktop-1",
        "accounts": {
            "home_assistant": {
                "server_url": "https://ha.example.test",
                "username": "alice",
                "credentials": {"access_token": "ha_tok_super_secret_12345"},
            },
            "jellyfin": {
                "server_url": "https://jf.example.test",
                "account_id": "jf-user-1",
                "username": "alice",
                "credentials": {"api_key": "jf_secret_key_987654"},
            },
            "seerr": {
                "server_url": "https://seerr.example.test",
                "credentials": {"api_key": "seerr_key_abc12345"},
            },
            "spotify": {
                "account_id": "alice_sp",
                "display_name": "Alice",
                "credentials": {"sp_dc": "sp_dc_cookie_value_xyz"},
            },
            "youtube": {
                "account_id": "@alice",
                "display_name": "Alice YT",
                "credentials": {"oauth_token": "yt_oauth_token_value"},
            },
            "devices": {
                "devices": [
                    {"id": "tv-living", "name": "Living Room TV", "kind": "android_tv"},
                    {"id": "phone-1", "name": "Phone", "kind": "android_phone"},
                ]
            },
            "custom:immich": {
                "server_url": "https://photos.example.test",
                "credentials": {"api_key": "immich_key_123456"},
            },
        },
    }
    r1 = client.put("/api/v1/accounts/sync", json=payload, headers=hdrs)
    assert r1.status_code == 200
    body = r1.json()
    assert body["revision"] == 7
    assert "credentials" not in body["accounts"]["jellyfin"]
    assert body["accounts"]["jellyfin"]["has_credentials"] is True
    assert body["accounts"]["jellyfin"]["credentials_preview"]["api_key"] != "jf_secret_key_987654"
    assert len(body["accounts"]["devices"]["devices"]) == 2

    # Pull with include_secrets=true returns decrypted secrets
    r2 = client.get("/api/v1/accounts/sync?include_secrets=true", headers=hdrs)
    assert r2.status_code == 200
    assert r2.json()["accounts"]["jellyfin"]["credentials"]["api_key"] == "jf_secret_key_987654"
    assert r2.json()["accounts"]["custom:immich"]["credentials"]["api_key"] == "immich_key_123456"

    # Incremental pull with since_rev
    r3 = client.get(f"/api/v1/accounts/sync?since_rev={body['revision']}", headers=hdrs)
    assert r3.status_code == 200
    assert r3.json()["accounts"] == {}

    # Single-provider upsert & delete tombstone
    r4 = client.put(
        "/api/v1/accounts/sync/seerr?device_id=android-tv-1",
        json={"server_url": "https://seerr2.example.test", "username": "alice"},
        headers=hdrs,
    )
    assert r4.status_code == 200
    assert r4.json()["account"]["server_url"] == "https://seerr2.example.test"

    r5 = client.delete("/api/v1/accounts/sync/spotify?device_id=android-tv-1", headers=hdrs)
    assert r5.status_code == 200
    assert r5.json()["deleted"] is True

    r6 = client.get("/api/v1/accounts/sync/spotify", headers=hdrs)
    assert r6.status_code == 200
    assert r6.json()["deleted"] is True
    assert r6.json()["has_credentials"] is False


def test_account_sync_user_isolation_and_auth_gates(tmp_path: Path) -> None:
    app, auth, _store = _build_test_app(tmp_path)
    client = TestClient(app)

    # Unauthenticated via reverse proxy -> 401
    r_unauth = client.get("/api/v1/accounts/sync", headers={"X-Forwarded-Host": "hub.example.test"})
    assert r_unauth.status_code == 401

    # Guest session -> 403
    guest_hdrs = _auth_headers(auth, "guest:anon1", role="guest")
    r_guest = client.get("/api/v1/accounts/sync", headers=guest_hdrs)
    assert r_guest.status_code == 403

    # Alice writes, Bob cannot see Alice's accounts
    alice_hdrs = _auth_headers(auth, "oidc:alice")
    bob_hdrs = _auth_headers(auth, "oidc:bob")
    client.put(
        "/api/v1/accounts/sync/jellyfin",
        json={"server_url": "https://jf-alice.example.test"},
        headers=alice_hdrs,
    )
    assert client.get("/api/v1/accounts/sync/jellyfin", headers=bob_hdrs).status_code == 404

    # Invalid provider rejected with 400
    r_bad = client.put(
        "/api/v1/accounts/sync/bad provider!",
        json={"server_url": "https://x.example.test"},
        headers=alice_hdrs,
    )
    assert r_bad.status_code == 400
