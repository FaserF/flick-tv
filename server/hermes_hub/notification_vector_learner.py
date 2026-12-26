"""PG18 halfvec(384) notification dedup, preference weights & learned reflex playbooks.

Uses `mcphub-postgres` DB `hermes_memory` via `pg_async_pool` / `pg_pool` with ONNX
`local-onnx-int8` embeddings (`"passage: "` / `"query: "` prefixes). Falls back cleanly
to in-memory stores when PostgreSQL or the embedding service is unavailable.
"""

from __future__ import annotations

import json
import logging
import math
import os
import time
import uuid
from typing import Any

import aiohttp

from .pg_async_pool import pg_execute, pg_fetch

log = logging.getLogger("hub.notification_vector_learner")

ONNX_EMBED_URL = os.getenv("ONNX_EMBED_URL", "http://onnx-embeddings:8088/v1/embeddings")
EMBED_MODEL = os.getenv("ONNX_EMBED_MODEL", "local-onnx-int8")
EMBED_DIM = 384
DEFAULT_DEDUP_THRESHOLD = 0.88

_SCHEMA_READY = False
_MEM_LEDGER: dict[str, dict[str, Any]] = {}
_MEM_WEIGHTS: dict[str, dict[str, Any]] = {}
_MEM_REFLEXES: dict[str, dict[str, Any]] = {}


def reset_memory_stores() -> None:
    """Clear in-memory fallback stores (intended for unit tests)."""
    global _SCHEMA_READY
    _SCHEMA_READY = False
    _MEM_LEDGER.clear()
    _MEM_WEIGHTS.clear()
    _MEM_REFLEXES.clear()


def _format_vector(vec: list[float]) -> str:
    return "[" + ",".join(f"{float(v):.6f}" for v in vec) + "]"


def _cosine_similarity(a: list[float] | None, b: list[float] | None) -> float:
    if not a or not b or len(a) != len(b):
        return 0.0
    dot = sum(x * y for x, y in zip(a, b, strict=False))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    if na <= 0.0 or nb <= 0.0:
        return 0.0
    return dot / (na * nb)


def _weight_key(package_name: str, topic: str = "general") -> str:
    pkg = (package_name or "unknown").strip().lower()
    top = (topic or "general").strip().lower()
    return f"{pkg}::{top}"


def _build_embedding_input(text: str, kind: str = "passage") -> str:
    prefix = "query: " if kind == "query" else "passage: "
    clean = (text or "").strip()[:1400]
    return f"{prefix}{clean}" if not clean.startswith(prefix) else clean


async def embed_text(text: str, kind: str = "passage") -> list[float] | None:
    """Compute a 384-dim embedding using local ONNX (`local-onnx-int8`) with E5 prefix."""
    clean = (text or "").strip()
    if not clean:
        return None
    formatted = _build_embedding_input(clean, kind=kind)
    timeout = aiohttp.ClientTimeout(total=2.0)
    try:
        async with (
            aiohttp.ClientSession(timeout=timeout) as session,
            session.post(ONNX_EMBED_URL, json={"input": formatted, "model": EMBED_MODEL}) as resp,
        ):
            if resp.status != 200:
                return None
            data = await resp.json(content_type=None)
            vec = ((data.get("data") or [{}])[0]).get("embedding")
            if isinstance(vec, list) and len(vec) == EMBED_DIM:
                return [float(x) for x in vec]
    except (aiohttp.ClientError, OSError, TimeoutError, ValueError, RuntimeError) as exc:
        log.debug("ONNX embedding unavailable (fallback active): %s", exc)
    return None


