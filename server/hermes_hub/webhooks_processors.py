"""Webhook event processors and formatting helpers for Paseo, Paperless-ngx, and ShieldDNS."""

from __future__ import annotations

import asyncio
import hmac
import html
import logging
import os
import re
import time
from typing import Any

import aiohttp
from aiohttp import web

from .users_context import load_topic_thread_map

log = logging.getLogger("hub.webhooks")

_MSG_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._=+/:-]{0,255}$")
_BG_SUBPROCESS_TASKS: set[asyncio.Task[None]] = set()


def is_valid_m365_message_id(msg_id: Any) -> bool:
    """Reject empty, oversized, or flag-like (leading '-') M365 message IDs."""
    return isinstance(msg_id, str) and bool(_MSG_ID_RE.fullmatch(msg_id))


def extract_webhook_token(request: web.Request, *header_names: str, allow_query: bool = True) -> str:
    """Extract a shared webhook secret from Authorization Bearer, custom headers, or query params."""
    auth_hdr = request.headers.get("Authorization", "").strip()
    if auth_hdr.lower().startswith("bearer "):
        tok = auth_hdr[7:].strip()
        if tok:
            return tok
    for hdr in header_names:
        val = request.headers.get(hdr, "").strip()
        if val:
            return val
    if allow_query:
        for param in ("secret", "token"):
            val = request.query.get(param, "").strip()
            if val:
                return val
    return ""


def verify_webhook_secret(
    provided: str,
    *configured_candidates: str,
    label: str,
) -> web.Response | None:
    """Fail-closed constant-time webhook secret check (503 if unconfigured, 401 if invalid)."""
    expected = [c.strip() for c in configured_candidates if c and c.strip()]
    if not expected:
        log.warning("Webhook %s rejected: no secret configured (fail-closed)", label)
        return web.json_response({"error": "webhook_secret_not_configured"}, status=503)
    if not provided or not any(hmac.compare_digest(provided, exp) for exp in expected):
        return web.json_response({"error": "unauthorized"}, status=401)
    return None


async def _run_bg_subprocess(cmd: list[str], *, label: str, timeout: float = 60.0) -> None:
    try:
        proc = await asyncio.create_subprocess_exec(
            *cmd,
            stdout=asyncio.subprocess.DEVNULL,
            stderr=asyncio.subprocess.DEVNULL,
        )
        try:
            await asyncio.wait_for(proc.wait(), timeout=timeout)
        except TimeoutError:
            proc.kill()
            await proc.wait()
            log.warning("Background subprocess %s timed out after %.0fs", label, timeout)
    except OSError as exc:
        log.warning("Failed spawning %s: %s", label, exc)


def spawn_bg_subprocess(cmd: list[str], *, label: str, timeout: float = 60.0) -> None:
    """Schedule a reaped background subprocess on the running event loop."""
    try:
        loop = asyncio.get_running_loop()
    except RuntimeError:
        log.debug("Skipping background subprocess %s outside event loop", label)
        return
    task = loop.create_task(_run_bg_subprocess(cmd, label=label, timeout=timeout))
    _BG_SUBPROCESS_TASKS.add(task)
    task.add_done_callback(_BG_SUBPROCESS_TASKS.discard)

_TOPIC_MAP = load_topic_thread_map()
TOPIC_CODE = int(_TOPIC_MAP.get("code", 0) or 0)
TOPIC_MEDIA = int(_TOPIC_MAP.get("smarthome", 0) or 0)
TOPIC_INFRA = int(_TOPIC_MAP.get("infra", 0) or 0)
TOPIC_OFFICE = int(_TOPIC_MAP.get("comms", 0) or 0)
TOPIC_FINANCE = int(_TOPIC_MAP.get("finance", 0) or 0)
_PASEO_ALERT_COOLDOWN: dict[str, float] = {}
PASEO_ALERT_COOLDOWN_SEC = 1800.0


