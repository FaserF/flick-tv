# SPDX-License-Identifier: GPL-3.0-only
"""Encrypted tracker & OpenSubtitles credential vault endpoints (/api/v1/cinema/trackers-vault)."""

from __future__ import annotations

import base64
import hashlib
import json
import os
import time
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Request

from .auth import AuthPrincipal
from .vault import _xor_stream, mask_secret

TRACKER_PROVIDERS = frozenset({
    "trakt",
    "anilist",
    "myanimelist",
    "simkl",
    "mdblist",
    "seerr",
    "opensubtitles",
})


class CinemaTrackersVault:
    """File-backed encrypted store for Cinema external tracker & OpenSubtitles API credentials."""

    def __init__(self, vault_file: Path, secret: bytes) -> None:
        self.vault_file = vault_file
        self._key = hashlib.sha256(secret + b":cinema-trackers-vault-v1").digest()

    def _load(self) -> dict[str, dict[str, Any]]:
        if not self.vault_file.is_file():
            return {}
        try:
            enc = base64.b64decode(self.vault_file.read_bytes())
            raw = _xor_stream(enc, self._key).decode("utf-8")
            data = json.loads(raw)
            return data if isinstance(data, dict) else {}
        except (OSError, ValueError):
            return {}

    def _save(self, data: dict[str, dict[str, Any]]) -> None:
        self.vault_file.parent.mkdir(parents=True, exist_ok=True)
        raw = json.dumps(data, separators=(",", ":"), sort_keys=True).encode("utf-8")
        enc = base64.b64encode(_xor_stream(raw, self._key))
        self.vault_file.write_bytes(enc)
        try:
            os.chmod(self.vault_file, 0o600)
        except OSError:
            return

    def upsert(self, provider: str, fields: dict[str, str], *, enabled: bool = True) -> dict[str, Any]:
        prov = provider.strip().lower()
        if prov not in TRACKER_PROVIDERS:
            raise ValueError(f"Unsupported tracker provider: {prov}")
        clean_fields = {k.strip(): str(v).strip() for k, v in fields.items() if k.strip() and str(v).strip()}
        data = self._load()
        data[prov] = {
            "provider": prov,
            "enabled": bool(enabled),
            "fields": clean_fields,
            "updated_at": int(time.time()),
        }
        self._save(data)
        return self._masked_entry(prov, data[prov])

    def delete(self, provider: str) -> bool:
        prov = provider.strip().lower()
        data = self._load()
        if prov not in data:
            return False
        data.pop(prov, None)
        self._save(data)
        return True

    def list_masked(self) -> list[dict[str, Any]]:
        data = self._load()
        return [self._masked_entry(prov, data.get(prov) or {}) for prov in sorted(TRACKER_PROVIDERS)]

    def get_raw(self, provider: str) -> dict[str, str]:
        prov = provider.strip().lower()
        entry = self._load().get(prov) or {}
        fields = entry.get("fields")
        return dict(fields) if isinstance(fields, dict) else {}

    @staticmethod
    def _masked_entry(provider: str, entry: dict[str, Any]) -> dict[str, Any]:
        fields = entry.get("fields") if isinstance(entry.get("fields"), dict) else {}
        return {
            "provider": provider,
            "configured": bool(fields),
            "enabled": bool(entry.get("enabled", False)) if fields else False,
            "fields_masked": {k: mask_secret(str(v)) for k, v in fields.items()},
            "updated_at": entry.get("updated_at"),
        }


def _get_vault(state: Any) -> CinemaTrackersVault:
    existing = getattr(state, "_cinema_trackers_vault", None)
    if not isinstance(existing, CinemaTrackersVault):
        data_dir = Path(state.vault.vault_file.parent)
        existing = CinemaTrackersVault(data_dir / "cinema_trackers_vault.enc", state.auth._secret)
        state._cinema_trackers_vault = existing
    return existing


def build_cinema_vault_router(state: Any, get_user: Any) -> APIRouter:
    router = APIRouter(prefix="/api/v1/cinema/trackers-vault", tags=["cinema-vault"])

    @router.get("")
    async def list_tracker_credentials(_user: AuthPrincipal = Depends(get_user)) -> dict[str, Any]:
        return {"providers": _get_vault(state).list_masked()}

    @router.put("/{provider}")
    async def upsert_tracker_credentials(
        provider: str,
        request: Request,
        _user: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        body = await request.json()
        if not isinstance(body, dict):
            raise HTTPException(status_code=400, detail="JSON object required")
        raw_fields = body.get("fields") if isinstance(body.get("fields"), dict) else {
            k: v for k, v in body.items() if k not in {"enabled", "provider"}
        }
        enabled = bool(body.get("enabled", True))
        try:
            item = _get_vault(state).upsert(provider, {str(k): str(v) for k, v in raw_fields.items()}, enabled=enabled)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        return {"ok": True, "entry": item}

    @router.delete("/{provider}")
    async def delete_tracker_credentials(
        provider: str,
        _user: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        removed = _get_vault(state).delete(provider)
        return {"ok": True, "removed": removed}

    return router
