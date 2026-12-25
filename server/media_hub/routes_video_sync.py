# SPDX-License-Identifier: GPL-3.0-only
"""YouTube OAuth vault sync, per-user video library, and VideoSettingsConfig persistence routes."""

from __future__ import annotations

import json
import logging
import os
import secrets
import time
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Request

from .auth import AuthPrincipal
from .vault import mask_secret

_LOGGER = logging.getLogger("media_hub.routes_video_sync")
_STATE_FILENAME = "video_hub_state.json"
_LIBRARY_KEYS = ("subscriptions", "watch_later", "history", "bookmarks", "playlists", "queue")
_DEVICE_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"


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
        data.setdefault("library", {})
        data.setdefault("settings", {})
        if not isinstance(data["library"], dict):
            data["library"] = {}
        if not isinstance(data["settings"], dict):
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
    return "shared" if shared else (str(getattr(principal, "user_id", "") or "").strip() or "default")


def _default_library() -> dict[str, Any]:
    return {**{k: [] for k in _LIBRARY_KEYS}, "updated_at": None}


def read_user_subscription_channel_ids(principal: AuthPrincipal | None = None) -> list[str]:
    """Read subscribed YouTube channel IDs from persisted video library state."""
    store = _load_state_file()
    keys = ([_owner_key(principal, shared=False)] if principal is not None else []) + ["shared"]
    channel_ids: list[str] = []
    for key in keys:
        entry = store.get("library", {}).get(key)
        subs = entry.get("subscriptions") if isinstance(entry, dict) else None
        if not isinstance(subs, list):
            continue
        for item in subs:
            cid = item.strip() if isinstance(item, str) else (
                str(item.get("channel_id") or item.get("channelId") or item.get("id") or "").strip()
                if isinstance(item, dict) else ""
            )
            if cid and cid not in channel_ids:
                channel_ids.append(cid)
    return channel_ids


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


def _pending_device_flow(state: Any) -> dict[str, Any] | None:
    flow = getattr(state, "_yt_device_flow", None)
    if not isinstance(flow, dict):
        return None
    if float(flow.get("expires_at") or 0) <= time.time():
        state._yt_device_flow = None
        return None
    return flow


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
        elif isinstance(vault, dict):
            raw = vault.get("youtube_oauth", "")

    parsed: dict[str, Any] = {}
    raw_str = ""
    if isinstance(raw, dict):
        parsed, raw_str = dict(raw), json.dumps(raw, separators=(",", ":"))
    elif isinstance(raw, str):
        raw_str = raw.strip()
        if raw_str:
            try:
                cand = json.loads(raw_str)
                parsed = cand if isinstance(cand, dict) else {"access_token": raw_str}
            except ValueError:
                parsed = {"access_token": raw_str}

    configured = bool(raw_str or parsed.get("access_token") or parsed.get("refresh_token") or parsed.get("oauth_json") or parsed.get("cookie"))
    updated_at = parsed.get("updated_at") or (_vault_updated_at(vault, "youtube_oauth") if vault is not None else None)
    email = str(parsed.get("account_email") or parsed.get("email") or "")
    payload: dict[str, Any] = {
        "configured": configured, "authenticated": configured, "signed_in": configured, "provider": "youtube",
        "account_name": str(parsed.get("account_name") or ""), "account_email": email, "email": email,
        "avatar_url": str(parsed.get("avatar_url") or ""),
        "synced_across_devices": bool(parsed.get("sync_across_devices", configured)),
        "updated_at": updated_at, "last_synced_at": str(updated_at or ""),
    }
    flow = _pending_device_flow(state)
    if flow and not configured:
        payload["user_code"] = str(flow.get("user_code") or "")
        payload["device_code"] = str(flow.get("device_code") or "")
        payload["verification_url"] = str(flow.get("verification_url") or "https://www.google.com/device")
        payload["expires_in"] = max(0, int(float(flow["expires_at"]) - time.time()))
    if include_secrets and configured:
        src = str(parsed.get("oauth_json") or parsed.get("access_token") or raw_str)
        payload.update({
            "oauth_json": str(parsed.get("oauth_json") or raw_str),
            "access_token": str(parsed.get("access_token") or ""),
            "refresh_token": str(parsed.get("refresh_token") or ""),
            "expires_at": parsed.get("expires_at"),
            "client_id": str(parsed.get("client_id") or ""),
            "preview": mask_secret(src),
        })
    return payload


async def _emit_video_auth_updated(state: Any, action: str, user_id: str) -> None:
    broadcast = getattr(getattr(state, "ws_bus", None), "broadcast", None)
    if callable(broadcast):
        try:
            await broadcast("video_auth_updated", {"action": action, "user_id": user_id, "ts": int(time.time())})
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Failed broadcasting video_auth_updated: %s", exc)


def _item_match_key(item: Any) -> str:
    if isinstance(item, str):
        return item.strip()
    if isinstance(item, dict):
        for field in ("id", "video_id", "videoId", "channel_id", "channelId"):
            val = str(item.get(field) or "").strip()
            if val:
                return val
    return ""


