"""Hermes profile state.db scanner and message reader (env/YAML topic binding, zero personal IDs)."""

from __future__ import annotations

import asyncio
import glob
import logging
import os
import sqlite3
from typing import Any

from .users_context import get_canonical_topics

log = logging.getLogger("hub.hermes_profiles")

STATE_DB_PATHS = [
    "/hermes-data/state.db",
    "/opt/data/state.db",
]
PROFILES_GLOB = [
    "/hermes-data/profiles/*/state.db",
    "/opt/data/profiles/*/state.db",
]

SESSION_TO_PROFILE: dict[str, str] = {}
CANONICAL_SESSIONS: dict[str, str] = {}


def _owner_user_id() -> str:
    raw = os.getenv("HUB_OWNER_USER_ID") or os.getenv("TELEGRAM_ALLOWED_USER_ID") or ""
    return raw.split(",")[0].strip()


def _topic_maps() -> tuple[dict[int, tuple[str, str]], dict[str, tuple[int, str]]]:
    staff_map: dict[int, tuple[str, str]] = {}
    profile_map: dict[str, tuple[int, str]] = {}
    for entry in get_canonical_topics():
        tid = int(entry.get("telegram_topic_id") or 0)
        title = str(entry.get("title") or entry.get("slug") or "")
        agent_key = str(entry.get("agent_key") or "")
        if tid > 0:
            staff_map[tid] = (title, agent_key)
        if agent_key:
            profile_map[agent_key] = (tid, title)
    return staff_map, profile_map


STAFF_TOPIC_CONFIG, PROFILE_TO_TOPIC = _topic_maps()


def resolve_session_alias(session_id: str) -> str:
    """Resolve a topic ID, slug, or alias (e.g. 'topic_infra') to its canonical session ID."""
    if not session_id:
        return session_id
    if session_id in CANONICAL_SESSIONS:
        return CANONICAL_SESSIONS[session_id]
    if session_id.startswith("topic_"):
        key = session_id[6:]
        if key in CANONICAL_SESSIONS:
            return CANONICAL_SESSIONS[key]
    return session_id


def get_session_profile(session_id: str) -> str | None:
    """Find which Hermes profile owns the given session ID."""
    if not session_id:
        return None
    staff_map, profile_map = _topic_maps()
    resolved = resolve_session_alias(session_id)
    if resolved in SESSION_TO_PROFILE:
        return SESSION_TO_PROFILE[resolved]
    if session_id in SESSION_TO_PROFILE:
        return SESSION_TO_PROFILE[session_id]

    cleaned = session_id.removeprefix("topic_")
    if cleaned.isdigit() and int(cleaned) in staff_map:
        return staff_map[int(cleaned)][1]
    for entry in get_canonical_topics():
        if cleaned in (entry["slug"], entry["agent_key"]):
            return str(entry["agent_key"])

    for db_path in _candidate_dbs():
        parts = db_path.replace("\\", "/").split("/")
        pname = parts[-2] if len(parts) >= 2 else "hermes"
        if pname not in profile_map:
            continue
        try:
            with sqlite3.connect(f"file:{db_path}?mode=ro&immutable=1", uri=True) as conn:
                row = conn.execute("SELECT 1 FROM sessions WHERE id = ? LIMIT 1", (resolved,)).fetchone()
                if row:
                    SESSION_TO_PROFILE[resolved] = pname
                    return pname
        except Exception as exc:
            log.debug("Profile scan failed for %s: %s", db_path, exc)
    return None


def _candidate_dbs() -> list[str]:
    dbs: list[str] = []
    for sdb in STATE_DB_PATHS:
        dbs.extend(glob.glob(sdb))
    for pglob in PROFILES_GLOB:
        dbs.extend(glob.glob(pglob))
    return list(dict.fromkeys(dbs))


