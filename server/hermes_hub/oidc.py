"""OpenID Connect (OIDC) Authorization Code + PKCE S256 authentication for Hermes Agent Hub."""

import base64
import hashlib
import logging
import secrets
import time
from urllib.parse import urlencode

import aiohttp
from aiohttp import web

from . import auth, config

logger = logging.getLogger("jarvis.oidc")

_DISCOVERY_CACHE: dict = {"url": "", "data": None, "expires": 0.0}
_TX_STORE: dict[str, dict] = {}
_TX_TTL = 300


def _prune_tx() -> None:
    now = time.time()
    expired = [k for k, v in _TX_STORE.items() if v.get("exp", 0) < now]
    for k in expired:
        _TX_STORE.pop(k, None)


def _pkce_challenge(verifier: str) -> str:
    digest = hashlib.sha256(verifier.encode("ascii")).digest()
    return base64.urlsafe_b64encode(digest).rstrip(b"=").decode("ascii")


def _external_origin(request: web.Request) -> str:
    host = request.headers.get("X-Forwarded-Host") or request.headers.get("Host") or ""
    proto = request.headers.get("X-Forwarded-Proto") or request.scheme or "https"
    if host:
        return f"{proto}://{host}".rstrip("/")
    return config.PUBLIC_URL.rstrip("/")


async def _get_discovery() -> dict:
    issuer = config.OIDC_ISSUER_URL
    if not issuer:
        raise web.HTTPServiceUnavailable(text="OIDC_ISSUER_URL not configured")
    now = time.time()
    if _DISCOVERY_CACHE["url"] == issuer and _DISCOVERY_CACHE["data"] and _DISCOVERY_CACHE["expires"] > now:
        return _DISCOVERY_CACHE["data"]
    url = f"{issuer}/.well-known/openid-configuration"
    async with aiohttp.ClientSession() as session:
        async with session.get(url, timeout=aiohttp.ClientTimeout(total=10)) as resp:
            if resp.status != 200:
                raise web.HTTPBadGateway(text=f"OIDC discovery failed ({resp.status})")
            data = await resp.json()
    _DISCOVERY_CACHE.update({"url": issuer, "data": data, "expires": now + 3600})
    return data


async def oidc_config(request: web.Request) -> web.Response:
    """Return public OIDC configuration for the PWA/app login gate."""
    enabled = bool(config.OIDC_ENABLED and config.OIDC_ISSUER_URL and config.OIDC_CLIENT_ID)
    return web.json_response(
        {
            "enabled": enabled,
            "force_sso": bool(enabled and config.OIDC_FORCE_SSO),
            "seamless_sso": bool(enabled and config.OIDC_SEAMLESS_SSO),
            "issuer_url": config.OIDC_ISSUER_URL if enabled else "",
            "provider_name": config.OIDC_PROVIDER_NAME,
        }
    )


def _is_safe_native_redirect(uri: str) -> bool:
    """Allow RFC 8252 loopback URIs, Hermes app custom schemes, and trusted hosts."""
    u = uri.strip().lower()
    if u.startswith(("hermes://", "hermeslink://")):
        return True
    if u.startswith(("http://127.0.0.1", "http://[::1]")):
        return True
    return auth._is_safe_redirect(uri)


async def oidc_login(request: web.Request) -> web.Response:
    """Initiate OIDC Authorization Code + PKCE (S256) flow."""
    if not (config.OIDC_ENABLED and config.OIDC_ISSUER_URL and config.OIDC_CLIENT_ID):
        raise web.HTTPNotFound(text="OIDC is not enabled")

    _prune_tx()
    disco = await _get_discovery()
    auth_endpoint = disco.get("authorization_endpoint")
    if not auth_endpoint:
        raise web.HTTPBadGateway(text="OIDC discovery missing authorization_endpoint")

    origin = _external_origin(request)
    callback_uri = f"{origin}/api/auth/oidc/callback"
    state = secrets.token_urlsafe(24)
    nonce = secrets.token_urlsafe(24)
    verifier = secrets.token_urlsafe(48)
    prompt = request.query.get("prompt", "").strip()
    native = request.query.get("native", "").strip() in ("1", "true", "yes")
    native_redirect = request.query.get("redirect_uri", "").strip()

    _TX_STORE[state] = {
        "verifier": verifier,
        "nonce": nonce,
        "callback_uri": callback_uri,
        "prompt": prompt,
        "native": native,
        "native_redirect": native_redirect,
        "exp": time.time() + _TX_TTL,
    }

    params = {
        "response_type": "code",
        "client_id": config.OIDC_CLIENT_ID,
        "redirect_uri": callback_uri,
        "scope": config.OIDC_SCOPES,
        "state": state,
        "nonce": nonce,
        "code_challenge": _pkce_challenge(verifier),
        "code_challenge_method": "S256",
    }
    if prompt:
        params["prompt"] = prompt

    raise web.HTTPFound(f"{auth_endpoint}?{urlencode(params)}")


