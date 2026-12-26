"""Smart Home entity catalog constants, normalization, alias building, and tool schemas."""

from __future__ import annotations

import fnmatch
import re
from typing import Any

IGNORED_SWITCH_PATTERNS = (
    "internetzugang",
    "internetzugriff",
    "physical_radio",
    "adaptive_lighting",
    "_route_",
    "port_forward",
    "group_",
    "cloudflare",
    "github_runners",
    "route_",
    "waf_regel",
    "0_rtt",
    "brotli",
    "early_hints",
    "hotlink",
    "http_2",
    "http_3",
    "ipv6",
    "opportunistische",
    "rocket_loader",
    "websockets",
    "always_use_https",
    "automatic_https",
)


def is_excluded_entity(
    entity_id: str,
    excluded_entities: set[str] | frozenset[str] = frozenset(),
    excluded_patterns: list[str] | tuple[str, ...] = (),
    hidden: bool = False,
) -> bool:
    """Return True when an entity is user-hidden or matches exact/glob exclusions."""
    if hidden:
        return True
    eid = entity_id.strip().lower()
    if not eid:
        return True
    if eid in excluded_entities:
        return True
    for raw_pat in excluded_patterns:
        pat = raw_pat.strip().lower()
        if not pat:
            continue
        if "*" in pat or "?" in pat:
            if fnmatch.fnmatchcase(eid, pat):
                return True
        elif eid == pat:
            return True
    return False

COLLOQUIAL_FALLBACKS: dict[str, str] = {
    "handy suchen": "input_button.find_primary_phone",
    "finde mein handy": "input_button.find_primary_phone",
    "wo ist mein handy": "input_button.find_primary_phone",
    "tablet suchen": "input_button.find_primary_tablet",
    "rollaeden": "scene.all_covers_close",
    "rollos": "scene.all_covers_close",
    "alle rollaeden": "scene.all_covers_close",
    "alle rollos": "scene.all_covers_close",
    "pc strom": "input_boolean.workstation_power",
    "pc": "input_boolean.workstation_power",
    "bettlicht": "light.bedroom_lamp",
    "bett": "light.bedroom_lamp",
    "bettlampe": "light.bedroom_lamp",
    "nachttisch": "light.bedroom_lamp",
    "nachttischlampe": "light.bedroom_lamp",
}

SMARTHOME_INTENT_RE = re.compile(
    r"\b(licht|lampe|leuchte|led|bettlicht|nachttisch|stehlampe|deckenlampe|"
    r"rollo|rollos|rollladen|rolllaeden|rollaeden|jalousie|"
    r"heizung|thermostat|temperatur|grad|warm|kalt|klima|"
    r"steckdose|schalter|strom|ventilator|lüfter|luefter|"
    r"staubsauger|saugroboter|roborock|sauger|"
    r"fernseher|tv|fernbedienung|lautst[aä]rke|stumm|pause|weiter|"
    r"wohnzimmer|schlafzimmer|b[uü]ro|arbeitszimmer|k[uü]che|badezimmer|flur|"
    r"handy\s+suchen|finde\s+mein\s+handy|ipad\s+suchen|finde\s+mein\s+ipad|"
    r"szene|scene|alles\s+aus|alles\s+an|alles\s+zu|alles\s+auf)\b",
    re.IGNORECASE,
)

GEMMA_HA_TOOLS: list[dict[str, Any]] = [
    {
        "type": "function",
        "function": {
            "name": "ha_call_service",
            "description": "Execute a Home Assistant service immediately on http://127.0.0.1:8123.",
            "parameters": {
                "type": "object",
                "properties": {
                    "domain": {
                        "type": "string",
                        "description": "HA domain (light, switch, cover, climate, fan, vacuum, scene, input_boolean, input_button, media_player, remote)",
                    },
                    "service": {
                        "type": "string",
                        "description": "HA service (turn_on, turn_off, toggle, open_cover, close_cover, set_cover_position, set_temperature, press, start, return_to_base)",
                    },
                    "entity_id": {
                        "type": "string",
                        "description": "Target entity_id (e.g. light.living_room, cover.bedroom, scene.all_covers_close)",
                    },
                    "target_name": {
                        "type": "string",
                        "description": "Short German display name of the device (e.g. Wohnzimmerlicht, Rollläden)",
                    },
                    "action_text": {
                        "type": "string",
                        "description": "German past participle of action (e.g. eingeschaltet, ausgeschaltet, geöffnet, geschlossen, aktiviert, auf 21°C gestellt)",
                    },
                    "data": {
                        "type": "object",
                        "description": "Optional service_data payload (e.g. {'brightness_pct': 50} or {'temperature': 21})",
                    },
                },
                "required": ["domain", "service", "entity_id"],
            },
        },
    }
]


