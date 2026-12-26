# SPDX-License-Identifier: GPL-3.0-only
"""Atomic UTF-8 JSON persistence with LWW tombstones and monotonic gamification merge."""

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
    "gamification",
    "active_saves",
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
    "gamification": "gamification",
    "active_saves": "active_saves",
    "activeSaves": "active_saves",
}

MAX_RECORDS_PER_COLLECTION_BATCH = 5000
MAX_PROCESSED_SESSIONS = 2000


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


def _is_number(value: Any) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def _pick_earliest_timestamp(first: Any, second: Any) -> Any:
    if first is None or first == "":
        return second
    if second is None or second == "":
        return first
    if _is_number(first) and _is_number(second):
        return min(first, second)
    return min(str(first), str(second))


def _normalize_achievements_map(raw: Any) -> dict[str, Any]:
    if isinstance(raw, dict):
        return dict(raw)
    if isinstance(raw, list):
        mapped: dict[str, Any] = {}
        for item in raw:
            if isinstance(item, str) and item.strip():
                mapped[item.strip()] = ""
            elif isinstance(item, dict) and item.get("id"):
                mapped[str(item["id"])] = item.get("unlocked_at", "")
        return mapped
    return {}


def _merge_streak(current: Any, incoming: Any, *, incoming_newer: bool) -> dict[str, Any]:
    curr = dict(current) if isinstance(current, dict) else {}
    inc = dict(incoming) if isinstance(incoming, dict) else {}
    merged = dict(curr) if not incoming_newer else dict(inc)
    base = inc if not incoming_newer else curr
    for key, val in base.items():
        merged.setdefault(key, val)
    curr_best = curr.get("best", 0)
    inc_best = inc.get("best", 0)
    if _is_number(curr_best) or _is_number(inc_best):
        merged["best"] = max(
            curr_best if _is_number(curr_best) else 0,
            inc_best if _is_number(inc_best) else 0,
        )
    return merged


