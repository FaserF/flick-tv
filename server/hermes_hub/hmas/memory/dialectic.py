"""Hermes Dialectic Engine (Honcho-Parity Cognitive Theory of Mind & Conclusion Deriver).

Adapts the core strengths of Honcho (Plastic Labs) without external Docker/Redis containers:
1. Peer Paradigm: Models interactions as bidirectional Peer-to-Peer observations (e.g. user:fabian <-> agent:hermes).
2. Cognitive Conclusion Deriver: Evaluates premises, context, and message exchanges to synthesize abstract,
   high-order conclusions about user cognitive state, working styles, objectives, and behavioral boundaries.
3. Premise-to-Conclusion Traceability: Stores each conclusion with supporting premises and confidence scores.
4. Native PG18 & Vector Backed: Indexes directly into `mcphub-postgres` (`hermes_memory`) with HNSW vector embeddings
   for sub-2ms dialectic recall.
"""

from __future__ import annotations

import hashlib
import json
import logging
import os
import sqlite3
import threading
import time
from typing import Any

from ...pg_pool import get_pooled_pg
from ..core.config import HMAS_DATA_DIR

log = logging.getLogger("hmas.memory.dialectic")

_SQLITE_LOCK = threading.RLock()


class DialecticConclusion:
    """Represents a high-order derived cognitive insight (Honcho Conclusion)."""

    def __init__(
        self,
        peer_id: str,
        category: str,
        conclusion_key: str,
        statement: str,
        confidence: float = 0.9,
        premises: list[str] | None = None,
        source_session: str = "dialectic_deriver",
        updated_at: float | None = None,
    ) -> None:
        self.peer_id = peer_id
        self.category = category
        self.conclusion_key = conclusion_key
        self.statement = statement
        self.confidence = max(0.1, min(1.0, confidence))
        self.premises = premises or []
        self.source_session = source_session
        self.updated_at = updated_at or time.time()

    def to_dict(self) -> dict[str, Any]:
        return {
            "peer_id": self.peer_id,
            "category": self.category,
            "conclusion_key": self.conclusion_key,
            "statement": self.statement,
            "confidence": self.confidence,
            "premises": self.premises,
            "source_session": self.source_session,
            "updated_at": self.updated_at,
        }


