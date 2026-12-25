# SPDX-License-Identifier: GPL-3.0-only
"""Cinema server helpers and Watch Party v2 room state manager (6-char code, max 8 peers, atomic host transfer)."""

from __future__ import annotations

import asyncio
import logging
import re
import secrets
import time
from typing import Any
from urllib.parse import urlencode

import httpx
from fastapi import APIRouter, Depends, HTTPException, Request

from .auth import AuthPrincipal

_LOGGER = logging.getLogger("media_hub.cinema_watch_party")
_SAFE_ID_RE = re.compile(r"^[A-Za-z0-9_-]{1,128}$")
_ROOM_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
_ROOM_CODE_LEN = 6
WATCH_PARTY_MAX_PEERS = 8


def validate_cinema_id(raw: str, label: str = "id") -> str:
    clean = raw.strip()
    if not _SAFE_ID_RE.match(clean):
        raise HTTPException(status_code=400, detail=f"Invalid {label}")
    return clean


def validate_plugin_subpath(subpath: str) -> str:
    clean = subpath.strip().lstrip("/")
    if not clean or ".." in clean or "\\" in clean or "\x00" in clean or "://" in clean or "//" in clean:
        raise HTTPException(status_code=400, detail="Invalid plugin subpath")
    return clean


def configured_cinema_servers(state: Any) -> list[dict[str, Any]]:
    opts = getattr(state, "options", None) or {}
    servers: list[dict[str, Any]] = []
    jf_url, jf_key = str(opts.get("jellyfin_url") or "").strip().rstrip("/"), str(opts.get("jellyfin_api_key") or "").strip()
    if jf_url and jf_key:
        servers.append({
            "id": "jellyfin-primary", "name": str(opts.get("jellyfin_name") or "Jellyfin"), "type": "jellyfin",
            "url": jf_url, "api_key": jf_key, "is_primary": True, "iptv_enabled": bool(opts.get("jellyfin_iptv_enabled", True)),
        })
    emby_url, emby_key = str(opts.get("emby_url") or "").strip().rstrip("/"), str(opts.get("emby_api_key") or "").strip()
    if emby_url and emby_key:
        servers.append({
            "id": "emby-primary", "name": str(opts.get("emby_name") or "Emby"), "type": "emby",
            "url": emby_url, "api_key": emby_key, "is_primary": not servers, "iptv_enabled": bool(opts.get("emby_iptv_enabled", True)),
        })
    extra = opts.get("cinema_servers")
    if isinstance(extra, list):
        for idx, entry in enumerate(extra):
            if not isinstance(entry, dict):
                continue
            url, key = str(entry.get("url") or "").strip().rstrip("/"), str(entry.get("api_key") or "").strip()
            if url and key:
                servers.append({
                    "id": str(entry.get("id") or f"cinema-{idx + 1}"), "name": str(entry.get("name") or f"Cinema Server {idx + 1}"),
                    "type": str(entry.get("type") or "jellyfin").lower(), "url": url, "api_key": key,
                    "is_primary": not servers, "iptv_enabled": bool(entry.get("iptv_enabled", True)),
                })
    return servers


def pick_cinema_server(state: Any, server_id: str = "") -> dict[str, Any] | None:
    servers = configured_cinema_servers(state)
    if not servers:
        return None
    if server_id.strip():
        for srv in servers:
            if srv["id"] == server_id.strip():
                return srv
        raise HTTPException(status_code=404, detail=f"Cinema server '{server_id}' not found")
    return servers[0]


async def resolve_cinema_user_id(client: httpx.AsyncClient, srv: dict[str, Any]) -> str:
    resp = await client.get(f"{srv['url']}/Users", headers={"X-Emby-Token": srv["api_key"]})
    resp.raise_for_status()
    users = resp.json() or []
    return str((users[0] or {}).get("Id") or "").strip() if isinstance(users, list) and users else ""


