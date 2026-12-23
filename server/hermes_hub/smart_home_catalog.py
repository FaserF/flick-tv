"""Smart Home entity catalog constants, normalization, alias building, and tool schemas."""

from __future__ import annotations

import re
from typing import Any

IGNORED_SWITCH_PATTERNS = (
    "internetzugang",
    "physical_radio",
    "adaptive_lighting",
    "google_jules",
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

COLLOQUIAL_FALLBACKS: dict[str, str] = {
    "handy suchen": "input_button.find_fabian_s_phone_by_sound",
    "finde mein handy": "input_button.find_fabian_s_phone_by_sound",
    "wo ist mein handy": "input_button.find_fabian_s_phone_by_sound",
    "ipad suchen": "input_button.find_fabian_s_ipad_by_sound",
    "finde mein ipad": "input_button.find_fabian_s_ipad_by_sound",
    "wo ist mein ipad": "input_button.find_fabian_s_ipad_by_sound",
    "shisha": "input_button.kohleanzunder_timer",
    "kohleanzuender": "input_button.kohleanzunder_timer",
    "kohlenanzuender": "input_button.kohleanzunder_timer",
    "rollaeden": "scene.ines_alles_zu",
    "rollos": "scene.ines_alles_zu",
    "alle rollaeden": "scene.ines_alles_zu",
    "alle rollos": "scene.ines_alles_zu",
    "pc strom": "input_boolean.fabian_pc_strom",
    "gaming pc strom": "input_boolean.fabian_pc_strom",
    "pc": "input_boolean.fabian_pc_strom",
    "bettlicht": "light.yeelink_bslamp2_22e2_light",
    "bett": "light.yeelink_bslamp2_22e2_light",
    "bettlampe": "light.yeelink_bslamp2_22e2_light",
    "nachttisch": "light.yeelink_bslamp2_22e2_light",
    "nachttischlampe": "light.yeelink_bslamp2_22e2_light",
}

SMARTHOME_INTENT_RE = re.compile(
    r"\b(licht|lampe|leuchte|led|bettlicht|nachttisch|stehlampe|deckenlampe|"
    r"rollo|rollos|rollladen|rolllaeden|rollaeden|jalousie|"
    r"heizung|thermostat|temperatur|grad|warm|kalt|klima|"
    r"steckdose|schalter|strom|shisha|kohleanz[uü]nder|ventilator|lüfter|luefter|"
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
                        "description": "Target entity_id (e.g. light.wohnzimmer, cover.schlafzimmer, scene.ines_alles_zu)",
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


def build_aliases_and_catalog(pairs: list[tuple[str, str, str]]) -> tuple[dict[str, str], list[dict[str, str]]]:
    """Build normalized alias dictionary and entity catalog from (entity_id, friendly_name, state) tuples."""
    aliases: dict[str, str] = {}
    catalog: list[dict[str, str]] = []

    def _add_alias(alias: str, eid: str) -> None:
        norm = normalize_key(alias)
        if len(norm) >= 3 and not norm.isdigit():
            aliases[norm] = eid

    for eid, fn, st in pairs:
        domain = eid.split(".", 1)[0]
        if domain == "switch" and any(ign in eid for ign in IGNORED_SWITCH_PATTERNS):
            continue
        catalog.append({"entity_id": eid, "name": fn, "state": st, "domain": domain})
        obj_id = eid.split(".", 1)[1]
        _add_alias(fn, eid)
        _add_alias(obj_id.replace("_", " "), eid)
        clean_obj = obj_id.replace("fabian_", "").replace("_", " ")
        clean_fn = fn.replace("Owner", "").replace("Strom", "").strip()
        if clean_obj:
            _add_alias(clean_obj, eid)
        if clean_fn:
            _add_alias(clean_fn, eid)
        if domain == "cover":
            for stem in (fn, obj_id.replace("_", " "), clean_obj):
                base = re.sub(r"\b(rolladen|rollaeden|rollo|rollos|jalousie)\b", "", stem, flags=re.I).strip()
                nb = normalize_key(base)
                if nb:
                    for suf in ("rolladen", "rollo", "rollos"):
                        _add_alias(f"{nb} {suf}", eid)
                        _add_alias(f"{nb}{suf}", eid)
        elif domain == "light":
            for stem in (fn, obj_id.replace("_", " "), clean_obj):
                base = re.sub(r"\b(licht|lampe|leuchte|leds|led)\b", "", stem, flags=re.I).strip()
                nb = normalize_key(base)
                if nb:
                    for suf in ("licht", "lampe", "led"):
                        _add_alias(f"{nb} {suf}", eid)
                        _add_alias(f"{nb}{suf}", eid)
        elif domain in ("switch", "input_boolean"):
            for stem in (fn, obj_id.replace("_", " "), clean_obj):
                base = re.sub(r"\b(strom|steckdose|schalter)\b", "", stem, flags=re.I).strip()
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
