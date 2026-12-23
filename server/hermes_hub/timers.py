"""Cross-Device Timer & Reminder Scheduler + Native Gemini Action Interceptor."""

from __future__ import annotations

import asyncio
import html
import json
import logging
import os
import re
import time
import urllib.request
import uuid
from typing import Any

from aiohttp import web

from .mobile_link import (
    _check_mobile_auth,
    dispatch_mobile_command,
    normalize_device_id,
)
from .notifications import dispatch_push_notification
from .timers_helpers import (  # noqa: F401
    fetch_power_reply,
    fetch_weather_reply,
    format_duration,
    parse_duration_seconds,
)
from .webhooks import TOPIC_OFFICE

log = logging.getLogger("hub.timers")
timer_routes = web.RouteTableDef()

# Active timers: timer_id -> dict
_ACTIVE_TIMERS: dict[str, dict[str, Any]] = {}
_TIMER_TASKS: dict[str, asyncio.Task[None]] = {}


def _send_telegram_with_silent(
    html_text: str,
    thread_id: int | None = None,
    silent: bool = False,
) -> None:
    bot_token = os.getenv("TELEGRAM_BOT_TOKEN")
    chat_id = os.getenv("TELEGRAM_ALLOWED_USER_ID", "649657901").split(",")[0].strip()
    if not bot_token or not chat_id:
        return
    payload: dict[str, Any] = {
        "chat_id": chat_id,
        "text": html_text,
        "parse_mode": "HTML",
        "disable_web_page_preview": True,
        "disable_notification": bool(silent),
    }
    if thread_id:
        payload["message_thread_id"] = thread_id
    try:
        req = urllib.request.Request(
            f"https://api.telegram.org/bot{bot_token}/sendMessage",
            data=json.dumps(payload).encode("utf-8"),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        with urllib.request.urlopen(req, timeout=8):
            pass
    except Exception as exc:
        log.warning("Telegram timer alert failed: %s", exc)


async def _fire_timer_when_due(timer_id: str) -> None:
    record = _ACTIVE_TIMERS.get(timer_id)
    if not record:
        return
    delay_sec = max(0.0, float(record["fires_at"]) - time.time())
    try:
        await asyncio.sleep(delay_sec)
    except asyncio.CancelledError:
        return

    record = _ACTIVE_TIMERS.get(timer_id)
    if not record or record.get("status") != "running":
        return

    record["status"] = "completed"
    origin_device = str(record.get("origin_device_id") or "all").strip()
    origin_platform = str(record.get("origin_platform") or "web").lower()
    label = str(record.get("label") or "Hermes Timer")
    kind = str(record.get("kind") or "timer")
    dur_str = format_duration(int(record.get("seconds") or 0))
    icon = "🔔" if kind == "reminder" else "⏱️"
    title = f"{icon} {label} ({dur_str})"
    body = f"Your {kind} '{label}' ({dur_str}) requested on {origin_device} has finished!"

    log.info("Timer %s fired! Origin=%s (%s)", timer_id, origin_device, origin_platform)

    if origin_platform == "telegram" or origin_device == "telegram":
        _send_telegram_with_silent(
            f"{icon} <b>{html.escape(title)}</b>\n{html.escape(body)}",
            thread_id=TOPIC_OFFICE,
            silent=False,
        )
    else:
        await dispatch_push_notification(
            target=origin_device if origin_device and origin_device != "web" else "all",
            title=title,
            body=body,
            category="timer_alert",
            data={"timer_id": timer_id, "origin_device_id": origin_device, "loud": True},
            notify_telegram=False,
        )
        _send_telegram_with_silent(
            f"🔕 <i>[Silent Sync • {html.escape(origin_device)}]</i>\n"
            f"{icon} <b>{html.escape(title)}</b>\n{html.escape(body)}",
            thread_id=TOPIC_OFFICE,
            silent=True,
        )


def schedule_cross_device_timer(
    seconds: int,
    label: str = "Hermes Timer",
    kind: str = "timer",
    origin_device_id: str = "web",
    origin_platform: str = "web",
    telegram_user_id: str = "",
) -> dict[str, Any]:
    timer_id = f"tmr_{uuid.uuid4().hex[:8]}"
    now = int(time.time())
    norm_dev = (
        normalize_device_id(origin_device_id)
        if origin_device_id not in ("web", "telegram", "all")
        else origin_device_id
    )
    record: dict[str, Any] = {
        "id": timer_id,
        "label": label or "Hermes Timer",
        "kind": kind,
        "seconds": int(seconds),
        "created_at": now,
        "fires_at": now + int(seconds),
        "origin_device_id": norm_dev,
        "origin_platform": origin_platform,
        "telegram_user_id": telegram_user_id,
        "status": "running",
    }
    _ACTIVE_TIMERS[timer_id] = record
    task = asyncio.create_task(_fire_timer_when_due(timer_id))
    _TIMER_TASKS[timer_id] = task
    return record


async def try_intercept_native_assistant_command(
    message: str,
    origin_device_id: str = "web",
    origin_platform: str = "web",
) -> str | None:
    """Intercept natural-language timer/reminder/device commands from ANY platform (Web, Windows, Android, Telegram)."""
    import datetime

    text = message.strip()
    lower = text.lower()

    if lower in ("uhrzeit", "zeit", "time") or re.search(
        r"\b(wie\s+spät|wie\s+viel\s+uhr|uhrzeit|what\s+time\s+is\s+it)\b", lower
    ):
        return f"Es ist {datetime.datetime.now().strftime('%H:%M')} Uhr."

    weekdays = ["Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag"]
    months = [
        "Januar",
        "Februar",
        "März",
        "April",
        "Mai",
        "Juni",
        "Juli",
        "August",
        "September",
        "Oktober",
        "November",
        "Dezember",
    ]
    if lower in ("datum", "date") or re.search(
        r"\b(welcher\s+tag|welches\s+datum|heutiges\s+datum|what\s+day|today's\s+date)\b", lower
    ):
        now = datetime.datetime.now()
        return f"Heute ist {weekdays[now.weekday()]}, der {now.day}. {months[now.month - 1]} {now.year}."

    if re.search(r"\b(wer\s+bist\s+du|was\s+bist\s+du|who\s+are\s+you|was\s+kannst\s+du)\b", lower):
        return "Ich bin Hermes, dein persönlicher autonomer KI-Assistent. Ich steuere dein Smart Home, verwalte deine Server, setze Timer und erledige Aufgaben für dich."

    if re.search(
        r"\b(wie\s+ist\s+das\s+wetter|wie\s+wird\s+das\s+wetter|wetterbericht|wetter\s+heute|temperatur\s+heute|wie\s+viel\s+grad|regnet\s+es)\b",
        lower,
    ):
        return fetch_weather_reply()

    if re.search(
        r"\b(stromverbrauch|aktueller\s+stromverbrauch|wie\s+viel\s+watt|wie\s+viel\s+strom|strom\s+aktuell)\b",
        lower,
    ):
        return fetch_power_reply()

    if re.match(r"^(hallo|hi|hey|servus|guten morgen|guten tag|guten abend|gute nacht)(\s+hermes)?$", lower):
        hr = datetime.datetime.now().hour
        if "nacht" in lower:
            return "Gute Nacht Owner, schlaf gut!"
        if "morgen" in lower or (5 <= hr <= 11):
            return "Guten Morgen Owner! Alles bereit für den Tag."
        if "abend" in lower or (18 <= hr <= 23):
            return "Guten Abend Owner! Wie kann ich dir helfen?"
        return "Hallo Owner! Ich bin bereit, wie kann ich dir helfen?"

    if "shisha" in lower or "kohleanzünder" in lower or "kohle an" in lower:
        from .smart_home import call_ha_mcp_service

        async def _press_shisha_ha() -> None:
            try:
                await call_ha_mcp_service("input_button", "press", "input_button.kohleanzunder_timer")
            except Exception as exc:
                log.debug("HA shisha button sync skipped: %s", exc)

        asyncio.create_task(_press_shisha_ha())
        schedule_cross_device_timer(
            seconds=600,
            label="Shisha Kohle",
            kind="timer",
            origin_device_id=origin_device_id,
            origin_platform=origin_platform,
        )
        return (
            "💨 **Shisha Kohleanzünder aktiviert**\n\n"
            "- **Dauer:** `10 Minuten`\n"
            "- **Status:** Die Kohlen glühen durch und Hermes meldet sich, sobald sie fertig sind."
        )

    is_timer = bool(
        re.search(r"\b(stell|stelle|setz|setze|set|starte|start|mach)\b.*\b(timer|countdown|wecker\s+in)\b", lower)
        or re.search(r"^(?:timer|countdown)\s+(?:auf\s+|für\s+|for\s+)?\d+", lower)
    )
    if is_timer:
        seconds = parse_duration_seconds(lower)
        if seconds and seconds > 0:
            label_match = re.search(r"(?:für|namens|for|called|named)\s+([A-Za-zÄÖÜäöüß0-9 _-]{2,30})$", text, re.I)
            label = "Hermes Timer"
            if label_match and not re.search(r"^\d+\s*(?:min|sek|sec|std|hour)", label_match.group(1), re.I):
                label = label_match.group(1).strip()

            rec = schedule_cross_device_timer(
                seconds=seconds,
                label=label,
                kind="timer",
                origin_device_id=origin_device_id,
                origin_platform=origin_platform,
            )
            if "pixel" in origin_device_id or origin_platform == "android":
                asyncio.create_task(
                    dispatch_mobile_command(
                        "set_timer",
                        {"seconds": seconds, "title": label, "skip_ui": True},
                        device_id=origin_device_id,
                    )
                )
            dur = format_duration(seconds)
            return (
                f"⏱️ **Timer Set ({dur})**\n\n"
                f"- **Label:** `{label}`\n"
                f"- **Primary Alert Target:** `{rec['origin_device_id']}` (Loud Notification)\n"
                f"- **Cross-Device Sync:** `Telegram & Secondary Peers` (Silent Notification 🔕)"
            )

    is_reminder = bool(re.search(r"\b(erinnere\s+mich|erinnerung\s+in|remind\s+me)\b", lower))
    if is_reminder:
        seconds = parse_duration_seconds(lower)
        if seconds and seconds > 0:
            rem_match = re.search(r"(?:an|dass|to|about)\s+(.+)$", text, re.I)
            label = rem_match.group(1).strip() if rem_match else "Hermes Reminder"
            rec = schedule_cross_device_timer(
                seconds=seconds,
                label=label,
                kind="reminder",
                origin_device_id=origin_device_id,
                origin_platform=origin_platform,
            )
            dur = format_duration(seconds)
            return (
                f"🔔 **Reminder Scheduled ({dur})**\n\n"
                f"- **Reminder:** `{label}`\n"
                f"- **Primary Alert Target:** `{rec['origin_device_id']}` (Loud Alert)\n"
                f"- **Cross-Device Sync:** `Telegram` (Silent Message 🔕)"
            )

    vol_pct_match = re.search(r"\b(?:lautst[äa]rke|volume)\s+(?:auf\s+|to\s+)?(\d{1,3})\s*(?:%|prozent)?\b", lower)
    if vol_pct_match:
        pct = max(0, min(100, int(vol_pct_match.group(1))))
        asyncio.create_task(dispatch_mobile_command("set_volume", {"value": str(pct)}, device_id=origin_device_id))
        return f"🔊 **Lautstärke auf {pct}% gesetzt**"

    if re.search(r"\b(lauter|louder|volume\s+up|mach\s+lauter)\b", lower):
        asyncio.create_task(
            dispatch_mobile_command("media_control", {"action": "volume_up"}, device_id=origin_device_id)
        )
        return "🔊 **Lautstärke erhöht (+)**"

    if re.search(r"\b(leiser|quieter|volume\s+down|mach\s+leiser)\b", lower):
        asyncio.create_task(
            dispatch_mobile_command("media_control", {"action": "volume_down"}, device_id=origin_device_id)
        )
        return "🔉 **Lautstärke verringert (-)**"

    if re.search(r"\b(stumm|mute|stumm\s+schalten|ton\s+aus)\b", lower):
        asyncio.create_task(dispatch_mobile_command("media_control", {"action": "mute"}, device_id=origin_device_id))
        return "🔇 **Audio stummgeschaltet**"

    if re.search(r"\b(ton\s+an|unmute|laut\s+schalten)\b", lower):
        asyncio.create_task(dispatch_mobile_command("media_control", {"action": "unmute"}, device_id=origin_device_id))
        return "🔊 **Audio wieder aktiviert**"

    return None


@timer_routes.post("/api/v1/timers/schedule")
async def api_schedule_timer(request: web.Request) -> web.Response:
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    seconds = int(body.get("seconds") or 0)
    if seconds <= 0:
        text = str(body.get("text") or body.get("message") or "")
        seconds = parse_duration_seconds(text) or 60
    rec = schedule_cross_device_timer(
        seconds=seconds,
        label=str(body.get("label") or body.get("title") or "Hermes Timer").strip(),
        kind=str(body.get("kind") or "timer").strip(),
        origin_device_id=str(body.get("origin_device_id") or request.headers.get("X-Device-Id") or "web").strip(),
        origin_platform=str(body.get("origin_platform") or "web").strip(),
        telegram_user_id=str(body.get("telegram_user_id") or "").strip(),
    )
    return web.json_response({"ok": True, "timer": rec})


@timer_routes.get("/api/v1/timers")
async def api_list_timers(request: web.Request) -> web.Response:
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    now = int(time.time())
    items = [
        {**t, "remaining_seconds": max(0, int(t["fires_at"]) - now) if t["status"] == "running" else 0}
        for t in _ACTIVE_TIMERS.values()
    ]
    items.sort(key=lambda x: x["fires_at"], reverse=True)
    return web.json_response({"ok": True, "timers": items[:30]})


@timer_routes.post("/api/v1/timers/{timer_id}/cancel")
async def api_cancel_timer(request: web.Request) -> web.Response:
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    tid = request.match_info["timer_id"]
    rec = _ACTIVE_TIMERS.get(tid)
    if not rec:
        return web.json_response({"error": "not found"}, status=404)
    rec["status"] = "cancelled"
    task = _TIMER_TASKS.pop(tid, None)
    if task:
        task.cancel()
    return web.json_response({"ok": True, "timer": rec})


@timer_routes.post("/api/v1/timers/{timer_id}/stop")
async def api_stop_timer(request: web.Request) -> web.Response:
    if not _check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    tid = request.match_info["timer_id"]
    rec = _ACTIVE_TIMERS.get(tid)
    if not rec:
        return web.json_response({"error": "not found"}, status=404)
    rec["status"] = "stopped"
    task = _TIMER_TASKS.pop(tid, None)
    if task:
        task.cancel()
    return web.json_response({"ok": True, "timer": rec})
