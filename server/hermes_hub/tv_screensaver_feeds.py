"""Data fetchers and AI briefing synthesis for Android TV Ambient Screensaver."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import re
import time
from datetime import datetime
from typing import Any
from zoneinfo import ZoneInfo

import aiohttp

from .config import SUMMARY_MODEL
from .config_overlay import env_or_overlay
from .smart_home import render_ha_template
from .tv_screensaver_insights import HA_CONDITION_MAP, _clean_time_references
from .upstream import upstream

log = logging.getLogger("hub.tv_screensaver")

_DWD_CACHE: dict[str, Any] = {"ts": 0.0, "data": {}}
_AI_BRIEFING_CACHE: dict[str, Any] = {"ts": 0.0, "data": {}}
_AI_BRIEFING_TTL = 120.0
_S6_CACHE: dict[str, Any] = {"ts": 0.0, "data": {}}
_DWD_TTL = 60.0
_S6_TTL = 30.0


async def _fetch_dwd_weather() -> dict[str, Any]:
    """Query configured weather via Home Assistant template & optional BrightSky coordinates."""
    now = time.time()
    if _DWD_CACHE["data"] and (now - _DWD_CACHE["ts"] < _DWD_TTL):
        return _DWD_CACHE["data"]

    weather_entity = os.getenv("WEATHER_ENTITY_ID", "weather.home")
    rain_sensor = os.getenv("WEATHER_RAIN_SENSOR", "sensor.precipitation_probability")
    warn_sensor = os.getenv("WEATHER_WARNING_SENSOR", "sensor.weather_warning_level")
    tpl = (
        f"state={{{{ states('{weather_entity}') }}}}|||"
        f"temp={{{{ state_attr('{weather_entity}', 'temperature') }}}}|||"
        f"rain={{{{ states('{rain_sensor}') }}}}|||"
        f"warn={{{{ state_attr('{warn_sensor}', 'warning_1_name') or states('{warn_sensor}') }}}}|||"
        "cal_msg={{ state_attr((states.calendar | map(attribute='entity_id') | first | default('')), 'message') }}|||"
        "cal_start={{ state_attr((states.calendar | map(attribute='entity_id') | first | default('')), 'start_time') }}"
    )
    ha_parsed: dict[str, str] = {}
    try:
        res_str = await render_ha_template(tpl, timeout_sec=3.0)
        if res_str:
            for item in res_str.split("|||"):
                if "=" in item:
                    k, v = item.split("=", 1)
                    ha_parsed[k.strip()] = v.strip()
    except Exception as exc:
        log.debug("HA DWD template query skipped: %s", exc)

    hourly_strip: list[dict[str, str]] = []
    dwd_temp: float | None = None
    dwd_cond_key = ha_parsed.get("state", "").lower()
    dwd_rain_prob = 0
    temp_min, temp_max = None, None

    if ha_parsed.get("temp") and ha_parsed["temp"] not in ("None", "unknown", "unavailable", ""):
        try:
            dwd_temp = round(float(ha_parsed["temp"]), 1)
        except ValueError:
            pass
    if ha_parsed.get("rain") and ha_parsed["rain"] not in ("None", "unknown", "unavailable", ""):
        try:
            dwd_rain_prob = int(float(ha_parsed["rain"]))
        except ValueError:
            pass

    lat = os.getenv("WEATHER_LAT", "").strip()
    lon = os.getenv("WEATHER_LON", "").strip()
    if lat and lon:
        try:
            today_str = datetime.now(ZoneInfo("Europe/Berlin")).strftime("%Y-%m-%d")
            bs_url = f"https://api.brightsky.dev/weather?lat={lat}&lon={lon}&date={today_str}&tz=Europe/Berlin"
            async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=3.0)) as session:
                async with session.get(bs_url) as resp:
                    if resp.status == 200:
                        bs_data = await resp.json(content_type=None)
                        records = bs_data.get("weather") or []
                        temps = [float(r["temperature"]) for r in records if r.get("temperature") is not None]
                        if temps:
                            temp_min, temp_max = round(min(temps), 1), round(max(temps), 1)
                        now_iso = datetime.now(ZoneInfo("Europe/Berlin")).strftime("%Y-%m-%dT%H")
                        cur_idx = next(
                            (i for i, r in enumerate(records) if str(r.get("timestamp", "")).startswith(now_iso)), 0
                        )
                        if records:
                            cur = records[cur_idx]
                            if dwd_temp is None and cur.get("temperature") is not None:
                                dwd_temp = round(float(cur["temperature"]), 1)
                            if not dwd_cond_key or dwd_cond_key in ("unknown", "unavailable", "none"):
                                dwd_cond_key = str(cur.get("icon") or cur.get("condition") or "partly-cloudy-day").lower()
                            if not dwd_rain_prob and cur.get("precipitation_probability") is not None:
                                dwd_rain_prob = int(cur["precipitation_probability"])
                            for step in records[cur_idx + 1 : cur_idx + 10 : 2][:4]:
                                ts_raw = str(step.get("timestamp") or "")
                                hr = ts_raw[11:16] if len(ts_raw) >= 16 else ""
                                st_icon, _ = HA_CONDITION_MAP.get(
                                    str(step.get("icon") or step.get("condition") or "").lower(), ("🌤️", "")
                                )
                                hourly_strip.append(
                                    {
                                        "time": hr,
                                        "icon": st_icon,
                                        "temp": f"{round(float(step.get('temperature') or dwd_temp or 14.0))}°",
                                    }
                                )
        except Exception as exc:
            log.debug("BrightSky API query fallback: %s", exc)

    icon, cond_de = HA_CONDITION_MAP.get(dwd_cond_key, ("🌤️", "Heiter"))
    final_temp = dwd_temp if dwd_temp is not None else 14.0
    tmax = temp_max if temp_max is not None else round(final_temp + 3.0, 1)
    tmin = temp_min if temp_min is not None else round(final_temp - 4.0, 1)
    warning_str = ha_parsed.get("warn", "")
    if warning_str in ("0", "None", "unknown", "unavailable", "ok"):
        warning_str = ""

    cal_event = ""
    if ha_parsed.get("cal_msg") and ha_parsed["cal_msg"] not in ("None", "unknown", "unavailable", ""):
        cal_start = ha_parsed.get("cal_start", "").strip()
        m_dt = re.match(r"^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2}))?", cal_start)
        if m_dt:
            y, mo, d, hh, mm = m_dt.groups()
            date_de = f"{d}.{mo}.{y}"
            cal_event = (
                f"{ha_parsed['cal_msg']} ({date_de} · {hh}:{mm} Uhr)"
                if (hh and mm and not (hh == "00" and mm == "00"))
                else f"{ha_parsed['cal_msg']} ({date_de})"
            )
        else:
            cal_event = ha_parsed["cal_msg"]

    out = {
        "provider": str(env_or_overlay("WEATHER_PROVIDER", "weather_provider", "Local Weather Station")),
        "location": str(env_or_overlay("WEATHER_LOCATION", "weather_location", "Local")),
        "temp_c": final_temp,
        "condition": cond_de,
        "icon": icon,
        "temp_max_c": tmax,
        "temp_min_c": tmin,
        "rain_prob_pct": dwd_rain_prob,
        "dwd_warning": warning_str,
        "next_calendar_event": cal_event,
        "hourly_forecast": hourly_strip,
        "formatted": f"{icon} {final_temp}°C",
        "subtitle": f"{cond_de} • H:{round(tmax)}° T:{round(tmin)}° • ☔ {dwd_rain_prob}%",
    }
    _DWD_CACHE.update(ts=now, data=out)
    return out


async def _fetch_s6_departures(session: aiohttp.ClientSession) -> dict[str, Any]:
    """Fetch live real-time transit departures via configured TRANSIT_API_URLS."""
    now = time.time()
    if _S6_CACHE["data"] and (now - _S6_CACHE["ts"] < _S6_TTL):
        return _S6_CACHE["data"]

    urls = env_or_overlay("TRANSIT_API_URLS", "transit_api_urls", [])
    if isinstance(urls, str):
        urls = [u.strip() for u in urls.split(",") if u.strip()]
    if not urls:
        return {"summary": ""}
    m_deps: list[dict[str, Any]] = []
    e_deps: list[dict[str, Any]] = []

    for u in urls:
        try:
            async with session.get(u, timeout=aiohttp.ClientTimeout(total=2.5)) as resp:
                if resp.status == 200:
                    data = await resp.json(content_type=None)
                    for d in data.get("departures") or []:
                        train = str(d.get("train") or "")
                        if "S6" not in train and "S 6" not in train and train != "S":
                            continue
                        dest = str(d.get("destination") or "")
                        sched = str(d.get("scheduledDeparture") or d.get("scheduledArrival") or "")
                        delay = int(d.get("delayDeparture") or d.get("delayArrival") or 0)
                        plat = str(d.get("platform") or d.get("scheduledPlatform") or "")
                        entry = {
                            "dest": dest,
                            "time": sched,
                            "delay": delay,
                            "platform": plat,
                            "cancelled": bool(d.get("isCancelled")),
                        }
                        inbound_keywords = [
                            k.strip().lower()
                            for k in os.getenv("TRANSIT_INBOUND_KEYWORDS", "center,central,main").split(",")
                            if k.strip()
                        ]
                        if any(k in dest.lower() for k in inbound_keywords):
                            m_deps.append(entry)
                        else:
                            e_deps.append(entry)
                    if m_deps or e_deps:
                        break
        except Exception as exc:
            log.debug("DBF departures at %s skipped: %s", u, exc)

    def _fmt(e: dict[str, Any], short_d: str) -> str:
        if e["cancelled"]:
            return f"S6 → {short_d}: {e['time']} (Ausfall, Gl. {e['platform']})"
        dl = "Pünktlich" if e["delay"] <= 0 else f"+{e['delay']} min"
        return f"S6 → {short_d}: {e['time']} ({dl}, Gl. {e['platform']})"

    parts = []
    next_m, next_e = m_deps[0] if m_deps else None, e_deps[0] if e_deps else None
    if next_m:
        parts.append(_fmt(next_m, next_m["dest"] or "Inbound"))
        if len(m_deps) > 1:
            m2 = m_deps[1]
            parts.append(f"then {m2['time']} ({'+' + str(m2['delay']) + 'm' if m2['delay'] > 0 else 'On time'})")
    elif next_e:
        parts.append(_fmt(next_e, next_e["dest"]))

    commute_str = " • ".join(parts) if parts else ""
    res = {"summary": commute_str, "next_m": next_m, "next_e": next_e, "m_deps": m_deps[:3], "e_deps": e_deps[:3]}
    _S6_CACHE.update(ts=now, data=res)
    return res


async def _synthesize_gemini_ambient_briefing(
    weather: dict[str, Any],
    commute: str,
    power_str: str,
    lights_on: list[str],
    appliances: list[str],
    media_playing: list[str],
    headline: str,
    stats: dict[str, Any],
    sample_wallpaper_title: str,
) -> dict[str, str]:
    """Generate a clean, professional proactive status overview via OmniRoute."""
    now = time.time()
    if _AI_BRIEFING_CACHE["data"] and (now - _AI_BRIEFING_CACHE["ts"] < _AI_BRIEFING_TTL):
        return _AI_BRIEFING_CACHE["data"]

    try:
        now_dt = datetime.now(ZoneInfo("Europe/Berlin"))
    except Exception:
        now_dt = datetime.now()

    hour, weekday_idx = now_dt.hour, now_dt.weekday()
    weekday_names = ["Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag"]
    weekday_de = weekday_names[weekday_idx]
    is_weekend = weekday_idx >= 5

    if is_weekend:
        day_phase = (
            f"Schönen {weekday_de}morgen"
            if 6 <= hour < 12
            else (
                "Schönes Wochenende"
                if 12 <= hour < 18
                else (f"Schönen {weekday_de}abend" if 18 <= hour < 23 else "Ruhige Nacht")
            )
        )
    else:
        day_phase = (
            "Guten Morgen"
            if 5 <= hour < 11
            else ("Guten Tag" if 11 <= hour < 18 else ("Guten Abend" if 18 <= hour < 23 else "Gute Nacht"))
        )

    lights_count = len(lights_on)
    lights_desc = f"{lights_count} Licht aktiv" if lights_count == 1 else f"{lights_count} Lichter aktiv"

    loc_label = str(weather.get("location") or "Local")
    sys_prompt = (
        "Du bist der Ambient-Status-Assistent auf dem Wohnzimmer-TV. "
        "Formuliere sachlich, präzise, professionell und auf den Punkt auf Deutsch. "
        "Verwende KEIN Marketing-Sprech, keine übertrieben blumigen Phrasen und keine Phantasie- oder Projektnamen. "
        "STRIKTE VORGABE: Nenne KEINE Uhrzeiten ('X:XX Uhr'), da die Uhrzeit bereits groß auf dem TV angezeigt wird! "
        f"Heute ist {weekday_de}. Antworte AUSSCHLIESSLICH als valides JSON-Objekt mit genau diesen 4 Feldern:\n"
        '{"greeting": "Kurze, professionelle Begrüßung (OHNE Uhrzeit, max 60 Zeichen)", '
        f'"narrative": "Präziser 2-Satz-Überblick über Smart Home, ÖPNV, Systemstatus & Wetter in {loc_label} (OHNE Uhrzeit, max 190 Zeichen)", '
        '"proactive_tip": "Konkrete, vorausschauende Beobachtung oder Empfehlung (max 110 Zeichen)", '
        '"voice_prompt_hint": "Ein natürlicher Sprachbefehl für die TV-Fernbedienung (max 65 Zeichen)"}'
    )
    user_ctx = (
        f"Wochentag: {weekday_de} ({day_phase})\n"
        f"Wetter: {weather.get('formatted')}, {weather.get('condition')}, Regen {weather.get('rain_prob_pct')}%, "
        f"Min {weather.get('temp_min_c')}° / Max {weather.get('temp_max_c')}°\n"
        f"Transit: {commute}\n"
        f"Smart Home: Hausverbrauch {power_str}, {lights_desc}: {', '.join(lights_on[:3]) or 'keine'}\n"
        f"Systemstatus: {headline} | {stats.get('paseo_running', 0)} aktive Coding-Agents, {stats.get('containers', 0)} Container\n"
        f"Wallpaper: {sample_wallpaper_title}"
    )

    try:
        raw_llm = await asyncio.wait_for(upstream.llm(SUMMARY_MODEL, sys_prompt, user_ctx, max_tokens=220), timeout=4.0)
        start_idx = raw_llm.find("{")
        end_idx = raw_llm.rfind("}")
        if start_idx != -1 and end_idx != -1:
            parsed = json.loads(raw_llm[start_idx : end_idx + 1])
            if isinstance(parsed, dict) and parsed.get("narrative"):
                res = {
                    "greeting": _clean_time_references(str(parsed.get("greeting") or f"{day_phase}, Owner"))[:70]
                    or f"{day_phase}, Owner",
                    "narrative": _clean_time_references(str(parsed.get("narrative") or ""))[:220],
                    "proactive_tip": str(
                        parsed.get("proactive_tip") or "Alle Systeme und Smart-Home-Sensoren laufen einwandfrei."
                    )[:120],
                    "voice_prompt_hint": str(parsed.get("voice_prompt_hint") or "„Hermes, Statusbericht anzeigen“")[
                        :75
                    ],
                }
                _AI_BRIEFING_CACHE.update(ts=now, data=res)
                return res
    except Exception as exc:
        log.debug("Ambient briefing synthesis fallback: %s", exc)

    fallback = {
        "greeting": f"{day_phase}, Owner",
        "narrative": f"Weather ({loc_label}): {weather.get('condition')} at {weather.get('temp_c')}°C. Power usage {power_str} ({lights_desc}).",
        "proactive_tip": headline,
        "voice_prompt_hint": "🎙️ Press voice key to ask for the forecast",
    }
    _AI_BRIEFING_CACHE.update(ts=now, data=fallback)
    return fallback
