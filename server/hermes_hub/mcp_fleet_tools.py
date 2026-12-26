"""MCP tool definitions and handlers for the SmartHome Launcher fleet MCP server."""

from __future__ import annotations

import logging
import re
from typing import Any

from . import notification_ai_assistant as ai_assistant
from . import notification_mesh as mesh
from . import wellbeing_routes as wellbeing
from .mobile_link import dispatch_mobile_command, get_all_devices
from .mobile_link_events import classify_mobile_action
from .notification_router import route_user_notification
from .tv_remote_adb import dispatch_adb_tv_command, list_adb_devices, with_adb_lease

log = logging.getLogger("hub.mcp_fleet_tools")

_SENSITIVE_TEXT_RE = re.compile(
    r"(?i)\b(?:password|passwd|pin|otp|cvv|iban|secret|token|bearer|sk-[a-z0-9_-]{8,})\b"
)
_CARD_OR_OTP_RE = re.compile(r"\b(?:\d{4}[\s-]?){3}\d{4}\b|\b\d{6}\b")


def redact_ui_tree(node: Any) -> Any:
    """Recursively redact passwords, tokens, OTPs, and card numbers from Accessibility UI trees."""
    if isinstance(node, list):
        return [redact_ui_tree(item) for item in node]
    if not isinstance(node, dict):
        return node
    out = dict(node)
    is_pw = bool(out.get("password") or out.get("is_password") or out.get("isPassword"))
    for field in ("text", "content_desc", "contentDescription", "hint", "value"):
        if field in out and isinstance(out[field], str):
            val = out[field]
            if is_pw or _SENSITIVE_TEXT_RE.search(val):
                out[field] = "[REDACTED]"
            elif _CARD_OR_OTP_RE.search(val):
                out[field] = "[REDACTED_NUMERIC]"
    for child_key in ("children", "nodes", "tree"):
        if child_key in out:
            out[child_key] = redact_ui_tree(out[child_key])
    return out


TOOL_SPECS: list[dict[str, Any]] = [
    {"name": "launcher_devices_list", "description": "List connected Companion & ADB devices.", "inputSchema": {"type": "object", "properties": {}}},
    {"name": "launcher_device_vitals", "description": "Fetch battery, network, and telemetry vitals for a device.", "inputSchema": {"type": "object", "properties": {"device_id": {"type": "string"}}, "required": ["device_id"]}},
    {"name": "launcher_ui_tree", "description": "Read AccessibilityService UI tree (zero-ADB) with secret redaction.", "inputSchema": {"type": "object", "properties": {"device_id": {"type": "string"}}, "required": ["device_id"]}},
    {"name": "launcher_ui_action", "description": "Perform an AccessibilityService UI action on a device.", "inputSchema": {"type": "object", "properties": {"device_id": {"type": "string"}, "action": {"type": "string"}, "params": {"type": "object"}}, "required": ["device_id", "action"]}},
    {"name": "launcher_screenshot", "description": "Capture screenshot (Companion first, 15s ephemeral ADB lease fallback).", "inputSchema": {"type": "object", "properties": {"device_id": {"type": "string"}, "adb_serial": {"type": "string"}}, "required": ["device_id"]}},
    {"name": "launcher_app_control", "description": "Launch, stop, enable, or disable an app on a device.", "inputSchema": {"type": "object", "properties": {"device_id": {"type": "string"}, "package": {"type": "string"}, "action": {"type": "string"}}, "required": ["device_id", "package", "action"]}},
    {"name": "launcher_device_shell", "description": "Execute a shell command gated by classify_mobile_action.", "inputSchema": {"type": "object", "properties": {"device_id": {"type": "string"}, "command": {"type": "string"}, "session_id": {"type": "string"}}, "required": ["device_id", "command"]}},
    {"name": "launcher_files_transfer", "description": "List, push, or pull files on a connected device.", "inputSchema": {"type": "object", "properties": {"device_id": {"type": "string"}, "operation": {"type": "string"}, "path": {"type": "string"}, "content": {"type": "string"}}, "required": ["device_id", "operation"]}},
    {"name": "launcher_notifications_query", "description": "Query cross-device Notification Mesh items.", "inputSchema": {"type": "object", "properties": {"tab": {"type": "string"}, "source": {"type": "string"}, "limit": {"type": "integer"}}}},
    {"name": "launcher_notifications_send", "description": "Route and send a notification across devices.", "inputSchema": {"type": "object", "properties": {"user_id": {"type": "string"}, "title": {"type": "string"}, "body": {"type": "string"}, "category": {"type": "string"}, "priority": {"type": "integer"}, "target_device": {"type": "string"}}, "required": ["title", "body"]}},
    {"name": "launcher_notifications_act", "description": "Act on a mesh notification (dismiss, restore, send_draft, reflex).", "inputSchema": {"type": "object", "properties": {"notification_id": {"type": "string"}, "action": {"type": "string"}, "mode": {"type": "string"}, "text": {"type": "string"}, "pattern": {"type": "string"}}, "required": ["notification_id", "action"]}},
    {"name": "launcher_wellbeing_control", "description": "Read, ack, or snooze cross-device wellbeing reminders.", "inputSchema": {"type": "object", "properties": {"user_id": {"type": "string"}, "action": {"type": "string"}, "reminder_type": {"type": "string"}, "minutes": {"type": "integer"}}, "required": ["action"]}},
    {"name": "launcher_assistant_run", "description": "Run the 3-tier notification/message AI triage assistant.", "inputSchema": {"type": "object", "properties": {"title": {"type": "string"}, "body": {"type": "string"}, "package_name": {"type": "string"}, "can_reply": {"type": "boolean"}, "allow_llm": {"type": "boolean"}}}},
]


