"""Jellyseerr streaming subscription interceptor.

Intercepts requests in Jellyseerr / Overseerr. If a requested movie or TV show
is already included in active streaming subscriptions (Disney+,
Amazon Prime Video) in Germany (DE), the request is automatically canceled,
removed from Sonarr/Radarr if already added, and an alert is sent via Telegram.
"""

from __future__ import annotations

import html
import logging
import os

import aiohttp
from aiohttp import web

from .telegram_notify import send_telegram
from .webhooks import _check_webhook_guard

log = logging.getLogger("hub.seerr_interceptor")

seerr_routes = web.RouteTableDef()

# Active subscriptions to block from being downloaded
BLOCKED_STREAMING_PROVIDERS: dict[str, str] = {
    "disney": "Disney+",
    "amazon prime": "Amazon Prime Video",
    "prime video": "Amazon Prime Video",
}

SEERR_REGION = os.getenv("SEERR_BLOCKED_REGION", "DE").upper()
SEERR_URL = os.getenv("JELLYSEERR_INTERNAL_URL", "http://jellyseerr:5055").rstrip("/")
SEERR_API_KEY = os.getenv("JELLYSEERR_API_KEY", "").strip()
SONARR_URL = os.getenv("SONARR_INTERNAL_URL", "http://sonarr:8989").rstrip("/")
SONARR_API_KEY = os.getenv("SONARR_API_KEY", "").strip()
RADARR_URL = os.getenv("RADARR_INTERNAL_URL", "http://radarr:7878").rstrip("/")
RADARR_API_KEY = os.getenv("RADARR_API_KEY", "").strip()
JELLYFIN_URL = os.getenv("JELLYFIN_INTERNAL_URL", "http://jellyfin:8096").rstrip("/")
TOPIC_MEDIA = 305747


async def _check_watch_providers(session: aiohttp.ClientSession, media_type: str, tmdb_id: int | str) -> str | None:
    """Check Jellyseerr API for subscription watch providers in DE."""
    endpoint = f"{SEERR_URL}/api/v1/{media_type}/{tmdb_id}"
    headers = {"X-Api-Key": SEERR_API_KEY, "Accept": "application/json"}
    try:
        async with session.get(endpoint, headers=headers, timeout=aiohttp.ClientTimeout(total=8)) as resp:
            if resp.status != 200:
                log.warning("Jellyseerr provider check returned HTTP %d for %s/%s", resp.status, media_type, tmdb_id)
                return None
            data = await resp.json()
    except Exception as exc:
        log.error("Failed to fetch watch providers for %s/%s: %s", media_type, tmdb_id, exc)
        return None

    watch_providers = data.get("watchProviders", [])
    de_entries = [wp for wp in watch_providers if wp.get("iso_3166_1") == SEERR_REGION]
    if not de_entries:
        return None

    flatrate = de_entries[0].get("flatrate", [])
    for p in flatrate:
        p_name = p.get("name", "")
        p_lower = p_name.lower()
        for kw, label in BLOCKED_STREAMING_PROVIDERS.items():
            if kw in p_lower:
                return label
    return None


async def _cancel_jellyseerr_request(session: aiohttp.ClientSession, request_id: int | str) -> bool:
    """Delete or decline the request in Jellyseerr."""
    endpoint = f"{SEERR_URL}/api/v1/request/{request_id}"
    headers = {"X-Api-Key": SEERR_API_KEY}
    try:
        async with session.delete(endpoint, headers=headers, timeout=aiohttp.ClientTimeout(total=5)) as resp:
            log.info("Canceled Jellyseerr request %s (HTTP %d)", request_id, resp.status)
            return resp.status in (200, 204)
    except Exception as exc:
        log.error("Error canceling Jellyseerr request %s: %s", request_id, exc)
        return False


async def _cleanup_arr_entry(
    session: aiohttp.ClientSession, media_type: str, tmdb_id: int | str, tvdb_id: int | str | None
) -> None:
    """Remove newly auto-approved media from Sonarr or Radarr to stop any download grabs."""
    if media_type == "tv" and tvdb_id:
        try:
            s_url = f"{SONARR_URL}/api/v3/series?tvdbId={tvdb_id}"
            headers = {"X-Api-Key": SONARR_API_KEY}
            async with session.get(s_url, headers=headers, timeout=aiohttp.ClientTimeout(total=5)) as resp:
                if resp.status == 200:
                    items = await resp.json()
                    for item in items:
                        sid = item.get("id")
                        if sid:
                            del_url = f"{SONARR_URL}/api/v3/series/{sid}?deleteFiles=false"
                            async with session.delete(del_url, headers=headers) as d_resp:
                                log.info("Removed series %s from Sonarr: HTTP %d", sid, d_resp.status)
        except Exception as exc:
            log.error("Failed cleaning up series from Sonarr for tvdb %s: %s", tvdb_id, exc)

    elif media_type == "movie" and tmdb_id:
        try:
            r_url = f"{RADARR_URL}/api/v3/movie?tmdbId={tmdb_id}"
            headers = {"X-Api-Key": RADARR_API_KEY}
            async with session.get(r_url, headers=headers, timeout=aiohttp.ClientTimeout(total=5)) as resp:
                if resp.status == 200:
                    items = await resp.json()
                    for item in items:
                        mid = item.get("id")
                        if mid:
                            del_url = f"{RADARR_URL}/api/v3/movie/{mid}?deleteFiles=false"
                            async with session.delete(del_url, headers=headers) as d_resp:
                                log.info("Removed movie %s from Radarr: HTTP %d", mid, d_resp.status)
        except Exception as exc:
            log.error("Failed cleaning up movie from Radarr for tmdb %s: %s", tmdb_id, exc)


