# SPDX-License-Identifier: GPL-3.0-only
"""Zero-touch ha-mail-hub notification translator (100% inside SmartHome Launcher).

- Fetches unread mail via `GET /api/mail_hub/v1/unread` (fallback `mail_hub.list_unread`).
- Monitors `binary_sensor.*_authentication_required`.
- Watermarks per `(account_id, uid)` so each email is translated ONCE.
- Coalesces threads by normalized subject (`thread_id`).
- Deterministically routes newsletters/promos to `ai_digest` / `dismissed_ai` with 0 LLM tokens.
- Translates human/security/OTP/parcel/invoice/deadline emails with `mark_read`,
  `delete_message`, and substantive-only `draft_reply` (`mail_hub.send_mail`).
"""

from __future__ import annotations

import hashlib
import logging
import re
from typing import Any

from .ha_notification_client import ha_call_service, ha_get_json, ha_get_states
from .notification_source_registry import (
    NotificationSourceCapabilities,
    deny_if_read_only,
)

log = logging.getLogger("hub.ha_mail_hub_translator")

_SUBJECT_PREFIX_RE = re.compile(r"^(?:\s*(?:re|fwd|fw|aw|wg)\s*:\s*)+", re.IGNORECASE)
_TAG_PREFIX_RE = re.compile(r"^\s*\[[^\]]{1,24}\]\s*")
_WS_RE = re.compile(r"\s+")

_BULK_SENDER_RE = re.compile(
    r"(?:no[-_.]?reply|noreply|newsletter|marketing|promo|offers?|deals?|digest|news@|bounce)",
    re.IGNORECASE,
)
_PROMO_RE = re.compile(
    r"\b(?:unsubscribe|abbestellen|rabatt|gutschein|voucher|coupon|sale|black friday|flash deal|"
    r"special offer|werbung|sonderangebot|%\s*off|%\s*rabatt)\b",
    re.IGNORECASE,
)
_NEWSLETTER_RE = re.compile(
    r"\b(?:newsletter|weekly digest|daily digest|roundup|ausgabe\s*#?\d+|issue\s*#?\d+)\b",
    re.IGNORECASE,
)
_SECURITY_RE = re.compile(
    r"\b(?:otp|one[- ]time|verification code|bestätigungscode|2fa|two[- ]factor|passcode|"
    r"security alert|sicherheitswarnung|new sign[- ]in|login attempt|anmeldeversuch)\b",
    re.IGNORECASE,
)
_PARCEL_RE = re.compile(
    r"\b(?:dhl|dpd|hermes|ups|fedex|gls|paket|sendung|tracking|parcel|shipment|delivery|zustellung)\b",
    re.IGNORECASE,
)
_INVOICE_RE = re.compile(
    r"\b(?:invoice|rechnung|beleg|receipt|payment|zahlung|kontoauszug|billing|abrechnung)\b",
    re.IGNORECASE,
)
_DEADLINE_RE = re.compile(
    r"\b(?:deadline|frist|due date|fällig|reminder|erinnerung|appointment|termin|action required)\b",
    re.IGNORECASE,
)

_SEEN_MAIL_WATERMARKS: set[tuple[str, str]] = set()


def reset_mail_watermarks() -> None:
    """Clear `(account_id, uid)` watermark cache (intended for unit tests)."""
    _SEEN_MAIL_WATERMARKS.clear()


def normalize_mail_subject(subject: str) -> str:
    """Strip reply/forward prefixes and tags for stable thread coalescing."""
    clean = _SUBJECT_PREFIX_RE.sub("", (subject or "").strip())
    while True:
        updated = _SUBJECT_PREFIX_RE.sub("", _TAG_PREFIX_RE.sub("", clean)).strip()
        if updated == clean:
            break
        clean = updated
    return _WS_RE.sub(" ", clean).strip().lower()


def compute_mail_thread_id(subject: str) -> str:
    """Compute a deterministic thread ID from a normalized email subject."""
    norm = normalize_mail_subject(subject)
    if not norm:
        return "mail_thread_empty"
    return "mt_" + hashlib.sha256(norm.encode("utf-8")).hexdigest()[:16]


