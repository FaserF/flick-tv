"""Cryptographic per-device tokens, QR/code pairing, and optional local user auth."""

from __future__ import annotations

import hashlib
import hmac
import logging
import os
import secrets
import time
from typing import Any

from aiohttp import web

from .config import DATA_DIR, PUBLIC_URL, SESSION_SECRET
from .pg_state import read_namespace_map, register_state_file, write_namespace_map

log = logging.getLogger("hub.pairing")
pairing_routes = web.RouteTableDef()

PAIRED_DEVICES_FILE = os.path.join(DATA_DIR, "paired_devices.json")
LOCAL_USERS_FILE = os.path.join(DATA_DIR, "local_users.json")
register_state_file("paired_devices", PAIRED_DEVICES_FILE)
register_state_file("local_users", LOCAL_USERS_FILE)
PAIRING_TTL_SECONDS = 120

# In-memory short-lived pairing challenges: code -> challenge dict
_PAIRING_CHALLENGES: dict[str, dict[str, Any]] = {}


def _hash_secret(raw: str) -> str:
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


def _load_json_dict(path: str) -> dict[str, Any]:
    ns = "local_users" if path == LOCAL_USERS_FILE else "paired_devices"
    return read_namespace_map(ns, path)


def _save_json_dict(path: str, data: dict[str, Any]) -> None:
    ns = "local_users" if path == LOCAL_USERS_FILE else "paired_devices"
    write_namespace_map(ns, path, data)


def _prune_challenges() -> None:
    now = time.time()
    expired = [k for k, v in _PAIRING_CHALLENGES.items() if now > float(v.get("expires_at", 0))]
    for k in expired:
        _PAIRING_CHALLENGES.pop(k, None)


def create_pairing_challenge(
    user_id: str,
    target_name: str = "",
    hub_url: str = "",
) -> dict[str, Any]:
    """Generate a single-use 6-digit code + signed pairing token for QR device onboarding."""
    _prune_challenges()
    code = f"{secrets.randbelow(900000) + 100000}"
    pair_token = secrets.token_urlsafe(24)
    now = int(time.time())
    expires_at = now + PAIRING_TTL_SECONDS
    sig = hmac.new(SESSION_SECRET, f"{code}:{pair_token}:{user_id}:{expires_at}".encode(), hashlib.sha256).hexdigest()[
        :16
    ]

    record = {
        "code": code,
        "pair_token": pair_token,
        "user_id": str(user_id),
        "target_name": target_name.strip()[:64],
        "expires_at": expires_at,
        "sig": sig,
    }
    _PAIRING_CHALLENGES[code] = record
    base_url = (hub_url or PUBLIC_URL).rstrip("/")
    qr_uri = f"hermes://pair?hub={base_url}&code={code}&token={pair_token}&sig={sig}"
    return {
        "ok": True,
        "code": code,
        "pair_token": pair_token,
        "sig": sig,
        "expires_in": PAIRING_TTL_SECONDS,
        "expires_at": expires_at,
        "qr_uri": qr_uri,
    }


