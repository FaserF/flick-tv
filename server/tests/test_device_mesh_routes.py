# SPDX-License-Identifier: GPL-3.0-only
"""Tests for unified /api/v1/mesh/* REST bridge routes."""

from __future__ import annotations

from types import SimpleNamespace

from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.media_hub.routes_device_mesh import build_device_mesh_router


def _make_client() -> TestClient:
    app = FastAPI()
    state = SimpleNamespace(playback_hub=None, handoff_hub=None)
    app.include_router(build_device_mesh_router(state, lambda: {"user": "tester"}))
    return TestClient(app)


def test_mesh_devices_clipboard_and_together_lifecycle() -> None:
    client = _make_client()
    r = client.get("/api/v1/mesh/devices")
    assert r.status_code == 200
    assert r.json()["ok"] is True

    c1 = client.post("/api/v1/mesh/clipboard", json={"text": "https://example.com"})
    assert c1.status_code == 200 and c1.json()["ok"] is True
    c2 = client.post("/api/v1/mesh/clipboard", json={"text": "https://example.com"})
    assert c2.status_code == 200
    assert len(client.get("/api/v1/mesh/devices").json()["clipboard"]) == 1

    tr = client.post("/api/v1/mesh/together", json={"action": "create", "room_id": "R42", "kind": "music_audio", "item_id": "t1", "title": "Song", "position_ms": 5000})
    assert tr.status_code == 200
    assert tr.json()["room"]["roomId"] == "R42"
    assert len(client.get("/api/v1/mesh/devices").json()["togetherRooms"]) == 1

    leave = client.post("/api/v1/mesh/together", json={"action": "leave", "room_id": "R42"})
    assert leave.status_code == 200 and leave.json()["room"] is None
