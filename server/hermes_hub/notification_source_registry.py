# SPDX-License-Identifier: GPL-3.0-only
"""Notification source plugin registry with read_only/full_access enforcement & delta sync."""

from __future__ import annotations

import hashlib
import json
import logging
import time
from dataclasses import dataclass
from typing import Any, Literal, Protocol, runtime_checkable

from aiohttp import web

from server.bootstrap_config import load_server_config_state

from .auth import request_user
from .ha_notification_client import (
    ha_call_service,
    ha_get_states,
    resolve_ha_user_context,
)
from .mobile_link import _check_mobile_auth

log = logging.getLogger("hub.notification_source_registry")
notification_source_routes = web.RouteTableDef()

NotificationAccessMode = Literal["read_only", "full_access"]

_CAPABILITY_ATTR = {
    "poll": "can_poll",
    "dismiss_remote": "can_dismiss_remote",
    "execute_action": "can_execute_action",
    "reply_remote": "can_reply_remote",
    "mark_read_remote": "can_mark_read_remote",
}


@dataclass
class NotificationSourceCapabilities:
    """Declares what operations a notification source plugin supports and permits."""

    access_mode: NotificationAccessMode = "full_access"
    can_poll: bool = True
    can_dismiss_remote: bool = True
    can_execute_action: bool = True
    can_reply_remote: bool = True
    can_mark_read_remote: bool = True
    default_on: bool = False
    label: str = ""
    domain: str = ""
    description: str = ""

    def allows(self, capability: str) -> bool:
        if capability == "poll":
            return self.can_poll
        if self.access_mode == "read_only":
            return False
        attr = _CAPABILITY_ATTR.get(capability)
        return bool(getattr(self, attr, False)) if attr else False

    def to_dict(self) -> dict[str, Any]:
        ro = self.access_mode == "read_only"
        return {
            "access_mode": self.access_mode,
            "can_poll": self.can_poll,
            "can_dismiss_remote": False if ro else self.can_dismiss_remote,
            "can_execute_action": False if ro else self.can_execute_action,
            "can_reply_remote": False if ro else self.can_reply_remote,
            "can_mark_read_remote": False if ro else self.can_mark_read_remote,
            "default_on": self.default_on,
            "label": self.label,
            "domain": self.domain,
            "description": self.description,
        }


@runtime_checkable
class NotificationSourcePlugin(Protocol):
    """Unified contract for core and opt-in HA notification source plugins."""

    plugin_id: str
    capabilities: NotificationSourceCapabilities

    async def poll(self, user_ctx: dict[str, Any]) -> list[dict[str, Any]]: ...
    async def dismiss_remote(self, item: dict[str, Any]) -> dict[str, Any]: ...
    async def execute_action(
        self,
        item: dict[str, Any],
        action_id: str,
        payload: dict[str, Any] | None = None,
    ) -> dict[str, Any]: ...
    async def reply_remote(self, item: dict[str, Any], text: str) -> dict[str, Any]: ...
    async def mark_read_remote(self, item: dict[str, Any]) -> dict[str, Any]: ...


def deny_if_read_only(
    plugin_id: str,
    capabilities: NotificationSourceCapabilities,
    capability: str,
) -> dict[str, Any] | None:
    """Return a structured error dict when a remote mutation is forbidden."""
    if not capabilities.allows(capability):
        return {
            "ok": False,
            "error": "read_only_source",
            "source_plugin_id": plugin_id,
            "capability": capability,
            "access_mode": capabilities.access_mode,
        }
    return None