async def ensure_schema() -> bool:
    """Bootstrap PG18 notification ledger, preference weights, and reflex playbook tables."""
    global _SCHEMA_READY
    if _SCHEMA_READY:
        return True
    ddl = f"""
    CREATE TABLE IF NOT EXISTS notification_ledger (
        id TEXT PRIMARY KEY,
        package_name TEXT NOT NULL DEFAULT '',
        title TEXT NOT NULL DEFAULT '',
        body TEXT NOT NULL DEFAULT '',
        state TEXT NOT NULL DEFAULT 'active',
        source TEXT NOT NULL DEFAULT 'phone',
        category TEXT NOT NULL DEFAULT 'general',
        embedding halfvec({EMBED_DIM}),
        metadata_json JSONB NOT NULL DEFAULT '{{}}'::jsonb,
        created_at DOUBLE PRECISION NOT NULL,
        updated_at DOUBLE PRECISION NOT NULL
    );
    CREATE TABLE IF NOT EXISTS user_preference_weights (
        weight_key TEXT PRIMARY KEY,
        package_name TEXT NOT NULL,
        topic TEXT NOT NULL DEFAULT 'general',
        weight DOUBLE PRECISION NOT NULL DEFAULT 0.0,
        restore_count INTEGER NOT NULL DEFAULT 0,
        dismiss_count INTEGER NOT NULL DEFAULT 0,
        updated_at DOUBLE PRECISION NOT NULL
    );
    CREATE TABLE IF NOT EXISTS learned_reflex_playbooks (
        id TEXT PRIMARY KEY,
        package_name TEXT NOT NULL,
        pattern TEXT NOT NULL,
        action TEXT NOT NULL,
        enabled BOOLEAN NOT NULL DEFAULT TRUE,
        hits INTEGER NOT NULL DEFAULT 0,
        metadata_json JSONB NOT NULL DEFAULT '{{}}'::jsonb,
        created_at DOUBLE PRECISION NOT NULL,
        updated_at DOUBLE PRECISION NOT NULL
    );
    """
    ok = await pg_execute(ddl)
    if ok:
        await pg_execute(
            "CREATE INDEX IF NOT EXISTS idx_notif_ledger_hnsw "
            "ON notification_ledger USING hnsw (embedding halfvec_cosine_ops);"
        )
        _SCHEMA_READY = True
    return ok


async def upsert_ledger_entry(
    item: dict[str, Any],
    embedding: list[float] | None = None,
) -> dict[str, Any]:
    """Persist a notification ledger record to PG18 (or in-memory fallback)."""
    nid = str(item.get("id") or f"nm_{uuid.uuid4().hex[:10]}")
    now = time.time()
    pkg = str(item.get("package_name") or item.get("package") or "").strip().lower()
    title = str(item.get("title") or "").strip()
    body = str(item.get("body") or item.get("text") or "").strip()
    state = str(item.get("state") or "active")
    source = str(item.get("source") or "phone")
    category = str(item.get("category") or "general")
    vec = embedding if embedding is not None else await embed_text(f"{pkg} {title} {body}", kind="passage")
    meta = {
        "origin_os_keys": item.get("origin_os_keys") or {},
        "priority": item.get("priority", 3),
        "dismiss_reason": item.get("dismiss_reason", ""),
    }
    record = {
        "id": nid,
        "package_name": pkg,
        "title": title,
        "body": body,
        "state": state,
        "source": source,
        "category": category,
        "embedding": vec,
        "metadata_json": meta,
        "created_at": float(item.get("created_at") or now),
        "updated_at": now,
    }
    _MEM_LEDGER[nid] = record

    if await ensure_schema():
        vec_sql = _format_vector(vec) if vec else None
        await pg_execute(
            f"""
            INSERT INTO notification_ledger (
                id, package_name, title, body, state, source, category,
                embedding, metadata_json, created_at, updated_at
            ) VALUES ($1, $2, $3, $4, $5, $6, $7, $8::halfvec({EMBED_DIM}), $9::jsonb, $10, $11)
            ON CONFLICT (id) DO UPDATE SET
                title = EXCLUDED.title,
                body = EXCLUDED.body,
                state = EXCLUDED.state,
                category = EXCLUDED.category,
                embedding = COALESCE(EXCLUDED.embedding, notification_ledger.embedding),
                metadata_json = EXCLUDED.metadata_json,
                updated_at = EXCLUDED.updated_at
            """,
            nid,
            pkg,
            title,
            body,
            state,
            source,
            category,
            vec_sql,
            json.dumps(meta, ensure_ascii=False),
            record["created_at"],
            now,
        )
    return record


