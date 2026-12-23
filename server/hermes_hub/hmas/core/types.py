"""Data models and type definitions for HMAS (Pure Python dataclasses for container compatibility)."""

from __future__ import annotations

import time
import uuid
from dataclasses import dataclass, field
from enum import Enum, StrEnum
from typing import Any


class AgentTier(StrEnum):
    CHAIRMAN = "CHAIRMAN"
    CEO = "CEO"
    DEPARTMENT_HEAD = "DEPARTMENT_HEAD"
    WORKER = "WORKER"
    CODING_SUBAGENT = "CODING_SUBAGENT"
    WATCHDOG = "WATCHDOG"


class TaskImpact(StrEnum):
    SMALL = "SMALL"  # routine, auto-execute & worker verify
    LARGE = "LARGE"  # cross-domain, needs Department Head sign-off
    CRITICAL = "CRITICAL"  # prod change, destructive, security -> Watchdog / HITL Telegram gate


class TaskStatus(StrEnum):
    PENDING = "PENDING"
    IN_PROGRESS = "IN_PROGRESS"
    WAITING_APPROVAL = "WAITING_APPROVAL"
    COMPLETED = "COMPLETED"
    FAILED = "FAILED"
    REJECTED = "REJECTED"
    SUSPENDED = "SUSPENDED"


@dataclass
class StructuredHandoff:
    """Compacted agent-to-agent deliverable format."""

    status: TaskStatus
    executive_summary: str
    artifacts_or_diffs: list[dict[str, Any]] = field(default_factory=list)
    open_risks: list[str] = field(default_factory=list)
    confidence_score: float = 1.0
    metadata: dict[str, Any] = field(default_factory=dict)

    def model_dump(self) -> dict[str, Any]:
        return {
            "status": self.status.value if isinstance(self.status, Enum) else self.status,
            "executive_summary": self.executive_summary,
            "artifacts_or_diffs": self.artifacts_or_diffs,
            "open_risks": self.open_risks,
            "confidence_score": self.confidence_score,
            "metadata": self.metadata,
        }


@dataclass
class AgentMessage:
    """Structured message flowing through the HMAS bus."""

    sender_id: str
    sender_tier: AgentTier
    recipient_id: str
    content: str
    message_id: str = field(default_factory=lambda: str(uuid.uuid4()))
    task_id: str | None = None
    handoff: StructuredHandoff | None = None
    timestamp: float = field(default_factory=time.time)
    metadata: dict[str, Any] = field(default_factory=dict)

    def model_dump(self) -> dict[str, Any]:
        return {
            "message_id": self.message_id,
            "sender_id": self.sender_id,
            "sender_tier": self.sender_tier.value if isinstance(self.sender_tier, Enum) else self.sender_tier,
            "recipient_id": self.recipient_id,
            "content": self.content,
            "task_id": self.task_id,
            "handoff": self.handoff.model_dump() if self.handoff else None,
            "timestamp": self.timestamp,
            "metadata": self.metadata,
        }


@dataclass
class TaskCheckpoint:
    """Stateful checkpoint for task resumption."""

    task_id: str
    initiator_id: str
    current_assignee: str
    status: TaskStatus
    impact: TaskImpact
    input_prompt: str
    history: list[AgentMessage] = field(default_factory=list)
    loop_count: int = 0
    created_at: float = field(default_factory=time.time)
    updated_at: float = field(default_factory=time.time)
    context_data: dict[str, Any] = field(default_factory=dict)
    waiting_on: str | None = None  # e.g., 'HITL_TELEGRAM_APPROVAL' or agent_id

    def model_dump(self) -> dict[str, Any]:
        return {
            "task_id": self.task_id,
            "initiator_id": self.initiator_id,
            "current_assignee": self.current_assignee,
            "status": self.status.value if isinstance(self.status, Enum) else self.status,
            "impact": self.impact.value if isinstance(self.impact, Enum) else self.impact,
            "input_prompt": self.input_prompt,
            "history": [m.model_dump() for m in self.history],
            "loop_count": self.loop_count,
            "created_at": self.created_at,
            "updated_at": self.updated_at,
            "context_data": self.context_data,
            "waiting_on": self.waiting_on,
        }

    def model_dump_json(self) -> str:
        import json

        return json.dumps(self.model_dump())

    @classmethod
    def model_validate_json(cls, json_str: str) -> TaskCheckpoint:
        import json

        data = json.loads(json_str)
        history = [
            AgentMessage(
                sender_id=m["sender_id"],
                sender_tier=AgentTier(m["sender_tier"]),
                recipient_id=m["recipient_id"],
                content=m["content"],
                message_id=m.get("message_id", str(uuid.uuid4())),
                task_id=m.get("task_id"),
                handoff=StructuredHandoff(
                    status=TaskStatus(m["handoff"]["status"]),
                    executive_summary=m["handoff"]["executive_summary"],
                    artifacts_or_diffs=m["handoff"].get("artifacts_or_diffs", []),
                    open_risks=m["handoff"].get("open_risks", []),
                    confidence_score=m["handoff"].get("confidence_score", 1.0),
                    metadata=m["handoff"].get("metadata", {}),
                )
                if m.get("handoff")
                else None,
                timestamp=m.get("timestamp", time.time()),
                metadata=m.get("metadata", {}),
            )
            for m in data.get("history", [])
        ]
        return cls(
            task_id=data["task_id"],
            initiator_id=data["initiator_id"],
            current_assignee=data["current_assignee"],
            status=TaskStatus(data["status"]),
            impact=TaskImpact(data["impact"]),
            input_prompt=data["input_prompt"],
            history=history,
            loop_count=data.get("loop_count", 0),
            created_at=data.get("created_at", time.time()),
            updated_at=data.get("updated_at", time.time()),
            context_data=data.get("context_data", {}),
            waiting_on=data.get("waiting_on"),
        )
