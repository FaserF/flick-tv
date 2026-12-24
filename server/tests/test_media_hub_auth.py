# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for Media Hub auth header resolution (X-Forwarded-Prefix, X-Auth-Token, ADDON_API_TOKEN)."""

from __future__ import annotations

from pathlib import Path
from types import SimpleNamespace

from server.media_hub.auth import AuthManager


def _fake_request(headers: dict[str, str], client_host: str = "127.0.0.1", cookies: dict[str, str] | None = None):
    return SimpleNamespace(
        headers=headers,
        cookies=cookies or {},
        client=SimpleNamespace(host=client_host),
    )


def test_accepts_x_forwarded_prefix_from_trusted_ingress(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.delenv("ADDON_API_TOKEN", raising=False)
    mgr = AuthManager(tmp_path)
    req = _fake_request({"X-Forwarded-Prefix": "/api/hassio_ingress/abc", "X-Forwarded-Host": "ha.local"})
    principal = mgr.resolve_request(req)
    assert principal is not None
    assert principal.via_ingress is True
    assert principal.role == "owner"


def test_rejects_x_forwarded_prefix_from_untrusted_ip(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.delenv("ADDON_API_TOKEN", raising=False)
    mgr = AuthManager(tmp_path)
    req = _fake_request({"X-Forwarded-Prefix": "/api/hassio_ingress/abc", "X-Forwarded-Host": "ha.local"}, client_host="203.0.113.99")
    assert mgr.resolve_request(req) is None


def test_accepts_x_auth_token_and_bearer_matching_addon_api_token(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("ADDON_API_TOKEN", "s3cr3t-addon-token")
    mgr = AuthManager(tmp_path)

    req_hdr = _fake_request({"X-Auth-Token": "s3cr3t-addon-token", "X-Forwarded-Host": "ha.local"})
    assert mgr.resolve_request(req_hdr) is not None

    req_bearer = _fake_request({"Authorization": "Bearer s3cr3t-addon-token", "X-Forwarded-Host": "ha.local"})
    assert mgr.resolve_request(req_bearer) is not None

    req_bad = _fake_request({"X-Auth-Token": "wrong-token", "X-Forwarded-Host": "ha.local"})
    assert mgr.resolve_request(req_bad) is None


def test_accepts_supervisor_token_constant_time(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.delenv("ADDON_API_TOKEN", raising=False)
    mgr = AuthManager(tmp_path)
    req_ok = _fake_request({"Authorization": "Bearer sup-tok-123", "X-Forwarded-Host": "ha.local"})
    assert mgr.resolve_request(req_ok, supervisor_token="sup-tok-123") is not None
    req_bad = _fake_request({"Authorization": "Bearer sup-tok-999", "X-Forwarded-Host": "ha.local"})
    assert mgr.resolve_request(req_bad, supervisor_token="sup-tok-123") is None


def test_accepts_api_token_file_fallback_when_env_unset(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.delenv("ADDON_API_TOKEN", raising=False)
    (tmp_path / ".api_token").write_text("file-tok-32chars-value-1234567890", encoding="utf-8")
    mgr = AuthManager(tmp_path)

    req_ok = _fake_request({"X-Auth-Token": "file-tok-32chars-value-1234567890", "X-Forwarded-Host": "127.0.0.1:8198"})
    assert mgr.resolve_request(req_ok) is not None

    req_bad = _fake_request({"X-Auth-Token": "wrong-token", "X-Forwarded-Host": "127.0.0.1:8198"})
    assert mgr.resolve_request(req_bad) is None
