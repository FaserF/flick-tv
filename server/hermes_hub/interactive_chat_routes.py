"""Interactive chat routes: Telegram-parity inline button callbacks and specialist topics."""

from __future__ import annotations

import logging

from aiohttp import web

from .auth import request_user
from .config import ALLOWED_USER_ID
from .users import can_access_session

log = logging.getLogger("hub.chat_interactive")
interactive_routes = web.RouteTableDef()

SPECIALIST_TOPICS = [
    {
        "id": 312249,
        "thread_id": 312249,
        "department": "Infra & Ops",
        "slug": "infra-ops",
        "persona_name": "Lucas Vance (Hermes) · Infra & Ops",
        "icon": "Server",
    },
    {
        "id": 305746,
        "thread_id": 305746,
        "department": "Code & Architecture",
        "slug": "code-architect",
        "persona_name": "Elena Rostova (Hermes) · Code & Architecture",
        "icon": "Code2",
    },
    {
        "id": 305748,
        "thread_id": 305748,
        "department": "Smart Home & Media",
        "slug": "smarthome-media",
        "persona_name": "Marcus Thorne (Hermes) · Smart Home & Media",
        "icon": "Home",
    },
    {
        "id": 312250,
        "thread_id": 312250,
        "department": "Comms & Office",
        "slug": "comms-office",
        "persona_name": "Sarah Jenkins (Hermes) · Comms & Office",
        "icon": "Mail",
    },
    {
        "id": 305752,
        "thread_id": 305752,
        "department": "QA & Inspection",
        "slug": "qa-inspector",
        "persona_name": "David Chen (Hermes) · QA & Inspection",
        "icon": "ShieldCheck",
    },
    {
        "id": 307357,
        "thread_id": 307357,
        "department": "Finance, Contracts & Shopping",
        "slug": "finance-legal",
        "persona_name": "Alexander Wolf (Hermes) · Finance & Contracts",
        "icon": "DollarSign",
    },
    {
        "id": 312251,
        "thread_id": 312251,
        "department": "Health, Commute & Weather",
        "slug": "health-mobility",
        "persona_name": "Dr. Noah Vance (Hermes) · Health & Mobility",
        "icon": "Activity",
    },
    {
        "id": 307361,
        "thread_id": 307361,
        "department": "Devices & Gaming PC",
        "slug": "devices-worker",
        "persona_name": "Viktor Steele (Hermes) · Devices & Gaming PC",
        "icon": "Monitor",
    },
    {
        "id": 307363,
        "thread_id": 307363,
        "department": "Janitor & Self-Healing",
        "slug": "janitor-sre",
        "persona_name": "Felix SRE (Hermes) · Janitor & Self-Healing",
        "icon": "Wrench",
    },
    {
        "id": 312252,
        "thread_id": 312252,
        "department": "Assistenz & Diverses",
        "slug": "assistant-general",
        "persona_name": "Clara Oswald (Hermes) · Executive Assistenz",
        "icon": "Sparkles",
    },
]


@interactive_routes.get("/api/hermes/topics")
async def list_hermes_topics(request: web.Request) -> web.Response:
    """Return the 10 Telegram specialist topics and department metadata."""
    return web.json_response({"topics": SPECIALIST_TOPICS})


@interactive_routes.post("/api/hermes/sessions/{sid}/callback")
async def handle_inline_callback(request: web.Request) -> web.Response:
    """Execute an inline button callback action with Telegram parity."""
    uid = request_user(request) or str(
        request.get("user_id") or (ALLOWED_USER_ID.split(",")[0].strip() if ALLOWED_USER_ID else "")
    )
    sid = request.match_info.get("sid", "")
    if uid and not can_access_session(sid, uid):
        return web.json_response({"error": "Access denied"}, status=403)

    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "Malformed JSON payload"}, status=400)

    callback_data = str(body.get("callback_data") or body.get("action") or "").strip()
    btn_text = str(body.get("text") or callback_data)[:80]
    message_id = str(body.get("message_id") or "")

    if not callback_data:
        return web.json_response({"error": "Missing callback_data"}, status=400)

    log.info("Dispatching inline callback '%s' for session '%s' (uid=%s)", callback_data, sid, uid)
    result_message = ""

    # 1. WoL Actions
    if callback_data.startswith("wol:"):
        target = callback_data.split(":", 1)[1]
        if target in ("gaming-pc", "desktop-node"):
            try:
                from .smart_home import call_ha_mcp_service

                await call_ha_mcp_service("button", "press", "button.fabian_pc_lan_wake_on_lan")
                result_message = "⚡ WoL-Signal an Gaming PC (desktop-node) erfolgreich gesendet."
            except Exception as e:
                result_message = f"Fehler beim Senden des WoL-Signals: {e}"
        elif target in ("dell", "build-worker"):
            try:
                from .smart_home import call_ha_mcp_service

                await call_ha_mcp_service(
                    "openwrt",
                    "wake_on_lan",
                    "01KVGA4W9XZ8EXGH8SQWYKQ5W1",
                    {"mac": "8c:04:ba:0d:87:31", "interface": "br-lan"},
                )
                result_message = "⚡ Router Switch-Chip WoL-Signal an Dell Precision Worker gesendet."
            except Exception as e:
                result_message = f"Fehler bei Dell WoL: {e}"

    # 2. Smart Home Actions
    elif callback_data.startswith("ha:"):
        from .smart_home import try_execute_instant_smarthome

        cmd = callback_data.split("ha:", 1)[1]
        try:
            res = await try_execute_instant_smarthome(cmd)
            result_message = res or "Smart Home Aktion erfolgreich ausgeführt."
        except Exception as e:
            result_message = f"Fehler bei HA-Ausführung: {e}"

    # 3. Generic Action Fallback
    if not result_message:
        result_message = f"✅ Option ausgeführt: {btn_text}"

    return web.json_response(
        {
            "status": "ok",
            "action": callback_data,
            "result": result_message,
            "message": result_message,
            "message_id": message_id,
        }
    )
