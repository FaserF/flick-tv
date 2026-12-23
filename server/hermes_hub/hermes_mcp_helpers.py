"""Filesystem, Telegram history, skills, and cron helpers for Hermes Gemini MCP."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import re
from pathlib import Path
from typing import Any

from . import config as cfg
from .hermes_profiles import (
    PROFILE_TO_TOPIC,
    STAFF_TOPIC_CONFIG,
    get_specialist_messages,
    resolve_session_alias,
)
from .pg_state import get_pg_pool
from .telegram_sync_db import open_sync_db
from .upstream import UpstreamError, upstream

log = logging.getLogger("hub.hermes_mcp_helpers")

HERMES_DATA_CANDIDATES: tuple[str, ...] = (
    "/hermes-data",
    "/opt/docker/stacks/jarvis/data/hermes",
    "/opt/data",
)
_SKILL_NAME_RE = re.compile(r"^[A-Za-z0-9._-]+$")


def resolve_hermes_data_dir() -> Path | None:
    """Locate the mounted or local Hermes data directory."""
    env_dir = os.getenv("HERMES_DATA_DIR", "").strip()
    candidates = ([env_dir] if env_dir else []) + list(HERMES_DATA_CANDIDATES)
    for cand in candidates:
        p = Path(cand)
        if p.is_dir():
            return p
    return None


def _safe_join(base: Path, rel_path: str) -> Path:
    if not rel_path or rel_path.startswith(("/", "\\")) or ".." in Path(rel_path).parts:
        raise ValueError("Invalid relative path")
    target = (base / rel_path).resolve()
    if not target.is_relative_to(base.resolve()):
        raise ValueError("Path escapes Hermes data root")
    return target


def read_hermes_doc(rel_path: str, max_chars: int = 8000) -> str:
    """Read a canonical Hermes markdown/config file safely with fallback locations."""
    base = resolve_hermes_data_dir()
    if base is None:
        return ""
    candidates = [rel_path]
    if rel_path == "MEMORY.md":
        candidates.append("memories/MEMORY.md")
    elif rel_path == "USER.md":
        candidates.insert(0, "memories/USER.md")

    for cand in candidates:
        try:
            target = _safe_join(base, cand)
            if target.is_file():
                txt = target.read_text(encoding="utf-8", errors="ignore").strip()
                return txt[:max_chars] if max_chars > 0 else txt
        except (OSError, ValueError) as exc:
            log.debug("Failed reading %s: %s", cand, exc)
    return ""


def _extract_skill_description(content: str) -> str:
    lines = content.splitlines()
    if lines and lines[0].strip() == "---":
        for ln in lines[1:25]:
            s = ln.strip()
            if s == "---":
                break
            if s.lower().startswith("description:"):
                return s.split(":", 1)[1].strip().strip("\"'")[:220]
    for ln in lines[:15]:
        s = ln.strip().lstrip("#").strip()
        if s and s != "---":
            return s[:220]
    return ""


def list_hermes_skills() -> list[dict[str, str]]:
    """Enumerate installed Hermes skills without leaking internal paths."""
    base = resolve_hermes_data_dir()
    if base is None:
        return []
    skills_dir = base / "skills"
    if not skills_dir.is_dir():
        return []

    items: list[dict[str, str]] = []
    try:
        for entry in sorted(skills_dir.iterdir(), key=lambda p: p.name.lower()):
            if entry.name.startswith("."):
                continue
            if entry.is_dir():
                skill_md = entry / "SKILL.md"
                if skill_md.is_file():
                    raw = skill_md.read_text(encoding="utf-8", errors="ignore")[:2048]
                    items.append({"name": entry.name, "description": _extract_skill_description(raw), "type": "dir"})
            elif entry.is_file() and entry.suffix.lower() == ".md":
                raw = entry.read_text(encoding="utf-8", errors="ignore")[:2048]
                items.append({"name": entry.stem, "description": _extract_skill_description(raw), "type": "file"})
    except OSError as exc:
        log.warning("Failed listing skills: %s", exc)
    return items


def read_hermes_skill(name: str, max_chars: int = 12000) -> dict[str, Any]:
    """Read a single Hermes skill by validated name (rejects path traversal)."""
    clean = (name or "").strip()
    if not clean or not _SKILL_NAME_RE.fullmatch(clean) or ".." in clean or clean.startswith("."):
        raise ValueError("Invalid skill name")
    base = resolve_hermes_data_dir()
    if base is None:
        raise FileNotFoundError("Hermes data directory unavailable")
    skills_dir = (base / "skills").resolve()
    if not skills_dir.is_dir():
        raise FileNotFoundError("Skills directory missing")

    stem = clean[:-3] if clean.lower().endswith(".md") else clean
    for cand in (skills_dir / stem / "SKILL.md", skills_dir / f"{stem}.md", skills_dir / clean):
        resolved = cand.resolve()
        if not resolved.is_relative_to(skills_dir):
            raise ValueError("Invalid skill path")
        if resolved.is_file():
            content = resolved.read_text(encoding="utf-8", errors="ignore")
            return {"name": stem, "content": content[:max_chars], "truncated": len(content) > max_chars}
    raise FileNotFoundError(f"Skill '{clean}' not found")


def resolve_topic_meta(topic: str = "") -> tuple[int, str, str]:
    """Resolve slug, topic_id, or 'main' into (topic_id, profile_name, display_name)."""
    raw = (topic or "").strip().lower()
    if not raw or raw in ("main", "0", "dm", "hermes"):
        return 0, "", "Hermes Main"
    cleaned = raw[6:] if raw.startswith("topic_") else raw
    if cleaned.isdigit():
        tid = int(cleaned)
        if tid in STAFF_TOPIC_CONFIG:
            title, prof = STAFF_TOPIC_CONFIG[tid]
            return tid, prof, title
        return tid, "", f"Topic {tid}"
    if raw in PROFILE_TO_TOPIC:
        tid, title = PROFILE_TO_TOPIC[raw]
        return tid, raw, title
    for prof, (tid, title) in PROFILE_TO_TOPIC.items():
        if raw in title.lower():
            return tid, prof, title
    return 0, raw, raw


async def read_telegram_history(topic: str = "", query: str = "", limit: int = 20) -> list[dict[str, Any]]:
    """Aggregate recent Telegram messages across hub_sync.db, Hermes sessions, and PG18 log."""
    lim = max(1, min(int(limit or 20), 60))
    tid, profile, _ = resolve_topic_meta(topic)
    q_low = (query or "").strip().lower()
    collected: list[dict[str, Any]] = []

    # 1. hub_sync.db messages
    sync_db = os.path.join(os.getenv("DATA_DIR") or cfg.DATA_DIR, "hub_sync.db")
    if os.path.isfile(sync_db):

        def _read_sync() -> list[dict[str, Any]]:
            with open_sync_db(sync_db) as conn:
                if tid > 0:
                    rows = conn.execute(
                        """
                        SELECT m.role, m.content, m.created_at, t.title, t.telegram_topic_id
                        FROM chat_messages m
                        JOIN chat_threads t ON t.thread_id = m.thread_id
                        WHERE t.telegram_topic_id = ?
                        ORDER BY m.created_at DESC LIMIT ?
                        """,
                        (tid, lim * 2),
                    ).fetchall()
                else:
                    rows = conn.execute(
                        """
                        SELECT m.role, m.content, m.created_at, t.title, t.telegram_topic_id
                        FROM chat_messages m
                        JOIN chat_threads t ON t.thread_id = m.thread_id
                        ORDER BY m.created_at DESC LIMIT ?
                        """,
                        (lim * 2,),
                    ).fetchall()
                return [
                    {
                        "source": "hub_sync",
                        "role": r["role"],
                        "topic_id": r["telegram_topic_id"],
                        "topic": r["title"],
                        "content": str(r["content"] or "")[:800],
                        "ts": r["created_at"],
                    }
                    for r in rows
                ]

        try:
            collected.extend(await asyncio.to_thread(_read_sync))
        except Exception as exc:
            log.debug("hub_sync history read skipped: %s", exc)

    # 2. Hermes upstream API (profile or main Telegram session)
    if upstream.http is not None:
        try:
            prefix = f"/p/{profile}" if profile else ""
            sdata = await upstream.hermes("GET", f"{prefix}/api/sessions?source=telegram&limit=2")
            sessions = sdata.get("data", []) if isinstance(sdata, dict) else []
            for s in sessions[:2]:
                sid = str(s.get("id") or "")
                if not sid:
                    continue
                mdata = await upstream.hermes("GET", f"{prefix}/api/sessions/{sid}/messages?limit={lim}&order=latest")
                for m in mdata.get("data", []) if isinstance(mdata, dict) else []:
                    if m.get("role") in ("user", "assistant") and m.get("content"):
                        collected.append(
                            {
                                "source": f"hermes:{profile or 'main'}",
                                "role": m["role"],
                                "topic_id": tid,
                                "content": str(m["content"])[:800],
                                "ts": m.get("timestamp") or 0,
                            }
                        )
        except UpstreamError as exc:
            log.debug("Hermes Telegram session read skipped: %s", exc)

    # 3. PG18 telegram_messages_log fallback/supplement
    pool = get_pg_pool()
    if pool is not None:
        try:
            async with pool.acquire() as conn:
                if tid > 0:
                    rows = await conn.fetch(
                        """
                        SELECT sender, text, epoch, thread_id, date_iso
                        FROM telegram_messages_log
                        WHERE thread_id = $1 AND ($2 = '' OR text ILIKE $3)
                        ORDER BY epoch DESC LIMIT $4
                        """,
                        str(tid),
                        q_low,
                        f"%{q_low}%",
                        lim,
                    )
                else:
                    rows = await conn.fetch(
                        """
                        SELECT sender, text, epoch, thread_id, date_iso
                        FROM telegram_messages_log
                        WHERE ($1 = '' OR text ILIKE $2)
                        ORDER BY epoch DESC LIMIT $3
                        """,
                        q_low,
                        f"%{q_low}%",
                        lim,
                    )
                for r in rows:
                    collected.append(
                        {
                            "source": "telegram_log",
                            "role": r["sender"] or "telegram",
                            "topic_id": r["thread_id"],
                            "content": str(r["text"] or "")[:800],
                            "ts": r["epoch"] or 0,
                            "date": r["date_iso"] or "",
                        }
                    )
        except Exception as exc:
            log.debug("PG18 telegram_messages_log query skipped: %s", exc)

    # 4. Direct sqlite fallback (primarily for tests / local state.db)
    if not collected and tid > 0:
        sid = resolve_session_alias(str(tid))
        for m in await asyncio.to_thread(get_specialist_messages, sid, lim):
            collected.append(
                {
                    "source": "state_db",
                    "role": m.get("role", "assistant"),
                    "topic_id": tid,
                    "content": str(m.get("content") or "")[:800],
                    "ts": m.get("timestamp") or 0,
                }
            )

    seen: set[str] = set()
    filtered: list[dict[str, Any]] = []
    for item in collected:
        txt = str(item.get("content") or "").strip()
        if not txt or (q_low and q_low not in txt.lower()):
            continue
        sig = f"{item.get('role')}:{txt[:100]}"
        if sig in seen:
            continue
        seen.add(sig)
        filtered.append(item)

    filtered.sort(
        key=lambda x: float(x.get("ts") or 0) if str(x.get("ts") or "").replace(".", "", 1).isdigit() else 0.0
    )
    return filtered[-lim:]


def read_cron_jobs_fallback() -> list[dict[str, Any]]:
    """Read cron jobs from jobs.json when Hermes HTTP API is unreachable."""
    base = resolve_hermes_data_dir()
    if base is None:
        return []
    jobs_file = base / "cron" / "jobs.json"
    if not jobs_file.is_file():
        return []
    try:
        raw = json.loads(jobs_file.read_text(encoding="utf-8", errors="ignore"))
        if isinstance(raw, list):
            return raw
        if isinstance(raw, dict):
            return list(raw.get("jobs") or raw.values())
    except (OSError, ValueError) as exc:
        log.debug("Cron fallback read failed: %s", exc)
    return []
