"""Dynamic Launcher Wallpaper Engine for Projectivy & Android TV (`/api/v1/tv/launcher-wallpapers`).

Aggregates:
1. Newly added Movies & Series from Jellyfin across all libraries EXCEPT Mediathek & YouTube.
2. Trending & requested recommendations from Jellyseerr / Seerr.
3. Renders 1920x1080 editorial recommendation wallpapers via Pillow with gradient scrim & metadata card.
"""

from __future__ import annotations

import asyncio
import hashlib
import io
import logging
import os
import textwrap
import time
from typing import Any

import aiohttp
from aiohttp import web
from PIL import Image, ImageDraw, ImageFont, ImageOps

from .config import JELLYFIN_INTERNAL_URL, JELLYSEERR_INTERNAL_URL

log = logging.getLogger("hub.tv_launcher_wallpaper")
tv_launcher_wallpaper_routes = web.RouteTableDef()

JELLYFIN_API_KEY = os.getenv("JELLYFIN_API_KEY", "").strip()
JELLYSEERR_API_KEY = os.getenv("JELLYSEERR_API_KEY", "").strip()
EXCLUDED_LIBS = {
    x.strip().lower() for x in os.getenv("TV_WALLPAPER_EXCLUDED_LIBS", "mediathek,youtube").split(",") if x.strip()
}

_ITEMS_CACHE: dict[str, Any] = {"ts": 0.0, "items": {}}
_ITEMS_TTL = 900.0  # 15 minutes
_RENDER_CACHE: dict[str, tuple[float, bytes]] = {}
_RENDER_TTL = 21600.0  # 6 hours
_RENDER_MAX = 40

_SEERR_STATUS_DE = {
    1: "Entdecken",
    2: "Angefragt",
    3: "Wird geladen",
    4: "Teilweise verfügbar",
    5: "Verfügbar",
}


def _is_excluded_library(name: str) -> bool:
    low = (name or "").strip().lower()
    return any(ex in low for ex in EXCLUDED_LIBS)


def _load_font(size: int, bold: bool = False) -> ImageFont.FreeTypeFont | ImageFont.ImageFont:
    candidates = (
        [
            "/usr/share/fonts/dejavu/DejaVuSans-Bold.ttf",
            "/usr/share/fonts/TTF/DejaVuSans-Bold.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
        ]
        if bold
        else [
            "/usr/share/fonts/dejavu/DejaVuSans.ttf",
            "/usr/share/fonts/TTF/DejaVuSans.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
        ]
    )
    for path in candidates:
        if os.path.isfile(path):
            try:
                return ImageFont.truetype(path, size=size)
            except OSError:
                continue
    try:
        return ImageFont.load_default(size=size)
    except TypeError:
        return ImageFont.load_default()


