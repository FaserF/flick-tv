"""HTML rendering and redirect validation helpers for Telegram auth flows."""

from __future__ import annotations

import json
from urllib.parse import quote, urlencode, urlparse

ALLOWED_REDIRECT_DOMAINS = {
    "hub.example.com",
    "localhost",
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
    telegram_oidc_enabled: bool = True,
    ha_oidc_enabled: bool = True,
    auto_sso: bool = False,
) -> str:
    """Render mobile-first dual-OIDC SSO login page (aligned with repo-template sso-login.css)."""
    cb_params = []
    if is_native:
        cb_params.append("native=1")
    if dev_id:
        cb_params.append(f"device_id={quote(dev_id)}")
    if redirect_to:
        cb_params.append(f"redirect={quote(redirect_to)}")
    query_str = f"?{'&'.join(cb_params)}" if cb_params else ""
    tg_oidc_url = f"{public_url}/api/auth/oidc/telegram/login{query_str}"
    ha_oidc_url = f"{public_url}/api/auth/oidc/ha/login{query_str}"

    subtitle = (
        "Sign in to authenticate and return to OpenWiki."
        if "openwiki" in redirect_to
        else "Sign in to link this device and access Hermes Hub."
    )
    buttons_html = ""
    if telegram_oidc_enabled:
        buttons_html += (
            f"<a class='faserf-sso-btn faserf-sso-btn--primary' href='{tg_oidc_url}'>"
            "Continue with Telegram</a>"
        )
    if ha_oidc_enabled:
        btn_cls = "faserf-sso-btn--secondary" if telegram_oidc_enabled else "faserf-sso-btn--primary"
        buttons_html += (
            f"<a class='faserf-sso-btn {btn_cls}' href='{ha_oidc_url}'>"
            "Continue with Home Assistant</a>"
        )

    auto_sso_script = ""
    if auto_sso and telegram_oidc_enabled:
        auto_sso_script = (
            "<script>(function(){"
            "var p=new URLSearchParams(location.search);"
            "if(['logout','choose','breakglass','local'].some(function(k){return p.get(k)==='1'})"
            "||['oidc_code','oidc_error','code','error'].some(function(k){return p.has(k)}))return;"
            "var k='faserf_auto_sso_attempted_jarvis_hub';"
            "try{if(sessionStorage.getItem(k)==='1')return;sessionStorage.setItem(k,'1');}catch(e){}"
            f"setTimeout(function(){{location.assign({json.dumps(tg_oidc_url)});}},180);"
            "})();</script>"
        )

    return (
        "<!doctype html><html lang='en' data-faserf-theme='dark' data-faserf-eco='app'>"
        "<head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1,viewport-fit=cover'>"
        "<title>Sign in — Hermes Agent</title>"
        "<style>"
        "*,*::before,*::after{box-sizing:border-box}html,body{margin:0;padding:0}"
        ":root{--bg:var(--faserf-bg,#020617);--surface:var(--faserf-surface,#0f172a);"
        "--surface2:var(--faserf-surface-2,#1e293b);--border:var(--faserf-border,rgba(148,163,184,.18));"
        "--border-s:var(--faserf-border-strong,rgba(148,163,184,.3));--text:var(--faserf-text,#f8fafc);"
        "--muted:var(--faserf-text-muted,#94a3b8);--accent:var(--faserf-accent,#38bdf8);"
        "--accent-h:var(--faserf-accent-hover,#0ea5e9);--on-accent:var(--faserf-on-accent,#020617)}"
        "body{min-height:100dvh;display:flex;flex-direction:column;align-items:center;justify-content:center;"
        "padding:calc(16px + env(safe-area-inset-top,0px)) calc(16px + env(safe-area-inset-right,0px)) "
        "calc(16px + env(safe-area-inset-bottom,0px)) calc(16px + env(safe-area-inset-left,0px));"
        "background:radial-gradient(circle at 20% 0%,rgba(56,189,248,.16),transparent 55%),var(--bg);"
        "color:var(--text);font-family:system-ui,-apple-system,sans-serif}"
        ".card{width:100%;max-width:440px;background:var(--surface);border:1px solid var(--border);"
        "border-radius:24px;padding:24px 20px;box-shadow:0 20px 50px -15px rgba(0,0,0,.45)}"
        "@media(min-width:640px){.card{padding:32px}}"
        "h1{font-size:20px;font-weight:800;letter-spacing:-.02em;margin:0 0 6px}"
        "p{font-size:13px;line-height:1.45;color:var(--muted);margin:0 0 18px}"
        ".actions{display:flex;flex-direction:column;gap:10px}"
        ".faserf-sso-btn{display:inline-flex;align-items:center;justify-content:center;width:100%;min-height:48px;"
        "padding:12px 16px;border-radius:14px;font-size:14px;font-weight:700;text-decoration:none;border:1px solid transparent;"
        "transition:background-color .16s ease,border-color .16s ease}"
        ".faserf-sso-btn:focus-visible{outline:2px solid var(--accent);outline-offset:2px}"
        ".faserf-sso-btn--primary{background:var(--accent);color:var(--on-accent)}"
        ".faserf-sso-btn--primary:hover{background:var(--accent-h)}"
        ".faserf-sso-btn--secondary{background:var(--surface2);border-color:var(--border-s);color:var(--text)}"
        ".faserf-sso-btn--secondary:hover{border-color:var(--accent)}"
        "</style></head><body>"
        "<main class='card'><h1>Hermes Agent</h1>"
        f"<p>{subtitle}</p>"
        f"<div class='actions'>{buttons_html}</div>"
        f"</main>{auto_sso_script}</body></html>"
    )