def merge_gamification_records(current: dict[str, Any], incoming: dict[str, Any]) -> dict[str, Any]:
    """Monotonic union merge for gamification profiles, with LWW for privacy and cosmetics."""
    curr_ts = _extract_updated_ms(current)
    inc_ts = _extract_updated_ms(incoming)
    incoming_newer = inc_ts >= curr_ts

    base = dict(incoming) if incoming_newer else dict(current)
    other = current if incoming_newer else incoming
    for key, val in other.items():
        base.setdefault(key, val)

    # Monotonic numeric XP and level
    curr_xp = current.get("xp", 0)
    inc_xp = incoming.get("xp", 0)
    base["xp"] = max(curr_xp if _is_number(curr_xp) else 0, inc_xp if _is_number(inc_xp) else 0)

    curr_lvl = current.get("level", 1)
    inc_lvl = incoming.get("level", 1)
    base["level"] = max(curr_lvl if _is_number(curr_lvl) else 1, inc_lvl if _is_number(inc_lvl) else 1)

    # Union unlocked_achievements keeping earliest unlocked_at
    curr_ach = _normalize_achievements_map(current.get("unlocked_achievements"))
    inc_ach = _normalize_achievements_map(incoming.get("unlocked_achievements"))
    merged_ach: dict[str, Any] = {}
    for ach_id in set(curr_ach.keys()) | set(inc_ach.keys()):
        if ach_id in curr_ach and ach_id in inc_ach:
            merged_ach[ach_id] = _pick_earliest_timestamp(curr_ach[ach_id], inc_ach[ach_id])
        else:
            merged_ach[ach_id] = curr_ach[ach_id] if ach_id in curr_ach else inc_ach[ach_id]
    base["unlocked_achievements"] = merged_ach

    # Monotonic max() on numeric stats[k], LWW on non-numeric
    curr_stats = current.get("stats") if isinstance(current.get("stats"), dict) else {}
    inc_stats = incoming.get("stats") if isinstance(incoming.get("stats"), dict) else {}
    newer_stats = inc_stats if incoming_newer else curr_stats
    older_stats = curr_stats if incoming_newer else inc_stats
    merged_stats = dict(older_stats)
    for k, v in newer_stats.items():
        merged_stats[k] = v
    for k in set(curr_stats.keys()) | set(inc_stats.keys()):
        cv = curr_stats.get(k)
        iv = inc_stats.get(k)
        if _is_number(cv) and _is_number(iv):
            merged_stats[k] = max(cv, iv)
    base["stats"] = merged_stats

    # Monotonic best on streaks
    base["play_streak"] = _merge_streak(
        current.get("play_streak"), incoming.get("play_streak"), incoming_newer=incoming_newer
    )
    base["win_streak"] = _merge_streak(
        current.get("win_streak"), incoming.get("win_streak"), incoming_newer=incoming_newer
    )

    # Deduplicated union of processed session IDs
    curr_sids = current.get("processed_session_ids") if isinstance(current.get("processed_session_ids"), list) else []
    inc_sids = incoming.get("processed_session_ids") if isinstance(incoming.get("processed_session_ids"), list) else []
    seen: list[str] = []
    seen_set: set[str] = set()
    for sid in [*curr_sids, *inc_sids]:
        s = str(sid)
        if s and s not in seen_set:
            seen_set.add(s)
            seen.append(s)
    if len(seen) > MAX_PROCESSED_SESSIONS:
        seen = seen[-MAX_PROCESSED_SESSIONS:]
    base["processed_session_ids"] = seen

    # LWW specifically for privacy and cosmetics
    for lww_key in ("privacy", "cosmetics"):
        if incoming_newer and lww_key in incoming:
            base[lww_key] = dict(incoming[lww_key]) if isinstance(incoming[lww_key], dict) else incoming[lww_key]
        elif not incoming_newer and lww_key in current:
            base[lww_key] = dict(current[lww_key]) if isinstance(current[lww_key], dict) else current[lww_key]

    base["id"] = str(incoming.get("id") or current.get("id") or "")
    base["updated_at_ms"] = max(curr_ts, inc_ts)
    return base