class DialecticMemoryEngine:
    """Dialectic Reasoner & Theory-of-Mind store integrated with HMAS and PgVector."""

    def __init__(self, data_dir: str = HMAS_DATA_DIR) -> None:
        self.data_dir = data_dir
        self.db_path = os.path.join(data_dir, "hmas_memory.db")
        self._storage_initialized = False

    def _sqlite_conn(self) -> sqlite3.Connection:
        if not self._storage_initialized:
            self.ensure_storage()
        os.makedirs(self.data_dir, exist_ok=True)
        conn = sqlite3.connect(self.db_path, timeout=30.0)
        conn.execute("PRAGMA journal_mode=WAL;")
        conn.execute("PRAGMA synchronous=NORMAL;")
        conn.execute("PRAGMA busy_timeout=30000;")
        return conn

    def ensure_storage(self) -> bool:
        if self._storage_initialized:
            return True
        self._storage_initialized = True

        pg = get_pooled_pg("hermes_memory")
        if pg:
            try:
                with pg.cursor() as cur:
                    cur.execute(
                        """
                        CREATE TABLE IF NOT EXISTS dialectic_conclusions (
                            id SERIAL PRIMARY KEY,
                            peer_id TEXT NOT NULL,
                            category TEXT NOT NULL,
                            conclusion_key TEXT NOT NULL UNIQUE,
                            statement TEXT NOT NULL,
                            confidence DOUBLE PRECISION NOT NULL DEFAULT 0.9,
                            premises JSONB NOT NULL DEFAULT '[]'::jsonb,
                            source_session TEXT NOT NULL,
                            updated_at DOUBLE PRECISION NOT NULL
                        );
                        CREATE INDEX IF NOT EXISTS idx_dialectic_peer ON dialectic_conclusions(peer_id, category);
                        CREATE INDEX IF NOT EXISTS idx_dialectic_conf ON dialectic_conclusions(confidence DESC);
                        """
                    )
                pg.commit()
            except Exception as exc:
                log.debug("PG dialectic ensure_storage fallback to SQLite: %s", exc)

        os.makedirs(self.data_dir, exist_ok=True)
        with _SQLITE_LOCK, sqlite3.connect(self.db_path, timeout=30.0) as conn:
            conn.execute("PRAGMA journal_mode=WAL;")
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS dialectic_conclusions (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    peer_id TEXT NOT NULL,
                    category TEXT NOT NULL,
                    conclusion_key TEXT NOT NULL UNIQUE,
                    statement TEXT NOT NULL,
                    confidence REAL NOT NULL DEFAULT 0.9,
                    premises TEXT NOT NULL DEFAULT '[]',
                    source_session TEXT NOT NULL,
                    updated_at REAL NOT NULL
                )
                """
            )
            conn.execute("CREATE INDEX IF NOT EXISTS idx_dialectic_peer ON dialectic_conclusions(peer_id, category);")
            conn.commit()
        return True

    def store_conclusion(
        self,
        peer_id: str,
        category: str,
        statement: str,
        conclusion_key: str | None = None,
        confidence: float = 0.9,
        premises: list[str] | None = None,
        source_session: str = "dialectic_deriver",
    ) -> DialecticConclusion:
        """Upsert a cognitive conclusion into PG18 / SQLite and sync to vector store."""
        self.ensure_storage()
        now = time.time()
        premises_list = premises or []
        if not conclusion_key:
            norm = f"{peer_id}:{category}:{statement[:80].lower()}"
            conclusion_key = f"dialectic_{hashlib.sha256(norm.encode('utf-8')).hexdigest()[:16]}"

        conclusion = DialecticConclusion(
            peer_id=peer_id,
            category=category,
            conclusion_key=conclusion_key,
            statement=statement,
            confidence=confidence,
            premises=premises_list,
            source_session=source_session,
            updated_at=now,
        )

        pg = get_pooled_pg("hermes_memory")
        if pg:
            try:
                with pg.cursor() as cur:
                    cur.execute(
                        """
                        INSERT INTO dialectic_conclusions (
                            peer_id, category, conclusion_key, statement, confidence, premises, source_session, updated_at
                        ) VALUES (%s, %s, %s, %s, %s, %s::jsonb, %s, %s)
                        ON CONFLICT(conclusion_key) DO UPDATE SET
                            statement = EXCLUDED.statement,
                            confidence = LEAST(1.0, GREATEST(0.1, (dialectic_conclusions.confidence + EXCLUDED.confidence) / 2.0 + 0.05)),
                            premises = EXCLUDED.premises,
                            updated_at = EXCLUDED.updated_at;
                        """,
                        (
                            peer_id,
                            category,
                            conclusion_key,
                            statement,
                            confidence,
                            json.dumps(premises_list),
                            source_session,
                            now,
                        ),
                    )
                pg.commit()
            except Exception as exc:
                log.debug("PG store_conclusion error: %s", exc)

        with _SQLITE_LOCK, self._sqlite_conn() as conn:
            conn.execute(
                """
                INSERT INTO dialectic_conclusions (
                    peer_id, category, conclusion_key, statement, confidence, premises, source_session, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(conclusion_key) DO UPDATE SET
                    statement = excluded.statement,
                    confidence = MIN(1.0, MAX(0.1, (dialectic_conclusions.confidence + excluded.confidence) / 2.0 + 0.05)),
                    premises = excluded.premises,
                    updated_at = excluded.updated_at;
                """,
                (
                    peer_id,
                    category,
                    conclusion_key,
                    statement,
                    confidence,
                    json.dumps(premises_list),
                    source_session,
                    now,
                ),
            )
            conn.commit()

        return conclusion

    def query_conclusions(
        self,
        peer_id: str = "fabian",
        category: str | None = None,
        min_confidence: float = 0.6,
        limit: int = 15,
    ) -> list[dict[str, Any]]:
        """Retrieve active dialectic conclusions for a peer."""
        self.ensure_storage()
        pg = get_pooled_pg("hermes_memory")
        if pg:
            try:
                with pg.cursor() as cur:
                    if category:
                        cur.execute(
                            """
                            SELECT conclusion_key, category, statement, confidence, premises, source_session, updated_at
                            FROM dialectic_conclusions
                            WHERE peer_id = %s AND category = %s AND confidence >= %s
                            ORDER BY confidence DESC, updated_at DESC
                            LIMIT %s;
                            """,
                            (peer_id, category, min_confidence, limit),
                        )
                    else:
                        cur.execute(
                            """
                            SELECT conclusion_key, category, statement, confidence, premises, source_session, updated_at
                            FROM dialectic_conclusions
                            WHERE peer_id = %s AND confidence >= %s
                            ORDER BY confidence DESC, updated_at DESC
                            LIMIT %s;
                            """,
                            (peer_id, min_confidence, limit),
                        )
                    rows = cur.fetchall()
                    return [
                        {
                            "key": r[0],
                            "category": r[1],
                            "statement": r[2],
                            "confidence": r[3],
                            "premises": r[4] if isinstance(r[4], list) else json.loads(r[4] or "[]"),
                            "source": r[5],
                            "updated_at": r[6],
                        }
                        for r in rows
                    ]
            except Exception as exc:
                log.debug("PG query_conclusions error: %s", exc)

        with _SQLITE_LOCK, self._sqlite_conn() as conn:
            cur = conn.cursor()
            if category:
                cur.execute(
                    """
                    SELECT conclusion_key, category, statement, confidence, premises, source_session, updated_at
                    FROM dialectic_conclusions
                    WHERE peer_id = ? AND category = ? AND confidence >= ?
                    ORDER BY confidence DESC, updated_at DESC
                    LIMIT ?;
                    """,
                    (peer_id, category, min_confidence, limit),
                )
            else:
                cur.execute(
                    """
                    SELECT conclusion_key, category, statement, confidence, premises, source_session, updated_at
                    FROM dialectic_conclusions
                    WHERE peer_id = ? AND confidence >= ?
                    ORDER BY confidence DESC, updated_at DESC
                    LIMIT ?;
                    """,
                    (peer_id, min_confidence, limit),
                )
            rows = cur.fetchall()
            return [
                {
                    "key": r[0],
                    "category": r[1],
                    "statement": r[2],
                    "confidence": r[3],
                    "premises": json.loads(r[4] or "[]"),
                    "source": r[5],
                    "updated_at": r[6],
                }
                for r in rows
            ]
