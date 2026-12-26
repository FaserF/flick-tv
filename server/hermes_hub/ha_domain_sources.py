# SPDX-License-Identifier: GPL-3.0-only
"""Opt-in Home Assistant domain notification source plugins.

Includes:
- `ha-mydealz-deals` (`pepper`, `full_access`)
- `ha-foodsharing-alerts` (`foodsharing`, `full_access`)
- `ha-mail-hub-notify` (`mail_hub`, `full_access`, zero upstream changes)
- `ha-kadermanager-events` (`kadermanager`, auto-probed `full_access` / `read_only`)
"""

from __future__ import annotations

import logging
import re
import time
from datetime import UTC, datetime
from typing import Any

from . import notification_vector_learner as learner
from .ha_mail_hub_translator import HaMailHubNotifySource
from .ha_notification_client import ha_call_service, ha_get_services, ha_get_states
from .notification_source_registry import (
    NotificationSourceCapabilities,
    NotificationSourcePlugin,
    deny_if_read_only,
)

log = logging.getLogger("hub.ha_domain_sources")

_PEPPER_SENSOR_SUFFIXES = ("_freshest_deal", "_keyword_alerts", "_freebies", "_vouchers")
_PEPPER_BINARY_SUFFIXES = ("_high_temp_alert", "_price_error_available", "_super_hot_deal_available")
_FOODSHARING_ACCOUNT_SUFFIXES = ("_unread_messages", "_notifications", "_upcoming_pickups")
_KADER_WRITE_SERVICES = frozenset({"rsvp", "respond", "set_attendance", "update_attendance", "comment", "accept", "decline"})


def _parse_event_timestamp(raw: Any) -> float | None:
    if isinstance(raw, (int, float)):
        return float(raw)
    if isinstance(raw, str) and raw.strip():
        try:
            dt = datetime.fromisoformat(raw.strip())
            return (dt if dt.tzinfo else dt.replace(tzinfo=UTC)).timestamp()
        except ValueError:
            return None
    return None


