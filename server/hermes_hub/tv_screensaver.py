"""Dynamic Android TV Ambient Screensaver & Assistant Engine (`/api/v1/tv/screensaver`).

Provides rotating 4K/UHD wallpapers (Reddit, Bing Daily 4K, NASA/Unsplash) paired with:
1. Official DWD Weather & WarnWetter for Zorneding/Ebersberg via HA & BrightSky.
2. Real-time S-Bahn S6 departures for Zorneding with departure times, platforms, and delays.
3. Live Tagesschau news headlines and smart home telemetry (Shelly 3EM power in W, active lights).
4. Proactive AI ambient status overview without repetitive time or marketing jargon.
"""

from __future__ import annotations

import asyncio
import logging
import time
from datetime import datetime, timedelta, timezone, tzinfo
from typing import Any
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

import aiohttp
from aiohttp import web

from .smarthome_routes import query_ha_lifestyle_snapshot
from .suggestions import load_active_open_loops, query_live_ha_context
from .summary import get_summary
from .tv_launcher_wallpaper import get_launcher_wallpaper_items
from .tv_screensaver_feeds import (  # noqa: F401
    _AI_BRIEFING_CACHE,
    _AI_BRIEFING_TTL,
    _DWD_CACHE,
    _DWD_TTL,
    _S6_CACHE,
    _S6_TTL,
    _fetch_dwd_weather,
    _fetch_s6_departures,
    _synthesize_gemini_ambient_briefing,
)
from .tv_screensaver_insights import (  # noqa: F401
    HA_CONDITION_MAP,
    TIME_STRIP_RE,
    _clean_markdown_headline,
    _clean_time_references,
    build_screensaver_insights_and_kpis,
)
from .tv_screensaver_news import fetch_personalized_google_news
from .tv_screensaver_wallpapers import (
    CURATED_WALLPAPERS,
    DEFAULT_SUBREDDITS,
    harvest_wallpapers,
)

log = logging.getLogger("hub.tv_screensaver")
tv_screensaver_routes = web.RouteTableDef()
_PAYLOAD_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}
_PAYLOAD_REFRESHING: set[str] = set()
_PAYLOAD_FRESH_TTL = 20.0


async def _compute_tv_screensaver_payload(
    source: str = "all",
    subreddits: str = DEFAULT_SUBREDDITS,
    weather_hint: str = "",
    event_hint: str = "",
) -> dict[str, Any]:
    async with aiohttp.ClientSession() as session:
        weather, ha_life, ha_live, summary_data, s6_data, news_items, media_recs = await asyncio.gather(
            asyncio.create_task(_fetch_dwd_weather()),
            asyncio.create_task(query_ha_lifestyle_snapshot()),
            asyncio.create_task(query_live_ha_context()),
            asyncio.create_task(get_summary(force=False)),
            asyncio.create_task(_fetch_s6_departures(session)),
            asyncio.create_task(fetch_personalized_google_news(session)),
            asyncio.create_task(get_launcher_wallpaper_items(source="all")),
            return_exceptions=True,
        )

    weather = weather if isinstance(weather, dict) else {"location": "Zorneding (DWD)", "formatted": "", "subtitle": ""}
    ha_life = ha_life if isinstance(ha_life, dict) else {}
    ha_live = ha_live if isinstance(ha_live, dict) else {}
    summary_data = summary_data if isinstance(summary_data, dict) else {}
    s6_data = s6_data if isinstance(s6_data, dict) else {"summary": "S6 Zorneding: Fahrplan aktiv"}
    news_items = news_items if isinstance(news_items, list) else []
    media_recs = media_recs if isinstance(media_recs, list) else []

    try:
        berlin_tz: tzinfo = ZoneInfo("Europe/Berlin")
    except ZoneInfoNotFoundError:
        berlin_tz = timezone(timedelta(hours=1))
    now_local = datetime.now(berlin_tz)
    hour = now_local.hour
    wallpapers = await harvest_wallpapers(
        source=source,
        subreddits=subreddits,
        context={
            "weather_condition": (weather_hint or str(weather.get("condition") or "")).lower().strip(),
            "hour": hour,
            "is_night": hour >= 21 or hour < 6,
            "event_title": event_hint or str(weather.get("next_calendar_event") or ""),
            "news_keywords": [str(it.get("title") or "") for it in news_items[:4]],
        },
    )
    if not isinstance(wallpapers, list) or not wallpapers:
        wallpapers = CURATED_WALLPAPERS

    states, stats = ha_life.get("states") or {}, summary_data.get("stats") or {}
    headline, summary_bullets = _clean_markdown_headline(str(summary_data.get("summary") or ""))
    open_loops = load_active_open_loops()
    commute_s6 = s6_data.get("summary") or states.get("commute_s6") or "S6 Zorneding: Pünktlich nach Fahrplan"

    power_raw = states.get("power_watts", "unavailable")
    try:
        power_str = f"{round(float(str(power_raw).strip()))} W"
    except ValueError, TypeError:
        power_str = "Standby" if power_raw in ("unavailable", "unknown", "") else f"{power_raw} W"

    lights_on: list[str] = ha_live.get("lights") or []
    media_playing: list[str] = ha_live.get("media") or []
    pc_on = bool(ha_live.get("pc_power")) or states.get("gaming_pc_power") == "on"

    appliances: list[str] = []
    wm = states.get("washing_machine", "unavailable")
    if wm not in ("unavailable", "unknown", "off", "idle", "stop", ""):
        appliances.append(f"🧺 Waschmaschine: {wm}")
    af = states.get("airfryer_timer", "unavailable")
    if af not in ("unavailable", "unknown", "0", "0.0", "off", ""):
        appliances.append(f"🍟 Airfryer: {af}m")
    coal = states.get("shisha_coal_timer", "unavailable")
    if coal not in ("unavailable", "unknown", "0", "00:00", "off", ""):
        appliances.append(f"🔥 Kohleanzünder: {coal}")

    ai_briefing = await _synthesize_gemini_ambient_briefing(
        weather=weather,
        commute=commute_s6,
        power_str=power_str,
        lights_on=lights_on,
        appliances=appliances,
        media_playing=media_playing,
        headline=headline,
        stats=stats,
        sample_wallpaper_title=wallpapers[0].get("title", "UHD Backdrop"),
    )

    insights, kpis, counts = build_screensaver_insights_and_kpis(
        ai_briefing=ai_briefing,
        weather=weather,
        news_items=news_items,
        open_loops=open_loops,
        media_recs=media_recs,
        s6_data=s6_data,
        headline=headline,
        summary_bullets=summary_bullets,
        stats=stats,
        power_str=power_str,
        lights_on=lights_on,
        appliances=appliances,
        media_playing=media_playing,
        pc_on=pc_on,
    )

    return {
        "ok": True,
        "generated_at": time.time(),
        "wallpapers": wallpapers,
        "weather": weather,
        "ai_briefing": ai_briefing,
        "commute": commute_s6,
        "s6_live": s6_data,
        "smarthome": {
            "power_watts": power_str,
            "lights_on_count": counts["lights_count"],
            "lights_on": lights_on[:6],
            "media_playing": media_playing[:3],
            "appliances": appliances,
            "gaming_pc_on": pc_on,
        },
        "fleet": {
            "headline": headline,
            "bullets": summary_bullets,
            "containers_up": counts["containers_up"],
            "containers_total": counts["containers_total"],
            "paseo_running": counts["paseo_running"],
            "cron_jobs": counts["cron_jobs"],
            "devices_online": counts["devices_online"],
            "devices_total": counts["devices_total"],
        },
        "insights": insights,
        "kpis": kpis,
    }


