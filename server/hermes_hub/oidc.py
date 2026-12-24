"""Multi-provider OpenID Connect (OIDC) PKCE S256 auth for Hermes Agent Hub (HA + Telegram)."""

from __future__ import annotations

import base64
import hashlib
import json
import logging
import secrets
import time
from typing import Any
from urllib.parse import urlencode

import aiohttp
from aiohttp import web
from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec, ed25519, padding, rsa
from cryptography.hazmat.primitives.asymmetric.utils import encode_dss_signature

from . import auth, config

logger = logging.getLogger("jarvis.oidc")

_DISCOVERY_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}
_JWKS_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}
_TX_STORE: dict[str, dict[str, Any]] = {}
_TX_TTL = 300
_CACHE_TTL = 3600.0
SUPPORTED_PROVIDERS = ("telegram", "ha")


def _prune_tx() -> None:
    now = time.time()
    for key in [k for k, v in _TX_STORE.items() if float(v.get("exp", 0)) < now]:
        _TX_STORE.pop(key, None)


def _pkce_challenge(verifier: str) -> str:
    digest = hashlib.sha256(verifier.encode("ascii")).digest()
    return base64.urlsafe_b64encode(digest).rstrip(b"=").decode("ascii")


def _b64url_decode(raw: str) -> bytes:
    pad = "=" * (-len(raw) % 4)
    return base64.urlsafe_b64decode(raw + pad)


def _external_origin(request: web.Request) -> str:
    host = (
        request.headers.get("X-Forwarded-Host", "").split(",", 1)[0].strip()
        or request.headers.get("Host", "").split(",", 1)[0].strip()
    )
    proto = (
        request.headers.get("X-Forwarded-Proto", "").split(",", 1)[0].strip()
        or request.scheme
        or "https"
    )
    if host:
        return f"{proto}://{host}".rstrip("/")
    return config.PUBLIC_URL.rstrip("/")


def _provider_cfg(provider: str) -> dict[str, Any]:
    norm = provider.strip().lower()
    if norm == "telegram":
        return {
            "id": "telegram",
            "name": config.TELEGRAM_OIDC_PROVIDER_NAME,
            "issuer": config.TELEGRAM_OIDC_ISSUER_URL,
            "client_id": config.TELEGRAM_OIDC_CLIENT_ID,
            "client_secret": config.TELEGRAM_OIDC_CLIENT_SECRET,
            "scopes": config.TELEGRAM_OIDC_SCOPES,
            "enabled": bool(
                config.AUTH_TELEGRAM_OIDC_ENABLED
                and config.TELEGRAM_OIDC_ISSUER_URL
                and config.TELEGRAM_OIDC_CLIENT_ID
            ),
        }
    if norm == "ha":
        return {
            "id": "ha",
            "name": config.OIDC_PROVIDER_NAME,
            "issuer": config.OIDC_ISSUER_URL,
            "client_id": config.OIDC_CLIENT_ID,
            "client_secret": config.OIDC_CLIENT_SECRET,
            "scopes": config.OIDC_SCOPES,
            "enabled": bool(
                config.OIDC_ENABLED and config.OIDC_ISSUER_URL and config.OIDC_CLIENT_ID
            ),
        }
    raise web.HTTPNotFound(text=f"Unknown OIDC provider: {provider}")


async def _get_discovery(provider: str) -> dict[str, Any]:
    cfg = _provider_cfg(provider)
    issuer = str(cfg["issuer"])
    if not issuer:
        raise web.HTTPServiceUnavailable(text=f"OIDC issuer not configured for {provider}")
    now = time.time()
    cached = _DISCOVERY_CACHE.get(issuer)
    if cached and cached[0] > now:
        return cached[1]
    url = f"{issuer}/.well-known/openid-configuration"
    async with aiohttp.ClientSession() as session:
        async with session.get(url, timeout=aiohttp.ClientTimeout(total=10)) as resp:
            if resp.status != 200:
                raise web.HTTPBadGateway(text=f"OIDC discovery failed ({resp.status})")
            data: dict[str, Any] = await resp.json()
    _DISCOVERY_CACHE[issuer] = (now + _CACHE_TTL, data)
    return data


