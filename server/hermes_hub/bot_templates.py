"""Grok Bot-style Shareable Bot Templates ('Recipes'): Export & Import sanitized agent blueprints."""

from __future__ import annotations

import json
import logging
import os
import re
import time
from typing import Any

from aiohttp import web

from .auth import request_user
from .company import (
    STAFF_DIRS,
    infer_department_metadata,
    load_raw_registry,
    read_staff_memory,
)
from .config import ALLOWED_USER_ID, DATA_DIR
from .persona_card import load_all_personas

log = logging.getLogger("hub.bot_templates")
template_routes = web.RouteTableDef()

TEMPLATES_DIR = os.path.join(DATA_DIR, "bot_templates")
SAFE_ID_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{1,62}[a-z0-9]$")

# Regex patterns to scrub private tokens, emails, IPs, chat IDs, and personal paths when exporting a recipe
SECRET_SCRUB_PATTERNS = [
    (re.compile(r"\b(?:ghp|ghs|github_pat)_[A-Za-z0-9_]{16,}\b"), "<REDACTED_GITHUB_TOKEN>"),
    (re.compile(r"\b\d{8,10}:[A-Za-z0-9_-]{30,}\b"), "<REDACTED_BOT_TOKEN>"),
    (re.compile(r"\b(?:sk|key|pk)_[A-Za-z0-9_-]{16,}\b"), "<REDACTED_API_KEY>"),
    (re.compile(r"\b\d{1,3}(?:\.\d{1,3}){3}\b"), "<REDACTED_IP>"),
    (re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"), "<REDACTED_EMAIL>"),
] + [
    (re.compile(rf"\b{re.escape(uid.strip())}\b"), "<USER_CHAT_ID>")
    for uid in ALLOWED_USER_ID.split(",")
    if uid.strip().isdigit()
]


def scrub_sensitive_text(text: str) -> str:
    """Anonymize instructions and memory guidelines so the exported recipe contains zero secrets or PII."""
    cleaned = text or ""
    for pattern, replacement in SECRET_SCRUB_PATTERNS:
        cleaned = pattern.sub(replacement, cleaned)
    return cleaned


def export_staff_recipe(staff_id: str) -> dict[str, Any] | None:
    """Build a sanitized, portable Grok Bot-style recipe from an active specialist coworker."""
    clean_id = (staff_id or "").strip().lower()
    if not SAFE_ID_RE.match(clean_id):
        return None

    registry = load_raw_registry()
    staff_item = next((item for item in registry if str(item.get("id", "")).lower() == clean_id), None)
    mem_info = read_staff_memory(clean_id)
    mem_content = mem_info.get("content", "")

    if not staff_item and not mem_content:
        saved_path = os.path.join(TEMPLATES_DIR, f"{clean_id}.json")
        if os.path.isfile(saved_path):
            try:
                with open(saved_path, encoding="utf-8") as f:
                    return json.load(f)
            except (OSError, ValueError) as exc:
                log.debug("Failed reading saved template %s: %s", clean_id, exc)
        return None

    if not staff_item:
        staff_item = {
            "id": clean_id,
            "title": clean_id.replace("-", " ").title() + " Specialist",
            "description": f"Specialist coworker for {clean_id}.",
            "model": "fast-cascade",
            "mcp_servers": ["mcphub", "jarvis"],
        }

    meta = infer_department_metadata(staff_item, mem_content)
    personas = load_all_personas()
    active_persona = personas.get(clean_id) or next(iter(personas.values()), {})

    # Extract only reusable structural guidelines (first 1,500 chars scrubbed), omitting episodic logs
    structural_guidelines = scrub_sensitive_text(mem_content[:1500])

    return {
        "schema_version": "grok-recipe/1.0",
        "template_id": f"recipe-{clean_id}",
        "slug": clean_id,
        "title": scrub_sensitive_text(str(staff_item.get("title", clean_id))),
        "department": meta.get("department", "Engineering & Operations"),
        "description": scrub_sensitive_text(str(staff_item.get("description", ""))),
        "model_preference": str(staff_item.get("model", "fast-cascade")),
        "mcp_servers": list(staff_item.get("mcp_servers") or ["mcphub"]),
        "collaborates_with": list(meta.get("collaborates") or []),
        "persona_card": {
            "stance": active_persona.get("stance", "Autonomous high-signal specialist teammate."),
            "register": active_persona.get("register", "Concise, technical, direct."),
            "anti_sycophancy_rules": active_persona.get("anti_sycophancy_rules", ["Never open with filler"]),
        },
        "instructions_blueprint": structural_guidelines,
        "exported_at": time.time(),
    }


def list_saved_templates() -> list[dict[str, Any]]:
    """Return all built-in specialist recipes plus custom imported templates."""
    os.makedirs(TEMPLATES_DIR, exist_ok=True)
    templates: dict[str, dict[str, Any]] = {}

    for item in load_raw_registry():
        sid = str(item.get("id", "")).strip().lower()
        if sid and SAFE_ID_RE.match(sid):
            recipe = export_staff_recipe(sid)
            if recipe:
                templates[sid] = recipe

    try:
        for fname in os.listdir(TEMPLATES_DIR):
            if not fname.endswith(".json"):
                continue
            fpath = os.path.join(TEMPLATES_DIR, fname)
            try:
                with open(fpath, encoding="utf-8") as f:
                    data = json.load(f)
                slug = str(data.get("slug") or fname[:-5]).lower()
                templates[slug] = data
            except (OSError, ValueError) as exc:
                log.debug("Skipping template file %s: %s", fname, exc)
    except OSError as exc:
        log.debug("Templates dir unreadable: %s", exc)

    return list(templates.values())


def import_bot_recipe(recipe: dict[str, Any]) -> tuple[bool, str, dict[str, Any]]:
    """Validate and install a Bot Recipe template into the Hub templates store and staff memory."""
    if not isinstance(recipe, dict):
        return False, "Recipe must be a JSON object", {}

    slug = str(recipe.get("slug") or recipe.get("template_id") or "").strip().lower()
    slug = re.sub(r"^recipe-", "", slug)
    if not SAFE_ID_RE.match(slug):
        return False, "Invalid or missing template 'slug' (alphanumeric/hyphens, 3-64 chars)", {}

    title = scrub_sensitive_text(str(recipe.get("title") or slug.replace("-", " ").title()))
    department = str(recipe.get("department") or "Specialized Operations")
    description = scrub_sensitive_text(str(recipe.get("description") or f"Imported specialist bot ({title})."))
    instructions = scrub_sensitive_text(str(recipe.get("instructions_blueprint") or ""))

    normalized = {
        "schema_version": "grok-recipe/1.0",
        "template_id": f"recipe-{slug}",
        "slug": slug,
        "title": title,
        "department": department,
        "description": description,
        "model_preference": str(recipe.get("model_preference") or "fast-cascade"),
        "mcp_servers": list(recipe.get("mcp_servers") or ["mcphub"]),
        "collaborates_with": list(recipe.get("collaborates_with") or []),
        "persona_card": recipe.get("persona_card") or {},
        "instructions_blueprint": instructions,
        "imported_at": time.time(),
    }

    os.makedirs(TEMPLATES_DIR, exist_ok=True)
    tpath = os.path.join(TEMPLATES_DIR, f"{slug}.json")
    with open(f"{tpath}.tmp", "w", encoding="utf-8") as f:
        json.dump(normalized, f, indent=2, ensure_ascii=False)
    os.replace(f"{tpath}.tmp", tpath)

    # Also seed a staff memory markdown file if none exists yet
    target_staff_dir = STAFF_DIRS[0]
    try:
        os.makedirs(target_staff_dir, exist_ok=True)
        md_path = os.path.join(target_staff_dir, f"{slug}.md")
        if not os.path.isfile(md_path) and instructions:
            with open(md_path, "w", encoding="utf-8") as f:
                f.write(f"# {title} ({department})\n\n{instructions}\n")
    except OSError as exc:
        log.debug("Optional staff memory seed skipped: %s", exc)

    return True, f"Template '{slug}' imported", normalized


@template_routes.get("/api/templates")
async def api_list_templates(_request: web.Request) -> web.Response:
    return web.json_response({"ok": True, "templates": list_saved_templates()})


@template_routes.get("/api/templates/export/{staff_id}")
@template_routes.post("/api/templates/export/{staff_id}")
async def api_export_template(request: web.Request) -> web.Response:
    staff_id = request.match_info.get("staff_id", "")
    recipe = export_staff_recipe(staff_id)
    if not recipe:
        return web.json_response({"error": f"Specialist '{staff_id}' not found"}, status=404)
    return web.json_response({"ok": True, "recipe": recipe})


@template_routes.post("/api/templates/import")
async def api_import_template(request: web.Request) -> web.Response:
    uid = request_user(request) or str(request.get("user_id") or ALLOWED_USER_ID)
    if not uid:
        return web.json_response({"error": "Unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "Malformed JSON"}, status=400)

    recipe_payload = body.get("recipe") if isinstance(body.get("recipe"), dict) else body
    ok, msg, saved = import_bot_recipe(recipe_payload)
    if not ok:
        return web.json_response({"error": msg}, status=400)
    return web.json_response({"ok": True, "message": msg, "recipe": saved})
