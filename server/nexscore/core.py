# SPDX-License-Identifier: GPL-3.0-only
"""Configuration gate, atomic JSON helpers, and canonical deck loader for NexScore Hub."""

from __future__ import annotations

import json
import os
import tempfile
from copy import deepcopy
from pathlib import Path
from typing import Any

DECK_IDS: tuple[str, ...] = ("sipdeck", "buzztap", "wayquest", "factquest")

_REPO_ROOT = Path(__file__).resolve().parents[2]
_BUNDLED_DECKS_DIR = Path(__file__).resolve().parent / "decks"
_FALLBACK_DECKS_DIR = (
    _REPO_ROOT.parent
    / "repo-template"
    / "android-packages"
    / "nexscore-core"
    / "src"
    / "main"
    / "resources"
    / "nexscore"
    / "decks"
)

_DECK_CACHE: dict[tuple[Path, str], dict[str, Any]] = {}


def _read_bool(raw: Any, default: bool = False) -> bool:
    if isinstance(raw, bool):
        return raw
    if raw is None:
        return default
    return str(raw).strip().lower() in {"1", "true", "yes", "on"}


def is_nexscore_enabled(state: Any = None) -> bool:
    """Return True when NexScore Hub is enabled via env var or runtime state options."""
    env_val = os.getenv("NEXSCORE_ENABLED")
    if env_val is not None and env_val.strip() != "":
        return _read_bool(env_val, False)
    prefs = getattr(state, "ui_prefs", None) or {}
    if "nexscore_enabled" in prefs:
        return _read_bool(prefs.get("nexscore_enabled"), False)
    opts = getattr(state, "options", None) or {}
    return _read_bool(opts.get("nexscore_enabled"), False)


def get_nexscore_data_dir(state: Any = None) -> Path:
    """Return persistent directory ``<DATA_DIR>/nexscore`` for sync JSON stores."""
    raw = getattr(state, "data_dir", None) or os.getenv("DATA_DIR") or "/data"
    return Path(raw) / "nexscore"


def get_decks_dir() -> Path:
    """Return bundled decks dir, falling back to sibling repo-template when absent."""
    if _BUNDLED_DECKS_DIR.is_dir() and any(_BUNDLED_DECKS_DIR.glob("*.json")):
        return _BUNDLED_DECKS_DIR
    if _FALLBACK_DECKS_DIR.is_dir() and any(_FALLBACK_DECKS_DIR.glob("*.json")):
        return _FALLBACK_DECKS_DIR
    return _BUNDLED_DECKS_DIR


def _find_deck_files(decks_dir: Path, deck_id: str) -> list[Path]:
    single = decks_dir / f"{deck_id}.json"
    if single.is_file():
        return [single]
    parts = sorted(decks_dir.glob(f"{deck_id}_part*.json"))
    if parts:
        return parts
    return []


def _load_deck_raw(deck_id: str, decks_dir: Path | None = None) -> dict[str, Any]:
    norm_id = deck_id.strip().lower()
    if norm_id not in DECK_IDS:
        raise KeyError(f"Unknown NexScore deck: {norm_id}")
    resolved_dir = (decks_dir or get_decks_dir()).resolve()
    cache_key = (resolved_dir, norm_id)
    cached = _DECK_CACHE.get(cache_key)
    if cached is not None:
        return cached

    files = _find_deck_files(resolved_dir, norm_id)
    if not files:
        raise FileNotFoundError(f"No JSON deck files found for '{norm_id}' in {resolved_dir}")

    part_payloads: list[dict[str, Any]] = []
    for path in files:
        data = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(data, dict):
            raise ValueError(f"Invalid deck payload in {path.name}")
        part_payloads.append(data)

    part_payloads.sort(key=lambda item: int(item.get("part") or 1))
    first = part_payloads[0]
    merged_cards: list[dict[str, Any]] = []
    for part in part_payloads:
        cards = part.get("cards")
        if isinstance(cards, list):
            merged_cards.extend(card for card in cards if isinstance(card, dict))

    deck_obj: dict[str, Any] = {
        "id": norm_id,
        "deck": str(first.get("deck") or norm_id),
        "adultOnly": bool(first.get("adultOnly", False)),
        "ttsReady": bool(first.get("ttsReady", False)),
        "totalParts": int(first.get("totalParts") or len(part_payloads)),
        "partsLoaded": len(part_payloads),
        "cards": merged_cards,
    }
    for extra_key in ("hydration", "sipsAdjusted"):
        if extra_key in first:
            deck_obj[extra_key] = first[extra_key]

    _DECK_CACHE[cache_key] = deck_obj
    return deck_obj


def load_deck(
    deck_id: str,
    *,
    include_adult: bool = True,
    decks_dir: Path | None = None,
) -> dict[str, Any]:
    """Load and merge a canonical NexScore card deck, optionally filtering adult-only cards."""
    raw = deepcopy(_load_deck_raw(deck_id, decks_dir=decks_dir))
    cards = raw["cards"]
    if not include_adult:
        cards = [card for card in cards if not bool(card.get("adultOnly", False))]
        raw["cards"] = cards
    raw["cardCount"] = len(cards)
    return raw


def list_decks(decks_dir: Path | None = None) -> list[dict[str, Any]]:
    """Return summary metadata for all canonical NexScore decks."""
    summaries: list[dict[str, Any]] = []
    for deck_id in DECK_IDS:
        raw = _load_deck_raw(deck_id, decks_dir=decks_dir)
        summaries.append(
            {
                "id": raw["id"],
                "cardCount": len(raw["cards"]),
                "adultOnly": raw["adultOnly"],
                "ttsReady": raw["ttsReady"],
                "parts": raw["partsLoaded"],
                "totalParts": raw["totalParts"],
            }
        )
    return summaries


def read_json_dict(path: Path) -> dict[str, Any]:
    """Read a UTF-8 JSON dict file, returning an empty dict if missing or unreadable."""
    if not path.is_file():
        return {}
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}
    return raw if isinstance(raw, dict) else {}


def write_json_atomic(path: Path, payload: Any) -> None:
    """Atomically write UTF-8 JSON data to ``path`` using temp-file replace."""
    path.parent.mkdir(parents=True, exist_ok=True)
    encoded = json.dumps(payload, indent=2, ensure_ascii=False) + "\n"
    fd, tmp_name = tempfile.mkstemp(dir=path.parent, prefix=".nexscore-", suffix=".tmp")
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(encoded)
        os.replace(tmp_path, path)
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise
