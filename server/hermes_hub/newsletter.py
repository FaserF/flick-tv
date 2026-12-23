"""Newsletter subscription management and unsubscribe endpoints for Jellyfin Weekly Digest."""

from __future__ import annotations

import hashlib
import hmac
import html
import json
import logging
import os
import time
import urllib.parse

from aiohttp import ClientSession, ClientTimeout, web

from .config import DATA_DIR, JELLYSEERR_INTERNAL_URL, PUBLIC_URL, SESSION_SECRET

log = logging.getLogger("hub.newsletter")
newsletter_routes = web.RouteTableDef()
UNSUB_FILE = os.path.join(DATA_DIR, "newsletter_unsubscribed.json")
JELLYSEERR_API_KEY = os.getenv("JELLYSEERR_API_KEY", "")

_SEERR_CACHE: dict[str, tuple[str, str]] = {}
_SEERR_CACHE_EXPIRY = 0.0


async def resolve_seerr_user(identifier: str) -> tuple[str, str]:
    """Resolve user from Jellyseerr API by email, username, or jellyfinUsername.
    Returns: (email, username) or ("", "") if not found.
    """
    global _SEERR_CACHE, _SEERR_CACHE_EXPIRY
    cleaned = identifier.strip().lower()
    if not cleaned:
        return "", ""

    now = time.time()
    if now > _SEERR_CACHE_EXPIRY or not _SEERR_CACHE:
        try:
            url = f"{JELLYSEERR_INTERNAL_URL}/api/v1/user?take=100"
            headers = {"X-Api-Key": JELLYSEERR_API_KEY}
            timeout = ClientTimeout(total=4)
            async with ClientSession(timeout=timeout) as session:
                async with session.get(url, headers=headers) as resp:
                    if resp.status == 200:
                        data = await resp.json()
                        new_cache: dict[str, tuple[str, str]] = {}
                        for u in data.get("results", []):
                            em = (u.get("email") or "").strip().lower()
                            un = (u.get("username") or "").strip()
                            ju = (u.get("jellyfinUsername") or "").strip()
                            eff_u = ju or un or (em.split("@")[0] if "@" in em else "")
                            eff_em = em if ("@" in em and "." in em.split("@")[-1]) else ""
                            pair = (eff_em, eff_u)

                            if eff_em:
                                new_cache[eff_em.lower()] = pair
                            if un:
                                new_cache[un.lower()] = pair
                            if ju:
                                new_cache[ju.lower()] = pair

                        _SEERR_CACHE = new_cache
                        _SEERR_CACHE_EXPIRY = now + 300
        except Exception as exc:
            log.warning("Could not refresh Jellyseerr user cache: %s", exc)

    if cleaned in _SEERR_CACHE:
        return _SEERR_CACHE[cleaned]

    if "@" in cleaned and "." in cleaned.split("@")[-1]:
        return cleaned, cleaned.split("@")[0]
    return "", cleaned


def make_newsletter_token(identifier: str) -> str:
    """Generate a stable 16-char HMAC token for an email or username."""
    norm = identifier.strip().lower().encode("utf-8")
    return hmac.new(SESSION_SECRET, norm, hashlib.sha256).hexdigest()[:16]


def verify_newsletter_token(identifier: str, token: str) -> bool:
    """Verify an unsubscribe token against the normalized identifier."""
    if not identifier or not token:
        return False
    expected = make_newsletter_token(identifier)
    return hmac.compare_digest(expected, token.strip())


def get_unsubscribed_list() -> set[str]:
    """Load unsubscribed email addresses and usernames from persistent storage."""
    if not os.path.isfile(UNSUB_FILE):
        return set()
    try:
        with open(UNSUB_FILE, encoding="utf-8") as f:
            data = json.load(f)
            return {e.strip().lower() for e in data.get("unsubscribed", []) if isinstance(e, str) and e.strip()}
    except Exception as exc:
        log.warning("Could not read unsubscribed list: %s", exc)
        return set()


def set_unsubscribed_list(unsub_set: set[str]) -> None:
    """Persist unsubscribed identifiers atomically to hub data storage."""
    os.makedirs(DATA_DIR, exist_ok=True)
    tmp_path = f"{UNSUB_FILE}.tmp"
    with open(tmp_path, "w", encoding="utf-8") as f:
        json.dump({"unsubscribed": sorted(list(unsub_set))}, f, indent=2)
    os.replace(tmp_path, UNSUB_FILE)


def _render_page(title: str, heading: str, message: str, action_url: str, action_label: str) -> str:
    """Render a clean, modern responsive HTML landing page for subscription status."""
    safe_title = html.escape(title)
    safe_heading = html.escape(heading)
    safe_message = html.escape(message)
    safe_action_url = html.escape(action_url)
    safe_action_label = html.escape(action_label)

    return f"""<!DOCTYPE html>
<html lang="de">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>{safe_title} - Jellyfin</title>
    <style>
        :root {{
            --bg: #090d16;
            --card-bg: rgba(22, 30, 49, 0.85);
            --border: #1e293b;
            --accent: #00a4dc;
            --text-main: #f8fafc;
            --text-muted: #94a3b8;
        }}
        * {{ box-sizing: border-box; margin: 0; padding: 0; }}
        body {{
            background: radial-gradient(circle at top, #131c31 0%, var(--bg) 100%);
            color: var(--text-main);
            font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif;
            min-height: 100vh;
            display: flex;
            align-items: center;
            justify-content: center;
            padding: 20px;
        }}
        .card {{
            background: var(--card-bg);
            border: 1px solid var(--border);
            border-radius: 16px;
            max-width: 480px;
            width: 100%;
            padding: 36px 28px;
            text-align: center;
            box-shadow: 0 20px 40px rgba(0, 0, 0, 0.5);
            backdrop-filter: blur(12px);
        }}
        .logo-wrap {{
            margin-bottom: 20px;
        }}
        .logo {{
            width: 56px;
            height: 56px;
            border-radius: 14px;
            background: linear-gradient(135deg, #00a4dc 0%, #aa5cc3 100%);
            display: inline-flex;
            align-items: center;
            justify-content: center;
            color: white;
            font-size: 28px;
            font-weight: bold;
        }}
        h1 {{
            font-size: 1.45rem;
            font-weight: 700;
            margin-bottom: 12px;
            color: #ffffff;
        }}
        p {{
            color: var(--text-muted);
            font-size: 0.95rem;
            line-height: 1.55;
            margin-bottom: 28px;
        }}
        .btn {{
            display: inline-block;
            background: linear-gradient(135deg, #00a4dc 0%, #0284c7 100%);
            color: #ffffff;
            text-decoration: none;
            padding: 12px 24px;
            border-radius: 10px;
            font-weight: 600;
            font-size: 0.95rem;
            transition: opacity 0.2s, transform 0.1s;
        }}
        .btn:hover {{ opacity: 0.92; transform: translateY(-1px); }}
        .footer {{
            margin-top: 32px;
            font-size: 0.8rem;
            color: #64748b;
        }}
    </style>
</head>
<body>
    <div class="card">
        <div class="logo-wrap">
            <div class="logo">🎬</div>
        </div>
        <h1>{safe_heading}</h1>
        <p>{safe_message}</p>
        <div>
            <a href="{safe_action_url}" class="btn">{safe_action_label}</a>
        </div>
        <div class="footer">Jellyfin Media Server &bull; Hermes Agent Hub</div>
    </div>
</body>
</html>
"""


@newsletter_routes.get("/api/newsletter/unsubscribe")
async def handle_unsubscribe(request: web.Request) -> web.Response:
    """Handle unsubscribe requests via email or Jellyfin username (with token or confirmation)."""
    raw_email = request.query.get("email", "").strip()
    raw_user = (
        request.query.get("user") or request.query.get("username") or request.query.get("jellyfin_username") or ""
    ).strip()
    token = request.query.get("token", "").strip()
    confirm = request.query.get("confirm", "").strip() == "1"

    if raw_email and "@" not in raw_email and not raw_user:
        raw_user = raw_email
        raw_email = ""

    if not raw_email and not raw_user:
        return web.Response(
            status=400,
            text=_render_page(
                title="Fehler",
                heading="Ungültige Anfrage",
                message="Bitte gib deine E-Mail-Adresse oder deinen Jellyfin-Benutzernamen an.",
                action_url=PUBLIC_URL,
                action_label="Zur Startseite",
            ),
            content_type="text/html",
        )

    resolved_email, resolved_user = await resolve_seerr_user(raw_email or raw_user)
    eff_email = (raw_email or resolved_email).strip().lower()
    eff_user = (raw_user or resolved_user).strip()

    token_valid = False
    if token:
        candidates = [c for c in (eff_email, eff_user, raw_email, raw_user, resolved_email, resolved_user) if c]
        for candidate in candidates:
            if verify_newsletter_token(candidate, token):
                token_valid = True
                break

        if not token_valid:
            log.warning("Invalid newsletter token attempt: email=%s, user=%s", eff_email, eff_user)
            return web.Response(
                status=403,
                text=_render_page(
                    title="Ungültiger Link",
                    heading="Sicherheitsprüfung fehlgeschlagen",
                    message="Der Abmelde-Link ist ungültig oder abgelaufen. Bitte nutze den Link aus deiner E-Mail.",
                    action_url=PUBLIC_URL,
                    action_label="Zur Startseite",
                ),
                content_type="text/html",
            )
    elif not confirm:
        disp_name = f"{eff_user} ({eff_email})" if (eff_user and eff_email) else (eff_email or eff_user)
        confirm_url = f"{PUBLIC_URL}/api/newsletter/unsubscribe?email={urllib.parse.quote(eff_email)}&user={urllib.parse.quote(eff_user)}&confirm=1"
        return web.Response(
            text=_render_page(
                title="Newsletter abbestellen",
                heading="Abmeldung bestätigen",
                message=f"Möchtest du den wöchentlichen Jellyfin Newsletter für {disp_name} wirklich abbestellen?",
                action_url=confirm_url,
                action_label="Ja, Newsletter abbestellen",
            ),
            content_type="text/html",
        )

    current_unsub = get_unsubscribed_list()
    for item in (eff_email, eff_user, resolved_email, resolved_user):
        if item:
            current_unsub.add(item.lower())

    set_unsubscribed_list(current_unsub)
    log.info("Newsletter unsubscribed: email=%s, user=%s", eff_email, eff_user)

    disp_name = f"{eff_user} ({eff_email})" if (eff_user and eff_email) else (eff_email or eff_user)
    primary_id = eff_email or eff_user
    resub_token = make_newsletter_token(primary_id)
    resub_url = f"{PUBLIC_URL}/api/newsletter/resubscribe?email={urllib.parse.quote(eff_email)}&user={urllib.parse.quote(eff_user)}&token={resub_token}"

    return web.Response(
        text=_render_page(
            title="Erfolgreich abgemeldet",
            heading="Newsletter abbestellt",
            message=f"Du ({disp_name}) wirst ab sofort keine wöchentlichen Updates über neue Filme und Serien mehr erhalten.",
            action_url=resub_url,
            action_label="Aus Versehen abgemeldet? Wieder aktivieren",
        ),
        content_type="text/html",
    )


@newsletter_routes.get("/api/newsletter/resubscribe")
async def handle_resubscribe(request: web.Request) -> web.Response:
    """Allow users to re-enable their weekly newsletter subscription."""
    raw_email = request.query.get("email", "").strip()
    raw_user = (
        request.query.get("user") or request.query.get("username") or request.query.get("jellyfin_username") or ""
    ).strip()
    token = request.query.get("token", "").strip()

    if raw_email and "@" not in raw_email and not raw_user:
        raw_user = raw_email
        raw_email = ""

    if not raw_email and not raw_user:
        return web.Response(
            status=400,
            text=_render_page(
                title="Fehler",
                heading="Ungültiger Link",
                message="Der Reaktivierungs-Link ist unvollständig.",
                action_url=PUBLIC_URL,
                action_label="Zur Startseite",
            ),
            content_type="text/html",
        )

    resolved_email, resolved_user = await resolve_seerr_user(raw_email or raw_user)
    eff_email = (raw_email or resolved_email).strip().lower()
    eff_user = (raw_user or resolved_user).strip()

    token_valid = False
    if token:
        candidates = [c for c in (eff_email, eff_user, raw_email, raw_user, resolved_email, resolved_user) if c]
        for candidate in candidates:
            if verify_newsletter_token(candidate, token):
                token_valid = True
                break

    confirm = request.query.get("confirm", "").strip()
    disp_name = f"{eff_user} ({eff_email})" if (eff_user and eff_email) else (eff_email or eff_user)

    if not token_valid and confirm != "1":
        confirm_url = (
            f"/api/newsletter/resubscribe?"
            f"email={urllib.parse.quote(eff_email)}&"
            f"user={urllib.parse.quote(eff_user)}&confirm=1"
        )
        return web.Response(
            text=_render_page(
                title="Newsletter reaktivieren - Jellyfin",
                heading="Newsletter wieder abonnieren?",
                message=(
                    f"Möchtest du den wöchentlichen Jellyfin-Newsletter für "
                    f"<strong>{disp_name}</strong> wirklich wieder aktivieren?"
                ),
                action_url=confirm_url,
                action_label="Ja, wieder abonnieren",
            ),
            content_type="text/html",
        )

    current_unsub = get_unsubscribed_list()
    for item in (eff_email, eff_user, resolved_email, resolved_user):
        if item and item.lower() in current_unsub:
            current_unsub.remove(item.lower())

    set_unsubscribed_list(current_unsub)
    log.info("Newsletter resubscribed: email=%s, user=%s", eff_email, eff_user)

    disp_name = f"{eff_user} ({eff_email})" if (eff_user and eff_email) else (eff_email or eff_user)
    primary_id = eff_email or eff_user
    unsub_token = make_newsletter_token(primary_id)
    unsub_url = f"{PUBLIC_URL}/api/newsletter/unsubscribe?email={urllib.parse.quote(eff_email)}&user={urllib.parse.quote(eff_user)}&token={unsub_token}"

    return web.Response(
        text=_render_page(
            title="Wieder angemeldet",
            heading="Abonnement aktiv",
            message=f"Willkommen zurück! {disp_name} erhält wieder jeden Freitag die neuesten Jellyfin-Highlights.",
            action_url=unsub_url,
            action_label="Erneut abmelden",
        ),
        content_type="text/html",
    )


@newsletter_routes.get("/api/newsletter/status")
async def handle_status(_request: web.Request) -> web.Response:
    """Internal status endpoint returning opt-out metrics."""
    unsub = get_unsubscribed_list()
    return web.json_response(
        {
            "status": "active",
            "unsubscribed_count": len(unsub),
            "unsubscribed": sorted(list(unsub)),
        }
    )