def normalize_cinema_item(it: dict[str, Any], srv: dict[str, Any]) -> dict[str, Any]:
    iid, base, key = str(it.get("Id") or ""), srv["url"], srv["api_key"]
    key_qs = urlencode({"api_key": key})
    static_qs = urlencode({"api_key": key, "Static": "true"})
    user_data = it.get("UserData") or {}
    pos_ticks = int(user_data.get("PlaybackPositionTicks") or 0)
    run_ticks = int(it.get("RunTimeTicks") or 0)
    return {
        "id": iid, "title": str(it.get("Name") or ""), "series_name": str(it.get("SeriesName") or ""),
        "season_number": it.get("ParentIndexNumber"), "episode_number": it.get("IndexNumber"),
        "type": str(it.get("Type") or ""), "overview": str(it.get("Overview") or "")[:360],
        "production_year": it.get("ProductionYear"), "community_rating": it.get("CommunityRating"),
        "official_rating": str(it.get("OfficialRating") or ""),
        "image_url": f"{base}/Items/{iid}/Images/Primary?maxWidth=640" if iid else "",
        "backdrop_url": f"{base}/Items/{iid}/Images/Backdrop?maxWidth=1280" if iid else "",
        "stream_url": f"{base}/Videos/{iid}/stream?{static_qs}" if iid else "",
        "hls_url": f"{base}/Videos/{iid}/master.m3u8?{key_qs}" if iid else "",
        "position_ticks": pos_ticks, "runtime_ticks": run_ticks,
        "progress_pct": round((pos_ticks / run_ticks) * 100, 1) if run_ticks > 0 else 0.0,
        "played": bool(user_data.get("Played", False)),
    }


def _watch_party_store(state: Any) -> tuple[dict[str, dict[str, Any]], asyncio.Lock]:
    rooms = getattr(state, "_cinema_watch_parties", None)
    if not isinstance(rooms, dict):
        rooms = {}
        state._cinema_watch_parties = rooms
    lock = getattr(state, "_cinema_watch_party_lock", None)
    if not isinstance(lock, asyncio.Lock):
        lock = asyncio.Lock()
        state._cinema_watch_party_lock = lock
    return rooms, lock


def _generate_room_code(existing: dict[str, Any]) -> str:
    for _ in range(32):
        code = "".join(secrets.choice(_ROOM_CODE_ALPHABET) for _ in range(_ROOM_CODE_LEN))
        if code not in existing:
            return code
    raise HTTPException(status_code=503, detail="Unable to allocate watch party room code")


def _serialize_room(room: dict[str, Any]) -> dict[str, Any]:
    return {
        "code": room["code"], "host_peer_id": room["host_peer_id"], "host_epoch": room["host_epoch"],
        "item_id": room["item_id"], "title": room["title"], "position_ms": room["position_ms"],
        "is_playing": room["is_playing"], "playback_rate": room["playback_rate"],
        "max_peers": WATCH_PARTY_MAX_PEERS, "peer_count": len(room["peers"]),
        "peers": list(room["peers"].values()), "created_at": room["created_at"], "updated_at": room["updated_at"],
    }


async def _broadcast_wp(state: Any, event: str, payload: dict[str, Any]) -> None:
    broadcast = getattr(getattr(state, "ws_bus", None), "broadcast", None)
    if callable(broadcast):
        try:
            await broadcast(event, payload)
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Watch party WS broadcast failed: %s", exc)


