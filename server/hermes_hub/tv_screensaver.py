"""Dynamic Android TV Ambient Screensaver & Assistant Engine (`/api/v1/tv/screensaver`).

Provides rotating 4K/UHD wallpapers (Reddit, Bing Daily 4K, NASA/Unsplash) paired with:
1. Configurable weather forecast via Home Assistant & BrightSky.
2. Optional real-time transit departures via configured transit API URLs.
3. Live news headlines and smart home telemetry (power meter in W, active lights).
4. Proactive AI ambient status overview without repetitive time or marketing jargon.
"""

from __future__ import annotations

import asyncio
import logging
import os
import time
from datetime import datetime, timedelta, timezone, tzinfo
from typing import Any
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

import aiohttp
from aiohttp import web

from .ha_alert_enricher import is_appliance_truly_active, query_live_ha_problem_alerts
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
        weather, ha_life, ha_live, summary_data, s6_data, news_items, media_recs, ha_alerts = await asyncio.gather(
            asyncio.create_task(_fetch_dwd_weather()),
            asyncio.create_task(query_ha_lifestyle_snapshot()),
            asyncio.create_task(query_live_ha_context()),
            asyncio.create_task(get_summary(force=False)),
            asyncio.create_task(_fetch_s6_departures(session)),
            asyncio.create_task(fetch_personalized_google_news(session)),
            asyncio.create_task(get_launcher_wallpaper_items(source="all")),
            asyncio.create_task(query_live_ha_problem_alerts()),
            return_exceptions=True,
        )

    weather = weather if isinstance(weather, dict) else {"location": "Local", "formatted": "", "subtitle": ""}
    ha_life = ha_life if isinstance(ha_life, dict) else {}
    ha_live = ha_live if isinstance(ha_live, dict) else {}
    summary_data = summary_data if isinstance(summary_data, dict) else {}
    s6_data = s6_data if isinstance(s6_data, dict) else {"summary": ""}
    news_items = news_items if isinstance(news_items, list) else []
    media_recs = media_recs if isinstance(media_recs, list) else []
    ha_alerts = ha_alerts if isinstance(ha_alerts, list) else []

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
    commute_s6 = s6_data.get("summary") or states.get("commute_s6") or ""

    power_raw = states.get("power_watts", "unavailable")
    try:
        power_str = f"{round(float(str(power_raw).strip()))} W"
    except (ValueError, TypeError):
        power_str = "Standby" if power_raw in ("unavailable", "unknown", "") else f"{power_raw} W"

    lights_on: list[str] = ha_live.get("lights") or []
    media_playing: list[str] = ha_live.get("media") or []
    pc_on = bool(ha_live.get("pc_power")) or states.get("gaming_pc_power") == "on"

    entities_map = ha_life.get("entities") or {}
    last_changed_map = ha_life.get("last_changed") or {}
    appliances: list[str] = []
    appliance_cards: list[dict[str, Any]] = []
    wm = states.get("washing_machine", "unavailable")
    wm_show, wm_urgent = is_appliance_truly_active(
        str(entities_map.get("washing_machine") or "sensor.washing_machine"),
        str(wm),
        str(last_changed_map.get("washing_machine") or ""),
    )
    if wm_show:
        appliances.append(f"🧺 Waschmaschine: {wm}")
        appliance_cards.append(
            {
                "id": "washing_machine",
                "name": "Waschmaschine",
                "state_label": str(wm),
                "icon": "🧺",
                "accent_hex": "#38BDF8",
                "urgent": wm_urgent,
            }
        )
    af = states.get("airfryer_timer", "unavailable")
    af_show, af_urgent = is_appliance_truly_active(
        str(entities_map.get("airfryer_timer") or "sensor.airfryer_timer"),
        str(af),
        str(last_changed_map.get("airfryer_timer") or ""),
    )
    if af_show:
        appliances.append(f"🍟 Airfryer: {af}m")
        eta_m = int(float(str(af))) if str(af).replace(".", "", 1).isdigit() else None
        appliance_cards.append(
            {
                "id": "airfryer",
                "name": "Airfryer",
                "state_label": "Aktiv" if eta_m else str(af),
                "eta_minutes": eta_m,
                "eta_label": f"{eta_m}m übrig" if eta_m is not None else str(af),
                "icon": "🍟",
                "accent_hex": "#F59E0B",
                "urgent": af_urgent,
            }
        )
    rice = states.get("rice_cooker", "unavailable")
    rice_show, rice_urgent = is_appliance_truly_active(
        str(entities_map.get("rice_cooker") or "sensor.rice_cooker"),
        str(rice),
        str(last_changed_map.get("rice_cooker") or ""),
    )
    if rice_show:
        appliances.append(f"🍚 Reiskocher: {rice}")
        appliance_cards.append(
            {
                "id": "rice_cooker",
                "name": "Reiskocher",
                "state_label": str(rice),
                "icon": "🍚",
                "accent_hex": "#34D399",
                "urgent": rice_urgent,
            }
        )
    custom_timer = states.get("appliance_timer", "unavailable")
    ct_show, ct_urgent = is_appliance_truly_active(
        str(entities_map.get("appliance_timer") or "sensor.appliance_timer"),
        str(custom_timer),
        str(last_changed_map.get("appliance_timer") or ""),
    )
    if ct_show:
        appliances.append(f"🔥 Timer: {custom_timer}")
        appliance_cards.append(
            {
                "id": "appliance_timer",
                "name": "Geräte-Timer",
                "state_label": "Aktiv",
                "eta_label": str(custom_timer),
                "icon": "🔥",
                "accent_hex": "#EF4444",
                "urgent": ct_urgent,
            }
        )
    try:
        from .timers import _ACTIVE_TIMERS

        now_ts = time.time()
        for tid, t_rec in list(_ACTIVE_TIMERS.items()):
            if t_rec.get("status") != "running":
                continue
            rem_s = max(0, int(float(t_rec.get("fires_at") or now_ts) - now_ts))
            tot_s = max(1, int(t_rec.get("seconds") or rem_s or 1))
            pct = max(0, min(100, round(100 * (1.0 - (rem_s / tot_s)))))
            rem_m = max(0, round(rem_s / 60))
            lbl = str(t_rec.get("label") or "Timer")
            appliances.append(f"⏱️ {lbl}: {rem_m}m")
            appliance_cards.append(
                {
                    "id": f"timer_{tid}",
                    "name": lbl,
                    "state_label": "Läuft",
                    "progress_percent": pct,
                    "eta_minutes": rem_m,
                    "eta_label": f"{rem_m}m übrig" if rem_m > 0 else f"{rem_s}s",
                    "icon": "⏱️",
                    "accent_hex": "#06B6D4",
                    "urgent": rem_s <= 60,
                }
            )
    except Exception as exc:
        log.debug("Active timers screensaver enrich skipped: %s", exc)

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
        ha_alerts=ha_alerts,
    )

    active_notices: list[dict[str, Any]] = []
    try:
        from .telegram_notify_state import _SENT_NOTIFICATIONS

        for rec in list(_SENT_NOTIFICATIONS.values())[:10]:
            if isinstance(rec, dict) and (rec.get("title") or rec.get("body")):
                active_notices.append(
                    {
                        "id": str(rec.get("notice_id") or rec.get("tag") or "hub"),
                        "topic": str(rec.get("topic") or "assistant"),
                        "triage_tier": str(rec.get("triage_tier") or "normal"),
                        "title": str(rec.get("title") or ""),
                        "message": str(rec.get("body") or ""),
                    }
                )
    except (ImportError, AttributeError, KeyError, TypeError, ValueError) as exc:
        log.debug("Active notices screensaver enrich skipped: %s", exc)

    raw_depth = str(os.getenv("TV_SCREENSAVER_SPATIAL_DEPTH", "subtle")).strip().lower()
    if raw_depth in ("none", "false", "0"):
        spatial_depth = "off"
    elif raw_depth in ("cinematic", "high", "strong"):
        spatial_depth = "cinema"
    elif raw_depth in ("off", "subtle", "cinema"):
        spatial_depth = raw_depth
    else:
        spatial_depth = "subtle"

    fleet_pill = str(counts.get("fleet_pill") or "")
    spotlight_pills = list(kpis)
    if fleet_pill and fleet_pill not in spotlight_pills:
        spotlight_pills.append(fleet_pill)

    return {
        "ok": True,
        "generated_at": time.time(),
        "settings": {
            "spatial_depth_mode": spatial_depth,
        },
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
            "appliance_cards": appliance_cards,
            "gaming_pc_on": pc_on,
        },
        "appliances": appliance_cards,
        "active_notices": active_notices,
        "fleet_pill": fleet_pill,
        "spotlight_stage": {
            "items": insights,
            "status_pills": spotlight_pills[:3],
            "has_pinned_alert": any(str(i.get("triage_tier") or "") in ("urgent", "critical") for i in insights),
        },
        "autopilot": {
            "mode": "active",
            "label": "Autopilot",
            "active": True,
            "pending_approvals": len(open_loops),
            "summary": f"{len(appliance_cards)} Geräte aktiv" if appliance_cards else "Smart Home bereit",
            "accent_hex": "#34D399" if not open_loops else "#FBBF24",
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
        "ha_media_sessions": weather.get("ha_media_sessions") or [],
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
