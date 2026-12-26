"""Grok Bot-style 'Teach-Once' Learning Routines: Record, parameterize, refine & replay multi-step workflows."""

from __future__ import annotations

import json
import logging
import os
import re
import time
import uuid
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import ALLOWED_USER_ID, DATA_DIR

log = logging.getLogger("hub.routines")
routine_routes = web.RouteTableDef()

ROUTINES_FILE_CANDIDATES = [
    os.path.join(DATA_DIR, "learned_routines.json"),
    os.path.abspath(
        os.path.join(os.path.dirname(__file__), "..", "personal", "hermes", "scripts", "state", "reflex_playbooks.json")
    ),
]
SAFE_ID_RE = re.compile(r"^[a-zA-Z0-9_-]{2,80}$")


def _primary_routines_file() -> str:
    os.makedirs(DATA_DIR, exist_ok=True)
    return ROUTINES_FILE_CANDIDATES[0]


def load_all_routines() -> list[dict[str, Any]]:
    """Load all learned routines from Hub data dir and Hermes reflex playbooks."""
    merged: dict[str, dict[str, Any]] = {}
    for path in reversed(ROUTINES_FILE_CANDIDATES):
        if os.path.isfile(path):
            try:
                with open(path, encoding="utf-8") as f:
                    items = json.load(f)
                if isinstance(items, list):
                    for item in items:
                        if isinstance(item, dict):
                            rid = str(item.get("playbook_id") or item.get("routine_id") or "")
                            if rid:
                                merged[rid] = item
            except (OSError, ValueError) as exc:
                log.debug("Routine load skipped for %s: %s", path, exc)

    if not merged:
        from server.bootstrap_config import load_server_config_state

        state_autos = load_server_config_state().get("automations") or []
        for idx, auto in enumerate(state_autos):
            if not isinstance(auto, dict):
                continue
            rid = str(auto.get("playbook_id") or auto.get("routine_id") or auto.get("id") or f"preset_{idx}")
            merged[rid] = {
                "playbook_id": rid,
                "name": str(auto.get("name") or rid),
                "channel": "preset",
                "trigger_pattern": str(auto.get("trigger_pattern") or ""),
                "stage1_action": str(auto.get("stage1_action") or ""),
                "stage2_wait": str(auto.get("stage2_wait") or ""),
                "stage2_continuation": auto.get("stage2_continuation") or [],
                "autonomous": bool(auto.get("autonomous", False)),
                "hits": 0,
                "updated_at": time.time(),
            }

    return list(merged.values())


def save_routine(payload: dict[str, Any]) -> dict[str, Any]:
    """Record or update a Teach-Once routine."""
    routines = load_all_routines()
    raw_id = str(payload.get("playbook_id") or payload.get("routine_id") or "").strip()
    if not raw_id or not SAFE_ID_RE.match(raw_id):
        slug = re.sub(r"[^a-z0-9]+", "_", str(payload.get("name") or "routine").lower()).strip("_")[:40]
        raw_id = f"pb_{slug}_{uuid.uuid4().hex[:6]}"

    existing = next((r for r in routines if (r.get("playbook_id") or r.get("routine_id")) == raw_id), None)
    steps = payload.get("stage2_continuation") or payload.get("steps") or []
    if isinstance(steps, str):
        steps = [s.strip() for s in steps.splitlines() if s.strip()]

    entry: dict[str, Any] = {
        "playbook_id": raw_id,
        "name": str(payload.get("name") or (existing or {}).get("name") or "Custom Learned Routine")[:120],
        "channel": str(payload.get("channel") or (existing or {}).get("channel") or "telegram_chat")[:40],
        "trigger_pattern": str(payload.get("trigger_pattern") or (existing or {}).get("trigger_pattern") or "")[:240],
        "stage1_action": str(
            payload.get("stage1_action") or (existing or {}).get("stage1_action") or "direct_dispatch"
        )[:200],
        "stage2_wait": str(payload.get("stage2_wait") or (existing or {}).get("stage2_wait") or "immediate")[:120],
        "stage2_continuation": list(steps),
        "feedback_notes": str(payload.get("feedback_notes") or (existing or {}).get("feedback_notes") or "")[:400],
        "autonomous": bool(payload.get("autonomous", True)),
        "hits": int((existing or {}).get("hits", 0)) + 1,
        "updated_at": time.time(),
    }

    by_id = {str(r.get("playbook_id") or r.get("routine_id")): r for r in routines}
    by_id[raw_id] = entry

    target_file = _primary_routines_file()
    with open(f"{target_file}.tmp", "w", encoding="utf-8") as f:
        json.dump(list(by_id.values()), f, indent=2, ensure_ascii=False)
    os.replace(f"{target_file}.tmp", target_file)
    return entry


def delete_routine(routine_id: str) -> bool:
    routines = load_all_routines()
    kept = [r for r in routines if (r.get("playbook_id") or r.get("routine_id")) != routine_id]
    if len(kept) == len(routines):
        return False
    target_file = _primary_routines_file()
    with open(f"{target_file}.tmp", "w", encoding="utf-8") as f:
        json.dump(kept, f, indent=2, ensure_ascii=False)
    os.replace(f"{target_file}.tmp", target_file)
    return True


@routine_routes.get("/api/routines")
async def api_list_routines(_request: web.Request) -> web.Response:
    return web.json_response({"ok": True, "routines": load_all_routines()})


@routine_routes.post("/api/routines")
async def api_save_routine(request: web.Request) -> web.Response:
    uid = request_user(request) or str(request.get("user_id") or ALLOWED_USER_ID)
    if not uid:
        return web.json_response({"error": "Unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "Malformed JSON"}, status=400)
    saved = save_routine(body)
    return web.json_response({"ok": True, "routine": saved})


@routine_routes.post("/api/routines/{routine_id}/run")
async def api_run_routine(request: web.Request) -> web.Response:
    rid = request.match_info.get("routine_id", "")
    routines = load_all_routines()
    target = next((r for r in routines if (r.get("playbook_id") or r.get("routine_id")) == rid), None)
    if not target:
        return web.json_response({"error": "Routine not found"}, status=404)

    target["hits"] = int(target.get("hits", 0)) + 1
    save_routine(target)
    return web.json_response(
        {
            "ok": True,
            "routine_id": rid,
            "name": target.get("name"),
            "executed_stage1": target.get("stage1_action"),
            "queued_steps": target.get("stage2_continuation", []),
        }
    )


@routine_routes.delete("/api/routines/{routine_id}")
async def api_delete_routine(request: web.Request) -> web.Response:
    rid = request.match_info.get("routine_id", "")
    if not delete_routine(rid):
        return web.json_response({"error": "Routine not found"}, status=404)
    return web.json_response({"ok": True})