def build_watch_party_router(state: Any, get_user: Any) -> APIRouter:
    """Create Watch Party v2 sub-router mounted under `/api/v1/cinema`."""
    router = APIRouter()
    user_auth = [Depends(get_user)]
    current_user = Depends(get_user)

    def _join_locked(rooms: dict[str, dict[str, Any]], code: str, peer_id: str, display_name: str) -> dict[str, Any]:
        room = rooms.get(code)
        if room is None:
            raise HTTPException(status_code=404, detail="Watch party room not found.")
        if peer_id not in room["peers"] and len(room["peers"]) >= WATCH_PARTY_MAX_PEERS:
            raise HTTPException(status_code=409, detail=f"Watch party room is full (max {WATCH_PARTY_MAX_PEERS} peers).")
        now = time.time()
        room["peers"][peer_id] = {
            "peer_id": peer_id, "display_name": display_name or peer_id,
            "joined_at": room["peers"].get(peer_id, {}).get("joined_at", now), "last_seen": now,
        }
        room["updated_at"] = now
        return _serialize_room(room)

    def _transfer_locked(rooms: dict[str, dict[str, Any]], code: str, actor_id: str, target_id: str, is_admin: bool) -> dict[str, Any]:
        room = rooms.get(code)
        if room is None:
            raise HTTPException(status_code=404, detail="Watch party room not found.")
        if room["host_peer_id"] != actor_id and not is_admin:
            raise HTTPException(status_code=403, detail="Only the current host can transfer host ownership.")
        if target_id not in room["peers"]:
            raise HTTPException(status_code=404, detail="Target peer is not in this watch party room.")
        room["host_peer_id"] = target_id
        room["host_epoch"] += 1
        room["updated_at"] = time.time()
        return _serialize_room(room)

    def _leave_locked(rooms: dict[str, dict[str, Any]], code: str, peer_id: str) -> dict[str, Any]:
        room = rooms.get(code)
        if room is None:
            raise HTTPException(status_code=404, detail="Watch party room not found.")
        room["peers"].pop(peer_id, None)
        if not room["peers"]:
            rooms.pop(code, None)
            return {"closed": True, "code": code, "room": None}
        if room["host_peer_id"] == peer_id:
            room["host_peer_id"] = min(room["peers"].values(), key=lambda p: float(p["joined_at"]))["peer_id"]
            room["host_epoch"] += 1
        room["updated_at"] = time.time()
        return {"closed": False, "code": code, "room": _serialize_room(room)}

    @router.get("/watch-party", dependencies=user_auth)
    async def get_watch_parties(code: str = "") -> dict[str, Any]:
        rooms, lock = _watch_party_store(state)
        async with lock:
            if code.strip():
                room = rooms.get(code.strip().upper())
                if room is None:
                    raise HTTPException(status_code=404, detail="Watch party room not found.")
                return {"ok": True, "room": _serialize_room(room)}
            return {"ok": True, "rooms": [_serialize_room(r) for r in rooms.values()]}

    @router.get("/watch-party/{code}", dependencies=user_auth)
    async def get_watch_party_by_code(code: str) -> dict[str, Any]:
        rooms, lock = _watch_party_store(state)
        async with lock:
            room = rooms.get(code.strip().upper())
            if room is None:
                raise HTTPException(status_code=404, detail="Watch party room not found.")
            return {"ok": True, "room": _serialize_room(room)}

    @router.post("/watch-party", dependencies=user_auth)
    async def watch_party_action(request: Request, principal: AuthPrincipal = current_user) -> dict[str, Any]:
        try:
            body = await request.json()
            if not isinstance(body, dict):
                raise TypeError("JSON object required")
        except (ValueError, TypeError) as exc:
            raise HTTPException(status_code=400, detail=f"Invalid watch party payload: {exc}") from exc

        action = str(body.get("action") or "create").strip().lower()
        peer_id = str(body.get("peer_id") or principal.user_id).strip() or "host"
        display_name = str(body.get("display_name") or peer_id).strip()[:64]
        rooms, lock = _watch_party_store(state)

        async with lock:
            if action == "create":
                code, now = _generate_room_code(rooms), time.time()
                room: dict[str, Any] = {
                    "code": code, "host_peer_id": peer_id, "host_epoch": 1,
                    "item_id": str(body.get("item_id") or ""), "title": str(body.get("title") or ""),
                    "position_ms": max(0, int(body.get("position_ms") or 0)), "is_playing": bool(body.get("is_playing", False)),
                    "playback_rate": float(body.get("playback_rate") or 1.0),
                    "peers": {peer_id: {"peer_id": peer_id, "display_name": display_name, "joined_at": now, "last_seen": now}},
                    "created_at": now, "updated_at": now,
                }
                rooms[code] = room
                snap = _serialize_room(room)
            elif action == "join":
                snap = _join_locked(rooms, str(body.get("code") or "").strip().upper(), peer_id, display_name)
            elif action == "transfer_host":
                snap = _transfer_locked(rooms, str(body.get("code") or "").strip().upper(), peer_id, str(body.get("target_peer_id") or "").strip(), principal.is_admin)
            elif action == "leave":
                res = _leave_locked(rooms, str(body.get("code") or "").strip().upper(), peer_id)
                await _broadcast_wp(state, "cinema_watch_party_updated", {"action": "leave", **res})
                return {"ok": True, **res}
            elif action == "sync":
                room = rooms.get(str(body.get("code") or "").strip().upper())
                if room is None:
                    raise HTTPException(status_code=404, detail="Watch party room not found.")
                if room["host_peer_id"] != peer_id and not principal.is_admin:
                    raise HTTPException(status_code=403, detail="Only the room host can sync playback state.")
                if "position_ms" in body:
                    room["position_ms"] = max(0, int(body["position_ms"]))
                if "is_playing" in body:
                    room["is_playing"] = bool(body["is_playing"])
                if "playback_rate" in body:
                    room["playback_rate"] = max(0.25, min(float(body["playback_rate"]), 4.0))
                if "item_id" in body:
                    room["item_id"] = str(body["item_id"])
                if "title" in body:
                    room["title"] = str(body["title"])
                room["updated_at"] = time.time()
                snap = _serialize_room(room)
            else:
                raise HTTPException(status_code=400, detail=f"Unsupported watch party action: {action}")

        await _broadcast_wp(state, "cinema_watch_party_updated", {"action": action, "room": snap})
        return {"ok": True, "room": snap}

    @router.post("/watch-party/{code}/join", dependencies=user_auth)
    async def watch_party_join(code: str, request: Request, principal: AuthPrincipal = current_user) -> dict[str, Any]:
        body = await request.json() if await request.body() else {}
        peer_id = str((body if isinstance(body, dict) else {}).get("peer_id") or principal.user_id).strip()
        display_name = str((body if isinstance(body, dict) else {}).get("display_name") or peer_id).strip()[:64]
        rooms, lock = _watch_party_store(state)
        async with lock:
            snap = _join_locked(rooms, code.strip().upper(), peer_id, display_name)
        await _broadcast_wp(state, "cinema_watch_party_updated", {"action": "join", "room": snap})
        return {"ok": True, "room": snap}

    @router.post("/watch-party/{code}/transfer-host", dependencies=user_auth)
    async def watch_party_transfer_host(code: str, request: Request, principal: AuthPrincipal = current_user) -> dict[str, Any]:
        body = await request.json()
        if not isinstance(body, dict):
            raise HTTPException(status_code=400, detail="JSON object required")
        rooms, lock = _watch_party_store(state)
        async with lock:
            snap = _transfer_locked(rooms, code.strip().upper(), str(body.get("peer_id") or principal.user_id).strip(), str(body.get("target_peer_id") or "").strip(), principal.is_admin)
        await _broadcast_wp(state, "cinema_watch_party_updated", {"action": "transfer_host", "room": snap})
        return {"ok": True, "room": snap}

    @router.post("/watch-party/{code}/leave", dependencies=user_auth)
    @router.delete("/watch-party/{code}", dependencies=user_auth)
    async def watch_party_leave(code: str, peer_id: str = "", principal: AuthPrincipal = current_user) -> dict[str, Any]:
        rooms, lock = _watch_party_store(state)
        async with lock:
            res = _leave_locked(rooms, code.strip().upper(), peer_id.strip() or principal.user_id)
        await _broadcast_wp(state, "cinema_watch_party_updated", {"action": "leave", **res})
        return {"ok": True, **res}

    return router