async def fetch_specialist_sessions_async() -> list[dict[str, Any]]:
    """Fetch active Telegram specialist sessions from all profiles via Upstream HTTP API."""
    from .upstream import UpstreamError, upstream

    _, profile_map = _topic_maps()
    owner_uid = _owner_user_id()
    sessions: list[dict[str, Any]] = []
    seen_sids: set[str] = set()

    async def _fetch_profile(pname: str, tid: int, tname: str) -> list[dict[str, Any]]:
        profile_sessions: list[dict[str, Any]] = []
        try:
            data = await upstream.hermes("GET", f"/p/{pname}/api/sessions?source=telegram&limit=3")
            for s in data.get("data", []):
                sid = str(s.get("id"))
                if not sid or sid in seen_sids:
                    continue
                seen_sids.add(sid)
                SESSION_TO_PROFILE[sid] = pname
                if tid > 0:
                    CANONICAL_SESSIONS[str(tid)] = sid
                    CANONICAL_SESSIONS[f"topic_{tid}"] = sid
                profile_sessions.append(
                    {
                        "id": sid,
                        "title": f"Telegram · {tname}",
                        "source": "telegram",
                        "topic_id": tid,
                        "profile": pname,
                        "preview": s.get("preview") or "",
                        "message_count": s.get("message_count", 0),
                        "last_active": s.get("last_active") or s.get("started_at") or 0.0,
                        "user_id": owner_uid,
                    }
                )
        except UpstreamError as err:
            log.debug("Profile %s upstream sessions query error: %s", pname, err)
        return profile_sessions

    results = await asyncio.gather(*[_fetch_profile(p, t[0], t[1]) for p, t in profile_map.items()], return_exceptions=True)
    for res in results:
        if isinstance(res, list):
            sessions.extend(res)

    for pname, (tid, tname) in profile_map.items():
        canonical_sid = CANONICAL_SESSIONS.get(str(tid)) if tid > 0 else None
        if canonical_sid and canonical_sid not in seen_sids:
            seen_sids.add(canonical_sid)
            sessions.append(
                {
                    "id": canonical_sid,
                    "title": f"Telegram · {tname}",
                    "source": "telegram",
                    "topic_id": tid,
                    "profile": pname,
                    "preview": "",
                    "message_count": 0,
                    "last_active": 0.0,
                    "user_id": owner_uid,
                }
            )
    return sessions


def get_specialist_sessions() -> list[dict[str, Any]]:
    """Sync fallback scanner for Hermes profile state.db instances."""
    _, profile_map = _topic_maps()
    owner_uid = _owner_user_id()
    sessions: list[dict[str, Any]] = []
    seen_sids: set[str] = set()
    for db_path in _candidate_dbs():
        parts = db_path.replace("\\", "/").split("/")
        pname = parts[-2] if len(parts) >= 2 else "hermes"
        meta = profile_map.get(pname)
        if not meta:
            continue
        topic_id, topic_name = meta
        try:
            with sqlite3.connect(f"file:{db_path}?mode=ro&immutable=1", uri=True) as conn:
                rows = conn.execute(
                    "SELECT id, source, session_key, title, started_at, last_activity_at, message_count FROM sessions "
                    "WHERE (source = 'telegram' OR id NOT LIKE 'subagent%') "
                    "ORDER BY COALESCE(last_activity_at, started_at) DESC LIMIT 2"
                ).fetchall()
                for sid, _src, _skey, _title, started, last_act, msg_cnt in rows:
                    if sid in seen_sids:
                        continue
                    seen_sids.add(sid)
                    SESSION_TO_PROFILE[sid] = pname
                    if topic_id > 0:
                        CANONICAL_SESSIONS[str(topic_id)] = sid
                        CANONICAL_SESSIONS[f"topic_{topic_id}"] = sid
                    sessions.append(
                        {
                            "id": sid,
                            "title": f"Telegram · {topic_name}",
                            "source": "telegram",
                            "topic_id": topic_id,
                            "profile": pname,
                            "preview": "",
                            "message_count": msg_cnt or 0,
                            "last_active": last_act or started or 0.0,
                            "user_id": owner_uid,
                        }
                    )
        except Exception as exc:
            log.debug("Could not read db %s: %s", db_path, exc)
    return sessions


def get_specialist_messages(session_id: str, limit: int = 80) -> list[dict[str, Any]]:
    """Retrieve messages for a session from profile state.db files or root state.db."""
    resolved = resolve_session_alias(session_id)
    for db_path in _candidate_dbs():
        try:
            with sqlite3.connect(f"file:{db_path}?mode=ro&immutable=1", uri=True) as conn:
                rows = conn.execute(
                    "SELECT id, session_id, role, content, timestamp FROM messages "
                    "WHERE session_id = ? AND role IN ('user', 'assistant') "
                    "AND content IS NOT NULL AND content != '' "
                    "ORDER BY id DESC LIMIT ?",
                    (resolved, limit),
                ).fetchall()
            if rows:
                return [
                    {"id": r[0], "session_id": r[1], "role": r[2], "content": r[3], "timestamp": r[4]}
                    for r in reversed(rows)
                ]
        except Exception as exc:
            log.debug("Could not read messages from %s: %s", db_path, exc)
    return []
