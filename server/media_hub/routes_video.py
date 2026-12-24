# SPDX-License-Identifier: GPL-3.0-only
"""Video feed, search, stream resolution, enhancements, config, and sync endpoints."""

from __future__ import annotations

import asyncio
import logging
import re
from typing import Any
from urllib.parse import quote

import httpx
from fastapi import APIRouter, Depends, HTTPException, Query

from .routes_video_sync import build_video_sync_router
from .sponsorblock import ALL_SPONSORBLOCK_CATEGORIES
from .video_enhancements import (
    fetch_comments,
    fetch_dearrow,
    fetch_ryd,
    fetch_sponsor_segments,
    load_signed_runtime_config,
)
from .video_ytdlp_resolver import (
    fetch_feed_ytdlp,
    get_pot_base_url,
    is_ytdlp_available,
    resolve_video_ytdlp,
    search_ytdlp,
)

_LOGGER = logging.getLogger("media_hub.routes_video")

_VIDEO_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
_DEFAULT_PIPED_BASES: tuple[str, ...] = ("https://pipedapi.kavin.rocks",)


def _extract_video_id(raw: str) -> str:
    clean = raw.strip()
    if _VIDEO_ID_RE.match(clean):
        return clean
    m = re.search(r"(?:v=|youtu\.be/|/shorts/|/embed/)([A-Za-z0-9_-]{11})", clean)
    return m.group(1) if m else ""


def _piped_bases(state: Any) -> list[str]:
    custom = str(state.options.get("piped_api_url") or "").strip().rstrip("/")
    bases = [custom] if custom.startswith(("http://", "https://")) else []
    for base in _DEFAULT_PIPED_BASES:
        if base not in bases:
            bases.append(base)
    return bases


def _pick_best_stream(payload: dict[str, Any]) -> tuple[str, str]:
    hls = str(payload.get("hls") or "").strip()
    if hls.startswith(("http://", "https://")):
        return hls, "application/x-mpegURL"
    streams = payload.get("videoStreams")
    if isinstance(streams, list):
        muxed = [
            s
            for s in streams
            if isinstance(s, dict)
            and not s.get("videoOnly", True)
            and str(s.get("url") or "").startswith(("http://", "https://"))
        ]
        if muxed:
            muxed.sort(key=lambda s: int(s.get("height") or 0), reverse=True)
            best = muxed[0]
            return str(best["url"]), str(best.get("mimeType") or "video/mp4")
    return "", ""


