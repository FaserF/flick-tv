"""Hermes Link: Event handling, notification filtering, and dispatch logic."""

from __future__ import annotations

import asyncio
import html
import json
import logging
import os
import subprocess
import threading
import time
import uuid
from collections.abc import Callable
from typing import Any

from .devices import normalize_device_id
from .webhooks import TOPIC_OFFICE, _send_telegram

log = logging.getLogger("hub.mobile_link.events")

_DHL_EXTRACT_SCRIPT = (
    "import sys; sys.path.insert(0, '/opt/data/scripts'); "
    "import ha_ecosystem_autopilot; "
    "ha_ecosystem_autopilot.extract_and_enroll_dhl_tracking(sys.argv[1], source=sys.argv[2])"
)


def _spawn_dhl_extract(content: str, source: str) -> None:
    """Invoke DHL tracking extraction with argv arguments and reap child in a daemon thread."""
    cmd = ["docker", "exec", "hermes", "python3", "-c", _DHL_EXTRACT_SCRIPT, content, source]

    def _run() -> None:
        try:
            subprocess.run(
                cmd,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                timeout=30,
                check=False,
            )
        except Exception as exc:
            log.debug("DHL extraction worker note: %s", exc)

    threading.Thread(target=_run, daemon=True, name="dhl-extract").start()


def classify_mobile_action(action: str, params: dict[str, Any]) -> tuple[bool, str]:
    """Classify device actions into safety risk categories."""
    act = action.lower().strip()
    op = str(params.get("operation") or params.get("mode") or "").lower()
    sub_action = str(params.get("action") or "").lower().strip()
    tweak_name = str(params.get("tweak") or "").lower().strip()
    if (
        act
        in (
            "cleanup_execute",
            "file_delete",
            "file_write",
            "file_replace",
            "tv_delete_file",
            "tv_install_apk",
            "tv_debloat_run",
            "tv_launcher_switch",
            "tv_push_file",
            "set_secure_setting",
            "trigger_update",
            "app_self_update",
            "check_and_install_update",
        )
        or (act == "tv_control_app" and sub_action in ("disable", "enable", "uninstall", "stop", "force_stop"))
        or (
            act == "tv_tweak"
            and tweak_name in ("reboot", "private_dns", "animation_scale", "clear_cache", "screen_off")
        )
        or op == "delete_file"
    ):
        return True, "Destructive"
    if (
        act
        in (
            "ui_get_screen_state",
            "ui_take_screenshot",
            "screen_capture",
            "camera_take_photo",
            "take_photo",
            "list_photos",
            "camera_list",
            "location_get",
            "get_clipboard",
            "set_clipboard",
            "sms_list",
            "get_messages",
            "call_log_list",
            "get_calls",
            "list_calls",
            "file_read",
            "file_download",
            "android_get_screen_state",
        )
        or (act == "tv_tweak" and tweak_name == "screenshot")
        or op == "read_file"
    ):
        return True, "Privacy-Critical"
    if (
        act
        in (
            "send_sms",
            "sms_send",
            "notification_reply",
            "place_call",
            "browser_task",
            "wake_sync",
            "adb_shell",
            "shell_exec",
            "adb_command",
            "tv_type_text",
        )
        or op in ("send_approved", "interact")
        or (act.startswith("ui_") and act not in ("ui_find_nodes", "ui_wait_for_idle"))
    ):
        return True, "Critical Control"
    return False, "Safe/Telemetry"


def passes_notification_filter(payload: dict[str, Any], filter_script: str) -> bool:
    """Evaluate notification against custom python filter script or system exclusion sets."""
    from .notification_filter import is_notification_allowed

    allowed, _ = is_notification_allowed(payload)
    if not allowed:
        return False
    pkg = str(payload.get("package", "")).lower()
    title, text = str(payload.get("title", "")).strip(), str(payload.get("text", "")).strip()
    if not title and not text:
        return False
    if os.path.isfile(filter_script):
        try:
            inp = json.dumps(
                {
                    "device": payload.get("device_id", "Pixel 10 Pro"),
                    "package": pkg,
                    "app": str(payload.get("app") or pkg),
                    "title": title,
                    "text": text,
                    "timestamp": str(payload.get("timestamp", "")),
                }
            ).encode()
            return (
                subprocess.run(
                    ["python3", filter_script], input=inp, capture_output=True, timeout=3, check=False
                ).returncode
                == 0
            )
        except Exception as exc:
            log.debug("Filter script fallback: %s", exc)
    return pkg not in {
        "android",
        "com.android.systemui",
        "com.google.android.googlequicksearchbox",
        "com.google.android.deskclock",
        "com.android.vending",
        "com.spotify.music",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.telegram.plus",
        "com.snapchat.android",
        "com.instagram.android",
        "com.facebook.orca",
        "com.google.android.gms",
        "com.google.android.tv.remote.service",
    }


