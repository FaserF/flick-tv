# SPDX-License-Identifier: GPL-3.0-only
"""Encrypted per-user Central Account Sync store backed by HA OIDC identity."""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import logging
import os
import re
import time
from pathlib import Path
from typing import Any

from .vault import _xor_stream, mask_secret

_LOGGER = logging.getLogger("media_hub.account_sync")

KNOWN_SYNC_PROVIDERS: frozenset[str] = frozenset(
    {
        "home_assistant",
        "jellyfin",
        "seerr",
        "spotify",
        "youtube",
        "youtube_music",
        "devices",
        "lastfm",
        "listenbrainz",
        "subsonic",
        "plex",
        "emby",
        "google_home",
        "mqtt",
    }
)

_CUSTOM_PROVIDER_RE = re.compile(r"^custom:[a-z0-9][a-z0-9._-]{0,47}$")


def normalize_sync_provider(raw: str) -> str:
    """Validate and normalize a central account sync provider key."""
    key = raw.strip().lower()
    if key in KNOWN_SYNC_PROVIDERS or _CUSTOM_PROVIDER_RE.match(key):
        return key
    raise ValueError(f"Unsupported sync account provider: {raw}")


def _mask_credentials(creds: dict[str, Any]) -> dict[str, str]:
    masked: dict[str, str] = {}
    for k, v in creds.items():
        if v is None:
            continue
        masked[str(k)] = mask_secret(str(v))
    return masked


