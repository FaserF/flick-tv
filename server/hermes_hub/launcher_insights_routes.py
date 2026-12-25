"""REST routes for distilled Launcher insights -> PostgreSQL 18 pgvector Closed-Loop Enrichment.

Accepts ONLY high-signal, secret-redacted, deduplicated insights from `LauncherInsightDistiller`
(`wellness_feedback`, `media_taste`, `temporal_routine`, `active_context`), computes 384-dim
embeddings via local ONNX (`local-onnx-int8`), persists into `rag_chunks`, `habit_patterns`,
and `semantic_preferences`, and serves compact closed-loop enrichment profiles back to devices.
"""

from __future__ import annotations

import hashlib
import json
import logging
import re
import time
from typing import Any

from aiohttp import web

from .auth import is_allowed, request_user
from .hermes_mcp_memory import _fetch_query_embedding, redact_text
from .hmas.memory.engine import memory_engine
from .pg_pool import get_pooled_pg

log = logging.getLogger("hub.launcher_insights")
launcher_insights_routes = web.RouteTableDef()

_ALLOWED_CATEGORIES = frozenset({"wellness_feedback", "media_taste", "temporal_routine", "active_context"})
_ALLOWED_DOMAINS = frozenset({"launcher_wellness", "launcher_media", "launcher_routine", "launcher_context"})
_NOISY_ACTIONS = frozenset({"android", "com.android.systemui", "com.android.settings", "com.android.tv.settings"})
_KEY_CLEAN_RE = re.compile(r"[^a-zA-Z0-9_.:-]+")


def _require_launcher_auth(request: web.Request) -> None:
    uid = request_user(request)
    if not uid or not is_allowed(uid):
        raise web.HTTPUnauthorized(text="Unauthorized")


def _clean_slug(raw: str, fallback: str = "item") -> str:
    cleaned = _KEY_CLEAN_RE.sub("_", str(raw or "").strip().lower()).strip("_")
    return cleaned[:64] or fallback


def _validate_and_redact_item(raw: Any) -> dict[str, Any] | None:
    if not isinstance(raw, dict):
        return None
    category = str(raw.get("category") or "").strip().lower()
    if category not in _ALLOWED_CATEGORIES:
        return None
    domain = str(raw.get("domain") or "").strip().lower()
    if domain not in _ALLOWED_DOMAINS:
        domain = {
            "wellness_feedback": "launcher_wellness",
            "media_taste": "launcher_media",
            "temporal_routine": "launcher_routine",
            "active_context": "launcher_context",
        }[category]
    action = redact_text(str(raw.get("action") or "").strip()).lower()[:64]
    title = redact_text(str(raw.get("title") or "").strip())[:140]
    summary = redact_text(str(raw.get("summary") or "").strip())[:600]
    if not action or action in _NOISY_ACTIONS or len(summary) < 12:
        return None
    topic_key = _clean_slug(str(raw.get("topic_key") or ""), fallback=hashlib.sha256(summary.encode("utf-8")).hexdigest()[:12])
    weekday = max(0, min(6, int(raw.get("weekday") or 0)))
    hour = max(0, min(23, int(raw.get("hour") or 0)))
    conf_delta = max(0.01, min(0.25, float(raw.get("confidence_delta") or 0.05)))
    ttl_days_raw = raw.get("ttl_days")
    ttl_days = max(1, min(30, int(ttl_days_raw))) if ttl_days_raw not in (None, "", 0) else None
    raw_meta = raw.get("metadata") if isinstance(raw.get("metadata"), dict) else {}
    metadata = {
        _clean_slug(str(k), "k")[:32]: redact_text(str(v))[:120]
        for k, v in list(raw_meta.items())[:12]
    }
    return {
        "category": category,
        "topic_key": topic_key,
        "title": title or f"{category}: {action}",
        "summary": summary,
        "domain": domain,
        "action": action,
        "weekday": weekday,
        "hour": hour,
        "confidence_delta": conf_delta,
        "ttl_days": ttl_days,
        "metadata": metadata,
    }


def _compute_snooze_until_ms(action: str, now_ms: int) -> int | None:
    if action == "snoozed_week":
        return now_ms + (7 * 86_400_000)
    if action == "snoozed_day":
        return now_ms + (14 * 3_600_000)
    return None