class HaMyDealzDealsSource:
    """Opt-in mydealz/pepper deals & keyword alerts adapter."""

    plugin_id = "ha-mydealz-deals"

    def __init__(self) -> None:
        self.capabilities = NotificationSourceCapabilities(
            access_mode="full_access",
            can_poll=True,
            can_dismiss_remote=True,
            can_execute_action=True,
            can_reply_remote=False,
            can_mark_read_remote=False,
            default_on=False,
            label="mydealz Deals",
            domain="pepper",
            description="Translates pepper deal, freebie, voucher & price-error sensors",
        )

    async def poll(self, user_ctx: dict[str, Any]) -> list[dict[str, Any]]:
        states = await ha_get_states()
        seen_ids: set[str] = set()
        items: list[dict[str, Any]] = []
        for state in states:
            eid = str(state.get("entity_id") or "")
            attrs = state.get("attributes") or {}
            st_val = str(state.get("state") or "")
            is_sensor = eid.startswith("sensor.") and eid.endswith(_PEPPER_SENSOR_SUFFIXES)
            is_bin = eid.startswith("binary_sensor.") and eid.endswith(_PEPPER_BINARY_SUFFIXES) and st_val.lower() == "on"
            if not is_sensor and not is_bin:
                continue
            if is_sensor and st_val.lower() in ("unavailable", "unknown", "0", "none", ""):
                continue

            raw_deals = attrs.get("deals") if isinstance(attrs.get("deals"), list) else [attrs]
            for deal in raw_deals:
                if not isinstance(deal, dict):
                    continue
                deal_id = str(deal.get("id") or deal.get("deal_id") or attrs.get("id") or eid).strip()
                if deal_id in seen_ids:
                    continue
                seen_ids.add(deal_id)
                title = str(deal.get("title") or attrs.get("friendly_name") or eid)
                price = deal.get("price") or attrs.get("price")
                temp = deal.get("temperature") or attrs.get("temperature")
                keyword = str(deal.get("keyword") or attrs.get("keyword") or "")
                body_parts = [p for p in (f"Price: {price}" if price is not None else "", f"{temp}°" if temp is not None else "", str(deal.get("merchant") or "")) if p]
                items.append(
                    {
                        "source": "pepper",
                        "source_plugin_id": self.plugin_id,
                        "dedup_key": f"pepper:{deal_id}",
                        "os_key": f"deal:{deal_id}",
                        "package_name": "ha.pepper",
                        "app_name": "mydealz",
                        "title": title,
                        "body": " · ".join(body_parts) or st_val,
                        "category": "deals",
                        "priority": 4 if is_bin else 2,
                        "skip_llm": True,
                        "llm_tokens": 0,
                        "can_reply": False,
                        "access_mode": self.capabilities.access_mode,
                        "metadata": {"entity_id": eid, "deal_id": deal_id, "keyword": keyword, "url": str(deal.get("url") or "")},
                        "actions": [
                            {"id": "refresh", "label": "Refresh", "service": "pepper.refresh"},
                            {"id": "set_search_query", "label": "Search", "service": "pepper.set_search_query"},
                            {"id": "mute_keyword", "label": "Mute Keyword"},
                        ],
                    }
                )
        return items

    async def dismiss_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "dismiss_remote")
        return denied or {"ok": True, "source_plugin_id": self.plugin_id, "local_only": True}

    async def reply_remote(self, item: dict[str, Any], text: str) -> dict[str, Any]:
        return deny_if_read_only(self.plugin_id, self.capabilities, "reply_remote") or {"ok": False}

    async def mark_read_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        return deny_if_read_only(self.plugin_id, self.capabilities, "mark_read_remote") or {"ok": False}

    async def execute_action(
        self,
        item: dict[str, Any],
        action_id: str,
        payload: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "execute_action")
        if denied is not None:
            return denied
        act = action_id.strip().lower()
        body = payload or {}
        if act == "refresh":
            return await ha_call_service("pepper", "refresh", body)
        if act == "set_search_query":
            query = str(body.get("query") or "").strip()
            return await ha_call_service("pepper", "set_search_query", {"query": query})
        if act == "mute_keyword":
            keyword = str(body.get("keyword") or (item.get("metadata") or {}).get("keyword") or item.get("title") or "").strip()
            rule = await learner.save_reflex_playbook("ha.pepper", keyword, action="soft_dismiss", metadata={"source_plugin_id": self.plugin_id})
            return {"ok": True, "reflex": rule, "keyword": keyword}
        return {"ok": False, "error": f"unsupported_action:{action_id}"}


