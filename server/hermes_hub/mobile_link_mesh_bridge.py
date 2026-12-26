"""Notification mesh bridge, action risk classification, and cross-device push fanout."""

from __future__ import annotations

import asyncio
import logging
from typing import Any

log = logging.getLogger("hub.mobile_link.events")

_DESTRUCTIVE_ACTIONS = frozenset({
    "cleanup_execute", "file_delete", "file_write", "file_replace",
    "tv_delete_file", "tv_install_apk", "tv_debloat_run", "tv_launcher_switch",
    "tv_push_file", "set_secure_setting", "trigger_update",
    "app_self_update", "check_and_install_update",
})
_PRIVACY_ACTIONS = frozenset({
    "ui_get_screen_state", "ui_take_screenshot", "screen_capture",
    "camera_take_photo", "take_photo", "list_photos", "camera_list",
    "location_get", "get_clipboard", "set_clipboard", "sms_list",
    "get_messages", "call_log_list", "get_calls", "list_calls",
    "file_read", "file_download", "android_get_screen_state",
})
_CRITICAL_CONTROL_ACTIONS = frozenset({
    "send_sms", "sms_send", "notification_reply", "place_call",
    "browser_task", "wake_sync", "adb_shell", "shell_exec",
    "adb_command", "tv_type_text",
})
_TV_CLIENT_MARKERS = ("tv", "beyondtv", "smart-tv", "wohnzimmer", "schlafzimmer")
_VOIP_MARKERS = ("anruf", "calling", "call", "eingehend", "incoming")
_VOIP_PACKAGES = ("whatsapp", "telegram", "signal", "teams", "skype")


def classify_mobile_action(action: str, params: dict[str, Any]) -> tuple[bool, str]:
    """Classify device actions into safety risk categories."""
    act = action.lower().strip()
    op = str(params.get("operation") or params.get("mode") or "").lower()
    sub_action = str(params.get("action") or "").lower().strip()
    tweak_name = str(params.get("tweak") or "").lower().strip()
    if (
        act in _DESTRUCTIVE_ACTIONS
        or (act == "tv_control_app" and sub_action in ("disable", "enable", "uninstall", "stop", "force_stop"))
        or (act == "tv_tweak" and tweak_name in ("reboot", "private_dns", "animation_scale", "clear_cache", "screen_off"))
        or op == "delete_file"
    ):
        return True, "Destructive"
    if act in _PRIVACY_ACTIONS or (act == "tv_tweak" and tweak_name == "screenshot") or op == "read_file":
        return True, "Privacy-Critical"
    if (
        act in _CRITICAL_CONTROL_ACTIONS
        or op in ("send_approved", "interact")
        or (act.startswith("ui_") and act not in ("ui_find_nodes", "ui_wait_for_idle"))
    ):
        return True, "Critical Control"
    return False, "Safe/Telemetry"


def bridge_notification_to_mesh(device_id: str, item: dict[str, Any]) -> None:
    """Persist notification locally and enqueue it into the notification mesh."""
    try:
        from .notification_store import save_notification

        save_notification(device_id, item)
    except Exception as exc:  # noqa: BLE001
        log.debug("Notification store save skipped: %s", exc)
    try:
        from .notification_ai_assistant import compute_content_fingerprint
        from .notification_mesh import enqueue_mesh_ingest_background

        src_pid = "source-windows-os" if "windows" in device_id.lower() else "source-android-os"
        fp = compute_content_fingerprint(src_pid, item["id"], item["title"], item["text"])
        enqueue_mesh_ingest_background(
            {
                **item,
                "source_plugin_id": src_pid,
                "dedup_key": item["id"],
                "content_fingerprint": fp,
                "os_key": item["id"],
                "body": item["text"],
            }
        )
    except Exception as exc:  # noqa: BLE001
        log.debug("Notification mesh enqueue skipped: %s", exc)


def fanout_notification_push(
    device_id: str,
    item: dict[str, Any],
    ws_connections: dict[str, Any],
    batcher: Any | None,
) -> None:
    """Fan out a posted notification to Windows, TV, and Android WebSocket clients."""
    if "windows" not in device_id.lower():
        push_payload = {
            "id": item["id"],
            "title": f"📱 {item['app_name'] or 'Android'}: {item['title']}",
            "body": item["text"],
            "app_name": item["app_name"],
            "package_name": item["package_name"],
            "timestamp": item["timestamp"],
            "can_reply": item["can_reply"],
            "actions": item["actions"],
            "category": "phone_notification",
        }
        pkg_lower = (item.get("package_name") or "").lower()
        title_lower = (item.get("title") or "").lower()
        text_lower = (item.get("text") or "").lower()
        is_voip_call = any(k in f"{title_lower} {text_lower}" for k in _VOIP_MARKERS) and any(
            p in pkg_lower for p in _VOIP_PACKAGES
        )
        tv_payload = dict(push_payload)
        if is_voip_call:
            tv_payload["category"] = "incoming_call"
            tv_payload["title"] = f"📞 {item['app_name']} Anruf: {item['title']}"

        if batcher is not None and not is_voip_call:
            asyncio.create_task(batcher.enqueue(push_payload, "windows"))
            for cid in list(ws_connections.keys()):
                if any(k in cid.lower() for k in _TV_CLIENT_MARKERS):
                    asyncio.create_task(batcher.enqueue(tv_payload, "tv"))
                    break
            return

        for cid, conn in list(ws_connections.items()):
            if getattr(conn, "closed", True):
                continue
            if cid.startswith("windows-"):
                asyncio.create_task(conn.send_json({"type": "push_notification", "data": push_payload}))
            elif any(k in cid.lower() for k in _TV_CLIENT_MARKERS) or cid != device_id:
                asyncio.create_task(conn.send_json({"type": "push_notification", "data": tv_payload}))
        return

    push_payload = {
        "id": item["id"],
        "title": f"💻 {item['app_name'] or 'Windows'}: {item['title']}",
        "body": item["text"],
        "app_name": item["app_name"] or "Windows",
        "package_name": item["package_name"] or "com.microsoft.windows",
        "timestamp": item["timestamp"],
        "can_reply": item["can_reply"],
        "actions": item["actions"],
        "category": "windows_notification",
    }
    if batcher is not None:
        asyncio.create_task(batcher.enqueue(push_payload, "android"))
        return

    for cid, conn in list(ws_connections.items()):
        if (cid.startswith(("pixel", "android")) or "android" in cid.lower()) and not getattr(conn, "closed", True):
            asyncio.create_task(conn.send_json({"type": "push_notification", "data": push_payload}))
