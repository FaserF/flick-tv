"""PG18 + ONNX + FalkorDB hybrid RAG & memory helpers for Hermes Gemini MCP."""

from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import os
import re
import sys
import time
from pathlib import Path
from typing import Any

import aiohttp

from .pg_state import get_pg_pool
from .upstream import upstream

log = logging.getLogger("hub.hermes_mcp_memory")

_SCRIPTS_DIR = str(Path(__file__).resolve().parent.parent / "personal" / "hermes" / "scripts")
if _SCRIPTS_DIR not in sys.path:
    sys.path.insert(0, _SCRIPTS_DIR)

_SECRET_MASK_RE = re.compile(
    r"(?i)(?:-----BEGIN[ A-Z0-9_-]+PRIVATE KEY-----|bot\d{6,12}:[A-Za-z0-9_-]{20,}|"
    r"\b(?:sk-(?:ant-|proj-)?|gh[pousr]_|github_pat_|mcphub[_-]|inf_sec_)[A-Za-z0-9_.-]{8,})"
)
_ONNX_EMBED_URL = os.getenv("ONNX_EMBED_URL", "http://onnx-embeddings:8088/v1/embeddings")


def redact_text(text: str) -> str:
    """Mask accidental secret tokens before returning or persisting text."""
    return _SECRET_MASK_RE.sub("[REDACTED_SECRET]", str(text or ""))


async def _fetch_query_embedding(text: str) -> list[float] | None:
    if not text.strip() or upstream.http is None:
        return None
    try:
        async with upstream.http.post(
            _ONNX_EMBED_URL,
            json={"input": text[:1500], "model": "local-onnx-int8"},
            timeout=aiohttp.ClientTimeout(total=2.5),
        ) as resp:
            if resp.status == 200:
                data = await resp.json(content_type=None)
                vec = ((data.get("data") or [{}])[0]).get("embedding")
                if isinstance(vec, list) and len(vec) == 384:
                    return [float(x) for x in vec]
    except Exception as exc:
        log.debug("ONNX embedding lookup skipped: %s", exc)
    return None


def _query_falkor_sync(query: str, limit: int = 6) -> list[dict[str, Any]]:
    try:
        from graph_memory import query_knowledge_graph

        q_esc = re.sub(r"[^A-Za-z0-9äöüÄÖÜß _.-]", " ", query or "").strip()[:80].replace("'", "")
        if not q_esc:
            cypher = (
                f"MATCH (n) RETURN labels(n)[0] AS label, n.name AS name, "
                f"coalesce(n.summary, n.role, n.rule, '') AS summary LIMIT {int(limit)}"
            )
        else:
            tokens = [t for t in q_esc.split() if len(t) >= 3][:3] or [q_esc]
            conds = " OR ".join(
                f"toLower(n.name) CONTAINS toLower('{t}') OR toLower(coalesce(n.summary,'')) CONTAINS toLower('{t}')"
                for t in tokens
            )
            cypher = (
                f"MATCH (n) WHERE {conds} RETURN labels(n)[0] AS label, n.name AS name, "
                f"coalesce(n.summary, n.role, n.rule, '') AS summary LIMIT {int(limit)}"
            )
        return query_knowledge_graph(cypher)
    except Exception as exc:
        log.debug("FalkorDB query skipped: %s", exc)
        return []


