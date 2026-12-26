"""Strict appliance activity filtering & rich Home Assistant problem/security alert enrichment."""

from __future__ import annotations

import logging
import os
import re
import time
from datetime import UTC, datetime
from typing import Any

import aiohttp

log = logging.getLogger("hub.ha_alert_enricher")

EXCLUDED_APPLIANCE_DOMAINS = (
    "input_select.",
    "input_text.",
    "automation.",
    "script.",
    "button.",
    "device_tracker.",
)
APPLIANCE_HELPER_KEYWORDS = (
    "program",
    "programm",
    "last_done",
    "letzter",
    "remind",
    "assistent",
    "auto_keep_warm",
    "cancel",
)
ACTIVE_APPLIANCE_STATES = frozenset(
    {
        "running",
        "cooking",
        "washing",
        "spinning",
        "rinsing",
        "drying",
        "preheating",
        "air_frying",
        "heating",
        "keep_warm",
        "läuft",
        "aktiv",
        "kocht",
        "wäscht",
        "trocknet",
        "heizen",
        "vorheizen",
        "warmhalten",
    }
)
DONE_APPLIANCE_STATES = frozenset({"done", "finished", "complete", "completed", "fertig", "beendet"})
DONE_RECENCY_SECONDS = 45 * 60

SECURITY_DEVICE_CLASSES = frozenset(
    {"problem", "smoke", "gas", "moisture", "tamper", "carbon_monoxide", "safety"}
)
TRIVIAL_DETAILS = frozenset({"on", "off", "problem", "unavailable", "unknown", "none", "null"})
DETAIL_ATTR_KEYS = (
    "message",
    "reason",
    "summary",
    "detail",
    "description",
    "warning",
    "warnings",
    "error",
    "last_error",
    "status_text",
)
HEX_HASH_RE = re.compile(r"\b[0-9a-fA-F]{12,}\b")
NOISY_LIGHT_KEYWORDS = (
    "_led_",
    "led blue",
    "blue:network",
    "blue:system",
    "ax3600",
    "status_led",
    "indicator",
)

_ALERTS_CACHE: dict[str, Any] = {"ts": 0.0, "data": []}
_ALERTS_CACHE_TTL = 30.0


def _parse_iso_ts(raw: str) -> float | None:
    text = str(raw or "").strip()
    if not text:
        return None
    try:
        dt = datetime.fromisoformat(text)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=UTC)
        return dt.timestamp()
    except ValueError:
        return None


def is_noisy_light_entity(entity_id: str, name: str = "") -> bool:
    """Return True for router/hardware status LEDs that should never show as active lights."""
    combined = f"{entity_id} {name}".lower()
    return any(kw in combined for kw in NOISY_LIGHT_KEYWORDS)


def is_appliance_truly_active(
    entity_id: str,
    state: str,
    last_changed_iso: str = "",
    now_ts: float | None = None,
) -> tuple[bool, bool]:
    """Return `(should_show, is_urgent)` for an appliance entity.

    Rejects helper selectors (`input_select.*_program`), automations, reminders,
    idle/standby states, and stale `"done"` / `"fertig"` states older than 45 minutes.
    """
    eid = str(entity_id or "").strip().lower()
    st = str(state or "").strip()
    st_low = st.lower()
    if not st or st_low in ("unavailable", "unknown", "off", "idle", "stop", "standby", "ready"):
        return False, False
    if eid.startswith(EXCLUDED_APPLIANCE_DOMAINS):
        return False, False
    if any(kw in eid for kw in APPLIANCE_HELPER_KEYWORDS):
        return False, False

    if st_low in DONE_APPLIANCE_STATES:
        ts = _parse_iso_ts(last_changed_iso)
        if ts is None:
            return False, False
        ref = time.time() if now_ts is None else now_ts
        if (ref - ts) <= DONE_RECENCY_SECONDS:
            return True, True
        return False, False

    # Numeric timer / remaining minutes
    try:
        mins = float(st_low.replace(",", "."))
        if mins > 0:
            return True, mins <= 2.0
        return False, False
    except ValueError:
        pass

    if st_low in ACTIVE_APPLIANCE_STATES:
        return True, False
    return False, False


def sanitize_alert_detail(raw: Any) -> str:
    text = str(raw or "").strip()
    if not text:
        return ""
    if text.lower() in TRIVIAL_DETAILS or "{" in text or "}" in text:
        return ""
    scrubbed = HEX_HASH_RE.sub("", text)
    scrubbed = re.sub(r"\s{2,}", " ", scrubbed).strip(" ,·:-")
    return scrubbed[:160]


def _entity_prefix(entity_id: str) -> str:
    obj = entity_id.split(".", 1)[-1].lower()
    parts = [p for p in obj.split("_") if p]
    return f"{parts[0]}_{parts[1]}" if len(parts) >= 2 else obj


