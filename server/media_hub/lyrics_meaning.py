# SPDX-License-Identifier: GPL-3.0-only
"""Cached Genius song meaning & context lookup with bounded timeouts and graceful fallback."""

from __future__ import annotations

import logging
import re
import time
from collections import OrderedDict
from typing import Any

import httpx
from fastapi import APIRouter, Depends

_LOGGER = logging.getLogger("media_hub.lyrics_meaning")
_GENIUS_SEARCH_URL = "https://genius.com/api/search/multi"
_CACHE_TTL_S = 3600.0
_CACHE_MAX = 256
_MEANING_CACHE: OrderedDict[str, tuple[float, dict[str, Any]]] = OrderedDict()


def _normalize_key(title: str, artist: str) -> str:
    clean_t = re.sub(r"\s+", " ", title.strip().lower())
    clean_a = re.sub(r"\s+", " ", artist.strip().lower())
    return f"{clean_a}::{clean_t}"


async def fetch_song_meaning(title: str, artist: str = "", timeout_s: float = 5.0) -> dict[str, Any]:
    """Fetch public song context/metadata from Genius search API with safe empty fallback."""
    t_clean = title.strip()
    a_clean = artist.strip()
    if not t_clean:
        return {"found": False, "title": "", "artist": a_clean, "summary": "", "annotations": [], "source": "genius"}

    key = _normalize_key(t_clean, a_clean)
    cached = _MEANING_CACHE.get(key)
    if cached and (time.monotonic() - cached[0]) < _CACHE_TTL_S:
        _MEANING_CACHE.move_to_end(key)
        return dict(cached[1])

    query = f"{t_clean} {a_clean}".strip()
    fallback: dict[str, Any] = {
        "found": False,
        "title": t_clean,
        "artist": a_clean,
        "summary": "",
        "url": "",
        "release_date": "",
        "annotations": [],
        "source": "genius",
    }
    try:
        async with httpx.AsyncClient(timeout=timeout_s, follow_redirects=True) as client:
            resp = await client.get(
                _GENIUS_SEARCH_URL,
                params={"q": query},
                headers={"User-Agent": "SmartHomeLauncher-MediaHub/1.0", "Accept": "application/json"},
            )
            resp.raise_for_status()
            data = resp.json()
    except (httpx.HTTPError, ValueError, TimeoutError) as exc:
        _LOGGER.debug("Genius song meaning lookup skipped for %r: %s", query, exc)
        return fallback

    sections = ((data or {}).get("response") or {}).get("sections") or []
    best_hit: dict[str, Any] | None = None
    for section in sections:
        if section.get("type") not in ("song", "top_hit"):
            continue
        for hit in section.get("hits") or []:
            if hit.get("type") == "song" and isinstance(hit.get("result"), dict):
                best_hit = hit["result"]
                break
        if best_hit is not None:
            break

    if not best_hit:
        return fallback

    primary_artist = str((best_hit.get("primary_artist") or {}).get("name") or a_clean)
    release = str(best_hit.get("release_date_for_display") or "")
    page_views = (best_hit.get("stats") or {}).get("pageviews")
    annotations: list[dict[str, str]] = []
    if best_hit.get("annotation_count"):
        annotations.append(
            {
                "label": "Community Annotations",
                "text": f"{best_hit['annotation_count']} annotations available on Genius for \"{best_hit.get('title', t_clean)}\".",
            }
        )
    if release:
        annotations.append({"label": "Release Date", "text": release})
    if page_views:
        annotations.append({"label": "Genius Views", "text": f"{int(page_views):,}"})

    result: dict[str, Any] = {
        "found": True,
        "title": str(best_hit.get("title") or t_clean),
        "artist": primary_artist,
        "summary": str(best_hit.get("full_title") or f"{t_clean} by {primary_artist}"),
        "url": str(best_hit.get("url") or ""),
        "thumbnail": str(best_hit.get("song_art_image_thumbnail_url") or ""),
        "release_date": release,
        "annotations": annotations,
        "source": "genius",
    }
    _MEANING_CACHE[key] = (time.monotonic(), result)
    _MEANING_CACHE.move_to_end(key)
    while len(_MEANING_CACHE) > _CACHE_MAX:
        _MEANING_CACHE.popitem(last=False)
    return dict(result)


def build_lyrics_meaning_router(get_user: Any) -> APIRouter:
    router = APIRouter()

    @router.get("/api/v1/lyrics/meaning", dependencies=[Depends(get_user)])
    async def get_lyrics_meaning(title: str = "", artist: str = "") -> dict[str, Any]:
        return await fetch_song_meaning(title=title, artist=artist)

    return router
