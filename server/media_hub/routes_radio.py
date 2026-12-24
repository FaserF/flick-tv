# SPDX-License-Identifier: GPL-3.0-only
"""HTTPS-only Radio Browser proxy and local favorites store for Media Hub."""

from __future__ import annotations

import json
import logging
import os
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

import httpx
from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel

_LOGGER = logging.getLogger("media_hub.radio")
RADIO_BROWSER_API = "https://de1.api.radio-browser.info/json"
_FAVORITES_FILE = "radio_favorites.json"


def _is_https_url(raw: str) -> bool:
    try:
        parsed = urlparse((raw or "").strip())
        return parsed.scheme.lower() == "https" and bool(parsed.netloc)
    except ValueError:
        return False


def _sanitize_station(raw: dict[str, Any]) -> dict[str, Any] | None:
    stream_url = str(raw.get("url_resolved") or raw.get("url") or "").strip()
    if not _is_https_url(stream_url):
        return None
    favicon = str(raw.get("favicon") or "").strip()
    return {
        "stationuuid": str(raw.get("stationuuid") or raw.get("id") or stream_url),
        "name": str(raw.get("name") or "Unknown Station").strip()[:120],
        "stream_url": stream_url,
        "favicon": favicon if _is_https_url(favicon) else "",
        "country": str(raw.get("country") or "").strip()[:80],
        "countrycode": str(raw.get("countrycode") or "").strip()[:8],
        "tags": str(raw.get("tags") or "").strip()[:200],
        "codec": str(raw.get("codec") or "MP3").strip()[:16],
        "bitrate": int(raw.get("bitrate") or 0),
        "votes": int(raw.get("votes") or 0),
    }


def _favorites_path() -> Path:
    return Path(os.getenv("DATA_DIR", "/data")) / _FAVORITES_FILE


def load_radio_favorites(path: Path | None = None) -> list[dict[str, Any]]:
    target = path or _favorites_path()
    if not target.is_file():
        return []
    try:
        data = json.loads(target.read_text(encoding="utf-8"))
        return [s for s in data if isinstance(s, dict) and _is_https_url(str(s.get("stream_url") or ""))] if isinstance(data, list) else []
    except (OSError, ValueError) as exc:
        _LOGGER.debug("Could not read radio favorites: %s", exc)
        return []


def save_radio_favorites(items: list[dict[str, Any]], path: Path | None = None) -> None:
    target = path or _favorites_path()
    try:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(items, indent=2, ensure_ascii=False), encoding="utf-8")
    except OSError as exc:
        _LOGGER.warning("Could not save radio favorites at %s: %s", target, exc)


class RadioFavoritePayload(BaseModel):
    stationuuid: str
    name: str
    stream_url: str
    favicon: str = ""
    country: str = ""
    countrycode: str = ""
    tags: str = ""
    codec: str = "MP3"
    bitrate: int = 0


def build_radio_router(get_user: Any) -> APIRouter:
    router = APIRouter()
    user_auth = [Depends(get_user)]

    @router.get("/api/v1/radio/top", dependencies=user_auth)
    async def radio_top(limit: int = 30) -> dict[str, Any]:
        capped = max(1, min(limit, 100))
        try:
            async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
                resp = await client.get(
                    f"{RADIO_BROWSER_API}/stations/topvote/{capped}",
                    params={"hidebroken": "true"},
                    headers={"User-Agent": "SmartHomeLauncher-MediaHub/1.0"},
                )
                resp.raise_for_status()
                raw_list = resp.json() if isinstance(resp.json(), list) else []
        except (httpx.HTTPError, ValueError) as exc:
            _LOGGER.warning("Radio Browser top lookup failed: %s", exc)
            return {"stations": [], "error": "radio_browser_unavailable"}
        stations = [s for item in raw_list if isinstance(item, dict) and (s := _sanitize_station(item)) is not None]
        return {"stations": stations}

    @router.get("/api/v1/radio/search", dependencies=user_auth)
    async def radio_search(q: str = "", tag: str = "", limit: int = 30) -> dict[str, Any]:
        capped = max(1, min(limit, 100))
        params: dict[str, Any] = {"limit": capped, "hidebroken": "true", "order": "votes", "reverse": "true"}
        if q.strip():
            params["name"] = q.strip()
        if tag.strip():
            params["tag"] = tag.strip()
        try:
            async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
                resp = await client.get(
                    f"{RADIO_BROWSER_API}/stations/search",
                    params=params,
                    headers={"User-Agent": "SmartHomeLauncher-MediaHub/1.0"},
                )
                resp.raise_for_status()
                raw_list = resp.json() if isinstance(resp.json(), list) else []
        except (httpx.HTTPError, ValueError) as exc:
            _LOGGER.warning("Radio Browser search failed: %s", exc)
            return {"stations": [], "query": q, "error": "radio_browser_unavailable"}
        stations = [s for item in raw_list if isinstance(item, dict) and (s := _sanitize_station(item)) is not None]
        return {"stations": stations, "query": q, "tag": tag}

    @router.get("/api/v1/radio/favorites", dependencies=user_auth)
    async def list_favorites() -> dict[str, Any]:
        return {"favorites": load_radio_favorites()}

    @router.post("/api/v1/radio/favorites", dependencies=user_auth)
    async def add_favorite(payload: RadioFavoritePayload) -> dict[str, Any]:
        if not _is_https_url(payload.stream_url):
            raise HTTPException(status_code=400, detail="Only HTTPS radio streams are permitted")
        clean = _sanitize_station(payload.model_dump())
        if clean is None:
            raise HTTPException(status_code=400, detail="Invalid radio station payload")
        favs = [f for f in load_radio_favorites() if f.get("stationuuid") != clean["stationuuid"]]
        favs.insert(0, clean)
        save_radio_favorites(favs)
        return {"ok": True, "station": clean, "favorites": favs}

    @router.delete("/api/v1/radio/favorites/{station_id}", dependencies=user_auth)
    async def delete_favorite(station_id: str) -> dict[str, Any]:
        favs = [f for f in load_radio_favorites() if f.get("stationuuid") != station_id]
        save_radio_favorites(favs)
        return {"ok": True, "favorites": favs}

    return router
