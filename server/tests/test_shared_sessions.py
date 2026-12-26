# SPDX-License-Identifier: GPL-3.0-only
"""Tests for zero-account shared sessions engine and REST/WebSocket routes."""

from __future__ import annotations

import time
from types import SimpleNamespace

from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.media_hub.routes_shared_sessions import build_shared_sessions_router
from server.media_hub.shared_sessions import SharedSessionManager


def _make_app(*, audio: object | None = None, extensions: object | None = None) -> tuple[FastAPI, TestClient]:
    app = FastAPI()
    state = SimpleNamespace(
        shared_sessions=SharedSessionManager(),
        audio=audio,
        extensions=extensions,
    )
    app.include_router(
        build_shared_sessions_router(
            state,
            lambda: {"user_id": "host-1", "display_name": "Host User"},
        )
    )
    return app, TestClient(app)


def _create_session(client: TestClient, **overrides: object) -> dict:
    payload = {"title": "Friday Mix", "config": {}}
    payload.update(overrides)
    res = client.post("/api/v1/sessions", json=payload)
    assert res.status_code == 200, res.text
    return res.json()


def _join(client: TestClient, share_token: str, name: str, password: str | None = None) -> dict:
    body: dict[str, object] = {"display_name": name}
    if password is not None:
        body["password"] = password
    res = client.post(f"/api/v1/sessions/join/{share_token}", json=body)
    assert res.status_code == 200, res.text
    return res.json()


def test_password_max_participants_knock_and_kick() -> None:
    _, client = _make_app()
    sess = _create_session(
        client,
        password="secret",
        config={"max_participants": 2, "knock_to_join": True, "app_kind": "cinema", "playback_mode": "synced"},
    )
    sid = sess["sessionId"]
    tok = sess["shareToken"]
    assert sess["passwordRequired"] is True
    assert "password_hash" not in sess and "password_salt" not in sess

    preview = client.get(f"/api/v1/sessions/join/{tok}").json()
    assert preview["passwordRequired"] is True
    assert preview["knockToJoin"] is True
    assert preview["active"] is True
    assert preview["maxParticipants"] == 2

    bad_pw = client.post(f"/api/v1/sessions/join/{tok}", json={"display_name": "Eve", "password": "wrong"})
    assert bad_pw.status_code == 403

    alice = _join(client, tok, "Alice", password="secret")
    assert alice["status"] == "pending"
    bob = _join(client, tok, "Bob", password="secret")
    assert bob["status"] == "pending"

    full = client.post(f"/api/v1/sessions/join/{tok}", json={"display_name": "Carol", "password": "secret"})
    assert full.status_code == 403

    # Pending guest cannot mutate before approval.
    blocked = client.post(
        f"/api/v1/sessions/live/{tok}/queue/add",
        json={"title": "Track 1"},
        headers={"X-Session-Guest-Token": alice["guestToken"]},
    )
    assert blocked.status_code == 403

    appr = client.post(f"/api/v1/sessions/{sid}/guests/{alice['guestId']}/approve")
    assert appr.status_code == 200
    assert appr.json()["guest"]["status"] == "active"

    ok = client.post(
        f"/api/v1/sessions/live/{tok}/queue/add",
        json={"title": "Track 1", "artist": "Artist"},
        headers={"X-Session-Guest-Token": alice["guestToken"]},
    )
    assert ok.status_code == 200
    assert "serverTimestampMs" in ok.json()["session"]

    # Kick immediately revokes guest token.
    kicked = client.post(f"/api/v1/sessions/{sid}/guests/{alice['guestId']}/kick")
    assert kicked.status_code == 200
    revoked = client.post(
        f"/api/v1/sessions/live/{tok}/queue/add",
        json={"title": "Track 2"},
        headers={"X-Session-Guest-Token": alice["guestToken"]},
    )
    assert revoked.status_code == 401


def test_rotate_link_delete_and_idle_ttl() -> None:
    _, client = _make_app()
    sess = _create_session(client)
    sid = sess["sessionId"]
    old_tok = sess["shareToken"]

    rot = client.post(f"/api/v1/sessions/{sid}/rotate-link")
    assert rot.status_code == 200
    new_tok = rot.json()["shareToken"]
    assert new_tok != old_tok

    assert client.get(f"/api/v1/sessions/join/{old_tok}").status_code in (404, 410)
    assert client.get(f"/api/v1/sessions/join/{new_tok}").status_code == 200

    deleted = client.delete(f"/api/v1/sessions/{sid}")
    assert deleted.status_code == 200
    assert client.get(f"/api/v1/sessions/join/{new_tok}").status_code in (404, 410)
    assert client.get(f"/api/v1/sessions/live/{new_tok}").status_code in (404, 410)

    # Idle TTL expiry cleanup
    sess2 = _create_session(client, config={"idle_ttl_minutes": 1})
    assert client.get(f"/api/v1/sessions/{sess2['sessionId']}").json()["sessionId"] == sess2["sessionId"]
    direct_mgr = SharedSessionManager()
    direct_sess = direct_mgr.create_session(
        host_user_id="h",
        host_display_name="H",
        title="TTL",
        config={"idle_ttl_minutes": 1},
    )
    direct_sess.last_activity_at = time.time() - 120
    assert direct_mgr.cleanup_expired() == 1


