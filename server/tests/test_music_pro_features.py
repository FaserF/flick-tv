# SPDX-License-Identifier: GPL-3.0-only
"""Comprehensive tests for PixelMusic parity modules & Bitwarden-grade revision sync."""

from __future__ import annotations

import asyncio
from pathlib import Path
from types import SimpleNamespace

from server.gateway import resolve_upstream
from server.media_hub import title_matcher
from server.media_hub.listening_stats import ListeningStatsService, time_of_day_greeting
from server.media_hub.lossless_sources import decrypt_saavn_url
from server.media_hub.lyrics_aggregator import (
    LyricLine,
    LyricsBundle,
    LyricsOffsetStore,
    LyricSyllable,
    select_best_lyrics,
)
from server.media_hub.lyrics_romanize import romanize
from server.media_hub.lyrics_sources import export_lrc, parse_lrc, parse_yrc
from server.media_hub.outbox import OutboxStore, apply_outbox_batch
from server.media_hub.queue_history import (
    ContentFilterStore,
    QueueHistoryStore,
    SleepTimerStore,
    export_m3u,
    parse_m3u,
)
from server.media_hub.scrobbler import (
    ScrobbleQueue,
    ScrobbleTrack,
    should_scrobble,
    sign_lastfm_params,
)
from server.media_hub.source_waterfall import SourceCandidate, resolve_stream_waterfall
from server.media_hub.sync_revision import SyncRevisionTracker


def test_title_matcher_accepts_and_rejects() -> None:
    ok = title_matcher.evaluate("On & On (Official Video)", "Cartoon, Daniel Levi", 208, "On & On", "Cartoon", 207.5)
    assert ok.accepted is True
    assert ok.reason == "matched"

    bad_dur = title_matcher.evaluate("On & On", "Cartoon", 208, "On & On", "Cartoon", 240)
    assert bad_dur.accepted is False
    assert bad_dur.reason == "duration_mismatch"

    bad_ver = title_matcher.evaluate("On & On", "Cartoon", 208, "On & On (Remix)", "Cartoon", 208)
    assert bad_ver.accepted is False
    assert bad_ver.reason == "version_tag_mismatch"


def test_waterfall_prioritizes_monochrome_lossless() -> None:
    cands = [
        SourceCandidate(tier="jiosaavn_aac", provider="jiosaavn", stream_url="https://ex/a.mp4", codec="aac", bitrate_kbps=320),
        SourceCandidate(tier="monochrome_lossless", provider="monochrome", stream_url="https://ex/a.flac", codec="flac", bitrate_kbps=1411, lossless=True),
    ]
    picked = resolve_stream_waterfall(cands, prefer_lossless=True)
    assert picked is not None
    assert picked.provider == "monochrome"
    assert picked.lossless is True


def test_saavn_decrypt_invalid_returns_empty() -> None:
    assert decrypt_saavn_url("") == ""
    assert decrypt_saavn_url("not-base64!!!") == ""


def test_offline_romanizer_all_scripts() -> None:
    assert romanize("Hello world") == ""
    assert romanize("नमस्ते") != ""
    assert romanize("ਸਤਿ") != ""
    assert romanize("안녕하세요") == "annyeonghaseyo"
    assert romanize("こんにちは") == "konnichiha"
    assert romanize("Привет") == "Privet"
    assert romanize("αβγ") == "avg"


def test_lrc_and_yrc_parse_export() -> None:
    lrc = "[00:01.00]<00:01.00>Hi <00:01.50>friend\n[00:05.00]Second line"
    lines = parse_lrc(lrc)
    assert len(lines) == 2
    assert len(lines[0]["syllables"]) == 2
    out = export_lrc(lines, title="Demo", artist="Tester", offset_ms=150)
    assert "[ti:Demo]" in out
    assert "[offset:150]" in out
    assert "[00:01.00]Hi friend" in out

    yrc_lines = parse_yrc("[1000,1500](1000,500,0)Hey (1500,500,0)you")
    assert len(yrc_lines) == 1
    assert len(yrc_lines[0]["syllables"]) == 2


def test_lyrics_offset_store_persists(tmp_path: Path) -> None:
    store = LyricsOffsetStore(tmp_path)
    assert store.set_offset("t1", 99_999) == 10_000
    store.set_custom_lrc("t1", "[00:01.00]Custom")
    reloaded = LyricsOffsetStore(tmp_path)
    assert reloaded.get_offset("t1") == 10_000
    assert "Custom" in reloaded.get_custom_lrc("t1")

    best = select_best_lyrics(
        [
            LyricsBundle("t1", "plain", lines=[LyricLine(0, 1000, "a")]),
            LyricsBundle("t1", "rich", lines=[LyricLine(0, 1000, "a", syllables=[LyricSyllable("a", 0, 500)])]),
        ],
        offset_ms=120,
    )
    assert best is not None and best.provider == "rich" and best.offset_ms == 120


