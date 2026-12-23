"""Independent Watchdog Agent ('The Auditor') for HMAS."""

from __future__ import annotations

import logging
import time
from typing import Any

from ..core.bus import bus
from ..core.config import (
    WATCHDOG_DAILY_COST_BUDGET,
    WATCHDOG_HOURLY_TOKEN_BUDGET,
    WATCHDOG_MAX_TASK_LOOPS,
    WATCHDOG_STRICT_HITL,
)
from ..core.evaluator import evaluator
from ..core.types import AgentMessage, AgentTier, TaskImpact
from ..integrations.mcphub_client import mcphub_client
from ..integrations.telegram_gateway import telegram_gateway

log = logging.getLogger("hmas.watchdog")


class WatchdogAgent:
    """Out-of-band auditor with kill-switch, telemetry tracking, and HITL gates."""

    def __init__(self) -> None:
        self.agent_id = "agent_watchdog"
        self.tier = AgentTier.WATCHDOG
        self.circuit_breaker_tripped = False
        self.hourly_tokens = 0
        self.daily_cost = 0.0
        self.last_budget_reset = time.time()
        self.task_loop_counts: dict[str, int] = {}
        self.active_interrogations: dict[str, str] = {}

    def setup(self) -> None:
        """Register the watchdog on the message bus and MCPHub interceptor."""
        self.circuit_breaker_tripped = False
        self.task_loop_counts.clear()
        bus.register_global_audit_listener(self.on_audit_message)
        mcphub_client.set_watchdog_interceptor(self.intercept_tool_call)

    async def on_audit_message(self, message: AgentMessage) -> None:
        """Inspect all communication traces in real time."""
        if self.circuit_breaker_tripped:
            log.warning("Audit message ignored: Circuit breaker is tripped.")
            return

        # Track loops per task (ignore routine multi-department heartbeat fan-out)
        if message.task_id and not str(message.task_id).startswith("audit_cycle_"):
            self.task_loop_counts[message.task_id] = self.task_loop_counts.get(message.task_id, 0) + 1
            if self.task_loop_counts[message.task_id] > WATCHDOG_MAX_TASK_LOOPS:
                log.error("Task %s exceeded maximum loop limit (%s)", message.task_id, WATCHDOG_MAX_TASK_LOOPS)
                await self.trip_circuit_breaker(f"Loop runaway detected on task {message.task_id}")

        # Budget checks
        self._check_budget_reset()

    async def intercept_tool_call(self, tool_name: str, arguments: dict[str, Any], caller_agent_id: str) -> bool:
        """Evaluate each tool call before execution."""
        if self.circuit_breaker_tripped:
            log.error("Tool execution blocked: Circuit breaker active.")
            return False

        impact = evaluator.evaluate_tool_call(tool_name, arguments)
        if impact == TaskImpact.CRITICAL and WATCHDOG_STRICT_HITL:
            log.warning(
                "Critical action intercepted: %s by %s. Halting for Telegram approval.", tool_name, caller_agent_id
            )
            # Send Telegram alert with interactive buttons
            await telegram_gateway.send_approval_request(
                task_id=f"tool_gate_{int(time.time())}",
                reason=f"Agent {caller_agent_id} attempted CRITICAL tool call.",
                proposed_action=f"{tool_name}({arguments})",
                risk_level="CRITICAL",
            )
            # In strict mode, we disallow synchronous bypass until approval
            return False

        return True

    async def trip_circuit_breaker(self, reason: str) -> None:
        """Emergency kill-switch: halts multi-agent execution and notifies Chairman."""
        self.circuit_breaker_tripped = True
        log.critical("WATCHDOG CIRCUIT BREAKER TRIPPED: %s", reason)
        await telegram_gateway.send_executive_summary(
            title="CRITICAL: Watchdog Circuit Breaker Tripped",
            summary=f"Automated execution has been HALTED across all agents.\nReason: {reason}",
        )

    def reset_circuit_breaker(self) -> None:
        self.circuit_breaker_tripped = False
        log.info("Watchdog circuit breaker reset.")

    def record_usage(self, tokens: int, cost: float) -> None:
        self.hourly_tokens += tokens
        self.daily_cost += cost
        if self.hourly_tokens > WATCHDOG_HOURLY_TOKEN_BUDGET:
            self.trip_circuit_breaker_sync(f"Hourly token budget exceeded ({self.hourly_tokens})")
        if self.daily_cost > WATCHDOG_DAILY_COST_BUDGET:
            self.trip_circuit_breaker_sync(f"Daily cost budget exceeded (${self.daily_cost:.2f})")

    def trip_circuit_breaker_sync(self, reason: str) -> None:
        self.circuit_breaker_tripped = True
        log.critical("WATCHDOG CIRCUIT BREAKER TRIPPED: %s", reason)

    def _check_budget_reset(self) -> None:
        now = time.time()
        if now - self.last_budget_reset > 3600:
            self.hourly_tokens = 0
            self.last_budget_reset = now


watchdog = WatchdogAgent()
watchdog.setup()
