"""Video feed, search, and direct stream resolution endpoints with SponsorBlock integration."""

from __future__ import annotations

import asyncio
import json
import logging
import re
from typing import Any
from urllib.parse import quote, urlencode

import httpx
from fastapi import APIRouter, Depends, HTTPException, Query

_LOGGER = logging.getLogger("media_hub.routes_video")

_VIDEO_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
_DEFAULT_PIPED_BASES: tuple[str, ...] = ("https://pipedapi.kavin.rocks",)
_SPONSORBLOCK_API = "https://sponsor.ajay.app/api/skipSegments"
_SPONSOR_CATEGORIES = ("sponsor", "selfpromo", "interaction", "intro", "outro", "music_offtopic")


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


async def _fetch_sponsor_segments(client: httpx.AsyncClient, video_id: str) -> list[dict[str, Any]]:
    try:
        params = {"videoID": video_id, "categories": json.dumps(list(_SPONSOR_CATEGORIES))}
        resp = await client.get(f"{_SPONSORBLOCK_API}?{urlencode(params)}")
        if resp.status_code != 200:
            return []
        raw = resp.json()
        if not isinstance(raw, list):
            return []
        out: list[dict[str, Any]] = []
        for entry in raw:
            if not isinstance(entry, dict):
                continue
            seg = entry.get("segment")
            if isinstance(seg, list) and len(seg) == 2:
                out.append(
                    {
                        "category": str(entry.get("category") or "sponsor"),
                        "start_sec": float(seg[0]),
                        "end_sec": float(seg[1]),
                        "uuid": str(entry.get("UUID") or ""),
                    }
                )
        return out
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("SponsorBlock lookup failed for %s: %s", video_id, exc)
        return []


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
    }


def build_video_router(state: Any, get_user: Any) -> APIRouter:
    """Create `/api/v1/video/*` routes for stream resolution, feeds, and search."""
    router = APIRouter(prefix="/api/v1/video")
    user_auth = [Depends(get_user)]

    @router.get("/resolve", dependencies=user_auth)
    async def resolve_video(id: str = Query(..., min_length=1)) -> dict[str, Any]:
        video_id = _extract_video_id(id)
        if not video_id:
            raise HTTPException(status_code=400, detail="Invalid video identifier")

        # 1) Allow installed extensions to supply video streams first.
        ext_ans = await asyncio.to_thread(
            state.extensions.call_ordered, "video-source", {"id": video_id, "url": id}
        )
        async with httpx.AsyncClient(timeout=10.0, follow_redirects=True) as client:
            sponsor_task = asyncio.create_task(_fetch_sponsor_segments(client, video_id))
            stream_url = ""
            mime_type = ""
            headers: dict[str, str] = {}
            title = ""
            channel = ""
            duration_ms = 0
            thumbnail = f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg"
            is_live = False

            if ext_ans and isinstance(ext_ans.get("result"), dict):
                res = ext_ans["result"]
                stream_url = str(res.get("url") or "").strip()
                mime_type = str(res.get("mime_type") or "")
                raw_hdrs = res.get("headers")
                if isinstance(raw_hdrs, dict):
                    headers = {str(k): str(v) for k, v in raw_hdrs.items() if k and v is not None}
                title = str(res.get("title") or "")
                channel = str(res.get("channel_name") or "")
                duration_ms = int(res.get("duration_ms") or 0)
                is_live = bool(res.get("is_live", False))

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
                            title = str(data.get("title") or title)
                            channel = str(data.get("uploader") or channel)
                            dur_s = int(data.get("duration") or 0)
                            duration_ms = max(0, dur_s) * 1000
                            thumbnail = str(data.get("thumbnailUrl") or thumbnail)
                            is_live = bool(data.get("livestream", False))
                            break
                    except (httpx.HTTPError, ValueError, TypeError) as exc:
                        _LOGGER.debug("Piped stream resolve failed via %s for %s: %s", base, video_id, exc)

            segments = await sponsor_task

        return {
            "resolved": bool(stream_url),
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
            "sponsor_segments": segments,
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

    return router