def test_listening_stats_and_mixes(tmp_path: Path) -> None:
    svc = ListeningStatsService(tmp_path)
    svc.record(track_id="t1", title="Song A", artist="Art 1", listened_sec=200)
    svc.record(track_id="t1", title="Song A", artist="Art 1", listened_sec=180)
    svc.record(track_id="t2", title="Song B", artist="Art 2", listened_sec=120)
    summary = svc.summary("30d")
    assert summary["play_count"] == 3
    assert summary["total_seconds"] == 500.0
    assert summary["top_tracks"][0]["id"] == "t1"
    mixes = svc.build_mixes(liked_tracks=[{"id": "t3", "title": "Song C", "artist": "Art 3"}])
    assert mixes["greeting"] == time_of_day_greeting()
    assert len(mixes["your_mix"]) == 3


def test_queue_history_content_filter_sleep_and_m3u(tmp_path: Path) -> None:
    qh = QueueHistoryStore(tmp_path)
    assert qh.record_replaced("u1", [{"id": "1"}]) is None
    qh.record_replaced("u1", [{"id": "a"}, {"id": "b"}, {"id": "c"}], context_title="First")
    qh.record_replaced("u1", [{"id": "a"}, {"id": "b"}, {"id": "d"}], context_title="Deduped")
    saved = qh.list_saved("u1")
    assert len(saved) == 1
    assert saved[0]["context_title"] == "Deduped"
    qh.push_undo("u1", [{"id": "old"}])
    assert qh.pop_undo("u1") == [{"id": "old"}]

    cf = ContentFilterStore(tmp_path)
    cf.update(filtered_words=["nightcore"], pure_music_mode=True)
    assert cf.should_block({"title": "Track (Official Video)"}) is True
    assert cf.should_block({"title": "Track Nightcore"}) is True
    assert cf.should_block({"title": "Track", "artist": "Artist"}) is False

    st = SleepTimerStore()
    assert st.set_timer("u1", "end_of_track")["mode"] == "end_of_track"
    assert st.set_timer("u1", "minutes", 5)["mode"] == "minutes"
    assert st.set_timer("u1", "off")["mode"] == "off"

    tracks = [{"title": "One", "artist": "Alpha", "duration_s": 123, "location": "https://ex/1.flac"}]
    m3u_text = export_m3u(tracks)
    parsed = parse_m3u(m3u_text)
    assert len(parsed) == 1
    assert parsed[0]["title"] == "One" and parsed[0]["artist"] == "Alpha"


def test_lastfm_scrobbler_and_retry_queue(tmp_path: Path) -> None:
    assert should_scrobble(100, 180) is True
    assert should_scrobble(10, 180) is False
    sig = sign_lastfm_params({"method": "track.scrobble", "api_key": "k"}, "secret")
    assert len(sig) == 32
    q = ScrobbleQueue(tmp_path)
    q.enqueue(ScrobbleTrack("Song", "Artist", duration_sec=200))
    assert q.pending_count == 1
    reloaded = ScrobbleQueue(tmp_path)
    assert reloaded.pending_count == 1


def test_sync_revision_and_outbox_batch(tmp_path: Path) -> None:
    rev = SyncRevisionTracker(tmp_path)
    r0 = rev.revision
    outbox_store = OutboxStore(tmp_path)
    fake_state = SimpleNamespace(
        lyrics_offsets=LyricsOffsetStore(tmp_path),
        listening_stats=ListeningStatsService(tmp_path),
        content_filter=ContentFilterStore(tmp_path),
        sleep_timers=SleepTimerStore(),
        sync_revision=rev,
    )
    principal = SimpleNamespace(user_id="u1", role="admin")
    res = asyncio.run(
        apply_outbox_batch(
            fake_state,
            outbox_store,
            principal,
            [
                {"op_id": "op-1", "kind": "lyrics_offset", "track_id": "t1", "offset_ms": 200},
                {"op_id": "op-2", "kind": "stats_record", "title": "Song", "artist": "Art", "listened_sec": 90},
                {"op_id": "op-3", "kind": "content_filter_set", "pure_music_mode": True},
                {"op_id": "op-4", "kind": "sleep_timer_set", "mode": "end_of_track"},
            ],
        )
    )
    assert len(res["accepted"]) == 4
    assert rev.revision == r0 + 1
    # Duplicate batch should be idempotently skipped
    res2 = asyncio.run(
        apply_outbox_batch(fake_state, outbox_store, principal, [{"op_id": "op-1", "kind": "lyrics_offset", "track_id": "t1", "offset_ms": 200}])
    )
    assert res2["skipped_duplicates"] == ["op-1"]


def test_gateway_routes_new_music_pro_prefixes() -> None:
    media = "http://127.0.0.1:8199"
    hermes = "http://127.0.0.1:8091"
    for path in (
        "/api/v1/lyrics",
        "/api/v1/lyrics/search",
        "/api/v1/lyrics/offset",
        "/api/v1/stats",
        "/api/v1/mixes",
        "/api/v1/queue/history",
        "/api/v1/playlists/m3u/export",
        "/api/v1/scrobble/status",
        "/api/v1/sleep-timer",
        "/api/v1/content-filter",
    ):
        svc, _url = resolve_upstream(path, media, hermes)
        assert svc == "media_hub", f"Expected media_hub for {path}, got {svc}"
