"""Asynchronous Message Bus and Event Dispatcher for HMAS."""

from __future__ import annotations

import asyncio
import logging
from collections import defaultdict
from collections.abc import Awaitable, Callable
from typing import Any

from .types import AgentMessage

log = logging.getLogger("hmas.bus")

MessageHandler = Callable[[AgentMessage], Awaitable[Any]]


class MessageBus:
    """Decentralized in-memory async message bus with pub/sub and direct addressing."""

    def __init__(self) -> None:
        self._direct_queues: dict[str, asyncio.Queue[AgentMessage]] = defaultdict(asyncio.Queue)
        self._subscribers: dict[str, list[MessageHandler]] = defaultdict(list)
        self._global_audit_listeners: list[MessageHandler] = []

    def register_global_audit_listener(self, listener: MessageHandler) -> None:
        """Register out-of-band listeners like the Watchdog (deduplicated)."""
        if listener not in self._global_audit_listeners:
            self._global_audit_listeners.append(listener)

    def subscribe(self, topic: str, handler: MessageHandler) -> None:
        """Subscribe handler to a broadcast topic."""
        self._subscribers[topic].append(handler)

    async def send_direct(self, message: AgentMessage) -> None:
        """Deliver a direct message to a specific agent queue."""
        log.debug("Direct message: %s -> %s [Task: %s]", message.sender_id, message.recipient_id, message.task_id)
        # Notify Watchdog/Audit listeners
        for audit_fn in self._global_audit_listeners:
            try:
                await audit_fn(message)
            except Exception as exc:
                log.error("Audit listener failed: %s", exc, exc_info=True)

        await self._direct_queues[message.recipient_id].put(message)

    async def broadcast(self, topic: str, message: AgentMessage) -> None:
        """Broadcast message to all subscribers of a topic."""
        for audit_fn in self._global_audit_listeners:
            try:
                await audit_fn(message)
            except Exception as exc:
                log.error("Audit listener failed: %s", exc, exc_info=True)

        handlers = self._subscribers.get(topic, [])
        if handlers:
            await asyncio.gather(*(h(message) for h in handlers), return_exceptions=True)

    async def receive_direct(self, agent_id: str, timeout: float | None = None) -> AgentMessage:
        """Wait for the next direct message for an agent."""
        if timeout:
            return await asyncio.wait_for(self._direct_queues[agent_id].get(), timeout=timeout)
        return await self._direct_queues[agent_id].get()

    def clear(self) -> None:
        """Reset all bus state."""
        self._direct_queues.clear()
        self._subscribers.clear()
        self._global_audit_listeners.clear()


# Global message bus singleton
bus = MessageBus()
