"""Complexity and Task Impact Evaluation Engine."""

from __future__ import annotations

import re
from typing import Any

from .types import TaskImpact

# Keywords that warrant CRITICAL evaluation
CRITICAL_PATTERNS = [
    r"\b(rm\s+-rf|delete\s+all|drop\s+database|drop\s+table|wipe\s+disk)\b",
    r"\b(format\s+disk|kill-switch|poweroff)\b",
    r"\b(komodo_stack_deploy|push\s+to\s+main)\b",
    r"\b(firewall_flush|iptables\s+-f|chmod\s+777)\b",
    r"\b(telegram_send_all|mass_mail|external_broadcast)\b",
    r"\b(bank_transfer|withdraw_fiat)\b",
]

# Keywords indicating cross-department or large scope
LARGE_PATTERNS = [
    r"\b(refactor|redesign|multi-service|architecture|cross-domain)\b",
    r"\b(rfc|initiative|department|migration|upgrade)\b",
    r"\b(pipeline|e2e|fleet|full\s+audit)\b",
]


class TaskEvaluator:
    """Evaluates the risk and impact level of tasks and actions."""

    @staticmethod
    def evaluate_task(prompt: str, context: dict | None = None) -> TaskImpact:
        text = prompt.lower()
        if context:
            text += " " + str(context).lower()

        for pattern in CRITICAL_PATTERNS:
            if re.search(pattern, text, re.IGNORECASE):
                return TaskImpact.CRITICAL

        for pattern in LARGE_PATTERNS:
            if re.search(pattern, text, re.IGNORECASE):
                return TaskImpact.LARGE

        # Character length threshold: Very long, broad prompts are treated as LARGE
        if len(prompt) > 800:
            return TaskImpact.LARGE

        return TaskImpact.SMALL

    @staticmethod
    def evaluate_tool_call(tool_name: str, arguments: dict) -> TaskImpact:
        """Inspect specific tool call impact."""
        t_lower = tool_name.lower()
        args_str = str(arguments).lower()

        # Critical tools
        if any(
            w in t_lower
            for w in (
                "deploy",
                "execute_command",
                "run_bash",
                "shell",
                "delete",
                "revoke",
                "power",
                "reboot",
                "reputation_ban",
            )
        ):
            return TaskImpact.CRITICAL

        if any(w in t_lower for w in ("finance_place_order", "traderepublic", "komodo_deploy", "openwrt_reconnect")):
            return TaskImpact.CRITICAL

        for pattern in CRITICAL_PATTERNS:
            if re.search(pattern, args_str, re.IGNORECASE):
                return TaskImpact.CRITICAL

        if any(w in t_lower for w in ("create_proposal", "start_project", "batch", "scan_all")):
            return TaskImpact.LARGE

        return TaskImpact.SMALL

    @staticmethod
    def evaluate_council_consensus(
        cand_evals: list[dict[str, Any]],
        confidence_threshold: float = 0.95,
    ) -> dict[str, Any]:
        """Council Mode ('Gremium') Arbiter reconciling parallel evaluations.

        Evaluates agreement across candidate models (e.g. auto/coding vs auto/smart).
        If agreement or confidence is below confidence_threshold (default 95%),
        flags task for Telegram escalation with interactive approval.
        """
        if not cand_evals:
            return {
                "approved": False,
                "confidence": 0.0,
                "requires_escalation": True,
                "reason": "No evaluations provided",
            }

        scores = [float(e.get("confidence", 0.0)) for e in cand_evals]
        avg_confidence = sum(scores) / len(scores)
        decisions = [str(e.get("decision", "")).strip().lower() for e in cand_evals]
        unanimous = len(set(decisions)) == 1 and bool(decisions[0])

        requires_escalation = (avg_confidence < confidence_threshold) or (not unanimous)
        return {
            "approved": unanimous and (avg_confidence >= confidence_threshold),
            "confidence": round(avg_confidence, 4),
            "unanimous": unanimous,
            "requires_escalation": requires_escalation,
            "decisions": decisions,
            "reason": (
                "Unanimous high confidence sign-off"
                if not requires_escalation
                else f"Confidence {avg_confidence:.2%} < {confidence_threshold:.0%} or split decision {decisions}"
            ),
        }


evaluator = TaskEvaluator()
