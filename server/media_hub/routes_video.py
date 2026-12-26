# SPDX-License-Identifier: GPL-3.0-only
"""Video feed, search, stream resolution, proxy, DASH manifest, preview, enhancements, and sync routes."""

from __future__ import annotations

import asyncio
import json
import logging
import re
from typing import Any
from urllib.parse import quote

import httpx
from fastapi import APIRouter, Depends, HTTPException, Query, Request
from fastapi.responses import Response

from .auth import AuthPrincipal
from .routes_video_sync import (
    build_video_sync_router,
    read_user_subscription_channel_ids,
    read_youtube_oauth_session,
)
from .sponsorblock import ALL_SPONSORBLOCK_CATEGORIES
from .video_enhancements import (
    fetch_comments,
    fetch_dearrow,
    fetch_ryd,
    fetch_sponsor_segments,
    load_signed_runtime_config,
)
from .video_proxy_helpers import (
    build_synthetic_dash_mpd,
    extract_piped_tracks,
    extract_video_id,
    filter_video_streams,
    is_allowed_video_proxy_url,
    normalize_comments,
    normalize_piped_item,
    pick_best_piped_stream,
    proxy_video_stream,
)
from .video_ytdlp_resolver import (
    fetch_feed_ytdlp,
    get_pot_base_url,
    is_ytdlp_available,
    resolve_video_ytdlp,
    search_ytdlp,
)
from .youtube_jellyfin_adapter import (
    resolve_youtube_backend,
    try_plugin_resolve,
    try_plugin_search,
)

_LOGGER = logging.getLogger("media_hub.routes_video")
_DEFAULT_PIPED_BASES: tuple[str, ...] = ("https://pipedapi.kavin.rocks",)
_QUALITY_MAP = {"480p": 480, "720p": 720, "1080p": 1080, "1440p": 1440, "2160p": 2160, "4k": 2160, "4320p": 4320, "8k": 4320}
_BROWSE_KIND_MAP = {"fewhat_to_watch": "home", "fetrending": "trending", "feexplore": "trending", "fesubscriptions": "subscriptions"}


def _piped_bases(state: Any) -> list[str]:
    custom = str(state.options.get("piped_api_url") or "").strip().rstrip("/")
    bases = [custom] if custom.startswith(("http://", "https://")) else []
    for base in _DEFAULT_PIPED_BASES:
        if base not in bases:
            bases.append(base)
    return bases


def _effective_max_height(max_height: int, quality: str) -> int:
    q = quality.strip().lower()
    if q in _QUALITY_MAP:
        return min(max_height, _QUALITY_MAP[q]) if max_height != 2160 else _QUALITY_MAP[q]
    m = re.match(r"^(\d{3,4})p?$", q)
    return max(144, min(4320, int(m.group(1)))) if m else max_height


