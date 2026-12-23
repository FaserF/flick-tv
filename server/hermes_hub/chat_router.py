"""AI-first multi-target Chat & Voice Router for Hermes Super App."""

from __future__ import annotations

import asyncio
import logging
import re
import time
from typing import Any

from .assistant_context import get_assistant_context, get_device_room
from .intent_router import (
    INTENT_CODING,
    INTENT_CONVERSATIONAL_RAG,
    INTENT_DEVICE_CONTROL,
    INTENT_MINI_APP,
    INTENT_SMART_HOME,
    INTENT_TIMER,
    INTENT_WEB_SEARCH,
    classify_intent_with_ai,
    delegate_coding_task,
    execute_web_search,
)
from .smart_home import try_execute_instant_smarthome
from .timers import (
    _ACTIVE_TIMERS,
    _TIMER_TASKS,
    format_duration,
    try_intercept_native_assistant_command,
)

log = logging.getLogger("hub.chat_router")

MINI_APP_ALIASES: dict[str, tuple[str, str]] = {
    "smart_home_media": ("smart_home_media", "Smart Home & Media"),
    "smarthome": ("smart_home_media", "Smart Home & Media"),
    "smart home": ("smart_home_media", "Smart Home & Media"),
    "media": ("smart_home_media", "Smart Home & Media"),
    "finance": ("finance", "Finance & Depot"),
    "finanzen": ("finance", "Finance & Depot"),
    "depot": ("finance", "Finance & Depot"),
    "hermes_music": ("hermes_music", "Hermes Music"),
    "musik": ("hermes_music", "Hermes Music"),
    "music": ("hermes_music", "Hermes Music"),
    "coding_fleet": ("coding_fleet", "Coding Fleet"),
    "coding": ("coding_fleet", "Coding Fleet"),
    "code": ("coding_fleet", "Coding Fleet"),
    "briefings_news": ("briefings_news", "News & Briefings"),
    "news": ("briefings_news", "News & Briefings"),
    "briefings": ("briefings_news", "News & Briefings"),
    "knowledge_memory": ("knowledge_memory", "Knowledge & Memory"),
    "wiki": ("knowledge_memory", "Knowledge & Memory"),
    "memory": ("knowledge_memory", "Knowledge & Memory"),
    "game_seerr": ("game_seerr", "GameSeerr"),
    "games": ("game_seerr", "GameSeerr"),
    "shop_studio": ("shop_studio", "Shop Studio"),
    "shop": ("shop_studio", "Shop Studio"),
    "automations": ("automations", "Automations"),
    "control_center": ("control_center", "Control Center"),
    "monitor": ("control_center", "Control Center"),
    "remote_devices": ("remote_devices", "Remote Devices"),
    "remote": ("remote_devices", "Remote Devices"),
    "team_agora": ("team_agora", "Team Agora"),
    "agora": ("team_agora", "Team Agora"),
    "omnidesk": ("omnidesk", "OmniDesk"),
    "central_settings": ("central_settings", "Central Settings"),
    "settings": ("central_settings", "Central Settings"),
    "einstellungen": ("central_settings", "Central Settings"),
}

CONVERSATION_END_RE = re.compile(
    r"^(?:danke(?:,\s*das\s+war'?s)?|das\s+war'?s|alles\s+klar,?\s*danke|stopp\s+zuh[öo]ren|"
    r"beende\s+das\s+gespr[äa]ch|tsch[üu]ss(?:\s+hermes)?|bye(?:\s+hermes)?|that'?s\s+all|stop\s+listening)\.?$",
    re.IGNORECASE,
)


