"""Hermes profile state.db scanner and message reader for Hub synchronization."""

from __future__ import annotations

import asyncio
import glob
import logging
import sqlite3
from typing import Any

log = logging.getLogger("hub.hermes_profiles")

STAFF_TOPIC_CONFIG: dict[int, tuple[str, str]] = {
    312249: ("Infra & Ops", "infra-ops"),
    305744: ("Infra & Ops", "infra-ops"),
    305746: ("Code & Architecture", "code-architect"),
    305748: ("Smart Home & Media", "smarthome-media"),
    312250: ("Comms & Office", "comms-office"),
    305750: ("Comms & Office", "comms-office"),
    305752: ("QA & Inspection", "qa-inspector"),
    307357: ("Finance, Contracts & Shopping", "finance-legal"),
    312251: ("Health, Commute & Weather", "health-mobility"),
    307361: ("Devices & Gaming PC", "devices-worker"),
    307363: ("Janitor & Self-Healing", "janitor-sre"),
    312252: ("Assistenz & Diverses", "assistant-general"),
    311642: ("Assistenz & Diverses", "assistant-general"),
}

PROFILE_TO_TOPIC = {
    "infra-ops": (312249, "Infra & Ops"),
    "code-architect": (305746, "Code & Architecture"),
    "smarthome-media": (305748, "Smart Home & Media"),
    "comms-office": (312250, "Comms & Office"),
    "qa-inspector": (305752, "QA & Inspection"),
    "finance-legal": (307357, "Finance, Contracts & Shopping"),
    "health-mobility": (312251, "Health, Commute & Weather"),
    "devices-worker": (307361, "Devices & Gaming PC"),
    "janitor-sre": (307363, "Janitor & Self-Healing"),
    "assistant-general": (312252, "Assistenz & Diverses"),
}

STATE_DB_PATHS = [
    "/opt/docker/stacks/jarvis/data/hermes/state.db",
    "/hermes-data/state.db",
    "/opt/data/state.db",
]
PROFILES_GLOB = [
    "/opt/docker/stacks/jarvis/data/hermes/profiles/*/state.db",
    "/hermes-data/profiles/*/state.db",
    "/opt/data/profiles/*/state.db",
]

# In-memory session to profile and topic cache
SESSION_TO_PROFILE: dict[str, str] = {
    "20261018_050627_83d996a8": "infra-ops",
    "20261016_163453_8f3ca84b": "code-architect",
    "20261026_164411_c092601b": "smarthome-media",
    "20261016_153249_7706a6b5": "comms-office",
    "20261018_043636_4f9f71bc": "qa-inspector",
    "20261020_172104_0343071a": "finance-legal",
    "20261027_045645_a7306893": "devices-worker",
    "20261020_000746_66947201": "janitor-sre",
    "20261027_033827_3015ed7b": "assistant-general",
}

CANONICAL_SESSIONS: dict[str, str] = {
    "312249": "20261018_050627_83d996a8",
    "topic_312249": "20261018_050627_83d996a8",
    "305744": "20261018_050627_83d996a8",
    "topic_305744": "20261018_050627_83d996a8",
    "305746": "20261016_163453_8f3ca84b",
    "topic_305746": "20261016_163453_8f3ca84b",
    "305748": "20261026_164411_c092601b",
    "topic_305748": "20261026_164411_c092601b",
    "312250": "20261016_153249_7706a6b5",
    "topic_312250": "20261016_153249_7706a6b5",
    "305750": "20261016_153249_7706a6b5",
    "topic_305750": "20261016_153249_7706a6b5",
    "305752": "20261018_043636_4f9f71bc",
    "topic_305752": "20261018_043636_4f9f71bc",
    "307357": "20261020_172104_0343071a",
    "topic_307357": "20261020_172104_0343071a",
    "307361": "20261027_045645_a7306893",
    "topic_307361": "20261027_045645_a7306893",
    "307363": "20261020_000746_66947201",
    "topic_307363": "20261020_000746_66947201",
    "312252": "20261027_033827_3015ed7b",
    "topic_312252": "20261027_033827_3015ed7b",
    "311642": "20261027_033827_3015ed7b",
    "topic_311642": "20261027_033827_3015ed7b",
}


def resolve_session_alias(session_id: str) -> str:
    """Resolve a topic ID or alias (e.g. 'topic_305748' or '305748') to its canonical session ID."""
    if not session_id:
        return session_id
    if session_id in CANONICAL_SESSIONS:
        return CANONICAL_SESSIONS[session_id]
    if session_id.startswith("topic_"):
        tid = session_id[6:]
        if tid in CANONICAL_SESSIONS:
            return CANONICAL_SESSIONS[tid]
    return session_id


