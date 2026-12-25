# SPDX-License-Identifier: GPL-3.0-only
"""PostgreSQL 18 pgvector personalization & wellbeing sync routes for the Shorts virtual app.

Stores 384-dim `local-onnx-int8` item & user taste vectors inside `mcphub-postgres`
(`hermes_memory` DB) with HNSW cosine indexing (`shorts_item_vectors`, `shorts_user_taste`,
`shorts_wellbeing_state`). Automatically falls back to atomic UTF-8 JSON storage under
`DATA_DIR` when PostgreSQL is unavailable.
"""

from __future__ import annotations

import json
import logging
import math
import os
import re
import time
from pathlib import Path
from typing import Any

from aiohttp import web

from .auth import is_allowed, request_user
from .hermes_mcp_memory import _fetch_query_embedding, redact_text
from .pg_pool import get_pooled_pg

log = logging.getLogger("hub.shorts_vector")
shorts_vector_routes = web.RouteTableDef()

_ALLOWED_PROVIDERS = frozenset({"youtube", "instagram", "tiktok"})
_SAFE_SLUG_RE = re.compile(r"[^a-zA-Z0-9_.:-]+")
_PG_FALLBACK_EXC = (OSError, RuntimeError, ValueError, TypeError, KeyError)
_SCHEMA_READY = False
_DIM = 384


def _require_auth(request: web.Request) -> str:
    uid = request_user(request)
    if not uid or not is_allowed(uid):
        raise web.HTTPUnauthorized(text="Unauthorized")
    return _clean_slug(str(uid), "default")


def _clean_slug(raw: str, fallback: str = "default") -> str:
    return _SAFE_SLUG_RE.sub("_", str(raw or "").strip().lower()).strip("_")[:64] or fallback


def _fallback_file(name: str) -> Path:
    data_dir = Path(os.getenv("DATA_DIR", "/data"))
    data_dir.mkdir(parents=True, exist_ok=True)
    return data_dir / name


def _load_json_fallback(name: str) -> dict[str, Any]:
    path = _fallback_file(name)
    if not path.exists():
        return {}
    try:
        loaded = json.loads(path.read_text(encoding="utf-8"))
        return loaded if isinstance(loaded, dict) else {}
    except (OSError, ValueError) as exc:
        log.debug("Shorts fallback read failed for %s: %s", name, exc)
        return {}


def _save_json_fallback(name: str, payload: dict[str, Any]) -> None:
    path = _fallback_file(name)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
    tmp.replace(path)


def _l2_normalize(vec: list[float]) -> list[float]:
    norm_sq = sum(x * x for x in vec)
    if norm_sq <= 1e-12:
        return vec
    inv = 1.0 / math.sqrt(norm_sq)
    return [round(x * inv, 6) for x in vec]


def _ema_update_vector(current: list[float] | None, item_vec: list[float], weight: float, lr: float = 0.20) -> list[float]:
    if not current or len(current) != len(item_vec):
        scaled = [x * weight for x in item_vec]
        return _l2_normalize(scaled)
    updated = [(c * 0.99) + (v * lr * weight) for c, v in zip(current, item_vec)]
    return _l2_normalize(updated)


def _parse_pg_vector(raw: Any) -> list[float] | None:
    if isinstance(raw, list):
        return [float(x) for x in raw] if len(raw) == _DIM else None
    text = str(raw or "").strip()
    if not (text.startswith("[") and text.endswith("]")):
        return None
    try:
        vals = [float(p) for p in text[1:-1].split(",") if p.strip()]
        return vals if len(vals) == _DIM else None
    except ValueError:
        return None