class _CorePassthroughSource:
    """Base adapter for push/event-driven core notification sources."""

    def __init__(
        self,
        plugin_id: str,
        label: str,
        domain: str,
        description: str,
        *,
        access_mode: NotificationAccessMode = "full_access",
        can_reply_remote: bool = True,
    ) -> None:
        self.plugin_id = plugin_id
        self.capabilities = NotificationSourceCapabilities(
            access_mode=access_mode,
            can_poll=True,
            can_dismiss_remote=access_mode == "full_access",
            can_execute_action=access_mode == "full_access",
            can_reply_remote=(access_mode == "full_access" and can_reply_remote),
            can_mark_read_remote=access_mode == "full_access",
            default_on=True,
            label=label,
            domain=domain,
            description=description,
        )

    async def poll(self, user_ctx: dict[str, Any]) -> list[dict[str, Any]]:
        return []

    async def dismiss_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "dismiss_remote")
        return denied or {"ok": True, "source_plugin_id": self.plugin_id, "delegated": "mesh_os_broadcast"}

    async def execute_action(
        self,
        item: dict[str, Any],
        action_id: str,
        payload: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "execute_action")
        return denied or {"ok": True, "source_plugin_id": self.plugin_id, "action_id": action_id}

    async def reply_remote(self, item: dict[str, Any], text: str) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "reply_remote")
        return denied or {"ok": True, "source_plugin_id": self.plugin_id, "text_len": len(text or "")}

    async def mark_read_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "mark_read_remote")
        return denied or {"ok": True, "source_plugin_id": self.plugin_id, "marked_read": True}


class HomeAssistantCoreNotificationsSource(_CorePassthroughSource):
    """Core Home Assistant persistent_notification & user-targeted alert adapter."""

    def __init__(self) -> None:
        super().__init__(
            "source-ha-notifications",
            "Home Assistant Notifications",
            "home_assistant",
            "Auto-SSO bound HA persistent_notification.* and user-targeted alerts",
            access_mode="full_access",
            can_reply_remote=False,
        )

    async def poll(self, user_ctx: dict[str, Any]) -> list[dict[str, Any]]:
        states = await ha_get_states()
        slug = str(user_ctx.get("slug") or "").strip().lower()
        person_eid = str(user_ctx.get("person_entity") or "").strip().lower()
        items: list[dict[str, Any]] = []
        for state in states:
            eid = str(state.get("entity_id") or "")
            attrs = state.get("attributes") or {}
            st_val = str(state.get("state") or "")
            is_persistent = eid.startswith("persistent_notification.")
            target_user = str(attrs.get("target_user") or attrs.get("person") or "").strip().lower()
            is_user_alert = bool(
                attrs.get("is_notification")
                and target_user
                and target_user in {slug, person_eid}
                and st_val.lower() not in ("off", "ok", "idle", "unavailable", "unknown", "")
            )
            if not is_persistent and not is_user_alert:
                continue
            notif_id = str(attrs.get("notification_id") or eid.split(".", 1)[-1])
            title = str(attrs.get("title") or attrs.get("friendly_name") or eid)
            message = str(attrs.get("message") or st_val)
            items.append(
                {
                    "source": "home_assistant",
                    "source_plugin_id": self.plugin_id,
                    "dedup_key": f"ha:{notif_id}",
                    "os_key": notif_id,
                    "package_name": "homeassistant.notifications",
                    "app_name": "Home Assistant",
                    "title": title,
                    "body": message,
                    "category": "home_assistant",
                    "priority": int(attrs.get("priority") or (4 if is_user_alert else 3)),
                    "can_reply": False,
                    "access_mode": self.capabilities.access_mode,
                    "metadata": {"entity_id": eid, "notification_id": notif_id, "user_slug": slug},
                    "actions": [{"id": "dismiss", "label": "Dismiss"}],
                }
            )
        return items

    async def dismiss_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "dismiss_remote")
        if denied is not None:
            return denied
        meta = item.get("metadata") or {}
        notif_id = str(meta.get("notification_id") or item.get("os_key") or "").strip()
        if not notif_id:
            return {"ok": False, "error": "missing_notification_id"}
        res = await ha_call_service("persistent_notification", "dismiss", {"notification_id": notif_id})
        return {**res, "source_plugin_id": self.plugin_id, "notification_id": notif_id}

    async def execute_action(
        self,
        item: dict[str, Any],
        action_id: str,
        payload: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "execute_action")
        if denied is not None:
            return denied
        if action_id.strip().lower() == "dismiss":
            return await self.dismiss_remote(item)
        return {"ok": False, "error": f"unsupported_action:{action_id}", "source_plugin_id": self.plugin_id}


_REGISTRY: dict[str, NotificationSourcePlugin] = {}
_LAST_SOURCE_HASHES: dict[str, str] = {}
_LAST_SOURCE_SYNC_TS: dict[str, float] = {}
_BOOTSTRAPPED = False


