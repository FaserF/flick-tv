# SPDX-License-Identifier: GPL-3.0-only
"""YouTube OAuth vault sync, per-user video library, and VideoSettingsConfig persistence routes."""

from __future__ import annotations

import json
import logging
import os
import time
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Request

from .auth import AuthPrincipal
from .vault import mask_secret

_LOGGER = logging.getLogger("media_hub.routes_video_sync")
_STATE_FILENAME = "video_hub_state.json"
_LIBRARY_KEYS = ("subscriptions", "watch_later", "history", "bookmarks", "playlists")


def _video_state_path() -> Path:
    return Path(os.getenv("DATA_DIR", "/data")) / _STATE_FILENAME


def _load_state_file(path: Path | None = None) -> dict[str, Any]:
    target = path or _video_state_path()
    if not target.is_file():
        return {"library": {}, "settings": {}}
    try:
        data = json.loads(target.read_text(encoding="utf-8"))
        if not isinstance(data, dict):
            return {"library": {}, "settings": {}}
        if not isinstance(data.get("library"), dict):
            data["library"] = {}
        if not isinstance(data.get("settings"), dict):
            data["settings"] = {}
        return data
    except (OSError, ValueError) as exc:
        _LOGGER.warning("Could not read video hub state at %s: %s", target, exc)
        return {"library": {}, "settings": {}}


def _save_state_file(data: dict[str, Any], path: Path | None = None) -> None:
    target = path or _video_state_path()
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = target.with_suffix(".json.tmp")
    tmp_path.write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding="utf-8")
    tmp_path.replace(target)


def _owner_key(principal: AuthPrincipal, *, shared: bool = False) -> str:
    if shared:
        return "shared"
    uid = str(getattr(principal, "user_id", "") or "").strip()
    return uid or "default"


def _default_library() -> dict[str, Any]:
    return {
        "subscriptions": [],
        "watch_later": [],
        "history": [],
        "bookmarks": [],
        "playlists": [],
        "updated_at": None,
    }


def _vault_updated_at(vault: Any, provider: str) -> int | None:
    list_masked = getattr(vault, "list_masked", None)
    if not callable(list_masked):
        return None
    try:
        for item in list_masked():
            if isinstance(item, dict) and item.get("provider") == provider:
                raw_ts = item.get("updated_at")
                return int(raw_ts) if isinstance(raw_ts, (int, float)) else None
    except Exception as exc:  # noqa: BLE001
        _LOGGER.debug("Could not read vault metadata for %s: %s", provider, exc)
    return None


def read_youtube_oauth_session(state: Any, *, include_secrets: bool = False) -> dict[str, Any]:
    """Read YouTube OAuth state from `state.vault`, redacting secrets unless explicitly allowed."""
    vault = getattr(state, "vault", None)
    raw: Any = ""
    if vault is not None:
        getter = getattr(vault, "get_secret", None)
        if callable(getter):
            try:
                raw = getter("youtube_oauth")
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Failed reading youtube_oauth from vault: %s", exc)
                raw = ""
        elif isinstance(vault, dict):
            raw = vault.get("youtube_oauth", "")

    parsed: dict[str, Any] = {}
    raw_str = ""
    if isinstance(raw, dict):
        parsed = dict(raw)
        raw_str = json.dumps(raw, separators=(",", ":"))
    elif isinstance(raw, str):
        raw_str = raw.strip()
        if raw_str:
            try:
                candidate = json.loads(raw_str)
                if isinstance(candidate, dict):
                    parsed = candidate
            except ValueError:
                parsed = {"access_token": raw_str}

    configured = bool(raw_str or parsed.get("access_token") or parsed.get("refresh_token") or parsed.get("oauth_json"))
    updated_at = parsed.get("updated_at")
    if updated_at is None and vault is not None:
        updated_at = _vault_updated_at(vault, "youtube_oauth")

    payload: dict[str, Any] = {
        "configured": configured,
        "account_name": str(parsed.get("account_name") or ""),
        "account_email": str(parsed.get("account_email") or ""),
        "updated_at": updated_at,
    }
    if include_secrets and configured:
        token_preview_source = str(parsed.get("oauth_json") or parsed.get("access_token") or raw_str)
        payload["oauth_json"] = str(parsed.get("oauth_json") or raw_str)
        payload["access_token"] = str(parsed.get("access_token") or "")
        payload["refresh_token"] = str(parsed.get("refresh_token") or "")
        payload["expires_at"] = parsed.get("expires_at")
        payload["client_id"] = str(parsed.get("client_id") or "")
        payload["preview"] = mask_secret(token_preview_source)
    return payload


async def _emit_video_auth_updated(state: Any, action: str, user_id: str) -> None:
    ws_bus = getattr(state, "ws_bus", None)
    broadcast = getattr(ws_bus, "broadcast", None)
    if not callable(broadcast):
        return
    try:
        await broadcast("video_auth_updated", {"action": action, "user_id": user_id, "ts": int(time.time())})
    except Exception as exc:  # noqa: BLE001
        _LOGGER.debug("Failed broadcasting video_auth_updated: %s", exc)


