"""Dynamic 4K/HD Landscape Wallpaper Harvester for Android TV Screensaver.

Aggregates multiple reliable, landscape-filtered image APIs:
1. Bing Daily 4K Archive (up to 16 days via idx=0 & idx=8)
2. Picsum / Unsplash Curated Pool (randomized pages, strict width > height)
3. Wikimedia Commons Featured Pictures / Picture of the Day
4. NASA Image & Video Library (Earth, Nebula, Space)
5. Optional Pexels API (when PEXELS_API_KEY is configured)
"""

from __future__ import annotations

import asyncio
import logging
import os
import random
import re
import time
from typing import Any

import aiohttp

log = logging.getLogger("hub.tv_screensaver.wallpapers")

DEFAULT_SUBREDDITS = "EarthPorn+SpacePorn+CityPorn+MinimalWallpaper+wallpapers"

CURATED_WALLPAPERS: list[dict[str, str]] = [
    {
        "url": "https://images.unsplash.com/photo-1506744038136-46273834b3fb?auto=format&fit=crop&w=1920&q=85",
        "title": "Yosemite Valley Mist at Sunrise",
        "source": "Unsplash 4K",
        "theme": "morning",
    },
    {
        "url": "https://images.unsplash.com/photo-1464822759023-fed622ff2c3b?auto=format&fit=crop&w=1920&q=85",
        "title": "Alpine Peaks & Dramatic Clouds",
        "source": "Unsplash 4K",
        "theme": "cloudy",
    },
    {
        "url": "https://images.unsplash.com/photo-1511497584788-87676104235f?auto=format&fit=crop&w=1920&q=85",
        "title": "Pacific Northwest Forest Fog",
        "source": "Unsplash 4K",
        "theme": "fog",
    },
    {
        "url": "https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?auto=format&fit=crop&w=1920&q=85",
        "title": "Highland Valley Morning Glow",
        "source": "Unsplash 4K",
        "theme": "sunny",
    },
    {
        "url": "https://images.unsplash.com/photo-1507525428034-b723cf961d3e?auto=format&fit=crop&w=1920&q=85",
        "title": "Tropical Sunset Horizon",
        "source": "Unsplash 4K",
        "theme": "evening",
    },
    {
        "url": "https://images.unsplash.com/photo-1451187580459-43490279c0fa?auto=format&fit=crop&w=1920&q=85",
        "title": "Orbital Earth Night Lights from Space",
        "source": "NASA / Unsplash",
        "theme": "night",
    },
    {
        "url": "https://images.unsplash.com/photo-1519681393784-d120267933ba?auto=format&fit=crop&w=1920&q=85",
        "title": "Starry Night Over Snow Mountains",
        "source": "Unsplash 4K",
        "theme": "snowy",
    },
    {
        "url": "https://images.unsplash.com/photo-1477959858617-67f85cf4f1df?auto=format&fit=crop&w=1920&q=85",
        "title": "Metropolitan Skyline Twilight",
        "source": "Unsplash 4K",
        "theme": "rainy",
    },
]

WEATHER_QUERY_MAP: dict[str, tuple[str, str]] = {
    "rainy": ("rain city reflection landscape", "Regen-Stimmung"),
    "pouring": ("dramatic rain storm landscape", "Starkregen"),
    "lightning": ("lightning storm night landscape", "Gewitter"),
    "lightning-rainy": ("thunderstorm clouds night", "Gewitter"),
    "snowy": ("snowy alpine winter mountains", "Schnee & Winter"),
    "snowy-rainy": ("winter mist mountains landscape", "Schneeregen"),
    "fog": ("misty forest morning fog", "Nebel"),
    "cloudy": ("dramatic clouds mountains", "Bewölkt"),
    "partlycloudy": ("alpine mountains clouds landscape", "Leicht bewölkt"),
    "partly-cloudy-day": ("alpine mountains sunlight clouds", "Wechselhaft"),
    "sunny": ("golden sunlight alpine lake", "Sonnig"),
    "clear-night": ("milky way aurora night sky", "Sternenklar"),
    "windy": ("coastal waves dramatic wind", "Windig"),
}

