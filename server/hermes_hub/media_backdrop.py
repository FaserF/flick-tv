"""Intelligent media backdrop / band fanart resolver (`/api/v1/media/backdrop`).

Resolves high-resolution widescreen backdrops or artist fanart for active media playback:
1. YouTube video_id -> probes `maxresdefault.jpg` / `sddefault.jpg`
2. Music artist -> TheAudioDB public fanart/wide thumb -> Deezer `picture_xl`
3. Album / track fallback -> iTunes Search API 1200x1200 artwork
4. Provided `artwork_url` fallback
Uses a 6-hour in-memory TTL cache (max 512 entries).
"""

from __future__ import annotations

import logging
import time
from typing import Any
from urllib.parse import quote_plus

import aiohttp
from aiohttp import web

log = logging.getLogger("hub.media_backdrop")
media_backdrop_routes = web.RouteTableDef()

_CACHE_TTL_SECONDS = 6 * 3600
_CACHE_MAX_ENTRIES = 512
_REQUEST_TIMEOUT = aiohttp.ClientTimeout(total=3.5)
_HEADERS = {"User-Agent": "SmartHomeLauncher/1.0 (Media Backdrop Resolver)"}

_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}


def _cache_key(media_type: str, artist: str, title: str, album: str, video_id: str) -> str:
    return "|".join(
        part.strip().lower() for part in (media_type, video_id, artist, title, album)
    )


def _store_cache(key: str, payload: dict[str, Any]) -> None:
    if len(_CACHE) >= _CACHE_MAX_ENTRIES:
        oldest_key = min(_CACHE.items(), key=lambda item: item[1][0])[0]
        _CACHE.pop(oldest_key, None)
    _CACHE[key] = (time.time(), payload)


def _clean_artist(raw: str) -> str:
    for sep in (" feat. ", " ft. ", " & ", ", "):
        if sep in raw:
            return raw.split(sep, 1)[0].strip()
    return raw.strip()


async def _resolve_youtube_backdrop(session: aiohttp.ClientSession, video_id: str) -> dict[str, Any] | None:
    clean_id = video_id.strip()
    if not clean_id:
        return None
    for variant, is_wide in (("maxresdefault.jpg", True), ("sddefault.jpg", False), ("hqdefault.jpg", False)):
        url = f"https://i.ytimg.com/vi/{clean_id}/{variant}"
        try:
            async with session.head(url, headers=_HEADERS) as resp:
                if resp.status == 200:
                    return {
                        "ok": True,
                        "backdrop_url": url,
                        "artwork_url": url,
                        "source": "youtube",
                        "artist_name": "",
                        "is_widescreen": is_wide,
                    }
        except (aiohttp.ClientError, TimeoutError) as exc:
            log.debug("YouTube backdrop probe failed for %s (%s): %s", clean_id, variant, exc)
    return None


async def _resolve_theaudiodb(session: aiohttp.ClientSession, artist: str) -> dict[str, Any] | None:
    clean = _clean_artist(artist)
    if not clean:
        return None
    url = f"https://www.theaudiodb.com/api/v1/json/2/search.php?s={quote_plus(clean)}"
    try:
        async with session.get(url, headers=_HEADERS) as resp:
            if resp.status != 200:
                return None
            data = await resp.json(content_type=None)
            artists = data.get("artists") or []
            if not artists:
                return None
            first = artists[0]
            fanart = (
                str(first.get("strArtistFanart") or "").strip()
                or str(first.get("strArtistFanart2") or "").strip()
                or str(first.get("strArtistWideThumb") or "").strip()
            )
            thumb = str(first.get("strArtistThumb") or "").strip()
            if fanart.startswith("http"):
                return {
                    "ok": True,
                    "backdrop_url": fanart,
                    "artwork_url": thumb if thumb.startswith("http") else fanart,
                    "source": "theaudiodb",
                    "artist_name": str(first.get("strArtist") or clean),
                    "is_widescreen": True,
                }
            if thumb.startswith("http"):
                return {
                    "ok": True,
                    "backdrop_url": thumb,
                    "artwork_url": thumb,
                    "source": "theaudiodb_thumb",
                    "artist_name": str(first.get("strArtist") or clean),
                    "is_widescreen": False,
                }
    except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
        log.debug("TheAudioDB lookup failed for '%s': %s", clean, exc)
    return None


