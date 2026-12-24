# SPDX-License-Identifier: GPL-3.0-only
"""Universal Clipboard 2.0 ring buffer with privacy filter and FaserF Drop 15-min file vault."""

from __future__ import annotations

import logging
import mimetypes
import re
import secrets
import time
from collections import deque
from pathlib import Path
from typing import Any

from .handoff_models import ClipboardEntry

_LOGGER = logging.getLogger("media_hub.clipboard_drop")

CLIPBOARD_MAX_ITEMS = 20
DROP_TTL_SECONDS = 900  # 15 minutes
DROP_MAX_BYTES = 100 * 1024 * 1024  # 100 MB safety cap

_SECRET_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("api_key_sk", re.compile(r"\bsk-[A-Za-z0-9_-]{12,}\b")),
    ("api_key_gh", re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}\b")),
    ("api_key_aws", re.compile(r"\bAKIA[0-9A-Z]{16}\b")),
    ("api_key_google", re.compile(r"\bAIza[0-9A-Za-z_-]{20,}\b")),
    ("bearer_token", re.compile(r"(?i)\bbearer\s+[A-Za-z0-9._~+/=-]{16,}")),
    ("jwt_token", re.compile(r"\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b")),
    ("private_key", re.compile(r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----")),
    ("password_hint", re.compile(r"(?i)\b(?:password|passwd|passwort|secret|api[_-]?key|token)\s*[:=]\s*\S{4,}")),
    ("otp_hint", re.compile(r"(?i)\b(?:otp|one[- ]time(?: password| code)?|2fa|verification code|tan|pin)\b.{0,16}\b\d{4,8}\b")),
)


def check_clipboard_privacy(
    text: str,
    *,
    is_sensitive: bool = False,
    kids_mode: bool = False,
) -> tuple[bool, str]:
    """Return (allowed, reason). Blocks secrets, tokens, OTPs, explicit sensitive flags, and Kids mode."""
    if kids_mode:
        return False, "clipboard_blocked_kids_mode"
    if is_sensitive:
        return False, "clipboard_marked_sensitive"
    if not text:
        return True, ""
    for label, pattern in _SECRET_PATTERNS:
        if pattern.search(text):
            return False, f"sensitive_pattern_detected:{label}"
    return True, ""


def _infer_clipboard_kind(content: str, explicit_kind: str = "") -> str:
    if explicit_kind in ("text", "url", "snippet", "image_meta"):
        return explicit_kind
    stripped = content.strip()
    if stripped.startswith(("http://", "https://")) and "\n" not in stripped and " " not in stripped:
        return "url"
    if "\n" in stripped or len(stripped) > 240:
        return "snippet"
    return "text"


class ClipboardBuffer:
    """Bounded 20-item ring buffer for cross-device Universal Clipboard 2.0."""

    def __init__(self, max_items: int = CLIPBOARD_MAX_ITEMS) -> None:
        self._items: deque[ClipboardEntry] = deque(maxlen=max_items)

    def push(
        self,
        *,
        content: str,
        source_device_id: str = "",
        kind: str = "",
        mime_type: str = "text/plain",
        is_sensitive: bool = False,
        kids_mode: bool = False,
        metadata: dict[str, Any] | None = None,
    ) -> tuple[ClipboardEntry | None, str]:
        allowed, reason = check_clipboard_privacy(content, is_sensitive=is_sensitive, kids_mode=kids_mode)
        if not allowed:
            _LOGGER.info("Clipboard push blocked (%s) from %s", reason, source_device_id or "unknown")
            return None, reason
        resolved_kind = _infer_clipboard_kind(content, kind)
        entry = ClipboardEntry(
            entry_id=secrets.token_urlsafe(8),
            kind=resolved_kind,
            content=content,
            preview=content.strip().replace("\n", " ")[:120],
            source_device_id=source_device_id,
            mime_type=mime_type or "text/plain",
            is_sensitive=False,
            metadata=dict(metadata or {}),
        )
        self._items.appendleft(entry)
        return entry, ""

    def list_entries(self) -> list[dict[str, Any]]:
        return [e.model_dump() for e in self._items]

    def delete_entry(self, entry_id: str) -> bool:
        target = entry_id.strip()
        for idx, item in enumerate(self._items):
            if item.entry_id == target:
                del self._items[idx]
                return True
        return False

    def clear(self) -> int:
        count = len(self._items)
        self._items.clear()
        return count


class FileDropVault:
    """Temporary 15-minute file drop vault with size cap and Range-friendly metadata."""

    def __init__(
        self,
        storage_dir: Path | None = None,
        *,
        ttl_seconds: int = DROP_TTL_SECONDS,
        max_bytes: int = DROP_MAX_BYTES,
    ) -> None:
        self.storage_dir = storage_dir or Path("/tmp/mediahub_drop_vault")
        self.ttl_seconds = ttl_seconds
        self.max_bytes = max_bytes
        self._entries: dict[str, dict[str, Any]] = {}
        self.storage_dir.mkdir(parents=True, exist_ok=True)

    def prune_expired(self, now: float | None = None) -> int:
        ts = now if now is not None else time.time()
        expired = [tok for tok, meta in self._entries.items() if ts >= float(meta["expires_at"])]
        for tok in expired:
            meta = self._entries.pop(tok, None)
            if meta:
                fp = Path(str(meta.get("path") or ""))
                try:
                    if fp.is_file():
                        fp.unlink()
                except OSError as exc:
                    _LOGGER.debug("Failed to remove expired drop file %s: %s", fp, exc)
        return len(expired)

    def store_bytes(
        self,
        data: bytes,
        *,
        file_name: str,
        mime_type: str = "",
        source_device_id: str = "",
        target_ids: list[str] | None = None,
    ) -> dict[str, Any]:
        self.prune_expired()
        size = len(data)
        if size <= 0:
            raise ValueError("Uploaded file is empty")
        if size > self.max_bytes:
            raise ValueError(f"File exceeds {self.max_bytes // (1024 * 1024)} MB safety cap")
        safe_name = Path(file_name or "shared.bin").name[:180] or "shared.bin"
        resolved_mime = mime_type.strip() or mimetypes.guess_type(safe_name)[0] or "application/octet-stream"
        token = secrets.token_urlsafe(18)
        dest = self.storage_dir / f"{token}_{safe_name}"
        dest.write_bytes(data)
        now = time.time()
        meta = {
            "token": token,
            "file_name": safe_name,
            "mime_type": resolved_mime,
            "size_bytes": size,
            "source_device_id": source_device_id,
            "target_ids": list(target_ids or []),
            "path": str(dest),
            "created_at": now,
            "expires_at": now + self.ttl_seconds,
            "ttl_seconds": self.ttl_seconds,
        }
        self._entries[token] = meta
        return {k: v for k, v in meta.items() if k != "path"}

    def get_entry(self, token: str) -> dict[str, Any] | None:
        self.prune_expired()
        meta = self._entries.get(token.strip())
        if meta is None:
            return None
        fp = Path(str(meta["path"]))
        if not fp.is_file():
            self._entries.pop(token.strip(), None)
            return None
        return dict(meta)

    def delete_entry(self, token: str) -> bool:
        meta = self._entries.pop(token.strip(), None)
        if meta is None:
            return False
        fp = Path(str(meta.get("path") or ""))
        try:
            if fp.is_file():
                fp.unlink()
        except OSError as exc:
            _LOGGER.debug("Drop delete unlink failed: %s", exc)
        return True
