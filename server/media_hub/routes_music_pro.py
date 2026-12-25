# SPDX-License-Identifier: GPL-3.0-only
"""Music Pro & Bitwarden-style revision sync routes: stats, mixes, queue history, sleep, filter, M3U, scrobble."""

from __future__ import annotations

import os
from typing import Any

from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import PlainTextResponse
from pydantic import BaseModel

from .ai_music_engine import resolve_ai_config
from .auth import AuthPrincipal
from .lyrics_meaning import fetch_song_meaning
from .lyrics_sources import translate_lyrics_batch
from .music_ai_pro import (
    build_replay_summary,
    generate_ai_dj_commentary,
    run_ask_music,
)
from .queue_history import export_m3u, parse_m3u
from .scrobbler import (
    ScrobbleTrack,
    should_scrobble,
    submit_lastfm_now_playing,
    submit_lastfm_scrobble,
    submit_listenbrainz_listen,
    submit_listenbrainz_now_playing,
)


class StatRecordRequest(BaseModel):
    track_id: str = ""
    title: str
    artist: str = ""
    album: str = ""
    artwork: str = ""
    listened_sec: float = 0.0


class SleepTimerRequest(BaseModel):
    mode: str = "off"
    minutes: int = 0


class ContentFilterRequest(BaseModel):
    filtered_words: list[str] | None = None
    pure_music_mode: bool | None = None


class M3uExportRequest(BaseModel):
    name: str = "playlist"
    tracks: list[dict[str, Any]] = []


class M3uImportRequest(BaseModel):
    content: str


class ScrobbleRequest(BaseModel):
    title: str
    artist: str
    album: str = ""
    duration_sec: int = 0
    listened_sec: float = 0.0
    started_at: int = 0


class LyricsTranslateRequest(BaseModel):
    lines: list[str] | list[dict[str, Any]] = []
    target_lang: str = "en"
    source_lang: str = "auto"


class AskMusicRequest(BaseModel):
    prompt: str
    current_track: dict[str, Any] | None = None
    lyrics_lines: list[str] = []
    create_playlist: bool = False


class AiDjCommentaryRequest(BaseModel):
    current_track: dict[str, Any] | None = None
    next_track: dict[str, Any] | None = None
    mood: str = "upbeat"
    persona: str = "warm_radio_host"
    voice: str = "alloy"
    include_tts: bool = True


def _vault_get(vault: Any, key: str) -> str:
    if not vault:
        return ""
    getter = getattr(vault, "get_secret", None)
    if callable(getter):
        try:
            return str(getter(key) or "")
        except Exception:  # noqa: BLE001
            return ""
    if isinstance(vault, dict):
        return str(vault.get(key) or "")
    return ""


def _read_lastfm_creds(state: Any) -> tuple[str, str, str]:
    vault = getattr(state, "vault", None)
    if not vault:
        return "", "", ""
    raw_json = _vault_get(vault, "lastfm")
    if raw_json.startswith("{"):
        import json

        try:
            parsed = json.loads(raw_json)
            if isinstance(parsed, dict):
                return (
                    str(parsed.get("api_key") or ""),
                    str(parsed.get("api_secret") or ""),
                    str(parsed.get("session_key") or ""),
                )
        except ValueError:
            pass
    return (
        _vault_get(vault, "lastfm_api_key"),
        _vault_get(vault, "lastfm_api_secret"),
        _vault_get(vault, "lastfm_session_key"),
    )


def _read_listenbrainz_token(state: Any) -> str:
    vault = getattr(state, "vault", None)
    return (
        _vault_get(vault, "listenbrainz")
        or _vault_get(vault, "listenbrainz_token")
        or os.getenv("LISTENBRAINZ_TOKEN", "").strip()
    )