def _ensure_schema(pg: Any) -> None:
    global _SCHEMA_READY
    if _SCHEMA_READY:
        return
    with pg.cursor() as cur:
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS shorts_item_vectors (
                item_key TEXT PRIMARY KEY,
                provider TEXT NOT NULL,
                creator_id TEXT NOT NULL DEFAULT '',
                title TEXT NOT NULL DEFAULT '',
                topics_json JSONB NOT NULL DEFAULT '[]'::jsonb,
                embedding vector(384),
                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
            )
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS idx_shorts_item_vectors_hnsw
            ON shorts_item_vectors USING hnsw (embedding vector_cosine_ops)
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS shorts_user_taste (
                profile_id TEXT PRIMARY KEY,
                taste_vector vector(384),
                signal_count INT NOT NULL DEFAULT 0,
                topic_weights_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                creator_weights_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                blocked_topics_json JSONB NOT NULL DEFAULT '[]'::jsonb,
                blocked_creators_json JSONB NOT NULL DEFAULT '[]'::jsonb,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
            )
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS shorts_wellbeing_state (
                profile_id TEXT PRIMARY KEY,
                policy_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                usage_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
            )
            """
        )
    _SCHEMA_READY = True


def _vec_to_sql(vec: list[float] | None) -> str | None:
    if not vec or len(vec) != _DIM:
        return None
    return "[" + ",".join(f"{x:.6f}" for x in vec) + "]"


def _clean_topics(raw_tags: Any, title: str) -> list[str]:
    out: list[str] = []
    if isinstance(raw_tags, list):
        for t in raw_tags[:16]:
            slug = _clean_slug(str(t).lstrip("#"), "")
            if len(slug) >= 2 and slug not in out:
                out.append(slug)
    for tok in re.findall(r"[A-Za-z0-9äöüÄÖÜß]{4,}", title.lower())[:6]:
        if tok not in out:
            out.append(tok)
    return out[:18]


def _load_profile_from_pg(pg: Any, profile_id: str) -> dict[str, Any]:
    with pg.cursor() as cur:
        cur.execute(
            """
            SELECT taste_vector::text, signal_count, topic_weights_json, creator_weights_json,
                   blocked_topics_json, blocked_creators_json
            FROM shorts_user_taste WHERE profile_id = %s
            """,
            (profile_id,),
        )
        rows = cur.fetchall()
    if not rows:
        return {
            "taste_vector": None,
            "signal_count": 0,
            "topic_weights": {},
            "creator_weights": {},
            "blocked_topics": [],
            "blocked_creators": [],
        }
    vec_txt, sig_cnt, t_json, c_json, bt_json, bc_json = rows[0]

    def _as_dict(val: Any) -> dict[str, float]:
        obj = json.loads(val) if isinstance(val, str) else (val if isinstance(val, dict) else {})
        return {str(k): float(v) for k, v in obj.items()}

    def _as_list(val: Any) -> list[str]:
        obj = json.loads(val) if isinstance(val, str) else (val if isinstance(val, list) else [])
        return [str(x) for x in obj]

    return {
        "taste_vector": _parse_pg_vector(vec_txt),
        "signal_count": int(sig_cnt or 0),
        "topic_weights": _as_dict(t_json),
        "creator_weights": _as_dict(c_json),
        "blocked_topics": _as_list(bt_json),
        "blocked_creators": _as_list(bc_json),
    }


def _save_profile_to_pg(pg: Any, profile_id: str, prof: dict[str, Any]) -> None:
    with pg.cursor() as cur:
        cur.execute(
            """
            INSERT INTO shorts_user_taste (
                profile_id, taste_vector, signal_count, topic_weights_json, creator_weights_json,
                blocked_topics_json, blocked_creators_json, updated_at
            ) VALUES (
                %s, %s::vector, %s, %s::jsonb, %s::jsonb, %s::jsonb, %s::jsonb, NOW()
            )
            ON CONFLICT (profile_id) DO UPDATE SET
                taste_vector = COALESCE(EXCLUDED.taste_vector, shorts_user_taste.taste_vector),
                signal_count = EXCLUDED.signal_count,
                topic_weights_json = EXCLUDED.topic_weights_json,
                creator_weights_json = EXCLUDED.creator_weights_json,
                blocked_topics_json = EXCLUDED.blocked_topics_json,
                blocked_creators_json = EXCLUDED.blocked_creators_json,
                updated_at = NOW()
            """,
            (
                profile_id,
                _vec_to_sql(prof.get("taste_vector")),
                int(prof.get("signal_count") or 0),
                json.dumps(prof.get("topic_weights") or {}, ensure_ascii=False),
                json.dumps(prof.get("creator_weights") or {}, ensure_ascii=False),
                json.dumps(sorted(set(prof.get("blocked_topics") or [])), ensure_ascii=False),
                json.dumps(sorted(set(prof.get("blocked_creators") or [])), ensure_ascii=False),
            ),
        )


def _apply_signal_to_profile(
    prof: dict[str, Any],
    topics: list[str],
    creator_id: str,
    weight: float,
    item_vec: list[float] | None,
    blocked_topic: str,
    blocked_creator: bool,
) -> dict[str, Any]:
    tw = dict(prof.get("topic_weights") or {})
    cw = dict(prof.get("creator_weights") or {})
    bt = set(prof.get("blocked_topics") or [])
    bc = set(prof.get("blocked_creators") or [])
    for topic in topics:
        tw[topic] = max(-6.0, min(8.0, float(tw.get(topic, 0.0)) * 0.99 + weight * 0.4))
    if creator_id:
        cw[creator_id] = max(-6.0, min(8.0, float(cw.get(creator_id, 0.0)) * 0.99 + weight * 0.55))
    if blocked_topic:
        bt.add(blocked_topic)
    if blocked_creator and creator_id:
        bc.add(creator_id)
    next_vec = _ema_update_vector(prof.get("taste_vector"), item_vec, weight) if item_vec else prof.get("taste_vector")
    return {
        "taste_vector": next_vec,
        "signal_count": int(prof.get("signal_count") or 0) + 1,
        "topic_weights": tw,
        "creator_weights": cw,
        "blocked_topics": sorted(bt),
        "blocked_creators": sorted(bc),
    }


def _cosine(a: list[float], b: list[float]) -> float:
    return sum(x * y for x, y in zip(a, b))


@shorts_vector_routes.post("/api/v1/shorts/vector/signal")
async def ingest_short_signal(request: web.Request) -> web.Response:
    """Ingest a secret-redacted Shorts engagement signal into PG18 pgvector (or JSON fallback)."""
    auth_uid = _require_auth(request)
    body = await request.json()
    profile_id = _clean_slug(str(body.get("profile_id") or auth_uid), auth_uid)
    provider = str(body.get("provider") or "youtube").strip().lower()
    if provider not in _ALLOWED_PROVIDERS:
        return web.json_response({"ok": False, "error": "invalid_provider"}, status=400)
    item_key = _clean_slug(str(body.get("item_key") or ""), "")
    if not item_key:
        return web.json_response({"ok": False, "error": "missing_item_key"}, status=400)

    title = redact_text(str(body.get("title") or ""))[:200]
    desc = redact_text(str(body.get("description") or ""))[:300]
    creator_id = _clean_slug(str(body.get("creator_id") or ""), "")
    topics = _clean_topics(body.get("hashtags"), title)
    weight = max(-2.5, min(3.0, float(body.get("signal_weight") or 0.0)))
    blocked_topic = _clean_slug(str(body.get("blocked_topic") or ""), "")
    blocked_creator = bool(body.get("blocked_creator", False))

    embed_text = f"{title} {desc} {' '.join(topics)}".strip()
    vec = await _fetch_query_embedding(embed_text) if embed_text else None
    pg = get_pooled_pg("hermes_memory")
    if pg is not None:
        try:
            _ensure_schema(pg)
            with pg.cursor() as cur:
                cur.execute(
                    """
                    INSERT INTO shorts_item_vectors (
                        item_key, provider, creator_id, title, topics_json, embedding, updated_at
                    ) VALUES (%s, %s, %s, %s, %s::jsonb, %s::vector, NOW())
                    ON CONFLICT (item_key) DO UPDATE SET
                        title = EXCLUDED.title,
                        topics_json = EXCLUDED.topics_json,
                        embedding = COALESCE(EXCLUDED.embedding, shorts_item_vectors.embedding),
                        updated_at = NOW()
                    """,
                    (item_key, provider, creator_id, title, json.dumps(topics, ensure_ascii=False), _vec_to_sql(vec)),
                )
            prof = _load_profile_from_pg(pg, profile_id)
            updated = _apply_signal_to_profile(prof, topics, creator_id, weight, vec, blocked_topic, blocked_creator)
            _save_profile_to_pg(pg, profile_id, updated)
            return web.json_response({"ok": True, "backend": "pg18_pgvector", "embedded": vec is not None, "signal_count": updated["signal_count"]})
        except _PG_FALLBACK_EXC as exc:
            log.warning("PG18 shorts signal write failed (falling back to JSON): %s", exc)

    store = _load_json_fallback("shorts_vector_fallback.json")
    updated = _apply_signal_to_profile(store.get(profile_id, {}), topics, creator_id, weight, vec, blocked_topic, blocked_creator)
    store[profile_id] = updated
    _save_json_fallback("shorts_vector_fallback.json", store)
    return web.json_response({"ok": True, "backend": "json_fallback", "embedded": vec is not None, "signal_count": updated["signal_count"]})


@shorts_vector_routes.post("/api/v1/shorts/vector/rank")
async def rank_short_candidates(request: web.Request) -> web.Response:
    """Rank candidate shorts using PG18 cosine similarity + explicit topic/creator weights."""
    auth_uid = _require_auth(request)
    body = await request.json()
    profile_id = _clean_slug(str(body.get("profile_id") or auth_uid), auth_uid)
    candidates = body.get("candidates") if isinstance(body.get("candidates"), list) else []
    pg = get_pooled_pg("hermes_memory")
    prof: dict[str, Any] = {}
    if pg is not None:
        try:
            _ensure_schema(pg)
            prof = _load_profile_from_pg(pg, profile_id)
        except _PG_FALLBACK_EXC as exc:
            log.debug("PG18 shorts rank load fallback: %s", exc)
    if not prof:
        prof = _load_json_fallback("shorts_vector_fallback.json").get(profile_id, {})

    taste_vec = prof.get("taste_vector")
    tw: dict[str, float] = prof.get("topic_weights") or {}
    cw: dict[str, float] = prof.get("creator_weights") or {}
    bt = set(prof.get("blocked_topics") or [])
    bc = set(prof.get("blocked_creators") or [])
    scores: dict[str, float] = {}
    for raw in candidates[:60]:
        if not isinstance(raw, dict):
            continue
        item_key = _clean_slug(str(raw.get("item_key") or ""), "")
        if not item_key:
            continue
        title = redact_text(str(raw.get("title") or ""))[:200]
        creator_id = _clean_slug(str(raw.get("creator_id") or ""), "")
        topics = _clean_topics(raw.get("hashtags"), title)
        if creator_id in bc or any(t in bt for t in topics):
            scores[item_key] = -10.0
            continue
        t_score = sum(float(tw.get(t, 0.0)) for t in topics) / max(1, len(topics)) if topics else 0.0
        c_score = float(cw.get(creator_id, 0.0)) if creator_id else 0.0
        sem = 0.0
        if isinstance(taste_vec, list) and len(taste_vec) == _DIM and title:
            item_vec = await _fetch_query_embedding(f"{title} {' '.join(topics)}")
            if item_vec is not None:
                sem = _cosine(taste_vec, item_vec)
        scores[item_key] = round((sem * 1.4) + (t_score * 0.25) + (c_score * 0.30), 4)

    suggested = [k for k, v in sorted(tw.items(), key=lambda kv: kv[1], reverse=True) if float(v) > 0.2 and k not in bt][:6]
    return web.json_response({"ok": True, "scores": scores, "suggested_seeds": suggested})


@shorts_vector_routes.get("/api/v1/shorts/vector/profile")
async def get_short_profile(request: web.Request) -> web.Response:
    """Return the transparent PG18 shorts taste profile."""
    auth_uid = _require_auth(request)
    profile_id = _clean_slug(request.query.get("profile_id") or auth_uid, auth_uid)
    pg = get_pooled_pg("hermes_memory")
    prof: dict[str, Any] = {}
    if pg is not None:
        try:
            _ensure_schema(pg)
            prof = _load_profile_from_pg(pg, profile_id)
        except _PG_FALLBACK_EXC as exc:
            log.debug("PG18 shorts profile load fallback: %s", exc)
    if not prof:
        prof = _load_json_fallback("shorts_vector_fallback.json").get(profile_id, {})
    return web.json_response({
        "ok": True,
        "profile_id": profile_id,
        "signal_count": int(prof.get("signal_count") or 0),
        "has_vector": bool(prof.get("taste_vector")),
        "top_topics": sorted((prof.get("topic_weights") or {}).items(), key=lambda kv: kv[1], reverse=True)[:20],
        "top_creators": sorted((prof.get("creator_weights") or {}).items(), key=lambda kv: kv[1], reverse=True)[:12],
        "blocked_topics": prof.get("blocked_topics") or [],
        "blocked_creators": prof.get("blocked_creators") or [],
    })


@shorts_vector_routes.delete("/api/v1/shorts/vector/profile")
async def reset_short_profile(request: web.Request) -> web.Response:
    """Delete the caller's Shorts PG18 taste profile."""
    auth_uid = _require_auth(request)
    profile_id = _clean_slug(request.query.get("profile_id") or auth_uid, auth_uid)
    pg = get_pooled_pg("hermes_memory")
    if pg is not None:
        try:
            _ensure_schema(pg)
            with pg.cursor() as cur:
                cur.execute("DELETE FROM shorts_user_taste WHERE profile_id = %s", (profile_id,))
        except _PG_FALLBACK_EXC as exc:
            log.warning("PG18 shorts profile delete failed: %s", exc)
    store = _load_json_fallback("shorts_vector_fallback.json")
    store.pop(profile_id, None)
    _save_json_fallback("shorts_vector_fallback.json", store)
    return web.json_response({"ok": True, "profile_id": profile_id})