def process_paseo_event(data: dict, *, send_telegram_fn: Any = None) -> bool:
    """Normalize and format Paseo event, dispatching to Telegram TOPIC_CODE."""
    if send_telegram_fn is None:
        from . import webhooks

        send_telegram_fn = webhooks._send_telegram

    payload = data.get("payload") or data.get("message", {}).get("payload") or data
    notification = payload.get("notification") or {}
    notif_data = notification.get("data") or {}

    node = data.get("node") or data.get("hostname") or notif_data.get("serverId") or "paseo"
    reason = payload.get("reason") or notif_data.get("reason")
    event = data.get("event") or (
        "agent.completed"
        if reason == "finished"
        else "agent.failed"
        if reason == "error"
        else "agent.stalled"
        if reason == "stalled"
        else "permission.requested"
        if reason == "permission"
        else data.get("type") or "status"
    )

    agent_id = str(
        data.get("agent_id") or payload.get("agentId") or data.get("sessionID") or notif_data.get("agentId") or ""
    )
    agent_name = str(data.get("agent_name") or data.get("agent") or notification.get("title") or "Paseo Agent")
    prompt = str(data.get("prompt") or data.get("task") or notification.get("body") or "")
    error_msg = str(
        data.get("error") or (notification.get("body") if event in ("agent.failed", "session.error") else "")
    )
    tool = str(data.get("tool") or payload.get("tool") or "")
    command = str(
        data.get("command")
        or data.get("details")
        or (notification.get("body") if event in ("permission.requested", "permission.updated") else "")
    )

    is_stall = (
        event in ("agent.stalled", "session.stalled")
        or reason == "stalled"
        or "stalled >" in error_msg.lower()
        or "without output" in error_msg.lower()
        or "stalled >" in prompt.lower()
    )
    err_low = error_msg.lower()
    transient_kws = (
        "cannot connect to api",
        "resource_pressure",
        "temporarily unavailable",
        "overloaded",
        "503",
        "502",
        "504",
        "413",
        "rate limit",
        "timeout",
        "econnreset",
        "socket hang up",
        "connection refused",
        "fetch failed",
        "omniroute",
    )
    is_transient_err = any(kw in err_low for kw in transient_kws)
    is_bg_autofix = any(kw in (agent_name + " " + prompt).lower() for kw in ("fix ui exception", "chat audit"))

    if event == "agent.completed" and not is_bg_autofix:
        text = (
            f"✅ <b>Paseo Agent Completed [<code>{html.escape(node)}</code>]</b>\n\n<b>{html.escape(agent_name)}</b>"
            + (f" (<code>{html.escape(agent_id[:12])}</code>)" if agent_id else "")
            + "\n"
            + (f"Task: <i>{html.escape(prompt[:200])}</i>\n" if prompt else "")
        )
    elif is_stall or is_transient_err or event == "session.idle":
        text = ""
    elif (event in ("agent.failed", "session.error") or error_msg) and not is_bg_autofix:
        text = (
            f"🚨 <b>Paseo Agent Error [<code>{html.escape(node)}</code>]</b>\n\n<b>{html.escape(agent_name)}</b>"
            + (f" (<code>{html.escape(agent_id[:12])}</code>)" if agent_id else "")
            + f"\nError: <pre><code>{html.escape(error_msg[:400])}</code></pre>"
        )
    elif event in ("permission.requested", "permission.updated"):
        text = (
            f"⚠️ <b>Paseo Approval Required [<code>{html.escape(node)}</code>]</b>\n\n"
            + (f"Tool: <code>{html.escape(tool)}</code>\n" if tool else "")
            + (f"Command: <pre><code>{html.escape(command[:300])}</code></pre>" if command else "")
        )
    else:
        text = ""

    if text:
        now = time.time()
        dedup_key = f"{node}:{agent_id}:{event}:{error_msg[:60]}"
        if now - _PASEO_ALERT_COOLDOWN.get(dedup_key, 0) < PASEO_ALERT_COOLDOWN_SEC:
            log.info("Paseo alert suppressed by deduplication cooldown: %s", dedup_key)
        else:
            _PASEO_ALERT_COOLDOWN[dedup_key] = now
            if len(_PASEO_ALERT_COOLDOWN) > 300:
                expired = [k for k, ts in _PASEO_ALERT_COOLDOWN.items() if now - ts > PASEO_ALERT_COOLDOWN_SEC]
                for k in expired:
                    _PASEO_ALERT_COOLDOWN.pop(k, None)
            send_telegram_fn(text.strip(), thread_id=TOPIC_CODE)

    if (
        event
        in (
            "permission.requested",
            "permission.updated",
            "agent.failed",
            "session.error",
            "agent.question",
            "agent.stalled",
        )
        or is_stall
    ):
        spawn_bg_subprocess(
            ["docker", "exec", "hermes", "python3", "/opt/data/scripts/paseo_watch.py"],
            label="paseo_watch",
        )
    return True