async def call_fleet_tool(name: str, args: dict[str, Any]) -> dict[str, Any]:
    """Dispatch an MCP tool call by name and return a structured result dict."""
    if name == "launcher_devices_list":
        return {"ok": True, "companion_devices": get_all_devices(), "adb_devices": await list_adb_devices()}

    if name == "launcher_device_vitals":
        dev_id = str(args.get("device_id") or "")
        match = next((d for d in get_all_devices() if d.get("device_id") == dev_id), None)
        return {"ok": match is not None, "device_id": dev_id, "vitals": match}

    if name == "launcher_ui_tree":
        dev_id = str(args.get("device_id") or "")
        res = await dispatch_mobile_command("ui_get_screen_state", {"_owner_authenticated": True}, device_id=dev_id)
        if isinstance(res.get("result"), dict):
            res = {**res, "result": redact_ui_tree(res["result"])}
        return res

    if name == "launcher_ui_action":
        dev_id = str(args.get("device_id") or "")
        action = str(args.get("action") or "")
        params = dict(args.get("params") or {}) if isinstance(args.get("params"), dict) else {}
        return await dispatch_mobile_command(action, params, device_id=dev_id)

    if name == "launcher_screenshot":
        dev_id = str(args.get("device_id") or "")
        comp = await dispatch_mobile_command("ui_take_screenshot", {"_owner_authenticated": True}, device_id=dev_id)
        if comp.get("ok"):
            return {"ok": True, "transport": "companion", "result": comp.get("result")}
        serial = str(args.get("adb_serial") or dev_id.removeprefix("adb:")).strip()
        if not serial:
            return comp
        async with with_adb_lease(serial, connect=True):
            adb_res = await dispatch_adb_tv_command(serial, "tv_tweak", {"tweak": "screenshot"})
        return {"ok": bool(adb_res.get("ok")), "transport": "adb_lease_15s", "result": adb_res}

    if name == "launcher_app_control":
        dev_id = str(args.get("device_id") or "")
        pkg = str(args.get("package") or "")
        sub = str(args.get("action") or "open")
        return await dispatch_mobile_command("tv_control_app", {"package": pkg, "action": sub}, device_id=dev_id)

    if name == "launcher_device_shell":
        dev_id = str(args.get("device_id") or "")
        cmd = str(args.get("command") or "")
        session_id = str(args.get("session_id") or "")
        is_crit, cat = classify_mobile_action("adb_shell", {"command": cmd})
        if is_crit and not session_id:
            return {
                "ok": False,
                "blocked": True,
                "category": cat,
                "error": f"SAFETY_GATE: '{cmd}' classified as {cat}; session_id approval required.",
            }
        return await dispatch_mobile_command("adb_shell", {"command": cmd, "session_id": session_id}, device_id=dev_id)

    if name == "launcher_files_transfer":
        dev_id = str(args.get("device_id") or "")
        op = str(args.get("operation") or "list").lower()
        params = {"operation": op, "path": str(args.get("path") or ""), "content": str(args.get("content") or "")}
        return await dispatch_mobile_command(f"file_{op}", params, device_id=dev_id)

    if name == "launcher_notifications_query":
        items = mesh.list_mesh_notifications(
            tab=str(args.get("tab") or "active"),
            source=str(args.get("source") or "all"),
            limit=int(args.get("limit") or 50),
        )
        return {"ok": True, "count": len(items), "items": items}

    if name == "launcher_notifications_send":
        return await route_user_notification(
            user_id=str(args.get("user_id") or "default"),
            title=str(args.get("title") or ""),
            body=str(args.get("body") or ""),
            category=str(args.get("category") or "general"),
            priority=int(args.get("priority") or 3),
            target_device=str(args.get("target_device") or "auto"),
        )

    if name == "launcher_notifications_act":
        mid = str(args.get("notification_id") or "")
        act = str(args.get("action") or "dismiss").lower()
        if act == "dismiss":
            res = await mesh.dismiss_mesh_notification(mid, mode=str(args.get("mode") or "user"))
            return res or {"ok": False, "error": "not found"}
        if act == "restore":
            res = await mesh.restore_mesh_notification(mid)
            return res or {"ok": False, "error": "not found"}
        if act == "reflex":
            from . import notification_vector_learner as learner

            rule = await learner.save_reflex_playbook(str(args.get("package_name") or "*"), str(args.get("pattern") or mid), action="allow")
            return {"ok": True, "reflex": rule}
        return {"ok": False, "error": f"unsupported notification action: {act}"}

    if name == "launcher_wellbeing_control":
        uid = str(args.get("user_id") or "default")
        act = str(args.get("action") or "state").lower()
        if act == "state":
            return wellbeing.build_wellbeing_snapshot(uid)
        if act == "ack":
            rec = wellbeing._get_user_record(uid)
            rtype = str(args.get("reminder_type") or "all")
            if rtype in ("all", *wellbeing.REMINDER_TYPES):
                for entry in (rec.get("screen_minutes_by_device") or {}).values():
                    entry["minutes"] = 0.0
                if rtype in ("all", "shorts_limit"):
                    rec["shorts_minutes"] = 0.0
            return wellbeing.build_wellbeing_snapshot(uid)
        if act == "snooze":
            import time

            rec = wellbeing._get_user_record(uid)
            rtype = str(args.get("reminder_type") or "stand_up")
            mins = max(1, min(1440, int(args.get("minutes") or 15)))
            rec.setdefault("snoozed_until", {})[rtype] = time.time() + mins * 60.0
            return wellbeing.build_wellbeing_snapshot(uid)
        return {"ok": False, "error": f"unsupported wellbeing action: {act}"}

    if name == "launcher_assistant_run":
        return await ai_assistant.triage_notification(args, allow_llm=bool(args.get("allow_llm", True)))

    raise KeyError(f"Unknown MCP tool: {name}")