@shorts_vector_routes.get("/api/v1/shorts/wellbeing/state")
async def get_wellbeing_state(request: web.Request) -> web.Response:
    """Read synced wellbeing policy & usage snapshot."""
    auth_uid = _require_auth(request)
    profile_id = _clean_slug(request.query.get("profile_id") or auth_uid, auth_uid)
    pg = get_pooled_pg("hermes_memory")
    if pg is not None:
        try:
            _ensure_schema(pg)
            with pg.cursor() as cur:
                cur.execute("SELECT policy_json, usage_json FROM shorts_wellbeing_state WHERE profile_id = %s", (profile_id,))
                rows = cur.fetchall()
            if rows:
                pol = json.loads(rows[0][0]) if isinstance(rows[0][0], str) else (rows[0][0] or {})
                usg = json.loads(rows[0][1]) if isinstance(rows[0][1], str) else (rows[0][1] or {})
                return web.json_response({"ok": True, "policy": pol, "usage": usg, "backend": "pg18"})
        except _PG_FALLBACK_EXC as exc:
            log.debug("PG18 wellbeing read fallback: %s", exc)
    store = _load_json_fallback("shorts_wellbeing_fallback.json")
    entry = store.get(profile_id, {})
    return web.json_response({"ok": True, "policy": entry.get("policy", {}), "usage": entry.get("usage", {}), "backend": "json_fallback"})


