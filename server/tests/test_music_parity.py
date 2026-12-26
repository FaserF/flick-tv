# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for Wave 2 Music 1:1 parity server routes (podcasts + music parity)."""

from __future__ import annotations

from types import SimpleNamespace

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.media_hub.routes_music_parity import build_music_parity_router
from server.media_hub.routes_podcasts import (
    build_podcasts_router,
    export_opml,
    parse_opml,
    parse_podcast_feed_xml,
)


class _FakeCache:
    async def get_liked_and_frequent(self) -> dict:
        return {
            "liked": [
                {"id": "t1", "title": "One More Time", "artist": "Daft Punk", "duration_s": 320, "popularity": 95, "tags": "electronic upbeat"},
                {"id": "t2", "title": "Nightcall", "artist": "Kavinsky", "duration_s": 258, "popularity": 60, "tags": "synthwave chill"},
                {"id": "t3", "title": "Deep Cut Gem", "artist": "Justice", "duration_s": 210, "popularity": 10, "tags": "electronic focus"},
            ],
            "frequent": [],
        }


class _FakeStats:
    def summary(self, _range: str) -> dict:
        return {"top_tracks": []}


class _FakeFilter:
    def filter_tracks(self, tracks: list[dict]) -> list[dict]:
        return tracks


class _FakeCatalog:
    async def search(self, query: str) -> list[dict]:
        if "official video" in query:
            return [
                {
                    "id": "vid-1",
                    "title": "One More Time (Official Video)",
                    "artist": "Daft Punk",
                    "duration_s": 322,
                    "stream_url": "https://cdn.example.org/video.mp4",
                }
            ]
        return []


def _make_client(tmp_path, monkeypatch: pytest.MonkeyPatch) -> TestClient:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    app = FastAPI()
    state = SimpleNamespace(
        cache=_FakeCache(),
        listening_stats=_FakeStats(),
        content_filter=_FakeFilter(),
        catalog=_FakeCatalog(),
    )
    app.include_router(build_podcasts_router(lambda: {"user_id": "u1"}))
    app.include_router(build_music_parity_router(state, lambda: {"user_id": "u1"}))
    return TestClient(app)


def test_podcast_rss_atom_and_opml_roundtrip() -> None:
    rss = """<?xml version="1.0" encoding="UTF-8"?>
    <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
      <channel>
        <title>Show A</title>
        <description>Desc</description>
        <itunes:image href="https://cdn.example.org/show.png"/>
        <item>
          <guid>g1</guid>
          <title>Ep 1</title>
          <enclosure url="https://cdn.example.org/ep1.mp3" type="audio/mpeg"/>
          <itunes:duration>01:02:03</itunes:duration>
        </item>
      </channel>
    </rss>"""
    parsed = parse_podcast_feed_xml(rss, "https://cdn.example.org/rss.xml")
    assert parsed["title"] == "Show A"
    assert len(parsed["episodes"]) == 1
    assert parsed["episodes"][0]["duration_s"] == 3723

    atom = """<?xml version="1.0" encoding="UTF-8"?>
    <feed xmlns="http://www.w3.org/2005/Atom">
      <title>Atom Show</title>
      <entry>
        <id>a1</id>
        <title>Atom Ep</title>
        <link rel="enclosure" type="audio/mpeg" href="https://cdn.example.org/a1.mp3"/>
      </entry>
    </feed>"""
    atom_parsed = parse_podcast_feed_xml(atom, "https://cdn.example.org/atom.xml")
    assert atom_parsed["title"] == "Atom Show"
    assert atom_parsed["episodes"][0]["id"] == "a1"

    xml_out = export_opml([{"title": "Show A", "feed_url": "https://cdn.example.org/rss.xml"}])
    subs = parse_opml(xml_out)
    assert len(subs) == 1
    assert subs[0]["feed_url"] == "https://cdn.example.org/rss.xml"


def test_podcast_routes_ssrf_and_crud(tmp_path, monkeypatch: pytest.MonkeyPatch) -> None:
    client = _make_client(tmp_path, monkeypatch)

    # SSRF / non-HTTPS rejected
    bad = client.get("/api/v1/podcasts/feed", params={"url": "http://127.0.0.1/feed.xml"})
    assert bad.status_code == 400
    private_host = ".".join(("192", "168", "1", "5"))
    bad_priv = client.get("/api/v1/podcasts/feed", params={"url": f"https://{private_host}/feed.xml"})
    assert bad_priv.status_code == 400

    # Subscriptions CRUD
    add = client.post(
        "/api/v1/podcasts/subscriptions",
        json={"feed_url": "https://feeds.example.org/tech.xml", "title": "Tech"},
    )
    assert add.status_code == 200
    assert len(add.json()["subscriptions"]) == 1

    yt_sub = client.post(
        "/api/v1/podcasts/subscriptions",
        json={"feed_url": "ytmusic:playlist:PL42", "title": "YT Pod"},
    )
    assert yt_sub.status_code == 200

    # Progress sync auto-completes at >= 95%
    prog = client.post(
        "/api/v1/podcasts/progress",
        json={"episode_id": "ep1", "position_ms": 96_000, "duration_ms": 100_000},
    )
    assert prog.status_code == 200
    assert prog.json()["completed"] is True

    # OPML export + import
    exported = client.get("/api/v1/podcasts/opml/export")
    assert exported.status_code == 200
    assert "feeds.example.org/tech.xml" in exported.text

    imported = client.post("/api/v1/podcasts/opml/import", json={"opml": exported.text})
    assert imported.status_code == 200
    assert imported.json()["imported"] == 1


def test_music_parity_routes(tmp_path, monkeypatch: pytest.MonkeyPatch) -> None:
    client = _make_client(tmp_path, monkeypatch)

    samples = client.get("/api/v1/music/samples", params={"limit": 5})
    assert samples.status_code == 200
    assert len(samples.json()["samples"]) == 3
    assert samples.json()["samples"][0]["sample_duration_s"] >= 10

    familiar = client.get(
        "/api/v1/music/radio-tuner",
        params={"seeds": "Daft Punk", "variety": "familiar", "limit": 5},
    )
    assert familiar.status_code == 200
    assert familiar.json()["tracks"][0]["id"] == "t1"

    discover = client.get(
        "/api/v1/music/radio-tuner",
        params={"seeds": "Daft Punk", "variety": "discover", "mood": "chill", "limit": 5},
    )
    assert discover.status_code == 200
    assert discover.json()["tracks"][0]["id"] == "t2"

    deep = client.get(
        "/api/v1/music/radio-tuner",
        params={"seeds": "Daft Punk", "variety": "deep_cuts", "limit": 5},
    )
    assert deep.status_code == 200
    assert deep.json()["tracks"][0]["id"] == "t3"

    vc = client.get(
        "/api/v1/music/video-counterpart",
        params={"title": "One More Time", "artist": "Daft Punk", "duration_s": 320, "track_id": "t1"},
    )
    assert vc.status_code == 200
    assert vc.json()["found"] is True
    assert vc.json()["offset_ms"] == 2000

    rel = client.get(
        "/api/v1/music/related",
        params={"title": "One More Time", "artist": "Daft Punk", "album": "Discovery", "track_id": "t1"},
    )
    assert rel.status_code == 200
    assert all(t["id"] != "t1" for t in rel.json()["similar_tracks"])
    assert rel.json()["credits"]["album"] == "Discovery"
