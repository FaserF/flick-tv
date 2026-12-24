"""SQLite persistence and schema migrations for Hermes synced chat threads & branches."""

from __future__ import annotations

import json
import logging
import os
import re
import sqlite3
import time
import uuid
from typing import Any

CARD_RE = re.compile(r"```hermes-card\s*\n(.*?)\n```", re.DOTALL)
THINK_RE = re.compile(r"<think>(.*?)</think>", re.DOTALL)

_EXTRA_COLUMNS: tuple[tuple[str, str], ...] = (
    ("parent_msg_id", "TEXT DEFAULT ''"),
    ("branch_group", "TEXT DEFAULT ''"),
    ("branch_index", "INTEGER DEFAULT 1"),
    ("thought_text", "TEXT DEFAULT ''"),
    ("tools_json", "TEXT DEFAULT '[]'"),
    ("sources_json", "TEXT DEFAULT '[]'"),
    ("attachments_json", "TEXT DEFAULT '[]'"),
    ("feedback", "TEXT DEFAULT ''"),
    ("model", "TEXT DEFAULT ''"),
    ("expandable_details", "TEXT DEFAULT ''"),
    ("actions_json", "TEXT DEFAULT '[]'"),
    ("resolved_by", "TEXT DEFAULT ''"),
    ("occurrence_count", "INTEGER DEFAULT 1"),
)


def open_sync_db(db_path: str) -> sqlite3.Connection:
    """Open WAL SQLite database and apply idempotent schema migrations."""
    os.makedirs(os.path.dirname(db_path), exist_ok=True)
    conn = sqlite3.connect(db_path, timeout=10.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS chat_threads (
            thread_id TEXT PRIMARY KEY,
            user_id TEXT NOT NULL,
            title TEXT NOT NULL,
            specialist_slug TEXT DEFAULT '',
            telegram_chat_id TEXT DEFAULT '',
            telegram_topic_id INTEGER DEFAULT 0,
            hermes_session_id TEXT DEFAULT '',
            mirror_to_telegram INTEGER DEFAULT 1,
            private_app_only INTEGER DEFAULT 0,
            updated_at REAL NOT NULL
        );
        """
    )
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS chat_messages (
            msg_id TEXT PRIMARY KEY,
            thread_id TEXT NOT NULL,
            user_id TEXT NOT NULL,
            role TEXT NOT NULL,
            content TEXT NOT NULL,
            card_json TEXT DEFAULT '',
            origin_client_id TEXT DEFAULT '',
            telegram_message_id TEXT DEFAULT '',
            created_at REAL NOT NULL
        );
        """
    )
    existing = {row["name"] for row in conn.execute("PRAGMA table_info(chat_messages)").fetchall()}
    for col_name, col_def in _EXTRA_COLUMNS:
        if col_name not in existing:
            conn.execute(f"ALTER TABLE chat_messages ADD COLUMN {col_name} {col_def};")
    conn.execute("CREATE INDEX IF NOT EXISTS idx_chat_msg_thread ON chat_messages(thread_id, created_at);")
    conn.execute("CREATE INDEX IF NOT EXISTS idx_chat_msg_branch ON chat_messages(thread_id, branch_group);")
    return conn


def extract_card_and_thought(content: str) -> tuple[str, dict[str, Any] | None, str]:
    """Strip optional <think> blocks and ```hermes-card``` JSON blocks cleanly."""
    thoughts: list[str] = []
    raw = content or ""

    def _collect_thought(match: re.Match[str]) -> str:
        inner = match.group(1).strip()
        if inner:
            thoughts.append(inner)
        return ""

    without_think = THINK_RE.sub(_collect_thought, raw).strip()
    thought_text = "\n\n".join(thoughts)
    match = CARD_RE.search(without_think)
    if not match:
        return without_think, None, thought_text
    clean = CARD_RE.sub("", without_think).strip()
    try:
        parsed = json.loads(match.group(1))
        if isinstance(parsed, dict):
            return clean, parsed, thought_text
    except ValueError as exc:
        logging.getLogger("hub.telegram_sync.db").debug("Ignoring invalid hermes-card JSON: %s", exc)
    return without_think, None, thought_text