class NexScoreSyncStore:
    """Thread-safe LWW JSON store with tombstone deletes and gamification monotonic merge."""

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

    def resolve_collection(self, raw_name: str) -> str | None:
        return _COLLECTION_ALIASES.get(str(raw_name or "").strip())

    def get_record(self, collection: str, item_id: str) -> dict[str, Any] | None:
        canonical = self.resolve_collection(collection)
        if canonical is None:
            return None
        with self._lock:
            items = self._load_collection(canonical)
            rec = items.get(str(item_id).strip())
            return dict(rec) if isinstance(rec, dict) else None

    def put_record(self, collection: str, item_id: str, record: dict[str, Any]) -> dict[str, Any]:
        canonical = self.resolve_collection(collection)
        if canonical is None:
            raise KeyError(f"Unknown collection: {collection}")
        rid = str(item_id).strip()
        if not rid or len(rid) > 128:
            raise ValueError("Invalid record id")
        normalized = dict(record)
        normalized["id"] = rid
        normalized["updated_at_ms"] = _extract_updated_ms(normalized) or _now_ms()
        with self._lock:
            items = self._load_collection(canonical)
            items[rid] = normalized
            self._save_collection(canonical, items)
        return dict(normalized)

    def list_records(self, collection: str, *, include_deleted: bool = False) -> list[dict[str, Any]]:
        canonical = self.resolve_collection(collection)
        if canonical is None:
            raise KeyError(f"Unknown collection: {collection}")
        with self._lock:
            items = self._load_collection(canonical)
            if include_deleted:
                return [dict(v) for v in items.values()]
            return [dict(v) for v in items.values() if not bool(v.get("deleted", False))]

    def delete_record(
        self,
        collection: str,
        item_id: str,
        *,
        updated_at_ms: int | None = None,
    ) -> dict[str, Any]:
        """Write an LWW tombstone record (``deleted: true``, ``updated_at_ms``)."""
        canonical = self.resolve_collection(collection)
        if canonical is None:
            raise KeyError(f"Unknown collection: {collection}")
        rid = str(item_id or "").strip()
        if not rid or len(rid) > 128:
            raise ValueError("Invalid record id")
        ts = int(updated_at_ms) if updated_at_ms and updated_at_ms > 0 else _now_ms()
        tombstone: dict[str, Any] = {
            "id": rid,
            "deleted": True,
            "updated_at_ms": ts,
        }
        with self._lock:
            items = self._load_collection(canonical)
            current = items.get(rid)
            if current is None or ts >= _extract_updated_ms(current):
                items[rid] = tombstone
                self._save_collection(canonical, items)
                stored = tombstone
            else:
                stored = dict(current)
        return {
            "ok": True,
            "collection": canonical,
            "id": rid,
            "deleted": bool(stored.get("deleted", False)),
            "updated_at_ms": _extract_updated_ms(stored),
            "record": stored,
        }

    def get_snapshot(self, *, since_ms: int = 0, include_deleted: bool = True) -> dict[str, Any]:
        """Return all persisted sync collections filtered by ``updated_at_ms >= since_ms``."""
        threshold = max(0, int(since_ms))
        result: dict[str, Any] = {}
        with self._lock:
            for collection in SYNC_COLLECTIONS:
                items = self._load_collection(collection)
                selected: list[dict[str, Any]] = []
                for rec in items.values():
                    if not include_deleted and bool(rec.get("deleted", False)):
                        continue
                    if threshold > 0 and _extract_updated_ms(rec) < threshold:
                        continue
                    selected.append(rec)
                selected.sort(key=lambda r: (_extract_updated_ms(r), str(r.get("id", ""))))
                result[collection] = selected
        result["server_time_ms"] = _now_ms()
        return result

    def merge_snapshot(self, payload: dict[str, Any]) -> dict[str, Any]:
        """Merge incoming records per collection using tombstones, LWW, and monotonic gamification merge."""
        if not isinstance(payload, dict):
            raise TypeError("Sync payload must be a JSON object")

        merged_counts: dict[str, int] = {c: 0 for c in SYNC_COLLECTIONS}
        skipped_counts: dict[str, int] = {c: 0 for c in SYNC_COLLECTIONS}

        with self._lock:
            for raw_key, incoming_records in payload.items():
                canonical = _COLLECTION_ALIASES.get(str(raw_key))
                if canonical is None:
                    continue
                if not isinstance(incoming_records, list):
                    raise TypeError(f"Collection '{raw_key}' must be a list of objects")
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
                    incoming_deleted = bool(normalized.get("deleted", False))

                    current = existing.get(record_id)
                    if current is None:
                        existing[record_id] = normalized
                        merged_counts[canonical] += 1
                        changed = True
                        continue

                    current_ts = _extract_updated_ms(current)
                    current_deleted = bool(current.get("deleted", False))

                    # Tombstone delete rules: delete wins at equal or newer timestamp
                    if incoming_deleted:
                        if incoming_ts >= current_ts:
                            existing[record_id] = normalized
                            merged_counts[canonical] += 1
                            changed = True
                        else:
                            skipped_counts[canonical] += 1
                        continue

                    if current_deleted:
                        if incoming_ts > current_ts:
                            existing[record_id] = normalized
                            merged_counts[canonical] += 1
                            changed = True
                        else:
                            skipped_counts[canonical] += 1
                        continue

                    if canonical == "gamification":
                        existing[record_id] = merge_gamification_records(current, normalized)
                        merged_counts[canonical] += 1
                        changed = True
                    elif incoming_ts >= current_ts:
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
