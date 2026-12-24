"""High-Signal Event-Driven Webhooks for Hermes Agent Hub."""

from __future__ import annotations

import asyncio
import base64
import hmac
import html
import json
import logging
import os
import subprocess
import time

from aiohttp import web

from .security import is_safe_url, webhook_rate_limiter
from .telegram_notify import send_telegram as _send_telegram
from .webhooks_processors import (  # noqa: F401
    _PASEO_ALERT_COOLDOWN,
    PASEO_ALERT_COOLDOWN_SEC,
    TOPIC_CODE,
    TOPIC_FINANCE,
    TOPIC_INFRA,
    TOPIC_MEDIA,
    TOPIC_OFFICE,
    _extract_paperless_doc_id,
    _post_finance_hub_paperless_sync,
    _run_paperless_pipeline,
    _schedule_paperless_pipeline,
    _trigger_finance_hub_paperless_sync,
    format_shielddns_event,
    process_paseo_event,
)

log = logging.getLogger("hub.webhooks")
_GMAIL_POLL_LOCK = asyncio.Lock()
webhook_routes = web.RouteTableDef()

MAX_WEBHOOK_PAYLOAD = 2 * 1024 * 1024  # 2MB


def _read_json_dict(raw: str) -> dict:
    obj = json.loads(raw) if raw else {}
    if not isinstance(obj, dict):
        raise TypeError("Expected JSON object")
    return obj


def _check_webhook_guard(request: web.Request, source: str) -> web.Response | None:
    if request.content_length and request.content_length > MAX_WEBHOOK_PAYLOAD:
        return web.json_response({"error": "Payload Too Large"}, status=413)
    client_ip = request.remote or "unknown"
    key = f"{source}:{client_ip}"
    allowed, retry_after = webhook_rate_limiter.is_allowed(key)
    if not allowed:
        log.warning("Rate limit exceeded for %s from IP %s", source, client_ip)
        return web.json_response(
            {"error": "Too Many Requests", "retry_after": retry_after},
            status=429,
            headers={"Retry-After": str(int(retry_after))},
        )
    return None


def _trigger_mail_process(provider: str, message_id: str) -> None:
    try:
        cmd = [
            "docker",
            "exec",
            "hermes",
            "python3",
            "/opt/data/scripts/mail_supervisor.py",
            "process",
            provider,
            message_id,
        ]
        subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except Exception as exc:
        log.error("Failed spawning mail supervisor for %s %s: %s", provider, message_id, exc)


