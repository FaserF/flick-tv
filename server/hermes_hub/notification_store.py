"""Persistent storage and vectoring bridge for incoming device push notifications.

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

from .config import DATA_DIR
from .pg_pool import get_pooled_pg

log = logging.getLogger("hub.notification_store")

DB_PATH = os.path.join(DATA_DIR, "device_notifications.db")
MAX_NOTIFICATIONS = 5000

_SQLITE_LOCK = threading.Lock()
_PG_READY = False


def get_db_connection() -> sqlite3.Connection:
    """Return an SQLite WAL connection for device notifications (fallback/test mode)."""
    os.makedirs(os.path.dirname(DB_PATH), exist_ok=True)
    conn = sqlite3.connect(DB_PATH, timeout=30.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute("PRAGMA synchronous=NORMAL;")
    conn.execute("PRAGMA busy_timeout=30000;")
    return conn


def init_db() -> None:
    """Initialize notifications table in PostgreSQL 18 (or SQLite fallback)."""
    global _PG_READY
    pg = get_pooled_pg("hermes_memory")
    if pg and not _PG_READY:
        try:
            with pg.cursor() as cur:
                cur.execute(
                    """
                    CREATE TABLE IF NOT EXISTS device_notifications (
                        id TEXT PRIMARY KEY,
                        device_id TEXT NOT NULL,
                        platform TEXT NOT NULL,
                        app TEXT NOT NULL,
                        package_name TEXT NOT NULL,
                        title TEXT NOT NULL,
                        body TEXT NOT NULL,
                        timestamp DOUBLE PRECISION NOT NULL,
                        iso_time TEXT NOT NULL,
                        can_reply INTEGER NOT NULL DEFAULT 0,
                        actions_json TEXT,
                        raw_json TEXT
                    );
                    CREATE INDEX IF NOT EXISTS idx_device_notif_ts ON device_notifications(timestamp DESC);
                    CREATE INDEX IF NOT EXISTS idx_device_notif_app ON device_notifications(app);
                    """
                )
            _PG_READY = True
            return
        except Exception as exc:
            log.debug("PG init_db fallback to SQLite: %s", exc)

    try:
        with _SQLITE_LOCK, get_db_connection() as conn:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS device_notifications (
                    id TEXT PRIMARY KEY,
                    device_id TEXT NOT NULL,
                    platform TEXT NOT NULL,
                    app TEXT NOT NULL,
                    package_name TEXT NOT NULL,
                    title TEXT NOT NULL,
                    body TEXT NOT NULL,
                    timestamp REAL NOT NULL,
                    iso_time TEXT NOT NULL,
                    can_reply INTEGER NOT NULL DEFAULT 0,
                    actions_json TEXT,
                    raw_json TEXT
                );
                CREATE INDEX IF NOT EXISTS idx_device_notif_ts ON device_notifications(timestamp DESC);
                CREATE INDEX IF NOT EXISTS idx_device_notif_app ON device_notifications(app);
                """
            )
    except Exception as exc:
        log.warning("failed to init device_notifications: %s", exc)


def save_notification(device_id: str, item: dict[str, Any]) -> None:
    """Save an incoming push notification into PostgreSQL 18 (or SQLite fallback) and mirror to RAG."""
    from .notification_filter import is_notification_allowed

    allowed, _ = is_notification_allowed(item)
    if not allowed:
        return

    init_db()
    nid = str(item.get("id") or "")
    if not nid:
        return

    now_ts = float(item.get("raw_ts") or time.time())
    iso_time = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(now_ts))
    platform = "windows" if "windows" in device_id.lower() else "android"
    app = str(item.get("app") or item.get("app_name") or "")
    pkg = str(item.get("package") or item.get("package_name") or "")
    title = str(item.get("title") or "")
    body = str(item.get("text") or item.get("body") or "")
    can_reply = 1 if item.get("can_reply") else 0
    actions_json = json.dumps(item.get("actions") or [], ensure_ascii=False)
    raw_json = json.dumps(item, ensure_ascii=False)

    pg = get_pooled_pg("hermes_memory")
    if pg:
        try:
            with pg.cursor() as cur:
                cur.execute(
                    """
                    INSERT INTO device_notifications (
                        id, device_id, platform, app, package_name, title, body,
                        timestamp, iso_time, can_reply, actions_json, raw_json
                    ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
                    ON CONFLICT(id) DO UPDATE SET
                        title=EXCLUDED.title,
                        body=EXCLUDED.body,
                        timestamp=EXCLUDED.timestamp,
                        iso_time=EXCLUDED.iso_time,
                        actions_json=EXCLUDED.actions_json,
                        raw_json=EXCLUDED.raw_json
                    """,
                    (
                        nid,
                        device_id,
                        platform,
                        app,
                        pkg,
                        title,
                        body,
                        now_ts,
                        iso_time,
                        can_reply,
                        actions_json,
                        raw_json,
                    ),
                )
                cur.execute(
                    """
                    DELETE FROM device_notifications WHERE id IN (
                        SELECT id FROM device_notifications ORDER BY timestamp DESC OFFSET %s
                    )
                    """,
                    (MAX_NOTIFICATIONS,),
                )
            _mirror_to_rag(nid, device_id, platform, app, title, body, iso_time)
            return
        except Exception as exc:
            log.debug("PG save_notification fallback to SQLite: %s", exc)

    try:
        with _SQLITE_LOCK, get_db_connection() as conn:
            conn.execute(
                """
                INSERT INTO device_notifications (
                    id, device_id, platform, app, package_name, title, body, timestamp, iso_time, can_reply, actions_json, raw_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(id) DO UPDATE SET
                    title=excluded.title,
                    body=excluded.body,
                    timestamp=excluded.timestamp,
                    iso_time=excluded.iso_time,
                    actions_json=excluded.actions_json,
                    raw_json=excluded.raw_json
                """,
                (nid, device_id, platform, app, pkg, title, body, now_ts, iso_time, can_reply, actions_json, raw_json),
            )
            conn.execute(
                """
                DELETE FROM device_notifications WHERE id IN (
                    SELECT id FROM device_notifications ORDER BY timestamp DESC LIMIT -1 OFFSET ?
                )
                """,
                (MAX_NOTIFICATIONS,),
            )
    except Exception as exc:
        log.error("failed to save notification %s: %s", nid, exc)

    _mirror_to_rag(nid, device_id, platform, app, title, body, iso_time)


