"""Base Agent Class with OmniRoute & MCPHub Dynamic Search/Smart Modes."""

from __future__ import annotations

import logging
from typing import Any

from ..core.bus import bus
from ..core.types import AgentMessage, AgentTier, StructuredHandoff, TaskStatus
from ..integrations.mcphub_client import mcphub_client
from ..integrations.omniroute_client import omniroute_client
from ..memory.engine import memory_engine

log = logging.getLogger("hmas.agent")


class BaseAgent:
    """Foundational agent class adhering to late-2026 agentic standards."""

    def __init__(
        self,
        agent_id: str,
        name: str,
        tier: AgentTier,
        system_role: str,
        default_model: str = "smart",
    ) -> None:
        self.agent_id = agent_id
        self.name = name
        self.tier = tier
        self.system_role = system_role
        self.default_model = default_model

    def build_system_prompt(self, task_context: str = "") -> str:
        """Compose context-clean system prompt incorporating the core constitution and preferences."""
        constitution = memory_engine.get_core_constitution()
        prefs = memory_engine.get_relevant_preferences()
        pref_lines = "\n".join([f"- {p['key']}: {p['value']}" for p in prefs])

        return (
            f"You are {self.name}, operating at tier {self.tier.value} in the Autonomous Enterprise.\n"
            f"ROLE SPECIFICATION:\n{self.system_role}\n\n"
            f"{constitution}\n\n"
            f"OWNER PREFERENCES:\n{pref_lines or 'Standard operational standards apply.'}\n\n"
            f"TASK CONTEXT:\n{task_context}\n"
        )

    async def discover_tools(self, query: str, limit: int = 5) -> list[dict[str, Any]]:
        """Dynamic zero-token tool discovery via MCPHub Smart/Search."""
        return await mcphub_client.search_tools(query=query, limit=limit, smart_mode=True, search_mode=True)

    async def execute_tool(self, tool_name: str, arguments: dict[str, Any]) -> dict[str, Any]:
        """Execute tool through MCPHub with Watchdog interception."""
        return await mcphub_client.call_tool(tool_name, arguments, caller_agent_id=self.agent_id)

    async def think_and_plan(
        self,
        prompt: str,
        context: str = "",
        smart_mode: bool = True,
        search_mode: bool = False,
    ) -> str:
        """Reason via OmniRoute with dynamic model selection."""
        sys_prompt = self.build_system_prompt(context)
        messages = [
            {"role": "system", "content": sys_prompt},
            {"role": "user", "content": prompt},
        ]
        resp = await omniroute_client.chat_completion(
            messages=messages,
            model=self.default_model,
            smart_mode=smart_mode,
            search_mode=search_mode,
        )
        try:
            return resp["choices"][0]["message"]["content"]
        except (KeyError, IndexError):
            return ""

    async def send_handoff(
        self,
        recipient_id: str,
        task_id: str,
        summary: str,
        status: TaskStatus = TaskStatus.COMPLETED,
        artifacts: list[dict[str, Any]] | None = None,
        risks: list[str] | None = None,
        confidence: float = 1.0,
    ) -> None:
        """Structured compacted A2A handoff (prevents raw log bloat)."""
        handoff = StructuredHandoff(
            status=status,
            executive_summary=summary,
            artifacts_or_diffs=artifacts or [],
            open_risks=risks or [],
            confidence_score=confidence,
        )
        msg = AgentMessage(
            sender_id=self.agent_id,
            sender_tier=self.tier,
            recipient_id=recipient_id,
            content=summary,
            task_id=task_id,
            handoff=handoff,
        )
        await bus.send_direct(msg)