def cancel_or_list_timers_for_chat(query: str) -> dict[str, Any] | None:
    """List, cancel, or stop active timers from natural-language chat queries."""
    lower = (query or "").lower()
    now = int(time.time())
    running = [
        {**t, "remaining_seconds": max(0, int(t["fires_at"]) - now)}
        for t in _ACTIVE_TIMERS.values()
        if t.get("status") == "running"
    ]
    if re.search(r"\b(stopp|stop|abbrechen|cancel|löschen|delete|beenden|aus)\b", lower):
        if not running:
            return {
                "text": "⏱️ Es laufen aktuell keine Timer.",
                "spoken_reply": "Es laufen aktuell keine Timer.",
                "timers": [],
            }
        cancelled = []
        for t in running:
            tid = t["id"]
            _ACTIVE_TIMERS[tid]["status"] = "cancelled"
            task = _TIMER_TASKS.pop(tid, None)
            if task:
                task.cancel()
            cancelled.append(t["label"])
        names = ", ".join(cancelled)
        return {
            "text": f"⏱️ **Timer gestoppt:** {names}",
            "spoken_reply": f"Ich habe {len(cancelled)} Timer gestoppt.",
            "timers": [],
        }

    if re.search(r"\b(welche|liste|status|wie\s+lange|active|list|show)\b", lower):
        if not running:
            return {"text": "⏱️ Keine aktiven Timer.", "spoken_reply": "Es laufen aktuell keine Timer.", "timers": []}
        lines = [f"- **{t['label']}**: noch {format_duration(t['remaining_seconds'])}" for t in running]
        return {
            "text": "⏱️ **Aktive Timer:**\n" + "\n".join(lines),
            "spoken_reply": f"Es laufen {len(running)} Timer. Der nächste in {format_duration(running[0]['remaining_seconds'])}.",
            "timers": running,
        }
    return None


def resolve_mini_app(target_app_id: str, query: str) -> tuple[str, str] | None:
    """Resolve a mini-app ID and display label from AI output or user query."""
    cand = (target_app_id or "").strip().lower()
    if cand in MINI_APP_ALIASES:
        return MINI_APP_ALIASES[cand]
    lower = (query or "").lower()
    for alias, pair in MINI_APP_ALIASES.items():
        if alias in lower:
            return pair
    return None


def _is_explicit_navigation(query: str, ai_auto_nav: bool) -> bool:
    if ai_auto_nav:
        return True
    return bool(re.search(r"\b(öffne|zeig(?:\s+mir)?|wechsle\s+zu|open|show\s+me|go\s+to)\b", query, re.IGNORECASE))