def claim_pairing_challenge(
    code: str,
    pair_token: str,
    device_id: str,
    device_name: str = "",
    platform: str = "unknown",
    sig: str = "",
) -> dict[str, Any] | None:
    """Verify challenge and issue a cryptographic per-device Bearer token."""
    _prune_challenges()
    clean_code = str(code or "").strip()
    challenge = _PAIRING_CHALLENGES.get(clean_code)
    if not challenge:
        return None
    if time.time() > float(challenge["expires_at"]):
        _PAIRING_CHALLENGES.pop(clean_code, None)
        return None
    if not hmac.compare_digest(str(pair_token or ""), str(challenge["pair_token"])):
        return None
    if sig and not hmac.compare_digest(str(sig), str(challenge["sig"])):
        return None

    # Consume single-use challenge
    _PAIRING_CHALLENGES.pop(clean_code, None)

    clean_dev_id = "".join(c for c in str(device_id or "").strip().lower() if c.isalnum() or c in "-_.")[:80]
    if not clean_dev_id:
        clean_dev_id = f"dev_{secrets.token_hex(4)}"

    raw_device_token = f"hdev_{secrets.token_urlsafe(32)}"
    token_hash = _hash_secret(raw_device_token)
    user_id = str(challenge["user_id"])
    now = int(time.time())

    store = _load_json_dict(PAIRED_DEVICES_FILE)
    store[clean_dev_id] = {
        "device_id": clean_dev_id,
        "user_id": user_id,
        "device_name": (device_name or challenge.get("target_name") or clean_dev_id)[:80],
        "platform": str(platform or "unknown")[:32],
        "token_hash": token_hash,
        "created_at": now,
        "last_seen": now,
        "revoked": False,
    }
    _save_json_dict(PAIRED_DEVICES_FILE, store)

    return {
        "ok": True,
        "device_id": clean_dev_id,
        "user_id": user_id,
        "device_token": raw_device_token,
        "device_name": store[clean_dev_id]["device_name"],
        "platform": store[clean_dev_id]["platform"],
    }


def verify_device_token(raw_token: str) -> dict[str, Any] | None:
    """Validate a per-device Bearer token and return device identity record if active."""
    if not raw_token or not raw_token.startswith("hdev_"):
        return None
    token_hash = _hash_secret(raw_token.strip())
    store = _load_json_dict(PAIRED_DEVICES_FILE)
    for dev_id, rec in store.items():
        if not isinstance(rec, dict) or rec.get("revoked"):
            continue
        stored_hash = str(rec.get("token_hash") or "")
        if stored_hash and hmac.compare_digest(token_hash, stored_hash):
            return {
                "device_id": dev_id,
                "user_id": str(rec.get("user_id") or ""),
                "platform": str(rec.get("platform") or "unknown"),
                "device_name": str(rec.get("device_name") or dev_id),
            }
    return None


def list_paired_devices(user_id: str, include_all: bool = False) -> list[dict[str, Any]]:
    """Return non-secret metadata of paired devices owned by user_id (or all if hub owner)."""
    store = _load_json_dict(PAIRED_DEVICES_FILE)
    out: list[dict[str, Any]] = []
    for rec in store.values():
        if not isinstance(rec, dict):
            continue
        if not include_all and str(rec.get("user_id")) != str(user_id):
            continue
        out.append(
            {
                "device_id": rec.get("device_id"),
                "user_id": rec.get("user_id"),
                "device_name": rec.get("device_name"),
                "platform": rec.get("platform"),
                "created_at": rec.get("created_at"),
                "last_seen": rec.get("last_seen"),
                "revoked": bool(rec.get("revoked")),
            }
        )
    return out


def revoke_paired_device(device_id: str, actor_user_id: str, is_admin: bool = False) -> bool:
    """Revoke a paired device token immediately."""
    store = _load_json_dict(PAIRED_DEVICES_FILE)
    rec = store.get(device_id)
    if not isinstance(rec, dict):
        return False
    if not is_admin and str(rec.get("user_id")) != str(actor_user_id):
        raise PermissionError("Cannot revoke another user's device")
    rec["revoked"] = True
    rec["revoked_at"] = int(time.time())
    _save_json_dict(PAIRED_DEVICES_FILE, store)
    return True


def _verify_password(password: str, salt_hex: str, expected_hash: str) -> bool:
    dk = hashlib.scrypt(password.encode("utf-8"), salt=bytes.fromhex(salt_hex), n=16384, r=8, p=1)
    return hmac.compare_digest(dk.hex(), expected_hash)


