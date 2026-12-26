"""Telegram authentication: Login Widget (browser), Mini App initData, signed session cookie."""

import hashlib
import hmac
import json
import logging
import os
import time
from urllib.parse import quote, unquote, urlparse

from aiohttp import web

from .auth_pages import (  # noqa: F401
    ALLOWED_REDIRECT_DOMAINS,
    _is_safe_redirect,
    render_native_linked_html,
    render_telegram_widget_html,
)
from .config import (
    ALLOWED_USER_ID,
    BOT_TOKEN,
    HERMES_KEY,
    PASEO_KEY,
    PUBLIC_URL,
    SESSION_SECRET,
    SESSION_TTL,
)

log = logging.getLogger("hub.auth")

COOKIE = "hub_session"
MAX_AUTH_AGE = 86400


def _sign(payload: str) -> str:
    return hmac.new(SESSION_SECRET, payload.encode(), hashlib.sha256).hexdigest()


def make_session(user_id: str) -> str:
    payload = f"{user_id}.{int(time.time()) + SESSION_TTL}"
    return f"{payload}.{_sign(payload)}"


def read_session(token: str) -> str | None:
    try:
        user_id, exp, sig = token.rsplit(".", 2)
    except ValueError:
        return None
    payload = f"{user_id}.{exp}"
    if not hmac.compare_digest(sig, _sign(payload)) or int(exp) < time.time():
        return None
    return user_id


def verify_login_widget(data: dict) -> str | None:
    """Validate Telegram Login Widget payload (secret = SHA256(bot_token))."""
    if not BOT_TOKEN:
        log.warning("Telegram authentication rejected: BOT_TOKEN is not configured")
        return None
    received = data.get("hash", "")
    check = "\n".join(f"{k}={v}" for k, v in sorted(data.items()) if k != "hash")
    secret = hashlib.sha256(BOT_TOKEN.encode()).digest()
    calc = hmac.new(secret, check.encode(), hashlib.sha256).hexdigest()
    if not received or not hmac.compare_digest(calc, received):
        return None
    try:
        auth_ts = int(data.get("auth_date", 0))
    except ValueError, TypeError:
        return None
    now = time.time()
    if now - auth_ts > MAX_AUTH_AGE or auth_ts > now + 300:
        return None
    return str(data.get("id", ""))


def verify_init_data(init_data: str) -> str | None:
    """Validate Telegram Mini App initData (secret = HMAC('WebAppData', bot_token))."""
    if not BOT_TOKEN:
        log.warning("Telegram Mini App auth rejected: BOT_TOKEN is not configured")
        return None

    pairs = {}
    for kv in init_data.split("&"):
        if "=" not in kv:
            continue
        k, v = kv.split("=", 1)
        pairs[k] = unquote(v)

    received = pairs.pop("hash", "")
    check = "\n".join(f"{k}={v}" for k, v in sorted(pairs.items()))
    secret = hmac.new(b"WebAppData", BOT_TOKEN.encode(), hashlib.sha256).digest()
    calc = hmac.new(secret, check.encode(), hashlib.sha256).hexdigest()
    if not received or not hmac.compare_digest(calc, received):
        return None
    try:
        auth_ts = int(pairs.get("auth_date", 0))
    except ValueError, TypeError:
        return None
    now = time.time()
    if now - auth_ts > MAX_AUTH_AGE or auth_ts > now + 300:
        return None
    try:
        user_obj = json.loads(pairs.get("user", "{}"))
        return str(user_obj.get("id", ""))
    except json.JSONDecodeError:
        return None


ALLOWED_USERS = {u.strip() for u in ALLOWED_USER_ID.split(",") if u.strip()}


def is_allowed(user_id: str | None) -> bool:
    return bool(user_id) and bool(ALLOWED_USERS) and str(user_id).strip() in ALLOWED_USERS


def verify_agent_token(token: str) -> bool:
    if not token:
        return False
    mobile_token = os.getenv("MOBILE_LINK_TOKEN") or os.getenv("HUB_SHARED_SECRET", "")
    return any(secret and hmac.compare_digest(token, secret) for secret in (HERMES_KEY, PASEO_KEY, mobile_token))


def _resolve_bearer_token(tok: str, request: web.Request) -> str | None:
    if not tok:
        return None
    if verify_agent_token(tok):
        tg_hdr = request.headers.get("X-Telegram-User-Id", "").strip()
        if tg_hdr and is_allowed(tg_hdr):
            return tg_hdr
        return next(iter(ALLOWED_USERS), "hermes")
    from .pairing import verify_device_token

    dev = verify_device_token(tok)
    if dev and dev.get("user_id"):
        request["auth_device_id"] = dev["device_id"]
        return str(dev["user_id"])
    uid = read_session(tok)
    if uid and (is_allowed(uid) or uid.startswith("local_")):
        return uid
    return None


