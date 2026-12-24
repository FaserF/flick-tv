# SPDX-License-Identifier: GPL-3.0-only
"""Cached SponsorBlock (9-cat), DeArrow, RYD, comments, and signed runtime config helpers."""

from __future__ import annotations

import hashlib
import json
import logging
import time
from pathlib import Path
from typing import Any
from urllib.parse import quote, urlencode

import httpx

from .sponsorblock import ALL_SPONSORBLOCK_CATEGORIES
from .video_ytdlp_resolver import fetch_comments_ytdlp

_LOGGER = logging.getLogger("media_hub.video_enhancements")

_SPONSORBLOCK_API = "https://sponsor.ajay.app/api/skipSegments"
_DEARROW_API = "https://sponsor.ajay.app/api/branding"
_RYD_API = "https://returnyoutubedislikeapi.com/votes"
_DEFAULT_CONFIG_PATH = (
    Path(__file__).resolve().parents[2] / "runtime-config" / "video-extractor-config.json"
)


class _TTLCache:
    """Simple bounded in-memory TTL cache for metadata enhancement responses."""

    def __init__(self, ttl_s: float, max_entries: int = 512) -> None:
        self._ttl_s = ttl_s
        self._max_entries = max_entries
        self._store: dict[str, tuple[float, Any]] = {}

    def get(self, key: str) -> Any | None:
        entry = self._store.get(key)
        if entry is None:
            return None
        expires_at, value = entry
        if time.monotonic() >= expires_at:
            self._store.pop(key, None)
            return None
        return value

    def set(self, key: str, value: Any) -> None:
        if len(self._store) >= self._max_entries:
            oldest = next(iter(self._store), None)
            if oldest is not None:
                self._store.pop(oldest, None)
        self._store[key] = (time.monotonic() + self._ttl_s, value)

    def clear(self) -> None:
        self._store.clear()


_sponsor_cache = _TTLCache(ttl_s=300.0)
_dearrow_cache = _TTLCache(ttl_s=900.0)
_ryd_cache = _TTLCache(ttl_s=600.0)


def clear_enhancement_caches() -> None:
    """Clear all in-memory enhancement caches (used by tests and maintenance endpoints)."""
    _sponsor_cache.clear()
    _dearrow_cache.clear()
    _ryd_cache.clear()


async def fetch_sponsor_segments(client: httpx.AsyncClient, video_id: str) -> list[dict[str, Any]]:
    """Fetch all 9 SponsorBlock categories for a video with TTL caching."""
    cached = _sponsor_cache.get(video_id)
    if cached is not None:
        return list(cached)
    try:
        params = {
            "videoID": video_id,
            "categories": json.dumps(list(ALL_SPONSORBLOCK_CATEGORIES)),
        }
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
                        "action_type": str(entry.get("actionType") or "skip"),
                    }
                )
        _sponsor_cache.set(video_id, out)
        return list(out)
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("SponsorBlock lookup failed for %s: %s", video_id, exc)
        return []


async def fetch_dearrow(client: httpx.AsyncClient, video_id: str) -> dict[str, Any]:
    """Fetch crowd-sourced DeArrow replacement titles and thumbnails with TTL caching."""
    cached = _dearrow_cache.get(video_id)
    if cached is not None:
        return dict(cached)
    empty: dict[str, Any] = {
        "video_id": video_id,
        "found": False,
        "title": "",
        "thumbnail_url": "",
        "titles": [],
        "thumbnails": [],
        "random_time": None,
    }
    try:
        resp = await client.get(f"{_DEARROW_API}?{urlencode({'videoID': video_id})}")
        if resp.status_code != 200:
            return empty
        data = resp.json()
        if not isinstance(data, dict):
            return empty
        raw_titles = data.get("titles") if isinstance(data.get("titles"), list) else []
        raw_thumbs = data.get("thumbnails") if isinstance(data.get("thumbnails"), list) else []
        titles = [
            {
                "title": str(t.get("title") or "").strip(),
                "original": bool(t.get("original", False)),
                "votes": int(t.get("votes") or 0),
                "locked": bool(t.get("locked", False)),
            }
            for t in raw_titles
            if isinstance(t, dict) and str(t.get("title") or "").strip()
        ]
        thumbnails = [
            {
                "timestamp": t.get("timestamp"),
                "original": bool(t.get("original", False)),
                "votes": int(t.get("votes") or 0),
                "locked": bool(t.get("locked", False)),
            }
            for t in raw_thumbs
            if isinstance(t, dict)
        ]
        best_title = next((t["title"] for t in titles if not t["original"]), titles[0]["title"] if titles else "")
        best_thumb = next((t for t in thumbnails if not t["original"] and t.get("timestamp") is not None), None)
        thumb_url = ""
        if best_thumb is not None:
            ts_val = quote(str(best_thumb["timestamp"]))
            thumb_url = f"https://dearrow-thumb.ajay.app/api/v1/getThumbnail?videoID={quote(video_id)}&time={ts_val}"
        result: dict[str, Any] = {
            "video_id": video_id,
            "found": bool(titles or thumbnails),
            "title": best_title,
            "thumbnail_url": thumb_url,
            "titles": titles,
            "thumbnails": thumbnails,
            "random_time": data.get("randomTime"),
        }
        _dearrow_cache.set(video_id, result)
        return dict(result)
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("DeArrow lookup failed for %s: %s", video_id, exc)
        return empty