def create_local_user(username: str, password: str, display_name: str = "") -> dict[str, Any]:
    """Register a local friend/self-hosted account when ENABLE_LOCAL_AUTH is active."""
    clean_user = "".join(c for c in username.strip().lower() if c.isalnum() or c in "._-")[:40]
    if len(clean_user) < 3 or len(password) < 8:
        raise ValueError("Username >= 3 chars and password >= 8 chars required")
    users = _load_json_dict(LOCAL_USERS_FILE)
    if clean_user in users:
        raise ValueError("Username already exists")
    salt = secrets.token_bytes(16)
    pw_hash = hashlib.scrypt(password.encode("utf-8"), salt=salt, n=16384, r=8, p=1).hex()
    uid = f"local_{clean_user}"
    users[clean_user] = {
        "user_id": uid,
        "username": clean_user,
        "display_name": (display_name or clean_user)[:64],
        "salt": salt.hex(),
        "password_hash": pw_hash,
        "created_at": int(time.time()),
    }
    _save_json_dict(LOCAL_USERS_FILE, users)
    return {"user_id": uid, "username": clean_user, "display_name": users[clean_user]["display_name"]}


def authenticate_local_user(username: str, password: str) -> dict[str, Any] | None:
    users = _load_json_dict(LOCAL_USERS_FILE)
    rec = users.get(username.strip().lower())
    if not isinstance(rec, dict):
        return None
    if _verify_password(password, str(rec.get("salt", "")), str(rec.get("password_hash", ""))):
        return {"user_id": rec["user_id"], "username": rec["username"], "display_name": rec.get("display_name", "")}
    return None


@pairing_routes.post("/api/v1/pairing/create")
async def api_pairing_create(request: web.Request) -> web.Response:
    from .auth import request_user

    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json() if request.can_read_body else {}
    except (ValueError, TypeError):
        body = {}
    target_name = str(body.get("target_name") or "") if isinstance(body, dict) else ""
    hub_url = str(body.get("hub_url") or "") if isinstance(body, dict) else ""
    return web.json_response(create_pairing_challenge(uid, target_name=target_name, hub_url=hub_url))


@pairing_routes.post("/api/v1/pairing/claim")
async def api_pairing_claim(request: web.Request) -> web.Response:
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "invalid payload"}, status=400)
    res = claim_pairing_challenge(
        code=str(body.get("code") or ""),
        pair_token=str(body.get("pair_token") or body.get("token") or ""),
        device_id=str(body.get("device_id") or ""),
        device_name=str(body.get("device_name") or ""),
        platform=str(body.get("platform") or "unknown"),
        sig=str(body.get("sig") or ""),
    )
    if not res:
        return web.json_response({"error": "invalid or expired pairing code"}, status=401)
    return web.json_response(res)


@pairing_routes.get("/api/v1/pairing/devices")
async def api_pairing_devices(request: web.Request) -> web.Response:
    from .auth import request_user
    from .users import has_perm

    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    is_admin = has_perm(uid, "manage_users")
    return web.json_response({"ok": True, "devices": list_paired_devices(uid, include_all=is_admin)})


@pairing_routes.post("/api/v1/pairing/revoke")
async def api_pairing_revoke(request: web.Request) -> web.Response:
    from .auth import request_user
    from .users import has_perm

    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    dev_id = str(body.get("device_id") or "").strip()
    if not dev_id:
        return web.json_response({"error": "device_id required"}, status=400)
    try:
        ok = revoke_paired_device(dev_id, uid, is_admin=has_perm(uid, "manage_users"))
    except PermissionError:
        return web.json_response({"error": "forbidden"}, status=403)
    if not ok:
        return web.json_response({"error": "device not found"}, status=404)
    from .live_sync import disconnect_device_sockets

    closed = await disconnect_device_sockets(dev_id)
    return web.json_response({"ok": True, "revoked_device_id": dev_id, "closed_sockets": closed})


@pairing_routes.post("/api/v1/auth/local/register")
async def api_local_register(request: web.Request) -> web.Response:
    from .auth import make_session, set_session_cookie
    from .instance_config import load_instance_config

    if not load_instance_config().get("allow_local_auth"):
        return web.json_response({"error": "local auth disabled"}, status=403)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    try:
        user = create_local_user(
            username=str(body.get("username") or ""),
            password=str(body.get("password") or ""),
            display_name=str(body.get("display_name") or ""),
        )
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)
    token = make_session(user["user_id"])
    resp = web.json_response({"ok": True, "user": user, "token": token})
    set_session_cookie(resp, user["user_id"], request)
    return resp


