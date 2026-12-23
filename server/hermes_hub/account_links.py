"""Centralized per-user Service Account Vault across Web, Desktop, Android, TV, and third-party plugins."""

from __future__ import annotations

import base64
import hashlib
import html
import logging
import os
import secrets
import time
from typing import Any
from urllib.parse import urlencode

import aiohttp
from aiohttp import web

from .auth import request_user
from .config import DATA_DIR, PUBLIC_URL
from .live_sync import publish_sync_event
from .pg_state import decrypt_secret, encrypt_secret, read_namespace_map, register_state_file, write_namespace_map

SPOTIFY_API_BASE = "https://api.spotify.com/v1"
SPOTIFY_TOKEN_URL = "https://accounts.spotify.com/api/token"


def get_spotify_credentials() -> dict[str, str]:
    """Read Spotify credentials from environment."""
    return {
        "client_id": os.getenv("SPOTIFY_CLIENT_ID", "").strip(),
        "client_secret": os.getenv("SPOTIFY_CLIENT_SECRET", "").strip(),
        "refresh_token": os.getenv("SPOTIFY_REFRESH_TOKEN", "").strip(),
        "sp_dc": os.getenv("SPOTIFY_SP_DC", "").strip(),
    }


log = logging.getLogger("hub.account_links")
account_routes = web.RouteTableDef()

ACCOUNTS_FILE = os.path.join(DATA_DIR, "account_links.json")
register_state_file("account_links", ACCOUNTS_FILE)

_SECRET_FIELDS = ("access_token", "refresh_token", "cookie", "sp_dc")
_SPOTIFY_PKCE_PENDING: dict[str, dict[str, Any]] = {}
_SPOTIFY_SCOPES = (
    "user-read-private user-read-email user-library-read user-library-modify "
    "playlist-read-private playlist-read-collaborative playlist-modify-public "
    "playlist-modify-private user-read-playback-state user-modify-playback-state "
    "user-read-recently-played"
)

SUPPORTED_PROVIDERS: dict[str, dict[str, Any]] = {
    "spotify": {
        "id": "spotify",
        "name": "Spotify",
        "auth_modes": ["oauth", "sp_dc"],
        "description": "Spotify catalog, library, collaborative playlists, and Connect routing",
    },
    "ytmusic": {
        "id": "ytmusic",
        "name": "YouTube Music",
        "auth_modes": ["cookie", "oauth"],
        "description": "YouTube Music Home shelves, Speed Dial, Library, and playback",
    },
    "soundcloud": {
        "id": "soundcloud",
        "name": "SoundCloud",
        "auth_modes": ["token", "username"],
        "description": "SoundCloud Free streaming, public Likes/Playlists, and optional oauth_token",
    },
}


def _read_vault() -> dict[str, Any]:
    return read_namespace_map("account_links", ACCOUNTS_FILE)


def _write_vault(data: dict[str, Any]) -> None:
    write_namespace_map("account_links", ACCOUNTS_FILE, data)


def _decrypt_record(rec: dict[str, Any]) -> dict[str, Any]:
    out = dict(rec)
    for field in _SECRET_FIELDS:
        if out.get(field):
            out[field] = decrypt_secret(str(out[field]))
    return out