async def _get_jwks(jwks_uri: str, *, force_refresh: bool = False) -> dict[str, Any]:
    now = time.time()
    cached = _JWKS_CACHE.get(jwks_uri)
    if cached and not force_refresh and cached[0] > now:
        return cached[1]
    async with aiohttp.ClientSession() as session:
        async with session.get(jwks_uri, timeout=aiohttp.ClientTimeout(total=10)) as resp:
            if resp.status != 200:
                raise web.HTTPBadGateway(text=f"OIDC JWKS fetch failed ({resp.status})")
            data: dict[str, Any] = await resp.json()
    _JWKS_CACHE[jwks_uri] = (now + _CACHE_TTL, data)
    return data


def _jwk_to_public_key(jwk: dict[str, Any]) -> Any:
    kty = jwk.get("kty")
    if kty == "RSA":
        n = int.from_bytes(_b64url_decode(str(jwk["n"])), "big")
        e = int.from_bytes(_b64url_decode(str(jwk["e"])), "big")
        return rsa.RSAPublicNumbers(e, n).public_key()
    if kty == "EC":
        crv_map = {"P-256": ec.SECP256R1(), "P-384": ec.SECP384R1(), "P-521": ec.SECP521R1()}
        curve = crv_map.get(str(jwk.get("crv")))
        if curve is None:
            raise ValueError(f"Unsupported EC curve: {jwk.get('crv')}")
        x = int.from_bytes(_b64url_decode(str(jwk["x"])), "big")
        y = int.from_bytes(_b64url_decode(str(jwk["y"])), "big")
        return ec.EllipticCurvePublicNumbers(x, y, curve).public_key()
    if kty == "OKP" and jwk.get("crv") == "Ed25519":
        return ed25519.Ed25519PublicKey.from_public_bytes(_b64url_decode(str(jwk["x"])))
    raise ValueError(f"Unsupported JWK kty: {kty}")


def _verify_id_token_with_jwk(
    token: str,
    jwk: dict[str, Any],
    *,
    issuer: str,
    audience: str,
    nonce: str | None,
) -> dict[str, Any]:
    parts = token.split(".")
    if len(parts) != 3:
        raise ValueError("Malformed id_token")
    header = json.loads(_b64url_decode(parts[0]).decode("utf-8"))
    payload: dict[str, Any] = json.loads(_b64url_decode(parts[1]).decode("utf-8"))
    signed = f"{parts[0]}.{parts[1]}".encode("ascii")
    sig = _b64url_decode(parts[2])
    alg = str(header.get("alg", ""))
    pub = _jwk_to_public_key(jwk)

    try:
        if alg == "RS256":
            pub.verify(sig, signed, padding.PKCS1v15(), hashes.SHA256())
        elif alg == "RS384":
            pub.verify(sig, signed, padding.PKCS1v15(), hashes.SHA384())
        elif alg == "RS512":
            pub.verify(sig, signed, padding.PKCS1v15(), hashes.SHA512())
        elif alg in ("ES256", "ES384", "ES512"):
            half = len(sig) // 2
            der = encode_dss_signature(
                int.from_bytes(sig[:half], "big"), int.from_bytes(sig[half:], "big")
            )
            hash_alg = {"ES256": hashes.SHA256(), "ES384": hashes.SHA384(), "ES512": hashes.SHA512()}[alg]
            pub.verify(der, signed, ec.ECDSA(hash_alg))
        elif alg == "EdDSA":
            pub.verify(sig, signed)
        else:
            raise ValueError(f"Unsupported JWT algorithm: {alg}")
    except InvalidSignature as exc:
        raise ValueError("Invalid id_token signature") from exc

    now = time.time()
    if payload.get("exp") and float(payload["exp"]) + 60 < now:
        raise ValueError("id_token expired")
    if str(payload.get("iss", "")).rstrip("/") != issuer.rstrip("/"):
        raise ValueError("id_token issuer mismatch")
    aud = payload.get("aud")
    aud_list = aud if isinstance(aud, list) else [aud]
    if audience not in aud_list:
        raise ValueError("id_token audience mismatch")
    if nonce and payload.get("nonce") != nonce:
        raise ValueError("id_token nonce mismatch")
    return payload


