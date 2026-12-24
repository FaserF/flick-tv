"""Centralized AegisBot Telegram delivery client with minimal emergency-only fallback."""

from __future__ import annotations

import json
import logging
import os
import urllib.error
import urllib.request
from typing import Any

import aiohttp

from .telegram_notify_state import strip_html_tags

log = logging.getLogger("hub.aegisbot_client")

_EMERGENCY_KEYWORDS = (
    "disk < 50gb",
    "disk space < 50",
    "container crash",
    "oom-kill",
    "emergency:",
    "critical:",
)


def is_emergency_message(text: str, *, is_emergency: bool = False, triage_tier: str = "normal") -> bool:
    """Return True when a notification qualifies for emergency direct-API fallback."""
    if is_emergency or str(triage_tier).lower() in ("urgent", "critical"):
        return True
    lower = (text or "").lower()
    return any(kw in lower for kw in _EMERGENCY_KEYWORDS)


def resolve_aegisbot_config() -> tuple[str, str]:
    """Return (base_url, bearer_token) from environment without hardcoding private hosts."""
    base_url = (os.getenv("AEGISBOT_URL") or os.getenv("AEGISBOT_INTERNAL_URL") or "").strip().rstrip("/")
    token = (
        os.getenv("AEGISBOT_CONNECTOR_TOKEN")
        or os.getenv("AEGISBOT_TOKEN")
        or os.getenv("HERMES_CONNECTOR_TOKEN")
        or ""
    ).strip()
    return base_url, token


def _owner_chat_id(explicit_chat_id: str | int | None = None) -> str:
    if explicit_chat_id is not None and str(explicit_chat_id).strip():
        return str(explicit_chat_id).strip()
    raw = os.getenv("TELEGRAM_ALLOWED_USER_ID") or os.getenv("TELEGRAM_HOME_CHANNEL") or ""
    return raw.split(",")[0].strip()


def _emergency_telegram_post_sync(
    *,
    text: str,
    chat_id: str,
    thread_id: int | None = None,
    parse_mode: str = "HTML",
    reply_markup: dict[str, Any] | None = None,
    disable_notification: bool = False,
    message_id: int | None = None,
) -> dict[str, Any]:
    bot_token = os.getenv("TELEGRAM_BOT_TOKEN", "").strip()
    if not bot_token or not chat_id:
        return {"ok": False, "skipped": True, "reason": "emergency_credentials_missing"}
    method = "editMessageText" if message_id else "sendMessage"
    payload: dict[str, Any] = {
        "chat_id": chat_id,
        "text": text[:4096],
        "link_preview_options": {"is_disabled": True},
    }
    if parse_mode and parse_mode.lower() not in ("plain", "none"):
        payload["parse_mode"] = parse_mode
    if message_id:
        payload["message_id"] = int(message_id)
    else:
        if thread_id:
            payload["message_thread_id"] = int(thread_id)
        if disable_notification:
            payload["disable_notification"] = True
    if reply_markup:
        payload["reply_markup"] = reply_markup

    url = f"https://api.telegram.org/bot{bot_token}/{method}"
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=8) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
            return {"ok": bool(data.get("ok", True)), "via": "emergency_fallback", "result": data.get("result")}
    except urllib.error.HTTPError as exc:
        if exc.code == 400 and payload.get("parse_mode"):
            payload.pop("parse_mode", None)
            payload["text"] = strip_html_tags(text)[:4096]
            try:
                fb_req = urllib.request.Request(
                    url,
                    data=json.dumps(payload).encode("utf-8"),
                    headers={"Content-Type": "application/json"},
                    method="POST",
                )
                with urllib.request.urlopen(fb_req, timeout=8) as resp:
                    data = json.loads(resp.read().decode("utf-8", errors="replace"))
                    return {"ok": True, "via": "emergency_fallback_plain", "result": data.get("result")}
            except (urllib.error.URLError, OSError, ValueError) as fb_exc:
                log.error("Emergency Telegram plain fallback failed: %s", fb_exc)
        else:
            log.error("Emergency Telegram delivery failed: %s", exc)
    except (urllib.error.URLError, OSError, ValueError) as exc:
        log.error("Emergency Telegram delivery failed: %s", exc)
    return {"ok": False, "via": "emergency_fallback"}


def _build_aegis_payload(
    *,
    text: str,
    chat_id: str,
    thread_id: int | None,
    tag: str,
    replace_tag: str,
    triage_tier: str,
    expandable_details: str,
    reply_markup: dict[str, Any] | None,
    disable_notification: bool,
    parse_mode: str,
    topic_slug: str,
) -> dict[str, Any]:
    return {
        "text": text[:4096],
        "chat_id": chat_id or None,
        "thread_id": int(thread_id) if thread_id else None,
        "topic_slug": topic_slug or None,
        "tag": tag or None,
        "replace_tag": replace_tag or None,
        "triage_tier": triage_tier,
        "expandable_details": expandable_details or None,
        "reply_markup": reply_markup,
        "disable_notification": bool(disable_notification),
        "parse_mode": parse_mode,
    }


