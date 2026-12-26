# SPDX-License-Identifier: GPL-3.0-only
"""Loader and runtime helpers for SwitchCraft and ``faserf-packaging-core``."""

from __future__ import annotations

import importlib
import json
import os
import sys
import tempfile
from pathlib import Path
from typing import Any

_REPO_ROOT = Path(__file__).resolve().parents[2]
_FALLBACK_PACKAGING_SRC = _REPO_ROOT.parent / "repo-template" / "packages" / "faserf-packaging-core" / "src"
_DEFAULT_MAX_UPLOAD_MB = 250


def _read_bool(raw: Any, default: bool = False) -> bool:
    if isinstance(raw, bool):
        return raw
    if raw is None:
        return default
    return str(raw).strip().lower() in {"1", "true", "yes", "on"}


def load_packaging_core() -> bool:
    """Ensure ``faserf_packaging`` is importable, falling back to sibling repo-template."""
    try:
        importlib.import_module("faserf_packaging")
        return True
    except ImportError:
        if _FALLBACK_PACKAGING_SRC.is_dir():
            src_str = str(_FALLBACK_PACKAGING_SRC)
            if src_str not in sys.path:
                sys.path.insert(0, src_str)
            try:
                importlib.import_module("faserf_packaging")
                return True
            except ImportError:
                return False
        return False


def is_switchcraft_enabled(state: Any = None) -> bool:
    """Return True when SwitchCraft is enabled via env var or runtime state options."""
    env_val = os.getenv("SWITCHCRAFT_ENABLED")
    if env_val is not None and env_val.strip() != "":
        return _read_bool(env_val, False)
    opts = getattr(state, "options", None) or {}
    prefs = getattr(state, "ui_prefs", None) or {}
    if "switchcraft_enabled" in prefs:
        return _read_bool(prefs.get("switchcraft_enabled"), False)
    return _read_bool(opts.get("switchcraft_enabled"), False)


def get_max_upload_bytes(state: Any = None) -> int:
    """Return configured max upload size in bytes for installer uploads."""
    opts = getattr(state, "options", None) or {}
    raw = os.getenv("SWITCHCRAFT_MAX_UPLOAD_MB") or opts.get("switchcraft_max_upload_mb")
    try:
        mb = int(raw) if raw is not None and str(raw).strip() else _DEFAULT_MAX_UPLOAD_MB
    except ValueError:
        mb = _DEFAULT_MAX_UPLOAD_MB
    return max(1, mb) * 1024 * 1024


def get_switchcraft_data_dir(state: Any = None) -> Path:
    """Return persistent directory ``<DATA_DIR>/switchcraft`` for JSON CRUD stores."""
    raw = getattr(state, "data_dir", None) or os.getenv("DATA_DIR") or "/data"
    return Path(raw) / "switchcraft"


def read_json_list(path: Path) -> list[dict[str, Any]]:
    """Read a UTF-8 JSON list file, returning an empty list if missing or invalid."""
    if not path.is_file():
        return []
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return []
    if not isinstance(raw, list):
        return []
    return [item for item in raw if isinstance(item, dict)]


def write_json_atomic(path: Path, payload: Any) -> None:
    """Atomically write UTF-8 JSON data to ``path`` using temp-file replace."""
    path.parent.mkdir(parents=True, exist_ok=True)
    encoded = json.dumps(payload, indent=2, ensure_ascii=False) + "\n"
    fd, tmp_name = tempfile.mkstemp(dir=path.parent, prefix=".sc-", suffix=".tmp")
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(encoded)
        os.replace(tmp_path, path)
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise
