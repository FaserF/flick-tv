# SPDX-License-Identifier: GPL-3.0-only
"""Persistent listening statistics log, range aggregation, greeting, Your Mix, and Daily Mix."""

from __future__ import annotations

import json
import logging
import os
import time
from collections import Counter
from datetime import datetime
from pathlib import Path
from typing import Any

_LOGGER = logging.getLogger("media_hub.listening_stats")

RANGE_SECONDS: dict[str, float | None] = {
    "today": 86_400.0,
    "7d": 7 * 86_400.0,
    "30d": 30 * 86_400.0,
    "year": 365 * 86_400.0,
    "all_time": None,
}


def time_of_day_greeting(hour: int | None = None) -> str:
    h = datetime.now().hour if hour is None else hour
    if h < 5:
        return "Late night listening"
    if h < 12:
        return "Good morning"
    if h < 18:
        return "Good afternoon"
    return "Good evening"


class ListeningStatsService:
    """Append-only JSONL listening log with period summaries and personalized mix builders."""

    def __init__(self, data_dir: Path | None = None) -> None:
        base = data_dir or Path(os.getenv("DATA_DIR", "/data"))
        self.path = base / "listening_stats.jsonl"
        self._events: list[dict[str, Any]] = self._load()

    def _load(self) -> list[dict[str, Any]]:
        if not self.path.is_file():
            return []
        events: list[dict[str, Any]] = []
        try:
            for line in self.path.read_text(encoding="utf-8").splitlines():
                line = line.strip()
                if not line:
                    continue
                obj = json.loads(line)
                if isinstance(obj, dict):
                    events.append(obj)
        except (OSError, ValueError) as exc:
            _LOGGER.warning("Failed to read listening_stats.jsonl: %s", exc)
        return events[-10_000:]

    def record(
        self,
        *,
        track_id: str,
        title: str,
        artist: str,
        album: str = "",
        artwork: str = "",
        listened_sec: float = 0.0,
        played_at: float | None = None,
    ) -> dict[str, Any]:
        evt = {
            "track_id": str(track_id or f"{artist}:{title}"),
            "title": str(title or "").strip(),
            "artist": str(artist or "").strip(),
            "album": str(album or "").strip(),
            "artwork": str(artwork or "").strip(),
            "listened_sec": max(0.0, float(listened_sec)),
            "played_at": float(played_at if played_at is not None else time.time()),
        }
        self._events.append(evt)
        try:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            with self.path.open("a", encoding="utf-8") as fh:
                fh.write(json.dumps(evt, ensure_ascii=False) + "\n")
        except OSError as exc:
            _LOGGER.warning("Could not append listening event: %s", exc)
        return evt

    def clear(self) -> None:
        self._events.clear()
        try:
            if self.path.is_file():
                self.path.unlink()
        except OSError as exc:
            _LOGGER.warning("Could not remove listening_stats.jsonl: %s", exc)

    def summary(self, range_key: str = "30d", *, now_ts: float | None = None) -> dict[str, Any]:
        key = range_key if range_key in RANGE_SECONDS else "30d"
        span = RANGE_SECONDS[key]
        now = float(now_ts if now_ts is not None else time.time())
        filtered = [e for e in self._events if span is None or (now - float(e.get("played_at") or 0)) <= span]

        track_counts: Counter[str] = Counter()
        artist_counts: Counter[str] = Counter()
        track_meta: dict[str, dict[str, Any]] = {}
        total_sec = 0.0
        for e in filtered:
            tid = str(e.get("track_id") or "")
            artist = str(e.get("artist") or "Unknown")
            track_counts[tid] += 1
            artist_counts[artist] += 1
            total_sec += float(e.get("listened_sec") or 0.0)
            track_meta.setdefault(
                tid,
                {
                    "id": tid,
                    "title": str(e.get("title") or ""),
                    "artist": artist,
                    "album": str(e.get("album") or ""),
                    "artwork": str(e.get("artwork") or ""),
                },
            )

        return {
            "range": key,
            "play_count": len(filtered),
            "total_seconds": round(total_sec, 1),
            "top_tracks": [
                {**track_meta[tid], "plays": count}
                for tid, count in track_counts.most_common(15)
            ],
            "top_artists": [
                {"artist": artist, "plays": count}
                for artist, count in artist_counts.most_common(15)
            ],
        }

    def build_mixes(self, liked_tracks: list[dict[str, Any]] | None = None) -> dict[str, Any]:
        summary_30 = self.summary("30d")
        summary_all = self.summary("all_time")
        liked = list(liked_tracks or [])

        your_mix: list[dict[str, Any]] = []
        seen: set[str] = set()
        for src in [*summary_30["top_tracks"], *liked]:
            tid = str(src.get("id") or src.get("title") or "")
            if tid and tid not in seen:
                seen.add(tid)
                your_mix.append(dict(src))
            if len(your_mix) >= 20:
                break

        day_seed = datetime.now().timetuple().tm_yday
        pool = list(summary_all["top_tracks"]) or list(liked)
        if pool:
            shift = day_seed % len(pool)
            daily_mix = [dict(t) for t in (pool[shift:] + pool[:shift])[:15]]
        else:
            daily_mix = []

        return {
            "greeting": time_of_day_greeting(),
            "your_mix": your_mix,
            "daily_mix": daily_mix,
        }