def build_music_pro_router(state: Any, get_user: Any) -> APIRouter:
    router = APIRouter(tags=["music_pro"])
    user_dep = Depends(get_user)
    user_auth = [user_dep]

    @router.get("/api/v1/stats", dependencies=user_auth)
    async def get_stats(range_key: str = "30d") -> dict[str, Any]:
        return state.listening_stats.summary(range_key)

    @router.get("/api/v1/stats/replay", dependencies=user_auth)
    async def get_replay_stats(year: int | None = None) -> dict[str, Any]:
        events = list(getattr(state.listening_stats, "_events", []))
        return build_replay_summary(events, year=year)

    @router.post("/api/v1/stats/record", dependencies=user_auth)
    async def record_stat(req: StatRecordRequest) -> dict[str, Any]:
        evt = state.listening_stats.record(
            track_id=req.track_id,
            title=req.title,
            artist=req.artist,
            album=req.album,
            artwork=req.artwork,
            listened_sec=req.listened_sec,
        )
        state.sync_revision.bump("stats_record")
        return {"ok": True, "event": evt}

    @router.delete("/api/v1/stats", dependencies=user_auth)
    async def clear_stats() -> dict[str, Any]:
        state.listening_stats.clear()
        state.sync_revision.bump("stats_clear")
        return {"ok": True}

    @router.get("/api/v1/mixes", dependencies=user_auth)
    async def get_mixes() -> dict[str, Any]:
        stats = await state.cache.get_liked_and_frequent()
        liked = list(stats.get("liked") or [])
        mixes = state.listening_stats.build_mixes(liked_tracks=liked)
        mixes["your_mix"] = state.content_filter.filter_tracks(mixes["your_mix"])
        mixes["daily_mix"] = state.content_filter.filter_tracks(mixes["daily_mix"])
        return mixes

    @router.get("/api/v1/queue/history", dependencies=user_auth)
    async def get_queue_history(principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        return {"items": state.queue_history.list_saved(principal.user_id)}

    @router.post("/api/v1/queue/history/{snapshot_id}/replay", dependencies=user_auth)
    async def replay_queue_history(
        snapshot_id: str,
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        snap = state.queue_history.get_saved(principal.user_id, snapshot_id)
        if not snap:
            raise HTTPException(status_code=404, detail="Saved queue not found")
        user_st = await state.users.get_state(principal.user_id, role=principal.role)
        state.queue_history.push_undo(principal.user_id, user_st.queue)
        user_st.queue = list(snap.get("tracks") or [])
        await state.users.persist_state(user_st)
        state.sync_revision.bump("queue_replay")
        return {"ok": True, "queue": user_st.queue}

    @router.delete("/api/v1/queue/history/{snapshot_id}", dependencies=user_auth)
    async def delete_queue_history(
        snapshot_id: str,
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        removed = state.queue_history.remove_saved(principal.user_id, snapshot_id)
        if removed:
            state.sync_revision.bump("queue_history_delete")
        return {"ok": removed}

    @router.post("/api/v1/queue/undo", dependencies=user_auth)
    async def undo_queue(principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        prev = state.queue_history.pop_undo(principal.user_id)
        if prev is None:
            return {"ok": False, "queue": None}
        user_st = await state.users.get_state(principal.user_id, role=principal.role)
        user_st.queue = prev
        await state.users.persist_state(user_st)
        state.sync_revision.bump("queue_undo")
        return {"ok": True, "queue": prev}

    @router.get("/api/v1/sleep-timer", dependencies=user_auth)
    async def get_sleep_timer(principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        return state.sleep_timers.get(principal.user_id)

    @router.post("/api/v1/sleep-timer", dependencies=user_auth)
    async def set_sleep_timer(
        req: SleepTimerRequest,
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        return state.sleep_timers.set_timer(principal.user_id, req.mode, req.minutes)

    @router.get("/api/v1/content-filter", dependencies=user_auth)
    async def get_content_filter() -> dict[str, Any]:
        return state.content_filter.get()

    @router.post("/api/v1/content-filter", dependencies=user_auth)
    async def update_content_filter(req: ContentFilterRequest) -> dict[str, Any]:
        updated = state.content_filter.update(
            filtered_words=req.filtered_words,
            pure_music_mode=req.pure_music_mode,
        )
        state.sync_revision.bump("content_filter")
        return {"ok": True, **updated}

    @router.post("/api/v1/playlists/m3u/export", dependencies=user_auth)
    async def export_playlist_m3u(req: M3uExportRequest) -> PlainTextResponse:
        text = export_m3u(req.tracks)
        safe = "".join(c if c.isalnum() or c in " -_" else "_" for c in req.name).strip() or "playlist"
        return PlainTextResponse(
            text,
            media_type="audio/x-mpegurl; charset=utf-8",
            headers={"content-disposition": f'attachment; filename="{safe}.m3u"'},
        )

    @router.post("/api/v1/playlists/m3u/import", dependencies=user_auth)
    async def import_playlist_m3u(req: M3uImportRequest) -> dict[str, Any]:
        tracks = parse_m3u(req.content)
        return {"ok": True, "count": len(tracks), "tracks": tracks}

    @router.get("/api/v1/scrobble/status", dependencies=user_auth)
    async def scrobble_status() -> dict[str, Any]:
        api_key, api_secret, session_key = _read_lastfm_creds(state)
        lb_token = _read_listenbrainz_token(state)
        return {
            "lastfm_configured": bool(api_key and api_secret and session_key),
            "listenbrainz_configured": bool(lb_token),
            "pending_retries": state.scrobble_queue.pending_count,
            "pending_lastfm": state.scrobble_queue.pending_count_for("lastfm"),
            "pending_listenbrainz": state.scrobble_queue.pending_count_for("listenbrainz"),
        }

    @router.post("/api/v1/scrobble/now-playing", dependencies=user_auth)
    async def scrobble_now_playing(req: ScrobbleRequest) -> dict[str, Any]:
        track = ScrobbleTrack(req.title, req.artist, req.album, req.duration_sec, req.started_at)
        api_key, api_secret, session_key = _read_lastfm_creds(state)
        lb_token = _read_listenbrainz_token(state)
        if not (api_key and api_secret and session_key) and not lb_token:
            return {"ok": False, "skipped": True, "reason": "no_scrobbler_configured"}
        lastfm_ok = False
        lb_ok = False
        if api_key and api_secret and session_key:
            lastfm_ok = await submit_lastfm_now_playing(
                track, api_key=api_key, api_secret=api_secret, session_key=session_key
            )
        if lb_token:
            lb_ok = await submit_listenbrainz_now_playing(track, token=lb_token)
        return {"ok": bool(lastfm_ok or lb_ok), "lastfm": lastfm_ok, "listenbrainz": lb_ok}

    @router.post("/api/v1/scrobble/submit", dependencies=user_auth)
    async def scrobble_submit(req: ScrobbleRequest) -> dict[str, Any]:
        if req.duration_sec > 0 and not should_scrobble(req.listened_sec, req.duration_sec):
            return {"ok": False, "skipped": True, "reason": "below_threshold"}
        track = ScrobbleTrack(req.title, req.artist, req.album, req.duration_sec, req.started_at)
        api_key, api_secret, session_key = _read_lastfm_creds(state)
        lb_token = _read_listenbrainz_token(state)
        if not (api_key and api_secret and session_key) and not lb_token:
            return {"ok": False, "skipped": True, "reason": "no_scrobbler_configured"}
        lastfm_ok = False
        lb_ok = False
        queued = False
        if api_key and api_secret and session_key:
            lastfm_ok = await submit_lastfm_scrobble(
                track, api_key=api_key, api_secret=api_secret, session_key=session_key
            )
            if not lastfm_ok:
                state.scrobble_queue.enqueue(track, target="lastfm")
                queued = True
        if lb_token:
            lb_ok = await submit_listenbrainz_listen(track, token=lb_token)
            if not lb_ok:
                state.scrobble_queue.enqueue(track, target="listenbrainz")
                queued = True
        overall = bool(lastfm_ok or lb_ok)
        return {
            "ok": overall,
            "lastfm": lastfm_ok,
            "listenbrainz": lb_ok,
            "queued_for_retry": queued,
            "pending_retries": state.scrobble_queue.pending_count,
        }

    @router.post("/api/v1/scrobble/flush", dependencies=user_auth)
    async def scrobble_flush() -> dict[str, Any]:
        api_key, api_secret, session_key = _read_lastfm_creds(state)
        lb_token = _read_listenbrainz_token(state)
        flushed_lastfm = (
            await state.scrobble_queue.flush_lastfm(
                api_key=api_key, api_secret=api_secret, session_key=session_key
            )
            if (api_key and api_secret and session_key)
            else 0
        )
        flushed_lb = (
            await state.scrobble_queue.flush_listenbrainz(token=lb_token) if lb_token else 0
        )
        return {
            "ok": True,
            "flushed_lastfm": flushed_lastfm,
            "flushed_listenbrainz": flushed_lb,
            "pending_retries": state.scrobble_queue.pending_count,
        }

    @router.post("/api/v1/lyrics/translate", dependencies=user_auth)
    @router.post("/api/v1/resolve/lyrics/translate", dependencies=user_auth)
    async def resolve_lyrics_translate(req: LyricsTranslateRequest) -> dict[str, Any]:
        cfg = resolve_ai_config(state)
        return await translate_lyrics_batch(
            req.lines,
            req.target_lang,
            source_lang=req.source_lang,
            omniroute_url=str(cfg.get("omniroute_url") or ""),
            api_key=str(cfg.get("omniroute_api_key") or ""),
            model=str(cfg.get("omniroute_model") or "auto/fast"),
        )

    @router.get("/api/v1/resolve/meaning", dependencies=user_auth)
    async def resolve_song_meaning(title: str = "", artist: str = "") -> dict[str, Any]:
        return await fetch_song_meaning(title=title, artist=artist)

    @router.post("/api/v1/music/ask", dependencies=user_auth)
    async def ask_music(req: AskMusicRequest) -> dict[str, Any]:
        if not req.prompt.strip():
            raise HTTPException(status_code=400, detail="prompt is required")
        cfg = resolve_ai_config(state)
        top_tracks = state.listening_stats.summary("30d").get("top_tracks") or []
        return await run_ask_music(
            req.prompt,
            current_track=req.current_track,
            lyrics_lines=req.lyrics_lines,
            top_tracks=top_tracks,
            create_playlist=req.create_playlist,
            omniroute_url=str(cfg.get("omniroute_url") or ""),
            api_key=str(cfg.get("omniroute_api_key") or ""),
            model=str(cfg.get("omniroute_model") or "auto/fast"),
        )

    @router.post("/api/v1/music/ai-dj/commentary", dependencies=user_auth)
    async def ai_dj_commentary(req: AiDjCommentaryRequest) -> dict[str, Any]:
        cfg = resolve_ai_config(state)
        return await generate_ai_dj_commentary(
            current_track=req.current_track,
            next_track=req.next_track,
            mood=req.mood,
            persona=req.persona,
            voice=req.voice,
            include_tts=req.include_tts,
            omniroute_url=str(cfg.get("omniroute_url") or ""),
            api_key=str(cfg.get("omniroute_api_key") or ""),
            model=str(cfg.get("omniroute_model") or "auto/fast"),
        )

    @router.get("/api/v1/sync/revision", dependencies=user_auth)
    async def get_sync_revision() -> dict[str, Any]:
        return state.sync_revision.status()

    @router.get("/api/v1/sync/snapshot", dependencies=user_auth)
    async def get_sync_snapshot(principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        user_st = await state.users.get_state(principal.user_id, role=principal.role)
        stats_cache = await state.cache.get_liked_and_frequent()
        liked = list(stats_cache.get("liked") or [])
        return {
            "schema_version": 1,
            "revision": state.sync_revision.revision,
            "updated_at": state.sync_revision.updated_at,
            "likes": liked,
            "queue": user_st.queue,
            "queue_history": state.queue_history.list_saved(principal.user_id),
            "lyrics_offsets": state.lyrics_offsets.snapshot(),
            "stats_30d": state.listening_stats.summary("30d"),
            "mixes": state.listening_stats.build_mixes(liked_tracks=liked),
            "content_filter": state.content_filter.get(),
            "sleep_timer": state.sleep_timers.get(principal.user_id),
            "settings": dict(getattr(state, "ui_prefs", {})),
        }

    return router