@pairing_routes.post("/api/v1/auth/local/login")
async def api_local_login(request: web.Request) -> web.Response:
    from .auth import make_session, set_session_cookie
    from .instance_config import load_instance_config

    if not load_instance_config().get("allow_local_auth"):
        return web.json_response({"error": "local auth disabled"}, status=403)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    user = authenticate_local_user(str(body.get("username") or ""), str(body.get("password") or ""))
    if not user:
        return web.json_response({"error": "invalid credentials"}, status=401)
    token = make_session(user["user_id"])
    resp = web.json_response({"ok": True, "user": user, "token": token})
    set_session_cookie(resp, user["user_id"], request)
    return resp


_TV_PAIRING_CODES: dict[str, dict[str, Any]] = {}


async def tv_create_code(request: web.Request) -> web.Response:
    """Generate a 6-digit PIN code for Android TV login."""
    clean_cutoff = time.time() - 600
    expired = [k for k, v in _TV_PAIRING_CODES.items() if float(v.get("created_at", 0)) < clean_cutoff]
    for k in expired:
        _TV_PAIRING_CODES.pop(k, None)

    code = f"{secrets.randbelow(900000) + 100000}"
    dev_id = str(request.query.get("device_id") or "android-tv").strip()
    _TV_PAIRING_CODES[code] = {"created_at": time.time(), "approved": False, "user_id": None, "device_id": dev_id}
    host_hdr = request.headers.get("Host", "").strip()
    proto = request.headers.get("X-Forwarded-Proto", request.scheme or "https")
    base_url = f"{proto}://{host_hdr}" if host_hdr else PUBLIC_URL
    return web.json_response({"ok": True, "code": code, "pair_url": f"{base_url}/?pair={code}", "expires_in": 600})


async def tv_approve_code(request: web.Request) -> web.Response:
    """Approve a TV 6-digit PIN code from an authenticated user."""
    from .auth import request_user

    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json() if request.can_read_body else {}
        if not isinstance(body, dict):
            body = {}
    except (ValueError, TypeError):
        body = {}
    code = str(body.get("code") or request.query.get("code") or "").strip()
    entry = _TV_PAIRING_CODES.get(code)
    if not entry or time.time() - float(entry.get("created_at", 0)) > 600:
        return web.json_response({"error": "invalid or expired code"}, status=400)
    entry["approved"] = True
    entry["user_id"] = uid
    log.info("TV Pairing code %s approved by user %s for device %s", code, uid, entry.get("device_id"))
    return web.json_response({"ok": True, "approved": True, "device_id": entry.get("device_id")})


async def tv_poll_code(request: web.Request) -> web.Response:
    """Poll pairing status from Android TV and issue a session token when approved."""
    from .auth import make_session, set_session_cookie
    from .users import get_user_profile

    code = str(request.query.get("code") or "").strip()
    entry = _TV_PAIRING_CODES.get(code)
    if not entry:
        return web.json_response({"status": "expired", "approved": False}, status=404)
    if time.time() - float(entry.get("created_at", 0)) > 600:
        _TV_PAIRING_CODES.pop(code, None)
        return web.json_response({"status": "expired", "approved": False}, status=410)
    if not entry.get("approved") or not entry.get("user_id"):
        return web.json_response({"status": "pending", "approved": False})

    uid = str(entry["user_id"])
    _TV_PAIRING_CODES.pop(code, None)
    profile = get_user_profile(uid)
    token = make_session(uid)
    resp = web.json_response({"status": "approved", "approved": True, "user_id": uid, "user": profile, "token": token})
    set_session_cookie(resp, uid, request)
    return resp