def _hydrate_message_row(row: sqlite3.Row, branch_counts: dict[str, int]) -> dict[str, Any]:
    item = dict(row)
    raw_card = item.pop("card_json", "")
    item["card"] = json.loads(raw_card) if raw_card else None
    for json_col, out_key in (
        ("tools_json", "tools"),
        ("sources_json", "sources"),
        ("attachments_json", "attachments"),
        ("actions_json", "actions"),
    ):
        raw_val = item.pop(json_col, "[]")
        try:
            parsed = json.loads(raw_val) if raw_val else []
            item[out_key] = parsed if isinstance(parsed, list) else []
        except ValueError:
            item[out_key] = []
    bgroup = str(item.get("branch_group") or item.get("msg_id") or "")
    item["branch_count"] = branch_counts.get(bgroup, 1)
    return item


def append_message_record(
    db_path: str,
    thread_id: str,
    user_id: str,
    role: str,
    content: str,
    *,
    origin_client_id: str = "",
    telegram_message_id: str = "",
    parent_msg_id: str = "",
    branch_group: str = "",
    branch_index: int = 1,
    thought_text: str = "",
    tools: list[dict[str, Any]] | None = None,
    sources: list[dict[str, Any]] | None = None,
    attachments: list[dict[str, Any]] | None = None,
    actions: list[dict[str, Any]] | None = None,
    expandable_details: str = "",
    occurrence_count: int = 1,
    model: str = "",
) -> dict[str, Any]:
    """Insert a rich message record into SQLite and bump thread updated_at."""
    now = time.time()
    msg_id = uuid.uuid4().hex[:16]
    clean_text, card, extracted_thought = extract_card_and_thought(content)
    final_thought = thought_text.strip() or extracted_thought
    final_content = clean_text if (clean_text or card) else content
    effective_group = branch_group or msg_id
    with open_sync_db(db_path) as conn:
        if branch_group:
            row = conn.execute(
                "SELECT COALESCE(MAX(branch_index), 0) AS max_idx FROM chat_messages WHERE thread_id = ? AND branch_group = ?",
                (thread_id, branch_group),
            ).fetchone()
            branch_index = int(row["max_idx"] or 0) + 1
        conn.execute(
            """
            INSERT INTO chat_messages
            (msg_id, thread_id, user_id, role, content, card_json, origin_client_id, telegram_message_id,
             parent_msg_id, branch_group, branch_index, thought_text, tools_json, sources_json, attachments_json,
             feedback, model, expandable_details, actions_json, resolved_by, occurrence_count, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, '', ?, ?, ?, '', ?, ?)
            """,
            (
                msg_id,
                thread_id,
                str(user_id),
                role,
                final_content,
                json.dumps(card, ensure_ascii=False) if card else "",
                origin_client_id,
                telegram_message_id,
                parent_msg_id,
                effective_group,
                branch_index,
                final_thought,
                json.dumps(tools or [], ensure_ascii=False),
                json.dumps(sources or [], ensure_ascii=False),
                json.dumps(attachments or [], ensure_ascii=False),
                model,
                expandable_details,
                json.dumps(actions or [], ensure_ascii=False),
                max(1, int(occurrence_count)),
                now,
            ),
        )
        conn.execute("UPDATE chat_threads SET updated_at = ? WHERE thread_id = ?", (now, thread_id))
        counts_rows = conn.execute(
            "SELECT branch_group, COUNT(*) AS cnt FROM chat_messages WHERE thread_id = ? AND branch_group = ? GROUP BY branch_group",
            (thread_id, effective_group),
        ).fetchall()
    bcount = int(counts_rows[0]["cnt"]) if counts_rows else 1
    return {
        "msg_id": msg_id,
        "thread_id": thread_id,
        "role": role,
        "content": final_content,
        "card": card,
        "origin_client_id": origin_client_id,
        "telegram_message_id": telegram_message_id,
        "parent_msg_id": parent_msg_id,
        "branch_group": effective_group,
        "branch_index": branch_index,
        "branch_count": bcount,
        "thought_text": final_thought,
        "tools": tools or [],
        "sources": sources or [],
        "attachments": attachments or [],
        "actions": actions or [],
        "expandable_details": expandable_details,
        "resolved_by": "",
        "occurrence_count": max(1, int(occurrence_count)),
        "feedback": "",
        "model": model,
        "created_at": now,
    }


