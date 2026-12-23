"""Central Kanban Board reader and manager for Hermes Agent Hub."""

from __future__ import annotations

import logging
import sqlite3
import time
import uuid
from pathlib import Path
from typing import Any

from .config import DATA_DIR

log = logging.getLogger("hub.kanban")

DB_PATHS = [
    Path("/hermes-data/kanban.db"),
    Path("/data/kanban.db"),
    Path("/opt/docker/stacks/jarvis/data/hermes/kanban.db"),
    Path("/host/opt/docker/stacks/jarvis/data/hermes/kanban.db"),
    Path(DATA_DIR) / "kanban.db",
]
_VALID_STATUSES = {"triage", "todo", "ready", "running", "blocked", "review", "scheduled", "done"}
_STATUS_ALIASES = {"in_progress": "running", "active": "running"}


def _resolve_db_path(writable: bool = False) -> Path | None:
    for p in DB_PATHS:
        if p.exists():
            return p
    if writable:
        fallback = Path(DATA_DIR) / "kanban.db"
        fallback.parent.mkdir(parents=True, exist_ok=True)
        return fallback
    return None


def _ensure_tasks_table(conn: sqlite3.Connection) -> None:
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS tasks (
            id TEXT PRIMARY KEY,
            title TEXT NOT NULL,
            body TEXT DEFAULT '',
            assignee TEXT DEFAULT 'unassigned',
            status TEXT DEFAULT 'triage',
            priority INTEGER DEFAULT 0,
            created_at REAL,
            started_at REAL,
            completed_at REAL,
            block_kind TEXT DEFAULT ''
        )
        """
    )


def _get_db(writable: bool = False) -> sqlite3.Connection | None:
    p = _resolve_db_path(writable=writable)
    if p is None:
        return None
    try:
        if writable:
            conn = sqlite3.connect(str(p), timeout=5.0)
            _ensure_tasks_table(conn)
        else:
            conn = sqlite3.connect(f"file:{p}?mode=ro", uri=True, timeout=5.0)
        conn.row_factory = sqlite3.Row
        return conn
    except Exception as exc:
        log.debug("Failed opening %s: %s", p, exc)
    return None


def get_kanban_board() -> dict[str, Any]:
    """Retrieve all active tasks grouped by column status."""
    conn = _get_db()
    if not conn:
        return {"ok": False, "columns": {}, "total": 0, "error": "kanban.db unavailable"}

    columns: dict[str, list[dict[str, Any]]] = {
        "triage": [],
        "todo": [],
        "ready": [],
        "running": [],
        "blocked": [],
        "review": [],
        "scheduled": [],
        "done": [],
    }

    try:
        cur = conn.cursor()
        cur.execute(
            """
            SELECT id, title, body, assignee, status, priority,
                   created_at, started_at, completed_at, block_kind
            FROM tasks
            ORDER BY priority DESC, created_at DESC
            """
        )
        rows = cur.fetchall()
        for r in rows:
            st = str(r["status"]).lower()
            card = {
                "id": r["id"],
                "title": r["title"],
                "body": r["body"] or "",
                "assignee": r["assignee"] or "unassigned",
                "status": st,
                "priority": r["priority"] or 0,
                "created_at": r["created_at"],
                "started_at": r["started_at"],
                "completed_at": r["completed_at"],
                "block_kind": r["block_kind"],
            }
            if st in columns:
                columns[st].append(card)
            else:
                columns.setdefault(st, []).append(card)

        total = sum(len(cards) for cards in columns.values())
        return {"ok": True, "columns": columns, "total": total}
    except Exception as exc:
        log.error("Failed querying kanban tasks: %s", exc)
        return {"ok": False, "columns": {}, "total": 0, "error": str(exc)}
    finally:
        conn.close()


def get_kanban_stats() -> dict[str, Any]:
    """Retrieve summary task counts per status and per assignee."""
    conn = _get_db()
    if not conn:
        return {"ok": False, "counts": {}, "by_assignee": {}}

    try:
        cur = conn.cursor()
        cur.execute("SELECT status, COUNT(*) as cnt FROM tasks GROUP BY status")
        counts = {r["status"]: r["cnt"] for r in cur.fetchall()}

        cur.execute("SELECT COALESCE(assignee, 'unassigned') as who, COUNT(*) as cnt FROM tasks GROUP BY who")
        by_assignee = {r["who"]: r["cnt"] for r in cur.fetchall()}

        return {"ok": True, "counts": counts, "by_assignee": by_assignee}
    except Exception as exc:
        log.error("Failed querying kanban stats: %s", exc)
        return {"ok": False, "counts": {}, "by_assignee": {}}
    finally:
        conn.close()


def create_kanban_task(
    title: str,
    body: str = "",
    assignee: str = "unassigned",
    status: str = "todo",
    priority: int = 0,
) -> dict[str, Any]:
    """Insert a new task row into the Kanban SQLite DB."""
    conn = _get_db(writable=True)
    if not conn:
        return {"ok": False, "error": "kanban.db unavailable"}
    st = _STATUS_ALIASES.get(status.lower().strip(), status.lower().strip())
    if st not in _VALID_STATUSES:
        st = "todo"
    tid = f"task_{uuid.uuid4().hex[:10]}"
    now = time.time()
    try:
        conn.execute(
            """
            INSERT INTO tasks (id, title, body, assignee, status, priority, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            (tid, title[:200], body[:2000], assignee[:80], st, priority, now),
        )
        conn.commit()
        return {
            "ok": True,
            "task": {
                "id": tid,
                "title": title[:200],
                "body": body[:2000],
                "assignee": assignee[:80],
                "status": st,
                "priority": priority,
                "created_at": now,
            },
        }
    except Exception as exc:
        log.error("Failed creating kanban task: %s", exc)
        return {"ok": False, "error": str(exc)}
    finally:
        conn.close()