async def send_via_aegisbot(
    text: str,
    *,
    chat_id: str | int | None = None,
    thread_id: int | None = None,
    topic_slug: str = "",
    tag: str = "",
    replace_tag: str = "",
    triage_tier: str = "normal",
    expandable_details: str = "",
    reply_markup: dict[str, Any] | None = None,
    disable_notification: bool = False,
    parse_mode: str = "HTML",
    is_emergency: bool = False,
    message_id: int | None = None,
) -> dict[str, Any]:
    """Deliver a Telegram notification via AegisBot, falling back to direct API only for emergencies."""
    base_url, token = resolve_aegisbot_config()
    target_chat = _owner_chat_id(chat_id)
    if base_url:
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        payload = _build_aegis_payload(
            text=text,
            chat_id=target_chat,
            thread_id=thread_id,
            tag=tag,
            replace_tag=replace_tag,
            triage_tier=triage_tier,
            expandable_details=expandable_details,
            reply_markup=reply_markup,
            disable_notification=disable_notification,
            parse_mode=parse_mode,
            topic_slug=topic_slug,
        )
        try:
            async with (
                aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=8.0)) as session,
                session.post(f"{base_url}/api/v1/hermes-connector/notify", json=payload, headers=headers) as resp,
            ):
                if resp.status < 400:
                    data = await resp.json(content_type=None)
                    return {"ok": True, "via": "aegisbot", **(data if isinstance(data, dict) else {})}
                log.warning("AegisBot notify HTTP %s", resp.status)
        except (aiohttp.ClientError, TimeoutError, OSError, ValueError) as exc:
            log.warning("AegisBot notify unreachable: %s", exc)

    if is_emergency_message(text, is_emergency=is_emergency, triage_tier=triage_tier):
        return _emergency_telegram_post_sync(
            text=text,
            chat_id=target_chat,
            thread_id=thread_id,
            parse_mode=parse_mode,
            reply_markup=reply_markup,
            disable_notification=disable_notification,
            message_id=message_id,
        )
    log.debug("Non-emergency Telegram delivery skipped (AegisBot unavailable/unconfigured)")
    return {"ok": False, "skipped": True, "reason": "aegisbot_unavailable"}


def send_via_aegisbot_sync(
    text: str,
    *,
    chat_id: str | int | None = None,
    thread_id: int | None = None,
    topic_slug: str = "",
    tag: str = "",
    replace_tag: str = "",
    triage_tier: str = "normal",
    expandable_details: str = "",
    reply_markup: dict[str, Any] | None = None,
    disable_notification: bool = False,
    parse_mode: str = "HTML",
    is_emergency: bool = False,
    message_id: int | None = None,
) -> dict[str, Any]:
    """Synchronous AegisBot delivery with emergency-only direct Telegram fallback."""
    base_url, token = resolve_aegisbot_config()
    target_chat = _owner_chat_id(chat_id)
    if base_url:
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        payload = _build_aegis_payload(
            text=text,
            chat_id=target_chat,
            thread_id=thread_id,
            tag=tag,
            replace_tag=replace_tag,
            triage_tier=triage_tier,
            expandable_details=expandable_details,
            reply_markup=reply_markup,
            disable_notification=disable_notification,
            parse_mode=parse_mode,
            topic_slug=topic_slug,
        )
        req = urllib.request.Request(
            f"{base_url}/api/v1/hermes-connector/notify",
            data=json.dumps(payload).encode("utf-8"),
            headers=headers,
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=8) as resp:
                data = json.loads(resp.read().decode("utf-8", errors="replace"))
                return {"ok": True, "via": "aegisbot", **(data if isinstance(data, dict) else {})}
        except (urllib.error.URLError, OSError, ValueError) as exc:
            log.warning("AegisBot sync notify failed: %s", exc)

    if is_emergency_message(text, is_emergency=is_emergency, triage_tier=triage_tier):
        return _emergency_telegram_post_sync(
            text=text,
            chat_id=target_chat,
            thread_id=thread_id,
            parse_mode=parse_mode,
            reply_markup=reply_markup,
            disable_notification=disable_notification,
            message_id=message_id,
        )
    log.debug("Non-emergency sync Telegram delivery skipped (AegisBot unavailable/unconfigured)")
    return {"ok": False, "skipped": True, "reason": "aegisbot_unavailable"}
