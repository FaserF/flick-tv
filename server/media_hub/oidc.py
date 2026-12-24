"""OIDC PKCE + RS256 JWKS authentication helper for Smart Home Launcher Hub.

Delegates discovery, PKCE S256, RS256 JWKS verification, and email/group
allowlists to the centralized ``ha_addon_base.addon_auth`` module.
"""

from __future__ import annotations

import logging
import os
from pathlib import Path
from typing import Any

import aiohttp

from .ha_addon_base.addon_auth import (
    AddonAuthConfig,
    AddonAuthManager,
    SupervisorOidcAutoConfigurator,
    _parse_str_tuple,
    load_addon_options,
)

_LOGGER = logging.getLogger("media_hub.oidc")
_MANAGER = AddonAuthManager(AddonAuthConfig())


def _resolve_opt(options: dict[str, Any], cached: dict[str, Any], key: str, default: Any = "") -> Any:
    val = options.get(key)
    if val not in (None, ""):
        return val
    env_val = os.environ.get(key.upper())
    if env_val is not None and env_val != "":
        if isinstance(default, bool):
            return env_val.strip().lower() in ("1", "true", "yes", "on")
        return env_val.strip()
    cached_val = cached.get(key)
    if cached_val not in (None, ""):
        if isinstance(default, bool):
            return str(cached_val).strip().lower() in ("1", "true", "yes", "on")
        return cached_val
    return default


def _build_config(options: dict[str, Any]) -> AddonAuthConfig:
    data_dir = Path(os.environ.get("DATA_DIR", "/data"))
    cached = load_addon_options(str(data_dir / "oidc_client.json"))
    issuer = str(_resolve_opt(options, cached, "oidc_issuer_url", "")).strip().rstrip("/")
    if not issuer:
        ha_url = str(options.get("ha_url") or os.environ.get("HA_URL") or "").strip().rstrip("/")
        if ha_url and _resolve_opt(options, cached, "oidc_client_id", ""):
            issuer = f"{ha_url}/oidc"
    return AddonAuthConfig(
        oidc_enabled=bool(_resolve_opt(options, cached, "oidc_enabled", False)),
        oidc_force_sso=bool(_resolve_opt(options, cached, "oidc_force_sso", False)),
        oidc_seamless_sso=bool(_resolve_opt(options, cached, "oidc_seamless_sso", True)),
        oidc_provider_name=str(_resolve_opt(options, cached, "oidc_provider_name", "Home Assistant SSO")),
        oidc_issuer_url=issuer,
        oidc_client_id=str(_resolve_opt(options, cached, "oidc_client_id", "")).strip(),
        oidc_client_secret=str(_resolve_opt(options, cached, "oidc_client_secret", "")).strip(),
        oidc_redirect_uri=str(_resolve_opt(options, cached, "oidc_redirect_uri", "")).strip(),
        oidc_scopes=(
            str(_resolve_opt(options, cached, "oidc_scopes", "openid profile email groups")).strip()
            or "openid profile email groups"
        ),
        oidc_allowed_emails=tuple(
            e.lower() for e in _parse_str_tuple(_resolve_opt(options, cached, "oidc_allowed_emails", ()))
        ),
        oidc_allowed_groups=tuple(
            g.lower() for g in _parse_str_tuple(_resolve_opt(options, cached, "oidc_allowed_groups", ()))
        ),
    )


async def auto_configure_ha_oidc(
    options: dict[str, Any],
    *,
    data_dir: Path,
    redirect_uris: list[str],
    client_name: str = "SmartHome Launcher Hub",
) -> dict[str, str] | None:
    """Register or load cached HA OIDC Server client via Supervisor/Core API."""
    cfg = _build_config(options)
    if cfg.oidc_enabled and cfg.oidc_issuer_url and cfg.oidc_client_id:
        return None
    configurator = SupervisorOidcAutoConfigurator()
    cache_file = str(data_dir / "oidc_client.json")
    try:
        async with aiohttp.ClientSession() as session:
            creds = await configurator.ensure_oidc_client(
                session,
                client_name=client_name,
                redirect_uris=redirect_uris,
                cache_file=cache_file,
            )
    except (aiohttp.ClientError, TimeoutError, OSError) as exc:
        _LOGGER.debug("HA OIDC auto-configuration skipped: %s", exc)
        return None
    if creds:
        options.update(
            {
                "oidc_enabled": True,
                "oidc_issuer_url": creds.get("oidc_issuer_url", ""),
                "oidc_client_id": creds.get("oidc_client_id", ""),
                "oidc_client_secret": creds.get("oidc_client_secret", ""),
                "oidc_redirect_uri": creds.get("oidc_redirect_uri", ""),
            }
        )
    return creds


def oidc_config_summary(options: dict[str, Any]) -> dict[str, Any]:
    cfg = _build_config(options)
    enabled = bool(cfg.oidc_enabled and cfg.oidc_issuer_url and cfg.oidc_client_id)
    return {
        "enabled": enabled,
        "auth_method": "ha_oidc",
        "force_sso": bool(enabled and cfg.oidc_force_sso),
        "seamless_sso": bool(enabled and cfg.oidc_seamless_sso),
        "provider_name": cfg.oidc_provider_name,
        "issuer_url": cfg.oidc_issuer_url if enabled else "",
        "scopes": cfg.oidc_scopes,
        "authorize_endpoint": "/api/v1/auth/oidc/login",
        "callback_endpoint": "/api/v1/auth/oidc/callback",
        "native_handoff_endpoint": "/api/v1/auth/native-handoff",
        "native_claim_endpoint": "/api/v1/auth/native-claim",
        "accounts_sync_endpoint": "/api/v1/accounts/sync",
    }


def verify_rs256_id_token(token: str, jwks: dict[str, Any], *, issuer: str, audience: str) -> dict[str, Any] | None:
    mgr = AddonAuthManager(AddonAuthConfig(oidc_issuer_url=issuer.rstrip("/"), oidc_client_id=audience))
    return mgr.verify_rs256_id_token(token, jwks)


async def build_authorize_url(options: dict[str, Any], default_redirect: str, *, redirect_after: str = "/") -> str:
    cfg = _build_config(options)
    _MANAGER.config = cfg
    redir = cfg.oidc_redirect_uri or default_redirect
    state_tok, nonce = _MANAGER.create_oidc_state(redirect_after=redirect_after, redirect_uri=redir)
    async with aiohttp.ClientSession() as session:
        disco = await _MANAGER.discover_oidc(session)
    return _MANAGER.build_authorize_url(disco["authorization_endpoint"], state_tok, nonce)


async def exchange_callback_code(options: dict[str, Any], code: str, state_tok: str) -> dict[str, Any] | None:
    claims, _ = await exchange_callback_code_with_redirect(options, code, state_tok)
    return claims


async def exchange_callback_code_with_redirect(
    options: dict[str, Any], code: str, state_tok: str
) -> tuple[dict[str, Any] | None, str]:
    _MANAGER.config = _build_config(options)
    async with aiohttp.ClientSession() as session:
        return await _MANAGER.exchange_code_with_redirect(session, code, state_tok)