def request_user(request: web.Request) -> str | None:
    auth_hdr = request.headers.get("Authorization", "")
    if auth_hdr.startswith("Bearer "):
        if uid := _resolve_bearer_token(auth_hdr[7:].strip(), request):
            return uid
    x_mobile = request.headers.get("X-Mobile-Token", "").strip()
    if x_mobile:
        if uid := _resolve_bearer_token(x_mobile, request):
            return uid
    if request.path in ("/api/v1/sync/ws", "/api/v1/mobile/link"):
        q_tok = request.query.get("token", "").strip()
        if q_tok:
            if uid := _resolve_bearer_token(q_tok, request):
                return uid
    init_data = request.headers.get("X-Telegram-Init-Data", "")
    if init_data:
        uid = verify_init_data(init_data)
        if is_allowed(uid):
            return uid
    token = request.cookies.get(COOKIE, "")
    uid = read_session(token) if token else None
    if uid and (is_allowed(uid) or uid.startswith("local_")):
        return uid
    return None


def set_session_cookie(resp: web.Response, user_id: str, request: web.Request | None = None) -> None:
    is_local_http = False
    is_iframe = False
    if request is not None:
        host = request.headers.get("Host", "").split(":")[0].lower()
        fwd_proto = request.headers.get("X-Forwarded-Proto", "").lower()
        sec_dest = request.headers.get("Sec-Fetch-Dest", "").lower()
        if (request.scheme == "http" and fwd_proto != "https") or host in ("localhost", "127.0.0.1", "jarvis-hub"):
            is_local_http = True
        if (
            sec_dest == "iframe"
            or request.query.get("tgWebAppPlatform")
            or request.headers.get("X-Telegram-Init-Data")
            or request.path == "/api/auth/webapp"
            or request.headers.get("Origin", "").lower().endswith(".telegram.org")
        ):
            is_iframe = True
    samesite_val = "None" if (is_iframe and not is_local_http) else "Lax"
    resp.set_cookie(
        COOKIE,
        make_session(user_id),
        max_age=SESSION_TTL,
        httponly=True,
        secure=not is_local_http,
        samesite=samesite_val,
        path="/",
    )


def extract_init_data_profile(init_data: str) -> dict:
    pairs = {}
    for kv in init_data.split("&"):
        if "=" not in kv:
            continue
        k, v = kv.split("=", 1)
        pairs[k] = unquote(v)
    try:
        u = json.loads(pairs.get("user", "{}"))
        return u if isinstance(u, dict) else {}
    except json.JSONDecodeError:
        return {}


def _is_internal_docker_request(request: web.Request) -> bool:
    """Return True only for direct internal Docker/loopback requests (never proxied)."""
    if request.headers.get("X-Forwarded-For") or request.headers.get("CF-Connecting-IP"):
        return False
    remote = (request.remote or "").strip()
    return remote in ("127.0.0.1", "::1") or remote.startswith(("172.", "10."))


@web.middleware
async def auth_middleware(request: web.Request, handler):
    path = request.path
    is_bootstrap_endpoints = request.method == "GET" and path == "/api/v1/endpoints"
    is_internal_conductor_sse = path == "/conductor/v1/events" and _is_internal_docker_request(request)
    needs_auth = (
        (path.startswith("/conductor/") and not is_internal_conductor_sse)
        or path == "/v1/events"
        or path.startswith("/a2a/")
        or (
            path.startswith("/api/")
            and not is_bootstrap_endpoints
            and not path.startswith(
                (
                    "/api/auth/",
                    "/api/ha/",
                    "/api/webhook/",
                    "/api/v1/mobile/",
                    "/api/v1/pairing/claim",
                    "/api/v1/accounts/spotify/oauth/callback",
                    "/api/v1/auth/local/",
                    "/api/v1/tv/",
                    "/api/tv/",
                    "/api/updates/",
                    "/api/v1/updates/",
                    "/api/newsletter/",
                    "/api/media/",
                    "/api/mcp",
                )
            )
            and path
            not in (
                "/api/health",
                "/api/messages",
                "/api/teams/package",
                "/api/security/evaluate",
                "/api/v1/capabilities",
                "/api/v1/setup",
            )
        )
    )
    if needs_auth:
        user = request_user(request)
        if not user:
            return web.json_response({"error": "unauthorized"}, status=401)
        init_raw = request.headers.get("X-Telegram-Init-Data", "")
        if init_raw:
            uinfo = extract_init_data_profile(init_raw)
            if uinfo.get("first_name") or uinfo.get("username"):
                from .users import record_user_login

                record_user_login(
                    user,
                    first_name=str(uinfo.get("first_name", "")),
                    username=str(uinfo.get("username", "")),
                    photo_url=str(uinfo.get("photo_url", "")),
                )
        request["user_id"] = user
    return await handler(request)


