"""Insight card, KPI strip, and text cleanup helpers for Android TV screensaver."""

from __future__ import annotations

import re
from typing import Any

TIME_STRIP_RE = re.compile(r"\b(es ist\s+)?\d{1,2}:\d{2}(\s*uhr)?\b", re.IGNORECASE)

HA_CONDITION_MAP: dict[str, tuple[str, str]] = {
    "sunny": ("☀️", "Sonnig"),
    "clear-night": ("🌙", "Sternenklar"),
    "partlycloudy": ("⛅", "Teilweise bewölkt"),
    "partly-cloudy-day": ("⛅", "Teilweise bewölkt"),
    "partly-cloudy-night": ("☁️", "leicht bewölkt"),
    "cloudy": ("☁️", "Bewölkt"),
    "fog": ("🌫️", "Nebel"),
    "rainy": ("🌧️", "Regen"),
    "pouring": ("🌧️", "Starkregen"),
    "snowy": ("🌨️", "Schneefall"),
    "snowy-rainy": ("🌨️", "Schneeregen"),
    "Snow": ("🌨️", "Schneefall"),
    "lightning": ("⛈️", "Gewitter"),
    "lightning-rainy": ("⛈️", "Gewitter mit Regen"),
    "thunderstorm": ("⛈️", "Gewitter"),
    "windy": ("💨", "Windig"),
    "hail": ("🌨️", "Hagel"),
    "dry": ("🌤️", "Trocken & Heiter"),
}


def _clean_time_references(text: str) -> str:
    cleaned = TIME_STRIP_RE.sub("", text).strip(" ,.•-")
    return re.sub(r"\s{2,}", " ", cleaned)


def _clean_markdown_headline(md_text: str) -> tuple[str, list[str]]:
    if not md_text:
        return "Hermes Agent & Fleet aktiv", []
    lines = [ln.strip() for ln in md_text.splitlines() if ln.strip() and not ln.strip().startswith("```")]
    headline, bullets = "Hermes Agent & Fleet aktiv", []
    for ln in lines:
        cleaned = ln.lstrip("#*-•> ").replace("**", "").replace("`", "").strip()
        if not cleaned or cleaned.startswith("⚠️ Summary not available"):
            continue
        if headline == "Hermes Agent & Fleet aktiv":
            headline = cleaned[:130]
        else:
            bullets.append(cleaned[:130])
    return headline, bullets[:5]


