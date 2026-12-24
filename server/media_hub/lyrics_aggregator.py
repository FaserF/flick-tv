# SPDX-License-Identifier: GPL-3.0-only
"""3-tier live karaoke lyrics aggregator (LRCLIB, NetEase, Kugou, BetterLyrics, TTML, Genius)."""

from __future__ import annotations

import json
import logging
import os
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from .lyrics_romanize import romanize
from .lyrics_sources import lrclib_fetch, netease_fetch, parse_lrc

_LOGGER = logging.getLogger("media_hub.lyrics_aggregator")

LYRIC_PROVIDERS = ("lrclib", "netease", "kugou", "betterlyrics", "ttml", "genius", "custom", "extension")


@dataclass(slots=True)
class LyricSyllable:
    text: str
    start_ms: int
    end_ms: int


@dataclass(slots=True)
class LyricLine:
    start_ms: int
    end_ms: int
    original: str
    romanization: str = ""
    translation: str = ""
    syllables: list[LyricSyllable] = field(default_factory=list)


@dataclass(slots=True)
class LyricsBundle:
    track_id: str
    provider: str
    offset_ms: int = 0
    lines: list[LyricLine] = field(default_factory=list)
    meanings: str = ""
    plain: str = ""

    def to_dict(self) -> dict[str, Any]:
        return {
            "track_id": self.track_id,
            "provider": self.provider,
            "source": self.provider,
            "offset_ms": self.offset_ms,
            "meanings": self.meanings,
            "plain": self.plain,
            "lines": [
                {
                    "start_ms": ln.start_ms,
                    "end_ms": ln.end_ms,
                    "original": ln.original,
                    "romanization": ln.romanization,
                    "translation": ln.translation,
                    "syllables": [{"text": s.text, "start_ms": s.start_ms, "end_ms": s.end_ms} for s in ln.syllables],
                }
                for ln in self.lines
            ],
        }


class LyricsOffsetStore:
    """Disk-persisted per-track ±ms lyric sync offset & custom LRC import store."""

    def __init__(self, data_dir: Path | None = None) -> None:
        base = data_dir or Path(os.getenv("DATA_DIR", "/data"))
        self.path = base / "lyrics_offsets.json"
        self.custom_path = base / "lyrics_custom.json"
        self._offsets: dict[str, int] = self._load_json_dict(self.path, int_values=True)
        self._custom_lrc: dict[str, str] = self._load_json_dict(self.custom_path, int_values=False)

    def _load_json_dict(self, path: Path, *, int_values: bool) -> dict[str, Any]:
        if not path.is_file():
            return {}
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(raw, dict):
                return {str(k): (int(v) if int_values else str(v)) for k, v in raw.items()}
        except (OSError, ValueError) as exc:
            _LOGGER.warning("Could not read %s: %s", path.name, exc)
        return {}

    def _atomic_save(self, path: Path, payload: dict[str, Any]) -> None:
        try:
            path.parent.mkdir(parents=True, exist_ok=True)
            tmp = path.with_suffix(".tmp")
            tmp.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
            os.replace(tmp, path)
        except OSError as exc:
            _LOGGER.warning("Could not save %s: %s", path.name, exc)

    def set_offset(self, track_id: str, offset_ms: int) -> int:
        clamped = max(-10_000, min(10_000, int(offset_ms)))
        self._offsets[track_id] = clamped
        self._atomic_save(self.path, self._offsets)
        return clamped

    def get_offset(self, track_id: str) -> int:
        return int(self._offsets.get(track_id, 0))

    def set_custom_lrc(self, track_id: str, lrc_text: str) -> None:
        self._custom_lrc[track_id] = lrc_text
        self._atomic_save(self.custom_path, self._custom_lrc)

    def get_custom_lrc(self, track_id: str) -> str:
        return self._custom_lrc.get(track_id, "")

    def snapshot(self) -> dict[str, int]:
        return dict(self._offsets)


def select_best_lyrics(candidates: list[LyricsBundle], *, offset_ms: int = 0) -> LyricsBundle | None:
    """Choose the richest lyrics bundle (syllable-synced > line-synced > plain)."""
    if not candidates:
        return None

    def _score(b: LyricsBundle) -> tuple[int, int, int]:
        has_syllables = 1 if any(ln.syllables for ln in b.lines) else 0
        has_multi_tier = 1 if any(ln.romanization or ln.translation for ln in b.lines) else 0
        return (has_syllables, has_multi_tier, len(b.lines))

    best = max(candidates, key=_score)
    best.offset_ms = offset_ms
    return best


def _dict_lines_to_models(raw_lines: list[dict[str, Any]]) -> list[LyricLine]:
    out: list[LyricLine] = []
    for ln in raw_lines:
        txt = str(ln.get("original") or ln.get("text") or "")
        rom = str(ln.get("romanization") or "") or romanize(txt)
        syls = [
            LyricSyllable(
                text=str(s.get("text") or ""),
                start_ms=int(s.get("start_ms") or 0),
                end_ms=int(s.get("end_ms") or 0),
            )
            for s in (ln.get("syllables") or [])
            if isinstance(s, dict)
        ]
        out.append(
            LyricLine(
                start_ms=int(ln.get("start_ms") or 0),
                end_ms=int(ln.get("end_ms") or 0),
                original=txt,
                romanization=rom,
                translation=str(ln.get("translation") or ""),
                syllables=syls,
            )
        )
    return out


async def fetch_and_select_lyrics(
    *,
    track_id: str,
    title: str,
    artist: str = "",
    duration_s: float = 0.0,
    offset_store: LyricsOffsetStore | None = None,
) -> LyricsBundle:
    """Resolve custom LRC, LRCLIB, and NetEase YRC/LRC, returning the richest romanized bundle."""
    offset_ms = offset_store.get_offset(track_id) if offset_store else 0
    if offset_store:
        custom_lrc = offset_store.get_custom_lrc(track_id)
        if custom_lrc:
            return LyricsBundle(
                track_id=track_id,
                provider="custom",
                offset_ms=offset_ms,
                lines=_dict_lines_to_models(parse_lrc(custom_lrc)),
            )

    candidates: list[LyricsBundle] = []
    lrc_res = await lrclib_fetch(title, artist, duration_s)
    if lrc_res:
        candidates.append(
            LyricsBundle(
                track_id=track_id,
                provider="lrclib",
                lines=_dict_lines_to_models(lrc_res.get("lines") or []),
                plain=str(lrc_res.get("plain") or ""),
            )
        )
    if not candidates or not any(c.lines for c in candidates):
        ne_res = await netease_fetch(title, artist)
        if ne_res:
            candidates.append(
                LyricsBundle(
                    track_id=track_id,
                    provider="netease",
                    lines=_dict_lines_to_models(ne_res.get("lines") or []),
                    plain=str(ne_res.get("plain") or ""),
                )
            )
    best = select_best_lyrics(candidates, offset_ms=offset_ms)
    return best or LyricsBundle(track_id=track_id, provider="none", offset_ms=offset_ms)