async def oidc_callback(request: web.Request) -> web.Response:
    """Handle OIDC authorization code callback and issue hub_session."""
    if not (config.OIDC_ENABLED and config.OIDC_ISSUER_URL and config.OIDC_CLIENT_ID):
        raise web.HTTPNotFound(text="OIDC is not enabled")

    error = request.query.get("error", "").strip()
    state = request.query.get("state", "").strip()
    tx = _TX_STORE.pop(state, None) if state else None

    if error:
        # Seamless background probe failed silently -> return to app without error banner
        if (
            tx
            and tx.get("prompt") == "none"
            and error in ("login_required", "interaction_required", "consent_required")
        ):
            raise web.HTTPFound("/?oidc_probe=none")
        raise web.HTTPFound(f"/?oidc_error={error}")

    code = request.query.get("code", "").strip()
    if not code or not tx or tx.get("exp", 0) < time.time():
        raise web.HTTPFound("/?oidc_error=invalid_state")

    disco = await _get_discovery()
    token_endpoint = disco.get("token_endpoint")
    userinfo_endpoint = disco.get("userinfo_endpoint")
    if not token_endpoint:
        raise web.HTTPBadGateway(text="OIDC discovery missing token_endpoint")

    token_data = {
        "grant_type": "authorization_code",
        "code": code,
        "redirect_uri": tx["callback_uri"],
        "client_id": config.OIDC_CLIENT_ID,
        "code_verifier": tx["verifier"],
    }
    if config.OIDC_CLIENT_SECRET:
        token_data["client_secret"] = config.OIDC_CLIENT_SECRET

    async with aiohttp.ClientSession() as session:
        async with session.post(token_endpoint, data=token_data, timeout=aiohttp.ClientTimeout(total=15)) as resp:
            if resp.status != 200:
                body = await resp.text()
                logger.warning("OIDC token exchange failed (%s): %s", resp.status, body[:200])
                raise web.HTTPFound("/?oidc_error=token_exchange_failed")
            tokens = await resp.json()

        access_token = tokens.get("access_token", "")
        claims: dict = {}
        if userinfo_endpoint and access_token:
            async with session.get(
                userinfo_endpoint,
                headers={"Authorization": f"Bearer {access_token}"},
                timeout=aiohttp.ClientTimeout(total=10),
            ) as uresp:
                if uresp.status == 200:
                    claims = await uresp.json()

    sub = str(claims.get("sub") or "").strip()
    if config.OIDC_ALLOWED_SUBS and sub not in config.OIDC_ALLOWED_SUBS:
        logger.warning("OIDC login rejected for unauthorized sub: %s", sub)
        raise web.HTTPFound("/?oidc_error=unauthorized_user")

    raw_emails: list[str] = []
    if claims.get("email"):
        raw_emails.append(str(claims["email"]).strip().lower())
    if isinstance(claims.get("emails"), list):
        raw_emails.extend(str(e).strip().lower() for e in claims["emails"] if e)
    if config.OIDC_ALLOWED_EMAILS and not any(e in config.OIDC_ALLOWED_EMAILS for e in raw_emails):
        logger.warning("OIDC login rejected for unauthorized email(s): %s", raw_emails)
        raise web.HTTPFound("/?oidc_error=unauthorized_email")

    allowed_ids = [u.strip() for u in config.ALLOWED_USER_ID.split(",") if u.strip()]
    if not allowed_ids:
        raise web.HTTPServiceUnavailable(text="TELEGRAM_ALLOWED_USER_ID not configured")

    user_id = allowed_ids[0]
    native_redirect = str(tx.get("native_redirect") or "").strip()
    if tx.get("native") and native_redirect and _is_safe_native_redirect(native_redirect):
        token = auth.make_session(user_id)
        sep = "&" if "?" in native_redirect else "?"
        raise web.HTTPFound(f"{native_redirect}{sep}token={token}")

    resp = web.HTTPFound("/")
    auth.set_session_cookie(resp, user_id, request)
    return resp
