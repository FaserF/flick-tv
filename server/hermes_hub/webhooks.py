"""High-Signal Event-Driven Webhooks for Hermes Agent Hub."""

from __future__ import annotations

import asyncio
import base64
import html
import json
import logging
import os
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
    extract_webhook_token,
    format_shielddns_event,
    is_valid_m365_message_id,
    process_paseo_event,
    spawn_bg_subprocess,
    verify_webhook_secret,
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
    if not is_valid_m365_message_id(message_id):
        log.warning("Rejected invalid mail message_id for %s", provider)
        return
    spawn_bg_subprocess(
        ["docker", "exec", "hermes", "python3", "/opt/data/scripts/mail_supervisor.py", "process", provider, message_id],
        label=f"mail_supervisor:{provider}",
    )


def _trigger_world_state_refresh() -> None:
    spawn_bg_subprocess(
        ["docker", "exec", "hermes", "python3", "/opt/data/scripts/world_state_engine.py"],
        label="world_state_engine",
    )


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

    provided = extract_webhook_token(request, "x-m365-webhook-secret")
    events = body.get("value", []) if isinstance(body, dict) else []
    if not provided and isinstance(events, list) and events:
        provided = str((events[0] or {}).get("clientState") or "").strip()
    if auth_err := verify_webhook_secret(
        provided,
        os.getenv("M365_WEBHOOK_SECRET", ""),
        os.getenv("HUB_SHARED_SECRET", ""),
        label="m365",
    ):
        return auth_err

    hermes_tenant = os.getenv("M365_HERMES_TENANT_ID", "").strip().lower()
    hermes_mailbox = os.getenv("M365_HERMES_MAILBOX", "").strip().lower()
    for ev in events if isinstance(events, list) else []:
        msg_id = (ev.get("resourceData") or {}).get("id")
        resource = str(ev.get("resource", "")).lower()
        is_hermes = bool((hermes_mailbox and hermes_mailbox in resource) or (hermes_tenant and hermes_tenant in resource))
        prov = "m365_hermes" if is_hermes else "m365"
        if ev.get("changeType") == "created" and msg_id:
            if not is_valid_m365_message_id(msg_id):
                log.warning("Skipping M365 webhook event with invalid msg_id")
                continue
            _trigger_mail_process(prov, msg_id)
    return web.Response(status=202)


@webhook_routes.post("/api/webhook/gmail")
async def gmail_webhook(request: web.Request) -> web.Response:
    """Handle Google Cloud Pub/Sub Push Notifications for Gmail."""
    if err := _check_webhook_guard(request, "gmail"):
        return err
    secret_param = extract_webhook_token(request, "x-goog-webhook-secret")
    if auth_err := verify_webhook_secret(secret_param, os.getenv("GMAIL_WEBHOOK_SECRET", ""), label="gmail"):
        return auth_err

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
    if auth_err := verify_webhook_secret(
        channel_token, os.getenv("GOOGLE_CALENDAR_WEBHOOK_TOKEN", ""), label="google-calendar"
    ):
        return auth_err

    if resource_state in ("exists", "update"):
        _trigger_world_state_refresh()
        log.info("Google Calendar webhook (%s): triggered background world-state refresh", resource_state)
    return web.Response(status=200)


@webhook_routes.post("/api/webhook/arr")
async def arr_webhook(request: web.Request) -> web.Response:
    """Handle Sonarr, Radarr, and Lidarr webhook events."""
    if err := _check_webhook_guard(request, "arr"):
        return err
    if auth_err := verify_webhook_secret(
        extract_webhook_token(request, "X-Api-Key", "X-Arr-Secret"),
        os.getenv("ARR_WEBHOOK_SECRET", ""),
        os.getenv("HUB_SHARED_SECRET", ""),
        label="arr",
    ):
        return auth_err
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
    if auth_err := verify_webhook_secret(
        extract_webhook_token(request, "X-Jellyfin-Token", "X-Emby-Token"),
        os.getenv("JELLYFIN_WEBHOOK_SECRET", ""),
        os.getenv("HUB_SHARED_SECRET", ""),
        label="jellyfin",
    ):
        return auth_err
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
    if auth_err := verify_webhook_secret(
        extract_webhook_token(request, "X-HA-Webhook-Secret"),
        os.getenv("HA_WEBHOOK_SECRET", ""),
        os.getenv("HUB_SHARED_SECRET", ""),
        label="ha",
    ):
        return auth_err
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
    _trigger_world_state_refresh()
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
    if auth_err := verify_webhook_secret(
        extract_webhook_token(request, "X-OCI-Webhook-Secret"),
        os.getenv("OCI_WEBHOOK_SECRET", ""),
        os.getenv("HUB_SHARED_SECRET", ""),
        label="oci",
    ):
        return auth_err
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
    token = extract_webhook_token(request, "X-Paseo-Token")
    if auth_err := verify_webhook_secret(
        token,
        os.getenv("PASEO_WEBHOOK_SECRET", ""),
        os.getenv("PASEO_KEY", ""),
        os.getenv("HUB_SHARED_SECRET", ""),
        label="paseo",
    ):
        return auth_err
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
    token = extract_webhook_token(request, "X-Paperless-Token")
    if auth_err := verify_webhook_secret(
        token,
        os.getenv("PAPERLESS_WEBHOOK_SECRET", ""),
        os.getenv("HUB_SHARED_SECRET", ""),
        label="paperless",
    ):
        return auth_err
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
    if auth_err := verify_webhook_secret(
        extract_webhook_token(request, allow_query=False),
        os.environ.get("HUB_SHARED_SECRET", ""),
        os.environ.get("ADMIN_API_KEY", ""),
        label="shielddns",
    ):
        return auth_err

    try:
        data = _read_json_dict(await request.text())
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    text, notify_telegram = format_shielddns_event(data)
    if notify_telegram:
        _send_telegram(text, thread_id=TOPIC_INFRA)
    return web.json_response({"ok": True, "notified_telegram": notify_telegram})