def build_video_router(state: Any, get_user: Any) -> APIRouter:
    """Create `/api/v1/video/*` routes for stream resolution, feeds, proxy, manifest, enhancements, and sync."""
    router = APIRouter(prefix="/api/v1/video")
    user_auth = [Depends(get_user)]
    current_user = Depends(get_user)

    async def _resolve_core(
        raw_id: str,
        *,
        audio_only: bool = False,
        max_height: int = 2160,
        quality: str = "",
        codec: str = "",
        original_audio: bool = True,
        with_enhancements: bool = True,
    ) -> dict[str, Any]:
        video_id = extract_video_id(raw_id)
        if not video_id:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        eff_height = _effective_max_height(max_height, quality)
        if resolve_youtube_backend(state) == "jellyfin_plugin":
            delegated = await try_plugin_resolve(
                state,
                video_id,
                audio_only=audio_only,
                max_height=eff_height,
                with_enhancements=with_enhancements,
            )
            if delegated is not None:
                return delegated
        ext_ans = await asyncio.to_thread(state.extensions.call_ordered, "video-source", {"id": video_id, "url": raw_id})

        async with httpx.AsyncClient(timeout=10.0, follow_redirects=True) as client:
            sponsor_task = asyncio.create_task(fetch_sponsor_segments(client, video_id)) if with_enhancements else None
            dearrow_task = asyncio.create_task(fetch_dearrow(client, video_id)) if with_enhancements else None
            ryd_task = asyncio.create_task(fetch_ryd(client, video_id)) if with_enhancements else None

            stream_url, mime_type, title, channel, channel_id = "", "", "", "", ""
            headers: dict[str, str] = {}
            duration_ms, is_live, source_tier = 0, False, "none"
            thumbnail = f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg"
            formats, audio_tracks, subtitles, chapters = [], [], [], []

            if ext_ans and isinstance(ext_ans.get("result"), dict):
                res = ext_ans["result"]
                stream_url = str(res.get("url") or "").strip()
                if stream_url:
                    source_tier = "extension"
                    mime_type = str(res.get("mime_type") or "")
                    if isinstance(res.get("headers"), dict):
                        headers = {str(k): str(v) for k, v in res["headers"].items() if k and v is not None}
                    title, channel, channel_id = str(res.get("title") or ""), str(res.get("channel_name") or ""), str(res.get("channel_id") or "")
                    duration_ms, thumbnail, is_live = int(res.get("duration_ms") or 0), str(res.get("thumbnail_url") or thumbnail), bool(res.get("is_live", False))
                    formats = list(res.get("formats") or []) if isinstance(res.get("formats"), list) else []
                    audio_tracks = list(res.get("audio_tracks") or []) if isinstance(res.get("audio_tracks"), list) else []
                    subtitles = list(res.get("subtitles") or []) if isinstance(res.get("subtitles"), list) else []
                    chapters = list(res.get("chapters") or []) if isinstance(res.get("chapters"), list) else []

            if not stream_url:
                ytdlp_res = await resolve_video_ytdlp(
                    video_id, audio_only=audio_only, max_height=eff_height,
                    pot_base_url=str(state.options.get("bgutil_pot_base_url") or ""),
                )
                if ytdlp_res and str(ytdlp_res.get("url") or "").strip():
                    source_tier = "ytdlp"
                    stream_url = str(ytdlp_res["url"]).strip()
                    mime_type = str(ytdlp_res.get("mime_type") or "")
                    headers = dict(ytdlp_res.get("headers") or {})
                    title = str(ytdlp_res.get("title") or title)
                    channel = str(ytdlp_res.get("channel_name") or channel)
                    channel_id = str(ytdlp_res.get("channel_id") or channel_id)
                    duration_ms = int(ytdlp_res.get("duration_ms") or 0)
                    thumbnail = str(ytdlp_res.get("thumbnail_url") or thumbnail)
                    is_live = bool(ytdlp_res.get("is_live", False))
                    formats = list(ytdlp_res.get("formats") or [])
                    audio_tracks = list(ytdlp_res.get("audio_tracks") or [])
                    subtitles = list(ytdlp_res.get("subtitles") or [])
                    chapters = list(ytdlp_res.get("chapters") or [])

            if not stream_url:
                for base in _piped_bases(state):
                    try:
                        resp = await client.get(f"{base}/streams/{quote(video_id)}")
                        if resp.status_code != 200:
                            continue
                        data = resp.json()
                        if not isinstance(data, dict):
                            continue
                        stream_url, mime_type = pick_best_piped_stream(data)
                        if stream_url:
                            source_tier = "piped"
                            title, channel = str(data.get("title") or title), str(data.get("uploader") or channel)
                            duration_ms = max(0, int(data.get("duration") or 0)) * 1000
                            thumbnail = str(data.get("thumbnailUrl") or thumbnail)
                            is_live = bool(data.get("livestream", False))
                            formats, audio_tracks = extract_piped_tracks(data)
                            break
                    except (httpx.HTTPError, ValueError, TypeError) as exc:
                        _LOGGER.debug("Piped stream resolve failed via %s for %s: %s", base, video_id, exc)

            segments, dearrow, ryd = await asyncio.gather(sponsor_task, dearrow_task, ryd_task) if (sponsor_task and dearrow_task and ryd_task) else ([], {}, {})

        if original_audio and audio_tracks:
            audio_tracks = sorted(audio_tracks, key=lambda t: (not bool(t.get("is_original")), not bool(t.get("is_default")), -int(t.get("bitrate_kbps") or 0)))
        video_streams = filter_video_streams(formats, eff_height, codec)
        hls_url = stream_url if mime_type == "application/x-mpegURL" or ".m3u8" in stream_url else next(
            (str(f.get("url")) for f in formats if isinstance(f, dict) and str(f.get("mime_type") or "") == "application/x-mpegURL"), ""
        )
        dash_url = f"/api/v1/video/manifest/{video_id}.mpd" if (video_streams and audio_tracks) else next(
            (str(f.get("url")) for f in formats if isinstance(f, dict) and str(f.get("mime_type") or "") == "application/dash+xml"), ""
        )
        proxy_url = f"/api/v1/video/proxy?url={quote(stream_url, safe='')}" if stream_url and is_allowed_video_proxy_url(stream_url) else ""
        watch_url = f"https://www.youtube.com/watch?v={video_id}"
        return {
            "resolved": bool(stream_url), "source_tier": source_tier, "sourceTier": source_tier,
            "video_id": video_id, "videoId": video_id, "stream_url": stream_url, "streamUrl": stream_url,
            "proxy_stream_url": proxy_url, "mime_type": mime_type, "mimeType": mime_type, "headers": headers,
            "title": title, "channel_name": channel, "channelName": channel, "channel_id": channel_id, "channelId": channel_id,
            "thumbnail_url": thumbnail, "thumbnailUrl": thumbnail, "duration_ms": duration_ms, "durationSec": duration_ms // 1000,
            "is_live": is_live, "isLive": is_live, "watch_url": watch_url, "watchUrl": watch_url,
            "max_height": eff_height, "codec": codec.strip().lower() or "auto", "original_audio": original_audio,
            "audio_only": audio_only, "audio_language": str(audio_tracks[0].get("language") or "") if audio_tracks else "",
            "formats": formats, "video_streams": video_streams, "videoStreams": video_streams,
            "audio_tracks": audio_tracks, "audioTracks": audio_tracks, "subtitles": subtitles, "chapters": chapters,
            "dash_manifest_url": dash_url, "dashManifestUrl": dash_url, "hls_manifest_url": hls_url,
            "hlsManifestUrl": hls_url, "hls_url": hls_url, "sponsor_segments": segments, "dearrow": dearrow,
            "dearrow_title": str(dearrow.get("title") or "") if isinstance(dearrow, dict) else "",
            "dearrow_thumbnail_url": str(dearrow.get("thumbnail_url") or "") if isinstance(dearrow, dict) else "",
            "ryd": ryd,
        }

    @router.get("/resolve", dependencies=user_auth)
    async def resolve_video(
        id: str = Query(..., min_length=1), audio_only: bool = Query(False), max_height: int = Query(2160, ge=144, le=4320),
        quality: str = Query(""), codec: str = Query(""), original_audio: bool = Query(True),
    ) -> dict[str, Any]:
        return await _resolve_core(id, audio_only=audio_only, max_height=max_height, quality=quality, codec=codec, original_audio=original_audio)

    @router.get("/playback/{video_id}", dependencies=user_auth)
    async def playback_video(
        video_id: str, audio_only: bool = Query(False), max_height: int = Query(2160, ge=144, le=4320),
        quality: str = Query(""), codec: str = Query(""), original_audio: bool = Query(True),
    ) -> dict[str, Any]:
        return await _resolve_core(video_id, audio_only=audio_only, max_height=max_height, quality=quality, codec=codec, original_audio=original_audio)

    @router.get("/manifest/{video_id}.mpd", dependencies=user_auth)
    async def video_dash_manifest(
        video_id: str, max_height: int = Query(2160, ge=144, le=4320), codec: str = Query(""), original_audio: bool = Query(True),
    ) -> Response:
        resolved = await _resolve_core(video_id, max_height=max_height, codec=codec, original_audio=original_audio, with_enhancements=False)
        mpd = build_synthetic_dash_mpd(
            resolved["video_id"], resolved["video_streams"] or resolved["formats"], resolved["audio_tracks"],
            duration_ms=int(resolved["duration_ms"] or 0), subtitles=resolved["subtitles"],
        )
        if not mpd:
            raise HTTPException(status_code=404, detail="No adaptive streams available for DASH manifest.")
        return Response(content=mpd, media_type="application/dash+xml", headers={"Cache-Control": "private, max-age=120", "Access-Control-Allow-Origin": "*"})

    @router.api_route("/proxy", methods=["GET", "HEAD"], dependencies=user_auth)
    async def video_stream_proxy(request: Request, url: str = Query(..., min_length=1)) -> Response:
        return await proxy_video_stream(request, url)

    @router.get("/preview", dependencies=user_auth)
    @router.get("/preview/{video_id}", dependencies=user_auth)
    async def video_preview(id: str = Query(""), video_id: str = "") -> dict[str, Any]:
        vid = extract_video_id(video_id or id)
        if not vid:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        frames = [f"https://i.ytimg.com/vi/{vid}/{name}" for name in ("hq1.jpg", "hq2.jpg", "hq3.jpg", "hqdefault.jpg")]
        return {
            "ok": True, "video_id": vid, "videoId": vid, "kind": "storyboard",
            "thumbnail_url": f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg", "frames": frames, "fallbackFrameUrls": frames,
            "storyboard": {"tile_width": 480, "tile_height": 360, "cols": 2, "rows": 2, "interval_sec": 2.0, "sprite_urls": frames},
            "debounce_ms": 450, "max_duration_ms": 12000, "watch_url": f"https://www.youtube.com/watch?v={vid}",
        }

    @router.get("/feed", dependencies=user_auth)
    async def video_feed(
        kind: str = Query("trending"), region: str = Query("DE"), limit: int = Query(24, ge=1, le=60),
        browse_id: str = Query(""), principal: AuthPrincipal = current_user,
    ) -> dict[str, Any]:
        clean_kind = _BROWSE_KIND_MAP.get(browse_id.strip().lower(), kind.strip().lower() or "trending")
        clean_region = re.sub(r"[^A-Za-z]", "", region)[:2].upper() or "DE"
        ext_ans = await asyncio.to_thread(state.extensions.call_ordered, "video-feed", {"kind": clean_kind, "region": clean_region, "limit": limit})
        if ext_ans and isinstance(ext_ans.get("result"), dict):
            ext_items = ext_ans["result"].get("items")
            if isinstance(ext_items, list) and ext_items:
                return {"kind": clean_kind, "source": "extension", "items": ext_items[:limit]}

        sub_channels = read_user_subscription_channel_ids(principal) if clean_kind == "subscriptions" else None
        oauth_tok = str(read_youtube_oauth_session(state, include_secrets=True).get("access_token") or "") if clean_kind == "subscriptions" else ""
        ytdlp_items = await fetch_feed_ytdlp(
            clean_kind, clean_region, limit, channel_ids=sub_channels, oauth_token=oauth_tok,
            jellyfin_url=str(state.options.get("jellyfin_url") or ""), jellyfin_api_key=str(state.options.get("jellyfin_api_key") or ""),
        )
        if ytdlp_items:
            return {"kind": clean_kind, "source": str(ytdlp_items[0].get("source") or "ytdlp"), "items": ytdlp_items[:limit]}
        if clean_kind == "subscriptions":
            return {"kind": clean_kind, "source": "subscriptions", "items": []}

        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            for base in _piped_bases(state):
                try:
                    resp = await client.get(f"{base}/trending?region={quote(clean_region)}")
                    if resp.status_code != 200 or not isinstance(resp.json(), list):
                        continue
                    norm = [n for n in (normalize_piped_item(x, clean_kind) for x in resp.json() if isinstance(x, dict)) if n is not None][:limit]
                    if norm:
                        return {"kind": clean_kind, "source": "piped", "items": norm}
                except (httpx.HTTPError, ValueError, TypeError) as exc:
                    _LOGGER.debug("Piped feed failed via %s: %s", base, exc)
        return {"kind": clean_kind, "source": "none", "items": []}

    @router.get("/search", dependencies=user_auth)
    async def video_search(q: str = Query(..., min_length=1), limit: int = Query(24, ge=1, le=60)) -> dict[str, Any]:
        query = q.strip()
        if resolve_youtube_backend(state) == "jellyfin_plugin":
            plugin_items = await try_plugin_search(state, query, limit=limit)
            if plugin_items is not None:
                return {"query": query, "source": "jellyfin_plugin", "items": plugin_items[:limit]}
        ext_ans = await asyncio.to_thread(state.extensions.call_ordered, "video-search", {"q": query, "limit": limit})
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
                    payload = resp.json() if resp.status_code == 200 else None
                    raw_items = payload.get("items") if isinstance(payload, dict) else None
                    if not isinstance(raw_items, list):
                        continue
                    norm = [n for n in (normalize_piped_item(x, "search") for x in raw_items if isinstance(x, dict)) if n is not None][:limit]
                    if norm:
                        return {"query": query, "source": "piped", "items": norm}
                except (httpx.HTTPError, ValueError, TypeError) as exc:
                    _LOGGER.debug("Piped search failed via %s: %s", base, exc)
        return {"query": query, "source": "none", "items": []}

    @router.get("/config", dependencies=user_auth)
    async def video_config() -> dict[str, Any]:
        cfg, sha256 = load_signed_runtime_config()
        pot_url = get_pot_base_url(str(state.options.get("bgutil_pot_base_url") or ""))
        sidecar_ok = is_ytdlp_available()
        return {
            "config": cfg, "payload": json.dumps(cfg, sort_keys=True, separators=(",", ":")),
            "profiles": cfg.get("profiles") or [], "version": str(cfg.get("version") or ""),
            "updated_at": str(cfg.get("updated_at") or ""), "updatedAt": str(cfg.get("updatedAt") or cfg.get("updated_at") or ""),
            "innertubeBaseUrl": str(cfg.get("innertubeBaseUrl") or "https://www.youtube.com/youtubei/v1"),
            "pipedFallbackInstances": list(cfg.get("pipedFallbackInstances") or _piped_bases(state)),
            "sha256": sha256, "sidecar_available": sidecar_ok, "sidecar_ok": sidecar_ok,
            "engine": "ytdlp" if sidecar_ok else "piped", "pot_provider_configured": bool(pot_url),
            "sponsor_rules_count": len(ALL_SPONSORBLOCK_CATEGORIES),
        }

    @router.get("/dearrow", dependencies=user_auth)
    async def video_dearrow(id: str = Query(..., min_length=1)) -> dict[str, Any]:
        vid = extract_video_id(id)
        if not vid:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            return await fetch_dearrow(client, vid)

    @router.get("/ryd", dependencies=user_auth)
    async def video_ryd(id: str = Query(..., min_length=1)) -> dict[str, Any]:
        vid = extract_video_id(id)
        if not vid:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            return await fetch_ryd(client, vid)

    @router.get("/sponsorblock", dependencies=user_auth)
    async def video_sponsorblock(id: str = Query(..., min_length=1)) -> dict[str, Any]:
        vid = extract_video_id(id)
        if not vid:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            segments = await fetch_sponsor_segments(client, vid)
        return {"video_id": vid, "categories": list(ALL_SPONSORBLOCK_CATEGORIES), "segments": segments}

    async def _comments_core(raw_id: str, *, limit: int, sort: str, continuation: str, include_replies: bool) -> dict[str, Any]:
        vid = extract_video_id(raw_id)
        if not vid:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        raw = await fetch_comments(vid, limit=limit, piped_bases=_piped_bases(state))
        comments = normalize_comments(list(raw.get("comments") or []), sort=sort, include_replies=include_replies)
        nextpage = raw.get("nextpage") or ""
        return {
            "video_id": vid, "source": str(raw.get("source") or "none"), "sort": sort.strip().lower() or "top",
            "comments": comments, "nextpage": nextpage or None, "continuation": str(nextpage or continuation or ""),
        }

    @router.get("/comments", dependencies=user_auth)
    async def video_comments_query(
        id: str = Query(..., min_length=1), limit: int = Query(25, ge=1, le=100),
        sort: str = Query("top"), continuation: str = Query(""), include_replies: bool = Query(False),
    ) -> dict[str, Any]:
        return await _comments_core(id, limit=limit, sort=sort, continuation=continuation, include_replies=include_replies)

    @router.get("/comments/{video_id}", dependencies=user_auth)
    async def video_comments_path(
        video_id: str, limit: int = Query(25, ge=1, le=100),
        sort: str = Query("top"), continuation: str = Query(""), include_replies: bool = Query(False),
    ) -> dict[str, Any]:
        return await _comments_core(video_id, limit=limit, sort=sort, continuation=continuation, include_replies=include_replies)

    @router.get("/health", dependencies=user_auth)
    async def video_health() -> dict[str, Any]:
        cfg, sha256 = load_signed_runtime_config()
        pot_url = get_pot_base_url(str(state.options.get("bgutil_pot_base_url") or ""))
        sidecar_ok = is_ytdlp_available()
        return {
            "ok": True, "sidecar_available": sidecar_ok, "sidecar_ok": sidecar_ok,
            "engine": "ytdlp" if sidecar_ok else "piped", "version": str(cfg.get("version") or ""),
            "pot_provider_configured": bool(pot_url), "config_version": str(cfg.get("version") or ""),
            "config_sha256": sha256, "piped_bases": _piped_bases(state),
            "sponsorblock_categories": list(ALL_SPONSORBLOCK_CATEGORIES),
        }

    router.include_router(build_video_sync_router(state, get_user))
    return router
