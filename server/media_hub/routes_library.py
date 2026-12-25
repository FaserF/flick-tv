# SPDX-License-Identifier: GPL-3.0-only
"""Library, home shelves, filtered multi-plugin search, collection detail, history, and cache routes."""

from __future__ import annotations

import asyncio
import json
import logging
import os
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends

from .auth import AuthPrincipal
from .search_normalizer import normalize_search_entries

_LOGGER = logging.getLogger("media_hub.routes_library")


def _likes_store_path(state: Any) -> Path:
    custom = getattr(state, "user_likes_path", None)
    if custom:
        return Path(custom)
    base = Path(os.getenv("DATA_DIR", "/data"))
    return base / "user_library_likes.json"


def _load_user_likes_map(state: Any) -> dict[str, list[dict[str, Any]]]:
    path = _likes_store_path(state)
    if not path.is_file():
        return {}
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(raw, dict):
            return {
                str(uid): [item for item in items if isinstance(item, dict)]
                for uid, items in raw.items()
                if isinstance(items, list)
            }
    except (OSError, ValueError) as exc:
        _LOGGER.warning("Could not load user_library_likes.json: %s", exc)
    return {}


def _save_user_likes_map(state: Any, data: dict[str, list[dict[str, Any]]]) -> None:
    path = _likes_store_path(state)
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
        os.replace(tmp, path)
    except OSError as exc:
        _LOGGER.warning("Could not save user_library_likes.json: %s", exc)

DEFAULT_NCS_TRACKS: list[dict[str, Any]] = [
    {
        "title": "On & On (feat. Daniel Levi)",
        "artist": "Cartoon",
        "subtitle": "NCS Release · Default Test Track",
        "album": "NoCopyrightSounds",
        "provider": "ncs_default",
        "type": "track",
        "duration_s": 208,
        "artwork": "https://i.ytimg.com/vi/K4DyBUG242c/hqdefault.jpg",
    },
    {
        "title": "Invincible",
        "artist": "DEAF KEV",
        "subtitle": "NCS Release · Default Test Track",
        "album": "NoCopyrightSounds",
        "provider": "ncs_default",
        "type": "track",
        "duration_s": 273,
        "artwork": "https://i.ytimg.com/vi/J2X5mJ3HDYE/hqdefault.jpg",
    },
]