def _configured_providers() -> list[dict[str, str]]:
    out: list[dict[str, str]] = []
    for pid in SUPPORTED_PROVIDERS:
        cfg = _provider_cfg(pid)
        if cfg["enabled"]:
            out.append(
                {
                    "id": pid,
                    "name": str(cfg["name"]),
                    "issuer_url": str(cfg["issuer"]),
                    "login_path": f"/api/auth/oidc/{pid}/login",
                }
            )
    return out


async def oidc_config(request: web.Request) -> web.Response:
    """Return public OIDC configuration for the PWA/app login gate."""
    ha = _provider_cfg("ha")
    tg = _provider_cfg("telegram")
    return web.json_response(
        {
            "enabled": bool(ha["enabled"]),
            "force_sso": bool(ha["enabled"] and config.OIDC_FORCE_SSO),
            "seamless_sso": bool(ha["enabled"] and config.OIDC_SEAMLESS_SSO),
            "issuer_url": str(ha["issuer"]) if ha["enabled"] else "",
            "provider_name": str(ha["name"]),
            "telegram_oidc_enabled": bool(tg["enabled"]),
            "telegram_auto_sso": bool(tg["enabled"] and config.AUTH_TELEGRAM_AUTO_SSO),
            "telegram_legacy_widget_enabled": config.AUTH_TELEGRAM_LEGACY_WIDGET_ENABLED,
            "oidc_providers": _configured_providers(),
        }
    )


def _is_safe_native_redirect(uri: str) -> bool:
    """Allow RFC 8252 loopback URIs, Hermes app custom schemes, and trusted hosts."""
    u = uri.strip().lower()
    if u.startswith(("hermes://", "hermeslink://", "http://127.0.0.1", "http://[::1]")):
        return True
    return auth._is_safe_redirect(uri)


async def _start_login(
    request: web.Request,
    provider: str,
    *,
    legacy_alias: bool = False,
) -> web.Response:
    cfg = _provider_cfg(provider)
    if not cfg["enabled"]:
        raise web.HTTPNotFound(text=f"OIDC provider '{provider}' is not enabled")

    _prune_tx()
    disco = await _get_discovery(provider)
    auth_endpoint = disco.get("authorization_endpoint")
    if not auth_endpoint:
        raise web.HTTPBadGateway(text="OIDC discovery missing authorization_endpoint")

    origin = _external_origin(request)
    callback_uri = (
        f"{origin}/api/auth/oidc/callback"
        if (legacy_alias and provider == "ha")
        else f"{origin}/api/auth/oidc/{provider}/callback"
    )
    state = secrets.token_urlsafe(24)
    nonce = secrets.token_urlsafe(24)
    verifier = secrets.token_urlsafe(48)
    _TX_STORE[state] = {
        "provider": provider,
        "verifier": verifier,
        "nonce": nonce,
        "callback_uri": callback_uri,
        "prompt": request.query.get("prompt", "").strip(),
        "native": request.query.get("native", "").strip() in ("1", "true", "yes"),
        "native_redirect": request.query.get("redirect_uri", "").strip(),
        "exp": time.time() + _TX_TTL,
    }
    params = {
        "response_type": "code",
        "client_id": str(cfg["client_id"]),
        "redirect_uri": callback_uri,
        "scope": str(cfg["scopes"]),
        "state": state,
        "nonce": nonce,
        "code_challenge": _pkce_challenge(verifier),
        "code_challenge_method": "S256",
    }
    if _TX_STORE[state]["prompt"]:
        params["prompt"] = _TX_STORE[state]["prompt"]
    sep = "&" if "?" in str(auth_endpoint) else "?"
    raise web.HTTPFound(f"{auth_endpoint}{sep}{urlencode(params)}")


