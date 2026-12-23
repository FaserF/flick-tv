"""Continuous Preference Learning, Habit Prediction, Cross-Domain Synergy & 3-Tier Memory Store for HMAS.

Primary backend: PostgreSQL 18 (`mcphub-postgres` -> `hermes_memory` DB).
Fallback backend: SQLite WAL (with shared lock + busy_timeout=30000) for unit tests / offline mode.
"""

from __future__ import annotations

import json
import logging
import os
import sqlite3
import threading
import time
from typing import Any

from ...pg_pool import get_pooled_pg
from ..core.config import HMAS_DATA_DIR
from .dialectic import DialecticMemoryEngine
from .engine_schema import (  # noqa: F401
    CORE_CONSTITUTION,
    DEFAULT_SEED_PREFERENCES,
    PG_SCHEMA_SQL,
    SQLITE_SCHEMA_STATEMENTS,
    build_cross_domain_synergies,
    default_time_habit_predictions,
)

log = logging.getLogger("hmas.memory")

_SQLITE_LOCK = threading.RLock()


class ContinuousLearningEngine:
    """Manages Core Constitution, Semantic Preference Store, Temporal Habit Patterns, and Cross-Domain Synergies."""

    def __init__(self, data_dir: str = HMAS_DATA_DIR) -> None:
        self.data_dir = data_dir
        self.db_path = os.path.join(data_dir, "hmas_memory.db")
        self._pg_ready = False
        self._storage_initialized = False
        self.dialectic = DialecticMemoryEngine(data_dir=data_dir)

    def _sqlite_conn(self) -> sqlite3.Connection:
        if not self._storage_initialized:
            self._ensure_storage()
        os.makedirs(self.data_dir, exist_ok=True)
        conn = sqlite3.connect(self.db_path, timeout=30.0)
        conn.execute("PRAGMA journal_mode=WAL;")
        conn.execute("PRAGMA synchronous=NORMAL;")
        conn.execute("PRAGMA busy_timeout=30000;")
        return conn

    def _ensure_storage(self) -> None:
        if self._storage_initialized:
            return
        self._storage_initialized = True
        now = time.time()
        pg = get_pooled_pg("hermes_memory")
        if pg:
            try:
                with pg.cursor() as cur:
                    cur.execute(PG_SCHEMA_SQL)
                    for cat, key, val, src, conf in DEFAULT_SEED_PREFERENCES:
                        cur.execute(
                            """
                            INSERT INTO semantic_preferences (category, key, value, source, confidence, updated_at)
                            VALUES (%s, %s, %s, %s, %s, %s)
                            ON CONFLICT(key) DO NOTHING
                            """,
                            (cat, key, val, src, conf, now),
                        )
                self._pg_ready = True
            except Exception as exc:
                log.debug("PG _ensure_storage fallback to SQLite: %s", exc)

        with _SQLITE_LOCK, self._sqlite_conn() as conn:
            for stmt in SQLITE_SCHEMA_STATEMENTS:
                conn.execute(stmt)
            for cat, key, val, src, conf in DEFAULT_SEED_PREFERENCES:
                conn.execute(
                    """
                    INSERT OR IGNORE INTO semantic_preferences (category, key, value, source, confidence, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """,
                    (cat, key, val, src, conf, now),
                )
            conn.commit()

    def get_core_constitution(self) -> str:
        """Tier 1: Immutable safety boundaries and owner profile."""
        return CORE_CONSTITUTION

    def record_human_feedback(
        self,
        task_id: str,
        approach: str,
        approved: bool,
        feedback: str = "",
        category: str = "general",
    ) -> None:
        """Learn dynamically from Chairman approval, rejection, or edit."""
        outcome = "APPROVED" if approved else "REJECTED"
        lessons = (
            feedback
            if feedback
            else ("Approach aligned with expectations" if approved else "Approach rejected by owner")
        )
        now = time.time()

        pg = get_pooled_pg("hermes_memory")
        if pg:
            try:
                with pg.cursor() as cur:
                    cur.execute(
                        """
                        INSERT INTO episodic_logs (task_id, approach, outcome, human_feedback, lessons_learned, timestamp)
                        VALUES (%s, %s, %s, %s, %s, %s)
                        """,
                        (task_id, approach[:500], outcome, feedback, lessons, now),
                    )
                    if feedback:
                        cur.execute(
                            """
                            INSERT INTO semantic_preferences (category, key, value, source, confidence, updated_at)
                            VALUES (%s, %s, %s, %s, %s, %s)
                            ON CONFLICT(key) DO UPDATE SET
                                value = EXCLUDED.value,
                                confidence = LEAST(1.0, semantic_preferences.confidence + 0.1),
                                updated_at = EXCLUDED.updated_at
                            """,
                            (category, f"pref_{task_id[:16]}", feedback, "telegram_hitl", 0.9, now),
                        )
            except Exception as exc:
                log.debug("PG record_human_feedback error: %s", exc)

        with _SQLITE_LOCK, self._sqlite_conn() as conn:
            conn.execute(
                """
                INSERT INTO episodic_logs (task_id, approach, outcome, human_feedback, lessons_learned, timestamp)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                (task_id, approach[:500], outcome, feedback, lessons, now),
            )
            if feedback:
                conn.execute(
                    """
                    INSERT INTO semantic_preferences (category, key, value, source, confidence, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT(key) DO UPDATE SET
                        value = excluded.value,
                        confidence = MIN(1.0, semantic_preferences.confidence + 0.1),
                        updated_at = excluded.updated_at
                    """,
                    (category, f"pref_{task_id[:16]}", feedback, "telegram_hitl", 0.9, now),
                )
            conn.commit()
        log.info("Recorded continuous learning feedback for task %s [Outcome: %s]", task_id, outcome)

    def record_habit_event(
        self,
        domain: str,
        action: str,
        hour: int,
        weekday: int,
        metadata: dict[str, Any] | None = None,
    ) -> None:
        """Record a timestamped user or smart-home routine event to build temporal habit predictions."""
        now = time.time()
        meta_str = json.dumps(metadata or {})
        h = int(hour) % 24
        w = int(weekday) % 7

        pg = get_pooled_pg("hermes_memory")
        if pg:
            try:
                with pg.cursor() as cur:
                    cur.execute(
                        """
                        INSERT INTO habit_patterns (domain, action, hour, weekday, occurrences, metadata_json, last_seen)
                        VALUES (%s, %s, %s, %s, 1, %s, %s)
                        ON CONFLICT(domain, action, hour, weekday) DO UPDATE SET
                            occurrences = habit_patterns.occurrences + 1,
                            metadata_json = EXCLUDED.metadata_json,
                            last_seen = EXCLUDED.last_seen
                        """,
                        (domain, action, h, w, meta_str, now),
                    )
            except Exception as exc:
                log.debug("PG record_habit_event error: %s", exc)

        with _SQLITE_LOCK, self._sqlite_conn() as conn:
            conn.execute(
                """
                INSERT INTO habit_patterns (domain, action, hour, weekday, occurrences, metadata_json, last_seen)
                VALUES (?, ?, ?, ?, 1, ?, ?)
                ON CONFLICT(domain, action, hour, weekday) DO UPDATE SET
                    occurrences = habit_patterns.occurrences + 1,
                    metadata_json = excluded.metadata_json,
                    last_seen = excluded.last_seen
                """,
                (domain, action, h, w, meta_str, now),
            )
            conn.commit()

    def predict_next_habits(self, hour: int, weekday: int) -> list[dict[str, Any]]:
        """Predict Owner's likely routines and proactive needs for the current hour and weekday."""
        h = int(hour) % 24
        w = int(weekday) % 7
        rows: list[Any] = []

        pg = get_pooled_pg("hermes_memory")
        if pg:
            try:
                with pg.cursor() as cur:
                    cur.execute(
                        """
                        SELECT domain, action, hour, weekday, occurrences, metadata_json
                        FROM habit_patterns
                        WHERE ABS(hour - %s) <= 1
                        ORDER BY (CASE WHEN weekday = %s THEN 0 ELSE 1 END), occurrences DESC
                        LIMIT 5
                        """,
                        (h, w),
                    )
                    rows = cur.fetchall()
            except Exception:
                rows = []

        if not rows:
            with _SQLITE_LOCK, self._sqlite_conn() as conn:
                rows = conn.execute(
                    """
                    SELECT domain, action, hour, weekday, occurrences, metadata_json
                    FROM habit_patterns
                    WHERE ABS(hour - ?) <= 1
                    ORDER BY (CASE WHEN weekday = ? THEN 0 ELSE 1 END), occurrences DESC
                    LIMIT 5
                    """,
                    (h, w),
                ).fetchall()

        predictions = [
            {
                "domain": r[0],
                "action": r[1],
                "hour": r[2],
                "weekday": r[3],
                "occurrences": r[4],
                "confidence": round(min(0.98, 0.55 + (int(r[4]) * 0.08)), 2),
            }
            for r in rows
        ]
        predictions.extend(default_time_habit_predictions(h, w))
        return predictions

    def synthesize_cross_domain_synergies(self, live_context: dict[str, Any] | None = None) -> list[dict[str, Any]]:
        """Correlate events across multiple interfaces (HA, FinTS/ING, Mail, Calendar, GitHub) into autonomous actions."""
        return build_cross_domain_synergies(live_context)

    def get_relevant_preferences(self, context_query: str = "") -> list[dict[str, Any]]:
        """Retrieve stored user preferences ranked by query keyword overlap and confidence."""
        query_words = {w.lower() for w in context_query.split() if len(w) > 2}
        rows: list[Any] = []
        pg = get_pooled_pg("hermes_memory")
        if pg:
            try:
                with pg.cursor() as cur:
                    cur.execute(
                        "SELECT category, key, value, confidence FROM semantic_preferences ORDER BY confidence DESC, updated_at DESC LIMIT 20"
                    )
                    rows = cur.fetchall()
            except Exception:
                rows = []

        if not rows:
            with _SQLITE_LOCK, self._sqlite_conn() as conn:
                rows = conn.execute(
                    "SELECT category, key, value, confidence FROM semantic_preferences ORDER BY confidence DESC, updated_at DESC LIMIT 20"
                ).fetchall()

        items = [{"category": r[0], "key": r[1], "value": r[2], "confidence": float(r[3] or 0.0)} for r in rows]
        if query_words:
            items.sort(
                key=lambda x: (
                    sum(1 for w in query_words if w in f"{x['category']} {x['key']} {x['value']}".lower()),
                    x["confidence"],
                ),
                reverse=True,
            )
        return items[:10]

    def get_past_failures_or_lessons(self) -> list[dict[str, Any]]:
        """Retrieve recent episodic failures to avoid repeating mistakes."""
        rows: list[Any] = []
        pg = get_pooled_pg("hermes_memory")
        if pg:
            try:
                with pg.cursor() as cur:
                    cur.execute(
                        "SELECT task_id, approach, outcome, lessons_learned FROM episodic_logs WHERE outcome = 'REJECTED' ORDER BY timestamp DESC LIMIT 5"
                    )
                    rows = cur.fetchall()
            except Exception:
                rows = []

        if not rows:
            with _SQLITE_LOCK, self._sqlite_conn() as conn:
                rows = conn.execute(
                    "SELECT task_id, approach, outcome, lessons_learned FROM episodic_logs WHERE outcome = 'REJECTED' ORDER BY timestamp DESC LIMIT 5"
                ).fetchall()
        return [{"task_id": r[0], "approach": r[1], "outcome": r[2], "lessons": r[3]} for r in rows]

    def get_dialectic_theory_of_mind(
        self, peer_id: str = "fabian", category: str | None = None
    ) -> list[dict[str, Any]]:
        """Retrieve Honcho-parity cognitive conclusions and Theory-of-Mind profile."""
        return self.dialectic.query_conclusions(peer_id=peer_id, category=category, min_confidence=0.6, limit=10)


memory_engine = ContinuousLearningEngine()
