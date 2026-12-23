"""ntfy.py
ntfy / UnifiedPush background gateway for Hermes Link, Alerts, and Fleet Notifications.
"""

from __future__ import annotations

import json
import logging
import os

import aiohttp

log = logging.getLogger("hub.ntfy")

NTFY_URL = str(os.getenv("NTFY_URL") or os.getenv("NTFY_BASE_URL") or "http://ntfy:80").rstrip("/")
NTFY_DEFAULT_TOPIC = os.getenv("NTFY_DEFAULT_TOPIC", "hermes_link_alerts")
NTFY_TOKEN = os.getenv("NTFY_TOKEN", "").strip()


async def publish_ntfy(
    topic: str = NTFY_DEFAULT_TOPIC,
    message: str = "",
    title: str | None = None,
    priority: int = 3,
    tags: list[str] | None = None,
    click_url: str | None = None,
    actions: list[dict[str, str]] | None = None,
    timeout: float = 8.0,
) -> bool:
    """Publish a notification to local or remote ntfy server."""
    if not NTFY_URL or not topic:
        return False

    url = f"{NTFY_URL}/{topic}"
    headers: dict[str, str] = {
        "Priority": str(priority),
    }
    token = os.getenv("NTFY_TOKEN", NTFY_TOKEN).strip()
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if title:
        headers["Title"] = title.encode("utf-8").decode("latin-1", errors="replace")
    if tags:
        headers["Tags"] = ",".join(tags)
    if click_url:
        headers["Click"] = click_url
    if actions:
        headers["Actions"] = json.dumps(actions)

    try:
        async with aiohttp.ClientSession() as session:
            async with session.post(
                url,
                data=message.encode("utf-8"),
                headers=headers,
                timeout=aiohttp.ClientTimeout(total=timeout),
            ) as resp:
                if resp.status in (200, 201):
                    log.debug("ntfy published to %s: %s", topic, title or message[:30])
                    return True
                log.warning("ntfy publish failed: HTTP %s", resp.status)
                return False
    except Exception as exc:
        log.warning("ntfy publish error (%s): %s", url, exc)
        return False


async def wake_mobile_device(device_id: str, reason: str = "On-demand wake") -> bool:
    """Send high-priority UnifiedPush wake ping to Hermes Link Android companion."""
    topic = f"hermes_wake_{device_id.replace('-', '_').lower()}"
    return await publish_ntfy(
        topic=topic,
        message=json.dumps({"action": "wake_sync", "device_id": device_id, "reason": reason}),
        title="Hermes Wake-Sync",
        priority=5,
        tags=["zap", "phone"],
    )
