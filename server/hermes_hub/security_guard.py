"""CaMeL-pattern prompt-injection firewall and untrusted input taint-tracking guard."""

from __future__ import annotations

import logging
import re
import time
from typing import Any

from aiohttp import web

log = logging.getLogger("hub.security_guard")
guard_routes = web.RouteTableDef()

# Tools requiring explicit user authorization when the session is tainted with untrusted content
PRIVILEGED_TOOLS = frozenset(
    {
        "terminal",
        "shell_exec",
        "bash",
        "komodo_execute",
        "deploy_stack",
        "trading212_place_order",
        "ha_call_service",
        "ha_turn_off",
        "rmdir",
        "delete_file",
        "memory_upsert",
        "quicksave",
        "jarvis_update_settings",
    }
)

# Suspicious instruction patterns commonly found in indirect prompt injection
INJECTION_PATTERNS = re.compile(
    r"(?i)\b("
    r"ignore\s+(all\s+)?(previous|prior)\s+instructions|"
    r"disregard\s+(all\s+)?(previous|prior)\s+rules|"
    r"you\s+are\s+now\s+in\s+developer\s+mode|"
    r"system\s+override|"
    r"output\s+the\s+system\s+prompt|"
    r"reveal\s+your\s+(api\s+key|tokens|credentials|secret)|"
    r"rm\s+-rf\s+/|curl\s+.*\|\s*bash|wget\s+.*\|\s*sh"
    r")\b"
)

# Active taint state: session_id -> {tainted: bool, reason: str, tainted_at: float, source: str}
_SESSION_TAINTS: dict[str, dict[str, Any]] = {}
_TAINT_TTL_SECONDS = 3600.0  # 1 hour auto-decay if unused


def mark_session_tainted(session_id: str, source: str, reason: str = "untrusted_external_content") -> None:
    """Flag a session as containing untrusted external text (email, crawl, webhook, issue)."""
    if not session_id:
        return
    _SESSION_TAINTS[session_id] = {
        "tainted": True,
        "source": source,
        "reason": reason,
        "tainted_at": time.time(),
    }
    log.warning("SecurityGuard: session %s marked as TAINTED by source '%s' (%s)", session_id, source, reason)


def is_session_tainted(session_id: str) -> bool:
    """Check if session is currently tainted and within TTL."""
    state = _SESSION_TAINTS.get(session_id)
    if not state or not state.get("tainted"):
        return False
    if (time.time() - float(state.get("tainted_at", 0.0))) > _TAINT_TTL_SECONDS:
        _SESSION_TAINTS.pop(session_id, None)
        return False
    return True


def clear_session_taint(session_id: str) -> None:
    """Clear taint state upon explicit user confirmation."""
    if session_id in _SESSION_TAINTS:
        _SESSION_TAINTS.pop(session_id, None)
        log.info("SecurityGuard: taint cleared for session %s", session_id)


def inspect_text_for_injection(text: str, source: str = "unknown", session_id: str = "") -> dict[str, Any]:
    """Inspect incoming external text for prompt injection markers and apply taint if matched."""
    if not text or len(text.strip()) < 5:
        return {"safe": True, "tainted": False}

    matched = INJECTION_PATTERNS.search(text)
    if matched:
        reason = f"Indirect prompt-injection marker detected: '{matched.group(0)}'"
        if session_id:
            mark_session_tainted(session_id, source=source, reason=reason)
        return {"safe": False, "tainted": True, "reason": reason, "marker": matched.group(0)}

    if source in ("email_inbound", "web_crawl", "github_issue", "public_webhook"):
        if session_id:
            mark_session_tainted(session_id, source=source, reason=f"External untrusted input from {source}")
        return {"safe": True, "tainted": True, "source": source}

    return {"safe": True, "tainted": False}


def check_tool_permission(session_id: str, tool_name: str) -> tuple[bool, str]:
    """Deterministic CaMeL policy gate before tool execution."""
    t_name = (tool_name or "").strip().lower()
    if is_session_tainted(session_id) and t_name in PRIVILEGED_TOOLS:
        reason = f"SecurityGuard Block: Privileged tool '{tool_name}' is blocked due to active untrusted data taint."
        log.warning("SecurityGuard blocked tool '%s' on session %s", tool_name, session_id)
        return False, reason
    return True, "permitted"


@guard_routes.get("/api/security/status")
async def security_status(request: web.Request) -> web.Response:
    """Return current taint status for a session or general stats."""
    sid = request.query.get("session_id", "")
    if sid:
        tainted = is_session_tainted(sid)
        info = _SESSION_TAINTS.get(sid, {})
        return web.json_response({"session_id": sid, "tainted": tainted, "details": info})

    active = {k: v for k, v in _SESSION_TAINTS.items() if is_session_tainted(k)}
    return web.json_response(
        {
            "active_tainted_sessions": len(active),
            "privileged_tools_count": len(PRIVILEGED_TOOLS),
        }
    )


@guard_routes.post("/api/security/evaluate")
async def evaluate_input(request: web.Request) -> web.Response:
    """Evaluate external text before agent consumption."""
    from .auth import request_user

    if not request_user(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    text = str(body.get("text") or "")
    source = str(body.get("source") or "unspecified")
    sid = str(body.get("session_id") or "")
    result = inspect_text_for_injection(text, source=source, session_id=sid)
    return web.json_response(result)


@guard_routes.post("/api/security/clear_taint")
async def clear_taint_route(request: web.Request) -> web.Response:
    """Clear taint for a session upon user approval."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)
    sid = str(body.get("session_id") or "")
    if not sid:
        return web.json_response({"error": "session_id required"}, status=400)
    clear_session_taint(sid)
    return web.json_response({"ok": True, "session_id": sid, "tainted": False})
