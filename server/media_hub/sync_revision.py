# SPDX-License-Identifier: GPL-3.0-only
"""Monotonic server sync revision tracker for Bitwarden-style revision-gated offline client sync."""

from __future__ import annotations

import json
import logging
import os
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

_LOGGER = logging.getLogger("media_hub.sync_revision")


def _atomic_write_json(path: Path, payload: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
    os.replace(tmp, path)


class SyncRevisionTracker:
    """Persists a monotonic integer revision bumped on every SSoT state mutation."""

    def __init__(self, data_dir: Path | None = None) -> None:
        base = data_dir or Path(os.getenv("DATA_DIR", "/data"))
        self.path = base / "sync_revision.json"
        self._data = self._load()

    def _load(self) -> dict[str, Any]:
        if not self.path.is_file():
            return {"revision": 1, "updated_at": datetime.now(UTC).isoformat()}
        try:
            raw = json.loads(self.path.read_text(encoding="utf-8"))
            if isinstance(raw, dict):
                return {
                    "revision": max(1, int(raw.get("revision") or 1)),
                    "updated_at": str(raw.get("updated_at") or datetime.now(UTC).isoformat()),
                }
        except (OSError, ValueError) as exc:
            _LOGGER.warning("Could not load sync revision file: %s", exc)
        return {"revision": 1, "updated_at": datetime.now(UTC).isoformat()}

    @property
    def revision(self) -> int:
        return int(self._data["revision"])

    @property
    def updated_at(self) -> str:
        return str(self._data["updated_at"])

    def status(self) -> dict[str, Any]:
        return {"revision": self.revision, "updated_at": self.updated_at}

    def bump(self, reason: str = "") -> int:
        self._data["revision"] = int(self._data["revision"]) + 1
        self._data["updated_at"] = datetime.now(UTC).isoformat()
        if reason:
            self._data["last_reason"] = reason
        try:
            _atomic_write_json(self.path, self._data)
        except OSError as exc:
            _LOGGER.warning("Could not persist sync revision: %s", exc)
        return self.revision