def _persist_pg_insight(
    pg: Any,
    device_id: str,
    device_role: str,
    item: dict[str, Any],
    vec: list[float] | None,
    now_ts: float,
) -> bool:
    chunk_id = f"li_{_clean_slug(device_role, 'dev')}_{item['category']}_{item['topic_key']}"[:120]
    meta_json = json.dumps(
        {
            "source": "launcher_insight",
            "device_id": device_id,
            "device_role": device_role,
            "category": item["category"],
            "domain": item["domain"],
            "action": item["action"],
            "weekday": item["weekday"],
            "hour": item["hour"],
            **item["metadata"],
        },
        ensure_ascii=False,
    )
    valid_until_sql = f"NOW() + INTERVAL '{int(item['ttl_days'])} days'" if item["ttl_days"] else "NULL"
    vec_str = ("[" + ",".join(str(x) for x in vec) + "]") if vec else None
    try:
        with pg.cursor() as cur:
            cur.execute(
                f"""
                INSERT INTO rag_chunks (
                    chunk_id, source_type, source_id, title, content, metadata_json, embedding, updated_at, valid_from, valid_until
                ) VALUES (
                    %s, 'launcher_insight', %s, %s, %s, %s::jsonb, %s::vector, NOW(), NOW(), {valid_until_sql}
                )
                ON CONFLICT (chunk_id) DO UPDATE SET
                    title = EXCLUDED.title,
                    content = EXCLUDED.content,
                    metadata_json = EXCLUDED.metadata_json,
                    embedding = COALESCE(EXCLUDED.embedding, rag_chunks.embedding),
                    updated_at = NOW(),
                    valid_until = EXCLUDED.valid_until
                """,
                (chunk_id, device_id, item["title"], item["summary"], meta_json, vec_str),
            )
            pref_key = _build_pref_key(device_role, item)
            pref_val = _build_pref_value(item, int(now_ts * 1000))
            if pref_key and pref_val:
                cur.execute(
                    f"""
                    INSERT INTO semantic_preferences (
                        category, key, value, source, confidence, updated_at, valid_from, valid_until
                    ) VALUES (
                        %s, %s, %s, 'launcher_insight', %s, %s, NOW(), {valid_until_sql}
                    )
                    ON CONFLICT (key) DO UPDATE SET
                        value = EXCLUDED.value,
                        confidence = LEAST(1.0, semantic_preferences.confidence + %s),
                        updated_at = EXCLUDED.updated_at,
                        valid_until = EXCLUDED.valid_until
                    """,
                    (
                        item["category"],
                        pref_key,
                        pref_val,
                        min(0.95, 0.55 + item["confidence_delta"]),
                        now_ts,
                        item["confidence_delta"],
                    ),
                )
        return True
    except Exception as exc:
        log.warning("PG launcher insight upsert failed for %s: %s", chunk_id, exc)
        return False


def _build_pref_key(device_role: str, item: dict[str, Any]) -> str:
    if item["category"] == "wellness_feedback":
        topic = _clean_slug(item["metadata"].get("topic", "eye_care"), "eye_care")
        if item["action"] in ("snoozed_day", "snoozed_week"):
            return f"eye_care.snooze.{topic}"
        return f"eye_care.response.{device_role}.{item['weekday']}.{item['hour']}"
    if item["category"] == "media_taste" and item["action"] == "preset_selected":
        return f"media.evening_preset.{device_role}"
    return ""


def _build_pref_value(item: dict[str, Any], now_ms: int) -> str:
    if item["category"] == "wellness_feedback":
        until_ms = _compute_snooze_until_ms(item["action"], now_ms)
        if until_ms is not None:
            return str(until_ms)
        return item["action"]
    if item["category"] == "media_taste" and item["action"] == "preset_selected":
        return item["metadata"].get("label", item["action"])
    return ""


@launcher_insights_routes.post("/api/v1/launcher/insights")
async def ingest_launcher_insights(request: web.Request) -> web.Response:
    """Ingest distilled, redacted launcher insights into PG18 rag_chunks, habit_patterns & semantic_preferences."""
    _require_launcher_auth(request)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"ok": False, "error": "invalid json"}, status=400)

    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "object payload required"}, status=400)

    device_id = _clean_slug(str(body.get("device_id") or "launcher"), "launcher")
    device_role = _clean_slug(str(body.get("device_role") or "tv"), "tv")
    raw_items = body.get("items")
    if not isinstance(raw_items, list):
        return web.json_response({"ok": False, "error": "items array required"}, status=400)

    pg = get_pooled_pg("hermes_memory")
    now_ts = time.time()
    accepted = 0
    dropped = 0
    embedded = 0
    pg_written = 0

    for raw in raw_items[:80]:
        item = _validate_and_redact_item(raw)
        if item is None:
            dropped += 1
            continue
        accepted += 1
        try:
            memory_engine.record_habit_event(
                domain=item["domain"],
                action=item["action"],
                hour=item["hour"],
                weekday=item["weekday"],
                metadata={**item["metadata"], "device_role": device_role, "category": item["category"]},
            )
        except Exception as exc:
            log.debug("record_habit_event skipped: %s", exc)

        vec = await _fetch_query_embedding(f"{item['title']}\n{item['summary']}")
        if vec is not None:
            embedded += 1
        if pg is not None and _persist_pg_insight(pg, device_id, device_role, item, vec, now_ts):
            pg_written += 1

    return web.json_response(
        {
            "ok": True,
            "accepted": accepted,
            "dropped": dropped,
            "embedded": embedded,
            "pg_written": pg_written,
            "device_role": device_role,
        }
    )