@shorts_vector_routes.post("/api/v1/shorts/wellbeing/sync")
async def sync_wellbeing_state(request: web.Request) -> web.Response:
    """Persist optional cross-device Wellbeing policy & Commitment-Lock snapshot."""
    auth_uid = _require_auth(request)
    body = await request.json()
    profile_id = _clean_slug(str(body.get("profile_id") or auth_uid), auth_uid)
    policy = body.get("policy") if isinstance(body.get("policy"), dict) else {}
    usage = body.get("usage") if isinstance(body.get("usage"), dict) else {}
    pg = get_pooled_pg("hermes_memory")
    if pg is not None:
        try:
            _ensure_schema(pg)
            with pg.cursor() as cur:
                cur.execute(
                    """
                    INSERT INTO shorts_wellbeing_state (profile_id, policy_json, usage_json, updated_at)
                    VALUES (%s, %s::jsonb, %s::jsonb, NOW())
                    ON CONFLICT (profile_id) DO UPDATE SET
                        policy_json = EXCLUDED.policy_json,
                        usage_json = EXCLUDED.usage_json,
                        updated_at = NOW()
                    """,
                    (profile_id, json.dumps(policy, ensure_ascii=False), json.dumps(usage, ensure_ascii=False)),
                )
            return web.json_response({"ok": True, "backend": "pg18", "synced_at_ms": int(time.time() * 1000)})
        except _PG_FALLBACK_EXC as exc:
            log.warning("PG18 wellbeing sync failed (fallback JSON): %s", exc)
    store = _load_json_fallback("shorts_wellbeing_fallback.json")
    store[profile_id] = {"policy": policy, "usage": usage, "updated_at_ms": int(time.time() * 1000)}
    _save_json_fallback("shorts_wellbeing_fallback.json", store)
    return web.json_response({"ok": True, "backend": "json_fallback", "synced_at_ms": int(time.time() * 1000)})