async def find_semantic_duplicate(
    package_name: str,
    title: str,
    body: str,
    *,
    query_embedding: list[float] | None = None,
    threshold: float = DEFAULT_DEDUP_THRESHOLD,
    max_age_seconds: float = 86400.0,
) -> dict[str, Any] | None:
    """Find a semantically duplicate recent notification via PG18 HNSW or memory fallback."""
    pkg = (package_name or "").strip().lower()
    cutoff = time.time() - max_age_seconds
    q_vec = query_embedding if query_embedding is not None else await embed_text(f"{pkg} {title} {body}", kind="query")

    if q_vec is not None and await ensure_schema():
        rows = await pg_fetch(
            f"""
            SELECT id, package_name, title, body, state, source, category,
                   1.0 - (embedding <=> $1::halfvec({EMBED_DIM})) AS score
            FROM notification_ledger
            WHERE embedding IS NOT NULL
              AND updated_at >= $2
              AND ($3 = '' OR package_name = $3)
              AND state IN ('active', 'ai_digest', 'snoozed')
            ORDER BY embedding <=> $1::halfvec({EMBED_DIM}) ASC
            LIMIT 1
            """,
            _format_vector(q_vec),
            cutoff,
            pkg,
        )
        if rows and float(rows[0].get("score") or 0.0) >= threshold:
            return rows[0]

    best: dict[str, Any] | None = None
    best_score = 0.0
    for rec in _MEM_LEDGER.values():
        if rec["updated_at"] < cutoff or rec["state"] not in ("active", "ai_digest", "snoozed"):
            continue
        if pkg and rec["package_name"] != pkg:
            continue
        if q_vec is not None and rec.get("embedding"):
            score = _cosine_similarity(q_vec, rec["embedding"])
        elif rec["title"].strip().lower() == title.strip().lower() and rec["body"].strip().lower() == body.strip().lower():
            score = 1.0
        else:
            score = 0.0
        if score >= threshold and score > best_score:
            best_score = score
            best = {**rec, "score": round(score, 4)}
    return best


async def get_preference_weight(package_name: str, topic: str = "general") -> dict[str, Any]:
    """Return learned user preference weight for a package/topic pair."""
    wkey = _weight_key(package_name, topic)
    if await ensure_schema():
        rows = await pg_fetch(
            "SELECT weight_key, package_name, topic, weight, restore_count, dismiss_count, updated_at "
            "FROM user_preference_weights WHERE weight_key = $1",
            wkey,
        )
        if rows:
            return rows[0]
    return _MEM_WEIGHTS.get(
        wkey,
        {
            "weight_key": wkey,
            "package_name": (package_name or "unknown").strip().lower(),
            "topic": (topic or "general").strip().lower(),
            "weight": 0.0,
            "restore_count": 0,
            "dismiss_count": 0,
            "updated_at": 0.0,
        },
    )