def _build_core_sources() -> list[NotificationSourcePlugin]:
    return [
        _CorePassthroughSource("source-android-os", "Android OS", "android_os", "Android companion notifications"),
        _CorePassthroughSource("source-windows-os", "Windows OS", "windows_os", "Windows desktop notifications"),
        _CorePassthroughSource("source-redroid", "Redroid Testbed", "redroid", "Isolated virtual Android notifications"),
        HomeAssistantCoreNotificationsSource(),
        _CorePassthroughSource(
            "source-wellbeing", "Wellbeing Reminders", "wellbeing", "Cross-device screen/shorts nudges", can_reply_remote=False
        ),
        _CorePassthroughSource(
            "source-system-live", "System Live Events", "system_live", "Hub live system & automation alerts", can_reply_remote=False
        ),
    ]


def ensure_default_sources_registered() -> None:
    """Register the 6 core default_on adapters and 4 opt-in HA domain adapters once."""
    global _BOOTSTRAPPED
    if _BOOTSTRAPPED:
        return
    for plugin in _build_core_sources():
        _REGISTRY.setdefault(plugin.plugin_id, plugin)
    from .ha_domain_sources import build_ha_domain_sources

    for plugin in build_ha_domain_sources():
        _REGISTRY.setdefault(plugin.plugin_id, plugin)
    _BOOTSTRAPPED = True


def reset_source_registry(*, register_defaults: bool = True) -> None:
    """Reset registry and delta state-hash cache (intended for unit tests)."""
    global _BOOTSTRAPPED
    _REGISTRY.clear()
    _LAST_SOURCE_HASHES.clear()
    _LAST_SOURCE_SYNC_TS.clear()
    _BOOTSTRAPPED = False
    if register_defaults:
        ensure_default_sources_registered()


def register_source_plugin(plugin: NotificationSourcePlugin) -> None:
    _REGISTRY[plugin.plugin_id] = plugin


def unregister_source_plugin(plugin_id: str) -> None:
    _REGISTRY.pop(plugin_id, None)
    _LAST_SOURCE_HASHES.pop(plugin_id, None)


def get_source_plugin(plugin_id: str) -> NotificationSourcePlugin | None:
    ensure_default_sources_registered()
    return _REGISTRY.get(plugin_id)


def is_source_enabled(plugin_id: str, *, plugin_defaults: dict[str, bool] | None = None) -> bool:
    """Evaluate whether a source plugin is enabled via default_on or plugin_defaults."""
    ensure_default_sources_registered()
    plugin = _REGISTRY.get(plugin_id)
    if plugin is None:
        return False
    defaults = plugin_defaults if plugin_defaults is not None else (load_server_config_state().get("plugin_defaults") or {})
    if plugin_id in defaults:
        return bool(defaults[plugin_id])
    return bool(plugin.capabilities.default_on)


def list_source_plugins(*, plugin_defaults: dict[str, bool] | None = None) -> list[dict[str, Any]]:
    ensure_default_sources_registered()
    defaults = plugin_defaults if plugin_defaults is not None else (load_server_config_state().get("plugin_defaults") or {})
    return [
        {
            "plugin_id": pid,
            "enabled": is_source_enabled(pid, plugin_defaults=defaults),
            "last_sync_hash": _LAST_SOURCE_HASHES.get(pid, ""),
            "last_sync_at": _LAST_SOURCE_SYNC_TS.get(pid, 0.0),
            **plugin.capabilities.to_dict(),
        }
        for pid, plugin in _REGISTRY.items()
    ]


async def _dispatch_guarded(plugin_id: str, capability: str, call: Any) -> dict[str, Any]:
    plugin = get_source_plugin(plugin_id)
    if plugin is None:
        return {"ok": False, "error": "unknown_source", "source_plugin_id": plugin_id}
    denied = deny_if_read_only(plugin.plugin_id, plugin.capabilities, capability)
    if denied is not None:
        return denied
    return await call(plugin)


async def dispatch_source_dismiss(plugin_id: str, item: dict[str, Any]) -> dict[str, Any]:
    return await _dispatch_guarded(plugin_id, "dismiss_remote", lambda p: p.dismiss_remote(item))


