"""Per-user RBAC, Telegram profile persistence, session ownership, and dynamic context engine."""

import json
import logging
import os
import time

from .config import ALLOWED_USER_ID, DATA_DIR
from .users_context import (  # noqa: F401
    TELEGRAM_STAFF_TOPICS,
    build_dynamic_context,
    detect_topic_id,
)

log = logging.getLogger("hub.users")

USERS_FILE = os.path.join(DATA_DIR, "users.json")
SESSIONS_FILE = os.path.join(DATA_DIR, "user_sessions.json")
LOCAL_SESSIONS_FILE = os.path.join(DATA_DIR, "local_chat_sessions.json")

ALLOWED_IDS = [u.strip() for u in ALLOWED_USER_ID.split(",") if u.strip() and not u.strip().startswith("-")]
PRIMARY_OWNER_ID = os.getenv("HUB_OWNER_USER_ID", "").strip() or (ALLOWED_IDS[0] if ALLOWED_IDS else "649657901")
OPERATOR_IDS = {u.strip() for u in os.getenv("HUB_OPERATOR_USER_IDS", "").split(",") if u.strip()}

ROLE_PERMISSIONS: dict[str, dict[str, bool]] = {
    "owner": {
        "view_telemetry": True,
        "view_quota": True,
        "view_mcphub": True,
        "view_all_sessions": True,
        "manage_cron": True,
        "manage_paseo": True,
        "voice_call": True,
        "manage_users": True,
    },
    "operator": {
        "view_telemetry": True,
        "view_quota": True,
        "view_mcphub": True,
        "view_all_sessions": False,
        "manage_cron": False,
        "manage_paseo": True,
        "voice_call": True,
        "manage_users": False,
    },
    "member": {
        "view_telemetry": True,
        "view_quota": False,
        "view_mcphub": False,
        "view_all_sessions": False,
        "manage_cron": False,
        "manage_paseo": False,
        "voice_call": True,
        "manage_users": False,
    },
    "guest": {
        "view_telemetry": False,
        "view_quota": False,
        "view_mcphub": False,
        "view_all_sessions": False,
        "manage_cron": False,
        "manage_paseo": False,
        "voice_call": False,
        "manage_users": False,
    },
}

ROLE_TITLES = {
    "owner": "Lead Architect & System Owner",
    "operator": "Infrastructure & Dev Operator",
    "member": "Authorized Smart Home & AI Member",
    "guest": "Guest Chat User",
}


def _load_json(path: str) -> dict:
    try:
        if os.path.isfile(path):
            with open(path, encoding="utf-8") as f:
                data = json.load(f)
                return data if isinstance(data, dict) else {}
    except Exception:
        return {}
    return {}


def _save_json(path: str, data: dict) -> None:
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2, ensure_ascii=False)
    except Exception as exc:
        log.debug("Failed saving JSON file %s: %s", path, exc)


def default_role(user_id: str) -> str:
    uid = str(user_id).strip()
    if uid == PRIMARY_OWNER_ID:
        return "owner"
    if uid in OPERATOR_IDS:
        return "operator"
    return "member"


def record_user_login(
    user_id: str,
    first_name: str = "",
    username: str = "",
    photo_url: str = "",
) -> dict:
    """Persist or update a Telegram user's profile on login."""
    uid = str(user_id).strip()
    users = _load_json(USERS_FILE)
    existing = users.get(uid, {})
    role = "owner" if uid == PRIMARY_OWNER_ID else (existing.get("role") or default_role(uid))
    fname = (
        first_name.strip()
        or existing.get("first_name")
        or ("Owner" if uid == PRIMARY_OWNER_ID else f"User {uid[-4:]}")
    )
    uname = username.strip() or existing.get("username") or ("FabiSeitz" if uid == PRIMARY_OWNER_ID else "")
    photo = photo_url.strip() or existing.get("photo_url") or ""
    users[uid] = {
        "id": uid,
        "first_name": fname,
        "username": uname,
        "photo_url": photo,
        "role": role,
        "last_seen": time.time(),
        "login_count": int(existing.get("login_count", 0)) + 1,
    }
    _save_json(USERS_FILE, users)
    return get_user_profile(uid)


def get_user_profile(user_id: str) -> dict:
    """Return full enriched user profile with RBAC role and granular permissions."""
    uid = str(user_id).strip()
    stored = _load_json(USERS_FILE).get(uid, {})
    role = "owner" if uid == PRIMARY_OWNER_ID else (stored.get("role") or default_role(uid))
    if role not in ROLE_PERMISSIONS:
        role = "member"
    return {
        "id": uid,
        "first_name": stored.get("first_name") or ("Owner" if uid == PRIMARY_OWNER_ID else f"Operator #{uid[-4:]}"),
        "username": stored.get("username") or ("FabiSeitz" if uid == PRIMARY_OWNER_ID else ""),
        "photo_url": stored.get("photo_url", ""),
        "role": role,
        "role_title": ROLE_TITLES.get(role, "Member"),
        "permissions": ROLE_PERMISSIONS[role],
        "last_seen": stored.get("last_seen"),
    }