async def _fetch_jellyfin_items(session: aiohttp.ClientSession) -> list[dict[str, Any]]:
    """Fetch recently added movies/series from Jellyfin excluding Mediathek & YouTube."""
    if not JELLYFIN_API_KEY or not JELLYFIN_INTERNAL_URL:
        return []
    headers = {"X-Emby-Token": JELLYFIN_API_KEY, "Accept": "application/json"}
    items_out: list[dict[str, Any]] = []
    try:
        async with session.get(
            f"{JELLYFIN_INTERNAL_URL}/Library/VirtualFolders",
            headers=headers,
            timeout=aiohttp.ClientTimeout(total=6),
        ) as resp:
            if resp.status != 200:
                log.debug("Jellyfin VirtualFolders HTTP %d", resp.status)
                return []
            folders = await resp.json()
    except Exception as exc:
        log.debug("Jellyfin VirtualFolders failed: %s", exc)
        return []

    allowed_libs = [
        (str(f.get("ItemId") or ""), str(f.get("Name") or "Bibliothek"))
        for f in (folders or [])
        if f.get("ItemId") and not _is_excluded_library(str(f.get("Name") or ""))
    ]
    if not allowed_libs:
        return []

    async def _query_lib(lib_id: str, lib_name: str) -> list[dict[str, Any]]:
        params = {
            "ParentId": lib_id,
            "SortBy": "DateCreated",
            "SortOrder": "Descending",
            "IncludeItemTypes": "Movie,Series",
            "Recursive": "true",
            "Fields": "Overview,Genres,CommunityRating,ProductionYear,BackdropImageTags",
            "Limit": "12",
        }
        try:
            async with session.get(
                f"{JELLYFIN_INTERNAL_URL}/Items",
                headers=headers,
                params=params,
                timeout=aiohttp.ClientTimeout(total=6),
            ) as resp:
                if resp.status != 200:
                    return []
                data = await resp.json()
        except Exception as exc:
            log.debug("Jellyfin items query failed for %s: %s", lib_name, exc)
            return []

        res: list[dict[str, Any]] = []
        for it in data.get("Items") or []:
            item_id = str(it.get("Id") or "")
            backdrops = it.get("BackdropImageTags") or []
            if not item_id or not backdrops:
                continue
            title = str(it.get("Name") or "").strip()
            if not title:
                continue
            year = it.get("ProductionYear")
            rating = it.get("CommunityRating")
            genres = ", ".join((it.get("Genres") or [])[:3])
            overview = str(it.get("Overview") or "").strip()
            uid = f"jf_{item_id}"
            res.append(
                {
                    "id": uid,
                    "source": "jellyfin",
                    "badge": f"NEU IN JELLYFIN • {lib_name.upper()}",
                    "accent": "#10B981",
                    "title": title,
                    "year": str(year) if year else "",
                    "rating": f"{float(rating):.1f}" if rating else "",
                    "genres": genres,
                    "overview": overview,
                    "backdrop_url": f"{JELLYFIN_INTERNAL_URL}/Items/{item_id}/Images/Backdrop/0?maxWidth=1920&quality=90",
                    "needs_jf_auth": True,
                }
            )
        return res

    batches = await asyncio.gather(*(_query_lib(lid, lname) for lid, lname in allowed_libs), return_exceptions=True)
    for b in batches:
        if isinstance(b, list):
            items_out.extend(b)
    return items_out[:24]


async def _fetch_seerr_items(session: aiohttp.ClientSession) -> list[dict[str, Any]]:
    """Fetch trending & requested recommendations from Jellyseerr / Seerr."""
    if not JELLYSEERR_API_KEY or not JELLYSEERR_INTERNAL_URL:
        return []
    headers = {"X-Api-Key": JELLYSEERR_API_KEY, "Accept": "application/json"}
    items_out: list[dict[str, Any]] = []
    seen_ids: set[str] = set()

    try:
        async with session.get(
            f"{JELLYSEERR_INTERNAL_URL}/api/v1/discover/trending",
            headers=headers,
            params={"page": "1", "language": "de"},
            timeout=aiohttp.ClientTimeout(total=6),
        ) as resp:
            if resp.status == 200:
                data = await resp.json()
                for it in data.get("results") or []:
                    bp = str(it.get("backdropPath") or "").strip()
                    if not bp:
                        continue
                    tmdb_id = it.get("id")
                    media_type = str(it.get("mediaType") or "movie")
                    title = str(it.get("title") or it.get("name") or "").strip()
                    if not title or not tmdb_id:
                        continue
                    uid = f"seerr_{media_type}_{tmdb_id}"
                    if uid in seen_ids:
                        continue
                    seen_ids.add(uid)
                    rel = str(it.get("releaseDate") or it.get("firstAirDate") or "")
                    year = rel[:4] if len(rel) >= 4 else ""
                    vote = it.get("voteAverage")
                    media_info = it.get("mediaInfo") or {}
                    status_code = int(media_info.get("status") or 1)
                    status_de = _SEERR_STATUS_DE.get(status_code, "Empfehlung")
                    kind_de = "SERIE" if media_type == "tv" else "FILM"
                    items_out.append(
                        {
                            "id": uid,
                            "source": "seerr",
                            "badge": f"SEERR {kind_de} • {status_de.upper()}",
                            "accent": "#38BDF8",
                            "title": title,
                            "year": year,
                            "rating": f"{float(vote):.1f}" if vote else "",
                            "genres": "Trending • TMDB",
                            "overview": str(it.get("overview") or "").strip(),
                            "backdrop_url": f"https://image.tmdb.org/t/p/w1280{bp}",
                            "needs_jf_auth": False,
                        }
                    )
    except Exception as exc:
        log.debug("Jellyseerr trending fetch failed: %s", exc)

    return items_out[:18]