def _normalize_piped_item(item: dict[str, Any], kind: str) -> dict[str, Any] | None:
    raw_url = str(item.get("url") or "")
    vid = _extract_video_id(raw_url)
    if not vid:
        return None
    title = str(item.get("title") or "").strip()
    if not title:
        return None
    duration_sec = int(item.get("duration") or 0)
    is_live = duration_sec < 0 or bool(item.get("isShort") is False and item.get("duration") == -1)
    return {
        "id": vid,
        "video_id": vid,
        "title": title,
        "channel_name": str(item.get("uploaderName") or "").strip(),
        "thumbnail_url": str(item.get("thumbnail") or f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg"),
        "duration_ms": max(0, duration_sec) * 1000,
        "is_live": is_live,
        "watch_url": f"https://www.youtube.com/watch?v={vid}",
        "kind": kind,
        "source": "piped",
    }


def _extract_piped_audio_tracks(data: dict[str, Any]) -> list[dict[str, Any]]:
    raw_audio = data.get("audioStreams")
    if not isinstance(raw_audio, list):
        return []
    out: list[dict[str, Any]] = []
    for s in raw_audio:
        if not isinstance(s, dict):
            continue
        url = str(s.get("url") or "").strip()
        if not url.startswith(("http://", "https://")):
            continue
        out.append(
            {
                "format_id": str(s.get("itag") or ""),
                "url": url,
                "language": str(s.get("audioTrackLocale") or "und"),
                "label": str(s.get("audioTrackName") or s.get("quality") or "Default"),
                "mime_type": str(s.get("mimeType") or "audio/mp4"),
                "bitrate_kbps": round(float(s.get("bitrate") or 0) / 1000),
                "is_original": bool(s.get("audioTrackType") == "ORIGINAL"),
                "is_default": bool(s.get("audioTrackType") == "ORIGINAL"),
            }
        )
    return out


def build_video_router(state: Any, get_user: Any) -> APIRouter:
    """Create `/api/v1/video/*` routes for stream resolution, feeds, enhancements, and sync."""
    router = APIRouter(prefix="/api/v1/video")
    user_auth = [Depends(get_user)]

    @router.get("/resolve", dependencies=user_auth)
    async def resolve_video(
        id: str = Query(..., min_length=1),
        audio_only: bool = Query(False),
        max_height: int = Query(2160, ge=144, le=4320),
    ) -> dict[str, Any]:
        video_id = _extract_video_id(id)
        if not video_id:
            raise HTTPException(status_code=400, detail="Invalid video identifier")

        # 1) Allow installed extensions to supply video streams first.
        ext_ans = await asyncio.to_thread(
            state.extensions.call_ordered, "video-source", {"id": video_id, "url": id}
        )
        async with httpx.AsyncClient(timeout=10.0, follow_redirects=True) as client:
            sponsor_task = asyncio.create_task(fetch_sponsor_segments(client, video_id))
            dearrow_task = asyncio.create_task(fetch_dearrow(client, video_id))
            ryd_task = asyncio.create_task(fetch_ryd(client, video_id))

            stream_url = ""
            mime_type = ""
            headers: dict[str, str] = {}
            title = ""
            channel = ""
            duration_ms = 0
            thumbnail = f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg"
            is_live = False
            source_tier = "none"
            formats: list[dict[str, Any]] = []
            audio_tracks: list[dict[str, Any]] = []
            subtitles: list[dict[str, Any]] = []
            chapters: list[dict[str, Any]] = []

            if ext_ans and isinstance(ext_ans.get("result"), dict):
                res = ext_ans["result"]
                stream_url = str(res.get("url") or "").strip()
                if stream_url:
                    source_tier = "extension"
                    mime_type = str(res.get("mime_type") or "")
                    raw_hdrs = res.get("headers")
                    if isinstance(raw_hdrs, dict):
                        headers = {str(k): str(v) for k, v in raw_hdrs.items() if k and v is not None}
                    title = str(res.get("title") or "")
                    channel = str(res.get("channel_name") or "")
                    duration_ms = int(res.get("duration_ms") or 0)
                    thumbnail = str(res.get("thumbnail_url") or thumbnail)
                    is_live = bool(res.get("is_live", False))
                    if isinstance(res.get("formats"), list):
                        formats = res["formats"]
                    if isinstance(res.get("audio_tracks"), list):
                        audio_tracks = res["audio_tracks"]
                    if isinstance(res.get("subtitles"), list):
                        subtitles = res["subtitles"]
                    if isinstance(res.get("chapters"), list):
                        chapters = res["chapters"]

            # 2) Fallback to yt-dlp sidecar resolver.
            if not stream_url:
                ytdlp_res = await resolve_video_ytdlp(
                    video_id,
                    audio_only=audio_only,
                    max_height=max_height,
                    pot_base_url=str(state.options.get("bgutil_pot_base_url") or ""),
                )
                if ytdlp_res and str(ytdlp_res.get("url") or "").strip():
                    source_tier = "ytdlp"
                    stream_url = str(ytdlp_res["url"]).strip()
                    mime_type = str(ytdlp_res.get("mime_type") or "")
                    headers = dict(ytdlp_res.get("headers") or {})
                    title = str(ytdlp_res.get("title") or title)
                    channel = str(ytdlp_res.get("channel_name") or channel)
                    duration_ms = int(ytdlp_res.get("duration_ms") or 0)
                    thumbnail = str(ytdlp_res.get("thumbnail_url") or thumbnail)
                    is_live = bool(ytdlp_res.get("is_live", False))
                    formats = list(ytdlp_res.get("formats") or [])
                    audio_tracks = list(ytdlp_res.get("audio_tracks") or [])
                    subtitles = list(ytdlp_res.get("subtitles") or [])
                    chapters = list(ytdlp_res.get("chapters") or [])

            # 3) Final fallback to configured Piped API instances.
            if not stream_url:
                for base in _piped_bases(state):
                    try:
                        resp = await client.get(f"{base}/streams/{quote(video_id)}")
                        if resp.status_code != 200:
                            continue
                        data = resp.json()
                        if not isinstance(data, dict):
                            continue
                        stream_url, mime_type = _pick_best_stream(data)
                        if stream_url:
                            source_tier = "piped"
                            title = str(data.get("title") or title)
                            channel = str(data.get("uploader") or channel)
                            dur_s = int(data.get("duration") or 0)
                            duration_ms = max(0, dur_s) * 1000
                            thumbnail = str(data.get("thumbnailUrl") or thumbnail)
                            is_live = bool(data.get("livestream", False))
                            audio_tracks = _extract_piped_audio_tracks(data)
                            break
                    except (httpx.HTTPError, ValueError, TypeError) as exc:
                        _LOGGER.debug("Piped stream resolve failed via %s for %s: %s", base, video_id, exc)

            segments, dearrow, ryd = await asyncio.gather(sponsor_task, dearrow_task, ryd_task)

        return {
            "resolved": bool(stream_url),
            "source_tier": source_tier,
            "video_id": video_id,
            "stream_url": stream_url,
            "mime_type": mime_type,
            "headers": headers,
            "title": title,
            "channel_name": channel,
            "thumbnail_url": thumbnail,
            "duration_ms": duration_ms,
            "is_live": is_live,
            "watch_url": f"https://www.youtube.com/watch?v={video_id}",
            "formats": formats,
            "audio_tracks": audio_tracks,
            "subtitles": subtitles,
            "chapters": chapters,
            "sponsor_segments": segments,
            "dearrow": dearrow,
            "ryd": ryd,
        }

    @router.get("/feed", dependencies=user_auth)
    async def video_feed(
        kind: str = Query("trending"),
        region: str = Query("DE"),
        limit: int = Query(24, ge=1, le=60),
    ) -> dict[str, Any]:
        clean_kind = kind.strip().lower()
        clean_region = re.sub(r"[^A-Za-z]", "", region)[:2].upper() or "DE"
        ext_ans = await asyncio.to_thread(
            state.extensions.call_ordered, "video-feed", {"kind": clean_kind, "region": clean_region, "limit": limit}
        )
        if ext_ans and isinstance(ext_ans.get("result"), dict):
            ext_items = ext_ans["result"].get("items")
            if isinstance(ext_items, list) and ext_items:
                return {"kind": clean_kind, "source": "extension", "items": ext_items[:limit]}

        ytdlp_items = await fetch_feed_ytdlp(clean_kind, clean_region, limit)
        if ytdlp_items:
            return {"kind": clean_kind, "source": "ytdlp", "items": ytdlp_items[:limit]}

        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            for base in _piped_bases(state):
                try:
                    resp = await client.get(f"{base}/trending?region={quote(clean_region)}")
                    if resp.status_code != 200:
                        continue
                    raw_items = resp.json()
                    if not isinstance(raw_items, list):
                        continue
                    norm = [
                        n
                        for n in (_normalize_piped_item(x, clean_kind) for x in raw_items if isinstance(x, dict))
                        if n is not None
                    ][:limit]
                    if norm:
                        return {"kind": clean_kind, "source": "piped", "items": norm}
                except (httpx.HTTPError, ValueError, TypeError) as exc:
                    _LOGGER.debug("Piped feed failed via %s: %s", base, exc)
        return {"kind": clean_kind, "source": "none", "items": []}

    @router.get("/search", dependencies=user_auth)
    async def video_search(
        q: str = Query(..., min_length=1),
        limit: int = Query(24, ge=1, le=60),
    ) -> dict[str, Any]:
        query = q.strip()
        ext_ans = await asyncio.to_thread(
            state.extensions.call_ordered, "video-search", {"q": query, "limit": limit}
        )
        if ext_ans and isinstance(ext_ans.get("result"), dict):
            ext_items = ext_ans["result"].get("items")
            if isinstance(ext_items, list) and ext_items:
                return {"query": query, "source": "extension", "items": ext_items[:limit]}

        ytdlp_items = await search_ytdlp(query, limit)
        if ytdlp_items:
            return {"query": query, "source": "ytdlp", "items": ytdlp_items[:limit]}

        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            for base in _piped_bases(state):
                try:
                    resp = await client.get(f"{base}/search?q={quote(query)}&filter=videos")
                    if resp.status_code != 200:
                        continue
                    payload = resp.json()
                    raw_items = payload.get("items") if isinstance(payload, dict) else None
                    if not isinstance(raw_items, list):
                        continue
                    norm = [
                        n
                        for n in (_normalize_piped_item(x, "search") for x in raw_items if isinstance(x, dict))
                        if n is not None
                    ][:limit]
                    if norm:
                        return {"query": query, "source": "piped", "items": norm}
                except (httpx.HTTPError, ValueError, TypeError) as exc:
                    _LOGGER.debug("Piped search failed via %s: %s", base, exc)
        return {"query": query, "source": "none", "items": []}

    @router.get("/config", dependencies=user_auth)
    async def video_config() -> dict[str, Any]:
        cfg, sha256 = load_signed_runtime_config()
        pot_url = get_pot_base_url(str(state.options.get("bgutil_pot_base_url") or ""))
        return {
            "config": cfg,
            "version": str(cfg.get("version") or ""),
            "sha256": sha256,
            "sidecar_available": is_ytdlp_available(),
            "pot_provider_configured": bool(pot_url),
        }

    @router.get("/dearrow", dependencies=user_auth)
    async def video_dearrow(id: str = Query(..., min_length=1)) -> dict[str, Any]:
        video_id = _extract_video_id(id)
        if not video_id:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            return await fetch_dearrow(client, video_id)

    @router.get("/ryd", dependencies=user_auth)
    async def video_ryd(id: str = Query(..., min_length=1)) -> dict[str, Any]:
        video_id = _extract_video_id(id)
        if not video_id:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            return await fetch_ryd(client, video_id)

    @router.get("/sponsorblock", dependencies=user_auth)
    async def video_sponsorblock(id: str = Query(..., min_length=1)) -> dict[str, Any]:
        video_id = _extract_video_id(id)
        if not video_id:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            segments = await fetch_sponsor_segments(client, video_id)
        return {
            "video_id": video_id,
            "categories": list(ALL_SPONSORBLOCK_CATEGORIES),
            "segments": segments,
        }

    @router.get("/comments", dependencies=user_auth)
    async def video_comments(
        id: str = Query(..., min_length=1),
        limit: int = Query(25, ge=1, le=100),
    ) -> dict[str, Any]:
        video_id = _extract_video_id(id)
        if not video_id:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        return await fetch_comments(video_id, limit=limit, piped_bases=_piped_bases(state))

    @router.get("/health", dependencies=user_auth)
    async def video_health() -> dict[str, Any]:
        cfg, sha256 = load_signed_runtime_config()
        pot_url = get_pot_base_url(str(state.options.get("bgutil_pot_base_url") or ""))
        return {
            "ok": True,
            "sidecar_available": is_ytdlp_available(),
            "pot_provider_configured": bool(pot_url),
            "config_version": str(cfg.get("version") or ""),
            "config_sha256": sha256,
            "piped_bases": _piped_bases(state),
            "sponsorblock_categories": list(ALL_SPONSORBLOCK_CATEGORIES),
        }

    router.include_router(build_video_sync_router(state, get_user))
    return router
