"""Unit tests for the unified Smart Home Launcher gateway routing and privacy hygiene."""

from __future__ import annotations

import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from server.gateway import get_feature_flags, resolve_upstream


def test_resolve_upstream_routes_media_and_hermes() -> None:
    media = "http://127.0.0.1:8199"
    hermes = "http://127.0.0.1:8091"

    assert resolve_upstream("/api/media/home", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/playback/state", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/extensions/list", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/cast/peers", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/together/rooms", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/backups/list", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/ws/playback", media, hermes) == ("media_hub", media)

    assert resolve_upstream("/api/hermes/chat", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/agents/list", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/conductor/status", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/a2a/agent", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/webhook/telegram", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/updates/check", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/topology/graph", media, hermes) == ("hermes_hub", hermes)
    assert resolve_upstream("/api/calls/start", media, hermes) == ("hermes_hub", hermes)


def test_feature_flags_default_safe_opt_in() -> None:
    saved = {k: os.environ.pop(k, None) for k in (
        "HUB_ENABLE_MEDIA", "HUB_ENABLE_HERMES", "HUB_ENABLE_WEBHOOKS",
        "HUB_ENABLE_CALLS", "HUB_ENABLE_FINANCE", "HUB_ENABLE_OCR", "HUB_ENABLE_SHOP",
    )}
    try:
        flags = get_feature_flags()
        assert flags["media"] is True
        assert flags["hermes"] is True
        assert flags["webhooks"] is True
        assert flags["calls"] is True
        assert flags["finance"] is False
        assert flags["ocr"] is False
        assert flags["shop"] is False
    finally:
        for k, v in saved.items():
            if v is not None:
                os.environ[k] = v


def test_server_has_no_private_hostnames_or_domains() -> None:
    pat = re.compile(r"fabiseitz\.de|oracle-vm|dell-worker|fabian-pc|latitude-worker|FaserF/Jarvis", re.IGNORECASE)
    hits: list[str] = []
    for fp in (ROOT / "server").rglob("*.py"):
        if fp.name == "test_gateway.py":
            continue
        txt = fp.read_text(encoding="utf-8", errors="ignore")
        if pat.search(txt):
            hits.append(str(fp.relative_to(ROOT)))
    assert hits == [], f"Private tokens found in public server/: {hits}"
