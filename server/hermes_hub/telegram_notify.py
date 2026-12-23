import asyncio
import json
import logging
import os
import re
import urllib.error
import urllib.request
from typing import Any

log = logging.getLogger(__name__)

_DEDUP_CACHE: dict[str, float] = {}
DEDUP_TTL_SECONDS = 300.0


def convert_hermes_card_for_telegram(text: str) -> tuple[str, dict[str, Any] | None]:
    """Parse ```hermes-card JSON blocks and convert into Telegram inline button matrix."""
    match = re.search(r"```hermes-card\s*\n(.*?)\n```", text, flags=re.DOTALL)
    if not match:
        return text, None
    clean_text = re.sub(r"```hermes-card\s*\n.*?\n```", "", text, flags=re.DOTALL).strip()
    try:
        data = json.loads(match.group(1))
        card_type = data.get("type")
        if card_type == "tv_remote":
            kb = [
                [
                    {"text": "⚡ Power", "callback_data": "ha:remote:POWER"},
                    {"text": "🏠 Home", "callback_data": "ha:remote:HOME"},
                    {"text": "↩️ Back", "callback_data": "ha:remote:BACK"},
                ],
                [{"text": "⬆️ Hoch", "callback_data": "ha:remote:DPAD_UP"}],
                [
                    {"text": "⬅️ Links", "callback_data": "ha:remote:DPAD_LEFT"},
                    {"text": "⏺️ OK", "callback_data": "ha:remote:DPAD_CENTER"},
                    {"text": "➡️ Rechts", "callback_data": "ha:remote:DPAD_RIGHT"},
                ],
                [{"text": "⬇️ Runter", "callback_data": "ha:remote:DPAD_DOWN"}],
                [
                    {"text": "🔉 Vol -", "callback_data": "ha:remote:VOLUME_DOWN"},
                    {"text": "🔇 Mute", "callback_data": "ha:remote:MUTE"},
                    {"text": "🔊 Vol +", "callback_data": "ha:remote:VOLUME_UP"},
                ],
            ]
            return clean_text, {"inline_keyboard": kb}
        if card_type == "inline_keyboard" and "buttons" in data:
            kb = []
            for row in data.get("buttons", []):
                r = []
                for btn in row:
                    item: dict[str, Any] = {"text": btn.get("text", "Aktion")}
                    if btn.get("url"):
                        item["url"] = btn["url"]
                    elif btn.get("callback_data"):
                        item["callback_data"] = btn["callback_data"]
                    elif btn.get("action"):
                        item["callback_data"] = btn["action"]
                    r.append(item)
                if r:
                    kb.append(r)
            if kb:
                return clean_text, {"inline_keyboard": kb}
        if card_type == "action_card" or card_type == "triage_card":
            kb = []
            # Render groups / batch actions first
            for g in data.get("groups", []):
                label = g.get("label") or g.get("text", "Gruppe")
                cb = g.get("action") or g.get("callback_data", "noop")
                kb.append([{"text": f"📦 {label}", "callback_data": cb}])
            # Render individual action items
            for it in data.get("items", []):
                label = it.get("label") or it.get("text") or it.get("title", "Item")
                cb = it.get("action") or it.get("callback_data", "noop")
                kb.append([{"text": label, "callback_data": cb}])
            if kb:
                return clean_text, {"inline_keyboard": kb}
        if card_type == "device_toggle" and "devices" in data:
            kb = []
            for d in data["devices"]:
                eid = d.get("entity_id", "")
                name = d.get("name", "Gerät")
                state = d.get("state", "on")
                toggle_label = f"🔄 {name} umschalten ({state.upper()})"
                kb.append([{"text": toggle_label, "callback_data": f"ha:toggle:{eid}"}])
            return clean_text, {"inline_keyboard": kb}
    except Exception as exc:
        log.debug("Hermes card parsing for Telegram ignored: %s", exc)
    return text, None


def _is_emergency_text(text: str) -> bool:
    """Detect critical system emergencies (e.g. disk < 50GB, container crash, OOM) from message content."""
    lower = (text or "").lower()
    return any(
        kw in lower
        for kw in ("disk < 50gb", "disk space < 50", "container crash", "oom-kill", "emergency:", "critical:")
    )