def compute_enrichment_profile(
    device_role: str,
    weekday: int,
    hour: int,
    now_ms: int | None = None,
) -> dict[str, Any]:
    """Compute compact closed-loop enrichment profile from habit_patterns & semantic_preferences."""
    now_epoch_ms = int(now_ms if now_ms is not None else time.time() * 1000)
    role = _clean_slug(device_role, "tv")
    wd = max(0, min(6, int(weekday)))
    hr = max(0, min(23, int(hour)))
    offset_min = 0
    snoozes: dict[str, int] = {}
    boosted: list[str] = []
    preferred_preset = ""

    pg = get_pooled_pg("hermes_memory")
    if pg is not None:
        try:
            with pg.cursor() as cur:
                cur.execute(
                    """
                    SELECT key, value FROM semantic_preferences
                    WHERE (key LIKE 'eye_care.snooze.%%' OR key = %s)
                      AND (valid_until IS NULL OR valid_until > NOW())
                    """,
                    (f"media.evening_preset.{role}",),
                )
                for key, val in cur.fetchall():
                    if str(key).startswith("eye_care.snooze."):
                        topic = str(key).removeprefix("eye_care.snooze.")
                        try:
                            until_ms = int(val)
                            if until_ms > now_epoch_ms:
                                snoozes[topic] = until_ms
                        except (TypeError, ValueError):
                            continue
                    elif str(key) == f"media.evening_preset.{role}":
                        preferred_preset = str(val or "").strip()

                cur.execute(
                    """
                    SELECT action, SUM(occurrences) AS total
                    FROM habit_patterns
                    WHERE domain = 'launcher_wellness' AND weekday = %s AND ABS(hour - %s) <= 1
                    GROUP BY action
                    """,
                    (wd, hr),
                )
                counts = {str(r[0]): int(r[1] or 0) for r in cur.fetchall()}
                dismissed = counts.get("quick_dismissed", 0)
                accepted = counts.get("break_accepted", 0)
                if dismissed >= 3 and dismissed > accepted * 2:
                    offset_min = min(30, 10 + (dismissed - accepted) * 5)
                elif accepted >= 3 and accepted >= dismissed * 2:
                    offset_min = -5

                cur.execute(
                    """
                    SELECT domain, action, SUM(occurrences) AS total
                    FROM habit_patterns
                    WHERE domain IN ('launcher_routine', 'launcher_media') AND ABS(hour - %s) <= 2
                    GROUP BY domain, action
                    ORDER BY total DESC
                    LIMIT 5
                    """,
                    (hr,),
                )
                for dom, act, _total in cur.fetchall():
                    s_act = str(act).lower()
                    if dom == "launcher_media" or any(k in s_act for k in ("jellyfin", "youtube", "smarttube", "media")):
                        tag = "MEDIA_CONTINUITY_AI"
                    elif any(k in s_act for k in ("ha", "light", "homeassistant", "switch")):
                        tag = "SMART_HOME"
                    elif any(k in s_act for k in ("transit", "dbf", "maps")):
                        tag = "COMMUTE_TRANSIT"
                    else:
                        tag = ""
                    if tag and tag not in boosted:
                        boosted.append(tag)
        except Exception as exc:
            log.debug("compute_enrichment_profile PG fallback: %s", exc)

    return {
        "ok": True,
        "device_role": role,
        "adaptive_break_offset_min": offset_min,
        "active_topic_snoozes": snoozes,
        "boosted_providers": boosted[:4],
        "preferred_evening_preset": preferred_preset,
        "fetched_at_ms": now_epoch_ms,
    }


@launcher_insights_routes.get("/api/v1/launcher/enrichment")
async def get_launcher_enrichment(request: web.Request) -> web.Response:
    """Serve compact closed-loop enrichment profile for adaptive breaks, snooze sync & SmartFeed boost."""
    _require_launcher_auth(request)
    role = request.query.get("device_role", "tv")
    weekday = int(request.query.get("weekday", "0") or 0)
    hour = int(request.query.get("hour", "20") or 20)
    return web.json_response(compute_enrichment_profile(role, weekday, hour))