def test_granular_permissions_and_overrides() -> None:
    _, client = _make_app()
    sess = _create_session(client)
    sid = sess["sessionId"]
    tok = sess["shareToken"]

    alice = _join(client, tok, "Alice")
    bob = _join(client, tok, "Bob")
    a_hdr = {"X-Session-Guest-Token": alice["guestToken"]}
    b_hdr = {"X-Session-Guest-Token": bob["guestToken"]}

    assert client.post(f"/api/v1/sessions/live/{tok}/queue/add", json={"title": "A1"}, headers=a_hdr).status_code == 200
    assert client.post(f"/api/v1/sessions/live/{tok}/queue/add", json={"title": "B1"}, headers=b_hdr).status_code == 200

    # Default: queue_remove_own=True, queue_remove_any=False, reorder/play_pause/skip=False
    assert client.delete(f"/api/v1/sessions/live/{tok}/queue/0", headers=b_hdr).status_code == 403
    assert client.post(
        f"/api/v1/sessions/live/{tok}/queue/reorder", json={"from_index": 0, "to_index": 1}, headers=a_hdr
    ).status_code == 403
    assert client.post(f"/api/v1/sessions/live/{tok}/playback", json={"action": "play"}, headers=a_hdr).status_code == 403
    assert client.post(f"/api/v1/sessions/live/{tok}/playback", json={"action": "skip"}, headers=a_hdr).status_code == 403

    # Grant Bob remove_any, reorder, play_pause, skip; revoke Alice queue_add.
    client.patch(
        f"/api/v1/sessions/{sid}/guests/{bob['guestId']}/permissions",
        json={
            "permissions": {
                "queue_remove_any": True,
                "queue_reorder": True,
                "playback_play_pause": True,
                "playback_skip": True,
            }
        },
    )
    client.patch(
        f"/api/v1/sessions/{sid}/guests/{alice['guestId']}/permissions",
        json={"permissions": {"queue_add": False}},
    )

    assert client.post(f"/api/v1/sessions/live/{tok}/queue/add", json={"title": "A2"}, headers=a_hdr).status_code == 403
    assert client.post(
        f"/api/v1/sessions/live/{tok}/queue/reorder", json={"from_index": 0, "to_index": 1}, headers=b_hdr
    ).status_code == 200
    assert client.post(f"/api/v1/sessions/live/{tok}/playback", json={"action": "play"}, headers=b_hdr).status_code == 200
    assert client.post(f"/api/v1/sessions/live/{tok}/playback", json={"action": "skip"}, headers=b_hdr).status_code == 200
    assert client.delete(f"/api/v1/sessions/live/{tok}/queue/0", headers=b_hdr).status_code == 200

    # Alice can still remove her own item when re-added.
    client.patch(
        f"/api/v1/sessions/{sid}/guests/{alice['guestId']}/permissions",
        json={"permissions": {"queue_add": True}},
    )
    assert client.post(f"/api/v1/sessions/live/{tok}/queue/add", json={"title": "A3"}, headers=a_hdr).status_code == 200
    assert client.delete(f"/api/v1/sessions/live/{tok}/queue/0", headers=a_hdr).status_code == 200


def test_round_robin_vs_fifo_queue() -> None:
    _, client = _make_app()
    rr_tok = _create_session(client, config={"queue_mode": "round_robin", "guest_rate_limit_per_min": 20})["shareToken"]
    alice = _join(client, rr_tok, "Alice")
    bob = _join(client, rr_tok, "Bob")
    a_hdr = {"X-Session-Guest-Token": alice["guestToken"]}
    b_hdr = {"X-Session-Guest-Token": bob["guestToken"]}

    for title in ("A1", "A2", "A3"):
        client.post(f"/api/v1/sessions/live/{rr_tok}/queue/add", json={"title": title}, headers=a_hdr)
    client.post(f"/api/v1/sessions/live/{rr_tok}/queue/add", json={"title": "B1"}, headers=b_hdr)
    client.post(f"/api/v1/sessions/live/{rr_tok}/queue/add", json={"title": "B2"}, headers=b_hdr)

    rr_titles = [item["title"] for item in client.get(f"/api/v1/sessions/live/{rr_tok}").json()["queue"]]
    assert rr_titles == ["A1", "B1", "A2", "B2", "A3"]

    fifo_tok = _create_session(client, config={"queue_mode": "fifo", "guest_rate_limit_per_min": 20})["shareToken"]
    fa = _join(client, fifo_tok, "Alice")
    fb = _join(client, fifo_tok, "Bob")
    for title in ("A1", "A2"):
        client.post(
            f"/api/v1/sessions/live/{fifo_tok}/queue/add",
            json={"title": title},
            headers={"X-Session-Guest-Token": fa["guestToken"]},
        )
    client.post(
        f"/api/v1/sessions/live/{fifo_tok}/queue/add",
        json={"title": "B1"},
        headers={"X-Session-Guest-Token": fb["guestToken"]},
    )
    fifo_titles = [item["title"] for item in client.get(f"/api/v1/sessions/live/{fifo_tok}").json()["queue"]]
    assert fifo_titles == ["A1", "A2", "B1"]