@seerr_routes.get("/api/webhook/jellyseerr")
async def jellyseerr_webhook_status(_request: web.Request) -> web.Response:
    """Healthcheck probe for Jellyseerr webhook configuration."""
    return web.json_response(
        {
            "ok": True,
            "service": "jellyseerr-streaming-interceptor",
            "region": SEERR_REGION,
            "blocked_providers": list(BLOCKED_STREAMING_PROVIDERS.values()),
        }
    )


@seerr_routes.post("/api/webhook/jellyseerr")
async def jellyseerr_webhook_handler(request: web.Request) -> web.Response:
    """Handle Jellyseerr request webhooks and intercept titles available on streaming."""
    if err := _check_webhook_guard(request, "jellyseerr"):
        return err
    try:
        payload = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON"}, status=400)

    notif_type = payload.get("notification_type") or payload.get("event") or ""
    log.info("Received Jellyseerr webhook: event=%s", notif_type)

    if notif_type == "TEST_NOTIFICATION":
        return web.json_response({"ok": True, "message": "Test notification received"})

    if notif_type not in ("MEDIA_PENDING", "MEDIA_AUTO_APPROVED", "MEDIA_APPROVED"):
        return web.json_response({"ok": True, "ignored": notif_type})

    media = payload.get("media", {})
    req_info = payload.get("request", {})
    media_type = media.get("media_type") or payload.get("media_type") or "movie"
    tmdb_id = media.get("tmdbId") or payload.get("media_tmdbid") or payload.get("tmdbId")
    tvdb_id = media.get("tvdbId") or payload.get("media_tvdbid") or payload.get("tvdbId")
    request_id = req_info.get("request_id") or payload.get("request_id")
    subject = payload.get("subject") or f"{media_type.capitalize()} ID {tmdb_id}"
    username = req_info.get("requestedBy_username") or payload.get("requestedBy_username") or "Owner"

    if not tmdb_id:
        log.warning("Jellyseerr webhook missing tmdbId, skipping: %s", payload)
        return web.json_response({"ok": True, "skipped": "no_tmdb_id"})

    async with aiohttp.ClientSession() as session:
        # Fallback / Normal Route: Check if on another streaming service or proceed to Sonarr/Radarr
        matched_provider = await _check_watch_providers(session, media_type, tmdb_id)
        if matched_provider and matched_provider in ("Disney+", "Amazon Prime Video"):
            log.warning(
                "Blocking request '%s' (id=%s) - on %s (%s)", subject, request_id, matched_provider, SEERR_REGION
            )
            if request_id:
                await _cancel_jellyseerr_request(session, request_id)
            await _cleanup_arr_entry(session, media_type, tmdb_id, tvdb_id)

            tg_text = (
                f"🚫 <b>Jellyseerr-Download blockiert</b>\n\n"
                f"<b>Titel:</b> {html.escape(subject)}\n"
                f"<b>Streaming-Abo:</b> {matched_provider} ({SEERR_REGION})\n"
                f"<b>Angefordert von:</b> {html.escape(str(username))}\n\n"
                f"<i>Die Anfrage wurde automatisch storniert, da der Titel in deinem {matched_provider}-Abo enthalten ist.</i>"
            )
            try:
                send_telegram(tg_text, thread_id=TOPIC_MEDIA)
            except Exception as exc:
                log.error("Failed sending Telegram alert for blocked request: %s", exc)

            return web.json_response({"ok": True, "blocked": True, "provider": matched_provider, "subject": subject})

        # Standard download path: proceed with Sonarr/Radarr
        log.info("Proceeding with standard Sonarr/Radarr download for '%s'", subject)
        tg_text = (
            f"📥 <b>Anime/Medien-Download gestartet</b>\n\n"
            f"<b>Titel:</b> {html.escape(subject)}\n"
            f"<b>Angefordert von:</b> {html.escape(str(username))}\n\n"
            f"<i>Standard Download-Workflow über Sonarr/Radarr aktiv.</i>"
        )
        try:
            send_telegram(tg_text, thread_id=TOPIC_MEDIA)
        except Exception as exc:
            log.error("Failed sending Telegram notification for standard download: %s", exc)

        return web.json_response({"ok": True, "allowed": True, "subject": subject})
