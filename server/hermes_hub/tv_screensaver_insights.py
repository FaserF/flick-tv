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

    if weather.get("dwd_warning"):
        insights.insert(
            1,
            {
                "category": "DWD WETTERWARNUNG",
                "icon": "⚠️",
                "title": str(weather["dwd_warning"])[:95],
                "subtitle": "Aktuelle Warnlage Zorneding / Ebersberg • QR scannen für Details",
                "accent": "#EF4444",
                "accent_hex": "#EF4444",
                "qr_url": "https://www.wettergefahren.de/",
            },
        )

    if cal_next or open_loops:
        top_loop_title = str(open_loops[0].get("title") or open_loops[0].get("topic") or "") if open_loops else ""
        insights.append(
            {
                "category": "TERMINE & AUFGABEN",
                "icon": "📅",
                "title": f"Nächster Termin: {cal_next}" if cal_next else f"Offener Fokus: {top_loop_title[:95]}",
                "subtitle": f"Offene Aufgaben: {top_loop_title[:90]}"
                if (cal_next and top_loop_title)
                else f"{len(open_loops)} aktive Aufgaben im Speicher",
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

    if summary_bullets or paseo_running > 0 or containers_down > 0:
        insights.append(
            {
                "category": "FLEET WARNUNG" if containers_down > 0 else "HERMES & FLEET",
                "icon": "🚨" if containers_down > 0 else "🤖",
                "title": f"{containers_down} Container offline • {headline[:70]}" if containers_down > 0 else headline,
                "subtitle": summary_bullets[0]
                if summary_bullets
                else f"{paseo_running} Coding-Agents aktiv • {containers_up}/{containers_total} Container",
                "accent": "#EF4444" if containers_down > 0 else "#A855F7",
                "accent_hex": "#EF4444" if containers_down > 0 else "#A855F7",
                "qr_url": "http://127.0.0.1:8090"
                if containers_down > 0
                else "https://hub.example.com",
            }
        )

    next_m = s6_data.get("next_m")
    s6_short_kpi = (
        f"🚆 S6 {next_m['time']} ({'+' + str(next_m['delay']) + 'm' if next_m['delay'] > 0 else 'Pünktlich'})"
        if next_m
        else "🚆 S6 nach Fahrplan"
    )
    kpis: list[str] = [
        f"⚡ {power_str}",
        f"💡 {lights_label}",
        s6_short_kpi,
        f"🐳 {containers_up}/{containers_total} Docker",
        f"🤖 {paseo_running} Tasks" if paseo_running > 0 else "🤖 Systeme bereit",
        f"📡 {devices_online}/{devices_total} Nodes",
    ]
    if media_playing:
        kpis.insert(0, f"🎵 {media_playing[0]}")
    if appliances:
        kpis.extend(appliances[:2])

    counts = {
        "lights_count": lights_count,
        "containers_up": containers_up,
        "containers_total": containers_total,
        "paseo_running": paseo_running,
        "cron_jobs": cron_jobs,
        "devices_online": devices_online,
        "devices_total": devices_total,
    }
    return insights, kpis, counts