def get_linked_account(user_id: str | None, provider: str) -> dict[str, Any] | None:
    """Return raw stored account record (decrypted server-side only)."""
    uid = str(user_id or "default")
    pid = provider.strip().lower()
    vault = _read_vault()
    user_map = vault.get(uid) if isinstance(vault.get(uid), dict) else {}
    rec = user_map.get(pid)
    if isinstance(rec, dict) and rec.get("linked"):
        return _decrypt_record(rec)
    if pid == "spotify" and not uid.startswith("local_"):
        from .auth import is_allowed

        if uid == "default" or is_allowed(uid):
            creds = get_spotify_credentials()
            if creds.get("refresh_token") or creds.get("sp_dc"):
                return {
                    "provider": "spotify",
                    "linked": True,
                    "source": "infisical_env",
                    "display_name": "Spotify (Hub Synced)",
                    "auth_mode": "oauth" if creds.get("refresh_token") else "sp_dc",
                    "access_token": "",
                    "refresh_token": creds.get("refresh_token", ""),
                    "sp_dc": creds.get("sp_dc", ""),
                    "linked_at": int(time.time()),
                }
    if pid == "ytmusic" and not uid.startswith("local_"):
        from .auth import is_allowed

        if uid == "default" or is_allowed(uid):
            ytm_cookie = os.getenv("YTMUSIC_COOKIE", "").strip()
            ytm_tok = os.getenv("YTMUSIC_OAUTH_TOKEN", "").strip() or os.getenv("GOOGLE_OAUTH_ACCESS_TOKEN", "").strip()
            if ytm_cookie or ytm_tok:
                return {
                    "provider": "ytmusic",
                    "linked": True,
                    "source": "infisical_env",
                    "display_name": os.getenv("YTMUSIC_ACCOUNT_NAME", "FaserF (fabianseitz98@gmail.com)"),
                    "auth_mode": "cookie" if ytm_cookie else "oauth",
                    "cookie": ytm_cookie,
                    "access_token": ytm_tok,
                    "linked_at": int(time.time()),
                }
    if pid == "soundcloud" and not uid.startswith("local_"):
        from .auth import is_allowed

        if uid == "default" or is_allowed(uid):
            sc_tok = os.getenv("SOUNDCLOUD_OAUTH_TOKEN", "").strip()
            sc_user = os.getenv("SOUNDCLOUD_USERNAME", "").strip()
            if sc_tok or sc_user:
                return {
                    "provider": "soundcloud",
                    "linked": True,
                    "source": "infisical_env",
                    "display_name": sc_user or "SoundCloud (Hub Synced)",
                    "auth_mode": "token" if sc_tok else "username",
                    "access_token": sc_tok,
                    "username": sc_user,
                    "linked_at": int(time.time()),
                }
    return None


def list_linked_accounts_public(user_id: str | None) -> list[dict[str, Any]]:
    """Return sanitized account link status (never exposing raw secrets/cookies)."""
    uid = str(user_id or "default")
    vault = _read_vault()
    user_map = vault.get(uid) if isinstance(vault.get(uid), dict) else {}
    all_pids = list(dict.fromkeys([*SUPPORTED_PROVIDERS.keys(), *user_map.keys()]))
    out: list[dict[str, Any]] = []
    for pid in all_pids:
        meta = SUPPORTED_PROVIDERS.get(
            pid,
            {"id": pid, "name": pid.title(), "auth_modes": ["token"], "description": "Linked external service"},
        )
        rec = get_linked_account(uid, pid)
        out.append(
            {
                **meta,
                "linked": bool(rec),
                "display_name": str((rec or {}).get("display_name") or ""),
                "avatar_url": str((rec or {}).get("avatar_url") or ""),
                "auth_mode": str((rec or {}).get("auth_mode") or ""),
                "source": str((rec or {}).get("source") or ("hub_vault" if rec else "")),
                "linked_at": int((rec or {}).get("linked_at") or 0),
                "active_mode": bool((rec or {}).get("active", False)),
            }
        )
    return out


