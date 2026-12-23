"""SQLite thread CRUD helpers and SSE event stream parsing for telegram_sync."""

from __future__ import annotations

import json
import sqlite3
import time
from collections.abc import AsyncIterator
from typing import Any


def insert_thread_record(
    conn: sqlite3.Connection,
    *,
    tid: str,
    uid: str,
    title: str,
    specialist_slug: str,
    topic_id: int,
    mirror: bool,
    private_only: bool,
) -> dict[str, Any]:
    now = time.time()
    conn.execute(
        """
        INSERT INTO chat_threads
        (thread_id, user_id, title, specialist_slug, telegram_chat_id, telegram_topic_id, hermes_session_id, mirror_to_telegram, private_app_only, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        (
            tid,
            str(uid),
            title,
            specialist_slug,
            str(uid),
            topic_id,
            tid,
            1 if mirror else 0,
            1 if private_only else 0,
            now,
        ),
    )
    row = conn.execute("SELECT * FROM chat_threads WHERE thread_id = ?", (tid,)).fetchone()
    return dict(row)


def update_thread_record(
    conn: sqlite3.Connection,
    *,
    tid: str,
    uid: str,
    title: str,
    mirror: int,
    priv: int,
) -> dict[str, Any] | None:
    conn.execute(
        "UPDATE chat_threads SET title = ?, mirror_to_telegram = ?, private_app_only = ?, updated_at = ? WHERE thread_id = ? AND user_id = ?",
        (title, mirror, priv, time.time(), tid, str(uid)),
    )
    row = conn.execute("SELECT * FROM chat_threads WHERE thread_id = ? AND user_id = ?", (tid, str(uid))).fetchone()
    return dict(row) if row else None


def delete_thread_record(conn: sqlite3.Connection, *, tid: str, uid: str) -> bool:
    cur = conn.execute("DELETE FROM chat_threads WHERE thread_id = ? AND user_id = ?", (tid, str(uid)))
    conn.execute("DELETE FROM chat_messages WHERE thread_id = ?", (tid,))
    return cur.rowcount > 0


async def consume_sse_chat_events(byte_stream: AsyncIterator[bytes]) -> AsyncIterator[tuple[str, dict[str, Any]]]:
    """Parse raw SSE byte stream into typed (thought, tool, artifact, sources, delta) events."""
    buf = ""
    in_think = False
    async for raw in byte_stream:
        buf += raw.decode("utf-8", errors="ignore")
        while "\n" in buf:
            line, buf = buf.split("\n", 1)
            line = line.strip()
            if not line.startswith("data:"):
                continue
            data_str = line[5:].strip()
            if not data_str or data_str == "[DONE]":
                continue
            try:
                obj = json.loads(data_str)
            except ValueError:
                continue
            if not isinstance(obj, dict):
                continue
            if obj.get("tool") or obj.get("tool_call"):
                tool_obj = obj.get("tool") or obj.get("tool_call")
                yield ("tool", tool_obj if isinstance(tool_obj, dict) else {"name": str(tool_obj)})
            if obj.get("sources") and isinstance(obj["sources"], list):
                yield ("sources", {"sources": obj["sources"]})
            if obj.get("artifact") and isinstance(obj["artifact"], dict):
                yield ("artifact", obj["artifact"])
            if obj.get("thought"):
                yield ("thought", {"delta": str(obj["thought"])})
            delta = obj.get("delta") or ""
            if delta:
                text = str(delta)
                if "<think>" in text:
                    in_think = True
                    text = text.replace("<think>", "")
                if "</think>" in text:
                    before, after = text.split("</think>", 1)
                    if before:
                        yield ("thought", {"delta": before})
                    in_think = False
                    if after:
                        yield ("delta", {"delta": after})
                    continue
                yield ("thought" if in_think else "delta", {"delta": text})
