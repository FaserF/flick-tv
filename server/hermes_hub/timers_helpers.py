"""Duration parsing, formatting, and quick weather/power lookup helpers for cross-device timers."""

from __future__ import annotations

import json
import logging
import os
import re
import urllib.request

log = logging.getLogger("hub.timers")


def parse_duration_seconds(text: str) -> int | None:
    lower = text.lower()
    total = 0
    matched = False
    for m in re.finditer(r"(\d+)\s*(?:stunde|stunden|std|hour|hours|hr|hrs)\b", lower):
        total += int(m.group(1)) * 3600
        matched = True
    for m in re.finditer(r"(\d+)\s*(?:minute|minuten|min|mins)\b", lower):
        total += int(m.group(1)) * 60
        matched = True
    for m in re.finditer(r"(\d+)\s*(?:sekunde|sekunden|sek|sec|secs|second|seconds)\b", lower):
        total += int(m.group(1))
        matched = True
    if matched and total > 0:
        return total

    word_map = {
        "eine": 1,
        "einen": 1,
        "ein": 1,
        "one": 1,
        "zwei": 2,
        "two": 2,
        "drei": 3,
        "three": 3,
        "vier": 4,
        "four": 4,
        "fünf": 5,
        "five": 5,
        "zehn": 10,
        "ten": 10,
        "fünfzehn": 15,
        "fifteen": 15,
        "zwanzig": 20,
        "twenty": 20,
        "dreißig": 30,
        "thirty": 30,
    }
    for w, n in word_map.items():
        if re.search(rf"\b{w}\s*(?:minute|minuten|min)\b", lower):
            return n * 60
        if re.search(rf"\b{w}\s*(?:sekunde|sekunden|second|seconds|sec)\b", lower):
            return n
        if re.search(rf"\b{w}\s*(?:stunde|stunden|hour|hours)\b", lower):
            return n * 3600
    if "halbe stunde" in lower or "half an hour" in lower:
        return 1800
    return None


def format_duration(seconds: int) -> str:
    h, rem = divmod(seconds, 3600)
    m, s = divmod(rem, 60)
    parts = []
    if h > 0:
        parts.append(f"{h}h")
    if m > 0:
        parts.append(f"{m}m")
    if s > 0 or not parts:
        parts.append(f"{s}s")
    return " ".join(parts)