class HaFoodsharingAlertsSource:
    """Opt-in Foodsharing messages, notifications, pickups & baskets adapter."""

    plugin_id = "ha-foodsharing-alerts"

    def __init__(self) -> None:
        self.capabilities = NotificationSourceCapabilities(
            access_mode="full_access",
            can_poll=True,
            can_dismiss_remote=True,
            can_execute_action=True,
            can_reply_remote=False,
            can_mark_read_remote=False,
            default_on=False,
            label="Foodsharing Alerts",
            domain="foodsharing",
            description="Translates foodsharing messages, pickups, notifications & baskets",
        )

    async def poll(self, user_ctx: dict[str, Any]) -> list[dict[str, Any]]:
        states = await ha_get_states()
        seen: set[tuple[str, str]] = set()
        items: list[dict[str, Any]] = []
        for state in states:
            eid = str(state.get("entity_id") or "")
            st_val = str(state.get("state") or "")
            attrs = state.get("attributes") or {}
            is_account = eid.startswith("sensor.foodsharing_account_") and eid.endswith(_FOODSHARING_ACCOUNT_SUFFIXES)
            is_basket = eid.startswith("sensor.location_") and eid.endswith("_baskets")
            if not is_account and not is_basket:
                continue
            if st_val.lower() in ("unavailable", "unknown", "0", "none", ""):
                continue

            kind = "basket" if is_basket else re.sub(r"^sensor\.foodsharing_account_[^_]+_", "", eid)
            entries = attrs.get("baskets") if is_basket and isinstance(attrs.get("baskets"), list) else attrs.get("items")
            if not isinstance(entries, list):
                entries = [attrs]
            for entry in entries:
                if not isinstance(entry, dict):
                    continue
                entry_id = str(entry.get("id") or entry.get("basket_id") or eid).strip()
                key = (kind, entry_id)
                if key in seen:
                    continue
                seen.add(key)
                title = str(entry.get("title") or attrs.get("friendly_name") or f"Foodsharing {kind}")
                body = str(entry.get("description") or entry.get("message") or f"{kind}: {st_val}")
                actions = (
                    [
                        {"id": "request_basket", "label": "Request Basket", "service": "foodsharing.request_basket"},
                        {"id": "close_basket", "label": "Close Basket", "service": "foodsharing.close_basket"},
                    ]
                    if is_basket
                    else []
                )
                items.append(
                    {
                        "source": "foodsharing",
                        "source_plugin_id": self.plugin_id,
                        "dedup_key": f"foodsharing:{kind}:{entry_id}",
                        "os_key": f"{kind}:{entry_id}",
                        "package_name": "ha.foodsharing",
                        "app_name": "Foodsharing",
                        "title": title,
                        "body": body,
                        "category": "foodsharing",
                        "priority": 4 if "pickup" in kind else 3,
                        "skip_llm": True,
                        "llm_tokens": 0,
                        "can_reply": False,
                        "access_mode": self.capabilities.access_mode,
                        "metadata": {"entity_id": eid, "type": kind, "id": entry_id, "basket_id": entry_id if is_basket else ""},
                        "actions": actions,
                    }
                )
        return items

    async def dismiss_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "dismiss_remote")
        return denied or {"ok": True, "source_plugin_id": self.plugin_id, "local_only": True}

    async def reply_remote(self, item: dict[str, Any], text: str) -> dict[str, Any]:
        return deny_if_read_only(self.plugin_id, self.capabilities, "reply_remote") or {"ok": False}

    async def mark_read_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        return deny_if_read_only(self.plugin_id, self.capabilities, "mark_read_remote") or {"ok": False}

    async def execute_action(
        self,
        item: dict[str, Any],
        action_id: str,
        payload: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "execute_action")
        if denied is not None:
            return denied
        act = action_id.strip().lower()
        body = payload or {}
        basket_id = str(body.get("basket_id") or (item.get("metadata") or {}).get("basket_id") or "")
        if act == "request_basket":
            return await ha_call_service("foodsharing", "request_basket", {"basket_id": basket_id, "message": str(body.get("message") or "")})
        if act == "close_basket":
            return await ha_call_service("foodsharing", "close_basket", {"basket_id": basket_id})
        return {"ok": False, "error": f"unsupported_action:{action_id}"}