def classify_mail_zero_token(mail: dict[str, Any]) -> dict[str, Any]:
    """Deterministically classify an email without spending LLM tokens."""
    headers = {str(k).lower(): str(v) for k, v in (mail.get("headers") or {}).items()}
    sender = str(mail.get("from") or mail.get("sender") or "").strip()
    subject = str(mail.get("subject") or "").strip()
    snippet = str(mail.get("snippet") or mail.get("body") or mail.get("preview") or "").strip()
    haystack = f"{subject} {snippet}"

    has_unsub = bool(headers.get("list-unsubscribe"))
    precedence = headers.get("precedence", "").lower()
    auto_submitted = headers.get("auto-submitted", "").lower()
    is_bulk_hdr = has_unsub or precedence in ("bulk", "list", "junk") or auto_submitted in ("auto-generated", "auto-replied")
    is_bulk_sender = bool(_BULK_SENDER_RE.search(sender))

    # High-priority actionable transactional emails always surface even if sent via noreply.
    if _SECURITY_RE.search(haystack):
        return {"category": "security", "state": "active", "priority": 5, "skip_llm": True, "can_reply": False, "route": "security"}
    if _PARCEL_RE.search(haystack):
        return {"category": "parcel", "state": "active", "priority": 4, "skip_llm": True, "can_reply": False, "route": "parcel"}
    if _INVOICE_RE.search(haystack):
        return {"category": "invoice", "state": "active", "priority": 4, "skip_llm": True, "can_reply": False, "route": "invoice"}
    if _DEADLINE_RE.search(haystack):
        return {"category": "deadline", "state": "active", "priority": 4, "skip_llm": False, "can_reply": not is_bulk_sender, "route": "deadline"}

    # Zero-token newsletter / promo filter.
    if _PROMO_RE.search(haystack) and (is_bulk_hdr or is_bulk_sender or has_unsub):
        return {"category": "promo", "state": "dismissed_ai", "priority": 1, "skip_llm": True, "can_reply": False, "route": "promo_dismiss"}
    if _NEWSLETTER_RE.search(haystack) or (is_bulk_hdr and is_bulk_sender):
        return {"category": "newsletter", "state": "ai_digest", "priority": 2, "skip_llm": True, "can_reply": False, "route": "newsletter_digest"}
    if is_bulk_hdr or has_unsub:
        return {"category": "newsletter", "state": "ai_digest", "priority": 2, "skip_llm": True, "can_reply": False, "route": "newsletter_digest"}

    # Substantive human mail -> eligible for draft reply.
    substantive = len(f"{subject} {snippet}".strip()) >= 25 and not is_bulk_sender
    return {"category": "mail", "state": "active", "priority": 3, "skip_llm": not substantive, "can_reply": substantive, "route": "human"}


def _extract_unread_list(raw: Any) -> list[dict[str, Any]]:
    if isinstance(raw, list):
        return [m for m in raw if isinstance(m, dict)]
    if isinstance(raw, dict):
        for key in ("messages", "unread", "items", "data"):
            val = raw.get(key)
            if isinstance(val, list):
                return [m for m in val if isinstance(m, dict)]
        sr = raw.get("service_response")
        if isinstance(sr, dict):
            return _extract_unread_list(sr)
    return []