async def rag_hybrid_search(query: str, source_type: str = "", limit: int = 8) -> dict[str, Any]:
    """Run hybrid PG18 vector+FTS search, semantic_preferences lookup, and FalkorDB entity query."""
    clean_q = (query or "").strip()
    lim = max(1, min(int(limit or 8), 25))
    rag_hits: list[dict[str, Any]] = []
    preferences: list[dict[str, Any]] = []
    telegram_hits: list[dict[str, Any]] = []

    pool = get_pg_pool()
    if pool is not None and clean_q:
        q_vec = await _fetch_query_embedding(clean_q)
        like_pat = f"%{clean_q}%"
        try:
            async with pool.acquire() as conn:
                if q_vec is not None:
                    vec_str = "[" + ",".join(str(x) for x in q_vec) + "]"
                    rows = await conn.fetch(
                        """
                        SELECT chunk_id, source_type, title, content,
                               1.0 - (embedding <=> $1::vector) AS score
                        FROM rag_chunks
                        WHERE embedding IS NOT NULL
                          AND ($2 = '' OR source_type = $2)
                          AND (valid_until IS NULL OR valid_until > NOW())
                        ORDER BY embedding <=> $1::vector ASC LIMIT $3
                        """,
                        vec_str,
                        source_type,
                        lim,
                    )
                else:
                    rows = await conn.fetch(
                        """
                        SELECT chunk_id, source_type, title, content, 0.5::float8 AS score
                        FROM rag_chunks
                        WHERE ($2 = '' OR source_type = $2)
                          AND (valid_until IS NULL OR valid_until > NOW())
                          AND (content ILIKE $1 OR COALESCE(title, '') ILIKE $1)
                        ORDER BY updated_at DESC LIMIT $3
                        """,
                        like_pat,
                        source_type,
                        lim,
                    )
                for r in rows:
                    rag_hits.append(
                        {
                            "chunk_id": r["chunk_id"],
                            "source_type": r["source_type"],
                            "title": r["title"] or "",
                            "content": redact_text(str(r["content"] or "")[:700]),
                            "score": round(float(r["score"] or 0.0), 4),
                        }
                    )

                pref_rows = await conn.fetch(
                    """
                    SELECT category, key, value, confidence
                    FROM semantic_preferences
                    WHERE (valid_until IS NULL OR valid_until > NOW())
                      AND (key ILIKE $1 OR value ILIKE $1 OR category ILIKE $1)
                    ORDER BY confidence DESC, updated_at DESC LIMIT 8
                    """,
                    like_pat,
                )
                preferences = [
                    {
                        "category": pr["category"],
                        "key": pr["key"],
                        "value": redact_text(pr["value"] or ""),
                        "confidence": pr["confidence"],
                    }
                    for pr in pref_rows
                ]
                if source_type in ("", "telegram_history"):
                    tg_rows = await conn.fetch(
                        """
                        SELECT message_id, thread_id, sender, date_iso, text
                        FROM telegram_messages_log
                        WHERE text ILIKE $1
                        ORDER BY epoch DESC LIMIT $2
                        """,
                        like_pat,
                        min(lim, 10),
                    )
                    telegram_hits = [dict(tr) for tr in tg_rows]
        except Exception as exc:
            log.warning("PG18 RAG query failed: %s", exc)

    graph_hits = await asyncio.to_thread(_query_falkor_sync, clean_q, 6)
    return {
        "ok": True,
        "query": clean_q,
        "rag_hits": rag_hits,
        "preferences": preferences,
        "telegram_hits": telegram_hits,
        "graph_hits": graph_hits,
    }


async def memory_list(
    query: str = "",
    category: str = "",
    limit: int = 30,
    core_memory_text: str = "",
) -> dict[str, Any]:
    """List structured PG18 preferences, FalkorDB entities, and MEMORY.md bullets."""
    lim = max(1, min(int(limit or 30), 100))
    q_clean = (query or "").strip()
    cat_clean = (category or "").strip()
    pg_prefs: list[dict[str, Any]] = []
    pool = get_pg_pool()
    if pool is not None:
        try:
            async with pool.acquire() as conn:
                rows = await conn.fetch(
                    """
                    SELECT category, key, value, source, confidence, updated_at
                    FROM semantic_preferences
                    WHERE (valid_until IS NULL OR valid_until > NOW())
                      AND ($1 = '' OR category = $1)
                      AND ($2 = '' OR key ILIKE $3 OR value ILIKE $3)
                    ORDER BY updated_at DESC NULLS LAST LIMIT $4
                    """,
                    cat_clean,
                    q_clean,
                    f"%{q_clean}%",
                    lim,
                )
                pg_prefs = [dict(r) for r in rows]
        except Exception as exc:
            log.warning("memory_list PG18 failed: %s", exc)

    graph_facts = await asyncio.to_thread(_query_falkor_sync, q_clean, min(lim, 25))
    core_lines = [ln[2:].strip() for ln in core_memory_text.splitlines() if ln.strip().startswith("- ")]
    if q_clean:
        ql = q_clean.lower()
        core_lines = [ln for ln in core_lines if ql in ln.lower()]
    return {
        "ok": True,
        "preferences": pg_prefs,
        "graph_facts": graph_facts,
        "core_facts": core_lines[:25],
    }