async def link_user_account(
    user_id: str | None,
    provider: str,
    payload: dict[str, Any],
    *,
    origin_device_id: str = "",
) -> list[dict[str, Any]]:
    """Encrypt secrets, store linked external account centrally once, and broadcast live delta."""
    uid = str(user_id or "default")
    pid = provider.strip().lower()[:40]
    vault = _read_vault()
    user_map = dict(vault.get(uid) or {}) if isinstance(vault.get(uid), dict) else {}
    record = {
        "provider": pid,
        "linked": True,
        "display_name": str(payload.get("display_name") or pid.title())[:80],
        "avatar_url": str(payload.get("avatar_url") or "")[:300],
        "auth_mode": str(payload.get("auth_mode") or "token")[:32],
        "access_token": encrypt_secret(str(payload.get("access_token") or "")[:4096]),
        "refresh_token": encrypt_secret(str(payload.get("refresh_token") or "")[:4096]),
        "cookie": encrypt_secret(str(payload.get("cookie") or "")[:8192]),
        "sp_dc": encrypt_secret(str(payload.get("sp_dc") or "")[:2048]),
        "active": bool(payload.get("active", True)),
        "source": "hub_vault",
        "linked_at": int(time.time()),
    }
    user_map[pid] = record
    vault[uid] = user_map
    _write_vault(vault)
    await publish_sync_event(
        uid,
        "accounts.updated",
        {"provider": pid, "linked": True, "display_name": record["display_name"]},
        origin_device_id=origin_device_id,
    )
    return list_linked_accounts_public(uid)


async def unlink_user_account(
    user_id: str | None, provider: str, *, origin_device_id: str = ""
) -> list[dict[str, Any]]:
    """Remove a linked provider from the user vault and notify all connected devices."""
    uid = str(user_id or "default")
    pid = provider.strip().lower()
    vault = _read_vault()
    user_map = dict(vault.get(uid) or {}) if isinstance(vault.get(uid), dict) else {}
    if pid in user_map:
        user_map.pop(pid, None)
        vault[uid] = user_map
        _write_vault(vault)
    await publish_sync_event(
        uid,
        "accounts.updated",
        {"provider": pid, "linked": False},
        origin_device_id=origin_device_id,
    )
    return list_linked_accounts_public(uid)


def _prune_pkce() -> None:
    now = time.time()
    for k in [k for k, v in _SPOTIFY_PKCE_PENDING.items() if now > float(v.get("expires_at", 0))]:
        _SPOTIFY_PKCE_PENDING.pop(k, None)


def create_spotify_pkce_challenge(
    user_id: str | None, *, client_id: str = "", redirect_uri: str = ""
) -> dict[str, Any]:
    """Generate Spotify Authorization Code with PKCE URL bound to authenticated Hub user."""
    _prune_pkce()
    uid = str(user_id or "default")
    creds = get_spotify_credentials()
    cid = (client_id or creds.get("client_id") or "").strip()
    if not cid:
        raise ValueError("SPOTIFY_CLIENT_ID missing in Hub configuration or request")
    verifier = base64.urlsafe_b64encode(secrets.token_bytes(48)).decode("ascii").rstrip("=")
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode("ascii")).digest()).decode("ascii").rstrip("=")
    state = secrets.token_urlsafe(24)
    cb = (redirect_uri or f"{PUBLIC_URL.rstrip('/')}/api/v1/accounts/spotify/oauth/callback").strip()
    _SPOTIFY_PKCE_PENDING[state] = {
        "user_id": uid,
        "code_verifier": verifier,
        "client_id": cid,
        "redirect_uri": cb,
        "expires_at": time.time() + 600,
    }
    params = urlencode(
        {
            "response_type": "code",
            "client_id": cid,
            "scope": _SPOTIFY_SCOPES,
            "redirect_uri": cb,
            "state": state,
            "code_challenge_method": "S256",
            "code_challenge": challenge,
        }
    )
    return {
        "ok": True,
        "auth_url": f"https://accounts.spotify.com/authorize?{params}",
        "state": state,
        "redirect_uri": cb,
    }


