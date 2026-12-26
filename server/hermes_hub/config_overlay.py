"""Optional personal/instance profile overlay loader keeping core Hub configuration 100% generic."""

from __future__ import annotations

import json
import os
from functools import lru_cache
from typing import Any

_ROOT = os.path.dirname(os.path.dirname(__file__))
OVERLAY_PATH = os.path.join(_ROOT, "personal", "instance_defaults.json")


@lru_cache(maxsize=1)
def _load_overlay() -> dict[str, Any]:
    if os.path.isfile(OVERLAY_PATH):
        try:
            with open(OVERLAY_PATH, encoding="utf-8") as f:
                raw = json.load(f)
                if isinstance(raw, dict):
                    return raw
        except (OSError, ValueError):
            pass
    return {}


def env_or_overlay(env_name: str, overlay_key: str, generic_default: Any = "") -> Any:
    """Resolve configuration prioritizing explicit env var, then personal/ overlay, then generic fallback."""
    val = os.getenv(env_name)
    if val is not None and val.strip() != "":
        return val
    overlay = _load_overlay()
    if overlay_key in overlay:
        return overlay[overlay_key]
    return generic_default
