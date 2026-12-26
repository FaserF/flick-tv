# SPDX-License-Identifier: GPL-3.0-only
"""Playback control, stream resolution, Range-aware stream proxy, lyrics, and queue routes."""

from __future__ import annotations

import asyncio
import logging
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import RedirectResponse, StreamingResponse
from pydantic import BaseModel

from .audio_pipeline import MIME_TYPES
from .auth import AuthPrincipal
from .download_pipeline import (
    build_ffmpeg_remux_args,
    build_tag_pipeline_metadata,
    detect_stream_packaging,
)
from .source_waterfall import SourceCandidate, resolve_waterfall_async
from .stream_helpers import cache_stream_headers as _cache_stream_headers
from .stream_helpers import get_cached_stream_headers as _get_cached_stream_headers
from .stream_helpers import is_hls_url as _is_hls_url
from .stream_helpers import is_safe_public_url as _is_safe_public_url
from .stream_helpers import parse_bitrate_choice as _parse_bitrate_choice
from .stream_helpers import proxy_upstream_stream as _proxy_resolved_url
from .stream_helpers import transcode_hls_stream as _transcode_hls_stream

_LOGGER = logging.getLogger("media_hub.routes_playback")

__all__ = [
    "DownloadTrackRequest",
    "PlaybackCommand",
    "_cache_stream_headers",
    "_get_cached_stream_headers",
    "_is_hls_url",
    "_is_safe_public_url",
    "_transcode_hls_stream",
    "build_playback_router",
]


class PlaybackCommand(BaseModel):
    action: str
    uri: str | None = None
    position_ms: int | None = None
    volume: float | None = None
    shuffle: bool | None = None
    repeat: str | None = None
    device_id: str | None = None


class DownloadTrackRequest(BaseModel):
    title: str
    artist: str
    album: str = ""
    duration_s: float = 0.0
    isrc: str = ""
    quality: str = "flac"
    artwork_url: str = ""
    year: str = ""
    track_number: int = 0
    remux_to_flac: bool = False
    embed_lyrics: bool = True
    lyrics_plain: str = ""
    lyrics_lines: list[dict[str, Any]] = []


async def _resolve_async_cache(state: Any, track: dict[str, Any]) -> dict[str, Any] | None:
    ans = await asyncio.to_thread(state.extensions.call_ordered, "audio-source", track)
    if ans and isinstance(ans.get("result"), dict):
        return {
            "provider": ans.get("extension_id"),
            "quality": ans["result"].get("quality") or "auto",
            "url": ans["result"].get("url"),
            "headers": ans["result"].get("headers") or {},
        }
    return None