def build_library_router(state: Any, get_user: Any, get_admin: Any) -> APIRouter:
    router = APIRouter()
    user_auth = [Depends(get_user)]
    admin_auth = [Depends(get_admin)]

    @router.get("/api/v1/search", dependencies=user_auth)
    async def search(
        q: str = "",
        limit: int = 20,
        item_type: str = "",
        source: str = "",
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        if not q.strip():
            return {"query": q, "items": [], "results": [], "bridge": None, "extensions": [], "sources": []}
        ext_task = asyncio.to_thread(state.extensions.call_additive, "search", {"query": q, "limit": limit})
        bridge_task = (
            asyncio.sleep(0, result=None)
            if principal.role == "guest"
            else state.query_private_bridge("search", {"query": q, "limit": limit})
        )
        ext_hits, bridge_hits = await asyncio.gather(ext_task, bridge_task, return_exceptions=True)
        ext_list = ext_hits if isinstance(ext_hits, list) else []
        bridge_val = None if isinstance(bridge_hits, Exception) else bridge_hits
        results = list(ext_list)
        if bridge_val:
            results.insert(0, {"extension_id": "private.spotify.cdp.bridge", "result": bridge_val})
        items = normalize_search_entries(results)
        sources = sorted({str(it.get("provider") or "") for it in items if it.get("provider")})
        if source.strip():
            src_low = source.strip().lower()
            items = [it for it in items if str(it.get("provider") or "").lower() == src_low]
        if item_type.strip() and item_type.strip().lower() != "all":
            t_low = item_type.strip().lower()
            items = [it for it in items if str(it.get("type") or "track").lower() == t_low]
        return {
            "query": q,
            "items": items,
            "sources": sources,
            "bridge": bridge_val,
            "extensions": ext_list,
            "results": results,
        }

    @router.get("/api/v1/library", dependencies=user_auth)
    async def get_library(
        section: str = "overview",
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        home_ext = await asyncio.to_thread(state.extensions.call_additive, "home", {}) if section == "home" else []
        shelves = await asyncio.to_thread(state.home_shelves) if section == "home" else []
        bridge_lib = (
            None if principal.role == "guest" else await state.query_private_bridge("library", {"section": section})
        )
        return {"section": section, "bridge": bridge_lib, "extensions": home_ext, "shelves": shelves}

    @router.get("/api/v1/home", dependencies=user_auth)
    @router.get("/api/v1/library/home", dependencies=user_auth)
    async def get_home_shelves() -> dict[str, Any]:
        shelves = await asyncio.to_thread(state.home_shelves)
        if not shelves:
            await state.warm_extensions()
            shelves = await asyncio.to_thread(state.home_shelves)
        has_ncs_shelf = any(str(s.get("id") or "") == "default-ncs-test" for s in shelves)
        if not has_ncs_shelf and len(shelves) < 2:
            shelves = [
                {
                    "id": "default-ncs-test",
                    "title": "Quick Test · NCS Favorites",
                    "layout": "featured",
                    "items": [dict(t) for t in DEFAULT_NCS_TRACKS],
                },
                *shelves,
            ]
        return {
            "shelves": shelves,
            "ui_look": state.extensions.active_ui_look(),
        }

    @router.get("/api/v1/history/recent", dependencies=user_auth)
    async def get_recent_history() -> dict[str, Any]:
        stats = await state.cache.get_liked_and_frequent()
        items = stats.get("frequent") or stats.get("recent") or []
        return {"items": items, "liked": stats.get("liked") or []}

    @router.post("/api/v1/extensions/tap", dependencies=user_auth)
    @router.post("/api/v1/collection/detail", dependencies=user_auth)
    async def tap_extension_item(payload: dict[str, Any]) -> dict[str, Any]:
        ans = await asyncio.to_thread(state.extensions.call_ordered, "tap", payload)
        return {"handled": ans is not None, "result": ans}

    @router.get("/api/v1/cache/stats", dependencies=user_auth)
    async def get_cache_stats() -> dict[str, Any]:
        stats = await state.cache.get_liked_and_frequent()
        return {
            "backend": state.db.backend,
            "max_mb": state.cache.max_mb,
            "ttl_days": state.cache.ttl_days,
            **stats,
        }

    @router.post("/api/v1/cache/clear", dependencies=admin_auth)
    async def clear_cache() -> dict[str, Any]:
        await state.db.prune_expired_cache(0)
        return {"ok": True}

    @router.get("/api/v1/user/likes", dependencies=user_auth)
    @router.get("/api/v1/user/liked", dependencies=user_auth)
    async def list_user_likes(principal: AuthPrincipal = Depends(get_user)) -> dict[str, Any]:
        stats = await state.cache.get_liked_and_frequent()
        cache_items = [it for it in (stats.get("liked") or []) if isinstance(it, dict)]
        user_items = _load_user_likes_map(state).get(principal.user_id, [])
        merged: list[dict[str, Any]] = []
        seen: set[str] = set()
        for item in [*user_items, *cache_items]:
            key = str(
                item.get("canonical_key")
                or item.get("track_id")
                or item.get("id")
                or f"{item.get('artist', '')}:{item.get('title', '')}"
            ).strip()
            if not key or key in seen:
                continue
            seen.add(key)
            merged.append(item)
        return {"items": merged, "liked": merged, "count": len(merged), "user_id": principal.user_id}

    @router.post("/api/v1/user/like", dependencies=user_auth)
    async def toggle_user_like(
        track: dict[str, Any],
        liked: bool | None = None,
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        tid = str(track.get("track_id") or track.get("id") or "").strip()
        normalized = dict(track)
        if tid:
            normalized["id"] = tid
            normalized["track_id"] = tid
            normalized.setdefault("title", tid)
        is_liked = bool(liked if liked is not None else track.get("liked", True))
        ckey = await state.cache.set_liked(normalized, is_liked)

        likes_map = _load_user_likes_map(state)
        existing = likes_map.get(principal.user_id, [])
        kept = [
            it
            for it in existing
            if str(it.get("canonical_key") or "") != ckey
            and (not tid or str(it.get("track_id") or it.get("id") or "") != tid)
        ]
        if is_liked:
            kept.insert(
                0,
                {
                    "id": tid or ckey,
                    "track_id": tid or ckey,
                    "canonical_key": ckey,
                    "title": str(normalized.get("title") or "Unknown"),
                    "artist": str(normalized.get("artist") or "Unknown"),
                    "album": str(normalized.get("album") or ""),
                    "artwork": str(normalized.get("artwork") or normalized.get("artwork_url") or ""),
                    "duration_s": float(normalized.get("duration_s") or normalized.get("duration") or 0.0),
                    "isrc": str(normalized.get("isrc") or ""),
                    "liked": True,
                },
            )
        likes_map[principal.user_id] = kept[:500]
        _save_user_likes_map(state, likes_map)
        if hasattr(state, "sync_revision"):
            state.sync_revision.bump("user_like")
        return {
            "ok": True,
            "canonical_key": ckey,
            "track_id": tid or ckey,
            "liked": is_liked,
            "total_likes": len(likes_map[principal.user_id]),
        }

    @router.delete("/api/v1/user/like", dependencies=user_auth)
    async def remove_user_like(
        track_id: str = "",
        id: str = "",
        title: str = "",
        artist: str = "",
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        tid = (track_id or id).strip()
        ckey = await state.cache.set_liked({"id": tid, "track_id": tid, "title": title or tid, "artist": artist}, False)
        likes_map = _load_user_likes_map(state)
        existing = likes_map.get(principal.user_id, [])
        likes_map[principal.user_id] = [
            it
            for it in existing
            if str(it.get("canonical_key") or "") != ckey
            and (not tid or str(it.get("track_id") or it.get("id") or "") != tid)
        ]
        _save_user_likes_map(state, likes_map)
        if hasattr(state, "sync_revision"):
            state.sync_revision.bump("user_like")
        return {"ok": True, "canonical_key": ckey, "track_id": tid or ckey, "liked": False}

    @router.post("/api/v1/resolve/trackinfo", dependencies=user_auth)
    async def resolve_track_info(track: dict[str, Any]) -> dict[str, Any]:
        ext_info = await asyncio.to_thread(state.extensions.call_ordered, "trackinfo", track)
        return {
            "ok": True,
            "track": track,
            "metadata": ext_info.get("result") if isinstance(ext_info, dict) else None,
            "extension_id": ext_info.get("extension_id") if isinstance(ext_info, dict) else None,
        }

    return router