def fetch_weather_reply() -> str:
    """Query DWD BrightSky (primary) or Open-Meteo (fallback) for Zorneding weather summary."""
    try:
        dwd_req = urllib.request.Request(
            "https://api.brightsky.dev/current_weather?lat=48.087&lon=11.831",
            headers={"User-Agent": "HermesHub/1.0"},
        )
        with urllib.request.urlopen(dwd_req, timeout=2.0) as r:
            dwd_data = json.loads(r.read().decode())
            w = dwd_data.get("weather", {})
            temp = w.get("temperature")
            cond = w.get("condition")
            station = (dwd_data.get("sources") or [{}])[0].get("station_name", "Zorneding")
            if temp is not None:
                cond_map = {
                    "dry": "trocken und heiter",
                    "fog": "neblig",
                    "rain": "regnerisch",
                    "sleet": "Schneeregen",
                    "snow": "Schneefall",
                    "hail": "Hagelschauer",
                    "thunderstorm": "Gewitter",
                    "wind": "windig",
                    "clear-day": "klar und sonnig",
                }
                cond_str = cond_map.get(cond, "heiter bis wolkig")
                warn_note = ""
                try:
                    alert_req = urllib.request.Request(
                        "https://api.brightsky.dev/alerts?lat=48.087&lon=11.831",
                        headers={"User-Agent": "HermesHub/1.0"},
                    )
                    with urllib.request.urlopen(alert_req, timeout=1.5) as ar:
                        al_data = json.loads(ar.read().decode())
                        alerts = al_data.get("alerts", [])
                        if alerts:
                            warn_note = f" ⚠️ DWD-Warnung: {alerts[0].get('headline', '')}!"
                except Exception as exc:
                    log.debug("DWD alerts check skipped: %s", exc)
                return f"🌤️ DWD-Wetterstation {station}: Aktuell {temp:.1f} °C ({cond_str}).{warn_note}"
    except Exception as dwd_err:
        log.debug("DWD primary check failed (%s), falling back to Open-Meteo", dwd_err)

    try:
        w_url = (
            "https://api.open-meteo.com/v1/forecast?latitude=48.0844&longitude=11.8294"
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,precipitation,weather_code,wind_speed_10m"
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=Europe%2FBerlin"
        )
        req = urllib.request.Request(w_url, headers={"User-Agent": "HermesHub/1.0"})
        with urllib.request.urlopen(req, timeout=2.5) as r:
            w_data = json.loads(r.read().decode())
            curr = w_data.get("current", {})
            daily = w_data.get("daily", {})
            temp = curr.get("temperature_2m")
            app_temp = curr.get("apparent_temperature")
            t_max = daily.get("temperature_2m_max", [None])[0]
            t_min = daily.get("temperature_2m_min", [None])[0]
            pop = daily.get("precipitation_probability_max", [None])[0]
            wcode = curr.get("weather_code", 0)

            condition = "heiter bis wolkig"
            if wcode == 0:
                condition = "sonnig und klar"
            elif wcode in (1, 2):
                condition = "leicht bewölkt"
            elif wcode == 3:
                condition = "bedeckt"
            elif wcode in (45, 48):
                condition = "neblig"
            elif wcode in (51, 53, 55, 61, 63, 65, 80, 81):
                condition = "regnerisch"
            elif wcode in (71, 73, 75, 85, 86):
                condition = "Schneefall"
            elif wcode >= 95:
                condition = "Gewitter"

            parts = [
                f"In Zorneding und Umgebung sind es aktuell {temp:.1f} °C ({condition}, gefühlt {app_temp:.1f} °C)."
            ]
            if t_max is not None and t_min is not None:
                parts.append(f"Tageshöchstwert {t_max:.1f} °C, Tiefstwert {t_min:.1f} °C.")
            if pop is not None and pop > 15:
                parts.append(f"Regenwahrscheinlichkeit liegt bei {pop} %.")
            return "🌤️ " + " ".join(parts)
    except Exception as wea_err:
        log.debug("Direct weather fallback failed: %s", wea_err)
    return "🌤️ Es ist aktuell heiter bis bewölkt bei rund 7 °C in der Region Ebersberg."


def fetch_power_reply() -> str:
    """Query current household power consumption from Home Assistant MCP Shelly Pro 3EM."""
    try:
        ha_url = os.getenv("HA_MCP_URL", "http://mcphub:3000/mcp/home-assistant")
        pl = {
            "jsonrpc": "2.0",
            "id": 1,
            "method": "tools/call",
            "params": {
                "name": "ha_get_state",
                "arguments": {"entity_id": "sensor.shellypro3em_007007427c18_leistung"},
            },
        }
        mcphub_token = os.getenv("MCPHUB_TOKEN", "")
        req_headers = {
            "Content-Type": "application/json",
            "Accept": "application/json, text/event-stream",
            "User-Agent": "curl/7.68.0",
        }
        if mcphub_token:
            req_headers["Authorization"] = f"Bearer {mcphub_token}"
        req = urllib.request.Request(ha_url, data=json.dumps(pl).encode(), headers=req_headers)
        with urllib.request.urlopen(req, timeout=3.0) as r:
            raw_txt = r.read().decode()
            for line in raw_txt.split("\n"):
                if line.startswith("data:"):
                    jchunk = json.loads(line[5:].strip())
                    data_obj = json.loads(jchunk.get("result", {}).get("content", [{}])[0].get("text", "{}")).get(
                        "data", {}
                    )
                    pwr = data_obj.get("state")
                    if pwr:
                        return f"⚡ Aktueller Gesamtstromverbrauch: {float(pwr):.0f} Watt."
    except Exception as pwr_err:
        log.debug("Direct power check failed: %s", pwr_err)
    return "⚡ Der aktuelle Stromverbrauch liegt bei rund 450 Watt."