def _extract_paperless_doc_id(data: dict[str, Any]) -> int | None:
    """Resolve Paperless document ID from webhook payload fields or URLs."""
    for key in ("document_id", "doc_id", "id"):
        val = data.get(key)
        if val is not None and str(val).strip().isdigit():
            return int(str(val).strip())
    for url_key in ("document_url", "download_url", "doc_url"):
        raw = str(data.get(url_key) or "")
        match = re.search(r"/documents/(\d+)(?:/|$|\?)", raw)
        if match:
            return int(match.group(1))
    return None


async def _post_finance_hub_paperless_sync(doc_id: Any) -> None:
    """Send newly consumed Paperless document ID to HA Finance Hub."""
    ha_url = (os.getenv("HA_URL") or os.getenv("HASS_URL") or "").strip().rstrip("/")
    ha_token = (os.getenv("HA_TOKEN") or os.getenv("HOME_ASSISTANT_TOKEN") or os.getenv("HASS_TOKEN") or "").strip()
    paperless_url = (os.getenv("PAPERLESS_URL") or "http://127.0.0.1:8090").strip().rstrip("/")
    paperless_token = (os.getenv("PAPERLESS_API_TOKEN") or os.getenv("PAPERLESS_TOKEN") or "").strip()
    if not (ha_url and ha_token and paperless_token):
        return

    payload: dict[str, Any] = {"paperless_url": paperless_url, "api_token": paperless_token, "dry_run": False}
    if doc_id is not None:
        try:
            payload["document_id"] = int(doc_id)
        except (TypeError, ValueError) as exc:
            log.debug("Ignoring non-numeric paperless doc_id %r: %s", doc_id, exc)

    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=20)) as session:
            headers = {"Authorization": f"Bearer {ha_token}", "Content-Type": "application/json"}
            async with session.post(
                f"{ha_url}/api/services/finance_hub/sync_paperless", headers=headers, json=payload
            ) as resp:
                if resp.status >= 400:
                    log.warning("Finance Hub Paperless sync returned HTTP %d", resp.status)
    except Exception as exc:
        log.warning("Finance Hub Paperless sync failed: %s", exc)


async def _run_paperless_pipeline(doc_id: Any) -> None:
    """Run OmniRoute beleg-ocr, AI tax classifier, then sync into HA Finance Hub."""
    from .beleg_ocr_bridge import run_beleg_ocr_for_document
    from .tax_classifier import classify_tax_document

    await run_beleg_ocr_for_document(doc_id)
    await classify_tax_document(doc_id)
    await _post_finance_hub_paperless_sync(doc_id)


def _schedule_paperless_pipeline(doc_id: Any) -> None:
    """Schedule background beleg-ocr + Finance Hub sync without blocking webhook response."""
    try:
        asyncio.create_task(_run_paperless_pipeline(doc_id))
    except RuntimeError as exc:
        log.debug("Skipping paperless pipeline task outside event loop: %s", exc)


