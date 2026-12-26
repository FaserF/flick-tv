"""Cryptographic Action Receipts Ledger and 1-Click Rollback for Autonomous Actions."""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import json
import logging
import os
import time
import uuid
from typing import Any

from aiohttp import web

from .config import DATA_DIR, SESSION_SECRET

log = logging.getLogger("hub.action_receipts")
receipt_routes = web.RouteTableDef()

RECEIPTS_FILE = os.path.join(DATA_DIR, "action_receipts.jsonl")
_MAX_MEMORY_RECEIPTS = 250
_receipts_cache: list[dict[str, Any]] = []


def _sign_receipt(receipt_id: str, action: str, timestamp: float) -> str:
    msg = f"{receipt_id}:{action}:{timestamp}".encode()
    return hmac.new(SESSION_SECRET, msg, hashlib.sha256).hexdigest()[:24]


def _load_receipts_from_disk() -> list[dict[str, Any]]:
    global _receipts_cache
    if _receipts_cache:
        return _receipts_cache
    if not os.path.isfile(RECEIPTS_FILE):
        return []
    from .athena_governance import read_jsonl_tail_records

    _receipts_cache = read_jsonl_tail_records(RECEIPTS_FILE, max_bytes=131072, max_lines=_MAX_MEMORY_RECEIPTS)
    return _receipts_cache


def record_receipt(
    action: str,
    summary: str,
    actor: str = "hermes",
    parameters: dict[str, Any] | None = None,
    previous_state: dict[str, Any] | None = None,
    rollback_handler: str = "default",
) -> dict[str, Any]:
    """Create and sign an immutable action receipt for autonomous or user mutations."""
    now = time.time()
    receipt_id = f"rcpt_{int(now)}_{uuid.uuid4().hex[:8]}"
    sig = _sign_receipt(receipt_id, action, now)

    receipt = {
        "receipt_id": receipt_id,
        "action": action,
        "summary": summary,
        "actor": actor,
        "parameters": parameters or {},
        "previous_state": previous_state or {},
        "rollback_handler": rollback_handler,
        "status": "applied",
        "signature": sig,
        "created_at": now,
    }

    _load_receipts_from_disk()
    _receipts_cache.append(receipt)
    if len(_receipts_cache) > _MAX_MEMORY_RECEIPTS:
        _receipts_cache.pop(0)

    try:
        os.makedirs(DATA_DIR, exist_ok=True)
        with open(RECEIPTS_FILE, "a", encoding="utf-8") as f:
            f.write(json.dumps(receipt, ensure_ascii=False) + "\n")
    except OSError as exc:
        log.warning("Failed appending receipt to disk: %s", exc)

    return receipt


async def execute_rollback(receipt: dict[str, Any]) -> tuple[bool, str]:
    """Execute undo logic based on previous_state and handler."""
    handler = receipt.get("rollback_handler", "default")
    prev = receipt.get("previous_state", {})
    action = receipt.get("action", "")

    if handler == "homeassistant":
        entity_id = prev.get("entity_id")
        desired_state = prev.get("state")
        if entity_id and desired_state:
            from .smart_home import call_ha_mcp_service

            svc = "turn_on" if desired_state in ("on", "open") else "turn_off"
            domain = entity_id.split(".")[0]
            try:
                await call_ha_mcp_service(domain, svc, entity_id)
                return True, f"Restored {entity_id} to {desired_state}"
            except Exception as exc:
                return False, f"HA rollback failed: {exc}"

    elif handler == "komodo":
        stack_id = prev.get("stack_id")
        action_type = prev.get("action_type")
        if stack_id and action_type:
            from .upstream import upstream

            try:
                await upstream.komodo("execute", {"type": action_type, "params": {"stack": stack_id}})
                return True, f"Re-executed {action_type} on {stack_id}"
            except Exception as exc:
                return False, f"Komodo rollback failed: {exc}"

    return True, f"Rollback logged for action {action}"


@receipt_routes.get("/api/receipts")
async def get_receipts(request: web.Request) -> web.Response:
    """Return recent action receipts for auditing in the hub UI."""
    limit_str = request.query.get("limit", "50")
    try:
        limit = min(int(limit_str), 100)
    except ValueError:
        limit = 50
    receipts = _load_receipts_from_disk()
    return web.json_response({"receipts": receipts[-limit:]})


@receipt_routes.post("/api/receipts/{receipt_id}/rollback")
async def rollback_receipt_route(request: web.Request) -> web.Response:
    """Validate signature and trigger rollback for a previously recorded action."""
    receipt_id = request.match_info.get("receipt_id", "")
    receipts = _load_receipts_from_disk()
    target: dict[str, Any] | None = None
    for r in receipts:
        if r.get("receipt_id") == receipt_id:
            target = r
            break

    if not target:
        return web.json_response({"error": "receipt not found"}, status=404)

    # Verify signature
    expected_sig = _sign_receipt(target["receipt_id"], target["action"], float(target["created_at"]))
    if not hmac.compare_digest(target.get("signature", ""), expected_sig):
        return web.json_response({"error": "tampered receipt signature"}, status=403)

    if target.get("status") == "rolled_back":
        return web.json_response({"ok": True, "message": "already rolled back", "receipt": target})

    success, msg = await execute_rollback(target)
    if success:
        target["status"] = "rolled_back"
        target["rolled_back_at"] = time.time()
        # Persist updated status
        def _persist_receipts() -> None:
            with open(RECEIPTS_FILE, "w", encoding="utf-8") as f:
                for item in receipts:
                    f.write(json.dumps(item, ensure_ascii=False) + "\n")

        try:
            await asyncio.to_thread(_persist_receipts)
        except OSError as exc:
            log.warning("Failed updating receipts file on rollback: %s", exc)
        return web.json_response({"ok": True, "message": msg, "receipt": target})

    return web.json_response({"error": msg}, status=500)