class HaMailHubNotifySource:
    """Opt-in HA Mail Hub translator with zero upstream changes to ha-mail-hub."""

    plugin_id = "ha-mail-hub-notify"

    def __init__(self) -> None:
        self.capabilities = NotificationSourceCapabilities(
            access_mode="full_access",
            can_poll=True,
            can_dismiss_remote=True,
            can_execute_action=True,
            can_reply_remote=True,
            can_mark_read_remote=True,
            default_on=False,
            label="HA Mail Hub",
            domain="mail_hub",
            description="Translates unread mail_hub messages with zero-token newsletter filtering and thread coalescing",
        )

    async def _fetch_unread_messages(self) -> list[dict[str, Any]]:
        direct = await ha_get_json("/api/mail_hub/v1/unread")
        messages = _extract_unread_list(direct)
        if messages:
            return messages
        fallback = await ha_call_service("mail_hub", "list_unread", {}, return_response=True)
        return _extract_unread_list(fallback.get("data")) if fallback.get("ok") else []

    async def poll(self, user_ctx: dict[str, Any]) -> list[dict[str, Any]]:
        items: list[dict[str, Any]] = []
        states = await ha_get_states()
        for state in states:
            eid = str(state.get("entity_id") or "")
            if eid.startswith("binary_sensor.") and eid.endswith("_authentication_required") and str(state.get("state") or "").lower() == "on":
                attrs = state.get("attributes") or {}
                account = str(attrs.get("account_id") or eid.removeprefix("binary_sensor.").removesuffix("_authentication_required"))
                items.append(
                    {
                        "source": "mail_hub",
                        "source_plugin_id": self.plugin_id,
                        "dedup_key": f"mail_hub:auth:{account}",
                        "os_key": f"auth:{account}",
                        "package_name": "ha.mail_hub",
                        "app_name": "Mail Hub",
                        "title": f"Mail authentication required ({account})",
                        "body": f"Re-authenticate mail account {account} in Home Assistant.",
                        "category": "security",
                        "priority": 5,
                        "state": "active",
                        "skip_llm": True,
                        "llm_tokens": 0,
                        "can_reply": False,
                        "access_mode": self.capabilities.access_mode,
                        "metadata": {"entity_id": eid, "account_id": account},
                        "actions": [],
                    }
                )

        raw_messages = await self._fetch_unread_messages()
        threads: dict[str, dict[str, Any]] = {}
        for msg in raw_messages:
            account_id = str(msg.get("account_id") or msg.get("account") or "default").strip()
            uid = str(msg.get("uid") or msg.get("id") or "").strip()
            if not uid:
                continue
            wm_key = (account_id, uid)
            if wm_key in _SEEN_MAIL_WATERMARKS:
                continue
            _SEEN_MAIL_WATERMARKS.add(wm_key)

            subject = str(msg.get("subject") or "(No subject)").strip()
            sender = str(msg.get("from") or msg.get("sender") or "Unknown sender").strip()
            snippet = str(msg.get("snippet") or msg.get("body") or msg.get("preview") or "").strip()
            thread_id = compute_mail_thread_id(subject)
            cls = classify_mail_zero_token(msg)
            actions = [
                {"id": "mark_read", "label": "Mark Read", "service": "mail_hub.mark_read"},
                {"id": "delete_message", "label": "Delete/Archive", "service": "mail_hub.delete_message"},
            ]
            if cls["can_reply"]:
                actions.append({"id": "draft_reply", "label": "Draft Reply", "service": "mail_hub.send_mail"})

            existing = threads.get(thread_id)
            if existing is not None:
                meta = existing["metadata"]
                meta["thread_count"] = int(meta.get("thread_count", 1)) + 1
                meta["thread_uids"].append(uid)
                meta["uid"] = uid
                existing["body"] = f"[{meta['thread_count']} messages] {sender}: {snippet[:260]}"
                existing["priority"] = max(existing["priority"], cls["priority"])
                existing["can_reply"] = existing["can_reply"] or cls["can_reply"]
                continue

            threads[thread_id] = {
                "source": "mail_hub",
                "source_plugin_id": self.plugin_id,
                "dedup_key": f"mail_hub:{account_id}:{thread_id}",
                "thread_id": thread_id,
                "os_key": f"{account_id}:{uid}",
                "package_name": "ha.mail_hub",
                "app_name": "Mail Hub",
                "title": subject,
                "body": f"{sender}: {snippet[:280]}" if snippet else sender,
                "category": cls["category"],
                "priority": cls["priority"],
                "state": cls["state"],
                "skip_llm": cls["skip_llm"],
                "llm_tokens": 0 if cls["skip_llm"] else None,
                "can_reply": cls["can_reply"],
                "access_mode": self.capabilities.access_mode,
                "metadata": {
                    "account_id": account_id,
                    "uid": uid,
                    "from": sender,
                    "subject": subject,
                    "thread_id": thread_id,
                    "thread_count": 1,
                    "thread_uids": [uid],
                    "route": cls["route"],
                },
                "actions": actions,
            }

        items.extend(threads.values())
        return items

    async def mark_read_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "mark_read_remote")
        if denied is not None:
            return denied
        meta = item.get("metadata") or {}
        account_id = str(meta.get("account_id") or "default")
        uid = str(meta.get("uid") or "")
        return await ha_call_service("mail_hub", "mark_read", {"account_id": account_id, "uid": uid})

    async def dismiss_remote(self, item: dict[str, Any]) -> dict[str, Any]:
        return await self.mark_read_remote(item)

    async def reply_remote(self, item: dict[str, Any], text: str) -> dict[str, Any]:
        denied = deny_if_read_only(self.plugin_id, self.capabilities, "reply_remote")
        if denied is not None:
            return denied
        meta = item.get("metadata") or {}
        subject = str(meta.get("subject") or item.get("title") or "")
        re_subject = subject if subject.lower().startswith("re:") else f"Re: {subject}"
        return await ha_call_service(
            "mail_hub",
            "send_mail",
            {
                "account_id": str(meta.get("account_id") or "default"),
                "to": str(meta.get("from") or ""),
                "subject": re_subject,
                "body": text,
            },
        )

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
        meta = item.get("metadata") or {}
        account_id = str(meta.get("account_id") or "default")
        uid = str(meta.get("uid") or "")
        if act == "mark_read":
            return await self.mark_read_remote(item)
        if act in ("delete_message", "delete", "archive"):
            return await ha_call_service("mail_hub", "delete_message", {"account_id": account_id, "uid": uid})
        if act in ("draft_reply", "send_mail", "reply"):
            text = str((payload or {}).get("text") or item.get("ai_draft_reply") or "").strip()
            if not text:
                return {"ok": False, "error": "missing_reply_text"}
            return await self.reply_remote(item, text)
        return {"ok": False, "error": f"unsupported_action:{action_id}"}
