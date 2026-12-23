"""
Lightweight Home Assistant integration/standalone helper module.
Correlates DB train delays and DWD rain probabilities to compute an early-departure buffer.
"""

from __future__ import annotations

import logging
from datetime import datetime, timedelta
from typing import Any

import aiohttp

from .config import HASS_URL

log = logging.getLogger("hermes.commute")

# Fallbacks if HA URL is not set via environment (normally handled in config.py)
HA_BASE = HASS_URL.rstrip("/") if HASS_URL else "http://homeassistant:8123"

# Mocked token since we don't have explicit HASS_TOKEN in config, we can pass it
# or assume it's set as an environment variable in production.
HA_TOKEN = "TEST_TOKEN"  # We will mock this or provide it.


async def fetch_ha_state(entity_id: str, token: str | None = None) -> dict[str, Any] | None:
    """Fetch entity state from Home Assistant REST API."""
    url = f"{HA_BASE}/api/states/{entity_id}"
    headers = {
        "Authorization": f"Bearer {token or HA_TOKEN}",
        "Content-Type": "application/json",
    }
    try:
        async with aiohttp.ClientSession() as session:
            async with session.get(url, headers=headers, timeout=aiohttp.ClientTimeout(total=5.0)) as response:
                if response.status == 200:
                    return await response.json()
                else:
                    log.warning(f"HA API returned {response.status} for {entity_id}")
                    return None
    except Exception as exc:
        log.warning(f"Failed to fetch state for {entity_id}: {exc}")
        return None


async def _fetch_db_rest_api_fallback() -> int:
    """Fallback to query DB REST API/cached delay estimates."""
    try:
        url = "https://v6.db.transport.rest/stops/8000261/departures?lines=S6"
        async with aiohttp.ClientSession() as session:
            async with session.get(url, timeout=aiohttp.ClientTimeout(total=5.0)) as response:
                if response.status == 200:
                    data = await response.json()
                    departures = data.get("departures", [])
                    if departures:
                        delay = departures[0].get("delay", 0)
                        return int(delay / 60) if delay else 0
    except Exception as exc:
        log.warning(f"Failed to fetch DB API fallback: {exc}")
    return 0


async def get_db_delay(token: str | None = None) -> int:
    """
    Monitor DB sensor for S6 Zorneding/Starnberg.
    Returns delay in minutes. Falls back gracefully if state is 'unknown' or unavailable.
    """
    entity_id = "sensor.s6_zorneding_starnberg"
    state_data = await fetch_ha_state(entity_id, token)
    if not state_data:
        return await _fetch_db_rest_api_fallback()
    state = state_data.get("state", "unknown")
    if state in ("unknown", "unavailable"):
        return await _fetch_db_rest_api_fallback()
    attrs = state_data.get("attributes", {})
    delay = attrs.get("delay", 0)
    try:
        return int(delay)
    except ValueError, TypeError:
        return await _fetch_db_rest_api_fallback()


async def get_rain_probability(token: str | None = None) -> int:
    """
    Correlate live DWD rain probability (weather.home/weather.dwd).
    Returns probability (0-100).
    """
    entity_id = "weather.dwd"  # Or weather.home
    state_data = await fetch_ha_state(entity_id, token)
    if not state_data:
        return 0
    attrs = state_data.get("attributes", {})
    # Try forecast first
    forecasts = attrs.get("forecast", [])
    if forecasts and len(forecasts) > 0:
        prob = forecasts[0].get("precipitation_probability", 0)
        if prob is not None:
            try:
                return int(prob)
            except ValueError, TypeError:
                pass
    # Try global attributes if forecast doesn't have it
    prob = attrs.get("precipitation_probability", 0)
    try:
        return int(prob)
    except ValueError, TypeError:
        return 0


async def get_upcoming_calendar_entry(token: str | None = None) -> datetime | None:
    """
    Correlate with upcoming calendar entries for the scheduled departure time.
    """
    entity_id = "calendar.commute"
    state_data = await fetch_ha_state(entity_id, token)
    if state_data and state_data.get("state") not in ("unknown", "unavailable"):
        attrs = state_data.get("attributes", {})
        start_time = attrs.get("start_time")
        if start_time:
            try:
                # Ensure we handle different possible formats
                return datetime.fromisoformat(start_time.replace("Z", "+00:00"))
            except ValueError:
                pass
    return None


async def calculate_commute_buffer(
    scheduled_departure: datetime | None = None, token: str | None = None
) -> datetime | None:
    """
    Calculate dynamic buffer time.
    If train delay >= 5m or rain probability > 60%, trigger notification 15 minutes earlier.
    """
    if scheduled_departure is None:
        scheduled_departure = await get_upcoming_calendar_entry(token)

    if scheduled_departure is None:
        return None

    delay_minutes = await get_db_delay(token)
    rain_prob = await get_rain_probability(token)
    log.info(f"Commute Check: Delay={delay_minutes}m, Rain={rain_prob}%")
    if delay_minutes >= 5 or rain_prob > 60:
        log.info("Triggering 15m early departure buffer due to delay/weather conditions.")
        return scheduled_departure - timedelta(minutes=15)
    return scheduled_departure
