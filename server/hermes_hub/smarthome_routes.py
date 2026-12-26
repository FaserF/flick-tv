"""REST API routes for Smart Home device controls, quick toggles, HA custom integrations, and ADB TV remote."""

from __future__ import annotations

import asyncio
import logging
import time
from typing import Any

from aiohttp import web

from server.bootstrap_config import (
    get_configured_custom_integrations,
    get_configured_smarthome_entities,
)

from .smart_home import call_ha_mcp_service, render_ha_template

log = logging.getLogger("hub.smarthome")
smarthome_routes = web.RouteTableDef()

_ECOSYSTEM_CACHE_TTL_S = 15.0
_ecosystem_cache: tuple[float, dict[str, Any]] | None = None
_ecosystem_lock = asyncio.Lock()


def get_ha_lifestyle_entities() -> dict[str, str]:
    """Return configured smart home entity map (from server-config.yaml / preset)."""
    return get_configured_smarthome_entities()


async def query_ha_lifestyle_snapshot() -> dict[str, Any]:
    """Query all configured Home Assistant entities (state + last_changed) in one template call."""
    entities = get_ha_lifestyle_entities()
    states_out: dict[str, str] = {k: "unavailable" for k in entities}
    last_changed_out: dict[str, str] = {}
    if entities:
        tpl_parts = [
            f"{k}={{{{ states('{eid}') }}}}@@{{{{ states['{eid}'].last_changed.isoformat() if states['{eid}'] is not none else '' }}}}"
            for k, eid in entities.items()
        ]
        template = "|||".join(tpl_parts)
        try:
            res_str = await render_ha_template(template, timeout_sec=4.0)
            if res_str:
                for item in res_str.split("|||"):
                    if "=" in item:
                        k, raw_val = item.split("=", 1)
                        key = k.strip()
                        st_val, _, lc_val = raw_val.partition("@@")
                        states_out[key] = st_val.strip()
                        if lc_val.strip():
                            last_changed_out[key] = lc_val.strip()
        except Exception as exc:
            log.debug("HA lifestyle snapshot query fallback: %s", exc)

    return {
        "ok": True,
        "entities": entities,
        "states": states_out,
        "last_changed": last_changed_out,
        "custom_integrations": get_configured_custom_integrations(),
    }


@smarthome_routes.get("/api/smarthome/exclusions")
async def get_smarthome_exclusions_endpoint(_request: web.Request) -> web.Response:
    """Return configured exact entity IDs and glob exclusion patterns."""
    from server.bootstrap_config import get_configured_smarthome_exclusions

    return web.json_response({"ok": True, **get_configured_smarthome_exclusions()})


@smarthome_routes.put("/api/smarthome/exclusions")
async def put_smarthome_exclusions_endpoint(request: web.Request) -> web.Response:
    """Persist exact entity IDs and glob exclusion patterns, notify clients, and refresh catalog."""
    from server.bootstrap_config import save_configured_smarthome_exclusions

    from .auth import request_user
    from .live_sync import publish_sync_event
    from .smart_home import sync_ha_entities_from_mcp

    try:
        body: dict[str, Any] = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON body"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "JSON object required"}, status=400)

    saved = save_configured_smarthome_exclusions(
        body.get("excluded_entities", []),
        body.get("excluded_patterns", []),
    )
    uid = request_user(request)
    if uid:
        await publish_sync_event(uid, "smarthome.exclusions_updated", saved)
    try:
        await sync_ha_entities_from_mcp()
    except Exception as exc:
        log.debug("Post-exclusion HA catalog refresh skipped: %s", exc)
    return web.json_response({"ok": True, **saved})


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
    """Execute specialized Home Assistant appliance and lifestyle actions (Doorbell, Phone Find, Covers, Workstation)."""
    try:
        body: dict[str, Any] = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON body"}, status=400)

    action = str(body.get("action", "")).strip().lower()
    entities = get_ha_lifestyle_entities()
    action_map: dict[str, tuple[str, str, str, dict[str, Any] | None]] = {}
    if entities.get("find_phone_button"):
        action_map["find_phone"] = ("input_button", "press", entities["find_phone_button"], None)
    if entities.get("find_tablet_button"):
        action_map["find_tablet"] = ("input_button", "press", entities["find_tablet_button"], None)
    if entities.get("doorbell_automation"):
        action_map["doorbell"] = ("automation", "trigger", entities["doorbell_automation"], None)
    if entities.get("covers_close_scene"):
        action_map["covers_close"] = ("scene", "turn_on", entities["covers_close_scene"], None)
    if entities.get("covers_open_scene"):
        action_map["covers_open"] = ("scene", "turn_on", entities["covers_open_scene"], None)
    if entities.get("primary_pc_power"):
        action_map["toggle_workstation"] = ("input_boolean", "toggle", entities["primary_pc_power"], None)
    if action not in action_map:
        return web.json_response(
            {"error": f"Action '{action}' is not configured on this instance", "supported": list(action_map.keys())},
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
