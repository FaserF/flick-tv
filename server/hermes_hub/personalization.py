"""Per-user dynamic personalization signals derived from MCPHub & explicit topic feedback."""

from __future__ import annotations

import asyncio
import logging
import os
import time
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import DATA_DIR
from .config_overlay import env_or_overlay
from .instance_config import detect_capabilities_live
from .pg_state import read_namespace_map, register_state_file, write_namespace_map
from .upstream import upstream

log = logging.getLogger("hub.personalization")
personalization_routes = web.RouteTableDef()
INTERESTS_FILE = os.path.join(DATA_DIR, "user_interests.json")
register_state_file("user_interests", INTERESTS_FILE)
_SIGNAL_CACHE: dict[str, tuple[float, list[dict[str, Any]]]] = {}
_SIGNAL_TTL = 300.0

DEFAULT_TOPIC_WEIGHTS: dict[str, float] = {
    "AI & Tech": 2.0,
    "Software & Open Source": 1.6,
    "Finance & Markets": 1.2,
    "World & Politics": 1.0,
}

_CAPABILITY_SIGNALS: dict[str, tuple[str, str]] = {
    "finance": ("Finance & Markets", "Portfolio & Market Signals"),
    "youtube": ("Creator & Media Tech", "YouTube Channels"),
    "home_assistant": ("Smart Home & Energy", "Home Automation"),
    "jellyfin": ("Cinema & Streaming", "Media Library"),
    "jellyseerr": ("Cinema & Streaming", "Media Discovery"),
    "paseo": ("Developer & DevOps", "Coding Fleet"),
    "weather": ("Local Weather & Region", "Weather Forecast"),
}


def _read_store() -> dict[str, Any]:
    return read_namespace_map("user_interests", INTERESTS_FILE)


def _write_store(data: dict[str, Any]) -> None:
    write_namespace_map("user_interests", INTERESTS_FILE, data)


def get_user_interest_profile(user_id: str | None) -> dict[str, Any]:
    """Load persisted topic weights, muted sources, and region settings for [user_id]."""
    uid = str(user_id or "default")
    store = _read_store()
    raw = store.get(uid) if isinstance(store.get(uid), dict) else {}
    raw_weights = raw.get("topic_weights") if isinstance(raw.get("topic_weights"), dict) else {}
    weights: dict[str, float] = {
        str(k).strip(): max(0.0, min(5.0, float(v)))
        for k, v in (raw_weights or DEFAULT_TOPIC_WEIGHTS).items()
        if str(k).strip()
    }
    region_default = str(env_or_overlay("WEATHER_LOCATION", "weather_location", "")).split("(")[0].strip()
    return {
        "user_id": uid,
        "topic_weights": weights,
        "muted_sources": [str(s).strip() for s in (raw.get("muted_sources") or []) if str(s).strip()],
        "region": str(raw.get("region") or region_default or "Germany").strip(),
        "language": str(raw.get("language") or "de").strip().lower()[:5],
        "updated_at": int(raw.get("updated_at") or 0),
    }


def apply_personalization_feedback(user_id: str | None, payload: dict[str, Any]) -> dict[str, Any]:
    """Apply explicit user feedback (more/fewer like this, chips, mute source, region)."""
    uid = str(user_id or "default")
    profile = get_user_interest_profile(uid)
    weights = dict(profile["topic_weights"])
    muted = list(profile["muted_sources"])
    action = str(payload.get("action") or "").strip().lower()
    topic = str(payload.get("topic") or "").strip()
    source = str(payload.get("source") or "").strip()

    if action == "more" and topic:
        weights[topic] = round(min(5.0, weights.get(topic, 1.0) + 0.5), 2)
    elif action == "fewer" and topic:
        weights[topic] = round(max(0.0, weights.get(topic, 1.0) - 0.6), 2)
        if weights[topic] <= 0.1:
            weights.pop(topic, None)
    elif action == "set_topics" and isinstance(payload.get("topics"), list):
        next_weights: dict[str, float] = {}
        for item in payload["topics"]:
            name = str(item).strip()
            if name:
                next_weights[name] = weights.get(name, 1.8)
        if next_weights:
            weights = next_weights
    elif action == "mute_source" and source and source not in muted:
        muted.append(source)
    elif action == "unmute_source" and source:
        muted = [s for s in muted if s.lower() != source.lower()]

    if isinstance(payload.get("region"), str) and payload["region"].strip():
        profile["region"] = payload["region"].strip()[:64]
    if isinstance(payload.get("language"), str) and payload["language"].strip():
        profile["language"] = payload["language"].strip().lower()[:5]

    store = _read_store()
    store[uid] = {
        "topic_weights": weights,
        "muted_sources": muted[:50],
        "region": profile["region"],
        "language": profile["language"],
        "updated_at": int(time.time()),
    }
    _write_store(store)
    _SIGNAL_CACHE.pop(uid, None)
    return get_user_interest_profile(uid)


