"""Interactive chat routes: Telegram-parity inline button callbacks and canonical 10 topics."""

from __future__ import annotations

import logging

from aiohttp import web

from .auth import request_user
from .config import ALLOWED_USER_ID
from .users import can_access_session
from .users_context import get_canonical_topics

log = logging.getLogger("hub.chat_interactive")
interactive_routes = web.RouteTableDef()


def get_specialist_topics() -> list[dict]:
    """Return the 10 canonical Hermes topics enriched from env/YAML config."""
    return get_canonical_topics()


SPECIALIST_TOPICS = get_specialist_topics()


@interactive_routes.get("/api/hermes/topics")
async def list_hermes_topics(request: web.Request) -> web.Response:
    """Return the 10 canonical Hermes topics and department metadata."""
    return web.json_response({"topics": get_specialist_topics()})


@interactive_routes.post("/api/hermes/sessions/{sid}/callback")
async def handle_inline_callback(request: web.Request) -> web.Response:
    """Execute an inline button callback action with Telegram parity (Du-Form copy)."""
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

    if callback_data.startswith("wol:"):
        import os

        target = callback_data.split(":", 1)[1]
        if target in ("gaming-pc", "desktop-node"):
            wol_entity = os.getenv("DESKTOP_WOL_BUTTON_ENTITY", "").strip()
            if not wol_entity:
                result_message = "DESKTOP_WOL_BUTTON_ENTITY is not configured."
            else:
                try:
                    from .smart_home import call_ha_mcp_service

                    await call_ha_mcp_service("button", "press", wol_entity)
                    result_message = "⚡ Wake-on-LAN signal sent to desktop node."
                except Exception as exc:
                    log.warning("Desktop WoL error: %s", exc)
                    result_message = "Failed to send Wake-on-LAN signal."
        elif target in ("dell", "build-worker"):
            wol_target = os.getenv("WORKER_WOL_TARGET", "").strip()
            wol_mac = os.getenv("WORKER_WOL_MAC", "").strip()
            if not (wol_target and wol_mac):
                result_message = "WORKER_WOL_TARGET / WORKER_WOL_MAC are not configured."
            else:
                try:
                    from .smart_home import call_ha_mcp_service

                    await call_ha_mcp_service(
                        "openwrt",
                        "wake_on_lan",
                        wol_target,
                        {"mac": wol_mac, "interface": os.getenv("WORKER_WOL_INTERFACE", "br-lan")},
                    )
                    result_message = "⚡ Wake-on-LAN signal sent to build worker."
                except Exception as exc:
                    log.warning("Worker WoL error: %s", exc)
                    result_message = "Failed to send Wake-on-LAN signal."
    elif callback_data.startswith("ha:"):
        from .smart_home import try_execute_instant_smarthome

        cmd = callback_data.split("ha:", 1)[1]
        try:
            res = await try_execute_instant_smarthome(cmd)
            result_message = res or "Smart-Home-Aktion ausgeführt."
        except Exception as exc:
            result_message = f"Fehler bei HA-Ausführung: {exc}"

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