def _mirror_to_rag(nid: str, device_id: str, platform: str, app: str, title: str, body: str, iso_time: str) -> None:
    """Selectively index actionable notifications directly into PostgreSQL 18 `rag_chunks`."""
    if len(title) + len(body) < 20:
        return

    chunk_id = f"notif_{platform}_{nid}"
    chunk_title = f"{platform.capitalize()} Push: {app} - {title}"[:120]
    content = f"Time: {iso_time}\nDevice: {device_id} ({platform})\nApp: {app}\nTitle: {title}\nMessage: {body}"
    meta = json.dumps(
        {"source": "device_notification", "platform": platform, "app": app, "time": iso_time}, ensure_ascii=False
    )

    pg = get_pooled_pg("hermes_memory")
    if pg:
        try:
            with pg.cursor() as cur:
                cur.execute(
                    """
                    INSERT INTO rag_chunks (chunk_id, source_type, source_id, title, content, metadata_json, updated_at)
                    VALUES (%s, 'device_notification', %s, %s, %s, %s, NOW())
                    ON CONFLICT(chunk_id) DO UPDATE SET
                        content=EXCLUDED.content,
                        title=EXCLUDED.title,
                        updated_at=NOW()
                    """,
                    (chunk_id, nid, chunk_title, content, meta),
                )
            return
        except Exception as exc:
            log.debug("PG rag_chunks mirror failed: %s", exc)


def query_notifications(
    limit: int = 50,
    app: str | None = None,
    platform: str | None = None,
    search: str | None = None,
) -> list[dict[str, Any]]:
    """Query stored notifications from PostgreSQL 18 (or SQLite fallback)."""
    init_db()
    bounded_limit = min(max(limit, 1), 200)

    pg = get_pooled_pg("hermes_memory")
    if pg:
        try:
            pg_query = (
                "SELECT id, device_id, platform, app, package_name, title, body, "
                "timestamp, iso_time, can_reply, actions_json, raw_json "
                "FROM device_notifications WHERE 1=1"
            )
            pg_params: list[Any] = []
            if app:
                pg_query += " AND (app ILIKE %s OR package_name ILIKE %s)"
                pg_params.extend([f"%{app}%", f"%{app}%"])
            if platform:
                pg_query += " AND platform = %s"
                pg_params.append(platform)
            if search:
                pg_query += " AND (title ILIKE %s OR body ILIKE %s)"
                pg_params.extend([f"%{search}%", f"%{search}%"])
            pg_query += " ORDER BY timestamp DESC LIMIT %s"
            pg_params.append(bounded_limit)
            with pg.cursor() as cur:
                cur.execute(pg_query, pg_params)
                cols = (
                    "id",
                    "device_id",
                    "platform",
                    "app",
                    "package_name",
                    "title",
                    "body",
                    "timestamp",
                    "iso_time",
                    "can_reply",
                    "actions_json",
                    "raw_json",
                )
                return [dict(zip(cols, r)) for r in cur.fetchall()]
        except Exception as exc:
            log.debug("PG query_notifications fallback to SQLite: %s", exc)

    query = "SELECT * FROM device_notifications WHERE 1=1"
    params: list[Any] = []
    if app:
        query += " AND (app LIKE ? OR package_name LIKE ?)"
        params.extend([f"%{app}%", f"%{app}%"])
    if platform:
        query += " AND platform = ?"
        params.append(platform)
    if search:
        query += " AND (title LIKE ? OR body LIKE ?)"
        params.extend([f"%{search}%", f"%{search}%"])
    query += " ORDER BY timestamp DESC LIMIT ?"
    params.append(bounded_limit)

    try:
        with _SQLITE_LOCK, get_db_connection() as conn:
            rows = conn.execute(query, params).fetchall()
            return [dict(r) for r in rows]
    except Exception as exc:
        log.error("failed to query notifications: %s", exc)
        return []
