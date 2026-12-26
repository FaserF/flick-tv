"""
Smart Home Execution Engine for Home Assistant (via OmniRoute).
Routes Home Assistant / Smart Home commands through OmniRoute's `smarthome` cascade
(local fast GPU model on Dell Magnitude when awake -> cloud fallback) with pre-injected
live Home Assistant entity context and direct HA REST / HA-MCP service execution.
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import re
import time
from typing import Any

import aiohttp

from server.shared_omniroute import (
    omniroute_chat_raw,
    parse_llm_json_object,
    strip_think_tags,
)

from .config import MCPHUB_TOKEN, OMNIROUTE_KEY, OMNIROUTE_URL
from .smart_home_catalog import (  # noqa: F401
    COLLOQUIAL_FALLBACKS,
    GEMMA_HA_TOOLS,
    IGNORED_SWITCH_PATTERNS,
    SMARTHOME_INTENT_RE,
    build_aliases_and_catalog,
    is_excluded_entity,
    normalize_key,
    select_relevant_entities_for_gemma,
)

log = logging.getLogger("hermes.smarthome")

HA_MCP_URL = os.getenv("HA_MCP_URL", "http://mcphub:3000/mcp/home-assistant")
HA_DIRECT_URL = os.getenv("HA_DIRECT_URL", os.getenv("HASS_URL", "http://127.0.0.1:8123")).rstrip("/")
HA_DIRECT_TOKEN = os.getenv("HASS_TOKEN", os.getenv("HA_TOKEN", os.getenv("HOME_ASSISTANT_TOKEN", "")))
GEMMA_SMARTHOME_MODEL = os.getenv("GEMMA_SMARTHOME_MODEL", "smarthome")
SMARTHOME_LLM_TIMEOUT_SEC = float(os.getenv("SMARTHOME_LLM_TIMEOUT_SEC", "15.0"))

HA_SYNC_INTERVAL_SEC = 600
HA_STATES_TTL_SEC = 20.0

_DYNAMIC_ALIASES: dict[str, str] = {}
_ENTITY_CATALOG: list[dict[str, str]] = []
_LAST_SYNC_TS: float = 0.0
_LAST_STATES_TS: float = 0.0
_SYNC_LOCK = asyncio.Lock()


def _populate_aliases_from_pairs(pairs: list[tuple[str, str, str]]) -> dict[str, str]:
    """Build normalized alias dictionary and update module entity catalog using configured exclusions."""
    global _ENTITY_CATALOG
    from server.bootstrap_config import get_configured_smarthome_exclusions

    excl = get_configured_smarthome_exclusions()
    aliases, catalog = build_aliases_and_catalog(
        pairs,
        excluded_entities=set(excl["excluded_entities"]),
        excluded_patterns=excl["excluded_patterns"],
    )
    _ENTITY_CATALOG = catalog
    return aliases


def _select_relevant_entities_for_gemma(message: str, limit: int = 45) -> str:
    return select_relevant_entities_for_gemma(message, _ENTITY_CATALOG, limit=limit)


async def sync_ha_entities_from_mcp() -> dict[str, str]:
    """Dynamically query all controllable entities from Home Assistant via direct REST API or HA-MCP."""
    global _DYNAMIC_ALIASES, _LAST_SYNC_TS, _LAST_STATES_TS
    controllable_domains = {
        "light",
        "cover",
        "fan",
        "vacuum",
        "scene",
        "input_boolean",
        "input_button",
        "switch",
        "climate",
        "media_player",
    }
    pairs: list[tuple[str, str, str]] = []

    if HA_DIRECT_TOKEN:
        try:
            headers = {"Authorization": f"Bearer {HA_DIRECT_TOKEN}", "Content-Type": "application/json"}
            async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=3.0)) as session:
                async with session.get(f"{HA_DIRECT_URL}/api/states", headers=headers) as resp:
                    if resp.status == 200:
                        for s in await resp.json():
                            eid = str(s.get("entity_id") or "")
                            attrs = s.get("attributes") or {}
                            if attrs.get("restored"):
                                continue
                            if eid.split(".", 1)[0] in controllable_domains:
                                fn = str(attrs.get("friendly_name") or eid)
                                pairs.append((eid, fn, str(s.get("state") or "unknown")))
        except Exception as exc:
            log.debug("Direct HA REST entity sync fallback: %s", exc)

    if not pairs:
        template_code = (
            "{% for s in states %}"
            "{% if s.domain in ['light', 'cover', 'fan', 'vacuum', 'scene', 'input_boolean', 'input_button', 'switch', 'climate', 'media_player'] "
            "and not is_hidden_entity(s.entity_id) and not s.attributes.get('restored', False) %}"
            "{{ s.entity_id }}|||{{ s.name }}|||{{ s.state }}\n"
            "{% endif %}"
            "{% endfor %}"
        )
        payload = {
            "jsonrpc": "2.0",
            "id": 1,
            "method": "tools/call",
            "params": {"name": "ha_eval_template", "arguments": {"template": template_code}},
        }
        headers = {"Content-Type": "application/json", "Accept": "application/json, text/event-stream"}
        if MCPHUB_TOKEN:
            headers["Authorization"] = f"Bearer {MCPHUB_TOKEN}"
        try:
            async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=5.0)) as session:
                async with session.post(HA_MCP_URL, json=payload, headers=headers) as resp:
                    if resp.status == 200:
                        raw = await resp.text()
                        for line in raw.split("\n"):
                            if line.startswith("data:"):
                                chunk = line[5:].strip()
                                if chunk and chunk != "[DONE]":
                                    data = json.loads(chunk)
                                    txt = data.get("result", {}).get("content", [{}])[0].get("text", "")
                                    res_obj = json.loads(txt) if txt.startswith("{") else {}
                                    for item in res_obj.get("result", "").split("\n"):
                                        if "|||" in item:
                                            parts = item.strip().split("|||")
                                            if len(parts) >= 2:
                                                pairs.append(
                                                    (parts[0], parts[1], parts[2] if len(parts) > 2 else "unknown")
                                                )
        except Exception as exc:
            log.warning("Dynamic HA entity sync failed: %s", exc)

    _DYNAMIC_ALIASES = _populate_aliases_from_pairs(pairs)
    _LAST_SYNC_TS = time.time()
    _LAST_STATES_TS = _LAST_SYNC_TS
    log.info(
        "Synced %d dynamic smart home aliases (%d entities) from Home Assistant", len(_DYNAMIC_ALIASES), len(pairs)
    )
    return _DYNAMIC_ALIASES


async def render_ha_template(template: str, timeout_sec: float = 3.5) -> str:
    """Render a Home Assistant Jinja2 template using direct HA REST API (/api/template) with MCP fallback."""
    urls = [HA_DIRECT_URL]
    if "127.0.0.1" not in HA_DIRECT_URL:
        urls.append("http://127.0.0.1:8123")
    if HA_DIRECT_TOKEN:
        headers = {"Authorization": f"Bearer {HA_DIRECT_TOKEN}", "Content-Type": "application/json"}
        for u in urls:
            try:
                async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=timeout_sec)) as session:
                    async with session.post(f"{u}/api/template", json={"template": template}, headers=headers) as resp:
                        if resp.status == 200:
                            return await resp.text()
            except Exception as exc:
                log.debug("Direct HA /api/template at %s fallback: %s", u, exc)

    payload = {
        "jsonrpc": "2.0",
        "id": 1,
        "method": "tools/call",
        "params": {"name": "ha_eval_template", "arguments": {"template": template}},
    }
    headers = {"Content-Type": "application/json", "Accept": "application/json, text/event-stream"}
    if MCPHUB_TOKEN:
        headers["Authorization"] = f"Bearer {MCPHUB_TOKEN}"
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=timeout_sec)) as session:
            async with session.post(HA_MCP_URL, json=payload, headers=headers) as resp:
                if resp.status == 200:
                    raw = await resp.text()
                    for line in raw.split("\n"):
                        if line.startswith("data:"):
                            chunk = line[5:].strip()
                            if chunk and chunk != "[DONE]":
                                data = json.loads(chunk)
                                txt = data.get("result", {}).get("content", [{}])[0].get("text", "")
                                res_obj = json.loads(txt) if txt.startswith("{") else {}
                                return str(res_obj.get("result", txt))
    except Exception as exc:
        log.debug("MCPHub ha_eval_template render failed: %s", exc)
    return ""


async def ensure_entities_synced(max_age: float = HA_SYNC_INTERVAL_SEC) -> dict[str, str]:
    """Ensure dynamic HA entity aliases and catalog are loaded and fresh within cache TTL."""
    global _DYNAMIC_ALIASES, _LAST_SYNC_TS
    if not _DYNAMIC_ALIASES or (time.time() - _LAST_SYNC_TS > max_age):
        async with _SYNC_LOCK:
            if not _DYNAMIC_ALIASES or (time.time() - _LAST_SYNC_TS > max_age):
                await sync_ha_entities_from_mcp()
    return _DYNAMIC_ALIASES


async def call_ha_mcp_service(domain: str, service: str, entity_id: str, data: dict | None = None) -> dict | None:
    """Call a Home Assistant service directly via HA REST API (<50ms) with HA-MCP JSON-RPC fallback."""
    if HA_DIRECT_TOKEN:
        try:
            headers = {"Authorization": f"Bearer {HA_DIRECT_TOKEN}", "Content-Type": "application/json"}
            svc_payload: dict[str, Any] = {"entity_id": entity_id}
            if isinstance(data, dict):
                svc_payload.update(data)
            async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=3.0)) as session:
                async with session.post(
                    f"{HA_DIRECT_URL}/api/services/{domain}/{service}",
                    json=svc_payload,
                    headers=headers,
                ) as resp:
                    if resp.status in (200, 201):
                        return {"result": {"isError": False, "data": await resp.json()}}
        except Exception as exc:
            log.debug("Direct HA service call fallback to MCP (%s.%s %s): %s", domain, service, entity_id, exc)

    payload = {
        "jsonrpc": "2.0",
        "id": 1,
        "method": "tools/call",
        "params": {
            "name": "ha_call_service",
            "arguments": {
                "domain": domain,
                "service": service,
                "entity_id": entity_id,
                **({"data": data} if data else {}),
            },
        },
    }
    headers = {
        "Content-Type": "application/json",
        "User-Agent": "curl/7.68.0",
        "Accept": "application/json, text/event-stream",
    }
    if MCPHUB_TOKEN:
        headers["Authorization"] = f"Bearer {MCPHUB_TOKEN}"
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=4.0)) as session:
            async with session.post(HA_MCP_URL, json=payload, headers=headers) as resp:
                if resp.status != 200:
                    return None
                raw = await resp.text()
                for line in raw.split("\n"):
                    if line.startswith("data:"):
                        chunk = line[5:].strip()
                        if chunk and chunk != "[DONE]":
                            try:
                                return json.loads(chunk)
                            except ValueError:
                                continue
    except Exception as exc:
        log.warning("HA MCP call failed (%s): %s", entity_id, exc)
    return None


async def try_execute_instant_smarthome(message: str, room_hint: str = "") -> str | None:
    """Execute Smart Home commands using the Gemma AI LLM model with pre-injected live Home Assistant context."""
    norm_msg = normalize_key(message)
    if not SMARTHOME_INTENT_RE.search(message) and not SMARTHOME_INTENT_RE.search(norm_msg):
        return None

    if re.search(r"\b(gaming\s*pc|workstation\s*pc|pc\s+strom|wake\s+on\s+lan)\b", norm_msg) and re.search(
        r"\b(an|ein|einschalten|start|wake|aufwecken)\b", norm_msg
    ):
        return None

    if re.search(r"\b(fernbedienung|remote|tv\s+steuerung|fernseher\s+steuern|tv\s+fernbedienung)\b", norm_msg):
        card_data = {"type": "tv_remote", "device_id": "remote.smart_tv_pro", "name": "Wohnzimmer TV (ADB)"}
        return f"📺 **Fernbedienung für den Fernseher:**\n\n```hermes-card\n{json.dumps(card_data)}\n```"

    await ensure_entities_synced(max_age=HA_STATES_TTL_SEC)
    entity_context = _select_relevant_entities_for_gemma(message)

    room_clause = (
        f"Aktueller Raum des Geräts: {room_hint}. Bevorzuge Geräte in diesem Raum bei impliziten Befehlen.\n"
        if room_hint
        else ""
    )
    sys_prompt = (
        "Du bist der ultraschnelle Home Assistant Smart-Home-Executor (Gemma AI) für Owner.\n"
        f"Home Assistant läuft direkt auf {HA_DIRECT_URL}.\n"
        f"{room_clause}"
        "Wähle SOFORT das passende Gerät aus der folgenden Live-Entitätsliste und rufe `ha_call_service` auf.\n"
        "Falls es kein Smart-Home-Befehl oder keine Statusabfrage zu diesen Geräten ist, antworte exakt mit `SKIP`.\n\n"
        f"Verfügbare Home Assistant Entitäten:\n{entity_context}"
    )

    try:
        data = await omniroute_chat_raw(
            OMNIROUTE_URL,
            [{"role": "system", "content": sys_prompt}, {"role": "user", "content": message}],
            api_key=OMNIROUTE_KEY or "",
            model=GEMMA_SMARTHOME_MODEL,
            temperature=0.0,
            max_tokens=220,
            extra_payload={"tools": GEMMA_HA_TOOLS, "tool_choice": "auto"},
            timeout_s=SMARTHOME_LLM_TIMEOUT_SEC,
            ensure_v1=True,
            use_aiohttp=True,
        )
    except Exception as exc:
        log.warning("SmartHome LLM request failed: %s", exc)
        return None

    choice = (data.get("choices") or [{}])[0]
    msg_obj = choice.get("message") or {}
    tool_calls = msg_obj.get("tool_calls") or []
    content_str = strip_think_tags(str(msg_obj.get("content") or "")).strip()

    if not tool_calls and '"ha_call_service"' in content_str:
        parsed_inline = parse_llm_json_object(content_str)
        if parsed_inline and parsed_inline.get("entity_id"):
            tool_calls = [{"function": {"name": "ha_call_service", "arguments": json.dumps(parsed_inline)}}]

    if not tool_calls:
        if content_str and content_str.upper() != "SKIP" and not content_str.startswith("{"):
            return f"🏠 {content_str}"
        return None

    devices_cards: list[dict[str, Any]] = []
    summary_parts: list[str] = []

    for tc in tool_calls:
        fn = tc.get("function") or {}
        if fn.get("name") != "ha_call_service":
            continue
        raw_args = fn.get("arguments") or "{}"
        try:
            args = json.loads(raw_args) if isinstance(raw_args, str) else dict(raw_args)
        except Exception:
            continue
        entity_id = str(args.get("entity_id") or "").strip()
        if not entity_id or "." not in entity_id:
            continue
        domain = str(args.get("domain") or entity_id.split(".", 1)[0]).strip()
        service = str(args.get("service") or "turn_on").strip()
        svc_data = args.get("data") if isinstance(args.get("data"), dict) else None
        target_name = str(args.get("target_name") or entity_id.split(".", 1)[1].replace("_", " ").title()).strip()
        action_text = str(
            args.get("action_text")
            or (
                "eingeschaltet"
                if "on" in service or "open" in service
                else ("ausgeschaltet" if "off" in service or "close" in service else "ausgeführt")
            )
        ).strip()

        res = await call_ha_mcp_service(domain, service, entity_id, data=svc_data)
        if res and not res.get("error") and not res.get("result", {}).get("isError"):
            emoji = (
                "💡"
                if domain == "light"
                else ("🪟" if domain in ("cover", "scene") else ("🌡️" if domain == "climate" else "⚡"))
            )
            devices_cards.append(
                {
                    "entity_id": entity_id,
                    "name": target_name,
                    "domain": domain,
                    "state": "off" if ("off" in service or "close" in service) else "on",
                    "action_text": action_text,
                }
            )
            summary_parts.append(f"{emoji} **{target_name} {action_text}**")

    if devices_cards:
        try:
            from .omni_hud import push_omni_event

            push_omni_event(
                source="GEMMA-HA",
                target="HA-OS",
                message=f"Gemma Smart Home: {', '.join(d['name'] + ' -> ' + d['action_text'] for d in devices_cards)}",
                level="INFO",
                protocol="HA-REST",
            )
        except Exception as exc:
            log.debug("Omni-HUD smarthome event skipped: %s", exc)
        return (
            "\n".join(summary_parts)
            + f"\n\n```hermes-card\n{json.dumps({'type': 'device_toggle', 'devices': devices_cards})}\n```"
        )

    return None