def list_all_users() -> list[dict]:
    """List all allowed users enriched with stored profiles and active roles."""
    users = _load_json(USERS_FILE)
    all_ids = list(dict.fromkeys([PRIMARY_OWNER_ID] + ALLOWED_IDS + list(users.keys())))
    return [get_user_profile(uid) for uid in all_ids if uid]


def set_user_role(user_id: str, role: str) -> dict:
    uid = str(user_id).strip()
    if role not in ROLE_PERMISSIONS:
        raise ValueError(f"Invalid role: {role}")
    if uid == PRIMARY_OWNER_ID:
        role = "owner"
    users = _load_json(USERS_FILE)
    cur = users.get(uid, {"id": uid})
    cur["role"] = role
    users[uid] = cur
    _save_json(USERS_FILE, users)
    return get_user_profile(uid)


def has_perm(user_id: str, perm: str) -> bool:
    return bool(get_user_profile(user_id)["permissions"].get(perm, False))


def record_local_session(
    session_id: str,
    user_id: str,
    title: str = "",
    source: str = "web",
    topic_id: int | None = None,
    preview: str = "",
    messages: list[dict] | None = None,
    append_exchange: tuple[str, str] | None = None,
) -> dict:
    """Store or update session metadata in local resilient storage with topic tags."""
    if not session_id:
        return {}
    sid = str(session_id).strip()
    uid = str(user_id).strip()
    sessions = _load_json(LOCAL_SESSIONS_FILE)
    cur = sessions.get(
        sid,
        {
            "id": sid,
            "title": title or f"Chat {sid[:8]}",
            "source": source,
            "user_id": uid,
            "topic_id": topic_id,
            "preview": preview,
            "created_at": time.time(),
            "last_active": time.time(),
            "message_count": 0,
            "messages": [],
        },
    )
    if title:
        cur["title"] = title
    if source:
        cur["source"] = source
    if uid:
        cur["user_id"] = uid
    if topic_id is not None:
        cur["topic_id"] = topic_id
    elif not cur.get("topic_id"):
        cur["topic_id"] = detect_topic_id(f"{cur.get('title', '')} {preview}")
    if preview:
        cur["preview"] = preview[:160]
    cur["last_active"] = time.time()
    if messages is not None:
        cur["messages"] = messages
        cur["message_count"] = len([m for m in messages if m.get("content")])
    elif append_exchange:
        u_txt, a_txt = append_exchange
        cur_msgs = list(cur.get("messages") or [])
        now_ts = int(time.time())
        if u_txt:
            cur_msgs.append({"id": f"u_{now_ts}", "role": "user", "content": u_txt, "timestamp": str(now_ts)})
        if a_txt:
            cur_msgs.append({"id": f"a_{now_ts}", "role": "assistant", "content": a_txt, "timestamp": str(now_ts)})
        cur["messages"] = cur_msgs[-80:]
        cur["message_count"] = len(cur["messages"])
    sessions[sid] = cur
    _save_json(LOCAL_SESSIONS_FILE, sessions)
    bind_session_owner(sid, uid)
    return cur


def get_local_sessions(user_id: str) -> list[dict]:
    """Retrieve locally recorded sessions for the specified user."""
    items = list(_load_json(LOCAL_SESSIONS_FILE).values())
    items.sort(key=lambda x: x.get("last_active", 0), reverse=True)
    return filter_sessions_for_user(items, user_id)


def bind_session_owner(session_id: str, user_id: str) -> None:
    if not session_id or not user_id:
        return
    mapping = _load_json(SESSIONS_FILE)
    mapping[str(session_id)] = str(user_id).strip()
    _save_json(SESSIONS_FILE, mapping)


def filter_sessions_for_user(sessions: list[dict], user_id: str) -> list[dict]:
    """Owners see all sessions; non-owners only see their own Telegram & Hub sessions."""
    uid = str(user_id).strip()
    if has_perm(uid, "view_all_sessions"):
        return sessions
    mapping = _load_json(SESSIONS_FILE)
    return [
        s
        for s in sessions
        if str(s.get("user_id") or "") == uid
        or mapping.get(str(s.get("id", ""))) == uid
        or f":{uid}" in str(s.get("id", ""))
    ]


def can_access_session(session_id: str, user_id: str, session_obj: dict | None = None) -> bool:
    uid = str(user_id).strip()
    if has_perm(uid, "view_all_sessions"):
        return True
    if _load_json(SESSIONS_FILE).get(str(session_id)) == uid or f":{uid}" in str(session_id):
        return True
    return bool(session_obj and str(session_obj.get("user_id") or "") == uid)