def build_playback_router(state: Any, get_user: Any) -> APIRouter:
    router = APIRouter()
    user_auth = [Depends(get_user)]

    @router.get("/api/v1/playback/state", dependencies=user_auth)
    async def get_playback_state(principal: AuthPrincipal = Depends(get_user)) -> dict[str, Any]:
        user_st = await state.users.get_state(principal.user_id, role=principal.role)
        if principal.role == "guest":
            return user_st.to_dict()
        base = state.playback_state()
        base["user_queue"] = user_st.queue
        base["active_cast_target"] = user_st.active_cast_target
        return base

    @router.post("/api/v1/playback/command", dependencies=user_auth)
    async def post_playback_command(
        cmd: PlaybackCommand,
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        user_st = await state.users.get_state(principal.user_id, role=principal.role)
        if principal.role == "guest":
            if cmd.action == "pause":
                user_st.is_playing = False
            elif cmd.action == "play":
                user_st.is_playing = True
            elif cmd.action == "volume" and cmd.volume is not None:
                user_st.volume = float(cmd.volume)
            await state.users.persist_state(user_st)
            return {"ok": True, "anonymous_only": True, "state": user_st.to_dict()}
        return await state.dispatch_playback_command(cmd.model_dump())

    @router.post("/api/v1/resolve/stream", dependencies=user_auth)
    @router.post("/api/v1/resolve/audio", dependencies=user_auth)
    async def resolve_audio(track: dict[str, Any]) -> dict[str, Any]:
        ans = await asyncio.to_thread(state.extensions.call_ordered, "audio-source", track)
        ext_cand: SourceCandidate | None = None
        if ans and isinstance(ans.get("result"), dict):
            res = ans["result"]
            ext_cand = SourceCandidate(
                tier="mediahub_extension",
                provider=str(ans.get("extension_id") or "extension"),
                stream_url=str(res.get("url") or ""),
                codec=str(res.get("codec") or "opus"),
                bitrate_kbps=int(res.get("bitrate") or res.get("bitrate_kbps") or 160),
                lossless=str(res.get("quality") or "").lower() in ("flac", "lossless"),
            )
        prefs = getattr(state, "ui_prefs", {}) or {}
        req_prefer_lossless, saavn_q = _parse_bitrate_choice(
            str(track.get("bitrate") or ""),
            str(track.get("quality") or ""),
            int(track.get("quality_kbps") or 0),
        )
        best = await resolve_waterfall_async(
            track,
            extension_candidate=ext_cand,
            monochrome_enabled=bool(prefs.get("monochrome_enabled", True)),
            jiosaavn_enabled=bool(prefs.get("jiosaavn_enabled", True)),
            prefer_lossless=bool(prefs.get("prefer_lossless", True)) and req_prefer_lossless,
            saavn_quality=saavn_q,
        )
        if best and (not ext_cand or best.stream_url != ext_cand.stream_url):
            ans = {
                "extension_id": best.provider,
                "result": {
                    "url": best.stream_url,
                    "quality": "lossless" if best.lossless else f"{best.bitrate_kbps}k",
                    "codec": best.codec,
                    "bitrate": best.bitrate_kbps,
                    "lossless": best.lossless,
                    "headers": {},
                },
            }
        if ans and isinstance(ans.get("result"), dict):
            url = str(ans["result"].get("url") or "")
            quality = str(ans["result"].get("quality") or "auto")
            ckey = await state.cache.record_play(
                track,
                provider=str(ans.get("extension_id") or ""),
                quality=quality,
                stream_url=url,
            )
            if url:
                _cache_stream_headers(url, ans["result"].get("headers"))
                await state.cache.cache_stream(
                    canonical_key=ckey,
                    provider=str(ans.get("extension_id") or ""),
                    quality=quality,
                    stream_url=url,
                    headers=ans["result"].get("headers") or {},
                )
            await asyncio.to_thread(state.extensions.emit_event, "track", track)
        return {"resolved": ans is not None, "source": ans}

    async def _resolve_track_stream_url(
        track_id: str,
        *,
        source: str = "",
        quality_kbps: int = 0,
        bitrate: str = "",
        quality: str = "",
        title: str = "",
        artist: str = "",
    ) -> dict[str, Any]:
        track_payload: dict[str, Any] = {
            "id": track_id,
            "track_id": track_id,
            "source": source,
            "provider": source,
            "title": title,
            "artist": artist,
            "quality_kbps": quality_kbps,
            "bitrate": bitrate,
            "quality": quality,
        }
        resolved = await resolve_audio(track_payload)
        src = resolved.get("source") if isinstance(resolved, dict) else None
        res = src.get("result") if isinstance(src, dict) else None
        url = str(res.get("url") or "").strip() if isinstance(res, dict) else ""
        if not url and hasattr(state, "cache"):
            cached = await state.cache.get_cached_stream(track_id)
            if cached and str(cached.get("stream_url") or "").strip():
                url = str(cached["stream_url"]).strip()
                res = {"url": url, "headers": cached.get("headers") or {}, "quality": cached.get("quality") or "auto"}
        if url and isinstance(res, dict):
            _cache_stream_headers(url, res.get("headers"))
        return {"url": url, "result": res if isinstance(res, dict) else {}}

    @router.get("/api/v1/stream/proxy", dependencies=user_auth)
    async def proxy_audio_stream(url: str, request: Request) -> StreamingResponse:
        """Proxy upstream audio stream with HLS ffmpeg transcode and HTTP Range pass-through."""
        return await _proxy_resolved_url(url, request)

    @router.get("/api/v1/playback/stream", dependencies=user_auth)
    async def playback_stream(
        request: Request,
        track_id: str = "",
        id: str = "",
        url: str = "",
        source: str = "",
        bitrate: str = "",
        quality_kbps: int = 0,
        quality: str = "",
        title: str = "",
        artist: str = "",
        redirect: bool = False,
    ) -> Any:
        """Resolve an authenticated track stream with Range pass-through, bitrate selection & SSRF guard."""
        if url.strip():
            if not _is_safe_public_url(url):
                raise HTTPException(status_code=400, detail="Forbidden or invalid stream URL")
            return RedirectResponse(url=url.strip(), status_code=302) if redirect else await _proxy_resolved_url(url.strip(), request)
        tid = (track_id or id).strip()
        if not tid:
            raise HTTPException(status_code=400, detail="track_id (or id/url) query parameter is required")
        info = await _resolve_track_stream_url(
            tid, source=source, quality_kbps=quality_kbps, bitrate=bitrate, quality=quality, title=title, artist=artist
        )
        stream_url = str(info.get("url") or "")
        if not stream_url:
            raise HTTPException(status_code=404, detail=f"Unable to resolve stream for track '{tid}'")
        if redirect:
            if not _is_safe_public_url(stream_url):
                raise HTTPException(status_code=400, detail="Resolved stream URL is unsafe")
            return RedirectResponse(url=stream_url, status_code=302)
        return await _proxy_resolved_url(stream_url, request)

    @router.post("/api/v1/resolve/download", dependencies=user_auth)
    async def resolve_download_for_client(req: DownloadTrackRequest) -> dict[str, Any]:
        payload = req.model_dump()
        ans = await asyncio.to_thread(state.extensions.call_ordered, "download-source", payload)
        if not ans:
            ans = await asyncio.to_thread(state.extensions.call_ordered, "audio-source", payload)
        if not ans or not isinstance(ans.get("result"), dict):
            best = await resolve_waterfall_async(payload, prefer_lossless=True)
            if best:
                ans = {
                    "extension_id": best.provider,
                    "result": {
                        "url": best.stream_url,
                        "codec": best.codec,
                        "bitrate": best.bitrate_kbps,
                        "lossless": best.lossless,
                        "quality": "lossless" if best.lossless else f"{best.bitrate_kbps}k",
                    },
                }
        if not ans or not isinstance(ans.get("result"), dict):
            raise HTTPException(status_code=404, detail="No download-source or audio-source plugin resolved track")
        res = ans["result"]
        req_q = (req.quality or "flac").strip().lower()
        stream_url = str(res.get("url") or "")
        codec = str(res.get("codec") or ("flac" if "flac" in req_q or "lossless" in req_q else "aac")).lower()
        packaging = detect_stream_packaging(stream_url, codec, str(res.get("mime_type") or ""))
        should_remux = bool(req.remux_to_flac or packaging["needs_remux"])
        eff_codec = "flac" if should_remux else codec
        container = {"flac": "flac", "mp3": "mp3", "opus": "ogg", "vorbis": "ogg"}.get(eff_codec, "m4a")
        bitrate_kbps = int(res.get("bitrate") or res.get("bitrate_kbps") or (1411 if eff_codec == "flac" else 320))
        safe_base = "".join(c if c.isalnum() or c in " -_" else "_" for c in f"{req.artist} - {req.title}").strip() or "track"
        filename = f"{safe_base}.{container}"
        remux_mode = (
            packaging["remux_mode"]
            if packaging["needs_remux"]
            else ("alac_to_flac" if req.remux_to_flac and codec == "alac" else ("dash_to_flac" if req.remux_to_flac else packaging["remux_mode"]))
        )
        tag_pipeline = build_tag_pipeline_metadata(
            payload,
            container=container,
            lyrics_plain=req.lyrics_plain if req.embed_lyrics else "",
            lyrics_lines=req.lyrics_lines if req.embed_lyrics else [],
            artwork_url=req.artwork_url,
        )
        return {
            "storage_mode": "client_opfs_only",
            "server_persisted": False,
            "lossless": bool(res.get("lossless") or eff_codec in ("flac", "alac")),
            "source": ans,
            "remux_pipeline": {
                **packaging,
                "enabled": should_remux,
                "mode": remux_mode,
                "target_container": container,
                "ffmpeg_args": build_ffmpeg_remux_args(stream_url, filename, remux_mode=remux_mode) if stream_url else [],
            },
            "tag_pipeline": tag_pipeline,
            "download_descriptor": {
                "filename": filename,
                "container": container,
                "codec": eff_codec,
                "quality": req_q,
                "bitrate_kbps": bitrate_kbps,
                "tag_embed": {
                    "strategy": tag_pipeline["active_format"],
                    "fields": {"title": req.title, "artist": req.artist, "album": req.album, "isrc": req.isrc, "duration_s": req.duration_s},
                    "embed_cover": bool(req.artwork_url),
                    "embed_synced_lyrics": bool(req.embed_lyrics),
                },
            },
        }

    @router.post("/api/v1/resolve/lyrics", dependencies=user_auth)
    async def resolve_lyrics(track: dict[str, Any]) -> dict[str, Any]:
        answers = await asyncio.to_thread(state.extensions.call_additive, "lyrics", track)
        romanization = await asyncio.to_thread(state.extensions.call_additive, "romanization", track)
        return {"lyrics": answers, "romanization": romanization}

    @router.post("/api/v1/resolve/trackinfo", dependencies=user_auth)
    async def resolve_trackinfo(track: dict[str, Any]) -> dict[str, Any]:
        answers = await asyncio.to_thread(state.extensions.call_additive, "trackinfo", track)
        return {"trackinfo": answers}

    @router.post("/api/v1/user/queue", dependencies=user_auth)
    async def update_user_queue(
        request: Request,
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        try:
            body = await request.json()
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=f"Invalid queue JSON: {exc}") from exc
        if isinstance(body, list):
            items = body
        elif isinstance(body, dict) and isinstance(body.get("items"), list):
            items = body["items"]
        elif isinstance(body, dict) and isinstance(body.get("queue"), list):
            items = body["queue"]
        else:
            raise HTTPException(status_code=400, detail="Queue payload must be a JSON array or {'items': [...]}")
        clean_items = [it for it in items if isinstance(it, dict)]
        user_st = await state.users.get_state(principal.user_id, role=principal.role)
        if hasattr(state, "queue_history") and user_st.queue:
            state.queue_history.push_undo(principal.user_id, user_st.queue)
            state.queue_history.record_replaced(principal.user_id, user_st.queue)
        user_st.queue = clean_items
        await state.users.persist_state(user_st)
        if hasattr(state, "sync_revision"):
            state.sync_revision.bump("queue_update")
        state.cache.schedule_precache(
            clean_items,
            lambda t: _resolve_async_cache(state, t),
            max_ahead=3,
        )
        return {"ok": True, "queue_length": len(user_st.queue)}

    @router.get("/api/v1/audio/stream", dependencies=user_auth)
    async def stream_audio(
        request: Request,
        fmt: str | None = None,
        track_id: str = "",
        id: str = "",
        url: str = "",
        source: str = "",
        bitrate: str = "",
        quality: str = "",
        quality_kbps: int = 0,
    ) -> StreamingResponse:
        if url.strip():
            return await _proxy_resolved_url(url.strip(), request)
        tid = (track_id or id).strip()
        if tid:
            info = await _resolve_track_stream_url(
                tid, source=source, quality_kbps=quality_kbps, bitrate=bitrate, quality=quality
            )
            stream_url = str(info.get("url") or "")
            if not stream_url:
                raise HTTPException(status_code=404, detail=f"Unable to resolve stream for track '{tid}'")
            return await _proxy_resolved_url(stream_url, request)
        chosen = fmt if fmt in MIME_TYPES else state.audio.default_format
        return StreamingResponse(
            state.audio.stream_pulse_audio(chosen),
            media_type=MIME_TYPES[chosen],
        )

    return router