async def login_widget(request: web.Request) -> web.Response:
    from . import config as hub_config

    if not hub_config.AUTH_TELEGRAM_LEGACY_WIDGET_ENABLED:
        return web.json_response({"error": "Legacy Telegram widget login is disabled"}, status=403)
    from .users import record_user_login

    data = dict(request.query) if request.method == "GET" else (await request.json() if request.can_read_body else {})
    if not isinstance(data, dict):
        return web.json_response({"error": "invalid payload"}, status=400)
    clean = {k: str(v) for k, v in data.items() if k not in ("native", "device_id", "redirect", "return_to")}
    uid = verify_login_widget(clean)
    if not is_allowed(uid):
        return web.json_response({"error": "forbidden"}, status=403)
    profile = record_user_login(
        uid,
        first_name=clean.get("first_name", ""),
        username=clean.get("username", ""),
        photo_url=clean.get("photo_url", ""),
    )
    sess_token = make_session(uid)
    mobile_tok = os.getenv("MOBILE_LINK_TOKEN") or os.getenv("HUB_SHARED_SECRET") or HERMES_KEY or sess_token
    redirect_target = data.get("redirect") or data.get("return_to") or "/"
    if not _is_safe_redirect(redirect_target):
        redirect_target = "/"

    is_native = request.query.get("native") == "1" or bool(data.get("device_id") or request.query.get("device_id"))
    if is_native:
        resp = web.Response(
            text=render_native_linked_html(
                mobile_tok=mobile_tok, sess_token=sess_token, public_url=PUBLIC_URL, uid=uid, profile=profile
            ),
            content_type="text/html",
        )
    elif request.method == "POST":
        resp = web.json_response(
            {"ok": True, "user": profile, "token": mobile_tok, "session": sess_token, "redirect": redirect_target}
        )
    else:
        target = redirect_target
        if target.startswith(("http://", "https://")):
            target = f"{target}{'&' if '?' in target else '?'}token={quote(sess_token)}"
        resp = web.Response(status=302, headers={"Location": target})
    set_session_cookie(resp, uid, request)
    return resp


async def login_telegram_native_page(request: web.Request) -> web.Response:
    """Render a standalone Telegram Login Widget page for Android / Windows native apps or cross-subdomain logins."""
    from .config import get_bot_username

    dev_id = request.query.get("device_id", "")
    redirect_to = request.query.get("redirect") or request.query.get("return_to") or ""
    if redirect_to and not _is_safe_redirect(redirect_to):
        redirect_to = ""
    is_native = request.query.get("native") == "1" or bool(dev_id)

    req_host = (request.host or "").lower()
    if "tailnet" in req_host or "127.0.0.1" in req_host or "localhost" in req_host:
        if not redirect_to and not is_native:
            scheme = request.headers.get("X-Forwarded-Proto") or request.scheme
            return_origin = f"{scheme}://{request.host}/"
            if _is_safe_redirect(return_origin):
                sep = "&" if request.rel_url.query_string else "?"
                return web.Response(
                    status=302,
                    headers={"Location": f"{PUBLIC_URL}{request.rel_url}{sep}redirect={quote(return_origin)}"},
                )
        return web.Response(status=302, headers={"Location": f"{PUBLIC_URL}{request.rel_url}"})

    if (
        redirect_to
        and not is_native
        and redirect_to.startswith(("http://", "https://"))
        and _is_safe_redirect(redirect_to)
    ):
        host_red = (urlparse(redirect_to).hostname or "").lower()
        if host_red.endswith(".hub.example.com") or host_red in ALLOWED_REDIRECT_DOMAINS:
            existing_uid = request_user(request)
            if existing_uid and is_allowed(existing_uid):
                delim = "&" if "?" in redirect_to else "?"
                return web.Response(
                    status=302, headers={"Location": f"{redirect_to}{delim}token={quote(make_session(existing_uid))}"}
                )

    html_doc = render_telegram_widget_html(
        public_url=PUBLIC_URL, bot_user=get_bot_username(), is_native=is_native, dev_id=dev_id, redirect_to=redirect_to
    )
    return web.Response(text=html_doc, content_type="text/html")


