# SPDX-License-Identifier: GPL-3.0-only
"""Central Account Sync REST routes behind unified HA OIDC SSO."""

from __future__ import annotations

import logging
import os
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field

from .account_sync import AccountSyncStore, normalize_sync_provider
from .auth import AuthPrincipal

_LOGGER = logging.getLogger("media_hub.routes_accounts")


class AccountEntryPayload(BaseModel):
    enabled: bool = True
    deleted: bool = False
    server_url: str = ""
    account_id: str = ""
    username: str = ""
    display_name: str = ""
    metadata: dict[str, Any] = Field(default_factory=dict)
    devices: list[dict[str, Any]] = Field(default_factory=list)
    credentials: dict[str, Any] | None = None
    updated_at: float | None = None
    force: bool = False


class AccountSyncBatchRequest(BaseModel):
    device_id: str = Field(default="", max_length=64)
    accounts: dict[str, AccountEntryPayload] = Field(default_factory=dict)


def _get_store(state: Any) -> AccountSyncStore:
    store = getattr(state, "account_sync", None)
    if isinstance(store, AccountSyncStore):
        return store
    data_dir = Path(os.getenv("DATA_DIR", "/data"))
    secret = getattr(getattr(state, "auth", None), "_secret", b"dev-account-sync-secret")
    store = AccountSyncStore(data_dir / "account_sync.enc", secret)
    state.account_sync = store
    return store


def _require_non_guest(principal: AuthPrincipal) -> AuthPrincipal:
    if principal.role == "guest":
        raise HTTPException(
            status_code=403,
            detail="Central account sync requires an authenticated HA OIDC or owner session",
        )
    return principal


def build_accounts_router(state: Any, get_user: Any) -> APIRouter:
    """Create `/api/v1/accounts/sync` routes for cross-device launcher account sync."""
    router = APIRouter()
    user_dep = Depends(get_user)

    @router.get("/api/v1/accounts/sync")
    async def pull_synced_accounts(
        since_rev: int = Query(default=0, ge=0),
        include_secrets: bool = Query(default=False),
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        _require_non_guest(principal)
        store = _get_store(state)
        return store.get_snapshot(
            principal.user_id,
            since_rev=since_rev,
            include_secrets=include_secrets,
        )

    @router.put("/api/v1/accounts/sync")
    @router.post("/api/v1/accounts/sync")
    async def push_synced_accounts(
        req: AccountSyncBatchRequest,
        include_secrets: bool = Query(default=False),
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        _require_non_guest(principal)
        store = _get_store(state)
        updates = {prov: entry.model_dump(exclude_none=True) for prov, entry in req.accounts.items()}
        try:
            snapshot = store.upsert_accounts(
                principal.user_id,
                updates,
                device_id=req.device_id,
                include_secrets=include_secrets,
            )
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        if hasattr(state, "ws_bus") and state.ws_bus is not None:
            try:
                await state.ws_bus.broadcast(
                    "accounts_synced",
                    {"user_id": principal.user_id, "revision": snapshot["revision"]},
                )
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("ws_bus accounts_synced broadcast failed: %s", exc)
        return snapshot

    @router.get("/api/v1/accounts/sync/{provider}")
    async def get_synced_account(
        provider: str,
        include_secrets: bool = Query(default=False),
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        _require_non_guest(principal)
        try:
            norm = normalize_sync_provider(provider)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        entry = _get_store(state).get_account(principal.user_id, norm, include_secrets=include_secrets)
        if entry is None:
            raise HTTPException(status_code=404, detail=f"No synced account for provider '{norm}'")
        return entry

    @router.put("/api/v1/accounts/sync/{provider}")
    async def upsert_synced_account(
        provider: str,
        req: AccountEntryPayload,
        device_id: str = Query(default="", max_length=64),
        include_secrets: bool = Query(default=False),
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        _require_non_guest(principal)
        try:
            norm = normalize_sync_provider(provider)
            snapshot = _get_store(state).upsert_accounts(
                principal.user_id,
                {norm: req.model_dump(exclude_none=True)},
                device_id=device_id,
                include_secrets=include_secrets,
            )
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        return {
            "ok": True,
            "revision": snapshot["revision"],
            "account": snapshot["accounts"].get(norm),
        }

    @router.delete("/api/v1/accounts/sync/{provider}")
    async def delete_synced_account(
        provider: str,
        device_id: str = Query(default="", max_length=64),
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        _require_non_guest(principal)
        try:
            norm = normalize_sync_provider(provider)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        return _get_store(state).delete_account(principal.user_id, norm, device_id=device_id)

    return router
