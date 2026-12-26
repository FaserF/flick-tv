# SPDX-License-Identifier: GPL-3.0-only
"""Atomic UTF-8 JSON persistence for SwitchCraft History, Library, and Stacks."""

from __future__ import annotations

import threading
import time
import uuid
from pathlib import Path
from typing import Any

from .core_loader import get_switchcraft_data_dir, read_json_list, write_json_atomic

COLLECTIONS: frozenset[str] = frozenset({"history", "library", "stacks"})


class SwitchCraftStore:
    """Thread-safe JSON CRUD store backed by ``DATA_DIR/switchcraft/*.json``."""

    def __init__(self, base_dir: Path | None = None) -> None:
        self._base_dir = base_dir
        self._lock = threading.Lock()

    def _path(self, collection: str, state: Any = None) -> Path:
        if collection not in COLLECTIONS:
            raise ValueError(f"Unknown SwitchCraft collection: {collection}")
        root = self._base_dir if self._base_dir is not None else get_switchcraft_data_dir(state)
        return root / f"{collection}.json"

    def list_items(self, collection: str, state: Any = None) -> list[dict[str, Any]]:
        with self._lock:
            return read_json_list(self._path(collection, state))

    def add_item(
        self,
        collection: str,
        payload: dict[str, Any],
        *,
        state: Any = None,
        max_items: int | None = None,
    ) -> dict[str, Any]:
        now_ms = int(time.time() * 1000)
        item = dict(payload)
        item.setdefault("id", uuid.uuid4().hex[:16])
        item.setdefault("created_at", now_ms)
        item["updated_at"] = now_ms
        with self._lock:
            path = self._path(collection, state)
            items = read_json_list(path)
            items.insert(0, item)
            if max_items is not None and len(items) > max_items:
                items = items[:max_items]
            write_json_atomic(path, items)
        return item

    def update_item(
        self,
        collection: str,
        item_id: str,
        updates: dict[str, Any],
        *,
        state: Any = None,
    ) -> dict[str, Any] | None:
        now_ms = int(time.time() * 1000)
        with self._lock:
            path = self._path(collection, state)
            items = read_json_list(path)
            for idx, existing in enumerate(items):
                if str(existing.get("id")) == item_id:
                    merged = {**existing, **updates, "id": existing["id"], "updated_at": now_ms}
                    items[idx] = merged
                    write_json_atomic(path, items)
                    return merged
        return None

    def delete_item(self, collection: str, item_id: str, *, state: Any = None) -> bool:
        with self._lock:
            path = self._path(collection, state)
            items = read_json_list(path)
            filtered = [item for item in items if str(item.get("id")) != item_id]
            if len(filtered) == len(items):
                return False
            write_json_atomic(path, filtered)
            return True

    def clear(self, collection: str, *, state: Any = None) -> int:
        with self._lock:
            path = self._path(collection, state)
            items = read_json_list(path)
            write_json_atomic(path, [])
            return len(items)