def _synthesize_autonomous_content(text: str) -> str:
    """Use lightweight fast AI rewriting via OmniRoute to eliminate robotic/static notification templates.

    Transforms rigid strings like '[CRITICAL] ...' into natural, concise executive briefings.
    Falls back gracefully to the original text if offline, too short, or formatted with HTML/hermes-card.
    """
    clean = (text or "").strip()
    if not clean or len(clean) < 25 or "```hermes-card" in clean or "parse_mode" in clean:
        return clean

    omni_url = os.getenv("OMNIROUTE_URL", "http://omniroute:20128/v1").rstrip("/") + "/chat/completions"
    omni_key = os.getenv("OMNIROUTE_API_KEY") or os.getenv("OMNIROUTE_HERMES_API_KEY") or ""
    headers = {"Content-Type": "application/json"}
    if omni_key:
        headers["Authorization"] = f"Bearer {omni_key}"

    prompt = (
        "Du bist Hermes, Fabians persönlicher KI-Chief of Staff. "
        "Formuliere folgende System-/Ereignisnachricht intelligent, professionell, prägnant und situativ passend (auf Deutsch) um. "
        "Kein statisches Robot-Template, keine Floskeln, keine Einleitungen wie 'Hier ist deine Nachricht', keine Wiederholung von Roh-JSON. "
        "Maximal 1 bis 3 klare Sätze mit den wesentlichen Fakten und Handlungsoptionen:\n\n"
        f"{clean[:600]}"
    )
    req_body = {
        "model": "fast",
        "messages": [{"role": "user", "content": prompt}],
        "max_tokens": 120,
        "temperature": 0.4,
    }
    try:
        req = urllib.request.Request(
            omni_url, data=json.dumps(req_body).encode("utf-8"), headers=headers, method="POST"
        )
        with urllib.request.urlopen(req, timeout=3.5) as resp:
            if resp.status == 200:
                data = json.loads(resp.read().decode("utf-8"))
                choice = data.get("choices", [{}])[0].get("message", {}).get("content", "").strip()
                if choice and len(choice) > 10 and not choice.startswith("{"):
                    return choice
    except Exception:
        pass
    return clean


