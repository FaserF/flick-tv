"""Unit tests verifying Wave-2 legacy jarvis-hub route parity and gateway forwarding."""

from __future__ import annotations

import os

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

from server.gateway import resolve_upstream
from server.hermes_hub.main import create_app

EXPECTED_LEGACY_ROUTES: tuple[tuple[str, str], ...] = (
    ("POST", "/api/v1/automations/import-automation"),
    ("GET", "/api/v1/media/state"),
    ("POST", "/api/v1/media/command"),
    ("GET", "/api/v1/media/devices"),
    ("GET", "/api/v1/hermes_music/catalog"),
    ("POST", "/api/v1/hermes_music/resolve-audio"),
    ("POST", "/api/v1/hermes_music/lyrics"),
    ("POST", "/api/v1/hermes_music/ai-mix"),
    ("GET", "/api/v1/hermes_music/radio/search"),
    ("POST", "/api/v1/hermes_music/radio/favorites"),
    ("POST", "/api/v1/hermes_music/recap/event"),
    ("GET", "/api/v1/hermes_music/recap"),
    ("GET", "/api/music/stream/{track_id}"),
    ("GET", "/api/v1/hermes_music/stream-cache"),
    ("DELETE", "/api/v1/hermes_music/stream-cache"),
    ("POST", "/api/mcp/music"),
    ("GET", "/api/music/status"),
    ("POST", "/api/music/shuffle"),
    ("POST", "/api/music/vibe"),
    ("GET", "/api/v1/hermes_music/extensions/discover"),
    ("POST", "/api/v1/hermes_music/extensions/install-github"),
    ("POST", "/api/v1/hermes_music/extensions/check-updates"),
    ("POST", "/api/v1/hermes_music/extensions/update-all"),
    ("GET", "/api/v1/hermes_music/extensions"),
    ("POST", "/api/v1/hermes_music/extensions/install"),
    ("PATCH", "/api/v1/hermes_music/extensions/{ext_id}"),
    ("POST", "/api/v1/hermes_music/extensions/order"),
    ("DELETE", "/api/v1/hermes_music/extensions/{ext_id}"),
    ("GET", "/api/v1/hermes_music/extensions/repos"),
    ("POST", "/api/v1/hermes_music/extensions/repos"),
    ("DELETE", "/api/v1/hermes_music/extensions/repos"),
    ("POST", "/api/v1/hermes_music/extensions/{ext_id}/page"),
    ("GET", "/api/music/cache/plan"),
    ("POST", "/api/music/track/check"),
    ("GET", "/api/music/dsp/scenes"),
    ("POST", "/api/music/dj/session"),
    ("POST", "/api/music/extensions/journal"),
    ("GET", "/api/music/extensions/journal"),
    ("POST", "/api/music/backup/export"),
    ("POST", "/api/music/backup/import"),
    ("GET", "/api/v1/hermes_music/settings"),
    ("PATCH", "/api/v1/hermes_music/settings"),
    ("GET", "/api/v1/hermes_music/downloads"),
    ("POST", "/api/v1/hermes_music/downloads"),
    ("GET", "/api/v1/hermes_music/downloads/{item_id}/file"),
    ("DELETE", "/api/v1/hermes_music/downloads/{item_id}"),
    ("POST", "/api/music/tv/pair/create"),
    ("POST", "/api/music/tv/pair/confirm"),
    ("GET", "/api/music/tv/devices"),
    ("POST", "/api/music/tv/cast"),
    ("POST", "/api/music/sync/state"),
    ("GET", "/api/v1/chats/threads"),
)


def test_all_legacy_routes_registered() -> None:
    app = create_app()
    registered: set[tuple[str, str]] = set()
    for res in app.router.resources():
        info = res.get_info()
        path = info.get("path") or info.get("formatter") or ""
        for route in res:
            if route.method in ("GET", "POST", "PUT", "PATCH", "DELETE"):
                registered.add((route.method, path))
    missing = [r for r in EXPECTED_LEGACY_ROUTES if r not in registered]
    assert missing == [], f"Missing routes: {missing}"


def test_gateway_forwards_music_and_legacy_to_hermes_hub() -> None:
    media = "http://127.0.0.1:8199"
    hermes = "http://127.0.0.1:8091"
    for path in (
        "/api/music/status",
        "/api/music/stream/abc123",
        "/api/mcp/music",
        "/api/v1/hermes_music/catalog",
        "/api/v1/media/state",
        "/api/v1/media/command",
        "/api/v1/automations/import-automation",
        "/api/v1/chats/threads",
    ):
        assert resolve_upstream(path, media, hermes) == ("hermes_hub", hermes)