async def login_init_data(request: web.Request) -> web.Response:
    from .telemetry import record_client_telemetry
    from .users import record_user_login

    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "invalid payload"}, status=400)
    raw = str(body.get("initData", ""))
    uid = verify_init_data(raw)
    if not is_allowed(uid):
        record_client_telemetry(
            user_id=str(uid or "unknown"),
            payload={
                "level": "WARNING",
                "kind": "auth_security_rejected",
                "message": f"Unauthorized initData attempt for user_id={uid}",
                "context": {"client_ip": request.remote, "user_agent": request.headers.get("User-Agent", "")},
            },
            user_agent=request.headers.get("User-Agent", ""),
        )
        return web.json_response({"error": "forbidden"}, status=403)
    uinfo = extract_init_data_profile(raw)
    profile = record_user_login(
        uid,
        first_name=str(uinfo.get("first_name", "")),
        username=str(uinfo.get("username", "")),
        photo_url=str(uinfo.get("photo_url", "")),
    )
    resp = web.json_response({"ok": True, "user": profile, "token": make_session(uid)})
    set_session_cookie(resp, uid, request)
    return resp


async def login_agent(request: web.Request) -> web.Response:
    """Self-authentication endpoint for Hermes, Paseo coding agents, and Playwright E2E browsers."""
    from .users import (
        PRIMARY_OWNER_ID,
        ROLE_PERMISSIONS,
        record_user_login,
        set_user_role,
    )

    body: dict = {}
    if request.method == "POST" and request.can_read_body:
        try:
            parsed = await request.json()
            if isinstance(parsed, dict):
                body = parsed
        except Exception:
            body = {}

    auth_hdr = request.headers.get("Authorization", "")
    bearer = auth_hdr[7:].strip() if auth_hdr.startswith("Bearer ") else ""
    token = (
        bearer
        or str(request.query.get("key") or request.query.get("token") or "")
        or str(body.get("key") or body.get("token") or "")
    ).strip()

    if not verify_agent_token(token):
        return web.json_response({"error": "forbidden"}, status=403)

    primary = PRIMARY_OWNER_ID if PRIMARY_OWNER_ID in ALLOWED_USERS else next(iter(ALLOWED_USERS), PRIMARY_OWNER_ID)
    req_uid = str(request.query.get("user_id") or body.get("user_id") or "").strip()
    uid = req_uid if (req_uid and is_allowed(req_uid)) else primary

    req_role = str(request.query.get("role") or body.get("role") or "").strip().lower()
    fname = "Owner" if uid == PRIMARY_OWNER_ID else "Hub Agent"
    uname = "owner" if uid == PRIMARY_OWNER_ID else "hermes_agent"
    profile = record_user_login(uid, first_name=fname, username=uname)
    if req_role in ROLE_PERMISSIONS and uid != PRIMARY_OWNER_ID:
        profile = set_user_role(uid, req_role)

    if request.method == "GET":
        redirect_to = str(request.query.get("redirect") or "/").strip()
        if not redirect_to.startswith("/") or redirect_to.startswith("//"):
            redirect_to = "/"
        resp = web.Response(status=302, headers={"Location": redirect_to})
    else:
        resp = web.json_response({"ok": True, "user_id": uid, "user": profile})
    set_session_cookie(resp, uid, request)
    return resp


async def logout(_request: web.Request) -> web.Response:
    resp = web.json_response({"ok": True})
    resp.del_cookie(COOKIE, path="/")
    return resp


async def exchange_token(request: web.Request) -> web.Response:
    """Exchange a valid cross-subdomain session token for a local session cookie."""
    try:
        body = await request.json() if request.can_read_body else {}
        if not isinstance(body, dict):
            body = {}
    except Exception:
        body = {}
    token = (
        str(request.query.get("token") or body.get("token") or "")
        or str(request.headers.get("Authorization", "")).removeprefix("Bearer ").strip()
    )
    if not token:
        return web.json_response({"error": "missing_token"}, status=400)
    uid = read_session(token)
    if not is_allowed(uid):
        return web.json_response({"error": "invalid_or_expired_token"}, status=401)
    from .users import get_user_profile

    resp = web.json_response({"ok": True, "user_id": uid, "user": get_user_profile(uid)})
    set_session_cookie(resp, uid, request)
    return resp


# Re-exported TV PIN pairing handlers (implemented in app/pairing.py to keep modules concise)
from .pairing import tv_approve_code, tv_create_code, tv_poll_code  # noqa: E402, F401