class AccountSyncStore:
    """HMAC-authenticated encrypted multi-user account sync store."""

    def __init__(self, store_file: Path, secret: bytes) -> None:
        self.store_file = store_file
        self._enc_key = hashlib.sha256(secret + b":account-sync-enc-v1").digest()
        self._mac_key = hashlib.sha256(secret + b":account-sync-mac-v1").digest()

    def _load_all(self) -> dict[str, dict[str, Any]]:
        if not self.store_file.is_file():
            return {}
        try:
            envelope = json.loads(self.store_file.read_text(encoding="utf-8"))
            if not isinstance(envelope, dict):
                return {}
            b64_ct = str(envelope.get("ciphertext") or "")
            sig = str(envelope.get("mac") or "")
            expected = hmac.new(self._mac_key, b64_ct.encode("ascii"), hashlib.sha256).hexdigest()
            if not b64_ct or not hmac.compare_digest(sig, expected):
                _LOGGER.warning("AccountSyncStore MAC verification failed for %s", self.store_file.name)
                return {}
            raw = _xor_stream(base64.b64decode(b64_ct), self._enc_key).decode("utf-8")
            data = json.loads(raw)
            return data if isinstance(data, dict) else {}
        except (OSError, ValueError, UnicodeDecodeError) as exc:
            _LOGGER.warning("Failed reading AccountSyncStore %s: %s", self.store_file.name, exc)
            return {}

    def _save_all(self, data: dict[str, dict[str, Any]]) -> None:
        self.store_file.parent.mkdir(parents=True, exist_ok=True)
        raw = json.dumps(data, separators=(",", ":"), sort_keys=True).encode("utf-8")
        b64_ct = base64.b64encode(_xor_stream(raw, self._enc_key)).decode("ascii")
        mac = hmac.new(self._mac_key, b64_ct.encode("ascii"), hashlib.sha256).hexdigest()
        envelope = {"version": 1, "ciphertext": b64_ct, "mac": mac}
        self.store_file.write_text(json.dumps(envelope, separators=(",", ":")), encoding="utf-8")
        try:
            os.chmod(self.store_file, 0o600)
        except OSError as exc:
            _LOGGER.debug("Skipping chmod on %s: %s", self.store_file.name, exc)

    def _serialize_entry(self, entry: dict[str, Any], *, include_secrets: bool) -> dict[str, Any]:
        creds = entry.get("credentials") if isinstance(entry.get("credentials"), dict) else {}
        out: dict[str, Any] = {
            "provider": str(entry.get("provider") or ""),
            "enabled": bool(entry.get("enabled", True)),
            "deleted": bool(entry.get("deleted", False)),
            "server_url": str(entry.get("server_url") or ""),
            "account_id": str(entry.get("account_id") or ""),
            "username": str(entry.get("username") or ""),
            "display_name": str(entry.get("display_name") or ""),
            "metadata": dict(entry.get("metadata") or {}),
            "devices": list(entry.get("devices") or []),
            "has_credentials": bool(creds),
            "credentials_preview": _mask_credentials(creds),
            "revision": int(entry.get("revision") or 0),
            "updated_at": float(entry.get("updated_at") or 0.0),
            "updated_by_device": str(entry.get("updated_by_device") or ""),
        }
        if include_secrets:
            out["credentials"] = dict(creds)
        return out

    def get_snapshot(
        self,
        user_id: str,
        *,
        since_rev: int = 0,
        include_secrets: bool = False,
    ) -> dict[str, Any]:
        """Return synced accounts for a user, optionally filtered by revision."""
        all_data = self._load_all()
        user_bucket = all_data.get(user_id) or {"revision": 0, "accounts": {}}
        rev = int(user_bucket.get("revision") or 0)
        raw_accounts = user_bucket.get("accounts") or {}
        accounts: dict[str, dict[str, Any]] = {}
        for prov, entry in raw_accounts.items():
            if not isinstance(entry, dict):
                continue
            entry_rev = int(entry.get("revision") or 0)
            if since_rev > 0 and entry_rev <= since_rev:
                continue
            accounts[prov] = self._serialize_entry(entry, include_secrets=include_secrets)
        return {
            "user_id": user_id,
            "revision": rev,
            "synced_at": time.time(),
            "supported_providers": sorted(KNOWN_SYNC_PROVIDERS),
            "accounts": accounts,
        }

    def get_account(
        self,
        user_id: str,
        provider: str,
        *,
        include_secrets: bool = False,
    ) -> dict[str, Any] | None:
        prov = normalize_sync_provider(provider)
        user_bucket = self._load_all().get(user_id) or {}
        entry = (user_bucket.get("accounts") or {}).get(prov)
        if not isinstance(entry, dict):
            return None
        return self._serialize_entry(entry, include_secrets=include_secrets)

    def upsert_accounts(
        self,
        user_id: str,
        updates: dict[str, dict[str, Any]],
        *,
        device_id: str = "",
        include_secrets: bool = False,
    ) -> dict[str, Any]:
        """Merge one or more account entries for `user_id` and bump revision."""
        all_data = self._load_all()
        user_bucket = all_data.get(user_id)
        if not isinstance(user_bucket, dict):
            user_bucket = {"revision": 0, "accounts": {}}
        accounts = user_bucket.setdefault("accounts", {})
        rev = int(user_bucket.get("revision") or 0)
        now = time.time()

        for raw_prov, payload in updates.items():
            prov = normalize_sync_provider(raw_prov)
            prev = accounts.get(prov) if isinstance(accounts.get(prov), dict) else {}
            client_ts = float(payload.get("updated_at") or now)
            prev_ts = float(prev.get("updated_at") or 0.0)
            if prev and client_ts < prev_ts and not payload.get("force"):
                continue

            rev += 1
            merged_creds = dict(prev.get("credentials") or {})
            incoming_creds = payload.get("credentials")
            if isinstance(incoming_creds, dict):
                for ck, cv in incoming_creds.items():
                    if cv is None or cv == "":
                        merged_creds.pop(str(ck), None)
                    else:
                        merged_creds[str(ck)] = str(cv)

            accounts[prov] = {
                "provider": prov,
                "enabled": bool(payload.get("enabled", prev.get("enabled", True))),
                "deleted": bool(payload.get("deleted", False)),
                "server_url": str(payload.get("server_url", prev.get("server_url", "")) or "").strip().rstrip("/"),
                "account_id": str(payload.get("account_id", prev.get("account_id", "")) or "").strip(),
                "username": str(payload.get("username", prev.get("username", "")) or "").strip(),
                "display_name": str(payload.get("display_name", prev.get("display_name", "")) or "").strip(),
                "metadata": dict(payload.get("metadata", prev.get("metadata", {})) or {}),
                "devices": list(payload.get("devices", prev.get("devices", [])) or []),
                "credentials": merged_creds,
                "revision": rev,
                "updated_at": max(now, client_ts),
                "updated_by_device": device_id[:64],
            }

        user_bucket["revision"] = rev
        all_data[user_id] = user_bucket
        self._save_all(all_data)
        return self.get_snapshot(user_id, include_secrets=include_secrets)

    def delete_account(self, user_id: str, provider: str, *, device_id: str = "") -> dict[str, Any]:
        """Soft-delete (tombstone) a synced account entry so all devices remove it."""
        prov = normalize_sync_provider(provider)
        all_data = self._load_all()
        user_bucket = all_data.get(user_id)
        if not isinstance(user_bucket, dict):
            user_bucket = {"revision": 0, "accounts": {}}
        accounts = user_bucket.setdefault("accounts", {})
        rev = int(user_bucket.get("revision") or 0) + 1
        accounts[prov] = {
            "provider": prov,
            "enabled": False,
            "deleted": True,
            "server_url": "",
            "account_id": "",
            "username": "",
            "display_name": "",
            "metadata": {},
            "devices": [],
            "credentials": {},
            "revision": rev,
            "updated_at": time.time(),
            "updated_by_device": device_id[:64],
        }
        user_bucket["revision"] = rev
        all_data[user_id] = user_bucket
        self._save_all(all_data)
        return {"ok": True, "provider": prov, "deleted": True, "revision": rev}