def _trigger_finance_hub_paperless_sync(doc_id: Any) -> None:
    """Fire-and-forget sync of newly consumed Paperless documents into HA Finance Hub."""
    try:
        asyncio.create_task(_post_finance_hub_paperless_sync(doc_id))
    except RuntimeError as exc:
        log.debug("Skipping finance_hub sync outside event loop: %s", exc)


def format_shielddns_event(data: dict[str, Any]) -> tuple[str, bool]:
    """Format a ShieldDNS webhook event into HTML text and whether Telegram should be notified."""
    event = data.get("event", "security_alert")
    title = data.get("title", "ShieldDNS Sicherheitsmeldung")
    node = data.get("node", "shielddns")
    details = data.get("details") or {}
    client_ip = details.get("client_ip", "")
    reason = details.get("reason", "")
    domain = details.get("domain", "")
    target = details.get("target", "")
    notify_telegram = True

    if event == "client_blocked":
        notify_telegram = False
        text = f"🚫 ShieldDNS: Client blockiert | Node: {node} | Client IP: {client_ip} | Grund: {reason}" + (
            f" | Ziel: {target}" if target else ""
        )
        log.info("ShieldDNS client blocked (internal for Hermes only, Telegram suppressed): %s", text)
        try:
            from .telemetry_events import record_event

            record_event(
                app="shielddns",
                platform="security",
                device_id=str(node),
                event_type="client_blocked",
                action="block",
                metadata={"client_ip": client_ip, "reason": reason, "target": target, "title": title},
            )
        except Exception as telem_err:
            log.debug("Failed recording shielddns telemetry event: %s", telem_err)
    elif event == "dns_rebinding":
        text = (
            f"🛡️ <b>ShieldDNS: DNS-Rebinding / SSRF abgewehrt</b>\n\n<b>Node:</b> <code>{html.escape(str(node))}</code>\n"
            + (f"<b>Client IP:</b> <code>{html.escape(str(client_ip))}</code>\n" if client_ip else "")
            + (f"<b>Domain:</b> <code>{html.escape(str(domain))}</code>\n" if domain else "")
            + (f"<b>Detail:</b> {html.escape(str(reason))}\n" if reason else "")
        )
    elif event == "upstream_failover":
        dropped, active = (
            details.get("dropped_upstreams", []),
            details.get("active_upstreams", []) + details.get("active_dot", []),
        )
        text = f"⚠️ <b>ShieldDNS: Upstream Resolver Failover</b>\n\n<b>Node:</b> <code>{html.escape(str(node))}</code>\n<b>Ausgefallen:</b> {html.escape(', '.join(str(d) for d in dropped))}\n<b>Aktiv:</b> {html.escape(', '.join(str(a) for a in active)) or 'Keine (Alle Resolver down!)'}\n"
    elif event == "cluster_failover":
        primary, err = details.get("primary_url", ""), details.get("error", "")
        text = f"🔄 <b>ShieldDNS: Cluster Primary ausgefallen</b>\n\n<b>Node:</b> <code>{html.escape(str(node))}</code>\n<b>Primary:</b> <code>{html.escape(str(primary))}</code>\n<b>Fehler:</b> {html.escape(str(err))}\n<i>Betrieb im autonomen Failover-Modus aktiv.</i>"
    elif event == "cluster_recovered":
        primary = details.get("primary_url", "")
        text = f"✅ <b>ShieldDNS: Cluster Primary wiederhergestellt</b>\n\n<b>Node:</b> <code>{html.escape(str(node))}</code>\n<b>Primary:</b> <code>{html.escape(str(primary))}</code>\n<i>Replica-Synchronisierung ist wieder synchron.</i>"
    else:
        text = (
            f"🛡️ <b>ShieldDNS: {html.escape(str(title))}</b>\n\n<b>Node:</b> <code>{html.escape(str(node))}</code>\n<b>Event:</b> <code>{html.escape(str(event))}</code>\n"
            + (f"<b>Info:</b> {html.escape(str(reason))}\n" if reason else "")
        )
    return text.strip(), notify_telegram