def list_thread_messages_record(
    db_path: str,
    thread_id: str,
    user_id: str,
    limit: int = 120,
) -> list[dict[str, Any]]:
    """Return ordered messages for a thread with computed branch counts."""
    with open_sync_db(db_path) as conn:
        rows = conn.execute(
            """
            SELECT * FROM chat_messages
            WHERE thread_id = ? AND user_id = ?
            ORDER BY created_at ASC LIMIT ?
            """,
            (thread_id, str(user_id), limit),
        ).fetchall()
        cnt_rows = conn.execute(
            "SELECT branch_group, COUNT(*) AS cnt FROM chat_messages WHERE thread_id = ? AND user_id = ? GROUP BY branch_group",
            (thread_id, str(user_id)),
        ).fetchall()
    branch_counts = {str(r["branch_group"]): int(r["cnt"]) for r in cnt_rows if r["branch_group"]}
    return [_hydrate_message_row(r, branch_counts) for r in rows]


def get_message_record(db_path: str, thread_id: str, user_id: str, msg_id: str) -> dict[str, Any] | None:
    """Fetch a single message owned by user_id inside thread_id."""
    with open_sync_db(db_path) as conn:
        row = conn.execute(
            "SELECT * FROM chat_messages WHERE msg_id = ? AND thread_id = ? AND user_id = ?",
            (msg_id, thread_id, str(user_id)),
        ).fetchone()
        if not row:
            return None
        bgroup = str(row["branch_group"] or row["msg_id"])
        cnt = conn.execute(
            "SELECT COUNT(*) AS cnt FROM chat_messages WHERE thread_id = ? AND branch_group = ?",
            (thread_id, bgroup),
        ).fetchone()
    return _hydrate_message_row(row, {bgroup: int(cnt["cnt"]) if cnt else 1})


def update_message_feedback_record(
    db_path: str,
    thread_id: str,
    user_id: str,
    msg_id: str,
    feedback: str,
) -> dict[str, Any] | None:
    """Update thumbs up/down feedback on a message."""
    clean = feedback if feedback in ("up", "down", "") else ""
    with open_sync_db(db_path) as conn:
        cur = conn.execute(
            "UPDATE chat_messages SET feedback = ? WHERE msg_id = ? AND thread_id = ? AND user_id = ?",
            (clean, msg_id, thread_id, str(user_id)),
        )
        if cur.rowcount == 0:
            return None
    return get_message_record(db_path, thread_id, user_id, msg_id)


def update_message_resolution_record(
    db_path: str,
    thread_id: str,
    user_id: str,
    msg_id: str,
    resolved_by: str,
) -> dict[str, Any] | None:
    """Persist inline button resolution state for cross-client sync."""
    with open_sync_db(db_path) as conn:
        cur = conn.execute(
            "UPDATE chat_messages SET resolved_by = ? WHERE msg_id = ? AND thread_id = ? AND user_id = ?",
            (resolved_by[:120], msg_id, thread_id, str(user_id)),
        )
        if cur.rowcount == 0:
            return None
    return get_message_record(db_path, thread_id, user_id, msg_id)


def filter_threads_by_query(
    db_path: str,
    user_id: str,
    threads: list[dict[str, Any]],
    query: str,
) -> list[dict[str, Any]]:
    """Filter canonical & custom threads by title, specialist_slug, or matching message text."""
    q = query.strip().lower()
    if not q:
        return threads
    pattern = f"%{q}%"
    with open_sync_db(db_path) as conn:
        matched_rows = conn.execute(
            "SELECT DISTINCT thread_id FROM chat_messages WHERE user_id = ? AND LOWER(content) LIKE ?",
            (str(user_id), pattern),
        ).fetchall()
    matched_ids = {str(r["thread_id"]) for r in matched_rows}
    return [
        t
        for t in threads
        if q in str(t.get("title") or "").lower()
        or q in str(t.get("specialist_slug") or "").lower()
        or str(t.get("thread_id") or "") in matched_ids
    ]