async def get_launcher_wallpaper_items(source: str = "all", force: bool = False) -> list[dict[str, Any]]:
    """Return interleaved Jellyfin + Seerr wallpaper items, cached for 15 minutes."""
    now = time.time()
    if not force and _ITEMS_CACHE["items"] and (now - _ITEMS_CACHE["ts"] < _ITEMS_TTL):
        all_items = list(_ITEMS_CACHE["items"].values())
    else:
        async with aiohttp.ClientSession() as session:
            jf_items, seerr_items = await asyncio.gather(
                _fetch_jellyfin_items(session),
                _fetch_seerr_items(session),
            )
        interleaved: list[dict[str, Any]] = []
        max_len = max(len(jf_items), len(seerr_items))
        for i in range(max_len):
            if i < len(jf_items):
                interleaved.append(jf_items[i])
            if i < len(seerr_items):
                interleaved.append(seerr_items[i])
        if interleaved:
            _ITEMS_CACHE["ts"] = now
            _ITEMS_CACHE["items"] = {it["id"]: it for it in interleaved}
        all_items = interleaved

    src = source.lower().strip()
    if src in ("jellyfin", "seerr"):
        return [it for it in all_items if it["source"] == src]
    return all_items


def render_wallpaper_jpeg(raw_image_bytes: bytes | None, item: dict[str, Any]) -> bytes:
    """Composite a 1920x1080 Projectivy Hero wallpaper with left-side editorial card."""
    w, h = 1920, 1080
    if raw_image_bytes:
        try:
            base = Image.open(io.BytesIO(raw_image_bytes)).convert("RGBA")
            base = ImageOps.fit(base, (w, h), method=Image.Resampling.LANCZOS)
        except Exception:
            base = Image.new("RGBA", (w, h), (11, 17, 32, 255))
    else:
        base = Image.new("RGBA", (w, h), (11, 17, 32, 255))

    # Directional scrim: smooth left-side hero gradient + bottom dock fade for Projectivy rows
    overlay = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    draw = ImageDraw.Draw(overlay)
    for x in range(0, 1080):
        alpha = int(195 * (1.0 - x / 1080.0) ** 1.35)
        draw.line([(x, 0), (x, h)], fill=(6, 10, 20, alpha))
    for y in range(h - 460, h):
        alpha = int(205 * ((y - (h - 460)) / 460.0) ** 1.2)
        draw.line([(0, y), (w, y)], fill=(6, 10, 20, alpha))

    # Top-Left Hero Safe Zone (x: 68..880, y: 108..392) — below Projectivy header, above app rows
    card_box = (68, 108, 880, 392)
    draw.rounded_rectangle(card_box, radius=24, fill=(10, 16, 30, 175), outline=(255, 255, 255, 42), width=2)

    badge = str(item.get("badge") or "HERMES EMPFEHLUNG")
    title = str(item.get("title") or "Unbekannter Titel")
    rating = str(item.get("rating") or "").strip()
    meta_parts = [p for p in [item.get("year"), item.get("genres")] if p]
    meta_line = "  •  ".join(meta_parts)
    overview = str(item.get("overview") or "").strip()

    f_badge = _load_font(17, bold=True)
    f_title = _load_font(38, bold=True)
    f_meta = _load_font(20, bold=False)
    f_rating = _load_font(18, bold=True)
    f_over = _load_font(19, bold=False)

    accent_hex = str(item.get("accent") or "#38BDF8").lstrip("#")
    try:
        ar, ag, ab = int(accent_hex[0:2], 16), int(accent_hex[2:4], 16), int(accent_hex[4:6], 16)
    except Exception:
        ar, ag, ab = 56, 189, 248

    x0, y0 = 96, 130
    draw.ellipse((x0, y0 + 5, x0 + 10, y0 + 15), fill=(ar, ag, ab, 255))
    draw.text((x0 + 18, y0), badge[:48], font=f_badge, fill=(ar, ag, ab, 255))
    y_cur = y0 + 34

    title_lines = textwrap.wrap(title, width=31)[:2]
    for ln in title_lines:
        draw.text((x0, y_cur), ln, font=f_title, fill=(255, 255, 255, 255))
        y_cur += 44

    y_cur += 6
    x_meta = x0
    if rating:
        pill_box = (x_meta, y_cur, x_meta + 76, y_cur + 28)
        draw.rounded_rectangle(pill_box, radius=8, fill=(245, 158, 11, 45), outline=(251, 191, 36, 160), width=1)
        draw.text((x_meta + 10, y_cur + 3), f"★ {rating}", font=f_rating, fill=(251, 191, 36, 255))
        x_meta += 90
    if meta_line:
        draw.text((x_meta, y_cur + 2), meta_line[:52], font=f_meta, fill=(203, 213, 225, 255))
    y_cur += 38

    if overview:
        wrapped_ov = textwrap.wrap(overview, width=68)
        ov_lines = wrapped_ov[:2]
        if len(wrapped_ov) > 2:
            ov_lines[-1] = ov_lines[-1].rstrip(" .") + "…"
        for ln in ov_lines:
            draw.text((x0, y_cur), ln, font=f_over, fill=(180, 195, 215, 240))
            y_cur += 26

    composed = Image.alpha_composite(base, overlay).convert("RGB")
    buf = io.BytesIO()
    composed.save(buf, format="JPEG", quality=88, optimize=True)
    return buf.getvalue()