def handle_incoming_event(
    device_id: str,
    event_type: str,
    data: dict[str, Any],
    ws_connections: dict[str, Any],
    notifications: list[dict[str, Any]],
    sms_messages: list[dict[str, Any]],
    call_logs: list[dict[str, Any]],
    debug_logs: list[dict[str, Any]],
    ensure_device_fn: Callable[[str, dict[str, Any] | None], dict[str, Any]],
    log_event_fn: Callable[[str, str, str], None],
    send_telegram_fn: Callable[..., Any] = _send_telegram,
    filter_fn: Callable[[dict[str, Any]], bool] | None = None,
    append_ring_fn: Callable[[list[dict[str, Any]], dict[str, Any]], None] | None = None,
    batcher: Any | None = None,
) -> dict[str, Any]:
    """Process incoming telemetry, notification, SMS, call, and system events."""
    device_id = normalize_device_id(device_id)
    dev = ensure_device_fn(device_id, data.get("telemetry") if isinstance(data.get("telemetry"), dict) else data)
    log_event_fn(device_id, event_type, json.dumps(data, ensure_ascii=False)[:200])

    if event_type in ("telemetry_report", "heartbeat", "status"):
        ensure_device_fn(device_id, data)
        if isinstance(data.get("notifications"), list):
            notifications[:] = [n for n in data["notifications"] if isinstance(n, dict)][:50]
        if isinstance(data.get("sms"), list) and data["sms"]:
            sms_messages[:] = [s for s in data["sms"] if isinstance(s, dict)][:30]
        if isinstance(data.get("calls"), list) and data["calls"]:
            call_logs[:] = [c for c in data["calls"] if isinstance(c, dict)][:30]
        return {"ok": True, "event": event_type}

    if event_type == "notification_posted":
        from .mobile_link_helpers import is_virtual_device_id

        if is_virtual_device_id(device_id):
            from .redroid_notifications import handle_redroid_notification

            return handle_redroid_notification(device_id, data)

        ts_val = data.get("timestamp") or int(time.time())
        ts_str = time.strftime("%H:%M", time.localtime(ts_val)) if isinstance(ts_val, (int, float)) else str(ts_val)
        app_str = str(data.get("app") or data.get("app_name") or data.get("package", ""))
        pkg_str = str(data.get("package") or data.get("package_name", ""))
        item = {
            "id": str(data.get("key") or data.get("id") or uuid.uuid4().hex[:10]),
            "device_id": device_id,
            "package": pkg_str,
            "package_name": pkg_str,
            "app": app_str,
            "app_name": app_str,
            "title": str(data.get("title", "")),
            "text": str(data.get("text", "")),
            "can_reply": bool(data.get("can_reply", False)),
            "actions": data.get("actions", []),
            "timestamp": ts_str,
        }
        if filter_fn and not filter_fn(item):
            return {"ok": True, "filtered": True}

        existing = next(
            (
                n
                for n in notifications
                if n.get("id") == item["id"]
                or (
                    n.get("package") == item["package"]
                    and n.get("title") == item["title"]
                    and n.get("text") == item["text"]
                )
            ),
            None,
        )
        if existing is not None and existing.get("title") == item["title"] and existing.get("text") == item["text"]:
            existing["actions"] = item.get("actions", existing.get("actions", []))
            return {"ok": True, "duplicate": True, "notification_id": item["id"]}

        notifications[:] = [n for n in notifications if n.get("id") != item["id"]]
        if append_ring_fn:
            append_ring_fn(notifications, item)
        else:
            notifications.append(item)
        try:
            from .notification_store import save_notification

            save_notification(device_id, item)
        except Exception as exc:
            log.debug("Notification store save skipped: %s", exc)
        try:
            from .notification_ai_assistant import compute_content_fingerprint
            from .notification_mesh import enqueue_mesh_ingest_background

            src_pid = "source-windows-os" if "windows" in device_id.lower() else "source-android-os"
            fp = compute_content_fingerprint(src_pid, item["id"], item["title"], item["text"])
            enqueue_mesh_ingest_background(
                {**item, "source_plugin_id": src_pid, "dedup_key": item["id"], "content_fingerprint": fp, "os_key": item["id"], "body": item["text"]}
            )
        except Exception as exc:
            log.debug("Notification mesh enqueue skipped: %s", exc)

        # Trigger real-time DHL tracking extraction & enrollment immediately
        try:
            full_content = f"{item['title']} {item['text']}"
            if any(
                k in full_content.lower() for k in ("dhl", "paket", "sendung", "tracking", "lieferung", "zustellung")
            ):
                _spawn_dhl_extract(full_content, f"phone:{device_id}")
        except Exception as exc:
            log.debug("Realtime DHL extraction trigger note: %s", exc)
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
            # Check if this is an incoming VOIP call (WhatsApp, Telegram, Signal)
            pkg_lower = (item.get("package_name") or "").lower()
            title_lower = (item.get("title") or "").lower()
            text_lower = (item.get("text") or "").lower()
            is_voip_call = any(
                k in f"{title_lower} {text_lower}" for k in ("anruf", "calling", "call", "eingehend", "incoming")
            ) and any(p in pkg_lower for p in ("whatsapp", "telegram", "signal", "teams", "skype"))

            tv_payload = dict(push_payload)
            if is_voip_call:
                tv_payload["category"] = "incoming_call"
                tv_payload["title"] = f"📞 {item['app_name']} Anruf: {item['title']}"

            if batcher is not None and not is_voip_call:
                asyncio.create_task(batcher.enqueue(push_payload, "windows"))
                for cid in list(ws_connections.keys()):
                    if any(k in cid.lower() for k in ("tv", "beyondtv", "smart-tv", "wohnzimmer", "schlafzimmer")):
                        asyncio.create_task(batcher.enqueue(tv_payload, "tv"))
                        break
            else:
                for cid, conn in list(ws_connections.items()):
                    if not getattr(conn, "closed", True):
                        if cid.startswith("windows-"):
                            asyncio.create_task(conn.send_json({"type": "push_notification", "data": push_payload}))
                        elif (
                            any(k in cid.lower() for k in ("tv", "beyondtv", "smart-tv", "wohnzimmer", "schlafzimmer"))
                            or cid != device_id
                        ):
                            asyncio.create_task(conn.send_json({"type": "push_notification", "data": tv_payload}))
        else:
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
            else:
                for cid, conn in list(ws_connections.items()):
                    if (
                        cid.startswith("pixel") or cid.startswith("android") or "android" in cid.lower()
                    ) and not getattr(conn, "closed", True):
                        asyncio.create_task(conn.send_json({"type": "push_notification", "data": push_payload}))
        # Smartphone & desktop notifications are internal telemetry/context only; never forward routinely to Telegram
        if (
            data.get("notify_telegram") is True
            and os.getenv("FORWARD_DEVICE_NOTIFICATIONS_TO_TELEGRAM", "false").lower() == "true"
        ):
            icon = "🖥️" if "windows" in device_id.lower() else "📱"
            send_telegram_fn(
                f"{icon} <b>{html.escape(item['app'])}</b>\n<b>{html.escape(item['title'])}</b>\n{html.escape(item['text'][:300])}",
                thread_id=TOPIC_OFFICE,
            )
        return {"ok": True, "filtered": False, "notification_id": item["id"]}

    if event_type == "notification_removed":
        nid = str(data.get("key") or data.get("id") or "")
        notifications[:] = [n for n in notifications if n.get("id") != nid]
        for cid, conn in list(ws_connections.items()):
            if cid != device_id and not getattr(conn, "closed", True):
                asyncio.create_task(conn.send_json({"type": "notification_removed", "data": {"id": nid, "key": nid}}))
        return {"ok": True}

    if event_type == "sms_received":
        sender_addr = str(data.get("sender") or data.get("address") or "Unknown")
        body_txt = str(data.get("body") or data.get("text") or "")
        ts_val = data.get("timestamp") or int(time.time())
        ts_str = time.strftime("%H:%M", time.localtime(ts_val)) if isinstance(ts_val, (int, float)) else str(ts_val)
        msg_obj = {
            "id": str(data.get("id") or uuid.uuid4().hex[:10]),
            "thread_id": sender_addr,
            "sender": "incoming",
            "address": sender_addr,
            "text": body_txt,
            "timestamp": ts_str,
        }
        existing = next(
            (t for t in sms_messages if t.get("address") == sender_addr or t.get("thread_id") == sender_addr), None
        )
        if existing and isinstance(existing.get("messages"), list):
            existing["last_message"], existing["timestamp"] = body_txt, ts_str
            existing["messages"].append(msg_obj)
        else:
            sms_messages.insert(
                0,
                {
                    "thread_id": sender_addr,
                    "contact_name": str(data.get("contact_name") or sender_addr),
                    "address": sender_addr,
                    "last_message": body_txt,
                    "timestamp": ts_str,
                    "messages": [msg_obj],
                },
            )
        send_telegram_fn(
            f"💬 <b>SMS Received ({html.escape(sender_addr)})</b>\n\n{html.escape(body_txt[:500])}",
            thread_id=TOPIC_OFFICE,
        )
        try:
            if any(k in body_txt.lower() for k in ("dhl", "paket", "sendung", "tracking", "lieferung", "zustellung")):
                _spawn_dhl_extract(body_txt, f"sms:{sender_addr}")
        except Exception as exc:
            log.debug("SMS DHL extraction note: %s", exc)
        return {"ok": True, "sms_id": msg_obj["id"]}

    if event_type == "call_state":
        raw_state = str(data.get("state", "idle")).lower()
        call_type = (
            "missed" if raw_state in ("missed", "rejected") else ("outgoing" if raw_state == "outgoing" else "incoming")
        )
        num_str = str(data.get("number", ""))
        ts_val = data.get("timestamp") or int(time.time())
        ts_str = time.strftime("%H:%M", time.localtime(ts_val)) if isinstance(ts_val, (int, float)) else str(ts_val)
        call_entry = {
            "id": uuid.uuid4().hex[:10],
            "device_id": device_id,
            "state": raw_state,
            "type": call_type,
            "number": num_str,
            "name": str(data.get("contact") or data.get("name") or num_str or "Unknown"),
            "duration_sec": int(data.get("duration_sec") or 0),
            "timestamp": ts_str,
        }
        call_logs.insert(0, call_entry)
        del call_logs[30:]
        if raw_state in ("ringing", "missed"):
            label = call_entry["name"] or call_entry["number"] or "Unknown"
            send_telegram_fn(
                f"📞 <b>Phone Call ({html.escape(raw_state)})</b>: <code>{html.escape(label)}</code>",
                thread_id=TOPIC_OFFICE,
            )
            # Forward incoming call alert to all connected Android TV and Windows screens
            call_tv_payload = {
                "id": f"call_{call_entry['id']}",
                "title": f"📞 Eingehender Anruf: {label}",
                "body": f"Handy-Anruf von {label} ({raw_state.upper()})",
                "category": "incoming_call",
                "duration_ms": 12000,
                "timestamp": int(time.time()),
            }
            for cid, conn in list(ws_connections.items()):
                if not getattr(conn, "closed", True) and cid != device_id:
                    asyncio.create_task(conn.send_json({"type": "push_notification", "data": call_tv_payload}))
        return {"ok": True}

    if event_type == "system_alert":
        msg = str(data.get("message") or data.get("text") or "System Alert")
        send_telegram_fn(
            f"⚠️ <b>System Alert ({html.escape(device_id)})</b>\n\n{html.escape(msg)}", thread_id=TOPIC_OFFICE
        )
        return {"ok": True}

    if event_type == "battery_alert":
        lvl = str(data.get("level", "low"))
        if lvl == "low":
            send_telegram_fn(
                f"🪫 <b>Smartphone Akku schwach!</b> ({html.escape(device_id)} unter 15%)", thread_id=TOPIC_OFFICE
            )
        return {"ok": True}

    if event_type == "power_state":
        dev["charging"] = bool(data.get("charging", False))
        return {"ok": True}

    if event_type == "clipboard_changed":
        raw_t = data.get("text") if data.get("text") is not None else data.get("value", "")
        txt_val = "" if isinstance(raw_t, (dict, list)) else str(raw_t or "").strip()
        if not txt_val or txt_val == "{}" or txt_val == dev.get("clipboard"):
            return {"ok": True, "deduped": True}
        dev["clipboard"] = txt_val
        for cid, conn in list(ws_connections.items()):
            if cid != device_id and not getattr(conn, "closed", True):
                asyncio.create_task(
                    conn.send_json(
                        {
                            "type": "clipboard_changed",
                            "device_id": device_id,
                            "data": {"text": txt_val, "value": txt_val},
                        }
                    )
                )
        return {"ok": True}

    if event_type in ("media_sync", "media_track_changed"):
        if isinstance(data.get("items"), list):
            dev["media_items"] = data["items"][:50]
        if data.get("screenshot_b64"):
            dev["last_screenshot_b64"] = data["screenshot_b64"]
        tr = data.get("media_track") or data.get("track")
        if isinstance(tr, dict):
            dev["media_track"] = tr
        for cid, conn in list(ws_connections.items()):
            if cid != device_id and not getattr(conn, "closed", True):
                asyncio.create_task(
                    conn.send_json({"type": "media_track_updated", "device_id": device_id, "data": tr or data})
                )
        return {"ok": True}

    if event_type == "ui_tree":
        dev["last_ui_tree"] = data.get("nodes") or data.get("tree")
        return {"ok": True}

    return {"ok": True, "event": event_type}
