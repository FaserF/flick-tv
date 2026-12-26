"""Isolated Redroid / virtual Android notification bridge (NotificationEnvelope v2).

Detects virtual devices via `is_virtual_device_id()`, enforces per-app mute/allow rules,
translates events into canonical `NotificationEnvelope` v2 (`source="redroid"`), keeps them
strictly isolated from physical phone streams, and provides action/reply/dismiss roundtrips.
"""

from __future__ import annotations

import logging
import time
import uuid
from typing import Any

from .mobile_link_helpers import is_virtual_device_id

log = logging.getLogger("hub.redroid_notifications")

_DEFAULT_MUTED_PACKAGES = frozenset(
    {
        "android",
        "com.android.systemui",
        "com.android.vending",
        "com.google.android.gms",
    }
)

# package_name -> "allow" | "mute"
_REDROID_APP_RULES: dict[str, str] = {}
# Bounded isolated ring buffer for Redroid notifications
_REDROID_NOTIFICATIONS: list[dict[str, Any]] = []
MAX_REDROID_RING = 100


def reset_redroid_state() -> None:
    """Reset in-memory Redroid notification buffer and rules (for unit tests)."""
    _REDROID_APP_RULES.clear()
    _REDROID_NOTIFICATIONS.clear()


def is_redroid_device(device_id: str) -> bool:
    """Return True if device_id belongs to a virtual/Redroid testbed device."""
    return is_virtual_device_id(str(device_id or ""))


def set_redroid_app_rule(package_name: str, mode: str) -> dict[str, str]:
    """Set a per-app rule (`allow` or `mute`) for Redroid notifications."""
    pkg = (package_name or "").strip().lower()
    norm_mode = (mode or "allow").strip().lower()
    if norm_mode not in ("allow", "mute"):
        norm_mode = "allow"
    if pkg:
        _REDROID_APP_RULES[pkg] = norm_mode
    return {"package_name": pkg, "mode": norm_mode}


def get_redroid_app_rules() -> dict[str, str]:
    return dict(_REDROID_APP_RULES)


def is_redroid_app_allowed(package_name: str) -> bool:
    """Check whether notifications from a Redroid package are allowed."""
    pkg = (package_name or "").strip().lower()
    if pkg in _REDROID_APP_RULES:
        return _REDROID_APP_RULES[pkg] == "allow"
    return pkg not in _DEFAULT_MUTED_PACKAGES


def to_notification_envelope_v2(device_id: str, raw: dict[str, Any]) -> dict[str, Any]:
    """Translate a raw Redroid notification payload into canonical NotificationEnvelope v2."""
    now = time.time()
    os_key = str(raw.get("key") or raw.get("os_key") or raw.get("id") or uuid.uuid4().hex[:10])
    pkg = str(raw.get("package") or raw.get("package_name") or "").strip().lower()
    app = str(raw.get("app") or raw.get("app_name") or pkg or "Redroid App")
    ts_raw = raw.get("timestamp")
    ts = float(ts_raw) if isinstance(ts_raw, (int, float)) else now
    return {
        "schema_version": "2.0",
        "id": f"rd_{uuid.uuid4().hex[:10]}",
        "source": "redroid",
        "isolated": True,
        "device_id": str(device_id),
        "os_key": os_key,
        "origin_os_keys": {str(device_id): os_key},
        "package_name": pkg,
        "app_name": app,
        "title": str(raw.get("title") or "").strip(),
        "body": str(raw.get("text") or raw.get("body") or "").strip(),
        "category": str(raw.get("category") or "redroid").strip().lower(),
        "priority": max(1, min(5, int(raw.get("priority") or 2))),
        "can_reply": bool(raw.get("can_reply", False)),
        "actions": list(raw.get("actions") or []),
        "timestamp": ts,
    }


def list_redroid_notifications(limit: int = 50, package_name: str = "") -> list[dict[str, Any]]:
    """Return isolated Redroid NotificationEnvelope v2 records."""
    pkg = (package_name or "").strip().lower()
    items = [n for n in _REDROID_NOTIFICATIONS if not pkg or n.get("package_name") == pkg]
    return list(reversed(items[-max(1, min(limit, MAX_REDROID_RING)) :]))


def handle_redroid_notification(device_id: str, raw: dict[str, Any]) -> dict[str, Any]:
    """Ingest a Redroid notification into the isolated Redroid ring without touching phone streams."""
    pkg = str(raw.get("package") or raw.get("package_name") or "").strip().lower()
    if not is_redroid_app_allowed(pkg):
        return {"ok": True, "source": "redroid", "isolated": True, "filtered": True, "reason": "redroid_app_muted"}

    envelope = to_notification_envelope_v2(device_id, raw)
    # Deduplicate by (device_id, os_key)
    _REDROID_NOTIFICATIONS[:] = [
        n for n in _REDROID_NOTIFICATIONS if not (n["device_id"] == envelope["device_id"] and n["os_key"] == envelope["os_key"])
    ]
    _REDROID_NOTIFICATIONS.append(envelope)
    if len(_REDROID_NOTIFICATIONS) > MAX_REDROID_RING:
        del _REDROID_NOTIFICATIONS[: len(_REDROID_NOTIFICATIONS) - MAX_REDROID_RING]
    return {
        "ok": True,
        "source": "redroid",
        "isolated": True,
        "filtered": False,
        "notification_id": envelope["id"],
        "envelope": envelope,
    }


def remove_redroid_notification(device_id: str, os_key: str) -> bool:
    before = len(_REDROID_NOTIFICATIONS)
    _REDROID_NOTIFICATIONS[:] = [
        n for n in _REDROID_NOTIFICATIONS if not (n["device_id"] == device_id and n["os_key"] == os_key)
    ]
    return len(_REDROID_NOTIFICATIONS) < before


async def _dispatch_redroid(device_id: str, action: str, params: dict[str, Any]) -> dict[str, Any]:
    from .mobile_link import dispatch_mobile_command

    if not is_redroid_device(device_id):
        return {"ok": False, "error": f"device '{device_id}' is not a virtual Redroid device"}
    return await dispatch_mobile_command(action, params, device_id=device_id)


async def redroid_dismiss_notification(device_id: str, os_key: str) -> dict[str, Any]:
    """Dismiss a notification on Redroid and drop it from the isolated buffer."""
    removed = remove_redroid_notification(device_id, os_key)
    res = await _dispatch_redroid(device_id, "notification_dismiss", {"key": os_key})
    return {"ok": bool(res.get("ok")), "removed_local": removed, "dispatch": res}


async def redroid_reply_notification(device_id: str, os_key: str, text: str) -> dict[str, Any]:
    """Send a reply roundtrip to a Redroid notification."""
    clean = (text or "").strip()
    if not clean:
        return {"ok": False, "error": "reply text required"}
    res = await _dispatch_redroid(device_id, "notification_reply", {"key": os_key, "text": clean})
    return {"ok": bool(res.get("ok")), "dispatch": res}


async def redroid_invoke_action(device_id: str, os_key: str, action_id: str) -> dict[str, Any]:
    """Invoke a notification action button on Redroid."""
    act = (action_id or "").strip()
    if not act:
        return {"ok": False, "error": "action_id required"}
    res = await _dispatch_redroid(device_id, "notification_action", {"key": os_key, "action_id": act})
    return {"ok": bool(res.get("ok")), "dispatch": res}