async def dispatch_smart_chat_route(
    message: str,
    user_id: str,
    origin_device_id: str = "web",
    origin_platform: str = "web",
    is_voice: bool = False,
) -> dict[str, Any] | None:
    """Route an incoming chat or voice message across Timers, HA, Mini-Apps, Search, or Coding.

    Returns a structured response dict if handled directly, or None to continue to Hermes/OmniRoute LLM.
    """
    text = (message or "").strip()
    if not text:
        return None

    ctx = get_assistant_context(user_id)
    prefs = ctx.get("preferences", {})
    cont_enabled = bool(prefs.get("voice_continuation_enabled", True))
    cont_ms = int(prefs.get("voice_continuation_seconds", 8)) * 1000

    # 0. Voice conversation end detection
    if is_voice and CONVERSATION_END_RE.match(text):
        return {
            "intent": "CONVERSATION_END",
            "text": "Alles klar, bis gleich.",
            "spoken_reply": "Alles klar, bis gleich.",
            "action": None,
            "continue_listening": False,
            "continuation_window_ms": cont_ms,
        }

    # 1. Fast native timer / device command check (covers timer creation, time/date, volume)
    native_res = await try_intercept_native_assistant_command(
        text, origin_device_id=origin_device_id, origin_platform=origin_platform
    )
    if native_res:
        return {
            "intent": INTENT_TIMER,
            "text": native_res,
            "spoken_reply": native_res,
            "action": {
                "card_type": "timer",
                "title": "Hermes Timer & Device",
                "open_app_id": "smart_home_media",
                "open_app_label": "Smart Home & Timers",
                "auto_navigate": False,
            },
            "continue_listening": cont_enabled,
            "continuation_window_ms": cont_ms,
        }

    # 2. AI-first classification
    try:
        classified = await asyncio.wait_for(classify_intent_with_ai(text), timeout=2.5)
    except Exception:
        classified = {"intent": INTENT_CONVERSATIONAL_RAG, "auto_navigate": False, "target_app_id": "", "room_hint": ""}

    intent = str(classified.get("intent") or INTENT_CONVERSATIONAL_RAG)
    room = get_device_room(user_id, origin_device_id)
    room_hint = str(classified.get("room_hint") or room.get("area_name") or "").strip()

    # 3. Timer management (list / cancel / stop ringing)
    if intent == INTENT_TIMER:
        timer_mgmt = cancel_or_list_timers_for_chat(text)
        if timer_mgmt:
            return {
                "intent": INTENT_TIMER,
                "text": timer_mgmt["text"],
                "spoken_reply": timer_mgmt["spoken_reply"],
                "action": {
                    "card_type": "timer",
                    "title": "Active Timers",
                    "timers": timer_mgmt.get("timers", []),
                    "open_app_id": "smart_home_media",
                    "open_app_label": "Smart Home & Timers",
                    "auto_navigate": False,
                },
                "continue_listening": cont_enabled,
                "continuation_window_ms": cont_ms,
            }

    # 4. Room-aware Smart Home execution
    if intent == INTENT_SMART_HOME or room_hint:
        try:
            sh_res = await asyncio.wait_for(try_execute_instant_smarthome(text, room_hint=room_hint), timeout=6.0)
        except Exception:
            sh_res = None
        if sh_res:
            return {
                "intent": INTENT_SMART_HOME,
                "text": sh_res,
                "spoken_reply": sh_res,
                "action": {
                    "card_type": "smarthome",
                    "title": f"Home Assistant{f' · {room_hint}' if room_hint else ''}",
                    "room": room_hint,
                    "open_app_id": "smart_home_media",
                    "open_app_label": "Smart Home & Media",
                    "auto_navigate": False,
                },
                "continue_listening": cont_enabled,
                "continuation_window_ms": cont_ms,
            }

    # 5. Explicit Mini-App Routing (Hybrid card or auto-navigate)
    if intent == INTENT_MINI_APP:
        resolved = resolve_mini_app(str(classified.get("target_app_id") or ""), text)
        if resolved:
            app_id, app_label = resolved
            auto_nav = _is_explicit_navigation(text, bool(classified.get("auto_navigate")))
            reply_msg = f"🧭 **{app_label}** wird geöffnet." if auto_nav else f"🧭 **{app_label}** ist bereit."
            return {
                "intent": INTENT_MINI_APP,
                "text": reply_msg,
                "spoken_reply": f"{app_label} wird geöffnet." if auto_nav else f"{app_label} ist bereit.",
                "action": {
                    "card_type": "mini_app",
                    "title": app_label,
                    "app_id": app_id,
                    "open_app_id": app_id,
                    "open_app_label": app_label,
                    "auto_navigate": auto_nav,
                    "launch_params": {"query": text},
                },
                "continue_listening": False if auto_nav else cont_enabled,
                "continuation_window_ms": cont_ms,
            }

    # 6. Web Search
    if intent == INTENT_WEB_SEARCH:
        try:
            search_res = await asyncio.wait_for(execute_web_search(text), timeout=4.0)
        except Exception:
            search_res = None
        if search_res:
            return {
                "intent": INTENT_WEB_SEARCH,
                "text": search_res,
                "spoken_reply": search_res[:240],
                "action": {
                    "card_type": "web_search",
                    "title": "Live Web Search",
                    "open_app_id": "briefings_news",
                    "open_app_label": "News & Briefings",
                    "auto_navigate": False,
                },
                "continue_listening": cont_enabled,
                "continuation_window_ms": cont_ms,
            }

    # 7. Coding Delegation (non-voice)
    if intent == INTENT_CODING and not is_voice:
        code_res = await delegate_coding_task(text, user_id)
        return {
            "intent": INTENT_CODING,
            "text": code_res,
            "spoken_reply": "Coding-Aufgabe wurde an den Worker delegiert.",
            "action": {
                "card_type": "coding",
                "title": "Coding Fleet",
                "open_app_id": "coding_fleet",
                "open_app_label": "Coding Fleet",
                "auto_navigate": False,
            },
            "continue_listening": False,
            "continuation_window_ms": cont_ms,
        }

    if intent == INTENT_DEVICE_CONTROL:
        return None

    return None