def test_rate_limit_vote_to_skip_and_reactions() -> None:
    _, client = _make_app()
    tok = _create_session(
        client,
        config={"guest_rate_limit_per_min": 2, "vote_to_skip_threshold": 0.5},
    )["shareToken"]
    g1 = _join(client, tok, "G1")
    g2 = _join(client, tok, "G2")
    g3 = _join(client, tok, "G3")
    h1 = {"X-Session-Guest-Token": g1["guestToken"]}
    h2 = {"X-Session-Guest-Token": g2["guestToken"]}
    h3 = {"X-Session-Guest-Token": g3["guestToken"]}

    assert client.post(f"/api/v1/sessions/live/{tok}/queue/add", json={"title": "T1"}, headers=h1).status_code == 200
    assert client.post(f"/api/v1/sessions/live/{tok}/queue/add", json={"title": "T2"}, headers=h1).status_code == 200
    # Third action within a minute hits sliding-window limiter.
    assert client.post(f"/api/v1/sessions/live/{tok}/queue/add", json={"title": "T3"}, headers=h1).status_code == 429

    # 1/3 < 0.5 -> not skipped; duplicate vote does not advance; 2/3 >= 0.5 -> skipped!
    v1 = client.post(f"/api/v1/sessions/live/{tok}/vote-skip", headers=h1).json()
    assert v1["skipped"] is False and v1["votes"] == 1
    v1_dup = client.post(f"/api/v1/sessions/live/{tok}/vote-skip", headers=h1).json()
    assert v1_dup["skipped"] is False and v1_dup["votes"] == 1
    v2 = client.post(f"/api/v1/sessions/live/{tok}/vote-skip", headers=h2).json()
    assert v2["skipped"] is True
    assert v2["session"]["nowPlaying"]["title"] == "T1"
    assert v2["session"]["skipVotes"] == 0

    react = client.post(f"/api/v1/sessions/live/{tok}/react", json={"emoji": "🔥"}, headers=h3)
    assert react.status_code == 200
    assert react.json()["reaction"]["emoji"] == "🔥"


def test_scoped_guest_search_and_websocket() -> None:
    fake_ext = SimpleNamespace(
        call_additive=lambda hook, payload: [
            {
                "extension_id": "test.music",
                "result": {"items": [{"title": "Found Song", "artist": "Tester", "uri": "track:1"}]},
            }
        ]
        if hook == "search"
        else []
    )
    _, client = _make_app(extensions=fake_ext)
    sess = _create_session(client)
    sid = sess["sessionId"]
    tok = sess["shareToken"]
    guest = _join(client, tok, "Listener")
    hdr = {"X-Session-Guest-Token": guest["guestToken"]}

    assert client.get(f"/api/v1/sessions/live/{tok}/search?q=song").status_code == 401
    assert client.get(f"/api/v1/sessions/live/{tok}/search?q=song", headers={"X-Session-Guest-Token": "bad"}).status_code == 401

    ok = client.get(f"/api/v1/sessions/live/{tok}/search?q=song", headers=hdr)
    assert ok.status_code == 200
    assert ok.json()["items"][0]["title"] == "Found Song"

    client.patch(
        f"/api/v1/sessions/{sid}/guests/{guest['guestId']}/permissions",
        json={"permissions": {"queue_add": False}},
    )
    assert client.get(f"/api/v1/sessions/live/{tok}/search?q=song", headers=hdr).status_code == 403

    # Graceful empty fallback when neither state.audio nor state.extensions provides search.
    _, bare_client = _make_app()
    bare_tok = _create_session(bare_client)["shareToken"]
    bare_g = _join(bare_client, bare_tok, "Bare")
    empty = bare_client.get(
        f"/api/v1/sessions/live/{bare_tok}/search?q=anything",
        headers={"X-Session-Guest-Token": bare_g["guestToken"]},
    )
    assert empty.status_code == 200 and empty.json()["items"] == []

    # WebSocket receives initial state and live updates.
    with client.websocket_connect(f"/api/ws/sessions/{tok}") as ws:
        init_msg = ws.receive_json()
        assert init_msg["type"] == "state"
        assert init_msg["session"]["title"] == "Friday Mix"