def _trigger_world_state_refresh() -> None:
    try:
        subprocess.Popen(
            ["docker", "exec", "hermes", "python3", "/opt/data/scripts/world_state_engine.py"],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
    except Exception as exc:
        log.debug("Failed spawning world_state_engine: %s", exc)


@webhook_routes.get("/api/webhook/m365")
@webhook_routes.post("/api/webhook/m365")
async def m365_webhook(request: web.Request) -> web.Response:
    """Handle Microsoft Graph subscription validation and change notifications."""
    if err := _check_webhook_guard(request, "m365"):
        return err
    validation_token = request.query.get("validationToken")
    if validation_token:
        return web.Response(text=validation_token, content_type="text/plain", status=200)

    try:
        body = await request.json()
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    for ev in body.get("value", []) if isinstance(body, dict) else []:
        msg_id = (ev.get("resourceData") or {}).get("id")
        resource = str(ev.get("resource", "")).lower()
        prov = (
            "m365_hermes"
            if ("admin@example.com" in resource or "8fa45f2e-c5cb-48ca-a6c4-97975cba3de2" in resource)
            else "m365"
        )
        if ev.get("changeType") == "created" and msg_id:
            asyncio.get_event_loop().run_in_executor(None, _trigger_mail_process, prov, msg_id)
    return web.Response(status=202)


@webhook_routes.post("/api/webhook/gmail")
async def gmail_webhook(request: web.Request) -> web.Response:
    """Handle Google Cloud Pub/Sub Push Notifications for Gmail."""
    if err := _check_webhook_guard(request, "gmail"):
        return err
    secret_param = request.query.get("secret") or request.headers.get("x-goog-webhook-secret") or ""
    configured_secret = os.getenv("GMAIL_WEBHOOK_SECRET", "")
    if configured_secret and not hmac.compare_digest(secret_param, configured_secret):
        return web.Response(text="Unauthorized", status=401)

    try:
        body = await request.json()
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    decoded: dict = {}
    if isinstance(body, dict):
        msg = body.get("message")
        if isinstance(msg, dict) and "data" in msg:
            try:
                decoded = json.loads(base64.b64decode(msg["data"]).decode("utf-8"))
            except Exception as exc:
                log.warning("Could not decode base64 PubSub data: %s", exc)
        elif "emailAddress" in body:
            decoded = body

    log.info("Gmail Webhook received: %s, historyId: %s", decoded.get("emailAddress", ""), decoded.get("historyId", ""))

    async def _run_mail_poll() -> None:
        if _GMAIL_POLL_LOCK.locked():
            log.debug("Gmail poll already running; skipping duplicate webhook trigger.")
            return
        async with _GMAIL_POLL_LOCK:
            try:
                proc = await asyncio.create_subprocess_exec(
                    "docker",
                    "exec",
                    "hermes",
                    "python3",
                    "/opt/data/scripts/mail_supervisor.py",
                    "poll",
                    stdout=asyncio.subprocess.PIPE,
                    stderr=asyncio.subprocess.PIPE,
                )
                stdout, stderr = await asyncio.wait_for(proc.communicate(), timeout=60)
                if proc.returncode != 0:
                    err_snip = (stderr or stdout).decode("utf-8", errors="replace").strip()[:300]
                    log.warning("mail_supervisor poll exited rc=%s: %s", proc.returncode, err_snip)
            except TimeoutError:
                log.warning("mail_supervisor poll timed out after 60s")
            except OSError as exc:
                log.warning("Failed spawning mail supervisor for gmail webhook: %s", exc)

    asyncio.create_task(_run_mail_poll())
    return web.json_response({"ok": True})


@webhook_routes.post("/api/webhook/google-calendar")
async def google_calendar_webhook(request: web.Request) -> web.Response:
    """Handle Google Calendar Push Notifications (events.watch)."""
    if err := _check_webhook_guard(request, "google-calendar"):
        return err
    resource_state = request.headers.get("X-Goog-Resource-State", "")
    channel_token = request.headers.get("X-Goog-Channel-Token", "")
    configured_token = os.getenv("GOOGLE_CALENDAR_WEBHOOK_TOKEN", "")
    if configured_token and not hmac.compare_digest(channel_token, configured_token):
        return web.Response(text="Unauthorized", status=401)

    if resource_state in ("exists", "update"):
        asyncio.get_event_loop().run_in_executor(None, _trigger_world_state_refresh)
        log.info("Google Calendar webhook (%s): triggered background world-state refresh", resource_state)
    return web.Response(status=200)


@webhook_routes.post("/api/webhook/arr")
async def arr_webhook(request: web.Request) -> web.Response:
    """Handle Sonarr, Radarr, and Lidarr webhook events."""
    if err := _check_webhook_guard(request, "arr"):
        return err
    try:
        data = _read_json_dict(await request.text())
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    event_type = data.get("eventType")
    app_name = data.get("instanceName") or ("Sonarr" if "series" in data else "Radarr" if "movie" in data else "Arr")
    if event_type in ("Download", "Upgrade"):
        title = (data.get("movie") or {}).get("title") or (data.get("series") or {}).get("title") or "Medientitel"
        quality = (data.get("movieFile") or {}).get("quality") or (data.get("episodeFile") or {}).get("quality") or ""
        if str(app_name).strip().lower() != "sonarr":
            _send_telegram(
                f"🎬 <b>{html.escape(str(app_name))} Import abgeschlossen</b>\n\n<b>Titel:</b> {html.escape(str(title))}\n<b>Qualität:</b> <code>{html.escape(str(quality))}</code>\n<i>Bereit auf Jellyfin für Direct Play.</i>",
                thread_id=TOPIC_MEDIA,
            )
        try:
            def _append_trigger() -> None:
                with open("/data/cloudplow.trigger", "a", encoding="utf-8") as tf:
                    tf.write(f"{time.time()}\n")

            await asyncio.to_thread(_append_trigger)
            log.info("Triggered immediate Cloudplow evacuation for %s (%s)", title, event_type)
        except Exception as exc:
            log.warning("Could not write cloudplow trigger: %s", exc)
    elif event_type == "HealthIssue":
        _send_telegram(
            f"⚠️ <b>{html.escape(str(app_name))} Health Issue ({html.escape(str(data.get('level', 'Warning')))})</b>\n\n{html.escape(str(data.get('message', '')))}",
            thread_id=TOPIC_INFRA,
        )
    return web.json_response({"ok": True})


@webhook_routes.post("/api/webhook/jellyfin")
async def jellyfin_webhook(request: web.Request) -> web.Response:
    """Handle Jellyfin webhook events (Library additions, server alerts)."""
    if err := _check_webhook_guard(request, "jellyfin"):
        return err
    try:
        data = _read_json_dict(await request.text())
    except Exception:
        return web.Response(text="Invalid JSON", status=400)
    if data.get("NotificationType") == "ItemAdded":
        name, item_type, year = (
            str(data.get("Name", "Unbekannt")),
            str(data.get("ItemType", "Medium")),
            data.get("Year", ""),
        )
        _send_telegram(
            f"🍿 <b>Neu auf Jellyfin hinzugefügt</b>\n\n<b>{html.escape(item_type)}:</b> {html.escape(name)} {f'({year})' if year else ''}\n<i>Viel Spaß beim Anschauen!</i>",
            thread_id=TOPIC_MEDIA,
        )
    return web.json_response({"ok": True})


@webhook_routes.post("/api/webhook/homeassistant")
@webhook_routes.post("/api/webhook/ha")
async def homeassistant_webhook(request: web.Request) -> web.Response:
    """Handle Home Assistant critical alerts and state notifications."""
    if err := _check_webhook_guard(request, "ha"):
        return err
    try:
        data = _read_json_dict(await request.text())
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    event = data.get("event", "alert")
    title = data.get("title", "Home Assistant Meldung")
    message = data.get("message", "")
    severity = data.get("severity", "info").lower()

    icon = "🚨" if severity == "critical" else "⚠️" if severity == "warning" else "🏠"
    thread = TOPIC_INFRA if severity in ("critical", "warning") else TOPIC_MEDIA
    asyncio.get_event_loop().run_in_executor(None, _trigger_world_state_refresh)
    _send_telegram(
        f"{icon} <b>HA [{html.escape(event)}]: {html.escape(title)}</b>\n\n{html.escape(message)}", thread_id=thread
    )
    try:
        from .notifications import dispatch_push_notification

        asyncio.create_task(
            dispatch_push_notification(
                target="all",
                title=f"{icon} HA: {title}",
                body=message,
                category="homeassistant",
                data={"event": event, "severity": severity},
            )
        )
    except Exception as exc:
        log.warning("Could not dispatch HA notification to fleet: %s", exc)

    return web.json_response({"ok": True})


@webhook_routes.post("/api/webhook/oci")
async def oci_webhook(request: web.Request) -> web.Response:
    """Handle Oracle Cloud Infrastructure (OCI) Notifications and CloudEvents."""
    if err := _check_webhook_guard(request, "oci"):
        return err
    msg_type = request.headers.get("x-oci-ns-message-type", "").strip()
    raw_body = await request.text()
    data = {}
    if raw_body:
        try:
            parsed_body = json.loads(raw_body)
            data = parsed_body if isinstance(parsed_body, dict) else {"Message": raw_body}
        except Exception:
            data = {"Message": raw_body}
    log.info("OCI Webhook hit! Type header: %r, keys: %s", msg_type, list(data.keys()))

    confirmation_url = data.get("ConfirmationURL") or data.get("confirmationUrl")
    if confirmation_url or msg_type == "SubscriptionConfirmation" or data.get("Type") == "SubscriptionConfirmation":
        if confirmation_url:
            safe, reason = is_safe_url(confirmation_url, allow_tailnet=False)
            if not safe:
                log.warning("SSRF blocked OCI subscription URL %s: %s", confirmation_url, reason)
                return web.json_response({"ok": False, "error": f"SSRF blocked: {reason}"}, status=400)

            async def _confirm(url: str) -> None:
                try:
                    import aiohttp

                    async with aiohttp.ClientSession() as s:
                        await s.get(url, timeout=aiohttp.ClientTimeout(total=10))
                except Exception as exc:
                    log.error("Failed confirming OCI subscription: %s", exc)

            asyncio.create_task(_confirm(confirmation_url))
        return web.json_response({"ok": True, "confirmed": True})

    subject = data.get("Subject") or data.get("title") or "OCI Benachrichtigung"
    raw_message = data.get("Message") or data.get("message") or ""
    try:
        parsed = (
            json.loads(raw_message)
            if isinstance(raw_message, str) and raw_message.startswith(("{", "["))
            else raw_message
        )
        if isinstance(parsed, dict) and (
            ev := parsed.get("eventType") or parsed.get("alarmMetaData", [{}])[0].get("alarmName")
        ):
            subject = f"{subject} ({ev})"
        details_str = (
            json.dumps(parsed, indent=2, ensure_ascii=False)[:1200]
            if isinstance(parsed, (dict, list))
            else str(parsed)[:1200]
        )
    except Exception:
        details_str = str(raw_message)[:1200]

    _send_telegram(
        f"☁️ <b>OCI Event: {html.escape(str(subject))}</b>\n\n<pre><code>{html.escape(details_str)}</code></pre>",
        thread_id=TOPIC_INFRA,
    )
    return web.json_response({"ok": True})


@webhook_routes.post("/api/webhook/traderepublic")
async def traderepublic_webhook(request: web.Request) -> web.Response:
    """Handle Trade Republic events (order executions, dividends, price triggers) via verified handler."""
    from .trading_webhooks import traderepublic_webhook as _verified_tr_webhook

    return await _verified_tr_webhook(request)


@webhook_routes.post("/api/webhook/paseo")
async def paseo_webhook(request: web.Request) -> web.Response:
    """Handle Paseo events from all nodes (Oracle VM, Dell Worker, HA Paseo)."""
    if err := _check_webhook_guard(request, "paseo"):
        return err
    auth_hdr = request.headers.get("Authorization", "").replace("Bearer ", "").strip()
    token = auth_hdr or request.headers.get("X-Paseo-Token", "").strip() or request.query.get("token", "").strip()
    expected = os.getenv("PASEO_WEBHOOK_SECRET") or os.getenv("PASEO_KEY") or os.getenv("HUB_SHARED_SECRET", "")
    if expected and (not token or not hmac.compare_digest(token, expected)):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        data = _read_json_dict(await request.text())
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    process_paseo_event(data, send_telegram_fn=_send_telegram)
    return web.json_response({"ok": True})


@webhook_routes.post("/api/webhook/paperless")
async def paperless_webhook(request: web.Request) -> web.Response:
    """Handle Paperless-ngx post-consumption webhooks."""
    if err := _check_webhook_guard(request, "paperless"):
        return err
    auth_hdr = request.headers.get("Authorization", "").replace("Bearer ", "").strip()
    token = auth_hdr or request.headers.get("X-Paperless-Token", "").strip() or request.query.get("token", "").strip()
    expected = os.getenv("PAPERLESS_WEBHOOK_SECRET") or os.getenv("HUB_SHARED_SECRET", "")
    if expected and (not token or not hmac.compare_digest(token, expected)):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        data = _read_json_dict(await request.text())
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    title = str(data.get("title") or data.get("original_filename") or "Neues Dokument")
    correspondent, created, tags = data.get("correspondent"), data.get("created"), data.get("tags")
    download_url, doc_id = str(data.get("download_url") or ""), _extract_paperless_doc_id(data)
    if download_url and not is_safe_url(download_url, allow_tailnet=True)[0]:
        download_url = ""
    parts = [f"📄 <b>Paperless-ngx: Neues Dokument</b>\n\n<b>{html.escape(title)}</b>"]
    if correspondent:
        parts.append(f"Korrespondent: <b>{html.escape(str(correspondent))}</b>")
    if created:
        parts.append(f"Datum: {html.escape(str(created)[:10])}")
    if tags:
        parts.append(f"Tags: {html.escape(str(tags))}")
    if download_url:
        parts.append(f'\n<a href="{html.escape(download_url)}">📥 Dokument öffnen</a>')
    elif doc_id:
        parts.append(
            f'\n<a href="https://hub.example.com/documents/{html.escape(str(doc_id))}/details">📥 Dokument im Archiv ansehen</a>'
        )
    text = "\n".join(parts)

    from .webhooks_extra import register_paperless_open_loop

    _send_telegram(register_paperless_open_loop(data, text.strip()), thread_id=TOPIC_OFFICE)
    _schedule_paperless_pipeline(doc_id)
    return web.json_response({"ok": True})


@webhook_routes.post("/api/webhook/shielddns")
async def shielddns_webhook(request: web.Request) -> web.Response:
    """Handle ShieldDNS security events (threat spikes, client blocks, DNS-rebinding, failover)."""
    if err := _check_webhook_guard(request, "shielddns"):
        return err
    auth_header = request.headers.get("Authorization", "")
    expected_token = os.environ.get("HUB_SHARED_SECRET", "")
    admin_key = os.environ.get("ADMIN_API_KEY", "")
    if expected_token or admin_key:
        if not auth_header:
            return web.Response(text="Unauthorized", status=401)
        token = auth_header.replace("Bearer ", "").strip()
        match_hub = bool(expected_token) and hmac.compare_digest(token, expected_token)
        match_admin = bool(admin_key) and hmac.compare_digest(token, admin_key)
        if not (match_hub or match_admin):
            return web.Response(text="Unauthorized", status=401)

    try:
        data = _read_json_dict(await request.text())
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    text, notify_telegram = format_shielddns_event(data)
    if notify_telegram:
        _send_telegram(text, thread_id=TOPIC_INFRA)
    return web.json_response({"ok": True, "notified_telegram": notify_telegram})
