"""Bot API 9.x Telegram notification sender with tag edits, coalescing, Du-Form HTML, and TV-HUD MQTT."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import re
import time
from typing import Any

from .aegisbot_client import is_emergency_message, send_via_aegisbot_sync
from .telegram_notify_state import (
    build_bot_api9_markup,
    evaluate_semantic_coalesce,
    lookup_tag,
    maybe_publish_tv_hud_mqtt,
    normalize_du_and_html,
    record_sent_notification,
    strip_html_tags,
    upsert_tag,
)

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
                    elif btn.get("copy_text"):
                        item["copy_text"] = {"text": str(btn["copy_text"])[:256]}
                    elif btn.get("callback_data") or btn.get("action"):
                        item["callback_data"] = btn.get("callback_data") or btn.get("action")
                    r.append(item)
                if r:
                    kb.append(r)
            if kb:
                return clean_text, {"inline_keyboard": kb}
        if card_type in ("action_card", "triage_card"):
            kb = []
            for g in data.get("groups", []):
                kb.append([{"text": f"📦 {g.get('label') or g.get('text', 'Gruppe')}", "callback_data": g.get("action") or g.get("callback_data", "noop")}])
            for it in data.get("items", []):
                kb.append([{"text": it.get("label") or it.get("text") or it.get("title", "Item"), "callback_data": it.get("action") or it.get("callback_data", "noop")}])
            if kb:
                return clean_text, {"inline_keyboard": kb}
        if card_type == "device_toggle" and "devices" in data:
            kb = [
                [{"text": f"🔄 {d.get('name', 'Gerät')} umschalten ({str(d.get('state', 'on')).upper()})", "callback_data": f"ha:toggle:{d.get('entity_id', '')}"}]
                for d in data["devices"]
            ]
            return clean_text, {"inline_keyboard": kb}
    except Exception as exc:
        log.debug("Hermes card parsing for Telegram ignored: %s", exc)
    return text, None


def _is_emergency_text(text: str) -> bool:
    return is_emergency_message(text)


def _owner_chat_id() -> str:
    raw = os.getenv("TELEGRAM_ALLOWED_USER_ID") or os.getenv("TELEGRAM_HOME_CHANNEL") or ""
    return raw.split(",")[0].strip()


def _run_coro_sync(coro: Any) -> Any:
    try:
        asyncio.get_running_loop()
        return None
    except RuntimeError:
        return asyncio.run(coro)


def send_telegram(
    html_text: str,
    thread_id: int | None = None,
    deduplicate: bool = True,
    reply_markup: dict[str, Any] | None = None,
    check_web_presence: bool = True,
    is_emergency: bool = False,
    ai_synthesize: bool = True,
    *,
    tag: str | None = None,
    replace_tag: str | None = None,
    triage_tier: str = "normal",
    expandable_details: str | None = None,
    copy_buttons: list[dict[str, str]] | None = None,
    include_feedback: bool | None = None,
) -> None:
    """Send or in-place update a Du-Form HTML Telegram notification with Bot API 9.x parity."""
    _ = ai_synthesize
    now = time.time()
    effective_emergency = is_emergency or triage_tier == "urgent" or _is_emergency_text(html_text)
    effective_tier = "urgent" if effective_emergency else (triage_tier if triage_tier in ("urgent", "normal", "digest") else "normal")
    effective_tag = (replace_tag or tag or "").strip()

    if check_web_presence and not effective_emergency:
        try:
            from .calls import broadcast_event, is_user_actively_present

            if is_user_actively_present():
                clean_preview = strip_html_tags(html_text).strip()
                broadcast_event("notification.in_app", {"title": "Hermes Update", "message": clean_preview[:240], "thread_id": thread_id})
                return
        except Exception as exc:
            log.debug("Presence check skipped: %s", exc)

    if deduplicate and not effective_tag:
        for k in [k for k, ts in _DEDUP_CACHE.items() if now - ts > DEDUP_TTL_SECONDS]:
            _DEDUP_CACHE.pop(k, None)
        msg_sig = f"{thread_id}:{html_text.strip()}"
        if now - _DEDUP_CACHE.get(msg_sig, 0.0) < DEDUP_TTL_SECONDS:
            return
        _DEDUP_CACHE[msg_sig] = now

    rendered = normalize_du_and_html(html_text, expandable_details=expandable_details)
    markup = build_bot_api9_markup(
        reply_markup,
        triage_tier=effective_tier,
        copy_buttons=copy_buttons,
        include_feedback=include_feedback,
    )
    edit_target_id: int | None = None
    occ_count = 1
    if effective_tag and (existing := lookup_tag(effective_tag)):
        edit_target_id = int(existing["message_id"])
        occ_count = int(existing["occurrence_count"]) + (0 if replace_tag else 1)
    elif not effective_tag:
        dec = _run_coro_sync(evaluate_semantic_coalesce(scope_key=f"tg:{thread_id or 0}", text=html_text, triage_tier=effective_tier))
        if isinstance(dec, dict) and dec.get("should_edit") and dec.get("target_message_id"):
            edit_target_id = int(dec["target_message_id"])
            occ_count = int(dec.get("occurrence_count") or 2)
    if occ_count > 1 and f"×{occ_count}" not in rendered:
        rendered = f"{rendered}\n<i>(Aktualisiert ×{occ_count})</i>"

    notice_id = effective_tag or f"tg_{int(now * 1000)}"
    record_sent_notification(notice_id=notice_id, title="Hermes", body=rendered, topic_id=int(thread_id or 0), tag=effective_tag, triage_tier=effective_tier)
    _run_coro_sync(
        maybe_publish_tv_hud_mqtt(
            notice_id=notice_id,
            title="Hermes",
            message=rendered,
            triage_tier=effective_tier,
            occurrence_count=occ_count,
            expandable_details=expandable_details or "",
        )
    )

    chat_id = _owner_chat_id()
    data = send_via_aegisbot_sync(
        rendered[:4096],
        chat_id=chat_id,
        thread_id=thread_id,
        tag=effective_tag,
        replace_tag=str(replace_tag or ""),
        triage_tier=effective_tier,
        expandable_details=str(expandable_details or ""),
        reply_markup=markup,
        parse_mode="HTML",
        is_emergency=effective_emergency,
        message_id=edit_target_id,
    )
    mid = int(((data or {}).get("result") or {}).get("message_id") or data.get("message_id") or edit_target_id or 0)
    if effective_tag and mid > 0:
        upsert_tag(
            effective_tag,
            chat_id=chat_id,
            topic_id=int(thread_id or 0),
            message_id=mid,
            text=rendered,
            occurrence_count=occ_count,
        )


def is_silence_window_active(now_hour: int, now_minute: int) -> bool:
    """Bedroom TTS strict silence window between 21:30 and 08:30."""
    cur_mins = now_hour * 60 + now_minute
    return cur_mins >= (21 * 60 + 30) or cur_mins < (8 * 60 + 30)


async def dispatch_bedroom_tts(message: str, target_volume: float = 0.22, is_emergency: bool = False) -> bool:
    """Lower bedroom speaker volume and speak unless inside silence window without emergency."""
    import datetime
    import zoneinfo

    try:
        tz: datetime.tzinfo = zoneinfo.ZoneInfo("Europe/Berlin")
    except Exception:
        tz = datetime.timezone(datetime.timedelta(hours=1))
    now = datetime.datetime.now(tz)
    if not (is_emergency or _is_emergency_text(message)) and is_silence_window_active(now.hour, now.minute):
        return False
    try:
        from .smart_home import call_ha_mcp_service

        await call_ha_mcp_service("media_player", "volume_set", entity_id="media_player.schlafzimmer", data={"volume_level": target_volume})
        await call_ha_mcp_service("tts", "speak", entity_id="tts.google_de_de", data={"media_player_entity_id": "media_player.schlafzimmer", "message": message})
        return True
    except Exception as exc:
        log.warning("Bedroom TTS dispatch failed: %s", exc)
        return False