def get_session_profile(session_id: str) -> str | None:
    """Find which Hermes profile owns the given session ID."""
    if not session_id:
        return None
    resolved = resolve_session_alias(session_id)
    if resolved in SESSION_TO_PROFILE:
        return SESSION_TO_PROFILE[resolved]
    if session_id in SESSION_TO_PROFILE:
        return SESSION_TO_PROFILE[session_id]

    # Check topic id mappings
    cleaned = session_id[6:] if session_id.startswith("topic_") else session_id
    if cleaned.isdigit() and int(cleaned) in STAFF_TOPIC_CONFIG:
        return STAFF_TOPIC_CONFIG[int(cleaned)][1]

    # Fallback: scan candidate state.db files
    for db_path in _candidate_dbs():
        parts = db_path.replace("\\", "/").split("/")
        pname = parts[-2] if len(parts) >= 2 else "hermes"
        if pname not in PROFILE_TO_TOPIC:
            continue
        try:
            with sqlite3.connect(f"file:{db_path}?mode=ro&immutable=1", uri=True) as conn:
                row = conn.execute("SELECT 1 FROM sessions WHERE id = ? LIMIT 1", (resolved,)).fetchone()
                if row:
                    SESSION_TO_PROFILE[resolved] = pname
                    return pname
        except Exception:
            continue
    return None


def _candidate_dbs() -> list[str]:
    dbs = []
    for sdb in STATE_DB_PATHS:
        dbs.extend(glob.glob(sdb))
    for pglob in PROFILES_GLOB:
        dbs.extend(glob.glob(pglob))
    return list(dict.fromkeys(dbs))


async def fetch_specialist_sessions_async() -> list[dict[str, Any]]:
    """Fetch active Telegram specialist sessions from all profiles via Upstream HTTP API."""
    from .upstream import UpstreamError, upstream

    sessions: list[dict[str, Any]] = []
    seen_sids: set[str] = set()

    async def _fetch_profile(pname: str, tid: int, tname: str) -> list[dict[str, Any]]:
        profile_sessions: list[dict[str, Any]] = []
        try:
            data = await upstream.hermes("GET", f"/p/{pname}/api/sessions?source=telegram&limit=3")
            items = data.get("data", [])
            for s in items:
                sid = str(s.get("id"))
                if not sid or sid in seen_sids:
                    continue
                seen_sids.add(sid)
                SESSION_TO_PROFILE[sid] = pname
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
                        "user_id": "649657901",
                    }
                )
        except UpstreamError as err:
            log.debug("Profile %s upstream sessions query error: %s", pname, err)
        return profile_sessions

    tasks = [_fetch_profile(p, t[0], t[1]) for p, t in PROFILE_TO_TOPIC.items()]
    results = await asyncio.gather(*tasks, return_exceptions=True)
    for res in results:
        if isinstance(res, list):
            sessions.extend(res)

    # If some profiles had no active sessions, provide canonical topic fallback entry
    for pname, (tid, tname) in PROFILE_TO_TOPIC.items():
        canonical_sid = CANONICAL_SESSIONS.get(str(tid))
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
                    "user_id": "649657901",
                }
            )

    return sessions


def get_specialist_sessions() -> list[dict[str, Any]]:
    """Sync fallback scanner for Hermes profile state.db instances."""
    sessions = []
    seen_sids = set()
    for db_path in _candidate_dbs():
        parts = db_path.replace("\\", "/").split("/")
        pname = parts[-2] if len(parts) >= 2 else "hermes"
        meta = PROFILE_TO_TOPIC.get(pname)
        if not meta:
            continue
        topic_id, topic_name = meta
        try:
            with sqlite3.connect(f"file:{db_path}?mode=ro&immutable=1", uri=True) as conn:
                cur = conn.cursor()
                rows = cur.execute(
                    "SELECT id, source, session_key, title, started_at, last_activity_at, message_count FROM sessions "
                    "WHERE (source = 'telegram' OR id NOT LIKE 'subagent%') "
                    "ORDER BY COALESCE(last_activity_at, started_at) DESC LIMIT 2"
                ).fetchall()
                for sid, _src, _skey, title, started, last_act, msg_cnt in rows:
                    if sid in seen_sids:
                        continue
                    seen_sids.add(sid)
                    SESSION_TO_PROFILE[sid] = pname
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
                            "user_id": "649657901",
                        }
                    )
            conn.close()
        except Exception as e:
            log.debug("Could not read db %s: %s", db_path, e)
    return sessions


def get_specialist_messages(session_id: str, limit: int = 80) -> list[dict[str, Any]]:
    """Retrieve messages for a session from profile state.db files or root state.db."""
    resolved = resolve_session_alias(session_id)
    for db_path in _candidate_dbs():
        try:
            with sqlite3.connect(f"file:{db_path}?mode=ro&immutable=1", uri=True) as conn:
                cur = conn.cursor()
                rows = cur.execute(
                    "SELECT id, session_id, role, content, timestamp FROM messages "
                    "WHERE session_id = ? AND role IN ('user', 'assistant') "
                    "AND content IS NOT NULL AND content != '' "
                    "ORDER BY id DESC LIMIT ?",
                    (resolved, limit),
                ).fetchall()
            conn.close()
            if rows:
                return [
                    {
                        "id": r[0],
                        "session_id": r[1],
                        "role": r[2],
                        "content": r[3],
                        "timestamp": r[4],
                    }
                    for r in reversed(rows)
                ]
        except Exception as e:
            log.debug("Could not read messages from %s: %s", db_path, e)
            continue
    return []
