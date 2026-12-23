"""Telegram HITL & Notification Gateway for HMAS reusing shared `upstream.http` pool."""

from __future__ import annotations

import logging
from typing import Any

import aiohttp

from ...upstream import upstream
from ..core.config import TELEGRAM_ADMIN_CHAT_ID, TELEGRAM_BOT_TOKEN

log = logging.getLogger("hmas.telegram")


class TelegramGateway:
    """Manages Telegram bot interactions for executive reports & HITL approval gates."""

    def __init__(self, token: str = TELEGRAM_BOT_TOKEN, admin_chat_id: str = TELEGRAM_ADMIN_CHAT_ID) -> None:
        self.token = token
        self.admin_chat_id = admin_chat_id

    async def send_executive_summary(self, title: str, summary: str) -> bool:
        """Send formatted markdown briefing to the Chairman."""
        text = f"👑 *{title}*\n\n{summary}"
        return await self._send_message(text)

    async def send_approval_request(
        self,
        task_id: str,
        reason: str,
        proposed_action: str,
        risk_level: str = "CRITICAL",
    ) -> bool:
        """Send HITL prompt with interactive inline buttons."""
        text = (
            f"🚨 *Watchdog Intervention Gate ({risk_level})*\n\n"
            f"• *Task ID:* `{task_id}`\n"
            f"• *Reason:* {reason}\n"
            f"• *Action:* `{proposed_action}`\n\n"
            "Please review and approve or reject this critical operation."
        )
        reply_markup = {
            "inline_keyboard": [
                [
                    {"text": "✅ Approve", "callback_data": f"hmas_app:{task_id}"},
                    {"text": "❌ Reject", "callback_data": f"hmas_rej:{task_id}"},
                    {"text": "🔍 Interrogate", "callback_data": f"hmas_int:{task_id}"},
                ]
            ]
        }
        try:
            from ...voice_oversight import register_pending_approval

            register_pending_approval(
                source="HMAS Watchdog",
                summary=f"{reason} — {proposed_action}",
                agent_id=task_id,
                request_id=task_id,
                risk_level=risk_level.lower(),
                approval_id=f"hmas:{task_id}",
            )
        except Exception as exc:
            log.debug("Voice oversight registration skipped: %s", exc)
        return await self._send_message(text, reply_markup=reply_markup)

    async def _send_message(self, text: str, reply_markup: dict[str, Any] | None = None) -> bool:
        if not self.token or not self.admin_chat_id:
            log.warning("Telegram token or admin chat ID missing. Logging message: %s", text[:120])
            return True

        url = f"https://api.telegram.org/bot{self.token}/sendMessage"
        payload: dict[str, Any] = {
            "chat_id": self.admin_chat_id,
            "text": text,
            "parse_mode": "Markdown",
        }
        if reply_markup:
            payload["reply_markup"] = reply_markup

        timeout = aiohttp.ClientTimeout(total=10)
        try:
            if upstream.http and not upstream.http.closed:
                async with upstream.http.post(url, json=payload, timeout=timeout) as resp:
                    return resp.status == 200
            async with aiohttp.ClientSession(timeout=timeout) as session, session.post(url, json=payload) as resp:
                return resp.status == 200
        except Exception as exc:
            log.error("Failed to send Telegram alert: %s", exc)
            return False


telegram_gateway = TelegramGateway()