async def dispatch_source_action(
    plugin_id: str,
    item: dict[str, Any],
    action_id: str,
    payload: dict[str, Any] | None = None,
) -> dict[str, Any]:
    return await _dispatch_guarded(plugin_id, "execute_action", lambda p: p.execute_action(item, action_id, payload))


async def dispatch_source_reply(plugin_id: str, item: dict[str, Any], text: str) -> dict[str, Any]:
    return await _dispatch_guarded(plugin_id, "reply_remote", lambda p: p.reply_remote(item, text))


async def dispatch_source_mark_read(plugin_id: str, item: dict[str, Any]) -> dict[str, Any]:
    return await _dispatch_guarded(plugin_id, "mark_read_remote", lambda p: p.mark_read_remote(item))


def _state_hash(items: list[dict[str, Any]]) -> str:
    canonical = json.dumps(items, sort_keys=True, ensure_ascii=False, default=str)
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


async def sync_notification_sources(
    user_ctx: dict[str, Any] | None = None,
    *,
    source_ids: list[str] | None = None,
    force: bool = False,
    allow_llm: bool = True,
    plugin_defaults: dict[str, bool] | None = None,
) -> dict[str, Any]:
    """Run delta sync across enabled sources, skipping unchanged state hashes (0 LLM tokens)."""
    from .notification_mesh import ingest_mesh_notification

    ensure_default_sources_registered()
    ctx = user_ctx if user_ctx is not None else await resolve_ha_user_context()
    targets = list(source_ids) if source_ids else [
        pid for pid in _REGISTRY if is_source_enabled(pid, plugin_defaults=plugin_defaults)
    ]
    results: dict[str, Any] = {}
    ingested_total = 0
    for pid in targets:
        plugin = _REGISTRY.get(pid)
        if plugin is None or not plugin.capabilities.allows("poll"):
            results[pid] = {"ok": False, "skipped": True, "reason": "unavailable"}
            continue
        items = await plugin.poll(ctx)
        digest = _state_hash(items)
        now = time.time()
        if not force and _LAST_SOURCE_HASHES.get(pid) == digest:
            _LAST_SOURCE_SYNC_TS[pid] = now
            results[pid] = {"ok": True, "skipped": True, "reason": "unchanged_state_hash", "count": len(items), "llm_tokens": 0}
            continue
        _LAST_SOURCE_HASHES[pid] = digest
        _LAST_SOURCE_SYNC_TS[pid] = now
        created = 0
        deduped = 0
        for item in items:
            item_allow_llm = allow_llm and not bool(item.get("skip_llm", False))
            res = await ingest_mesh_notification(
                {**item, "source_plugin_id": pid, "access_mode": plugin.capabilities.access_mode},
                allow_llm=item_allow_llm,
                now=now,
            )
            if res.get("duplicate"):
                deduped += 1
            else:
                created += 1
                ingested_total += 1
        results[pid] = {"ok": True, "skipped": False, "count": len(items), "ingested": created, "deduped": deduped, "state_hash": digest}
    return {"ok": True, "user_slug": ctx.get("slug", ""), "ingested": ingested_total, "sources": results}


def _authorized_user(request: web.Request) -> str | None:
    uid = request_user(request)
    if uid:
        return uid
    return str(request.headers.get("X-Device-Id") or "mobile") if _check_mobile_auth(request) else None


@notification_source_routes.get("/api/v1/notifications/sources")
async def api_list_notification_sources(request: web.Request) -> web.Response:
    if not _authorized_user(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    sources = list_source_plugins()
    return web.json_response({"ok": True, "count": len(sources), "sources": sources})


@notification_source_routes.post("/api/v1/notifications/sources/sync")
async def api_sync_notification_sources(request: web.Request) -> web.Response:
    uid = _authorized_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json() if request.can_read_body else {}
    except (ValueError, TypeError):
        body = {}
    body_dict = body if isinstance(body, dict) else {}
    source_ids = body_dict.get("source_ids") if isinstance(body_dict.get("source_ids"), list) else None
    ctx = await resolve_ha_user_context(user_id=uid, request=request)
    res = await sync_notification_sources(
        ctx,
        source_ids=[str(s) for s in source_ids] if source_ids else None,
        force=bool(body_dict.get("force", False)),
        allow_llm=bool(body_dict.get("allow_llm", True)),
    )
    return web.json_response(res)
