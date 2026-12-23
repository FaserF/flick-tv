"""HTML rendering and redirect validation helpers for Telegram auth flows."""

from __future__ import annotations

import json
from urllib.parse import quote, urlencode, urlparse

ALLOWED_REDIRECT_DOMAINS = {
    "hub.example.com",
    "localhost",
    "hub.example.com",
    "localhost",
    "hub.example.com",
    "localhost",
    "hub.example.com",
    "localhost",
    "hub.example.com",
}


def _is_safe_redirect(url: str) -> bool:
    if not url:
        return False
    if url.startswith("/") and not url.startswith("//") and not url.startswith("/\\"):
        return True
    try:
        parsed = urlparse(url)
        if parsed.scheme in ("http", "https"):
            host = (parsed.hostname or "").lower()
            return host.endswith(".hub.example.com") or host in ALLOWED_REDIRECT_DOMAINS
    except ValueError:
        return False
    return False


def render_native_linked_html(
    *,
    mobile_tok: str,
    sess_token: str,
    public_url: str,
    uid: str,
    profile: dict,
) -> str:
    """Render HTML confirmation page that deep-links back to native Hermes Link app."""
    qs = urlencode(
        {
            "token": mobile_tok,
            "session": sess_token,
            "hub": public_url,
            "uid": uid,
            "username": profile.get("username", ""),
            "first_name": profile.get("first_name", ""),
            "role": profile.get("role", "owner"),
        }
    )
    deep_link = f"hermeslink://auth?{qs}"
    return (
        "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
        "<title>Hermes Telegram Login</title>"
        "<style>body{background:#070b14;color:#f8fafc;font-family:system-ui,sans-serif;display:flex;align-items:center;"
        "justify-content:center;height:100vh;margin:0;text-align:center}.card{background:#0f172a;border:1px solid #10b981;"
        "border-radius:16px;padding:24px;max-width:360px}.btn{display:inline-block;margin-top:16px;padding:12px 20px;"
        "background:#10b981;color:#000;font-weight:700;border-radius:10px;text-decoration:none}</style></head><body>"
        f"<div class='card'><h2>✅ Telegram Linked</h2><p>Authenticated as <b>{profile.get('first_name')} (@{profile.get('username')})</b></p>"
        f"<a class='btn' href='{deep_link}'>Return to Hermes App</a></div>"
        f"<script>window.location.href = {json.dumps(deep_link)};</script></body></html>"
    )


def render_telegram_widget_html(
    *,
    public_url: str,
    bot_user: str,
    is_native: bool,
    dev_id: str,
    redirect_to: str,
) -> str:
    """Render standalone Telegram Login Widget HTML page for native apps and cross-subdomain SSO."""
    cb_params = []
    if is_native:
        cb_params.append("native=1")
    if dev_id:
        cb_params.append(f"device_id={quote(dev_id)}")
    if redirect_to:
        cb_params.append(f"redirect={quote(redirect_to)}")
    query_str = f"?{'&'.join(cb_params)}" if cb_params else ""
    callback_url = f"{public_url}/api/auth/telegram{query_str}"

    subtitle = (
        "Sign in with your Telegram account to authenticate and return to OpenWiki."
        if "openwiki" in redirect_to
        else "Sign in with your Telegram account to link this device for cross-device timers, silent notifications, and Hermes Hub access."
    )
    return (
        "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
        "<title>Sign in with Telegram — Hermes Agent</title>"
        "<style>body{background:#05070a;color:#f8fafc;font-family:system-ui,sans-serif;display:flex;align-items:center;"
        "justify-content:center;height:100vh;margin:0;text-align:center}.box{background:#0f172a;border:1px solid rgba(0,243,255,0.35);"
        "border-radius:20px;padding:28px;max-width:380px;box-shadow:0 20px 50px rgba(0,0,0,0.6)}"
        "h1{font-size:18px;margin:0 0 8px;color:#00f3ff}p{font-size:13px;color:#94a3b8;margin-bottom:20px}</style></head><body>"
        "<div class='box'><h1>Hermes Agent Identity Link</h1>"
        f"<p>{subtitle}</p>"
        f"<script async src='https://telegram.org/js/telegram-widget.js?22' data-telegram-login='{bot_user}' "
        f"data-size='large' data-radius='10' data-auth-url='{callback_url}' data-request-access='write'></script>"
        "</div></body></html>"
    )