def normalize_key(text: str) -> str:
    """Normalize text by converting umlauts, removing non-alphanumerics, and stripping spaces."""
    text = text.lower().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
    text = re.sub(r"[^a-z0-9\s]", " ", text)
    return re.sub(r"\s+", " ", text).strip()


def build_aliases_and_catalog(
    pairs: list[tuple[str, str, str]],
    excluded_entities: set[str] | frozenset[str] = frozenset(),
    excluded_patterns: list[str] | tuple[str, ...] = (),
) -> tuple[dict[str, str], list[dict[str, str]]]:
    """Build normalized alias dictionary and entity catalog from (entity_id, friendly_name, state) tuples."""
    aliases: dict[str, str] = {}
    catalog: list[dict[str, str]] = []

    def _add_alias(alias: str, eid: str) -> None:
        norm = normalize_key(alias)
        if len(norm) >= 3 and not norm.isdigit():
            aliases[norm] = eid

    for eid, fn, st in pairs:
        domain = eid.split(".", 1)[0]
        if is_excluded_entity(eid, excluded_entities, excluded_patterns):
            continue
        if domain == "switch" and any(ign in eid.lower() for ign in IGNORED_SWITCH_PATTERNS):
            continue
        catalog.append({"entity_id": eid, "name": fn, "state": st, "domain": domain})
        obj_id = eid.split(".", 1)[1]
        _add_alias(fn, eid)
        _add_alias(obj_id.replace("_", " "), eid)
        clean_obj = obj_id.replace("owner_", "").replace("_", " ")
        clean_fn = fn.replace("Owner", "").replace("Strom", "").strip()
        if clean_obj:
            _add_alias(clean_obj, eid)
        if clean_fn:
            _add_alias(clean_fn, eid)
        if domain == "cover":
            for stem in (fn, obj_id.replace("_", " "), clean_obj):
                base = re.sub(r"\b(rolladen|rollaeden|rollo|rollos|jalousie)\b", "", stem, flags=re.IGNORECASE).strip()
                nb = normalize_key(base)
                if nb:
                    for suf in ("rolladen", "rollo", "rollos"):
                        _add_alias(f"{nb} {suf}", eid)
                        _add_alias(f"{nb}{suf}", eid)
        elif domain == "light":
            for stem in (fn, obj_id.replace("_", " "), clean_obj):
                base = re.sub(r"\b(licht|lampe|leuchte|leds|led)\b", "", stem, flags=re.IGNORECASE).strip()
                nb = normalize_key(base)
                if nb:
                    for suf in ("licht", "lampe", "led"):
                        _add_alias(f"{nb} {suf}", eid)
                        _add_alias(f"{nb}{suf}", eid)
        elif domain in ("switch", "input_boolean"):
            for stem in (fn, obj_id.replace("_", " "), clean_obj):
                base = re.sub(r"\b(strom|steckdose|schalter)\b", "", stem, flags=re.IGNORECASE).strip()
                nb = normalize_key(base)
                if nb:
                    _add_alias(f"{nb} strom", eid)
                    _add_alias(f"{nb} steckdose", eid)
        elif domain == "vacuum":
            for vname in ("staubsauger", "saugroboter", "sauger", "roboter", "james"):
                _add_alias(vname, eid)

    for k, v in COLLOQUIAL_FALLBACKS.items():
        _add_alias(k, v)
    return aliases, catalog


def select_relevant_entities_for_gemma(message: str, entity_catalog: list[dict[str, str]], limit: int = 45) -> str:
    """Build a compact entity directory tailored to the user's message."""
    norm_msg = normalize_key(message)
    words = [w for w in norm_msg.split() if len(w) >= 3]
    scored: list[tuple[int, dict[str, str]]] = []
    for item in entity_catalog:
        fn_norm = normalize_key(f"{item['name']} {item['entity_id']}")
        score = sum(10 for w in words if w in fn_norm)
        if item["domain"] in ("light", "cover", "climate", "scene", "vacuum", "input_button"):
            score += 1
        scored.append((score, item))
    scored.sort(key=lambda x: x[0], reverse=True)
    lines = [f"- {it['entity_id']} ({it['name']}) [state={it['state']}]" for _, it in scored[:limit]]
    for k, v in COLLOQUIAL_FALLBACKS.items():
        if any(w in k for w in words) or len(lines) < limit + 10:
            lines.append(f"- Alias '{k}' -> {v}")
    return "\n".join(lines[:55])