def update_kanban_task(task_id: str, patch: dict[str, Any]) -> dict[str, Any]:
    """Update task fields/status safely in kanban.db."""
    conn = _get_db(writable=True)
    if not conn:
        return {"ok": False, "error": "kanban.db unavailable"}
    try:
        row = conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone()
        if row is None:
            return {"ok": False, "error": "task not found"}
        raw_st = str(patch.get("status") or row["status"]).lower().strip()
        st = _STATUS_ALIASES.get(raw_st, raw_st)
        if st not in _VALID_STATUSES:
            return {"ok": False, "error": f"invalid status: {st}"}
        title = str(patch.get("title") if "title" in patch else row["title"])[:200]
        raw_body = patch.get("body") if "body" in patch else patch.get("description")
        body = str(raw_body if raw_body is not None else (row["body"] or ""))[:2000]
        raw_assignee = patch.get("assignee") if "assignee" in patch else patch.get("department")
        assignee = str(raw_assignee if raw_assignee is not None else (row["assignee"] or "unassigned"))[:80]
        priority = int(patch.get("priority") if "priority" in patch else (row["priority"] or 0))
        completed_at = time.time() if st == "done" else row["completed_at"]
        started_at = row["started_at"] or (time.time() if st in ("running", "ready") else None)
        conn.execute(
            """
            UPDATE tasks
            SET title = ?, body = ?, assignee = ?, status = ?, priority = ?, started_at = ?, completed_at = ?
            WHERE id = ?
            """,
            (title, body, assignee, st, priority, started_at, completed_at, task_id),
        )
        conn.commit()
        return {
            "ok": True,
            "task": {
                "id": task_id,
                "title": title,
                "body": body,
                "assignee": assignee,
                "status": st,
                "priority": priority,
                "started_at": started_at,
                "completed_at": completed_at,
            },
        }
    except Exception as exc:
        log.error("Failed updating kanban task %s: %s", task_id, exc)
        return {"ok": False, "error": str(exc)}
    finally:
        conn.close()


def delete_kanban_task(task_id: str) -> dict[str, Any]:
    """Delete a Kanban task by ID."""
    conn = _get_db(writable=True)
    if not conn:
        return {"ok": False, "error": "kanban.db unavailable"}
    try:
        cur = conn.execute("DELETE FROM tasks WHERE id = ?", (task_id,))
        conn.commit()
        if cur.rowcount == 0:
            return {"ok": False, "error": "task not found"}
        return {"ok": True, "deleted": task_id}
    except Exception as exc:
        log.error("Failed deleting kanban task %s: %s", task_id, exc)
        return {"ok": False, "error": str(exc)}
    finally:
        conn.close()
