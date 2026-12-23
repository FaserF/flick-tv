"""Telemetry events storage, opt-out management, and automation suggestions store."""

from __future__ import annotations

import json
import logging
import os
import sqlite3
import time
import uuid
from typing import Any

from .config import DATA_DIR

log = logging.getLogger("hub.telemetry_events")

DB_PATH = os.path.join(DATA_DIR, "telemetry_events.db")
_last_prune_ts = 0.0


def get_db_connection() -> sqlite3.Connection:
    """Return a configured SQLite connection to the telemetry database."""
    os.makedirs(os.path.dirname(DB_PATH), exist_ok=True)
    conn = sqlite3.connect(DB_PATH, timeout=10.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute("PRAGMA synchronous=NORMAL;")
    return conn


def init_db() -> None:
    """Initialize telemetry tables, indexes, and constraints."""
    try:
        with get_db_connection() as conn:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS telemetry_events (
                    id TEXT PRIMARY KEY,
                    ts REAL NOT NULL,
                    iso TEXT NOT NULL,
                    app TEXT NOT NULL,
                    platform TEXT NOT NULL,
                    device_id TEXT NOT NULL,
                    event_type TEXT NOT NULL,
                    action TEXT NOT NULL,
                    metadata_json TEXT NOT NULL DEFAULT '{}',
                    user_id TEXT NOT NULL DEFAULT ''
                );

                CREATE INDEX IF NOT EXISTS idx_telem_ts ON telemetry_events(ts);
                CREATE INDEX IF NOT EXISTS idx_telem_app_action ON telemetry_events(app, action);
                CREATE INDEX IF NOT EXISTS idx_telem_device ON telemetry_events(device_id);

                CREATE TABLE IF NOT EXISTS telemetry_preferences (
                    identifier TEXT PRIMARY KEY,
                    opted_out INTEGER NOT NULL DEFAULT 0,
                    updated_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS automation_suggestions (
                    id TEXT PRIMARY KEY,
                    category TEXT NOT NULL,
                    title TEXT NOT NULL,
                    description TEXT NOT NULL,
                    rationale TEXT NOT NULL,
                    yaml_code TEXT NOT NULL,
                    status TEXT NOT NULL DEFAULT 'proposed',
                    created_at TEXT NOT NULL,
                    applied_at TEXT
                );

                CREATE INDEX IF NOT EXISTS idx_sug_status ON automation_suggestions(status);
                """
            )
    except Exception as exc:
        log.error("Failed to initialize telemetry database: %s", exc)


def is_opted_out(device_id: str, user_id: str = "") -> bool:
    """Check if device, user, or global opt-out is enabled."""
    init_db()
    try:
        with get_db_connection() as conn:
            query = "SELECT opted_out FROM telemetry_preferences WHERE identifier IN (?, ?, 'global')"
            cur = conn.execute(query, (device_id, user_id or ""))
            rows = cur.fetchall()
            return any(row["opted_out"] == 1 for row in rows)
    except Exception as exc:
        log.warning("Could not read telemetry opt-out preference: %s", exc)
        return False


def set_opt_out(identifier: str, opted_out: bool) -> bool:
    """Update opt-out preference for a specific device, user, or global."""
    init_db()
    clean_id = (identifier or "global").strip()
    if not clean_id:
        clean_id = "global"
    now_iso = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    try:
        with get_db_connection() as conn:
            conn.execute(
                """
                INSERT INTO telemetry_preferences (identifier, opted_out, updated_at)
                VALUES (?, ?, ?)
                ON CONFLICT(identifier) DO UPDATE SET
                    opted_out=excluded.opted_out,
                    updated_at=excluded.updated_at
                """,
                (clean_id, 1 if opted_out else 0, now_iso),
            )
        log.info("Telemetry opt-out set to %s for '%s'", opted_out, clean_id)
        return True
    except Exception as exc:
        log.error("Failed to update telemetry opt-out for '%s': %s", clean_id, exc)
        return False


def maybe_prune_old_events(conn: sqlite3.Connection) -> None:
    """Prune telemetry events older than 30 days once every 6 hours."""
    global _last_prune_ts
    now = time.time()
    if now - _last_prune_ts < 21600:
        return
    _last_prune_ts = now
    cutoff = now - (30 * 86400)
    try:
        conn.execute("DELETE FROM telemetry_events WHERE ts < ?", (cutoff,))
    except Exception as exc:
        log.warning("Failed pruning stale telemetry events: %s", exc)


def record_event(
    app: str,
    platform: str,
    device_id: str,
    event_type: str,
    action: str,
    metadata: dict[str, Any] | None = None,
    user_id: str = "",
    opt_out_flag: bool = False,
) -> dict[str, Any]:
    """Record an anonymized usage event if telemetry is not opted out."""
    init_db()
    dev_id = (device_id or "unknown-device").strip()
    u_id = (user_id or "").strip()

    if opt_out_flag:
        set_opt_out(dev_id, True)
        if u_id:
            set_opt_out(u_id, True)
        return {"status": "opted_out", "recorded": False}

    if is_opted_out(dev_id, u_id):
        return {"status": "opted_out", "recorded": False}

    evt_id = f"evt_{uuid.uuid4().hex[:12]}"
    now_ts = time.time()
    now_iso = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(now_ts))
    meta_json = json.dumps(metadata or {}, ensure_ascii=False)

    try:
        with get_db_connection() as conn:
            maybe_prune_old_events(conn)
            conn.execute(
                """
                INSERT INTO telemetry_events (
                    id, ts, iso, app, platform, device_id, event_type, action, metadata_json, user_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    evt_id,
                    now_ts,
                    now_iso,
                    app[:40],
                    platform[:20],
                    dev_id[:60],
                    event_type[:40],
                    action[:80],
                    meta_json,
                    u_id[:60],
                ),
            )
        return {"status": "ok", "recorded": True, "id": evt_id}
    except Exception as exc:
        log.error("Failed recording telemetry event: %s", exc)
        return {"status": "error", "recorded": False, "error": str(exc)}


def get_telemetry_stats(days: int = 7) -> dict[str, Any]:
    """Retrieve aggregated usage telemetry statistics."""
    init_db()
    since_ts = time.time() - (max(1, days) * 86400)
    try:
        with get_db_connection() as conn:
            total_events = conn.execute(
                "SELECT COUNT(*) AS cnt FROM telemetry_events WHERE ts >= ?", (since_ts,)
            ).fetchone()["cnt"]

            cur = conn.execute(
                "SELECT app, COUNT(*) AS cnt FROM telemetry_events WHERE ts >= ? GROUP BY app ORDER BY cnt DESC",
                (since_ts,),
            )
            by_app = {row["app"]: row["cnt"] for row in cur.fetchall()}

            cur = conn.execute(
                "SELECT action, app, COUNT(*) AS cnt FROM telemetry_events WHERE ts >= ? GROUP BY action, app ORDER BY cnt DESC LIMIT 20",
                (since_ts,),
            )
            top_actions = [{"action": row["action"], "app": row["app"], "count": row["cnt"]} for row in cur.fetchall()]

            cur = conn.execute(
                "SELECT device_id, platform, COUNT(*) AS cnt FROM telemetry_events WHERE ts >= ? GROUP BY device_id, platform ORDER BY cnt DESC LIMIT 15",
                (since_ts,),
            )
            top_devices = [
                {"device_id": row["device_id"], "platform": row["platform"], "count": row["cnt"]}
                for row in cur.fetchall()
            ]

            cur = conn.execute(
                "SELECT status, COUNT(*) AS cnt FROM automation_suggestions GROUP BY status",
            )
            suggestions_summary = {row["status"]: row["cnt"] for row in cur.fetchall()}

            return {
                "period_days": days,
                "total_events": total_events,
                "by_app": by_app,
                "top_actions": top_actions,
                "top_devices": top_devices,
                "suggestions_summary": suggestions_summary,
            }
    except Exception as exc:
        log.error("Failed querying telemetry stats: %s", exc)
        return {"error": str(exc), "total_events": 0}


def get_recent_events(limit: int = 50, app: str | None = None) -> list[dict[str, Any]]:
    """Fetch the latest raw usage events for diagnostics."""
    init_db()
    limit = max(1, min(limit, 200))
    try:
        with get_db_connection() as conn:
            if app:
                cur = conn.execute(
                    "SELECT * FROM telemetry_events WHERE app = ? ORDER BY ts DESC LIMIT ?",
                    (app, limit),
                )
            else:
                cur = conn.execute(
                    "SELECT * FROM telemetry_events ORDER BY ts DESC LIMIT ?",
                    (limit,),
                )
            result = []
            for row in cur.fetchall():
                meta = {}
                try:
                    meta = json.loads(row["metadata_json"])
                except Exception as parse_err:
                    log.debug("Failed parsing telemetry metadata JSON: %s", parse_err)
                result.append(
                    {
                        "id": row["id"],
                        "ts": row["ts"],
                        "iso": row["iso"],
                        "app": row["app"],
                        "platform": row["platform"],
                        "device_id": row["device_id"],
                        "event_type": row["event_type"],
                        "action": row["action"],
                        "metadata": meta,
                    }
                )
            return result
    except Exception as exc:
        log.error("Failed fetching recent telemetry events: %s", exc)
        return []


def save_suggestion(
    sug_id: str,
    category: str,
    title: str,
    description: str,
    rationale: str,
    yaml_code: str,
    status: str = "proposed",
) -> dict[str, Any]:
    """Persist an automation suggestion generated by the Hermes analytics loop."""
    init_db()
    now_iso = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    clean_id = (sug_id or f"sug_{uuid.uuid4().hex[:10]}").strip()

    try:
        with get_db_connection() as conn:
            conn.execute(
                """
                INSERT INTO automation_suggestions (
                    id, category, title, description, rationale, yaml_code, status, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    title=excluded.title,
                    description=excluded.description,
                    rationale=excluded.rationale,
                    yaml_code=excluded.yaml_code,
                    status=excluded.status
                """,
                (clean_id, category, title, description, rationale, yaml_code, status, now_iso),
            )
        log.info("Saved automation suggestion '%s': %s", clean_id, title)
        return {"id": clean_id, "title": title, "status": status}
    except Exception as exc:
        log.error("Failed saving automation suggestion '%s': %s", clean_id, exc)
        return {"error": str(exc), "id": clean_id}


def get_suggestions(status: str | None = None, limit: int = 50) -> list[dict[str, Any]]:
    """Retrieve saved automation suggestions."""
    init_db()
    limit = max(1, min(limit, 100))
    try:
        with get_db_connection() as conn:
            if status:
                cur = conn.execute(
                    "SELECT * FROM automation_suggestions WHERE status = ? ORDER BY created_at DESC LIMIT ?",
                    (status, limit),
                )
            else:
                cur = conn.execute(
                    "SELECT * FROM automation_suggestions ORDER BY created_at DESC LIMIT ?",
                    (limit,),
                )
            return [dict(row) for row in cur.fetchall()]
    except Exception as exc:
        log.error("Failed fetching automation suggestions: %s", exc)
        return []


def update_suggestion_status(sug_id: str, status: str) -> bool:
    """Update status of a suggestion (proposed, applied, dismissed)."""
    init_db()
    now_iso = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()) if status == "applied" else None
    try:
        with get_db_connection() as conn:
            conn.execute(
                "UPDATE automation_suggestions SET status = ?, applied_at = COALESCE(?, applied_at) WHERE id = ?",
                (status, now_iso, sug_id),
            )
        log.info("Updated suggestion '%s' to '%s'", sug_id, status)
        return True
    except Exception as exc:
        log.error("Failed updating suggestion '%s': %s", sug_id, exc)
        return False
