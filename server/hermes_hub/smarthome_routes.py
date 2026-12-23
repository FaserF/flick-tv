"""REST API routes for Smart Home device controls, quick toggles, HA custom integrations, and ADB TV remote."""

from __future__ import annotations

import asyncio
import logging
import time
from typing import Any

from aiohttp import web

from .smart_home import call_ha_mcp_service, render_ha_template

log = logging.getLogger("hub.smarthome")
smarthome_routes = web.RouteTableDef()

_ECOSYSTEM_CACHE_TTL_S = 15.0
_ecosystem_cache: tuple[float, dict[str, Any]] | None = None
_ecosystem_lock = asyncio.Lock()

HA_LIFESTYLE_ENTITIES = {
    "commute_s6": "sensor.zorneding_departures_via_starnberg_nord",
    "weather_ebersberg": "weather.ebersberg_ebersberg",
    "rain_probability": "sensor.ebersberg_precipitation_probability_2",
    "power_watts": "sensor.shellypro3em_007007427c18_leistung",
    "finanzfluss_net_worth": "sensor.finanzfluss_net_worth",
    "fints_ing_depot": "sensor.finanzfluss_account_xxx_2376",
    "fints_ing_giro": "sensor.finanzfluss_account_xxx_8409",
    "shisha_coal_timer": "sensor.coal_lighter_finish_duration",
    "airfryer_timer": "sensor.careli_maf05a_d482_left_time",
    "washing_machine": "sensor.washing_machine_mode",
    "washing_machine_finish": "sensor.washing_machine_finish_time",
    "rice_cooker_timer": "sensor.chunmi_eh1_f9ef_left_time",
    "chefkoch_recipe": "sensor.chefkoch_random_recipe",
    "chefkoch_vegan": "sensor.chefkoch_vegan_recipe",
    "squash_slots": "sensor.eversports_squash_next_available",
    "phoenix_bad": "sensor.phoenix_bad_ottobrunn",
    "newsletter_mail": "sensor.reviewernetwork_mail",
    "gaming_pc_power": "input_boolean.fabian_pc_strom",
}


async def query_ha_lifestyle_snapshot() -> dict[str, Any]:
    """Query all key Home Assistant custom integrations and appliance sensors in a single template call."""
    tpl_parts = [f"{k}={{{{ states('{eid}') }}}}" for k, eid in HA_LIFESTYLE_ENTITIES.items()]
    template = "|||".join(tpl_parts)
    states_out: dict[str, str] = {k: "unavailable" for k in HA_LIFESTYLE_ENTITIES}
    try:
        res_str = await render_ha_template(template, timeout_sec=4.0)
        if res_str:
            for item in res_str.split("|||"):
                if "=" in item:
                    k, v = item.split("=", 1)
                    states_out[k.strip()] = v.strip()
    except Exception as exc:
        log.debug("HA lifestyle snapshot query fallback: %s", exc)

    return {
        "ok": True,
        "entities": HA_LIFESTYLE_ENTITIES,
        "states": states_out,
        "custom_integrations": [
            "ha-openwrt",
            "ha-db_infoscreen",
            "ha-finanzfluss",
            "ha-chefkoch",
            "ha-foodsharing",
            "ha-grocery-deals",
            "ha-aldi",
            "ha-edeka",
            "ha-lidl",
            "ha-dhl",
            "ha-boulderwelt",
            "ha-dieliga",
            "ha-kadermanager",
            "ha-keyforsteam",
            "ha-whatsapp",
            "ha-aegisbot",
            "ha-cloudflare",
            "ha-speedport",
            "ha-googlehome",
        ],
    }


@smarthome_routes.get("/api/smarthome/ecosystem")
async def smarthome_ecosystem_endpoint(request: web.Request) -> web.Response:
    """Return live states of HA custom integrations with a 15s single-flight TTL cache."""
    global _ecosystem_cache
    force = request.query.get("refresh") == "1"
    now = time.monotonic()
    if not force and _ecosystem_cache is not None and (now - _ecosystem_cache[0]) < _ECOSYSTEM_CACHE_TTL_S:
        return web.json_response(
            _ecosystem_cache[1],
            headers={"Cache-Control": "private, max-age=15, stale-while-revalidate=30", "X-Cache": "HIT"},
        )
    async with _ecosystem_lock:
        now = time.monotonic()
        if not force and _ecosystem_cache is not None and (now - _ecosystem_cache[0]) < _ECOSYSTEM_CACHE_TTL_S:
            return web.json_response(
                _ecosystem_cache[1],
                headers={"Cache-Control": "private, max-age=15, stale-while-revalidate=30", "X-Cache": "HIT"},
            )
        payload = await query_ha_lifestyle_snapshot()
        _ecosystem_cache = (time.monotonic(), payload)
        return web.json_response(
            payload,
            headers={"Cache-Control": "private, max-age=15, stale-while-revalidate=30", "X-Cache": "MISS"},
        )


