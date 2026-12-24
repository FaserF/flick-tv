# SPDX-License-Identifier: GPL-3.0-only
"""Persistent Queue History (Replay queue) + Undo stack, ContentFilter, SleepTimerStore, and M3U codecs."""

from __future__ import annotations

import json
import logging
import os
import re
import time
import uuid
from pathlib import Path
from typing import Any

_LOGGER = logging.getLogger("media_hub.queue_history")

_MAX_SAVED_QUEUES = 20
_MIN_QUEUE_TRACKS = 2
_MAX_UNDO_DEPTH = 15
_VIDEO_MARKERS = (
    "official video",
    "official music video",
    "music video",
    "lyric video",
    "reaction",
    "behind the scenes",
    "shorts",
    "teaser",
)
_EXTINF_RE = re.compile(r"^#EXTINF:(-?\d+(?:\.\d+)?)\s*,\s*(.*)$")


def _atomic_write_json(path: Path, data: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    os.replace(tmp, path)


class QueueHistoryStore:
    """Persists replaced queues per user with prefix deduplication and an in-memory Undo stack."""

    def __init__(self, data_dir: Path | None = None) -> None:
        base = data_dir or Path(os.getenv("DATA_DIR", "/data"))
        self.path = base / "queue_history.json"
        self._saved: dict[str, list[dict[str, Any]]] = self._load()
        self._undo: dict[str, list[list[dict[str, Any]]]] = {}

    def _load(self) -> dict[str, list[dict[str, Any]]]:
        if not self.path.is_file():
            return {}
        try:
            raw = json.loads(self.path.read_text(encoding="utf-8"))
            if isinstance(raw, dict):
                return {str(k): list(v)[:_MAX_SAVED_QUEUES] for k, v in raw.items() if isinstance(v, list)}
        except (OSError, ValueError) as exc:
            _LOGGER.warning("Could not load queue_history.json: %s", exc)
        return {}

    def _save(self) -> None:
        try:
            _atomic_write_json(self.path, self._saved)
        except OSError as exc:
            _LOGGER.warning("Could not save queue_history.json: %s", exc)

    def push_undo(self, user_id: str, queue: list[dict[str, Any]]) -> None:
        stack = self._undo.setdefault(user_id, [])
        stack.append([dict(t) for t in queue])
        if len(stack) > _MAX_UNDO_DEPTH:
            del stack[:-_MAX_UNDO_DEPTH]

    def pop_undo(self, user_id: str) -> list[dict[str, Any]] | None:
        stack = self._undo.get(user_id)
        if not stack:
            return None
        return stack.pop()

    def record_replaced(self, user_id: str, queue: list[dict[str, Any]], *, context_title: str = "Queue") -> dict[str, Any] | None:
        if len(queue) < _MIN_QUEUE_TRACKS:
            return None
        prefix = [str(t.get("id") or t.get("title") or "") for t in queue[:_MIN_QUEUE_TRACKS]]
        items = self._saved.setdefault(user_id, [])
        snapshot = {
            "id": uuid.uuid4().hex[:12],
            "context_title": context_title or "Queue",
            "saved_at": time.time(),
            "tracks": [dict(t) for t in queue],
        }
        if items:
            head_tracks = items[0].get("tracks") or []
            head_prefix = [str(t.get("id") or t.get("title") or "") for t in head_tracks[:_MIN_QUEUE_TRACKS]]
            if head_prefix == prefix:
                items[0] = snapshot
                self._save()
                return snapshot
        items.insert(0, snapshot)
        if len(items) > _MAX_SAVED_QUEUES:
            del items[_MAX_SAVED_QUEUES:]
        self._save()
        return snapshot

    def list_saved(self, user_id: str) -> list[dict[str, Any]]:
        return list(self._saved.get(user_id, []))

    def get_saved(self, user_id: str, snapshot_id: str) -> dict[str, Any] | None:
        for item in self._saved.get(user_id, []):
            if str(item.get("id")) == snapshot_id:
                return item
        return None

    def remove_saved(self, user_id: str, snapshot_id: str) -> bool:
        items = self._saved.get(user_id, [])
        before = len(items)
        self._saved[user_id] = [it for it in items if str(it.get("id")) != snapshot_id]
        if len(self._saved[user_id]) != before:
            self._save()
            return True
        return False


class ContentFilterStore:
    """Persistent keyword blocklist and Pure Music video-junk filter."""

    def __init__(self, data_dir: Path | None = None) -> None:
        base = data_dir or Path(os.getenv("DATA_DIR", "/data"))
        self.path = base / "content_filter.json"
        self._data: dict[str, Any] = self._load()

    def _load(self) -> dict[str, Any]:
        if not self.path.is_file():
            return {"filtered_words": [], "pure_music_mode": False}
        try:
            raw = json.loads(self.path.read_text(encoding="utf-8"))
            if isinstance(raw, dict):
                return {
                    "filtered_words": [str(w).strip() for w in raw.get("filtered_words") or [] if str(w).strip()],
                    "pure_music_mode": bool(raw.get("pure_music_mode", False)),
                }
        except (OSError, ValueError) as exc:
            _LOGGER.warning("Could not load content_filter.json: %s", exc)
        return {"filtered_words": [], "pure_music_mode": False}

    def get(self) -> dict[str, Any]:
        return {"filtered_words": list(self._data["filtered_words"]), "pure_music_mode": bool(self._data["pure_music_mode"])}

    def update(self, *, filtered_words: list[str] | None = None, pure_music_mode: bool | None = None) -> dict[str, Any]:
        if filtered_words is not None:
            self._data["filtered_words"] = [str(w).strip() for w in filtered_words if str(w).strip()]
        if pure_music_mode is not None:
            self._data["pure_music_mode"] = bool(pure_music_mode)
        try:
            _atomic_write_json(self.path, self._data)
        except OSError as exc:
            _LOGGER.warning("Could not save content_filter.json: %s", exc)
        return self.get()

    def should_block(self, track: dict[str, Any]) -> bool:
        title = str(track.get("title") or "").lower()
        if self._data["pure_music_mode"] and any(m in title for m in _VIDEO_MARKERS):
            return True
        words = [w.lower() for w in self._data["filtered_words"]]
        if not words:
            return False
        haystack = f"{title} {str(track.get('artist') or '').lower()} {str(track.get('album') or '').lower()}"
        return any(w in haystack for w in words)

    def filter_tracks(self, tracks: list[dict[str, Any]]) -> list[dict[str, Any]]:
        return [t for t in tracks if not self.should_block(t)]


class SleepTimerStore:
    """In-memory per-user sleep timer state (`off` | `minutes` | `end_of_track`)."""

    def __init__(self) -> None:
        self._timers: dict[str, dict[str, Any]] = {}

    def get(self, user_id: str) -> dict[str, Any]:
        entry = self._timers.get(user_id)
        if not entry:
            return {"mode": "off", "remaining_sec": 0, "deadline_ts": 0}
        if entry["mode"] == "minutes":
            rem = max(0, int(entry["deadline_ts"] - time.time()))
            if rem == 0:
                self._timers.pop(user_id, None)
                return {"mode": "off", "remaining_sec": 0, "deadline_ts": 0}
            return {"mode": "minutes", "remaining_sec": rem, "deadline_ts": entry["deadline_ts"]}
        return {"mode": entry["mode"], "remaining_sec": 0, "deadline_ts": 0}

    def set_timer(self, user_id: str, mode: str, minutes: int = 0) -> dict[str, Any]:
        norm = (mode or "off").strip().lower()
        if norm == "end_of_track":
            self._timers[user_id] = {"mode": "end_of_track", "deadline_ts": 0}
        elif norm == "minutes" and minutes > 0:
            self._timers[user_id] = {"mode": "minutes", "deadline_ts": time.time() + int(minutes) * 60}
        else:
            self._timers.pop(user_id, None)
        return self.get(user_id)


def export_m3u(tracks: list[dict[str, Any]]) -> str:
    lines = ["#EXTM3U"]
    for t in tracks:
        loc = str(t.get("stream_url") or t.get("url") or t.get("location") or t.get("id") or "").strip()
        if not loc:
            continue
        title = str(t.get("title") or "Track").strip()
        artist = str(t.get("artist") or "").strip()
        dur = int(float(t.get("duration_s") or -1))
        label = f"{artist} - {title}" if artist else title
        lines.append(f"#EXTINF:{dur},{label}")
        lines.append(loc)
    return "\n".join(lines) + "\n"


def parse_m3u(content: str) -> list[dict[str, Any]]:
    tracks: list[dict[str, Any]] = []
    pending_dur = -1
    pending_title = ""
    pending_artist = ""
    for raw in (content or "").splitlines():
        line = raw.strip()
        if not line or line.upper() == "#EXTM3U":
            continue
        m = _EXTINF_RE.match(line)
        if m:
            pending_dur = round(float(m.group(1)))
            display = m.group(2).strip()
            if " - " in display:
                pending_artist, pending_title = [p.strip() for p in display.split(" - ", 1)]
            else:
                pending_artist, pending_title = "", display
            continue
        if line.startswith("#"):
            continue
        tracks.append(
            {
                "id": line,
                "title": pending_title or line.rsplit("/", 1)[-1],
                "artist": pending_artist,
                "duration_s": max(0, pending_dur),
                "location": line,
            }
        )
        pending_dur = -1
        pending_title = ""
        pending_artist = ""
    return tracks
