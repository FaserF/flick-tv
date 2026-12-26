# SPDX-License-Identifier: GPL-3.0-only
"""Cinema REST proxy routes (Jellyfin/Emby), DVR timers, Watch Party v2, and FaserF plugin passthrough."""

from __future__ import annotations

import asyncio
import logging
import os
from typing import Any
from urllib.parse import quote, urlencode

import httpx
from fastapi import APIRouter, Depends, HTTPException, Query, Request
from fastapi.responses import Response

from .auth import AuthPrincipal, require_principal
from .cinema_streamhub import attach_streamhub_routes
from .cinema_watch_party import (
    build_watch_party_router,
    configured_cinema_servers,
    normalize_cinema_item,
    pick_cinema_server,
    resolve_cinema_user_id,
    validate_cinema_id,
    validate_plugin_subpath,
)

_LOGGER = logging.getLogger("media_hub.routes_cinema")


_USERS_SEG = "Users"


def _jf_user_url(base: str, uid: str, suffix: str) -> str:
    return f"{base}/{_USERS_SEG}/{quote(uid)}/{suffix}"


def build_cinema_router(state: Any, get_user: Any) -> APIRouter:
    """Create `/api/v1/cinema/*` routes for Cinema proxy, DVR, Watch Party v2, and FaserF plugins."""
    router = APIRouter(prefix="/api/v1/cinema", tags=["cinema"])
    user_auth = [Depends(get_user)]

    @router.get("/servers", dependencies=user_auth)
    async def cinema_servers(probe: bool = False) -> dict[str, Any]:
        out: list[dict[str, Any]] = []
        async with httpx.AsyncClient(timeout=5.0) as client:
            for srv in configured_cinema_servers(state):
                entry: dict[str, Any] = {
                    "id": srv["id"], "name": srv["name"], "type": srv["type"], "url": srv["url"],
                    "configured": True, "is_primary": srv["is_primary"], "iptv_enabled": srv["iptv_enabled"],
                }
                if probe:
                    try:
                        r = await client.get(f"{srv['url']}/System/Info/Public")
                        entry["online"] = r.status_code == 200
                        if r.status_code == 200 and isinstance(r.json(), dict):
                            entry["version"] = str(r.json().get("Version") or "")
                    except (httpx.HTTPError, ValueError) as exc:
                        _LOGGER.debug("Cinema server probe failed for %s: %s", srv["id"], exc)
                        entry["online"] = False
                out.append(entry)
        return {"configured": bool(out), "servers": out}

    @router.get("/libraries", dependencies=user_auth)
    async def cinema_libraries(server_id: str = "") -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            return {"configured": False, "server_id": "", "libraries": []}
        try:
            async with httpx.AsyncClient(timeout=8.0) as client:
                resp = await client.get(f"{srv['url']}/Library/VirtualFolders", headers={"X-Emby-Token": srv["api_key"]})
                resp.raise_for_status()
                raw = resp.json() or []
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema libraries error: {exc}") from exc
        libs = [
            {
                "id": str(f.get("ItemId") or ""), "name": str(f.get("Name") or ""),
                "collection_type": str(f.get("CollectionType") or ""),
                "image_url": f"{srv['url']}/Items/{f.get('ItemId')}/Images/Primary?maxWidth=640" if f.get("ItemId") else "",
            }
            for f in raw if isinstance(f, dict)
        ]
        return {"configured": True, "server_id": srv["id"], "libraries": libs}

    @router.get("/continue-watching", dependencies=user_auth)
    async def cinema_continue_watching(limit: int = Query(20, ge=1, le=50), server_id: str = "") -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            return {"configured": False, "server_id": "", "items": []}
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                uid = await resolve_cinema_user_id(client, srv)
                if not uid:
                    return {"configured": True, "server_id": srv["id"], "items": []}
                resp = await client.get(
                    _jf_user_url(srv["url"], uid, "Items/Resume"),
                    headers={"X-Emby-Token": srv["api_key"]},
                    params={"Limit": limit, "Fields": "Overview,RunTimeTicks,BackdropImageTags,SeriesName,UserData"},
                )
                resp.raise_for_status()
                items = (resp.json() or {}).get("Items") or []
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema continue-watching error: {exc}") from exc
        return {"configured": True, "server_id": srv["id"], "items": [normalize_cinema_item(it, srv) for it in items if isinstance(it, dict) and it.get("Id")]}

    @router.get("/items/{item_id}", dependencies=user_auth)
    async def cinema_item_detail(item_id: str, server_id: str = "") -> dict[str, Any]:
        clean_id = validate_cinema_id(item_id, "item_id")
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                uid = await resolve_cinema_user_id(client, srv)
                url = _jf_user_url(srv["url"], uid, f"Items/{quote(clean_id)}") if uid else f"{srv['url']}/Items/{quote(clean_id)}"
                resp = await client.get(url, headers={"X-Emby-Token": srv["api_key"]})
                if resp.status_code == 404:
                    raise HTTPException(status_code=404, detail="Cinema item not found.")
                resp.raise_for_status()
                raw = resp.json()
        except HTTPException:
            raise
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema item detail error: {exc}") from exc
        norm = normalize_cinema_item(raw if isinstance(raw, dict) else {}, srv)
        norm["genres"] = list(raw.get("Genres") or []) if isinstance(raw, dict) else []
        norm["chapters"] = list(raw.get("Chapters") or []) if isinstance(raw, dict) else []
        norm["media_sources"] = list(raw.get("MediaSources") or []) if isinstance(raw, dict) else []
        return {"configured": True, "server_id": srv["id"], "item": norm}

    @router.get("/search", dependencies=user_auth)
    async def cinema_search(
        q: str = Query(..., min_length=1), limit: int = Query(24, ge=1, le=100),
        media_types: str = Query("Movie,Series,Episode"), use_ai: bool = Query(True), server_id: str = "",
    ) -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        query = q.strip()
        if srv is None:
            return {"configured": False, "query": query, "source": "none", "items": []}
        headers = {"X-Emby-Token": srv["api_key"]}
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                uid = await resolve_cinema_user_id(client, srv)
                if use_ai:
                    try:
                        ai_resp = await client.get(f"{srv['url']}/AiSearch/Search", headers=headers, params={"query": query, "userId": uid, "limit": limit})
                        if ai_resp.status_code == 200:
                            ai_raw = ai_resp.json()
                            ai_items = ai_raw if isinstance(ai_raw, list) else (ai_raw.get("Items") or ai_raw.get("results") or [] if isinstance(ai_raw, dict) else [])
                            if ai_items:
                                return {
                                    "configured": True, "server_id": srv["id"], "query": query, "source": "ai_search",
                                    "items": [normalize_cinema_item(it, srv) for it in ai_items[:limit] if isinstance(it, dict) and it.get("Id")],
                                }
                    except (httpx.HTTPError, ValueError) as exc:
                        _LOGGER.debug("AiSearch fallback to native search: %s", exc)
                search_url = _jf_user_url(srv["url"], uid, "Items") if uid else f"{srv['url']}/Items"
                resp = await client.get(
                    search_url, headers=headers,
                    params={"searchTerm": query, "Recursive": "true", "Limit": limit, "IncludeItemTypes": media_types, "Fields": "Overview,RunTimeTicks,BackdropImageTags,SeriesName,UserData"},
                )
                resp.raise_for_status()
                items = (resp.json() or {}).get("Items") or []
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema search error: {exc}") from exc
        return {"configured": True, "server_id": srv["id"], "query": query, "source": srv["type"], "items": [normalize_cinema_item(it, srv) for it in items[:limit] if isinstance(it, dict) and it.get("Id")]}

    @router.get("/playback/{item_id}", dependencies=user_auth)
    async def cinema_playback(item_id: str, server_id: str = "") -> dict[str, Any]:
        clean_id = validate_cinema_id(item_id, "item_id")
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                uid = await resolve_cinema_user_id(client, srv)
                resp = await client.post(
                    f"{srv['url']}/Items/{quote(clean_id)}/PlaybackInfo",
                    headers={"X-Emby-Token": srv["api_key"]}, params={"UserId": uid} if uid else {}, json={},
                )
                resp.raise_for_status()
                data = resp.json() if isinstance(resp.json(), dict) else {}
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema playback info error: {exc}") from exc
        sources = data.get("MediaSources") if isinstance(data.get("MediaSources"), list) else []
        primary = sources[0] if sources and isinstance(sources[0], dict) else {}
        streams = primary.get("MediaStreams") if isinstance(primary.get("MediaStreams"), list) else []
        key_qs, static_qs = urlencode({"api_key": srv["api_key"]}), urlencode({"api_key": srv["api_key"], "Static": "true"})
        return {
            "configured": True, "server_id": srv["id"], "item_id": clean_id,
            "play_session_id": str(data.get("PlaySessionId") or ""),
            "direct_stream_url": f"{srv['url']}/Videos/{clean_id}/stream?{static_qs}",
            "hls_url": f"{srv['url']}/Videos/{clean_id}/master.m3u8?{key_qs}",
            "supports_direct_play": bool(primary.get("SupportsDirectPlay", True)),
            "supports_transcoding": bool(primary.get("SupportsTranscoding", True)),
            "media_sources": sources,
            "audio_streams": [s for s in streams if isinstance(s, dict) and s.get("Type") == "Audio"],
            "subtitle_streams": [s for s in streams if isinstance(s, dict) and s.get("Type") == "Subtitle"],
        }

    @router.post("/playstate", dependencies=user_auth)
    async def cinema_playstate(request: Request, server_id: str = "") -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        try:
            body = await request.json()
            if not isinstance(body, dict):
                raise TypeError("JSON object required")
        except (ValueError, TypeError) as exc:
            raise HTTPException(status_code=400, detail=f"Invalid playstate payload: {exc}") from exc
        clean_id = validate_cinema_id(str(body.get("item_id") or ""), "item_id")
        action = str(body.get("action") or "progress").strip().lower()
        if action not in ("start", "progress", "stop", "played", "unplayed"):
            raise HTTPException(status_code=400, detail=f"Unsupported playstate action: {action}")
        headers = {"X-Emby-Token": srv["api_key"], "Content-Type": "application/json"}
        report = {
            "ItemId": clean_id, "PositionTicks": max(0, int(body.get("position_ticks") or 0)),
            "IsPaused": bool(body.get("is_paused", False)), "MediaSourceId": str(body.get("media_source_id") or clean_id),
            "PlaySessionId": str(body.get("play_session_id") or ""),
        }
        try:
            async with httpx.AsyncClient(timeout=8.0) as client:
                if action in ("played", "unplayed"):
                    uid = await resolve_cinema_user_id(client, srv)
                    if not uid:
                        raise HTTPException(status_code=502, detail="Could not resolve Cinema user id.")
                    resp = await client.request("POST" if action == "played" else "DELETE", _jf_user_url(srv["url"], uid, f"PlayedItems/{quote(clean_id)}"), headers=headers)
                else:
                    endpoint = {"start": "/Sessions/Playing", "progress": "/Sessions/Playing/Progress", "stop": "/Sessions/Playing/Stopped"}[action]
                    resp = await client.post(f"{srv['url']}{endpoint}", headers=headers, json=report)
                resp.raise_for_status()
        except HTTPException:
            raise
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema playstate error: {exc}") from exc
        return {"ok": True, "server_id": srv["id"], "item_id": clean_id, "action": action, "position_ticks": report["PositionTicks"]}

    @router.get("/dvr/timers", dependencies=user_auth)
    async def list_dvr_timers(server_id: str = "") -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            return {"configured": False, "timers": []}
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                resp = await client.get(f"{srv['url']}/LiveTv/Timers", headers={"X-Emby-Token": srv["api_key"]})
                resp.raise_for_status()
                items = (resp.json() or {}).get("Items") or []
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema DVR timers error: {exc}") from exc
        return {"configured": True, "server_id": srv["id"], "timers": items}

    @router.post("/dvr/timers", dependencies=user_auth)
    async def create_dvr_timer(request: Request, server_id: str = "") -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        try:
            payload = await request.json()
            if not isinstance(payload, dict):
                raise TypeError("JSON object required")
        except (ValueError, TypeError) as exc:
            raise HTTPException(status_code=400, detail=f"Invalid DVR timer payload: {exc}") from exc
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                resp = await client.post(f"{srv['url']}/LiveTv/Timers", headers={"X-Emby-Token": srv["api_key"], "Content-Type": "application/json"}, json=payload)
                resp.raise_for_status()
                result = resp.json() if resp.content else {}
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema create DVR timer error: {exc}") from exc
        return {"ok": True, "server_id": srv["id"], "timer": result}

    @router.delete("/dvr/timers/{timer_id}", dependencies=user_auth)
    async def delete_dvr_timer(timer_id: str, server_id: str = "") -> dict[str, Any]:
        clean_id = validate_cinema_id(timer_id, "timer_id")
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                resp = await client.delete(f"{srv['url']}/LiveTv/Timers/{quote(clean_id)}", headers={"X-Emby-Token": srv["api_key"]})
                resp.raise_for_status()
        except httpx.HTTPError as exc:
            raise HTTPException(status_code=502, detail=f"Cinema delete DVR timer error: {exc}") from exc
        return {"ok": True, "server_id": srv["id"], "deleted": clean_id}

    async def _proxy_plugin(prefix: str, subpath: str, request: Request, server_id: str = "") -> Response:
        clean_sub = validate_plugin_subpath(subpath)
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        params = [(k, v) for k, v in request.query_params.multi_items() if k != "server_id"]
        headers = {"X-Emby-Token": srv["api_key"]}
        if request.headers.get("content-type"):
            headers["Content-Type"] = request.headers["content-type"]
        body = await request.body() if request.method in ("POST", "PUT", "PATCH") else None
        try:
            async with httpx.AsyncClient(timeout=12.0) as client:
                resp = await client.request(request.method, f"{srv['url']}/{prefix}/{clean_sub}", headers=headers, params=params, content=body)
        except httpx.HTTPError as exc:
            raise HTTPException(status_code=502, detail=f"Cinema plugin passthrough error ({prefix}): {exc}") from exc
        return Response(content=resp.content, status_code=resp.status_code, media_type=resp.headers.get("content-type", "application/json"))

    @router.api_route("/AiSearch/{subpath:path}", methods=["GET", "POST", "PUT", "DELETE"], dependencies=user_auth)
    async def passthrough_ai_search(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("AiSearch", subpath, request, server_id=server_id)

    @router.api_route("/StreamHub/{subpath:path}", methods=["GET", "POST", "PUT", "DELETE"], dependencies=user_auth)
    async def passthrough_streamhub(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("StreamHub", subpath, request, server_id=server_id)

    @router.api_route("/api/youtubePlugin/{subpath:path}", methods=["GET", "POST", "PUT", "DELETE"], dependencies=user_auth)
    async def passthrough_youtube_plugin(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("api/youtubePlugin", subpath, request, server_id=server_id)

    @router.api_route("/api/embyPlugin/{subpath:path}", methods=["GET", "POST", "PUT", "DELETE"], dependencies=user_auth)
    async def passthrough_emby_plugin(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("api/embyPlugin", subpath, request, server_id=server_id)

    @router.api_route("/EmbyJellyfin/{subpath:path}", methods=["GET", "POST"], dependencies=user_auth)
    async def passthrough_emby_legacy(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("EmbyJellyfin", subpath, request, server_id=server_id)

    @router.api_route("/IssueReporter/{subpath:path}", methods=["GET", "POST"], dependencies=user_auth)
    async def passthrough_issue_reporter(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("IssueReporter", subpath, request, server_id=server_id)

    @router.get("/HomeScreen/{subpath:path}", dependencies=user_auth)
    async def passthrough_home_screen_sections(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("HomeScreen", subpath, request, server_id=server_id)

    @router.get("/JellyfinEnhanced/public-config", dependencies=user_auth)
    async def passthrough_jellyfin_enhanced_config(request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("JellyfinEnhanced", "public-config", request, server_id=server_id)

    @router.get("/plugins/health", dependencies=user_auth)
    async def plugins_health(server_id: str = "") -> dict[str, Any]:
        """Probe all FaserF & companion Jellyfin plugins in parallel."""
        from .youtube_jellyfin_adapter import resolve_youtube_backend

        srv = pick_cinema_server(state, server_id)
        yt_backend = resolve_youtube_backend(state)
        if srv is None:
            return {"configured": False, "server_id": None, "youtube_backend": yt_backend, "plugins": {}}

        probes = {
            "streamhub": "/StreamHub/Status",
            "ai_search": "/AiSearch/Health",
            "youtube": "/api/youtubePlugin/status",
            "emby_federation": "/api/embyPlugin/status",
            "issue_reporter": "/IssueReporter/Status",
            "home_screen_sections": "/HomeScreen/Sections",
            "jellyfin_enhanced": "/JellyfinEnhanced/public-config",
        }
        headers = {"X-Emby-Token": srv["api_key"]} if srv.get("api_key") else {}

        async def _probe_one(client: httpx.AsyncClient, name: str, path: str) -> tuple[str, dict[str, Any]]:
            try:
                resp = await client.get(f"{srv['url']}{path}", headers=headers)
                ok = 200 <= resp.status_code < 300
                data = resp.json() if ok and resp.content and "json" in resp.headers.get("content-type", "") else {}
                return name, {"available": ok, "status_code": resp.status_code, "version": data.get("version") or data.get("Version") if isinstance(data, dict) else None}
            except (httpx.HTTPError, ValueError) as exc:
                return name, {"available": False, "error": str(exc)}

        async with httpx.AsyncClient(timeout=3.0) as client:
            results = await asyncio.gather(*(_probe_one(client, n, p) for n, p in probes.items()))
        return {
            "configured": True,
            "server_id": srv["id"],
            "youtube_backend": yt_backend,
            "plugins": dict(results),
        }

    attach_streamhub_routes(router, state, get_user)
    router.include_router(build_watch_party_router(state, get_user))
    return router


def register_cinema_routes(router_or_app: Any, state: Any, get_user: Any | None = None) -> APIRouter:
    """Mount Cinema routes onto an APIRouter or FastAPI application and return the mounted router."""
    if get_user is None:
        def _default_get_user(request: Request) -> AuthPrincipal:
            sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
            return require_principal(state.auth.resolve_request(request, supervisor_token=sup_tok))
        resolved_get_user: Any = _default_get_user
    else:
        resolved_get_user = get_user
    cinema_router = build_cinema_router(state, resolved_get_user)
    router_or_app.include_router(cinema_router)
    return cinema_router