@smarthome_routes.post("/api/smarthome/appliance")
async def smarthome_appliance_action(request: web.Request) -> web.Response:
    """Execute specialized Home Assistant appliance and lifestyle actions (Shisha, Klingel, Phone Find, Recipe)."""
    try:
        body: dict[str, Any] = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON body"}, status=400)

    action = str(body.get("action", "")).strip().lower()
    action_map: dict[str, tuple[str, str, str, dict[str, Any] | None]] = {
        "shisha_start": ("input_button", "press", "input_button.kohleanzunder_timer", None),
        "klingel": ("automation", "trigger", "automation.telegram_virtual_bell", None),
        "find_phone": ("input_button", "press", "input_button.find_fabian_s_phone_by_sound", None),
        "find_ipad": ("input_button", "press", "input_button.find_fabian_s_ipad_by_sound", None),
        "reload_recipe": ("homeassistant", "reload_config_entry", "sensor.chefkoch_random_recipe", None),
        "rollos_zu": ("scene", "turn_on", "scene.ines_alles_zu", None),
        "rollos_auf": ("scene", "turn_on", "scene.ines_alles_auf", None),
    }
    if action not in action_map:
        return web.json_response(
            {"error": f"Unknown appliance action '{action}'", "supported": list(action_map.keys())},
            status=400,
        )

    domain, service, entity_id, data = action_map[action]
    res = await call_ha_mcp_service(domain, service, entity_id, data=data)
    return web.json_response({"ok": True, "action": action, "entity_id": entity_id, "result": res})


@smarthome_routes.post("/api/smarthome/toggle")
async def toggle_device_endpoint(request: web.Request) -> web.Response:
    """Toggle a smart home device directly via HA-MCP."""
    try:
        body: dict[str, Any] = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON body"}, status=400)

    entity_id = str(body.get("entity_id", "")).strip()
    domain = str(body.get("domain", "")).strip() or entity_id.split(".")[0]

    if not entity_id or "." not in entity_id:
        return web.json_response({"error": "Missing or invalid entity_id"}, status=400)

    service = "toggle"
    res = await call_ha_mcp_service(domain, service, entity_id)
    if res and not res.get("error") and not res.get("result", {}).get("isError"):
        return web.json_response({"ok": True, "entity_id": entity_id, "result": res})

    return web.json_response(
        {"error": "Failed to toggle entity", "entity_id": entity_id, "details": res},
        status=502,
    )


_SAFE_SERVICE_DOMAINS = frozenset(
    {
        "light",
        "switch",
        "input_boolean",
        "input_button",
        "fan",
        "cover",
        "lock",
        "climate",
        "media_player",
        "scene",
        "automation",
        "script",
        "remote",
        "homeassistant",
    }
)


async def call_ha_service_safe(
    domain: str,
    service: str,
    entity_id: str | dict[str, Any] | None = None,
    data: dict[str, Any] | None = None,
) -> tuple[bool, str]:
    """Safely invoke an allowlisted Home Assistant service and return ``(ok, error_message)``."""
    payload = dict(data) if isinstance(data, dict) else {}
    target_entity = ""
    if isinstance(entity_id, dict):
        payload.update(entity_id)
        target_entity = str(payload.pop("entity_id", "") or "").strip()
    elif isinstance(entity_id, str):
        target_entity = entity_id.strip()
    elif "entity_id" in payload:
        target_entity = str(payload.pop("entity_id") or "").strip()

    clean_domain = (domain or (target_entity.split(".", 1)[0] if "." in target_entity else "")).strip()
    clean_service = (service or "").strip()
    if not clean_domain or not clean_service or not target_entity or "." not in target_entity:
        return False, "Missing or invalid domain, service, or entity_id"
    if clean_domain not in _SAFE_SERVICE_DOMAINS:
        return False, f"Disallowed domain '{clean_domain}'"

    try:
        res = await call_ha_mcp_service(clean_domain, clean_service, target_entity, data=payload or None)
    except Exception as exc:
        return False, str(exc)
    if res and not res.get("error") and not (res.get("result") or {}).get("isError"):
        return True, ""
    err = str((res or {}).get("error") or ((res or {}).get("result") or {}).get("error") or "HA service call failed")
    return False, err


@smarthome_routes.post("/api/smarthome/service")
async def call_smarthome_service_endpoint(request: web.Request) -> web.Response:
    """Invoke a domain service (brightness, climate temp, cover position) via HA-MCP."""
    try:
        body: dict[str, Any] = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON body"}, status=400)

    entity_id = str(body.get("entity_id", "")).strip()
    domain = str(body.get("domain", "")).strip() or (entity_id.split(".")[0] if "." in entity_id else "")
    service = str(body.get("service", "")).strip()
    data = body.get("data") if isinstance(body.get("data"), dict) else {}

    if not entity_id or "." not in entity_id or domain not in _SAFE_SERVICE_DOMAINS or not service:
        return web.json_response({"error": "Invalid entity_id, domain, or service"}, status=400)

    res = await call_ha_mcp_service(domain, service, entity_id, data=data)
    if res and not res.get("error") and not res.get("result", {}).get("isError"):
        return web.json_response({"ok": True, "entity_id": entity_id, "service": service, "result": res})

    return web.json_response(
        {"error": "Failed calling smart home service", "entity_id": entity_id, "details": res},
        status=502,
    )