_WALLPAPER_CACHE: dict[str, tuple[float, list[dict[str, str]]]] = {}
_WALLPAPER_TTL = 600.0
_HEADERS = {"User-Agent": "HermesLinkTV/0.9.5 (Android TV Ambient Screensaver)"}


def build_context_query(context: dict[str, Any] | None) -> tuple[str, str, str]:
    """Derive (search_query, theme_key, reason_label) from weather, time, events & news."""
    ctx = context or {}
    weather_key = str(ctx.get("weather_condition") or "").lower().strip()
    is_night = bool(ctx.get("is_night"))
    hour = int(ctx.get("hour", 12))
    event_title = str(ctx.get("event_title") or "").lower()
    news_kw = " ".join(str(x) for x in (ctx.get("news_keywords") or [])).lower()

    if any(k in event_title for k in ("weihnacht", "christmas", "advent")):
        return ("christmas winter alps snow lights", "event", "Festtags-Atmosphäre")
    if any(k in event_title for k in ("geburtstag", "birthday", "party")):
        return ("bokeh city lights celebration night", "event", "Event-Stimmung")
    if any(k in event_title for k in ("urlaub", "flug", "reise", "travel")):
        return ("scenic mountain road horizon", "event", "Reise-Vorfreude")
    if any(k in news_kw for k in ("weltraum", "nasa", "spacex", "mond", "mars", "galaxy")):
        return ("earth from space nebula", "space", "News: Raumfahrt")

    if weather_key in WEATHER_QUERY_MAP and not (is_night and weather_key in ("sunny", "partlycloudy")):
        q, lbl = WEATHER_QUERY_MAP[weather_key]
        return (q, weather_key, lbl)
    if is_night or hour >= 21 or hour < 5:
        return ("aurora borealis starry night landscape", "night", "Nacht-Stimmung")
    if 5 <= hour < 9:
        return ("sunrise mist mountains lake", "morning", "Morgenstimmung")
    if 17 <= hour < 21:
        return ("sunset golden hour alps", "evening", "Abendstimmung")
    return ("bavarian alps scenic landscape", "day", "Tages-Landschaft")


async def _fetch_bing_wallpapers(session: aiohttp.ClientSession) -> list[dict[str, str]]:
    items: list[dict[str, str]] = []
    for idx in (0, 8):
        try:
            url = f"https://www.bing.com/HPImageArchive.aspx?format=js&idx={idx}&n=8&mkt=de-DE"
            async with session.get(url, headers=_HEADERS) as resp:
                if resp.status != 200:
                    continue
                data = await resp.json(content_type=None)
                for img in data.get("images") or []:
                    rel = str(img.get("url") or "")
                    if not rel:
                        continue
                    full_url = f"https://www.bing.com{rel}" if rel.startswith("/") else rel
                    title = str(img.get("title") or img.get("copyright") or "Bing Daily")
                    c_str = str(img.get("copyright") or "Bing UHD")
                    author = c_str.split("(")[-1].rstrip(")") if "(" in c_str else "Bing Daily"
                    items.append(
                        {"url": full_url, "title": title[:90], "source": "Bing Daily 4K", "author": author[:50]}
                    )
        except Exception as exc:
            log.debug("Bing wallpaper harvest (idx=%s) skipped: %s", idx, exc)
    return items


async def _fetch_picsum_wallpapers(session: aiohttp.ClientSession) -> list[dict[str, str]]:
    items: list[dict[str, str]] = []
    page = random.randint(1, 15)
    try:
        url = f"https://picsum.photos/v2/list?page={page}&limit=30"
        async with session.get(url, headers=_HEADERS) as resp:
            if resp.status == 200:
                rows = await resp.json(content_type=None)
                if isinstance(rows, list):
                    for row in rows:
                        if not isinstance(row, dict):
                            continue
                        w = int(row.get("width") or 0)
                        h = int(row.get("height") or 0)
                        pic_id = str(row.get("id") or "").strip()
                        if not pic_id or w < 1280 or h <= 0 or w <= h:
                            continue
                        author = str(row.get("author") or "Unsplash").strip()
                        items.append(
                            {
                                "url": f"https://picsum.photos/id/{pic_id}/1920/1080",
                                "title": f"Curated Photography by {author}",
                                "source": "Picsum / Unsplash",
                                "author": author[:50],
                            }
                        )
    except Exception as exc:
        log.debug("Picsum wallpaper harvest skipped: %s", exc)
    return items[:16]


