"""CEO Agent ('Hermes' - Main Executive Orchestrator)."""

from __future__ import annotations

import logging
from typing import Any

from ..core.bus import bus
from ..core.checkpoint import checkpoint_store
from ..core.evaluator import evaluator
from ..core.types import AgentTier, TaskCheckpoint, TaskImpact, TaskStatus
from ..integrations.telegram_gateway import telegram_gateway
from .base_agent import BaseAgent
from .department_heads import DepartmentHeadAgent

log = logging.getLogger("hmas.hermes")


class HermesCEO(BaseAgent):
    """Chief Executive Officer agent. Ingests requests, aligns strategy, and compiles executive summaries."""

    def __init__(self, department_heads: list[DepartmentHeadAgent]) -> None:
        super().__init__(
            agent_id="hermes_ceo",
            name="Hermes CEO",
            tier=AgentTier.CEO,
            system_role=(
                "You are Hermes, the CEO and Chief Executive Orchestrator of the Autonomous Enterprise. "
                "You interface with the Chairman (Owner), align strategic goals, break initiatives into "
                "departmental work packages, delegate in parallel, and deliver high-signal executive briefings."
            ),
            default_model="auto/reasoning",
        )
        self.department_heads = {dh.agent_id: dh for dh in department_heads}

    async def handle_user_request(
        self, task_id: str, prompt: str, context: dict[str, Any] | None = None
    ) -> dict[str, Any]:
        log.info("Hermes CEO received Chairman request %s: %s", task_id, prompt[:100])

        # 1. Evaluate Risk and Impact
        impact = evaluator.evaluate_task(prompt, context)

        # 2. Checkpoint task
        checkpoint = TaskCheckpoint(
            task_id=task_id,
            initiator_id="chairman",
            current_assignee=self.agent_id,
            status=TaskStatus.IN_PROGRESS,
            impact=impact,
            input_prompt=prompt,
            context_data=context or {},
        )
        checkpoint_store.save_checkpoint(checkpoint)

        # 3. If CRITICAL, evaluate Council ("Gremium") Consensus or halt for Telegram HITL Approval Gate
        if impact == TaskImpact.CRITICAL:
            cand_evals = (context or {}).get("council_evals")
            if not cand_evals:
                from ...upstream import upstream

                if upstream.http and not upstream.http.closed:
                    from ...conductor import evaluate_council_parallel

                    council_res = await evaluate_council_parallel(task_id, prompt)
                    cand_evals = council_res.get("candidates", [])
                else:
                    # Default safety: without pre-computed unanimous high-confidence council evaluations,
                    # critical requests always require direct Chairman approval
                    cand_evals = [
                        {"model": "coding", "decision": "escalate", "confidence": 0.85},
                        {"model": "smart", "decision": "escalate", "confidence": 0.80},
                    ]
            council_res = evaluator.evaluate_council_consensus(cand_evals, confidence_threshold=0.95)

            if council_res.get("requires_escalation"):
                log.warning(
                    "Task %s is CRITICAL and Council requires escalation (%s). Halting for Chairman approval.",
                    task_id,
                    council_res.get("reason"),
                )
                checkpoint.status = TaskStatus.WAITING_APPROVAL
                checkpoint.waiting_on = "HITL_TELEGRAM_APPROVAL"
                checkpoint_store.save_checkpoint(checkpoint)

                await telegram_gateway.send_approval_request(
                    task_id=task_id,
                    reason=f"Task involves critical operations. Council consensus requires escalation: {council_res.get('reason')}",
                    proposed_action=prompt,
                    risk_level="CRITICAL",
                )
                return {
                    "status": "WAITING_APPROVAL",
                    "task_id": task_id,
                    "council": council_res,
                    "message": "Task intercepted by Watchdog Governance. Awaiting Chairman Telegram sign-off.",
                }
            log.info(
                "Task %s approved unanimously by Council (Confidence %.2f). Proceeding with controlled execution.",
                task_id,
                council_res.get("confidence", 1.0),
            )

        # 4. Delegate to appropriate Department Head(s)
        # Select target department based on prompt
        target_head = self._route_department(prompt)
        await target_head.handle_objective(task_id=task_id, prompt=prompt, parent_ceo_id=self.agent_id)

        # 5. Receive Department Head Handoff
        head_msg = await bus.receive_direct(self.agent_id, timeout=15.0)

        # 6. Compile Compact Executive Report for Chairman
        conf = head_msg.handoff.confidence_score if head_msg.handoff else 1.0
        executive_summary = (
            f"✅ **Mission Completed: Task `{task_id}`**\n\n"
            f"• **Objective:** {prompt}\n"
            f"• **Lead Department:** {target_head.name}\n"
            f"• **Outcome:** {head_msg.content}\n"
            f"• **Confidence:** {conf * 100:.1f}%\n"
        )
        checkpoint.status = TaskStatus.COMPLETED
        checkpoint_store.save_checkpoint(checkpoint)

        # Suppress routine internal background RFC cycle spam from Telegram unless low confidence / error
        is_routine_rfc = task_id.startswith("rfc_cycle_")
        if not is_routine_rfc or conf < 0.90:
            await telegram_gateway.send_executive_summary("Executive Briefing", executive_summary)
        return {"status": "COMPLETED", "task_id": task_id, "summary": executive_summary}

    def _route_department(self, prompt: str) -> DepartmentHeadAgent:
        p_lower = prompt.lower()
        if any(
            w in p_lower
            for w in (
                "code",
                "bug",
                "refactor",
                "software",
                "api",
                "git",
                "vector",
                "rag",
                "embedding",
                "playwright",
                "test",
            )
        ):
            for dh in self.department_heads.values():
                if "software" in dh.domain.lower() or "engineering" in dh.domain.lower():
                    return dh
        if any(
            w in p_lower
            for w in (
                "smart",
                "home",
                "light",
                "media",
                "commute",
                "zorneding",
                "mail",
                "calendar",
                "teams",
                "finance",
                "trade",
                "alpaca",
                "trading212",
                "passive",
                "income",
                "shorts",
                "portfolio",
            )
        ):
            for dh in self.department_heads.values():
                if "personal" in dh.domain.lower() or "finance" in dh.domain.lower():
                    return dh
        if any(
            w in p_lower
            for w in ("infra", "docker", "server", "vm", "security", "firewall", "dns", "gaming-pc", "dell", "janitor")
        ):
            for dh in self.department_heads.values():
                if "infrastructure" in dh.domain.lower() or "secops" in dh.domain.lower():
                    return dh
        # Default to first department
        return next(iter(self.department_heads.values()))

    async def resume_task(self, task_id: str, approved: bool, feedback: str = "") -> dict[str, Any]:
        """Resume execution following Chairman Telegram approval or rejection."""
        cp = checkpoint_store.load_checkpoint(task_id)
        if not cp:
            raise ValueError(f"No checkpoint found for task {task_id}")

        if not approved:
            cp.status = TaskStatus.REJECTED
            checkpoint_store.save_checkpoint(cp)
            log.info("Task %s rejected by Chairman with feedback: %s", task_id, feedback)
            return {"status": "REJECTED", "task_id": task_id, "feedback": feedback}

        log.info("Task %s APPROVED by Chairman. Resuming execution.", task_id)
        cp.status = TaskStatus.IN_PROGRESS
        checkpoint_store.save_checkpoint(cp)

        # Execute downstream
        target_head = self._route_department(cp.input_prompt)
        await target_head.handle_objective(task_id=task_id, prompt=cp.input_prompt, parent_ceo_id=self.agent_id)
        head_msg = await bus.receive_direct(self.agent_id, timeout=15.0)

        cp.status = TaskStatus.COMPLETED
        checkpoint_store.save_checkpoint(cp)

        summary = f"Execution resumed & completed for `{task_id}`: {head_msg.content}"
        await telegram_gateway.send_executive_summary("Operation Completed Post-Approval", summary)
        return {"status": "COMPLETED", "task_id": task_id, "summary": summary}