async def _resolve_deezer_artist(session: aiohttp.ClientSession, artist: str) -> dict[str, Any] | None:
    clean = _clean_artist(artist)
    if not clean:
        return None
    url = f"https://api.deezer.com/search/artist?q={quote_plus(clean)}&limit=1"
    try:
        async with session.get(url, headers=_HEADERS) as resp:
            if resp.status != 200:
                return None
            data = await resp.json(content_type=None)
            rows = data.get("data") or []
            if not rows:
                return None
            first = rows[0]
            pic = str(first.get("picture_xl") or first.get("picture_big") or "").strip()
            if pic.startswith("http"):
                return {
                    "ok": True,
                    "backdrop_url": pic,
                    "artwork_url": pic,
                    "source": "deezer",
                    "artist_name": str(first.get("name") or clean),
                    "is_widescreen": False,
                }
    except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
        log.debug("Deezer artist lookup failed for '%s': %s", clean, exc)
    return None


async def _resolve_itunes_artwork(session: aiohttp.ClientSession, artist: str, title: str, album: str) -> dict[str, Any] | None:
    term = " ".join(p.strip() for p in (artist, album or title) if p.strip())
    if not term:
        return None
    url = f"https://itunes.apple.com/search?term={quote_plus(term)}&media=music&limit=1"
    try:
        async with session.get(url, headers=_HEADERS) as resp:
            if resp.status != 200:
                return None
            data = await resp.json(content_type=None)
            rows = data.get("results") or []
            if not rows:
                return None
            first = rows[0]
            art = str(first.get("artworkUrl100") or "").strip()
            if art.startswith("http"):
                hi_res = art.replace("100x100bb", "1200x1200bb")
                return {
                    "ok": True,
                    "backdrop_url": hi_res,
                    "artwork_url": hi_res,
                    "source": "itunes",
                    "artist_name": str(first.get("artistName") or artist),
                    "is_widescreen": False,
                }
    except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
        log.debug("iTunes artwork lookup failed for '%s': %s", term, exc)
    return None


async def resolve_media_backdrop(
    *,
    artist: str = "",
    title: str = "",
    album: str = "",
    media_type: str = "music",
    artwork_url: str = "",
    video_id: str = "",
    session: aiohttp.ClientSession | None = None,
) -> dict[str, Any]:
    """Resolve the best available backdrop/fanart URL with 6h TTL caching."""
    key = _cache_key(media_type, artist, title, album, video_id)
    now = time.time()
    cached = _CACHE.get(key)
    if cached and (now - cached[0] < _CACHE_TTL_SECONDS):
        return cached[1]

    owns_session = session is None
    if owns_session:
        session = aiohttp.ClientSession(timeout=_REQUEST_TIMEOUT)
    try:
        result: dict[str, Any] | None = None
        if video_id:
            result = await _resolve_youtube_backdrop(session, video_id)
        if result is None and artist:
            result = await _resolve_theaudiodb(session, artist)
        if result is None and artist:
            result = await _resolve_deezer_artist(session, artist)
        if result is None and (artist or title or album):
            result = await _resolve_itunes_artwork(session, artist, title, album)
        if result is None:
            fallback = artwork_url.strip() if artwork_url.strip().startswith("http") else ""
            result = {
                "ok": bool(fallback),
                "backdrop_url": fallback,
                "artwork_url": fallback,
                "source": "direct_fallback" if fallback else "none",
                "artist_name": artist.strip(),
                "is_widescreen": False,
            }
        _store_cache(key, result)
        return result
    finally:
        if owns_session:
            await session.close()


@media_backdrop_routes.get("/api/v1/media/backdrop")
async def media_backdrop_endpoint(request: web.Request) -> web.Response:
    """HTTP endpoint resolving widescreen band fanart or high-res cover art for active media."""
    payload = await resolve_media_backdrop(
        artist=request.query.get("artist", ""),
        title=request.query.get("title", ""),
        album=request.query.get("album", ""),
        media_type=request.query.get("media_type", "music"),
        artwork_url=request.query.get("artwork_url", ""),
        video_id=request.query.get("video_id", ""),
    )
    return web.json_response(payload)