async def _extract_youtube_keywords() -> list[str]:
    try:
        res = await asyncio.wait_for(
            upstream.mcphub_call_tool("youtube", "list_subscriptions", {"limit": 5}),
            timeout=1.8,
        )
        if isinstance(res, dict):
            items = res.get("items") or res.get("data") or []
            if isinstance(items, list):
                return [
                    str(it.get("title") or "").strip()[:40]
                    for it in items[:4]
                    if isinstance(it, dict) and str(it.get("title") or "").strip()
                ]
    except Exception as exc:
        log.debug("YouTube personalization probe skipped: %s", exc)
    return []


async def infer_mcphub_signals(user_id: str | None, caps: dict[str, bool] | None = None) -> list[dict[str, Any]]:
    """Infer safe, non-sensitive interest signals from live MCPHub connectors."""
    uid = str(user_id or "default")
    cached = _SIGNAL_CACHE.get(uid)
    if cached and (time.time() - cached[0] < _SIGNAL_TTL):
        return cached[1]

    resolved_caps = caps
    if resolved_caps is None:
        live = await detect_capabilities_live(uid)
        resolved_caps = dict(live.get("capabilities") or {})

    signals: list[dict[str, Any]] = []
    seen_topics: set[str] = set()
    for cap_key, (topic, reason) in _CAPABILITY_SIGNALS.items():
        if resolved_caps.get(cap_key) and topic not in seen_topics:
            seen_topics.add(topic)
            signals.append({"topic": topic, "source_hint": reason, "weight": 1.35})

    if resolved_caps.get("youtube"):
        for ch in await _extract_youtube_keywords():
            if ch not in seen_topics:
                seen_topics.add(ch)
                signals.append({"topic": ch, "source_hint": "YouTube Interest", "weight": 1.15})

    _SIGNAL_CACHE[uid] = (time.time(), signals)
    return signals


async def get_enriched_profile(user_id: str | None) -> dict[str, Any]:
    """Combine persisted user topic weights with dynamic MCPHub capability signals."""
    base = get_user_interest_profile(user_id)
    live_caps = await detect_capabilities_live(user_id)
    caps = dict(live_caps.get("capabilities") or {})
    signals = await infer_mcphub_signals(user_id, caps=caps)

    merged_weights = dict(base["topic_weights"])
    for sig in signals:
        topic = sig["topic"]
        merged_weights.setdefault(topic, float(sig["weight"]))

    topics = [
        {
            "topic": topic,
            "weight": round(weight, 2),
            "inferred": topic not in base["topic_weights"],
            "source_hint": next((s["source_hint"] for s in signals if s["topic"] == topic), "Followed"),
        }
        for topic, weight in sorted(merged_weights.items(), key=lambda kv: (-kv[1], kv[0].lower()))
    ]
    return {
        "ok": True,
        **base,
        "topics": topics,
        "mcphub_connected": bool(live_caps.get("mcphub_connected")),
        "active_integrations": [
            k for k in ("google_news", "weather", "finance", "youtube", "home_assistant", "rag_memory") if caps.get(k)
        ],
    }


@personalization_routes.get("/api/v1/personalization/profile")
async def api_get_personalization_profile(request: web.Request) -> web.Response:
    """Return enriched personalization profile & dynamic topic weights for current user."""
    uid = request_user(request)
    return web.json_response(await get_enriched_profile(uid))


@personalization_routes.post("/api/v1/personalization/feedback")
async def api_post_personalization_feedback(request: web.Request) -> web.Response:
    """Persist user news/topic feedback (More/Fewer like this, topics, muted sources)."""
    uid = request_user(request)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)
    apply_personalization_feedback(uid, body)
    return web.json_response(await get_enriched_profile(uid))