async def _verify_ytm_session(cookie: str, access_token: str = "") -> tuple[bool, str, str]:
    """Verify a YouTube Music session cookie or OAuth bearer token against music.youtube.com."""
    headers = {"User-Agent": "Mozilla/5.0 HermesHub/1.0"}
    if cookie:
        headers["Cookie"] = cookie
    if access_token:
        headers["Authorization"] = f"Bearer {access_token}"
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=8.0)) as session:
            async with session.get("https://music.youtube.com/", headers=headers, allow_redirects=True) as resp:
                if resp.status >= 400:
                    return False, "", f"YouTube Music returned HTTP {resp.status}"
                body = await resp.text(errors="ignore")
                logged_in = ("SAPISID" in cookie or "__Secure-3PAPISID" in cookie or "LOGIN_INFO" in cookie) or (
                    '"LOGGED_IN":true' in body or '"isSignedIn":true' in body
                )
                if not logged_in and not access_token:
                    return False, "", "YouTube Music session cookie missing SAPISID/LOGIN_INFO authentication"
                return True, "YouTube Music", ""
    except aiohttp.ClientError as exc:
        return False, "", f"Verification network error: {exc}"


@account_routes.get("/api/v1/accounts")
async def api_list_accounts(request: web.Request) -> web.Response:
    """List centrally linked third-party service accounts for the authenticated user."""
    uid = request_user(request)
    return web.json_response({"ok": True, "accounts": list_linked_accounts_public(uid)})


@account_routes.post("/api/v1/accounts/{provider}/link")
async def api_link_account(request: web.Request) -> web.Response:
    """Link or update a service account once across all user Hermes devices."""
    uid = request_user(request)
    provider = request.match_info["provider"]
    try:
        body = await request.json()
    except ValueError, TypeError:
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)
    accounts = await link_user_account(uid, provider, body)
    return web.json_response({"ok": True, "accounts": accounts})


@account_routes.get("/api/v1/accounts/spotify/oauth/start")
async def api_spotify_oauth_start(request: web.Request) -> web.Response:
    """Start interactive Spotify Authorization Code + PKCE flow."""
    uid = request_user(request)
    cid = str(request.query.get("client_id") or "").strip()
    redir = str(request.query.get("redirect_uri") or "").strip()
    try:
        return web.json_response(create_spotify_pkce_challenge(uid, client_id=cid, redirect_uri=redir))
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)


@account_routes.get("/api/v1/accounts/spotify/oauth/callback")
async def api_spotify_oauth_callback(request: web.Request) -> web.Response:
    """Complete Spotify PKCE token exchange, fetch profile, and link centrally."""
    _prune_pkce()
    state = str(request.query.get("state") or "").strip()
    code = str(request.query.get("code") or "").strip()
    err = str(request.query.get("error") or "").strip()
    if err:
        return web.Response(text=f"Spotify OAuth cancelled: {html.escape(err)}", status=400, content_type="text/html")
    pending = _SPOTIFY_PKCE_PENDING.pop(state, None)
    if not pending or not code:
        return web.Response(text="Invalid or expired Spotify OAuth state.", status=400, content_type="text/html")

    creds = get_spotify_credentials()
    form = {
        "grant_type": "authorization_code",
        "code": code,
        "redirect_uri": pending["redirect_uri"],
        "client_id": pending["client_id"],
        "code_verifier": pending["code_verifier"],
    }
    if creds.get("client_secret"):
        form["client_secret"] = creds["client_secret"]

    async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=12.0)) as session:
        async with session.post(SPOTIFY_TOKEN_URL, data=form) as resp:
            if resp.status >= 400:
                msg = (await resp.text())[:240]
                return web.Response(
                    text=f"Spotify token exchange failed: {html.escape(msg)}", status=400, content_type="text/html"
                )
            tok = await resp.json()
        display_name = "Spotify User"
        avatar_url = ""
        if tok.get("access_token"):
            async with session.get(
                f"{SPOTIFY_API_BASE}/me",
                headers={"Authorization": f"Bearer {tok['access_token']}"},
            ) as me_resp:
                if me_resp.status == 200:
                    me = await me_resp.json()
                    display_name = str(me.get("display_name") or me.get("id") or display_name)
                    imgs = me.get("images") or []
                    if imgs and isinstance(imgs[0], dict):
                        avatar_url = str(imgs[0].get("url") or "")

    await link_user_account(
        pending["user_id"],
        "spotify",
        {
            "display_name": display_name,
            "avatar_url": avatar_url,
            "auth_mode": "oauth",
            "access_token": str(tok.get("access_token") or ""),
            "refresh_token": str(tok.get("refresh_token") or ""),
        },
    )
    safe_name = html.escape(display_name)
    return web.Response(
        text=(
            "<!doctype html><html><body style='font-family:sans-serif;background:#0f172a;color:#f8fafc;padding:2rem'>"
            f"<h2>Spotify connected ({safe_name})</h2><p>Synced to all Hermes devices. You may close this tab.</p>"
            "<script>try{if(window.opener){window.opener.postMessage({type:'hermes-account-linked',provider:'spotify'},'*');}setTimeout(()=>window.close(),1200);}catch(e){}</script>"
            "</body></html>"
        ),
        content_type="text/html",
    )


