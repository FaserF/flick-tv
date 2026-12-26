# SPDX-License-Identifier: GPL-3.0-only
"""FastAPI auth-gate and OpenAPI contract fuzz tests for the Hub Media API."""

from __future__ import annotations

import importlib.util
import sys
from pathlib import Path
from typing import Any

import pytest

REPO_ROOT = Path(__file__).resolve().parents[2]
FUZZ_SCRIPT_CANDIDATES = (
    REPO_ROOT / ".faserf-template" / "scripts" / "test_fastapi_contract_fuzz.py",
    REPO_ROOT.parent / "repo-template" / "scripts" / "test_fastapi_contract_fuzz.py",
)

# Explicit unauthenticated allowlist for public/auth/signed-token/guest endpoints.
PUBLIC_API_ALLOWLIST: tuple[str, ...] = (
    "/api/health",
    "/api/v1/health",
    "/api/ready",
    "/api/v1/ready",
    "/api/live",
    "/api/auth/login",
    "/api/v1/auth/me",
    "/api/v1/auth/login",
    "/api/v1/auth/logout",
    "/api/v1/auth/oidc/config",
    "/api/v1/auth/oidc/login",
    "/api/v1/auth/oidc/callback",
    "/api/v1/auth/native-handoff",
    "/api/v1/auth/native-claim",
    "/api/v1/auth/tv-qr/create",
    "/api/v1/auth/tv-qr/poll",
    "/api/v1/auth/tv/pair/start",
    "/api/v1/auth/tv/pair/poll",
    "/api/v1/cast/stream",
    "/api/v1/sessions/join",
    "/api/v1/sessions/live",
    "/api/mcp/capabilities",
    "/openapi.json",
    "/docs",
    "/redoc",
)


def _load_fuzzer_module() -> Any | None:
    for candidate in FUZZ_SCRIPT_CANDIDATES:
        if candidate.is_file():
            spec = importlib.util.spec_from_file_location("test_fastapi_contract_fuzz", candidate)
            if spec and spec.loader:
                mod = importlib.util.module_from_spec(spec)
                spec.loader.exec_module(mod)
                return mod
    return None


def _load_media_hub_app() -> Any:
    pytest.importorskip("fastapi")
    pytest.importorskip("httpx")
    pytest.importorskip("Crypto")
    root_str = str(REPO_ROOT)
    if root_str not in sys.path:
        sys.path.insert(0, root_str)
    from server.media_hub.main import app

    return app


def test_public_allowlist_covers_health_and_auth_only() -> None:
    assert "/api/health" in PUBLIC_API_ALLOWLIST
    assert "/api/v1/auth/login" in PUBLIC_API_ALLOWLIST
    assert "/api/v1/library" not in PUBLIC_API_ALLOWLIST
    assert "/api/v1/stats" not in PUBLIC_API_ALLOWLIST


def test_fastapi_contract_auth_and_no_500() -> None:
    fuzzer = _load_fuzzer_module()
    if fuzzer is None:
        pytest.skip("repo-template scripts/test_fastapi_contract_fuzz.py not present")
    app = _load_media_hub_app()
    result = fuzzer.run_contract_fuzz(
        app,
        public_allowlist=PUBLIC_API_ALLOWLIST,
        check_auth=True,
        check_fuzz=True,
    )
    assert result["routes_total"] > 0
    assert not result["auth_failures"], f"Unprotected /api/* routes: {result['auth_failures']}"
    assert not result["fuzz_failures"], f"Unhandled 500/fatal errors: {result['fuzz_failures']}"
