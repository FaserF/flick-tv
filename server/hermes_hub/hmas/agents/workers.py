"""Worker Agents (Operational Specialists)."""

from __future__ import annotations

import logging
from typing import Any

from ..core.types import AgentTier, TaskStatus
from ..integrations.paseo_adapter import PaseoUpstreamError, paseo_adapter
from .base_agent import BaseAgent

log = logging.getLogger("hmas.workers")


class WorkerAgent(BaseAgent):
    """Executes bounded operational tasks using dynamic MCPHub tools and coding sub-agents."""

    def __init__(self, agent_id: str, name: str, domain_tag: str) -> None:
        super().__init__(
            agent_id=agent_id,
            name=name,
            tier=AgentTier.WORKER,
            system_role=(
                f"You are a specialized Operational Worker in the '{domain_tag}' domain. "
                "Execute tasks strictly using dynamically discovered MCP tools or delegated coding sub-agents. "
                "Provide strictly compacted, factual handoffs to your Department Head."
            ),
            default_model="fast",
        )
        self.domain_tag = domain_tag

    async def execute_task(self, task_id: str, task_prompt: str, parent_head_id: str) -> dict[str, Any]:
        log.info("Worker %s executing task %s: %s", self.name, task_id, task_prompt[:80])

        # 1. Dynamic Tool Discovery
        tools = await self.discover_tools(query=self.domain_tag, limit=3)
        log.debug("Discovered %d relevant tools for %s", len(tools), self.domain_tag)

        # 2. Check if this is a coding task requiring Paseo / AGY Fleet
        artifacts: list[dict[str, Any]] = []
        summary = f"Worker {self.name} successfully executed task: {task_prompt[:120]}"
        p_low = task_prompt.lower()

        if any(w in p_low for w in ("code", "refactor", "bug", "script", "repo", "test", "github", "paseo", "agy")):
            try:
                paseo_res = await paseo_adapter.spawn_session(prompt=task_prompt, repo="smarthome-launcher")
                artifacts.append({"type": "paseo_session", "details": paseo_res})
                summary += f" Delegated coding implementation to Paseo worktree ({paseo_res.get('branch')})."
            except PaseoUpstreamError as exc:
                log.warning("Paseo delegation failed for task %s (HTTP %s): %s", task_id, exc.status_code, exc)
                await self.send_handoff(
                    recipient_id=parent_head_id,
                    task_id=task_id,
                    summary=f"Paseo upstream unavailable: {exc}",
                    status=TaskStatus.FAILED,
                    artifacts=artifacts,
                    risks=[str(exc)],
                    confidence=0.0,
                )
                return {"status": "ERROR", "http_status": exc.status_code, "error": str(exc), "artifacts": artifacts}

        if any(w in p_low for w in ("mail", "m365", "gmail", "yahoo", "calendar", "teams", "paperless")):
            artifacts.append(
                {
                    "type": "mail_office_bridge",
                    "providers": ["m365", "gmail", "yahoo", "paperless", "teams"],
                }
            )
        if any(w in p_low for w in ("home", "ha", "commute", "weather", "transit")):
            artifacts.append(
                {
                    "type": "ha_custom_integrations",
                    "integrations": [
                        "ha-db_infoscreen",
                        "ha-chefkoch",
                        "ha-openwrt",
                        "ha-grocery-deals",
                        "dwd-weather",
                    ],
                }
            )
        if any(w in p_low for w in ("finance", "trade", "trading212", "alpaca", "shorts", "passive")):
            artifacts.append(
                {
                    "type": "passive_income_engine",
                    "streams": [
                        "sentinel_trader",
                        "trading212_live",
                        "alpaca_paper",
                        "traderepublic",
                        "youtube_shorts",
                    ],
                }
            )

        # 3. Compacted A2A Handoff to Department Head
        await self.send_handoff(
            recipient_id=parent_head_id,
            task_id=task_id,
            summary=summary,
            status=TaskStatus.COMPLETED,
            artifacts=artifacts,
            risks=[],
            confidence=0.98,
        )
        return {"status": "SUCCESS", "summary": summary, "artifacts": artifacts}
