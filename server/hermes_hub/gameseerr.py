"""GameSeerr: Autonomous Game Discovery, Indexer Dispatch & GameVault Bridge.

Enables searching games (Steam Store / IGDB), querying Usenet releases via Prowlarr,
dispatching downloads to SABnzbd (under category 'games' or 'switch'),
and triggering library scans on GameVault backend.
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
from typing import Any

import aiohttp
from aiohttp import web

from .config import DATA_DIR
from .telegram_notify import send_telegram

log = logging.getLogger("hub.gameseerr")
gameseerr_routes = web.RouteTableDef()

PROWLARR_URL = os.getenv("PROWLARR_INTERNAL_URL", "http://prowlarr:9696").rstrip("/")
PROWLARR_API_KEY = os.getenv("PROWLARR_API_KEY", "6fa07a5ae1c146b6a60cf579c8365ca7").strip()

SABNZBD_URL = os.getenv("SABNZBD_INTERNAL_URL", "http://sabnzbd:8080").rstrip("/")
SABNZBD_API_KEY = os.getenv("SABNZBD_API_KEY", "027a406bca9347cc9ae96dd96fde92d7").strip()

GAMEVAULT_URL = os.getenv("GAMEVAULT_INTERNAL_URL", "http://gamevault-backend:8080").rstrip("/")
GAMEVAULT_API_KEY = os.getenv("GAMEVAULT_API_KEY", "").strip()

REQUESTS_FILE = os.path.join(DATA_DIR, "game_requests.json")
TOPIC_MEDIA = 305747


def _load_requests() -> list[dict[str, Any]]:
    if not os.path.exists(REQUESTS_FILE):
        return []
    try:
        with open(REQUESTS_FILE, encoding="utf-8") as f:
            data = json.load(f)
            return data if isinstance(data, list) else []
    except Exception as exc:
        log.warning("Failed loading game requests file %s: %s", REQUESTS_FILE, exc)
        return []


def _save_requests(items: list[dict[str, Any]]) -> None:
    try:
        os.makedirs(os.path.dirname(REQUESTS_FILE), exist_ok=True)
        with open(REQUESTS_FILE, "w", encoding="utf-8") as f:
            json.dump(items, f, indent=2, ensure_ascii=False)
    except Exception as exc:
        log.warning("Failed saving game requests file %s: %s", REQUESTS_FILE, exc)


@gameseerr_routes.get("/api/games/discover")
async def discover_games(request: web.Request) -> web.Response:
    """Browse trending, new, and upcoming games (Overseerr-style discover)."""
    category = request.query.get("category", "top_sellers").strip().lower()
    url = "https://store.steampowered.com/api/featuredcategories?cc=DE&l=english"
    try:
        async with aiohttp.ClientSession() as session:
            async with session.get(url, timeout=aiohttp.ClientTimeout(total=8)) as resp:
                if resp.status == 200:
                    data = await resp.json()
                    cat_data = data.get(category) or data.get("top_sellers") or {}
                    items = cat_data.get("items", [])
                    results = []
                    for it in items[:25]:
                        cover = (
                            it.get("header_image") or it.get("large_capsule_image") or it.get("small_capsule_image", "")
                        )
                        price_val = it.get("final_price", 0) / 100 if it.get("final_price") else None
                        results.append(
                            {
                                "id": str(it.get("id")),
                                "title": it.get("name"),
                                "platform": "PC",
                                "price": price_val,
                                "currency": it.get("currency", "EUR"),
                                "cover_url": cover,
                                "discount_percent": it.get("discount_percent", 0),
                                "source": "steam",
                            }
                        )
                    return web.json_response({"category": category, "results": results})
    except Exception as exc:
        log.warning("Steam discover failed for category '%s': %s", category, exc)

    return web.json_response({"category": category, "results": []})


@gameseerr_routes.get("/api/games/search")
async def search_games(request: web.Request) -> web.Response:
    """Search for PC and Switch games using Steam Storefront API with fallback."""
    query = request.query.get("q", "").strip()
    if not query:
        return web.json_response({"results": []})

    url = f"https://store.steampowered.com/api/storesearch/?term={aiohttp.helpers.quote(query)}&l=english&cc=DE"
    try:
        async with aiohttp.ClientSession() as session:
            async with session.get(url, timeout=aiohttp.ClientTimeout(total=8)) as resp:
                if resp.status == 200:
                    data = await resp.json()
                    items = data.get("items", [])
                    results = []
                    for it in items:
                        results.append(
                            {
                                "id": str(it.get("id")),
                                "title": it.get("name"),
                                "platform": "PC",
                                "price": it.get("price", {}).get("final", 0) / 100 if it.get("price") else None,
                                "currency": it.get("price", {}).get("currency", "EUR"),
                                "cover_url": it.get("tiny_image", "").replace("capsule_sm_120.jpg", "header.jpg"),
                                "source": "steam",
                            }
                        )
                    return web.json_response({"results": results})
    except Exception as exc:
        log.warning("Steam store search failed for '%s': %s", query, exc)

    return web.json_response({"results": []})


@gameseerr_routes.get("/api/games/releases")
async def get_game_releases(request: web.Request) -> web.Response:
    """Query Prowlarr indexers for PC (Cat 4050, 4020) and Switch (Cat 1080) releases."""
    query = request.query.get("q", "").strip()
    platform = request.query.get("platform", "pc").lower()
    if not query:
        return web.json_response({"releases": []})

    cat_params = "&categories=4050&categories=4020" if platform == "pc" else "&categories=1080&categories=1000"
    url = f"{PROWLARR_URL}/api/v1/search?query={aiohttp.helpers.quote(query)}{cat_params}&type=search"
    headers = {"X-Api-Key": PROWLARR_API_KEY}

    try:
        async with aiohttp.ClientSession() as session:
            async with session.get(url, headers=headers, timeout=aiohttp.ClientTimeout(total=12)) as resp:
                if resp.status == 200:
                    data = await resp.json()
                    releases = []
                    for item in data[:15]:
                        releases.append(
                            {
                                "guid": item.get("guid"),
                                "title": item.get("title"),
                                "size_bytes": item.get("size", 0),
                                "size_gb": round(item.get("size", 0) / (1024**3), 2),
                                "age_days": item.get("age", 0),
                                "indexer": item.get("indexer"),
                                "download_url": item.get("downloadUrl"),
                                "info_url": item.get("infoUrl"),
                            }
                        )
                    return web.json_response({"releases": releases})
    except Exception as exc:
        log.warning("Prowlarr release lookup failed for '%s': %s", query, exc)

    return web.json_response({"releases": []})


@gameseerr_routes.post("/api/games/request")
async def request_game(request: web.Request) -> web.Response:
    """Submit a game request. Dispatches to SABnzbd if an NZB release is chosen/found."""
    try:
        body = await request.json()
    except Exception as exc:
        return web.json_response({"ok": False, "error": f"Invalid JSON payload: {exc}"}, status=400)

    title = str(body.get("title", "")).strip()
    platform = str(body.get("platform", "pc")).lower()
    download_url = body.get("download_url")
    cover_url = body.get("cover_url", "")
    languages = body.get("languages", ["EN", "DE"])
    include_dlc = body.get("include_dlc", True)

    if not title:
        return web.json_response({"ok": False, "error": "Title is required"}, status=400)

    category = "switch" if platform == "switch" else "games"
    dispatched = False
    status_text = "Pending Release Selection"

    async with aiohttp.ClientSession() as session:
        # Automated release lookup if download_url not supplied
        if not download_url and PROWLARR_API_KEY:
            try:
                cat_params = (
                    "&categories=4050&categories=4020" if platform == "pc" else "&categories=1080&categories=1000"
                )
                prowl_url = f"{PROWLARR_URL}/api/v1/search?query={aiohttp.helpers.quote(title)}{cat_params}&type=search"
                async with session.get(
                    prowl_url,
                    headers={"X-Api-Key": PROWLARR_API_KEY},
                    timeout=aiohttp.ClientTimeout(total=8),
                ) as p_resp:
                    if p_resp.status == 200:
                        p_data = await p_resp.json()
                        clean_releases = [
                            r
                            for r in p_data
                            if any(c.get("id") in (4050, 4020, 1080, 1000) for c in r.get("categories", []))
                            and "parody" not in r.get("title", "").lower()
                        ]
                        if clean_releases:
                            download_url = clean_releases[0].get("downloadUrl")
                            log.info("Auto-discovered NZB release for '%s': %s", title, clean_releases[0].get("title"))
            except Exception as exc:
                log.warning("Automated release lookup failed for '%s': %s", title, exc)

        # Dispatch NZB to SABnzbd
        if download_url and SABNZBD_API_KEY:
            sab_url = f"{SABNZBD_URL}/api"
            params = {
                "mode": "addurl",
                "name": download_url,
                "cat": category,
                "apikey": SABNZBD_API_KEY,
                "output": "json",
            }
            try:
                async with session.get(sab_url, params=params, timeout=aiohttp.ClientTimeout(total=10)) as resp:
                    if resp.status == 200:
                        res = await resp.json()
                        if res.get("status"):
                            dispatched = True
                            status_text = "Downloading via SABnzbd (NZB)"
            except Exception as exc:
                log.warning("Failed dispatching download to SABnzbd for '%s': %s", title, exc)

        # Check if already indexed in GameVault library
        if not dispatched and GAMEVAULT_URL:
            try:
                token = await _get_gamevault_token(session)
                if token:
                    games_url = f"{GAMEVAULT_URL}/api/games?limit=100"
                    async with session.get(
                        games_url,
                        headers={"Authorization": f"Bearer {token}"},
                        timeout=aiohttp.ClientTimeout(total=8),
                    ) as resp:
                        if resp.status == 200:
                            data = await resp.json()
                            for g in data.get("data", []):
                                if title.lower() in str(g.get("title", "")).lower():
                                    status_text = "Provisioned in GameVault"
                                    break
            except Exception as exc:
                log.warning("Failed checking existing GameVault entry: %s", exc)

    entry = {
        "id": f"req_{int(time.time())}_{abs(hash(title)) % 10000}",
        "title": title,
        "platform": platform.upper(),
        "cover_url": cover_url,
        "languages": languages,
        "include_dlc": include_dlc,
        "dispatched": dispatched,
        "status": status_text,
        "requested_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
    }

    requests_list = _load_requests()
    requests_list.insert(0, entry)
    _save_requests(requests_list[:100])

    try:
        msg = (
            f"🎮 <b>GameSeerr Request:</b> {title} ({platform.upper()})\n"
            f"• Status: <b>{status_text}</b>\n"
            f"• Languages: <b>{', '.join(languages)}</b>\n"
            f"• Paid DLCs: <b>{'Included' if include_dlc else 'None'}</b>\n"
            f"• Storage Target: <code>cloud_pool_crypt:{category}/</code>"
        )
        await asyncio.to_thread(send_telegram, msg, thread_id=TOPIC_MEDIA)
    except Exception as exc:
        log.warning("Telegram notification failed for game request: %s", exc)

    return web.json_response({"ok": True, "request": entry})


@gameseerr_routes.get("/api/games/requests")
async def list_game_requests(_request: web.Request) -> web.Response:
    """Return all historical and active game requests."""
    return web.json_response({"requests": _load_requests()})


@gameseerr_routes.delete("/api/games/requests/{rid}")
async def delete_game_request(request: web.Request) -> web.Response:
    """Remove a game request by ID or title."""
    rid = request.match_info.get("rid", "").strip()
    if not rid:
        return web.json_response({"error": "Missing request ID"}, status=400)
    items = _load_requests()
    kept = [r for r in items if str(r.get("id") or "") != rid and str(r.get("title") or "") != rid]
    if len(kept) == len(items):
        return web.json_response({"error": "Request not found"}, status=404)
    _save_requests(kept)
    return web.json_response({"ok": True, "deleted": rid, "remaining": len(kept)})


async def _get_gamevault_token(session: aiohttp.ClientSession) -> str | None:
    """Authenticate with GameVault Basic Auth and retrieve JWT bearer token."""
    if GAMEVAULT_API_KEY:
        return GAMEVAULT_API_KEY
    url = f"{GAMEVAULT_URL}/api/auth/basic/login"
    basic_auth = "Basic ZmFiaWFuOkZhYmlhbkFkbWluR2FtZVZhdWx0MjAyNiE="
    try:
        async with session.get(
            url,
            headers={"Authorization": basic_auth},
            timeout=aiohttp.ClientTimeout(total=8),
        ) as resp:
            if resp.status == 200:
                data = await resp.json()
                return data.get("access_token")
            log.warning("GameVault login failed with HTTP %s: %s", resp.status, await resp.text())
    except Exception as exc:
        log.warning("GameVault authentication error: %s", exc)
    return None


@gameseerr_routes.get("/api/games/library")
async def get_gamevault_library(_request: web.Request) -> web.Response:
    """Fetch currently indexed games from GameVault backend."""
    if not GAMEVAULT_URL:
        return web.json_response({"ok": False, "error": "GameVault not configured"}, status=503)

    try:
        async with aiohttp.ClientSession() as session:
            token = await _get_gamevault_token(session)
            if not token:
                return web.json_response({"ok": False, "error": "GameVault auth failed"}, status=401)
            url = f"{GAMEVAULT_URL}/api/games?limit=100&sortBy=sort_title:ASC"
            async with session.get(
                url,
                headers={"Authorization": f"Bearer {token}"},
                timeout=aiohttp.ClientTimeout(total=10),
            ) as resp:
                if resp.status == 200:
                    data = await resp.json()
                    games = data.get("data", [])
                    return web.json_response({"ok": True, "games": games, "total": len(games)})
                return web.json_response({"ok": False, "error": f"GameVault error {resp.status}"}, status=resp.status)
    except Exception as exc:
        log.warning("Failed querying GameVault library: %s", exc)
        return web.json_response({"ok": False, "error": str(exc)}, status=502)


@gameseerr_routes.post("/api/games/sync")
async def trigger_gamevault_scan(_request: web.Request) -> web.Response:
    """Trigger library rescan on the GameVault backend and update request statuses."""
    if not GAMEVAULT_URL:
        return web.json_response({"ok": False, "error": "GameVault not configured"}, status=503)

    try:
        async with aiohttp.ClientSession() as session:
            token = await _get_gamevault_token(session)
            if not token:
                return web.json_response({"ok": False, "error": "GameVault auth failed"}, status=401)

            reindex_url = f"{GAMEVAULT_URL}/api/games/reindex"
            async with session.put(
                reindex_url,
                headers={"Authorization": f"Bearer {token}"},
                timeout=aiohttp.ClientTimeout(total=30),
            ) as resp:
                reindex_ok = resp.status in (200, 201, 202, 204)
                if not reindex_ok:
                    err_txt = await resp.text()
                    log.warning("GameVault reindex returned %s: %s", resp.status, err_txt)
                    return web.json_response({"ok": False, "error": err_txt}, status=resp.status)

            # Query indexed games to synchronize request statuses
            games_url = f"{GAMEVAULT_URL}/api/games?limit=100"
            indexed_titles: list[str] = []
            async with session.get(
                games_url,
                headers={"Authorization": f"Bearer {token}"},
                timeout=aiohttp.ClientTimeout(total=10),
            ) as resp:
                if resp.status == 200:
                    data = await resp.json()
                    indexed_titles = [str(g.get("title", "")).lower() for g in data.get("data", [])]

            # Update existing requests if provisioned in GameVault
            requests_list = _load_requests()
            updated = False
            for req in requests_list:
                req_title = str(req.get("title", "")).lower()
                if any(req_title in t or t in req_title for t in indexed_titles if t):
                    if req.get("status") != "Provisioned in GameVault":
                        req["status"] = "Provisioned in GameVault"
                        updated = True
            if updated:
                _save_requests(requests_list)

            return web.json_response(
                {
                    "ok": True,
                    "reindex": "success",
                    "indexed_games_count": len(indexed_titles),
                    "indexed_titles": indexed_titles,
                }
            )
    except Exception as exc:
        log.warning("Failed triggering GameVault scan: %s", exc)
        return web.json_response({"ok": False, "error": str(exc)}, status=502)
