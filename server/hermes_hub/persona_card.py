"""Persona Voice Card v1.0 Schema Validator, Anti-Sycophancy Filter & Active Persona Router (`telagod/code-abyss` pattern)."""

from __future__ import annotations

import json
import os
import re
from typing import Any

from aiohttp import web

persona_routes = web.RouteTableDef()

PERSONAS_DIR = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "personal", "personas"))
REQUIRED_CARD_FIELDS = {
    "version",
    "slug",
    "name",
    "stance",
    "register",
    "anti_sycophancy_rules",
    "forbidden_phrases",
    "preferred_cadence",
}

SYCOPHANTIC_OPENER_RE = re.compile(
    r"^\s*(?:great\s+question!?|you(?:'re|\s+are)\s+absolutely\s+right!?|certainly!?|of\s+course!?|"
    r"i(?:'d|\s+would)\s+be\s+happy\s+to\s+help!?|gerne!?|natürlich\s+helfe\s+ich\s+dir[^.!]*[.!]|"
    r"das\s+ist\s+eine\s+(?:sehr\s+)?gute\s+frage!?)\s*",
    re.IGNORECASE,
)

_ACTIVE_PERSONA_SLUG: str = os.getenv("JARVIS_ACTIVE_PERSONA", "jarvis-executive")


def validate_persona_card(card: dict[str, Any]) -> tuple[bool, list[str]]:
    """Strict schema validation (`additionalProperties: false` equivalent)."""
    errors: list[str] = []
    if not isinstance(card, dict):
        return False, ["Card must be a JSON object"]

    missing = REQUIRED_CARD_FIELDS - set(card.keys())
    extra = set(card.keys()) - REQUIRED_CARD_FIELDS
    if missing:
        errors.append(f"Missing required fields: {sorted(missing)}")
    if extra:
        errors.append(f"Forbidden additionalProperties: {sorted(extra)}")
    if card.get("version") != "1.0":
        errors.append("version must be '1.0'")
    for str_field in ("slug", "name", "stance", "register", "preferred_cadence"):
        val = card.get(str_field)
        if not isinstance(val, str) or not val.strip():
            errors.append(f"'{str_field}' must be a non-empty string")
    for list_field in ("anti_sycophancy_rules", "forbidden_phrases"):
        val = card.get(list_field)
        if not isinstance(val, list) or not val or not all(isinstance(x, str) and x.strip() for x in val):
            errors.append(f"'{list_field}' must be a non-empty list of strings")

    return len(errors) == 0, errors


def load_all_personas() -> dict[str, dict[str, Any]]:
    cards: dict[str, dict[str, Any]] = {}
    if os.path.isdir(PERSONAS_DIR):
        for fname in sorted(os.listdir(PERSONAS_DIR)):
            if not fname.endswith(".json"):
                continue
            fpath = os.path.join(PERSONAS_DIR, fname)
            try:
                with open(fpath, encoding="utf-8") as f:
                    data = json.load(f)
                ok, _ = validate_persona_card(data)
                if ok:
                    cards[data["slug"]] = data
            except Exception:
                continue
    if not cards:
        cards["jarvis-executive"] = {
            "version": "1.0",
            "slug": "jarvis-executive",
            "name": "Jarvis Executive (Default)",
            "stance": "Calm, hyper-competent executive chief of staff and principal architect.",
            "register": "Concise, high-signal, direct, zero fluff.",
            "anti_sycophancy_rules": [
                "Never open with sycophantic filler",
                "Challenge unsafe assumptions directly",
            ],
            "forbidden_phrases": ["Great question!", "You're absolutely right!", "Gerne!"],
            "preferred_cadence": "Lead with the outcome or direct answer.",
        }
    return cards


def get_active_persona() -> dict[str, Any]:
    cards = load_all_personas()
    return cards.get(_ACTIVE_PERSONA_SLUG) or next(iter(cards.values()))


def set_active_persona(slug: str) -> dict[str, Any]:
    global _ACTIVE_PERSONA_SLUG
    cards = load_all_personas()
    if slug not in cards:
        raise KeyError(f"Unknown persona slug: {slug}")
    _ACTIVE_PERSONA_SLUG = slug
    return cards[slug]


def enforce_anti_sycophancy(text: str, persona: dict[str, Any] | None = None) -> str:
    """Strips sycophantic openers and forbidden phrases from model output."""
    if not text:
        return ""
    cleaned = SYCOPHANTIC_OPENER_RE.sub("", text).strip()
    card = persona or get_active_persona()
    for phrase in card.get("forbidden_phrases", []):
        if phrase and cleaned.lower().startswith(phrase.lower()):
            cleaned = cleaned[len(phrase) :].lstrip(" ,.!:-")
    return cleaned or text.strip()


def render_persona_system_clause(slug: str | None = None) -> str:
    cards = load_all_personas()
    card = cards.get(slug or _ACTIVE_PERSONA_SLUG) or get_active_persona()
    rules = "; ".join(card.get("anti_sycophancy_rules", []))
    return (
        f"[Persona Voice Card v1.0: {card['name']}] "
        f"Stance: {card['stance']} Register: {card['register']} "
        f"Cadence: {card['preferred_cadence']} Anti-Sycophancy: {rules}."
    )


@persona_routes.get("/api/personas")
async def api_list_personas(_req: web.Request) -> web.Response:
    cards = load_all_personas()
    return web.json_response(
        {
            "ok": True,
            "active": _ACTIVE_PERSONA_SLUG,
            "personas": list(cards.values()),
            "system_clause": render_persona_system_clause(),
        }
    )


@persona_routes.post("/api/personas/active")
async def api_set_active_persona(req: web.Request) -> web.Response:
    try:
        body = await req.json()
    except Exception:
        body = {}
    slug = str(body.get("slug") or "").strip()
    try:
        active = set_active_persona(slug)
    except KeyError as exc:
        return web.json_response({"ok": False, "error": str(exc)}, status=400)
    return web.json_response(
        {
            "ok": True,
            "active": active["slug"],
            "persona": active,
            "system_clause": render_persona_system_clause(active["slug"]),
        }
    )
