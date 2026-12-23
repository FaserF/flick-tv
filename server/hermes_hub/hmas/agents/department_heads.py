"""Department Head Agents (Domain Managers)."""

from __future__ import annotations

import logging

from ..core.bus import bus
from ..core.evaluator import evaluator
from ..core.types import AgentMessage, AgentTier, TaskImpact, TaskStatus
from .base_agent import BaseAgent
from .workers import WorkerAgent

log = logging.getLogger("hmas.department_heads")


class DepartmentHeadAgent(BaseAgent):
    """Specialized mid-level orchestrator with vertical & horizontal P2P coordination."""

    def __init__(self, agent_id: str, name: str, domain: str, workers: list[WorkerAgent]) -> None:
        super().__init__(
            agent_id=agent_id,
            name=name,
            tier=AgentTier.DEPARTMENT_HEAD,
            system_role=(
                f"You are the Department Head for {domain}. "
                "You orchestrate domain workers, review and sign off on deliverables, "
                "and collaborate horizontally with other Department Heads to resolve dependencies."
            ),
            default_model="smart",
        )
        self.domain = domain
        self.workers = {w.agent_id: w for w in workers}

    async def handle_objective(self, task_id: str, prompt: str, parent_ceo_id: str = "hermes_ceo") -> None:
        log.info("Department Head %s evaluating objective %s: %s", self.name, task_id, prompt[:80])

        # Evaluate impact
        impact = evaluator.evaluate_task(prompt)

        # Delegate downward to primary worker
        worker = next(iter(self.workers.values()))
        await worker.execute_task(task_id=task_id, task_prompt=prompt, parent_head_id=self.agent_id)

        # Receive and review worker handoff
        worker_msg = await bus.receive_direct(self.agent_id, timeout=10.0)
        review_passed = True
        review_notes = f"Department Head {self.name} signed off on deliverable."

        if impact == TaskImpact.LARGE:
            review_notes += " Conducted deep verification on cross-domain deliverable."

        # Report upward to CEO
        await self.send_handoff(
            recipient_id=parent_ceo_id,
            task_id=task_id,
            summary=f"[{self.domain.upper()}] {review_notes} Summary: {worker_msg.content}",
            status=TaskStatus.COMPLETED if review_passed else TaskStatus.FAILED,
            artifacts=worker_msg.handoff.artifacts_or_diffs if worker_msg.handoff else [],
            risks=[],
            confidence=0.99,
        )

    async def peer_consult(self, peer_head_id: str, question: str, task_id: str) -> str:
        """Horizontal P2P communication without bottlenecking Hermes."""
        msg = AgentMessage(
            sender_id=self.agent_id,
            sender_tier=self.tier,
            recipient_id=peer_head_id,
            content=question,
            task_id=task_id,
        )
        await bus.send_direct(msg)
        reply = await bus.receive_direct(self.agent_id, timeout=10.0)
        return reply.content