def build_screensaver_insights_and_kpis(
    *,
    ai_briefing: dict[str, str],
    weather: dict[str, Any],
    news_items: list[Any],
    open_loops: list[Any],
    media_recs: list[Any],
    s6_data: dict[str, Any],
    headline: str,
    summary_bullets: list[str],
    stats: dict[str, Any],
    power_str: str,
    lights_on: list[str],
    appliances: list[str],
    media_playing: list[str],
    pc_on: bool,
    ha_alerts: list[dict[str, Any]] | None = None,
) -> tuple[list[dict[str, str]], list[str], dict[str, int]]:
    """Build rotating ambient insight cards, KPI pills, and container/device counts."""
    containers_total = int(stats.get("containers") or 26)
    containers_down = int(stats.get("containers_down") or 0)
    containers_up = max(0, containers_total - containers_down)
    paseo_running = int(stats.get("paseo_running") or 0)
    cron_jobs = int(stats.get("cron_jobs") or 0)
    devices_online = int(stats.get("devices_online") or 1)
    devices_total = int(stats.get("devices_count") or 1)
    cal_next = weather.get("next_calendar_event") or ""

    lights_count = len(lights_on)
    lights_label = f"{lights_count} Licht aktiv" if lights_count == 1 else f"{lights_count} Lichter aktiv"

    insights: list[dict[str, str]] = [
        {
            "category": "STATUS & ÜBERSICHT",
            "icon": "✦",
            "title": ai_briefing["greeting"],
            "subtitle": ai_briefing["narrative"],
            "accent": "#38BDF8",
        },
    ]

    proactive_tip = str(ai_briefing.get("proactive_tip") or "").strip()
    if proactive_tip and proactive_tip != headline:
        insights.append(
            {
                "category": "HERMES TIPP",
                "icon": "💡",
                "title": proactive_tip[:95],
                "subtitle": ai_briefing.get("voice_prompt_hint") or "🎙️ Mikrofon-Taste für Sprachsteuerung",
                "accent": "#06B6D4",
            }
        )

    for n_item in news_items[:4]:
        if isinstance(n_item, dict):
            card = dict(n_item)
            if card.get("accent") and not card.get("accent_hex"):
                card["accent_hex"] = card["accent"]
            insights.append(card)

    if weather.get("dwd_warning") or weather.get("dwd_warning_headline"):
        warn_headline = str(weather.get("dwd_warning_headline") or weather.get("dwd_warning") or "").strip()
        warn_tf = str(weather.get("dwd_warning_timeframe") or "").strip()
        warn_lvl = int(weather.get("dwd_warning_level") or 0)
        warn_meta = " · ".join(p for p in (f"Stufe {warn_lvl}" if warn_lvl > 0 else "", warn_tf) if p)
        warn_title = f"{warn_headline} ({warn_meta})" if warn_meta else warn_headline
        warn_region = str(weather.get("dwd_warning_region") or weather.get("location") or "").strip()
        warn_desc = str(weather.get("dwd_warning_detail") or "").strip()
        warn_instr = str(weather.get("dwd_warning_instruction") or "").strip()
        sub_parts = [p for p in (warn_region, warn_desc, f"Hinweis: {warn_instr}" if warn_instr else "") if p]
        warn_sub = " · ".join(sub_parts)[:260] or "Details über die Wetterwarnungs-Ansicht verfügbar"
        insights.insert(
            1,
            {
                "category": "WETTERWARNUNG",
                "icon": "⚠️",
                "title": warn_title[:110],
                "subtitle": warn_sub,
                "accent": "#EF4444",
                "accent_hex": "#EF4444",
                "qr_url": "https://www.wettergefahren.de/",
            },
        )

    if cal_next or open_loops:
        top_loop_title = str(open_loops[0].get("title") or open_loops[0].get("topic") or "") if open_loops else ""
        cal_detail = str(weather.get("next_calendar_detail") or "").strip()
        cal_sub_parts = [p for p in (cal_detail, f"Aufgabe: {top_loop_title[:80]}" if (cal_next and top_loop_title) else "") if p]
        cal_subtitle = " · ".join(cal_sub_parts)[:240] or f"{len(open_loops)} aktive Aufgaben im Speicher"
        insights.append(
            {
                "category": "TERMINE & AUFGABEN",
                "icon": "📅",
                "title": f"{cal_next}" if cal_next else f"Offener Fokus: {top_loop_title[:95]}",
                "subtitle": cal_subtitle,
                "accent": "#F59E0B",
                "accent_hex": "#F59E0B",
            }
        )

    if media_recs:
        rec = media_recs[0]
        rec_title = f"{rec.get('title', 'Empfehlung')}" + (f" ({rec['year']})" if rec.get("year") else "")
        rec_sub = str(rec.get("overview") or rec.get("genres") or "Neu auf Jellyfin / Seerr").strip()[:160]
        insights.append(
            {
                "category": f"EMPFEHLUNG • {rec.get('badge', 'JELLYFIN')}",
                "icon": "🎬",
                "title": rec_title[:95],
                "subtitle": rec_sub,
                "accent": "#EC4899",
                "accent_hex": "#EC4899",
                "qr_url": "https://hub.example.com",
            }
        )

    if appliances:
        insights.insert(
            min(2, len(insights)),
            {
                "category": "KÜCHE & GERÄTE LIVE",
                "icon": "🍳",
                "title": " • ".join(appliances[:2]),
                "subtitle": " • ".join(appliances[2:4]) if len(appliances) > 2 else f"Shelly 3EM: {power_str}",
                "accent": "#F59E0B",
                "accent_hex": "#F59E0B",
            },
        )

    for alert in (ha_alerts or [])[:3]:
        if isinstance(alert, dict) and alert.get("title"):
            is_crit = alert.get("severity") == "critical"
            color = "#EF4444" if is_crit else "#F59E0B"
            insights.insert(
                min(2, len(insights)),
                {
                    "category": "HA ALERT" if is_crit else "HA HINWEIS",
                    "icon": "🚨" if is_crit else "⚠️",
                    "title": str(alert["title"])[:100],
                    "subtitle": str(alert.get("detail") or "Problem erkannt (keine Details von HA)")[:220],
                    "triage_tier": "critical" if is_crit else "warning",
                    "accent": color,
                    "accent_hex": color,
                },
            )

    if lights_on or appliances or pc_on:
        sh_parts = [f"Shelly 3EM: {power_str}"]
        if lights_on:
            sh_parts.append(lights_label)
        if pc_on:
            sh_parts.append("🖥️ Gaming-PC AN")
        sh_sub = (
            f"Aktive Lampen: {', '.join(lights_on)}" if lights_on else ("Haushaltsgeräte: " + " • ".join(appliances))
        )
        insights.append(
            {
                "category": "SMART HOME AKTIV",
                "icon": "🏠",
                "title": " • ".join(sh_parts),
                "subtitle": sh_sub,
                "accent": "#10B981",
                "accent_hex": "#10B981",
            }
        )

    if containers_down > 0:
        insights.append(
            {
                "category": "FLEET CRITICAL",
                "icon": "🚨",
                "title": f"{containers_down} Container offline • {headline[:70]}",
                "subtitle": summary_bullets[0] if summary_bullets else f"{containers_up}/{containers_total} Container online",
                "triage_tier": "critical",
                "accent": "#EF4444",
                "accent_hex": "#EF4444",
                "qr_url": "https://hub.example.com",
            }
        )

    next_m = s6_data.get("next_m")
    s6_short_kpi = (
        f"🚆 S6 {next_m['time']} ({'+' + str(next_m['delay']) + 'm' if next_m['delay'] > 0 else 'Pünktlich'})"
        if next_m
        else ""
    )
    kpis: list[str] = [p for p in (f"⚡ {power_str}", f"💡 {lights_label}", s6_short_kpi) if p]
    if media_playing:
        kpis.insert(0, f"🎵 {media_playing[0]}")
    kpis = kpis[:3]
    fleet_pill = (
        f"🤖 {paseo_running} active"
        if paseo_running > 0
        else (f"🚨 {containers_down} down" if containers_down > 0 else "")
    )

    counts = {
        "lights_count": lights_count,
        "containers_up": containers_up,
        "containers_total": containers_total,
        "paseo_running": paseo_running,
        "cron_jobs": cron_jobs,
        "devices_online": devices_online,
        "devices_total": devices_total,
        "fleet_pill": fleet_pill,
    }
    return insights, kpis, counts