def build_video_sync_router(state: Any, get_user: Any) -> APIRouter:
    """Create YouTube OAuth sync, library sync, and settings sync routes under `/api/v1/video`."""
    router = APIRouter()
    user_auth = [Depends(get_user)]
    current_user = Depends(get_user)

    @router.get("/auth/sync", dependencies=user_auth)
    async def get_video_auth_sync(
        include_secrets: bool = False,
        principal: AuthPrincipal = current_user,
    ) -> dict[str, Any]:
        share_secrets = bool(include_secrets and principal.is_admin)
        session = read_youtube_oauth_session(state, include_secrets=share_secrets)
        return {"ok": True, **session}

    @router.post("/auth/sync", dependencies=user_auth)
    async def set_video_auth_sync(
        request: Request,
        principal: AuthPrincipal = current_user,
    ) -> dict[str, Any]:
        vault = getattr(state, "vault", None)
        if vault is None or not callable(getattr(vault, "set_secret", None)):
            raise HTTPException(status_code=503, detail="Provider vault is unavailable.")
        try:
            body = await request.json()
            if not isinstance(body, dict):
                raise TypeError("JSON object required")
        except (ValueError, TypeError) as exc:
            raise HTTPException(status_code=400, detail=f"Invalid auth sync payload: {exc}") from exc

        oauth_json = body.get("oauth_json")
        if isinstance(oauth_json, dict):
            oauth_json = json.dumps(oauth_json, separators=(",", ":"))
        record: dict[str, Any] = {
            "oauth_json": str(oauth_json or ""),
            "access_token": str(body.get("access_token") or ""),
            "refresh_token": str(body.get("refresh_token") or ""),
            "expires_at": body.get("expires_at"),
            "client_id": str(body.get("client_id") or ""),
            "account_name": str(body.get("account_name") or ""),
            "account_email": str(body.get("account_email") or ""),
            "updated_at": int(time.time()),
        }
        if not (record["oauth_json"] or record["access_token"] or record["refresh_token"]):
            raise HTTPException(status_code=400, detail="Provide oauth_json, access_token, or refresh_token.")

        expires_at: float | None = None
        if isinstance(record["expires_at"], (int, float)):
            expires_at = float(record["expires_at"])
        note = str(body.get("note") or f"synced by {principal.user_id}")[:120]
        vault.set_secret(
            "youtube_oauth",
            json.dumps(record, separators=(",", ":")),
            expires_at=expires_at,
            note=note,
        )
        await _emit_video_auth_updated(state, "updated", principal.user_id)
        return {"ok": True, **read_youtube_oauth_session(state, include_secrets=False)}

    @router.delete("/auth/sync", dependencies=user_auth)
    async def delete_video_auth_sync(principal: AuthPrincipal = current_user) -> dict[str, Any]:
        vault = getattr(state, "vault", None)
        if vault is None or not callable(getattr(vault, "delete_secret", None)):
            raise HTTPException(status_code=503, detail="Provider vault is unavailable.")
        deleted = bool(vault.delete_secret("youtube_oauth"))
        await _emit_video_auth_updated(state, "deleted", principal.user_id)
        return {"ok": True, "deleted": deleted, "configured": False}

    @router.get("/library", dependencies=user_auth)
    async def get_video_library(
        shared: bool = False,
        principal: AuthPrincipal = current_user,
    ) -> dict[str, Any]:
        key = _owner_key(principal, shared=shared)
        store = _load_state_file()
        entry = store["library"].get(key)
        lib = _default_library()
        if isinstance(entry, dict):
            for field in _LIBRARY_KEYS:
                if isinstance(entry.get(field), list):
                    lib[field] = entry[field]
            lib["updated_at"] = entry.get("updated_at")
        return {"ok": True, "scope": key, **lib}

    @router.put("/library", dependencies=user_auth)
    async def put_video_library(
        request: Request,
        shared: bool = False,
        principal: AuthPrincipal = current_user,
    ) -> dict[str, Any]:
        try:
            body = await request.json()
            if not isinstance(body, dict):
                raise TypeError("JSON object required")
        except (ValueError, TypeError) as exc:
            raise HTTPException(status_code=400, detail=f"Invalid library payload: {exc}") from exc

        key = _owner_key(principal, shared=shared)
        store = _load_state_file()
        current = store["library"].get(key)
        lib = _default_library()
        if isinstance(current, dict):
            for field in _LIBRARY_KEYS:
                if isinstance(current.get(field), list):
                    lib[field] = current[field]
        for field in _LIBRARY_KEYS:
            if field in body:
                if not isinstance(body[field], list):
                    raise HTTPException(status_code=400, detail=f"{field} must be a list")
                lib[field] = body[field]
        lib["updated_at"] = int(time.time())
        store["library"][key] = lib
        _save_state_file(store)
        return {"ok": True, "scope": key, **lib}

    @router.get("/settings", dependencies=user_auth)
    async def get_video_settings(
        shared: bool = False,
        principal: AuthPrincipal = current_user,
    ) -> dict[str, Any]:
        key = _owner_key(principal, shared=shared)
        store = _load_state_file()
        settings = store["settings"].get(key)
        return {"ok": True, "scope": key, "settings": settings if isinstance(settings, dict) else {}}

    @router.put("/settings", dependencies=user_auth)
    async def put_video_settings(
        request: Request,
        shared: bool = False,
        principal: AuthPrincipal = current_user,
    ) -> dict[str, Any]:
        try:
            body = await request.json()
            if not isinstance(body, dict):
                raise TypeError("JSON object required")
        except (ValueError, TypeError) as exc:
            raise HTTPException(status_code=400, detail=f"Invalid settings payload: {exc}") from exc

        raw_settings = body.get("settings") if isinstance(body.get("settings"), dict) else body
        key = _owner_key(principal, shared=shared)
        store = _load_state_file()
        existing = store["settings"].get(key)
        merged = dict(existing) if isinstance(existing, dict) else {}
        merged.update(raw_settings)
        merged["updated_at"] = int(time.time())
        store["settings"][key] = merged
        _save_state_file(store)
        return {"ok": True, "scope": key, "settings": merged}

    return router