@account_routes.post("/api/v1/accounts/ytmusic/verify")
async def api_ytmusic_verify(request: web.Request) -> web.Response:
    """Verify YouTube Music session cookie/token before saving centrally."""
    uid = request_user(request)
    try:
        body = await request.json()
    except ValueError, TypeError:
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)
    cookie = str(body.get("cookie") or "").strip()
    token = str(body.get("access_token") or "").strip()
    if not cookie and not token:
        return web.json_response({"error": "cookie or access_token required"}, status=400)
    ok, resolved_name, err = await _verify_ytm_session(cookie, token)
    if not ok:
        return web.json_response({"ok": False, "error": err}, status=401)
    accounts = await link_user_account(
        uid,
        "ytmusic",
        {
            "display_name": str(body.get("display_name") or resolved_name),
            "auth_mode": "oauth" if token and not cookie else "cookie",
            "cookie": cookie,
            "access_token": token,
        },
    )
    return web.json_response({"ok": True, "verified": True, "accounts": accounts})


@account_routes.delete("/api/v1/accounts/{provider}")
async def api_unlink_account(request: web.Request) -> web.Response:
    """Unlink a centralized service account across user devices."""
    uid = request_user(request)
    provider = request.match_info["provider"]
    accounts = await unlink_user_account(uid, provider)
    return web.json_response({"ok": True, "accounts": accounts})


@account_routes.post("/api/v1/accounts/soundcloud/verify")
async def api_soundcloud_verify(request: web.Request) -> web.Response:
    """Verify a SoundCloud Free oauth_token or public username before saving to Account Vault."""
    uid = request_user(request)
    try:
        body = await request.json()
    except ValueError, TypeError:
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)
    token = str(body.get("access_token") or body.get("oauth_token") or "").strip()
    username = str(body.get("username") or "").strip().strip("/").rsplit("/", 1)[-1]
    if not token and not username:
        return web.json_response({"error": "oauth_token or username required"}, status=400)

    resolved_name = username or "SoundCloud User"
    async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=8.0)) as session:
        if token:
            async with session.get(
                "https://api-v2.soundcloud.com/me",
                headers={"Authorization": f"OAuth {token}", "User-Agent": "HermesMusic/1.0"},
            ) as resp:
                if resp.status >= 400:
                    return web.json_response({"ok": False, "error": f"SoundCloud token HTTP {resp.status}"}, status=401)
                me = await resp.json(content_type=None)
                resolved_name = str(me.get("username") or me.get("full_name") or resolved_name)
        else:
            async with session.get(
                f"https://soundcloud.com/{username}",
                headers={"User-Agent": "Mozilla/5.0"},
            ) as resp:
                if resp.status >= 400:
                    return web.json_response(
                        {"ok": False, "error": f"SoundCloud profile HTTP {resp.status}"}, status=404
                    )

    accounts = await link_user_account(
        uid,
        "soundcloud",
        {
            "display_name": resolved_name,
            "auth_mode": "token" if token else "username",
            "access_token": token,
            "username": username,
        },
    )
    return web.json_response({"ok": True, "accounts": accounts})
