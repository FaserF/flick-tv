# SPDX-License-Identifier: GPL-3.0-only
"""Atomic UTF-8 JSON persistence with Last-Write-Wins (LWW) merge for NexScore Hub."""

from __future__ import annotations

import threading
import time
from pathlib import Path
from typing import Any

from .core import get_nexscore_data_dir, read_json_dict, write_json_atomic

SYNC_COLLECTIONS: tuple[str, ...] = (
    "players",
    "groups",
    "sessions",
    "leaderboards",
    "sudoku_stats",
)

_COLLECTION_ALIASES: dict[str, str] = {
    "players": "players",
    "groups": "groups",
    "player_groups": "groups",
    "playerGroups": "groups",
    "sessions": "sessions",
    "game_sessions": "sessions",
    "gameSessions": "sessions",
    "leaderboards": "leaderboards",
    "sudoku_stats": "sudoku_stats",
    "sudokuStats": "sudoku_stats",
}

MAX_RECORDS_PER_COLLECTION_BATCH = 5000


def _now_ms() -> int:
    return int(time.time() * 1000)


def _extract_updated_ms(record: dict[str, Any]) -> int:
    raw = record.get("updated_at_ms")
    if raw is None:
        raw = record.get("updatedAtMs")
    if raw is None:
        return 0
    try:
        return int(raw)
    except (TypeError, ValueError):
        return 0


class NexScoreSyncStore:
    """Thread-safe LWW JSON store for Players, PlayerGroups, GameSessions, Leaderboards, SudokuStats."""

    def __init__(self, data_dir: Path | None = None) -> None:
        self._data_dir = data_dir
        self._lock = threading.RLock()

    @property
    def data_dir(self) -> Path:
        return self._data_dir if self._data_dir is not None else get_nexscore_data_dir()

    def _collection_path(self, collection: str) -> Path:
        return self.data_dir / f"{collection}.json"

    def _load_collection(self, collection: str) -> dict[str, dict[str, Any]]:
        raw = read_json_dict(self._collection_path(collection))
        items = raw.get("items")
        if not isinstance(items, dict):
            return {}
        return {
            str(k): v
            for k, v in items.items()
            if isinstance(v, dict) and str(k).strip()
        }

    def _save_collection(self, collection: str, items: dict[str, dict[str, Any]]) -> None:
        write_json_atomic(
            self._collection_path(collection),
            {
                "collection": collection,
                "updated_at_ms": _now_ms(),
                "items": items,
            },
        )

    def get_snapshot(self, *, since_ms: int = 0) -> dict[str, Any]:
        """Return all persisted sync collections filtered by ``updated_at_ms >= since_ms``."""
        threshold = max(0, int(since_ms))
        result: dict[str, Any] = {}
        with self._lock:
            for collection in SYNC_COLLECTIONS:
                items = self._load_collection(collection)
                if threshold > 0:
                    selected = [
                        rec for rec in items.values() if _extract_updated_ms(rec) >= threshold
                    ]
                else:
                    selected = list(items.values())
                selected.sort(key=lambda r: (_extract_updated_ms(r), str(r.get("id", ""))))
                result[collection] = selected
        result["server_time_ms"] = _now_ms()
        return result

    def merge_snapshot(self, payload: dict[str, Any]) -> dict[str, Any]:
        """Merge incoming records per collection using LWW on ``(id, updated_at_ms)``."""
        if not isinstance(payload, dict):
            raise ValueError("Sync payload must be a JSON object")

        merged_counts: dict[str, int] = {c: 0 for c in SYNC_COLLECTIONS}
        skipped_counts: dict[str, int] = {c: 0 for c in SYNC_COLLECTIONS}

        with self._lock:
            for raw_key, incoming_records in payload.items():
                canonical = _COLLECTION_ALIASES.get(str(raw_key))
                if canonical is None:
                    continue
                if not isinstance(incoming_records, list):
                    raise ValueError(f"Collection '{raw_key}' must be a list of objects")
                if len(incoming_records) > MAX_RECORDS_PER_COLLECTION_BATCH:
                    raise ValueError(
                        f"Collection '{raw_key}' exceeds max batch size "
                        f"({MAX_RECORDS_PER_COLLECTION_BATCH})"
                    )

                existing = self._load_collection(canonical)
                changed = False

                for raw_item in incoming_records:
                    if not isinstance(raw_item, dict):
                        skipped_counts[canonical] += 1
                        continue
                    record_id = str(raw_item.get("id") or "").strip()
                    if not record_id or len(record_id) > 128:
                        skipped_counts[canonical] += 1
                        continue

                    incoming_ts = _extract_updated_ms(raw_item)
                    if incoming_ts <= 0:
                        incoming_ts = _now_ms()

                    normalized = dict(raw_item)
                    normalized["id"] = record_id
                    normalized["updated_at_ms"] = incoming_ts

                    current = existing.get(record_id)
                    if current is None or incoming_ts >= _extract_updated_ms(current):
                        existing[record_id] = normalized
                        merged_counts[canonical] += 1
                        changed = True
                    else:
                        skipped_counts[canonical] += 1

                if changed:
                    self._save_collection(canonical, existing)

            snapshot = self.get_snapshot()

        return {
            "ok": True,
            "merged": merged_counts,
            "skipped": skipped_counts,
            "server_time_ms": snapshot["server_time_ms"],
            "data": snapshot,
        }