async def fetch_ryd(client: httpx.AsyncClient, video_id: str) -> dict[str, Any]:
    """Fetch Return YouTube Dislike counts and rating with TTL caching."""
    cached = _ryd_cache.get(video_id)
    if cached is not None:
        return dict(cached)
    empty: dict[str, Any] = {
        "video_id": video_id,
        "found": False,
        "likes": 0,
        "dislikes": 0,
        "rating": 0.0,
        "view_count": 0,
        "deleted": False,
    }
    try:
        resp = await client.get(f"{_RYD_API}?{urlencode({'videoId': video_id})}")
        if resp.status_code != 200:
            return empty
        data = resp.json()
        if not isinstance(data, dict):
            return empty
        result: dict[str, Any] = {
            "video_id": video_id,
            "found": True,
            "likes": int(data.get("likes") or 0),
            "dislikes": int(data.get("dislikes") or 0),
            "rating": float(data.get("rating") or 0.0),
            "view_count": int(data.get("viewCount") or 0),
            "deleted": bool(data.get("deleted", False)),
        }
        _ryd_cache.set(video_id, result)
        return dict(result)
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("RYD lookup failed for %s: %s", video_id, exc)
        return empty


async def fetch_comments(
    video_id: str,
    limit: int = 25,
    *,
    client: httpx.AsyncClient | None = None,
    piped_bases: list[str] | None = None,
) -> dict[str, Any]:
    """Fetch top video comments via yt-dlp first, falling back to Piped API bases."""
    safe_limit = max(1, min(limit, 100))
    ytdlp_comments = await fetch_comments_ytdlp(video_id, limit=safe_limit)
    if ytdlp_comments:
        return {"video_id": video_id, "source": "ytdlp", "comments": ytdlp_comments, "nextpage": None}

    bases = piped_bases or ["https://pipedapi.kavin.rocks"]
    own_client = client is None
    active_client = client or httpx.AsyncClient(timeout=8.0, follow_redirects=True)
    try:
        for base in bases:
            try:
                resp = await active_client.get(f"{base.rstrip('/')}/comments/{quote(video_id)}")
                if resp.status_code != 200:
                    continue
                data = resp.json()
                raw_comments = data.get("comments") if isinstance(data, dict) else None
                if not isinstance(raw_comments, list):
                    continue
                normalized = [
                    {
                        "id": str(c.get("commentId") or ""),
                        "author": str(c.get("author") or ""),
                        "text": str(c.get("commentText") or ""),
                        "likes": int(c.get("likeCount") or 0),
                        "published_at": str(c.get("commentedTime") or ""),
                        "pinned": bool(c.get("pinned", False)),
                    }
                    for c in raw_comments[:safe_limit]
                    if isinstance(c, dict)
                ]
                return {
                    "video_id": video_id,
                    "source": "piped",
                    "comments": normalized,
                    "nextpage": data.get("nextpage"),
                }
            except (httpx.HTTPError, ValueError, TypeError) as exc:
                _LOGGER.debug("Piped comments lookup failed via %s for %s: %s", base, video_id, exc)
    finally:
        if own_client:
            await active_client.aclose()

    return {"video_id": video_id, "source": "none", "comments": [], "nextpage": None}


def _fallback_runtime_config() -> dict[str, Any]:
    return {
        "schema_version": 1,
        "version": "fallback",
        "signature_algorithm": "sha256",
        "fallback_order": ["extension", "ytdlp", "piped"],
        "clients": [],
        "defaults": {
            "sponsorblock_enabled": True,
            "dearrow_enabled": True,
            "ryd_enabled": True,
            "prefer_original_audio": True,
        },
        "endpoints": {
            "sponsorblock_api": _SPONSORBLOCK_API,
            "dearrow_api": _DEARROW_API,
            "ryd_api": _RYD_API,
        },
    }


def load_signed_runtime_config(config_path: Path | None = None) -> tuple[dict[str, Any], str]:
    """Load runtime video extractor config JSON and return (payload, canonical_sha256)."""
    target = config_path or _DEFAULT_CONFIG_PATH
    payload: dict[str, Any]
    try:
        loaded = json.loads(target.read_text(encoding="utf-8"))
        payload = loaded if isinstance(loaded, dict) else _fallback_runtime_config()
    except (OSError, ValueError) as exc:
        _LOGGER.warning("Could not read runtime extractor config at %s: %s", target, exc)
        payload = _fallback_runtime_config()
    canonical = json.dumps(payload, sort_keys=True, separators=(",", ":")).encode("utf-8")
    digest = hashlib.sha256(canonical).hexdigest()
    return payload, digest