async def _refresh_payload_bg(
    cache_key: str, source: str, subreddits: str, weather_hint: str = "", event_hint: str = ""
) -> None:
    try:
        payload = await _compute_tv_screensaver_payload(
            source=source, subreddits=subreddits, weather_hint=weather_hint, event_hint=event_hint
        )
        _PAYLOAD_CACHE[cache_key] = (time.time(), payload)
    except Exception as exc:
        log.debug("Background screensaver payload refresh skipped: %s", exc)
    finally:
        _PAYLOAD_REFRESHING.discard(cache_key)


async def build_tv_screensaver_payload(
    source: str = "all",
    subreddits: str = DEFAULT_SUBREDDITS,
    weather_hint: str = "",
    event_hint: str = "",
) -> dict[str, Any]:
    """Return screensaver payload using stale-while-revalidate caching for instant TV startup."""
    cache_key = f"{source}:{subreddits}:{weather_hint.lower()}"
    now = time.time()
    cached = _PAYLOAD_CACHE.get(cache_key)
    if cached:
        ts, payload = cached
        if now - ts < _PAYLOAD_FRESH_TTL:
            return payload
        if cache_key not in _PAYLOAD_REFRESHING:
            _PAYLOAD_REFRESHING.add(cache_key)
            asyncio.create_task(_refresh_payload_bg(cache_key, source, subreddits, weather_hint, event_hint))
        return payload

    payload = await _compute_tv_screensaver_payload(
        source=source, subreddits=subreddits, weather_hint=weather_hint, event_hint=event_hint
    )
    _PAYLOAD_CACHE[cache_key] = (time.time(), payload)
    return payload


@tv_screensaver_routes.get("/api/v1/tv/screensaver")
@tv_screensaver_routes.get("/api/tv/screensaver")
async def tv_screensaver_endpoint(request: web.Request) -> web.Response:
    """Return dynamic wallpapers, DWD weather, real-time S6 departures, and status cards for Android TV."""
    payload = await build_tv_screensaver_payload(
        source=request.query.get("source", "all"),
        subreddits=request.query.get("subreddits", DEFAULT_SUBREDDITS),
        weather_hint=request.query.get("weather", ""),
        event_hint=request.query.get("event", ""),
    )
    return web.json_response(payload)