async def _fetch_wikimedia_wallpapers(
    session: aiohttp.ClientSession, query: str = "", reason: str = ""
) -> list[dict[str, str]]:
    items: list[dict[str, str]] = []
    try:
        if query:
            safe_q = query.replace(" ", "%20")
            url = (
                "https://commons.wikimedia.org/w/api.php"
                f"?action=query&generator=search&gsrnamespace=6&gsrsearch={safe_q}%20filetype:bitmap"
                "&gsrlimit=20&prop=imageinfo&iiprop=url|size|extmetadata&iiurlwidth=1920&format=json"
            )
        else:
            url = (
                "https://commons.wikimedia.org/w/api.php"
                "?action=query&generator=categorymembers&gcmtitle=Category:Featured_pictures_of_landscapes"
                "&gcmtype=file&gcmlimit=25&prop=imageinfo&iiprop=url|size|extmetadata"
                "&iiurlwidth=1920&format=json"
            )
        async with session.get(url, headers=_HEADERS) as resp:
            if resp.status == 200:
                data = await resp.json(content_type=None)
                pages = (data.get("query") or {}).get("pages") or {}
                for page in pages.values():
                    infos = page.get("imageinfo") or []
                    if not infos:
                        continue
                    info = infos[0]
                    w = int(info.get("width") or 0)
                    h = int(info.get("height") or 0)
                    thumb_url = str(info.get("thumburl") or info.get("url") or "")
                    if not thumb_url.startswith("https://") or w < 1280 or h <= 0 or w <= h:
                        continue
                    raw_title = str(page.get("title") or "Featured Landscape").replace("File:", "").rsplit(".", 1)[0]
                    clean_title = re.sub(r"[_]+", " ", raw_title).strip()[:90]
                    entry: dict[str, str] = {
                        "url": thumb_url,
                        "title": clean_title or "Wikimedia Featured",
                        "source": "Wikimedia Commons",
                        "author": "Commons Featured",
                    }
                    if reason:
                        entry["reason"] = reason
                    items.append(entry)
    except Exception as exc:
        log.debug("Wikimedia wallpaper harvest skipped: %s", exc)
    return items[:12]


async def _fetch_nasa_wallpapers(session: aiohttp.ClientSession, prefer_space: bool = False) -> list[dict[str, str]]:
    items: list[dict[str, str]] = []
    queries = (
        ("nebula hubble", "galaxy webb", "aurora borealis")
        if prefer_space
        else ("earth from space", "nebula hubble", "galaxy webb", "aurora borealis")
    )
    query = random.choice(queries)
    try:
        url = f"https://images-api.nasa.gov/search?q={query.replace(' ', '%20')}&media_type=image&page=1"
        async with session.get(url, headers=_HEADERS) as resp:
            if resp.status == 200:
                data = await resp.json(content_type=None)
                coll = ((data.get("collection") or {}).get("items") or [])[:20]
                for entry in coll:
                    links = entry.get("links") or []
                    meta_list = entry.get("data") or []
                    if not links or not meta_list:
                        continue
                    href = str(links[0].get("href") or "")
                    if not href.startswith("https://"):
                        continue
                    title = str(meta_list[0].get("title") or "NASA Space Imagery")[:90]
                    items.append(
                        {
                            "url": href,
                            "title": title,
                            "source": "NASA Image Library",
                            "author": "NASA",
                            "reason": "Weltraum • NASA",
                        }
                    )
    except Exception as exc:
        log.debug("NASA wallpaper harvest skipped: %s", exc)
    return items[:10]


