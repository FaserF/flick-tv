# SPDX-License-Identifier: GPL-3.0-only
"""Opt-in Jellyfin YouTube plugin delegation adapter for Media Hub.

Delegates YouTube streams, search, SponsorBlock, RYD, and comments to ``youtube-jellyfin``
when ``options["youtube_backend"] == "jellyfin_plugin"`` (or ``YOUTUBE_BACKEND=jellyfin_plugin``),
avoiding duplicate yt-dlp/Piped work. Defaults to ``"builtin"`` and gracefully falls back.
"""

from __future__ import annotations

import logging
import os
from typing import Any
from urllib.parse import quote

import httpx

_LOGGER = logging.getLogger("media_hub.youtube_jellyfin_adapter")


def resolve_youtube_backend(state: Any) -> str:
    """Return ``'jellyfin_plugin'`` when explicitly opted in, otherwise ``'builtin'``."""
    opts = getattr(state, "options", {}) or {}
    raw = str(opts.get("youtube_backend") or os.getenv("YOUTUBE_BACKEND") or "builtin").strip().lower()
    return "jellyfin_plugin" if raw in ("jellyfin", "jellyfin_plugin", "plugin") else "builtin"


def _jellyfin_target(state: Any) -> tuple[str, str]:
    opts = getattr(state, "options", {}) or {}
    url = str(opts.get("jellyfin_url") or os.getenv("JELLYFIN_INTERNAL_URL") or "").strip().rstrip("/")
    key = str(opts.get("jellyfin_api_key") or os.getenv("JELLYFIN_API_KEY") or "").strip()
    return url, key


def _headers(api_key: str) -> dict[str, str]:
    return {"X-Emby-Token": api_key} if api_key else {}


async def try_plugin_resolve(
    state: Any,
    video_id: str,
    *,
    audio_only: bool = False,
    max_height: int = 2160,
    with_enhancements: bool = True,
) -> dict[str, Any] | None:
    """Delegate stream resolution to ``youtube-jellyfin`` when opted in; return ``None`` to fall back."""
    if resolve_youtube_backend(state) != "jellyfin_plugin":
        return None
    base, key = _jellyfin_target(state)
    if not base or not video_id:
        return None
    try:
        async with httpx.AsyncClient(timeout=12.0) as client:
            resp = await client.get(f"{base}/api/youtubePlugin/stream/{quote(video_id)}/info", headers=_headers(key))
            if resp.status_code != 200:
                return None
            data = resp.json() if resp.content else {}
            if not isinstance(data, dict):
                return None
            sb: list[dict[str, Any]] = []
            ryd: dict[str, Any] = {}
            if with_enhancements:
                sb_resp = await client.get(f"{base}/api/youtubePlugin/sponsorblock/{quote(video_id)}", headers=_headers(key))
                if sb_resp.status_code == 200:
                    raw_sb = sb_resp.json() if sb_resp.content else []
                    sb = raw_sb if isinstance(raw_sb, list) else (raw_sb.get("segments") or [])
                ryd_resp = await client.get(f"{base}/api/youtubePlugin/ryd/{quote(video_id)}", headers=_headers(key))
                if ryd_resp.status_code == 200 and isinstance(ryd_resp.json(), dict):
                    ryd = ryd_resp.json()
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("youtube-jellyfin resolve fallback for %s: %s", video_id, exc)
        return None

    hls_url = f"/api/v1/cinema/api/youtubePlugin/stream/{quote(video_id)}/master.m3u8"
    audio_url = f"/api/v1/cinema/api/youtubePlugin/stream/{quote(video_id)}/audio.m4a"
    return {
        "video_id": video_id,
        "title": str(data.get("title") or data.get("Title") or video_id),
        "author": str(data.get("author") or data.get("channelTitle") or data.get("ChannelTitle") or ""),
        "channel_id": str(data.get("channelId") or data.get("ChannelId") or ""),
        "duration": int(data.get("durationSeconds") or data.get("duration") or 0),
        "thumbnail": str(data.get("thumbnailUrl") or data.get("thumbnail") or f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg"),
        "stream_url": audio_url if audio_only else hls_url,
        "hls_url": hls_url,
        "audio_url": audio_url,
        "proxy_url": audio_url if audio_only else hls_url,
        "audio_only": audio_only,
        "max_height": max_height,
        "sponsorblock": sb,
        "ryd": ryd,
        "backend": "jellyfin_plugin",
    }


async def try_plugin_search(state: Any, query: str, *, limit: int = 20) -> list[dict[str, Any]] | None:
    """Delegate YouTube search to ``youtube-jellyfin`` when opted in; return ``None`` to fall back."""
    if resolve_youtube_backend(state) != "jellyfin_plugin":
        return None
    base, key = _jellyfin_target(state)
    if not base or not query.strip():
        return None
    try:
        async with httpx.AsyncClient(timeout=10.0) as client:
            resp = await client.get(
                f"{base}/api/youtubePlugin/search",
                headers=_headers(key),
                params={"q": query.strip(), "query": query.strip(), "limit": max(1, min(50, limit))},
            )
            if resp.status_code != 200:
                return None
            raw = resp.json() if resp.content else []
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("youtube-jellyfin search fallback for %r: %s", query, exc)
        return None
    entries = raw if isinstance(raw, list) else (raw.get("items") or raw.get("results") or raw.get("videos") or [])
    items: list[dict[str, Any]] = []
    for entry in entries:
        if not isinstance(entry, dict):
            continue
        vid = str(entry.get("videoId") or entry.get("VideoId") or entry.get("id") or "").strip()
        if not vid:
            continue
        items.append({
            "id": vid,
            "video_id": vid,
            "title": str(entry.get("title") or entry.get("Title") or vid),
            "channel_name": str(entry.get("channelTitle") or entry.get("ChannelTitle") or entry.get("author") or ""),
            "channel_id": str(entry.get("channelId") or entry.get("ChannelId") or ""),
            "duration": int(entry.get("durationSeconds") or entry.get("duration") or 0),
            "thumbnail": str(entry.get("thumbnailUrl") or entry.get("thumbnail") or f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg"),
            "backend": "jellyfin_plugin",
        })
    return items