def _extract_attr_detail(attrs: dict[str, Any]) -> str:
    advisories = attrs.get("advisories")
    if isinstance(advisories, list) and advisories:
        names: list[str] = []
        for adv in advisories:
            if isinstance(adv, dict):
                raw = adv.get("integration_name") or adv.get("title") or adv.get("summary") or adv.get("domain")
                clean = sanitize_alert_detail(raw)
                if clean and clean not in names:
                    names.append(clean)
        crit = attrs.get("critical_or_high_count")
        count = int(crit) if isinstance(crit, (int, float)) else len(advisories)
        joined = ", ".join(names[:2])
        if count > 0 and joined:
            return f"{count} kritisch: {joined}"
        if joined:
            return joined
        if count > 0:
            return f"{count} Hinweise"

    findings = attrs.get("findings")
    if isinstance(findings, list) and findings:
        names = []
        for fnd in findings:
            if isinstance(fnd, dict):
                raw = fnd.get("integration_name") or fnd.get("title") or fnd.get("domain")
                clean = sanitize_alert_detail(raw)
                if clean and clean not in names:
                    names.append(clean)
        joined = ", ".join(names[:2])
        return f"{len(findings)} Befunde: {joined}" if joined else f"{len(findings)} Befunde"

    for key in DETAIL_ATTR_KEYS:
        val = attrs.get(key)
        if isinstance(val, list):
            parts = [sanitize_alert_detail(x) for x in val]
            joined = " · ".join(p for p in parts if p)[:160]
            if joined:
                return joined
        elif isinstance(val, str):
            clean = sanitize_alert_detail(val)
            if clean:
                return clean

    count = attrs.get("count")
    if isinstance(count, (int, float)) and count > 0:
        age = attrs.get("age_minutes")
        if isinstance(age, (int, float)) and age > 0:
            return f"{int(count)} offen ({int(age)}m)"
        return f"{int(count)} offen"
    return ""


def _correlate_sibling_detail(entity_id: str, sensors_by_prefix: dict[str, list[dict[str, Any]]]) -> str:
    parts: list[str] = []
    for sib in sensors_by_prefix.get(_entity_prefix(entity_id), []):
        sid = str(sib.get("entity_id") or "").lower()
        val = sanitize_alert_detail(sib.get("state"))
        if not val:
            continue
        unit = str((sib.get("attributes") or {}).get("unit_of_measurement") or "").strip()
        if "freier_speicherplatz" in sid or "free_space" in sid or "disk_free" in sid:
            parts.append(f"Freier Speicher: {val}{f' {unit}' if unit else ''}")
        elif sid.endswith("_status"):
            parts.append(f"Status: {val}")
        elif "last_failure_diagnosis" in sid and val.lower() != "none":
            parts.append(val)
        if len(parts) >= 2:
            break
    return " · ".join(parts)


def extract_ha_problem_alerts(states: list[dict[str, Any]], max_items: int = 3) -> list[dict[str, Any]]:
    """Extract active HA problem/security alerts with human-readable details & sibling context."""
    sensors_by_prefix: dict[str, list[dict[str, Any]]] = {}
    for st in states:
        eid = str(st.get("entity_id") or "")
        if not eid.startswith("sensor."):
            continue
        s_val = str(st.get("state") or "").lower()
        if s_val in ("unavailable", "unknown", ""):
            continue
        sensors_by_prefix.setdefault(_entity_prefix(eid), []).append(st)

    alerts: list[dict[str, Any]] = []
    for st in states:
        eid = str(st.get("entity_id") or "")
        if not eid.startswith("binary_sensor."):
            continue
        if str(st.get("state") or "").lower() != "on":
            continue
        attrs = st.get("attributes") if isinstance(st.get("attributes"), dict) else {}
        dc = str(attrs.get("device_class") or "").lower()
        if dc not in SECURITY_DEVICE_CLASSES:
            continue
        title = str(attrs.get("friendly_name") or eid.split(".", 1)[-1]).strip()
        detail = _extract_attr_detail(attrs) or _correlate_sibling_detail(eid, sensors_by_prefix)
        if not detail:
            detail = "Problem erkannt (keine Details von HA)" if dc == "problem" else "Sicherheitsalarm"
        alerts.append(
            {
                "entity_id": eid,
                "title": title,
                "detail": detail,
                "device_class": dc,
                "severity": "warning" if dc == "problem" else "critical",
            }
        )
    alerts.sort(key=lambda a: 0 if a["severity"] == "critical" else 1)
    return alerts[:max_items]


async def query_live_ha_problem_alerts() -> list[dict[str, Any]]:
    """Fetch live HA `/api/states` and extract enriched problem/security alerts with 30s cache."""
    now = time.time()
    if _ALERTS_CACHE["data"] and (now - _ALERTS_CACHE["ts"] < _ALERTS_CACHE_TTL):
        return list(_ALERTS_CACHE["data"])

    ha_url = (os.getenv("HASS_URL") or os.getenv("HA_URL") or "").strip().rstrip("/")
    ha_tok = (os.getenv("HASS_TOKEN") or os.getenv("HA_TOKEN") or "").strip()
    if not ha_url or not ha_tok:
        return []
    try:
        async with (
            aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=4.0)) as session,
            session.get(
                f"{ha_url}/api/states",
                headers={"Authorization": f"Bearer {ha_tok}"},
            ) as resp,
        ):
            if resp.status != 200:
                return []
            raw_states = await resp.json(content_type=None)
        if not isinstance(raw_states, list):
            return []
        parsed = extract_ha_problem_alerts(raw_states)
        _ALERTS_CACHE["ts"] = now
        _ALERTS_CACHE["data"] = parsed
        return list(parsed)
    except (aiohttp.ClientError, OSError, TimeoutError, ValueError) as exc:
        log.debug("HA problem alerts enrichment skipped: %s", exc)
        return []