async def _fetch_pexels_wallpapers(
    session: aiohttp.ClientSession, query: str = "", reason: str = ""
) -> list[dict[str, str]]:
    api_key = os.getenv("PEXELS_API_KEY", "").strip()
    if not api_key:
        return []
    items: list[dict[str, str]] = []
    topics = ("nature landscape", "mountains", "ocean sunset", "night sky", "architecture")
    chosen = query or random.choice(topics)
    try:
        url = f"https://api.pexels.com/v1/search?query={chosen.replace(' ', '%20')}&orientation=landscape&size=large&per_page=15"
        async with session.get(url, headers={**_HEADERS, "Authorization": api_key}) as resp:
            if resp.status == 200:
                data = await resp.json(content_type=None)
                for photo in data.get("photos") or []:
                    src_map = photo.get("src") or {}
                    img_url = str(src_map.get("landscape") or src_map.get("large2x") or "")
                    if not img_url.startswith("https://"):
                        continue
                    author = str(photo.get("photographer") or "Pexels")
                    alt = str(photo.get("alt") or f"Photo by {author}")[:90]
                    entry: dict[str, str] = {"url": img_url, "title": alt, "source": "Pexels 4K", "author": author[:50]}
                    if reason:
                        entry["reason"] = reason
                    items.append(entry)
    except Exception as exc:
        log.debug("Pexels wallpaper harvest skipped: %s", exc)
    return items[:12]


async def harvest_wallpapers(
    source: str = "all",
    subreddits: str = DEFAULT_SUBREDDITS,
    context: dict[str, Any] | None = None,
) -> list[dict[str, str]]:
    """Aggregate, deduplicate, and context-prioritize landscape wallpapers from dynamic APIs."""
    del subreddits  # Legacy parameter kept for API compatibility; Reddit source retired.
    src = (source or "all").strip().lower()
    ctx = context or {}
    ctx_query, theme_key, reason_label = build_context_query(ctx)
    media_art = str(ctx.get("media_artwork_url") or "").strip()
    media_title = str(ctx.get("media_title") or "Wiedergabe").strip()
    cache_key = f"{src}:{theme_key}"
    now = time.time()
    cached = _WALLPAPER_CACHE.get(cache_key)
    if cached and (now - cached[0] < _WALLPAPER_TTL) and cached[1]:
        base_pool = list(cached[1])
    else:
        base_pool = []
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=4.5)) as session:
            tasks: list[Any] = []
            if src in ("all", "bing"):
                tasks.append(_fetch_bing_wallpapers(session))
            if src in ("all", "picsum", "unsplash"):
                tasks.append(_fetch_picsum_wallpapers(session))
            if src in ("all", "wikimedia"):
                tasks.append(_fetch_wikimedia_wallpapers(session, query=ctx_query, reason=reason_label))
                tasks.append(_fetch_wikimedia_wallpapers(session))
            if src in ("all", "nasa"):
                tasks.append(
                    _fetch_nasa_wallpapers(session, prefer_space=(theme_key in ("night", "clear-night", "space")))
                )
            if src in ("all", "pexels"):
                tasks.append(_fetch_pexels_wallpapers(session, query=ctx_query, reason=reason_label))
            if tasks:
                for res in await asyncio.gather(*tasks, return_exceptions=True):
                    if isinstance(res, list):
                        base_pool.extend(res)

        if len(base_pool) < 6 or src == "unsplash":
            matched = [w for w in CURATED_WALLPAPERS if w.get("theme") == theme_key]
            rest = [w for w in CURATED_WALLPAPERS if w.get("theme") != theme_key]
            base_pool.extend(matched + rest)

        deduped: list[dict[str, str]] = []
        seen: set[str] = set()
        for w in base_pool:
            u = w.get("url", "")
            if u and u not in seen:
                seen.add(u)
                deduped.append(w)

        themed = [w for w in deduped if w.get("reason") == reason_label or w.get("theme") == theme_key]
        others = [w for w in deduped if w not in themed]
        if len(others) > 2:
            random.shuffle(others)
        base_pool = themed + others
        _WALLPAPER_CACHE[cache_key] = (now, base_pool)

    if media_art.startswith(("http://", "https://")):
        return [
            {
                "url": media_art,
                "title": media_title[:90],
                "source": "Live Media Artwork",
                "reason": "Aktuelle Wiedergabe",
                "theme": "media",
            },
            *[w for w in base_pool if w.get("url") != media_art],
        ]
    return base_pool
