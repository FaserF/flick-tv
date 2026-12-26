# SPDX-License-Identifier: GPL-3.0-only
"""Microsoft Graph credential resolution helpers for Intune, Entra ID, and Exchange."""

from __future__ import annotations

import logging
import os
from collections.abc import Mapping
from typing import Any

from .core_loader import load_packaging_core

_LOGGER = logging.getLogger("hub.switchcraft.graph")


def _lookup_secret(key: str, state: Any, body: Mapping[str, Any]) -> str:
    val = str(body.get(key) or "").strip()
    if val:
        return val
    opts = getattr(state, "options", None) or {}
    vault = getattr(state, "vault", None)
    if vault is not None and hasattr(vault, "get"):
        try:
            vault_val = vault.get(key)
            if vault_val:
                return str(vault_val).strip()
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Vault lookup failed for key '%s': %s", key, exc)
    opt_val = opts.get(key)
    if opt_val:
        return str(opt_val).strip()
    env_map = {
        "access_token": "GRAPH_ACCESS_TOKEN",
        "token": "GRAPH_ACCESS_TOKEN",
        "tenant_id": "INTUNE_TENANT_ID",
        "client_id": "INTUNE_CLIENT_ID",
        "client_secret": "INTUNE_CLIENT_SECRET",
    }
    env_name = env_map.get(key, key.upper())
    return str(os.getenv(env_name, "")).strip()


def resolve_graph_token(
    body: Mapping[str, Any],
    state: Any,
    *,
    client: Any | None = None,
) -> tuple[str | None, str | None]:
    """Return ``(token, error_message)`` from direct token or client-credentials auth."""
    direct = _lookup_secret("token", state, body) or _lookup_secret("access_token", state, body)
    if direct:
        return direct, None
    tenant_id = _lookup_secret("tenant_id", state, body)
    client_id = _lookup_secret("client_id", state, body)
    client_secret = _lookup_secret("client_secret", state, body)
    if not (tenant_id and client_id and client_secret):
        return (
            None,
            "Missing Microsoft Graph credentials (provide token or tenant_id, client_id, client_secret).",
        )
    if not load_packaging_core():
        return None, "faserf-packaging-core is not available."
    from faserf_packaging.clients.graph_intune import GraphIntuneClient

    auth_client = client if client is not None else GraphIntuneClient()
    token = auth_client.authenticate(tenant_id, client_id, client_secret)
    return token, None


def get_intune_client(state: Any = None) -> Any:
    """Return injected test/runtime GraphIntuneClient or a new instance."""
    injected = getattr(state, "switchcraft_intune_client", None)
    if injected is not None:
        return injected
    from faserf_packaging.clients.graph_intune import GraphIntuneClient

    return GraphIntuneClient()


def get_exchange_client(state: Any = None) -> Any:
    """Return injected test/runtime GraphExchangeClient or a new instance."""
    injected = getattr(state, "switchcraft_exchange_client", None)
    if injected is not None:
        return injected
    from faserf_packaging.clients.graph_exchange import GraphExchangeClient

    return GraphExchangeClient()