async def _read_json_obj(request: Request, label: str) -> dict[str, Any]:
    try:
        raw = await request.json()
        if not isinstance(raw, dict):
            raise TypeError("JSON object required")
        return raw
    except (ValueError, TypeError) as exc:
        raise HTTPException(status_code=400, detail=f"Invalid {label} payload: {exc}") from exc


def build_video_sync_router(state: Any, get_user: Any) -> APIRouter:
    """Create YouTube OAuth sync, library sync, and settings sync routes under `/api/v1/video`."""
    router = APIRouter()
    user_auth = [Depends(get_user)]
    current_user = Depends(get_user)

    @router.get("/auth/status", dependencies=user_auth)
    async def get_video_auth_status() -> dict[str, Any]:
        return {"ok": True, **read_youtube_oauth_session(state, include_secrets=False)}

    @router.get("/auth/sync", dependencies=user_auth)
    async def get_video_auth_sync(include_secrets: bool = False, principal: AuthPrincipal = current_user) -> dict[str, Any]:
        return {"ok": True, **read_youtube_oauth_session(state, include_secrets=bool(include_secrets and principal.is_admin))}

    @router.post("/auth/sync", dependencies=user_auth)
    async def set_video_auth_sync(request: Request, principal: AuthPrincipal = current_user) -> dict[str, Any]:
        vault = getattr(state, "vault", None)
        if vault is None or not callable(getattr(vault, "set_secret", None)):
            raise HTTPException(status_code=503, detail="Provider vault is unavailable.")
        body = await _read_json_obj(request, "auth sync")
        action = str(body.get("action") or "").strip().lower()

        if action == "sign_out":
            deleter = getattr(vault, "delete_secret", None)
            deleted = bool(deleter("youtube_oauth")) if callable(deleter) else False
            state._yt_device_flow = None
            await _emit_video_auth_updated(state, "deleted", principal.user_id)
            return {"ok": True, "action": "sign_out", "deleted": deleted, "message": "Signed out from YouTube sync.", **read_youtube_oauth_session(state, include_secrets=False)}

        if action == "start":
            code = f"{''.join(secrets.choice(_DEVICE_CODE_ALPHABET) for _ in range(4))}-{''.join(secrets.choice(_DEVICE_CODE_ALPHABET) for _ in range(4))}"
            state._yt_device_flow = {
                "user_code": code, "device_code": secrets.token_urlsafe(24),
                "verification_url": "https://www.google.com/device", "expires_at": time.time() + 1800,
                "sync_across_devices": bool(body.get("sync_across_devices", True)),
            }
            await _emit_video_auth_updated(state, "started", principal.user_id)
            return {"ok": True, "action": "start", "message": f"Enter code {code} at https://www.google.com/device", **read_youtube_oauth_session(state, include_secrets=False)}

        oauth_json = body.get("oauth_json") or body.get("token_json")
        if isinstance(oauth_json, dict):
            oauth_json = json.dumps(oauth_json, separators=(",", ":"))
        record: dict[str, Any] = {
            "oauth_json": str(oauth_json or ""), "access_token": str(body.get("access_token") or ""),
            "refresh_token": str(body.get("refresh_token") or ""), "cookie": str(body.get("cookie") or ""),
            "device_code": str(body.get("device_code") or ""), "expires_at": body.get("expires_at"),
            "client_id": str(body.get("client_id") or ""), "account_name": str(body.get("account_name") or ""),
            "account_email": str(body.get("account_email") or body.get("email") or ""),
            "avatar_url": str(body.get("avatar_url") or ""),
            "sync_across_devices": bool(body.get("sync_across_devices", True)), "updated_at": int(time.time()),
        }
        has_creds = bool(record["oauth_json"] or record["access_token"] or record["refresh_token"] or record["cookie"])

        if action == "poll" and not has_creds:
            session = read_youtube_oauth_session(state, include_secrets=False)
            return {"ok": True, "action": "poll", "message": "YouTube session active." if session["configured"] else "Waiting for device authorization.", **session}
        if action == "sync" and not has_creds:
            await _emit_video_auth_updated(state, "synced", principal.user_id)
            return {"ok": True, "action": "sync", "message": "YouTube auth state synced.", **read_youtube_oauth_session(state, include_secrets=False)}
        if not has_creds:
            if action and action not in ("start", "poll", "sync", "sign_out"):
                raise HTTPException(status_code=400, detail=f"Unsupported auth action: {action}")
            raise HTTPException(status_code=400, detail="Provide oauth_json, token_json, access_token, refresh_token, or cookie.")

        expires_at = float(record["expires_at"]) if isinstance(record["expires_at"], (int, float)) else None
        vault.set_secret("youtube_oauth", json.dumps(record, separators=(",", ":")), expires_at=expires_at, note=str(body.get("note") or f"synced by {principal.user_id}")[:120])
        state._yt_device_flow = None
        await _emit_video_auth_updated(state, "updated", principal.user_id)
        return {"ok": True, "action": action or "save", "message": "YouTube credentials saved.", **read_youtube_oauth_session(state, include_secrets=False)}

    @router.delete("/auth/sync", dependencies=user_auth)
    async def delete_video_auth_sync(principal: AuthPrincipal = current_user) -> dict[str, Any]:
        vault = getattr(state, "vault", None)
        if vault is None or not callable(getattr(vault, "delete_secret", None)):
            raise HTTPException(status_code=503, detail="Provider vault is unavailable.")
        deleted = bool(vault.delete_secret("youtube_oauth"))
        state._yt_device_flow = None
        await _emit_video_auth_updated(state, "deleted", principal.user_id)
        return {"ok": True, "deleted": deleted, "configured": False, "authenticated": False, "signed_in": False}

    def _read_lib(key: str) -> tuple[dict[str, Any], dict[str, Any]]:
        store = _load_state_file()
        entry, lib = store["library"].get(key), _default_library()
        if isinstance(entry, dict):
            for field in _LIBRARY_KEYS:
                if isinstance(entry.get(field), list):
                    lib[field] = list(entry[field])
            lib["updated_at"] = entry.get("updated_at")
        return store, lib

    @router.get("/library", dependencies=user_auth)
    async def get_video_library(shared: bool = False, principal: AuthPrincipal = current_user) -> dict[str, Any]:
        key = _owner_key(principal, shared=shared)
        _, lib = _read_lib(key)
        return {"ok": True, "scope": key, "library": lib, **lib}

    @router.put("/library", dependencies=user_auth)
    @router.post("/library", dependencies=user_auth)
    @router.patch("/library", dependencies=user_auth)
    async def mutate_video_library(request: Request, shared: bool = False, principal: AuthPrincipal = current_user) -> dict[str, Any]:
        body = await _read_json_obj(request, "library")
        key = _owner_key(principal, shared=shared)
        store, lib = _read_lib(key)
        list_name = str(body.get("list") or "").strip()
        if list_name and "item" in body:
            if list_name not in _LIBRARY_KEYS:
                raise HTTPException(status_code=400, detail=f"Unknown library list: {list_name}")
            item, match_key = body["item"], _item_match_key(body["item"])
            lib[list_name] = [item, *[x for x in lib[list_name] if not (match_key and _item_match_key(x) == match_key)]]
        else:
            src = body.get("library") if isinstance(body.get("library"), dict) else body
            for field in _LIBRARY_KEYS:
                if field in src:
                    if not isinstance(src[field], list):
                        raise HTTPException(status_code=400, detail=f"{field} must be a list")
                    lib[field] = src[field]
        lib["updated_at"] = int(time.time())
        store["library"][key] = lib
        _save_state_file(store)
        return {"ok": True, "scope": key, "library": lib, **lib}

    @router.delete("/library", dependencies=user_auth)
    async def delete_video_library_item(
        request: Request, shared: bool = False, list_name: str = "", item_id: str = "", principal: AuthPrincipal = current_user,
    ) -> dict[str, Any]:
        body: dict[str, Any] = {}
        raw_bytes = await request.body()
        if raw_bytes:
            try:
                parsed = json.loads(raw_bytes.decode("utf-8"))
                if not isinstance(parsed, dict):
                    raise TypeError("JSON object required")
                body = parsed
            except (ValueError, TypeError) as exc:
                raise HTTPException(status_code=400, detail=f"Invalid library delete payload: {exc}") from exc
        target_list = str(body.get("list") or list_name or "").strip()
        if target_list not in _LIBRARY_KEYS:
            raise HTTPException(status_code=400, detail=f"Unknown library list: {target_list}")
        match_key = _item_match_key(body.get("item")) or str(body.get("id") or item_id or "").strip()
        key = _owner_key(principal, shared=shared)
        store, lib = _read_lib(key)
        lib[target_list] = [x for x in lib[target_list] if not (match_key and _item_match_key(x) == match_key)]
        lib["updated_at"] = int(time.time())
        store["library"][key] = lib
        _save_state_file(store)
        return {"ok": True, "scope": key, "library": lib, **lib}

    @router.get("/settings", dependencies=user_auth)
    async def get_video_settings(shared: bool = False, principal: AuthPrincipal = current_user) -> dict[str, Any]:
        key = _owner_key(principal, shared=shared)
        settings = _load_state_file()["settings"].get(key)
        clean = settings if isinstance(settings, dict) else {}
        return {**clean, "ok": True, "scope": key, "settings": clean}

    @router.put("/settings", dependencies=user_auth)
    @router.post("/settings", dependencies=user_auth)
    @router.patch("/settings", dependencies=user_auth)
    async def put_video_settings(request: Request, shared: bool = False, principal: AuthPrincipal = current_user) -> dict[str, Any]:
        body = await _read_json_obj(request, "settings")
        raw_settings = body.get("settings") if isinstance(body.get("settings"), dict) else body
        key = _owner_key(principal, shared=shared)
        store = _load_state_file()
        existing = store["settings"].get(key)
        merged = dict(existing) if isinstance(existing, dict) else {}
        merged.update(raw_settings)
        merged["updated_at"] = int(time.time())
        store["settings"][key] = merged
        _save_state_file(store)
        return {**merged, "ok": True, "scope": key, "settings": merged}

    return router