async def record_restore_feedback(
    package_name: str,
    topic: str = "general",
    *,
    delta: float = -0.35,
    notif_id: str = "",
) -> dict[str, Any]:
    """Apply a negative soft-dismiss weight update when user restores an AI-dismissed item."""
    wkey = _weight_key(package_name, topic)
    now = time.time()
    cur = await get_preference_weight(package_name, topic)
    new_weight = max(-5.0, min(5.0, float(cur.get("weight") or 0.0) + float(delta)))
    new_restores = int(cur.get("restore_count") or 0) + 1
    updated = {
        "weight_key": wkey,
        "package_name": cur["package_name"],
        "topic": cur["topic"],
        "weight": round(new_weight, 4),
        "restore_count": new_restores,
        "dismiss_count": int(cur.get("dismiss_count") or 0),
        "notif_id": notif_id,
        "updated_at": now,
    }
    _MEM_WEIGHTS[wkey] = updated

    if await ensure_schema():
        await pg_execute(
            """
            INSERT INTO user_preference_weights (
                weight_key, package_name, topic, weight, restore_count, dismiss_count, updated_at
            ) VALUES ($1, $2, $3, $4, $5, $6, $7)
            ON CONFLICT (weight_key) DO UPDATE SET
                weight = GREATEST(-5.0, LEAST(5.0, EXCLUDED.weight)),
                restore_count = user_preference_weights.restore_count + 1,
                updated_at = EXCLUDED.updated_at
            """,
            wkey,
            updated["package_name"],
            updated["topic"],
            updated["weight"],
            new_restores,
            updated["dismiss_count"],
            now,
        )
    return updated


async def save_reflex_playbook(
    package_name: str,
    pattern: str,
    action: str = "allow",
    *,
    metadata: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Persist an 'Allow next time?' reflex playbook rule."""
    pkg = (package_name or "*").strip().lower()
    pat = (pattern or "").strip().lower()[:160]
    act = (action or "allow").strip().lower()[:48]
    rid = f"rfx_{uuid.uuid4().hex[:10]}"
    now = time.time()
    rec = {
        "id": rid,
        "package_name": pkg,
        "pattern": pat,
        "action": act,
        "enabled": True,
        "hits": 0,
        "metadata_json": dict(metadata or {}),
        "created_at": now,
        "updated_at": now,
    }
    _MEM_REFLEXES[rid] = rec

    if await ensure_schema():
        await pg_execute(
            """
            INSERT INTO learned_reflex_playbooks (
                id, package_name, pattern, action, enabled, hits, metadata_json, created_at, updated_at
            ) VALUES ($1, $2, $3, $4, TRUE, 0, $5::jsonb, $6, $7)
            """,
            rid,
            pkg,
            pat,
            act,
            json.dumps(rec["metadata_json"], ensure_ascii=False),
            now,
            now,
        )
    return rec


async def list_reflex_playbooks(package_name: str = "") -> list[dict[str, Any]]:
    """List enabled reflex playbooks, optionally filtered by package_name."""
    pkg = (package_name or "").strip().lower()
    if await ensure_schema():
        rows = await pg_fetch(
            "SELECT id, package_name, pattern, action, enabled, hits, metadata_json, created_at, updated_at "
            "FROM learned_reflex_playbooks WHERE enabled = TRUE "
            "AND ($1 = '' OR package_name = $1 OR package_name = '*') "
            "ORDER BY updated_at DESC LIMIT 100",
            pkg,
        )
        if rows:
            return rows
    return [
        r
        for r in _MEM_REFLEXES.values()
        if r.get("enabled", True) and (not pkg or r["package_name"] in (pkg, "*"))
    ]


async def match_reflex_playbook(package_name: str, text: str) -> dict[str, Any] | None:
    """Match an incoming notification against learned reflex playbooks."""
    low_text = (text or "").lower()
    rules = await list_reflex_playbooks(package_name)
    for rule in rules:
        pat = str(rule.get("pattern") or "").strip().lower()
        if pat and pat in low_text:
            rule["hits"] = int(rule.get("hits") or 0) + 1
            rule["updated_at"] = time.time()
            rid = str(rule.get("id") or "")
            if rid in _MEM_REFLEXES:
                _MEM_REFLEXES[rid]["hits"] = rule["hits"]
            if await ensure_schema() and rid:
                await pg_execute(
                    "UPDATE learned_reflex_playbooks SET hits = hits + 1, updated_at = $2 WHERE id = $1",
                    rid,
                    rule["updated_at"],
                )
            return rule
    return None