class HaKadermanagerEventsSource:
    """Opt-in Kadermanager adapter auto-probing write services (degrades cleanly to read_only)."""

    plugin_id = "ha-kadermanager-events"

    def __init__(self) -> None:
        self.capabilities = NotificationSourceCapabilities(
            access_mode="read_only",
            can_poll=True,
            can_dismiss_remote=False,
            can_execute_action=False,
            can_reply_remote=False,
            can_mark_read_remote=False,
            default_on=False,
            label="Kadermanager Events",
            domain="kadermanager",
            description="Team event reminders with automatic full_access/read_only service probing",
        )
        self._detected_services: set[str] = set()

    async def probe_access_mode(self) -> NotificationSourceCapabilities:
        """Probe HA `/api/services` for kadermanager write services and adjust access_mode."""
        services_list = await ha_get_services()
        found: set[str] = set()
        for entry in services_list:
            if str(entry.get("domain") or "").lower() == "kadermanager":
                svc_map = entry.get("services") or {}
                if isinstance(svc_map, dict):
                    found.update(str(k).lower() for k in svc_map)
        self._detected_services = found
        has_write = bool(found & _KADER_WRITE_SERVICES) or bool(found)
        mode = "full_access" if has_write else "read_only"
        self.capabilities = NotificationSourceCapabilities(
            access_mode=mode,
            can_poll=True,
            can_dismiss_remote=has_write,
            can_execute_action=has_write,
            can_reply_remote=has_write,
            can_mark_read_remote=False,
            default_on=False,
            label=self.capabilities.label,
            domain=self.capabilities.domain,
            description=self.capabilities.description,
        )
        return self.capabilities

    async def poll(self, user_ctx: dict[str, Any]) -> list[dict[str, Any]]:
        await self.probe_access_mode()
        states = await ha_get_states()
        now = time.time()
        user_tokens = {
            str(user_ctx.get("slug") or "").strip().lower(),
            str(user_ctx.get("username") or "").strip().lower(),
            str(user_ctx.get("first_name") or "").strip().lower(),
        }
        user_tokens.discard("")
        items: list[dict[str, Any]] = []
        for state in states:
            eid = str(state.get("entity_id") or "")
            if not eid.startswith("sensor.kadermanager_"):
                continue
            attrs = state.get("attributes") or {}
            no_resp = [str(p).strip().lower() for p in (attrs.get("no_response_players") or [])]
            needs_rsvp = any(tok in p for tok in user_tokens for p in no_resp) if user_tokens else False
            start_ts = _parse_event_timestamp(attrs.get("start_time") or attrs.get("start") or attrs.get("date"))
            starting_soon = start_ts is not None and 0.0 <= (start_ts - now) <= 86400.0
            comments = attrs.get("new_comments") or attrs.get("team_comments") or []
            has_comments = bool(comments) if isinstance(comments, list) else int(comments or 0) > 0
            if not (needs_rsvp or starting_soon or has_comments):
                continue

            event_id = str(attrs.get("event_id") or eid).strip()
            event_url = str(attrs.get("url") or attrs.get("event_url") or "")
            title = str(attrs.get("friendly_name") or attrs.get("title") or eid)
            reasons = [r for r, flag in (("RSVP needed", needs_rsvp), ("Within 24h", starting_soon), ("New comments", has_comments)) if flag]
            actions = (
                [{"id": "rsvp_yes", "label": "Accept"}, {"id": "rsvp_no", "label": "Decline"}, {"id": "open_event", "label": "Open Event / RSVP", "type": "link", "url": event_url}]
                if self.capabilities.access_mode == "full_access"
                else [{"id": "open_event", "label": "Open Event / RSVP", "type": "link", "url": event_url}]
            )
            items.append(
                {
                    "source": "kadermanager",
                    "source_plugin_id": self.plugin_id,
                    "dedup_key": f"kadermanager:{event_id}",
                    "os_key": event_id,
                    "package_name": "ha.kadermanager",
                    "app_name": "Kadermanager",
                    "title": title,
                    "body": " · ".join(reasons),
                    "category": "events",
                    "priority": 4 if needs_rsvp else 3,
                    "skip_llm": True,
                    "llm_tokens": 0,
                    "can_reply": False,
                    "access_mode": self.capabilities.access_mode,
                    "metadata": {"entity_id": eid, "event_id": event_id, "url": event_url, "needs_rsvp": needs_rsvp},
                    "actions": actions,
                }
            )
        return items

    async def dismiss_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "dismiss_remote")
        return denied or {"ok": True, "source_plugin_id": self.plugin_id, "local_only": True}

    async def reply_remote(self, item: dict[str, Any], text: str) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "reply_remote")
        if denied is not None:
            return denied
        event_id = str((item.get("metadata") or {}).get("event_id") or "")
        return await ha_call_service("kadermanager", "comment", {"event_id": event_id, "comment": text})

    async def mark_read_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        return deny_if_read_only(self.plugin_id, self.capabilities, "mark_read_remote") or {"ok": False}

    async def execute_action(
        self,
        item: dict[str, Any],
        action_id: str,
        payload: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "execute_action")
        if denied is not None:
            return denied
        event_id = str((item.get("metadata") or {}).get("event_id") or "")
        svc = "rsvp" if "rsvp" in self._detected_services else next(iter(sorted(self._detected_services)), "")
        if not svc:
            return {"ok": False, "error": "read_only_source", "source_plugin_id": self.plugin_id}
        return await ha_call_service("kadermanager", svc, {"event_id": event_id, "action": action_id, **(payload or {})})


def build_ha_domain_sources() -> list[NotificationSourcePlugin]:
    """Instantiate the 4 opt-in Home Assistant domain notification source plugins."""
    return [
        HaMyDealzDealsSource(),
        HaFoodsharingAlertsSource(),
        HaMailHubNotifySource(),
        HaKadermanagerEventsSource(),
    ]