@smarthome_routes.post("/api/smarthome/remote/command")
async def remote_command_endpoint(request: web.Request) -> web.Response:
    """Send an ADB / navigation command to Android TV or remote entity."""
    try:
        body: dict[str, Any] = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON body"}, status=400)

    command = str(body.get("command", "")).strip().upper()
    entity_id = str(body.get("entity_id", "remote.smart_tv_pro")).strip()

    if not command:
        return web.json_response({"error": "Missing command"}, status=400)

    data = {"command": [command]}
    res = await call_ha_mcp_service("remote", "send_command", entity_id, data=data)
    if res and not res.get("error") and not res.get("result", {}).get("isError"):
        return web.json_response({"ok": True, "command": command, "entity_id": entity_id})

    return web.json_response(
        {"error": "Failed to send remote command", "command": command, "details": res},
        status=502,
    )


@smarthome_routes.post("/api/smarthome/tv-cast")
async def tv_cast_handoff_endpoint(request: web.Request) -> web.Response:
    """AnaaySampat/jarvis-style 'Send this to the TV' seamless phone-to-TV media handoff."""
    try:
        body: dict[str, Any] = await request.json()
    except Exception:
        body = {}

    media_title = str(body.get("title") or body.get("query") or "").strip()
    media_url = str(body.get("url") or "").strip()
    app_pkg = str(body.get("app") or "youtube").strip().lower()
    tv_entity = str(body.get("entity_id") or "media_player.android_tv_wohnzimmer").strip()

    # 1. Wake TV if off
    await call_ha_mcp_service("media_player", "turn_on", tv_entity)

    # 2. If direct URL or YouTube video ID is present, play via media_extractor / play_media
    if media_url:
        res = await call_ha_mcp_service(
            "media_player",
            "play_media",
            tv_entity,
            data={"media_content_id": media_url, "media_content_type": "video"},
        )
        return web.json_response(
            {
                "ok": True,
                "handoff": "direct_url",
                "entity_id": tv_entity,
                "url": media_url,
                "spoken_reply": "Wiedergabe wurde direkt auf den Wohnzimmer-Fernseher übertragen.",
                "result": res,
            }
        )

    # 3. Launch target app or search on Android TV
    source_name = "Spotify" if "spotify" in app_pkg else "SmartTube"
    res = await call_ha_mcp_service(
        "media_player",
        "select_source",
        tv_entity,
        data={"source": source_name},
    )
    spoken = (
        f"Handy-Wiedergabe pausiert. Öffne {source_name} für {media_title} auf dem Fernseher."
        if media_title
        else f"Handy-Wiedergabe pausiert und {source_name} auf dem Fernseher gestartet."
    )
    return web.json_response(
        {
            "ok": True,
            "handoff": "app_source",
            "entity_id": tv_entity,
            "source": source_name,
            "title": media_title,
            "spoken_reply": spoken,
            "result": res,
        }
    )


@smarthome_routes.post("/api/telegram/callback")
async def telegram_callback_endpoint(request: web.Request) -> web.Response:
    """Forward client-side action button callbacks directly to Hermes gateway / webhook dispatcher."""
    try:
        body: dict[str, Any] = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON body"}, status=400)

    cb_data = str(body.get("callback_data", "")).strip()
    if not cb_data:
        return web.json_response({"error": "Missing callback_data"}, status=400)

    # 1. Mail supervisor actions
    if cb_data.startswith("ag:mail:"):
        from personal.hermes.scripts import mail_supervisor

        ok, msg = mail_supervisor.dispatch_telegram_mail_callback(cb_data)
        return web.json_response({"ok": ok, "message": msg})

    # 2. Open-loop engine actions
    if cb_data.startswith("ag:loop:"):
        parts = cb_data.split(":", 3)
        if len(parts) >= 4:
            verb, loop_id = parts[2], parts[3]
            from personal.hermes.scripts import world_state_engine

            if verb == "exec":
                world_state_engine.resolve_open_loop(loop_id, status="resolved")
                return web.json_response({"ok": True, "message": f"Loop {loop_id} executed"})
            if verb == "done":
                world_state_engine.resolve_open_loop(loop_id, status="resolved")
                return web.json_response({"ok": True, "message": f"Loop {loop_id} dismissed"})

    return web.json_response({"ok": True, "callback_data": cb_data})
