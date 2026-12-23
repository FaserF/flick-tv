"""Notification batcher & burst coalescer for Hermes Hub.

Prevents notification spam by collapsing rapid bursts (e.g. 5+ emails or messages in 3s)
into a single elegant summary notification with zero spam to Windows and Android devices.
Incoming calls and urgent approvals bypass batching with zero latency.
"""

from __future__ import annotations

import asyncio
import logging
import time
from collections.abc import Awaitable, Callable
from typing import Any

log = logging.getLogger("hub.notifications.batcher")

# Window in seconds to collect rapid notification bursts
BURST_WINDOW_SECONDS = 2.0
MAX_HOLD_SECONDS = 3.5


class NotificationBatcher:
    """Coalesces rapid notification bursts per target channel."""

    def __init__(
        self,
        dispatch_fn: Callable[[dict[str, Any], str], Awaitable[None]],
        burst_window: float = BURST_WINDOW_SECONDS,
        max_hold: float = MAX_HOLD_SECONDS,
    ) -> None:
        self.dispatch_fn = dispatch_fn
        self.burst_window = burst_window
        self.max_hold = max_hold
        # queue_key -> list[dict[str, Any]]
        self._queues: dict[str, list[dict[str, Any]]] = {}
        # queue_key -> asyncio.TimerHandle / Task
        self._tasks: dict[str, asyncio.Task[None]] = {}
        # queue_key -> float (first arrival timestamp)
        self._first_seen: dict[str, float] = {}
        self._lock = asyncio.Lock()

    def is_urgent(self, item: dict[str, Any]) -> bool:
        """Return True if item must be delivered immediately without any debounce."""
        cat = str(item.get("category", "")).lower()
        if cat in ("incoming_call", "call", "urgent", "approval", "security"):
            return True
        title = str(item.get("title", "")).lower()
        body = str(item.get("body", "") or item.get("text", "")).lower()
        if any(w in f"{title} {body}" for w in ("anruf", "calling", "ring", "emergency")):
            return True
        return False

    async def enqueue(self, item: dict[str, Any], channel: str = "windows") -> None:
        """Enqueue notification for debounced dispatch or dispatch immediately if urgent."""
        if self.is_urgent(item):
            await self.dispatch_fn(item, channel)
            return

        async with self._lock:
            key = channel
            now = time.time()
            if key not in self._queues:
                self._queues[key] = []
                self._first_seen[key] = now

            self._queues[key].append(item)

            # Check if task already scheduled
            if key in self._tasks and not self._tasks[key].done():
                elapsed = now - self._first_seen[key]
                if elapsed < self.max_hold:
                    self._tasks[key].cancel()

            self._tasks[key] = asyncio.create_task(self._wait_and_flush(key))

    async def _wait_and_flush(self, key: str) -> None:
        """Wait for burst window before flushing."""
        try:
            await asyncio.sleep(self.burst_window)
        except asyncio.CancelledError:
            return

        async with self._lock:
            items = self._queues.pop(key, [])
            self._first_seen.pop(key, None)
            self._tasks.pop(key, None)

        if not items:
            return

        if len(items) == 1:
            await self.dispatch_fn(items[0], key)
            return

        bundle = self._build_bundle(items, key)
        await self.dispatch_fn(bundle, key)

    def _build_bundle(self, items: list[dict[str, Any]], channel: str) -> dict[str, Any]:
        """Synthesize multiple burst notifications into a single consolidated summary."""
        count = len(items)
        apps = [str(it.get("app_name") or it.get("app") or "App") for it in items]
        unique_apps = list(dict.fromkeys(apps))
        latest = items[-1]

        # Single-app burst (e.g. 5 Gmail notifications)
        if len(unique_apps) == 1:
            app_name = unique_apps[0]
            prefix = "📱" if "windows" in channel else "💻"
            title = f"{prefix} {app_name}: {count} neue Benachrichtigungen"
            lines: list[str] = []
            for it in items[:3]:
                t = str(it.get("title", "")).strip()
                b = str(it.get("body", "") or it.get("text", "")).strip()
                preview = f"{t}: {b}" if (t and b and t != b) else (t or b)
                if len(preview) > 80:
                    preview = f"{preview[:77]}…"
                lines.append(f"• {preview}")
            if count > 3:
                lines.append(f"• +{count - 3} weitere Benachrichtigungen")
            body_summary = "\n".join(lines)
        else:
            apps_str = ", ".join(unique_apps[:3])
            if len(unique_apps) > 3:
                apps_str += f" (+{len(unique_apps) - 3})"
            prefix = "📱" if "windows" in channel else "💻"
            title = f"{prefix} {count} neue Benachrichtigungen ({apps_str})"
            lines = []
            for it in items[:3]:
                a = str(it.get("app_name") or it.get("app") or "App")
                t = str(it.get("title", "")).strip()
                preview = f"[{a}] {t}"
                if len(preview) > 80:
                    preview = f"{preview[:77]}…"
                lines.append(f"• {preview}")
            if count > 3:
                lines.append(f"• +{count - 3} weitere")
            body_summary = "\n".join(lines)

        return {
            "id": f"bundle_{latest.get('id', int(time.time()))}",
            "title": title,
            "body": body_summary,
            "text": body_summary,
            "app_name": unique_apps[0] if len(unique_apps) == 1 else "Hermes Sync",
            "package_name": latest.get("package_name") or latest.get("package", ""),
            "timestamp": latest.get("timestamp", time.strftime("%H:%M")),
            "can_reply": False,
            "actions": [],
            "category": "notification_bundle",
            "is_bundle": True,
            "bundle_count": count,
            "items": items,
        }

    async def flush_all(self) -> None:
        """Immediately flush all pending queues (e.g. during shutdown)."""
        async with self._lock:
            for task in self._tasks.values():
                task.cancel()
            self._tasks.clear()

            flushes: list[tuple[dict[str, Any], str]] = []
            for key, items in list(self._queues.items()):
                if not items:
                    continue
                if len(items) == 1:
                    flushes.append((items[0], key))
                else:
                    flushes.append((self._build_bundle(items, key), key))
            self._queues.clear()
            self._first_seen.clear()

        for payload, key in flushes:
            try:
                await self.dispatch_fn(payload, key)
            except Exception as exc:
                log.debug("Batcher flush error on shutdown: %s", exc)