def send_telegram(
    html_text: str,
    thread_id: int | None = None,
    deduplicate: bool = True,
    reply_markup: dict[str, Any] | None = None,
    check_web_presence: bool = True,
    is_emergency: bool = False,
    ai_synthesize: bool = True,
) -> None:
    try:
        now = asyncio.get_running_loop().time()
    except RuntimeError:
        import time

        now = time.time()

    effective_emergency = is_emergency or _is_emergency_text(html_text)

    # Smart Presence Suppression:
    # If Owner has the web dashboard open and focused, suppress mobile Telegram pings
    # and display non-intrusive in-app notifications via SSE unless it is an emergency bypass.
    if check_web_presence and not effective_emergency:
        try:
            from .calls import broadcast_event, is_user_actively_present

            if is_user_actively_present():
                clean_preview = re.sub(r"<[^>]+>", "", html_text).strip()
                broadcast_event(
                    "notification.in_app",
                    {
                        "title": "Hermes Update",
                        "message": clean_preview[:240],
                        "thread_id": thread_id,
                    },
                )
                log.info(
                    "User actively present on Web Dashboard; routed to in-app SSE notification: %s", clean_preview[:50]
                )
                return
        except Exception as exc:
            log.debug("Presence check skipped: %s", exc)

    if deduplicate:
        # Purge stale cache entries
        stale = [k for k, ts in _DEDUP_CACHE.items() if now - ts > DEDUP_TTL_SECONDS]
        for k in stale:
            _DEDUP_CACHE.pop(k, None)

        msg_sig = f"{thread_id}:{html_text.strip()}"
        last_sent = _DEDUP_CACHE.get(msg_sig, 0.0)
        if now - last_sent < DEDUP_TTL_SECONDS:
            log.info("Deduplicating Telegram alert (sent %.1fs ago): %s", now - last_sent, html_text[:60])
            return
        _DEDUP_CACHE[msg_sig] = now

    bot_token = os.getenv("TELEGRAM_BOT_TOKEN")
    chat_id = os.getenv("TELEGRAM_ALLOWED_USER_ID", "649657901")
    if not bot_token:
        log.warning("TELEGRAM_BOT_TOKEN missing; text:\n%s", html_text)
        return

    out_text = html_text
    if ai_synthesize and not reply_markup and not effective_emergency:
        out_text = _synthesize_autonomous_content(html_text)

    url = f"https://api.telegram.org/bot{bot_token}/sendMessage"
    payload: dict[str, Any] = {
        "chat_id": chat_id,
        "text": out_text,
        "parse_mode": "HTML",
        "link_preview_options": {"is_disabled": True},
    }
    if thread_id:
        payload["message_thread_id"] = thread_id
    if reply_markup:
        payload["reply_markup"] = reply_markup

    def _do_request(req_payload: dict[str, Any]) -> None:
        req = urllib.request.Request(
            url,
            data=json.dumps(req_payload).encode("utf-8"),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        with urllib.request.urlopen(req, timeout=8):
            pass

    try:
        _do_request(payload)
    except urllib.error.HTTPError as exc:
        if exc.code == 400:
            error_details = exc.read().decode("utf-8", errors="replace")
            fallback_payload = payload.copy()
            if "message thread not found" in error_details.lower() or "thread" in error_details.lower():
                log.debug("Telegram thread %s not found in chat %s; sending without thread_id", thread_id, chat_id)
                fallback_payload.pop("message_thread_id", None)
            else:
                log.warning("Telegram HTTP 400 (Bad Request). Retrying plain text. Details: %s", error_details)
                fallback_payload.pop("parse_mode", None)
                fallback_payload["text"] = re.sub(r"<[^>]+>", "", html_text)
            try:
                _do_request(fallback_payload)
            except Exception as e:
                log.error("Failed sending Telegram fallback alert: %s", e)
        else:
            log.error("Failed sending Telegram alert: %s", exc)
    except Exception as exc:
        log.error("Failed sending Telegram alert: %s", exc)


def is_silence_window_active(now_hour: int, now_minute: int) -> bool:
    """Bedroom TTS strict silence window between 21:30 and 08:30."""
    cur_mins = now_hour * 60 + now_minute
    start_silence = 21 * 60 + 30  # 21:30
    end_silence = 8 * 60 + 30  # 08:30
    return cur_mins >= start_silence or cur_mins < end_silence


async def dispatch_bedroom_tts(message: str, target_volume: float = 0.22, is_emergency: bool = False) -> bool:
    """
    Bedroom TTS Rules:
    - Strict silence window between 21:30 and 08:30 on media_player.schlafzimmer.
    - Volume must automatically lower to 22% (0.22) before speech.
    - Emergency bypass: critical system errors (disk < 50GB, container crash) bypass silence.
    """
    import datetime
    import zoneinfo

    tz: datetime.tzinfo
    try:
        tz = zoneinfo.ZoneInfo("Europe/Berlin")
    except Exception:
        tz = datetime.timezone(datetime.timedelta(hours=1))
    now = datetime.datetime.now(tz)

    effective_emergency = is_emergency or _is_emergency_text(message)
    if not effective_emergency and is_silence_window_active(now.hour, now.minute):
        log.info("Bedroom TTS suppressed: Strict silence window active (%s Uhr)", now.strftime("%H:%M"))
        return False

    try:
        from .smart_home import call_ha_mcp_service

        # 1. Lower volume to 22%
        await call_ha_mcp_service(
            domain="media_player",
            service="volume_set",
            entity_id="media_player.schlafzimmer",
            data={"volume_level": target_volume},
        )
        # 2. TTS announce
        await call_ha_mcp_service(
            domain="tts",
            service="speak",
            entity_id="tts.google_de_de",
            data={
                "media_player_entity_id": "media_player.schlafzimmer",
                "message": message,
            },
        )
        return True
    except Exception as exc:
        log.warning("Bedroom TTS dispatch failed: %s", exc)
        return False