async def _finish_callback(request: web.Request, provider: str) -> web.Response:
    cfg = _provider_cfg(provider)
    if not cfg["enabled"]:
        raise web.HTTPNotFound(text=f"OIDC provider '{provider}' is not enabled")
    error = request.query.get("error")
    if error:
        raise web.HTTPFound(f"/?choose=1&oidc_error={error}")
    code = request.query.get("code", "")
    state = request.query.get("state", "")
    tx = _TX_STORE.pop(state, None)
    if not code or not tx or tx.get("provider") != provider or float(tx.get("exp", 0)) < time.time():
        raise web.HTTPFound("/?choose=1&oidc_error=invalid_state")

    disco = await _get_discovery(provider)
    token_data: dict[str, str] = {
        "grant_type": "authorization_code",
        "code": code,
        "redirect_uri": str(tx["callback_uri"]),
        "client_id": str(cfg["client_id"]),
        "code_verifier": str(tx["verifier"]),
    }
    if cfg["client_secret"]:
        token_data["client_secret"] = str(cfg["client_secret"])

    async with aiohttp.ClientSession() as session:
        async with session.post(
            str(disco["token_endpoint"]),
            data=token_data,
            timeout=aiohttp.ClientTimeout(total=15),
        ) as resp:
            if resp.status != 200:
                logger.warning("OIDC (%s) token exchange failed (%s)", provider, resp.status)
                raise web.HTTPFound("/?choose=1&oidc_error=token_exchange_failed")
            tokens: dict[str, Any] = await resp.json()

        claims: dict[str, Any] = {}
        id_token = tokens.get("id_token")
        if id_token and disco.get("jwks_uri"):
            header = json.loads(_b64url_decode(str(id_token).split(".")[0]).decode("utf-8"))
            kid = header.get("kid")
            jwks = await _get_jwks(str(disco["jwks_uri"]))
            jwk = next((k for k in (jwks.get("keys") or []) if not kid or k.get("kid") == kid), None)
            if jwk is None:
                jwks = await _get_jwks(str(disco["jwks_uri"]), force_refresh=True)
                jwk = next((k for k in (jwks.get("keys") or []) if not kid or k.get("kid") == kid), None)
            if jwk is None:
                raise web.HTTPFound("/?choose=1&oidc_error=missing_jwks_key")
            try:
                claims = _verify_id_token_with_jwk(
                    str(id_token),
                    jwk,
                    issuer=str(disco["issuer"]),
                    audience=str(cfg["client_id"]),
                    nonce=str(tx["nonce"]),
                )
            except Exception as exc:
                logger.warning("OIDC (%s) id_token validation failed: %s", provider, exc)
                raise web.HTTPFound("/?choose=1&oidc_error=invalid_id_token") from exc
        elif disco.get("userinfo_endpoint") and tokens.get("access_token"):
            async with session.get(
                str(disco["userinfo_endpoint"]),
                headers={"Authorization": f"Bearer {tokens['access_token']}"},
                timeout=aiohttp.ClientTimeout(total=10),
            ) as uresp:
                if uresp.status == 200:
                    claims = await uresp.json()

    allowed_ids = [u.strip() for u in config.ALLOWED_USER_ID.split(",") if u.strip()]
    if provider == "telegram":
        tg_id = str(claims.get("id") or "").strip()
        if not tg_id or not auth.is_allowed(tg_id):
            logger.warning("Telegram OIDC rejected for unauthorized id: %s", tg_id)
            raise web.HTTPFound("/?choose=1&oidc_error=unauthorized_user")
        user_id = tg_id
    else:
        sub = str(claims.get("sub") or "").strip()
        if config.OIDC_ALLOWED_SUBS and sub not in config.OIDC_ALLOWED_SUBS:
            raise web.HTTPFound("/?choose=1&oidc_error=unauthorized_user")
        raw_emails: list[str] = []
        if claims.get("email"):
            raw_emails.append(str(claims["email"]).strip().lower())
        if isinstance(claims.get("emails"), list):
            raw_emails.extend(str(e).strip().lower() for e in claims["emails"] if e)
        if config.OIDC_ALLOWED_EMAILS and not any(e in config.OIDC_ALLOWED_EMAILS for e in raw_emails):
            raise web.HTTPFound("/?choose=1&oidc_error=unauthorized_email")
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


async def oidc_login(request: web.Request) -> web.Response:
    """Backwards-compatible alias for HA OIDC login."""
    return await _start_login(request, "ha", legacy_alias=True)


async def oidc_callback(request: web.Request) -> web.Response:
    """Backwards-compatible alias for HA OIDC callback."""
    return await _finish_callback(request, "ha")


async def oidc_provider_login(request: web.Request) -> web.Response:
    """Start PKCE OIDC login for ``telegram`` or ``ha``."""
    return await _start_login(request, request.match_info["provider"])


async def oidc_provider_callback(request: web.Request) -> web.Response:
    """Complete PKCE OIDC callback for ``telegram`` or ``ha``."""
    return await _finish_callback(request, request.match_info["provider"])