async def memory_remember(
    content: str, category: str = "general", key: str = "", confidence: float = 0.95
) -> dict[str, Any]:
    """Persist a durable fact or preference to PG18 semantic_preferences, rag_chunks, and FalkorDB."""
    clean = redact_text((content or "").strip())
    if not clean:
        raise ValueError("content is required")
    cat = (category or "general").strip() or "general"
    norm_key = re.sub(r"[^a-zA-Z0-9_.-]+", "_", (key or "").strip()).strip("_")
    if not norm_key:
        norm_key = f"gemini_{hashlib.sha256(clean.encode('utf-8')).hexdigest()[:10]}"
    conf = max(0.1, min(1.0, float(confidence or 0.95)))
    now_ts = time.time()
    pg_ok = False

    pool = get_pg_pool()
    if pool is not None:
        vec = await _fetch_query_embedding(clean)
        vec_str = ("[" + ",".join(str(x) for x in vec) + "]") if vec else None
        try:
            async with pool.acquire() as conn:
                await conn.execute(
                    """
                    INSERT INTO semantic_preferences (category, key, value, source, confidence, updated_at, valid_from, valid_until)
                    VALUES ($1, $2, $3, 'gemini_app', $4, $5, NOW(), NULL)
                    ON CONFLICT (key) DO UPDATE SET
                        category = EXCLUDED.category,
                        value = EXCLUDED.value,
                        source = EXCLUDED.source,
                        confidence = GREATEST(semantic_preferences.confidence, EXCLUDED.confidence),
                        updated_at = EXCLUDED.updated_at,
                        valid_until = NULL
                    """,
                    cat,
                    norm_key,
                    clean,
                    conf,
                    now_ts,
                )
                await conn.execute(
                    """
                    INSERT INTO rag_chunks (chunk_id, source_type, source_id, title, content, metadata_json, embedding, updated_at, valid_from, valid_until)
                    VALUES ($1, 'user_fact', $2, $3, $4, $5::jsonb, $6::vector, NOW(), NOW(), NULL)
                    ON CONFLICT (chunk_id) DO UPDATE SET
                        title = EXCLUDED.title,
                        content = EXCLUDED.content,
                        metadata_json = EXCLUDED.metadata_json,
                        embedding = COALESCE(EXCLUDED.embedding, rag_chunks.embedding),
                        updated_at = NOW(),
                        valid_until = NULL
                    """,
                    f"pref_{norm_key}",
                    norm_key,
                    f"{cat}: {norm_key}",
                    clean,
                    json.dumps({"category": cat, "source": "gemini_app", "pinned": True}),
                    vec_str,
                )
            pg_ok = True
        except Exception as exc:
            log.warning("memory_remember PG18 failed: %s", exc)

    def _upsert_graph() -> bool:
        try:
            from graph_memory import upsert_entity

            lbl = "Preference" if cat == "general" else "Fact"
            return bool(upsert_entity(lbl, norm_key, {"summary": clean, "category": cat, "source": "gemini_app"}))
        except Exception as exc:
            log.debug("FalkorDB upsert skipped: %s", exc)
            return False

    graph_ok = await asyncio.to_thread(_upsert_graph)
    return {"ok": True, "key": norm_key, "category": cat, "pg_saved": pg_ok, "graph_saved": graph_ok}


async def memory_forget(identifier: str) -> dict[str, Any]:
    """Delete or expire a memory item by key/chunk_id across PG18 and FalkorDB."""
    ident = (identifier or "").strip()
    if not ident:
        raise ValueError("identifier is required")
    pg_deleted = 0
    pool = get_pg_pool()
    if pool is not None:
        try:
            async with pool.acquire() as conn:
                r1 = await conn.execute("DELETE FROM semantic_preferences WHERE key = $1", ident)
                r2 = await conn.execute("DELETE FROM rag_chunks WHERE chunk_id = $1 OR source_id = $1", ident)
                pg_deleted = int(str(r1).split()[-1]) + int(str(r2).split()[-1])
        except Exception as exc:
            log.warning("memory_forget PG18 failed: %s", exc)

    def _del_graph() -> bool:
        try:
            from graph_memory import delete_entity

            return bool(delete_entity(ident))
        except Exception as exc:
            log.debug("FalkorDB delete skipped: %s", exc)
            return False

    graph_ok = await asyncio.to_thread(_del_graph)
    return {"ok": True, "identifier": ident, "pg_deleted": pg_deleted, "graph_deleted": graph_ok}