@tv_launcher_wallpaper_routes.get("/api/v1/tv/launcher-wallpapers")
async def launcher_wallpapers_list(request: web.Request) -> web.Response:
    """Return curated Jellyfin (excluding Mediathek/YouTube) & Seerr launcher wallpaper items."""
    source = request.query.get("source", "all")
    force = request.query.get("force", "0") == "1"
    items = await get_launcher_wallpaper_items(source=source, force=force)
    base_url = f"{request.scheme}://{request.host}"
    out = [
        {
            "id": it["id"],
            "source": it["source"],
            "badge": it["badge"],
            "title": it["title"],
            "year": it["year"],
            "rating": it["rating"],
            "genres": it["genres"],
            "overview": it["overview"],
            "image_url": f"{base_url}/api/v1/tv/launcher-wallpapers/render/{it['id']}.jpg",
        }
        for it in items
    ]
    return web.json_response({"ok": True, "count": len(out), "items": out})


@tv_launcher_wallpaper_routes.get("/api/v1/tv/launcher-wallpapers/render/{item_id}.jpg")
async def launcher_wallpaper_render(request: web.Request) -> web.Response:
    """Render and cache a 1920x1080 recommendation wallpaper JPEG for the given item_id."""
    item_id = request.match_info["item_id"]
    now = time.time()
    cached = _RENDER_CACHE.get(item_id)
    if cached and (now - cached[0] < _RENDER_TTL):
        return web.Response(
            body=cached[1], content_type="image/jpeg", headers={"Cache-Control": "public, max-age=3600"}
        )

    items_map = _ITEMS_CACHE.get("items") or {}
    if item_id not in items_map:
        await get_launcher_wallpaper_items()
        items_map = _ITEMS_CACHE.get("items") or {}

    item = items_map.get(item_id)
    if not item:
        return web.Response(status=404, text="Wallpaper item not found")

    raw_bytes: bytes | None = None
    headers = {"X-Emby-Token": JELLYFIN_API_KEY} if item.get("needs_jf_auth") and JELLYFIN_API_KEY else {}
    try:
        async with aiohttp.ClientSession() as session:
            async with session.get(
                item["backdrop_url"],
                headers=headers,
                timeout=aiohttp.ClientTimeout(total=10),
            ) as resp:
                if resp.status == 200:
                    raw_bytes = await resp.read()
    except Exception as exc:
        log.debug("Backdrop download failed for %s: %s", item_id, exc)

    jpg_bytes = await asyncio.to_thread(render_wallpaper_jpeg, raw_bytes, item)
    if len(_RENDER_CACHE) >= _RENDER_MAX:
        oldest_key = min(_RENDER_CACHE.keys(), key=lambda k: _RENDER_CACHE[k][0])
        _RENDER_CACHE.pop(oldest_key, None)
    _RENDER_CACHE[item_id] = (now, jpg_bytes)
    _ = hashlib.md5(item_id.encode(), usedforsecurity=False).hexdigest()  # keep deterministic key hygiene
    return web.Response(body=jpg_bytes, content_type="image/jpeg", headers={"Cache-Control": "public, max-age=3600"})
