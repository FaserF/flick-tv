"""Dependency-Aware Smart Priority Queue & DAG Execution Engine for OmniConductor and HMAS."""

from __future__ import annotations

import asyncio
import logging
import time
import uuid
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from enum import Enum, StrEnum
from typing import Any

log = logging.getLogger("smart_queue.dag")

MAX_NODES = 10000
MAX_DEAD_LETTERS = 1000


class TaskPriority(int, Enum):
    LOW = 10
    NORMAL = 50
    HIGH = 80
    URGENT = 100


class NodeStatus(StrEnum):
    PENDING = "pending"
    WAITING_PREREQS = "waiting_prereqs"
    RUNNING = "running"
    HEALING = "healing"
    COMPLETED = "completed"
    FAILED = "failed"
    CANCELLED = "cancelled"


@dataclass
class DAGTaskNode:
    """Node in an OmniConductor execution DAG."""

    task_id: str
    name: str
    action_type: str  # e.g. "code-architect", "infra-ops", "smarthome-media", "qa-inspector", "devices-worker"
    payload: dict[str, Any] = field(default_factory=dict)
    depends_on: list[str] = field(default_factory=list)
    priority: TaskPriority = TaskPriority.NORMAL
    status: NodeStatus = NodeStatus.PENDING
    result: Any = None
    error: str | None = None
    retry_count: int = 0
    max_retries: int = 2
    healing_trace: list[str] = field(default_factory=list)
    created_at: float = field(default_factory=time.time)
    started_at: float | None = None
    completed_at: float | None = None

    def effective_priority(self, now: float | None = None) -> float:
        """Compute priority with dynamic task aging to prevent starvation.

        Allows prolonged queued tasks to gradually cross priority tiers if starved.
        """
        current_time = now if now is not None else time.time()
        age_seconds = max(0.0, current_time - self.created_at)
        # Add 1 priority point for every 10 seconds of wait time, capped at 60 bonus points
        aging_bonus = min(60.0, age_seconds / 10.0)
        return float(self.priority.value) + aging_bonus


TaskExecutor = Callable[[DAGTaskNode, dict[str, Any]], Awaitable[Any]]


class DAGEngine:
    """Executes Directed Acyclic Graph work packages with concurrency, prerequisite resolution & Reflect-and-Heal."""

    def __init__(
        self,
        reflect_healer: Callable[[DAGTaskNode, Exception], Awaitable[bool]] | None = None,
        max_concurrency: int = 10,
    ) -> None:
        self.nodes: dict[str, DAGTaskNode] = {}
        self.reflect_healer = reflect_healer
        self.max_concurrency = max(1, max_concurrency)
        self.dead_letter_queue: list[dict[str, Any]] = []
        self._running_tasks: dict[str, asyncio.Task] = {}

    def add_node(
        self,
        name: str,
        action_type: str,
        payload: dict[str, Any] | None = None,
        depends_on: list[str] | None = None,
        priority: TaskPriority = TaskPriority.NORMAL,
        task_id: str | None = None,
    ) -> DAGTaskNode:
        if len(self.nodes) >= MAX_NODES:
            # Backpressure: Evict the oldest completed or failed node to make space
            evictable = [
                n
                for n in self.nodes.values()
                if n.status in (NodeStatus.COMPLETED, NodeStatus.FAILED, NodeStatus.CANCELLED)
            ]
            if evictable:
                evictable.sort(key=lambda n: n.completed_at or n.created_at)
                del self.nodes[evictable[0].task_id]
            else:
                log.warning("DAG Queue full. Cannot evict. Rejecting task %s", name)
                raise RuntimeError("DAG Queue backpressure exceeded maximum node limit")

        tid = task_id or f"dag-{uuid.uuid4().hex[:8]}"
        node = DAGTaskNode(
            task_id=tid,
            name=name,
            action_type=action_type,
            payload=payload or {},
            depends_on=list(depends_on or []),
            priority=priority,
        )
        self.nodes[tid] = node
        return node

    def is_acyclic(self) -> bool:
        visited: dict[str, int] = {}

        def visit(node_id: str) -> bool:
            st = visited.get(node_id, 0)
            if st == 1:
                return False
            if st == 2:
                return True
            visited[node_id] = 1
            node = self.nodes.get(node_id)
            if node:
                for dep in node.depends_on:
                    if not visit(dep):
                        return False
            visited[node_id] = 2
            return True

        for nid in self.nodes:
            if not visit(nid):
                return False
        return True

    async def execute(self, executor: TaskExecutor) -> dict[str, Any]:
        """Execute graph concurrently, honoring prerequisites and self-healing failed nodes."""
        if not self.is_acyclic():
            raise ValueError("Cyclic dependency detected in task DAG")

        results: dict[str, Any] = {}
        running_tasks = self._running_tasks
        running_tasks.clear()
        idle_backoff_s = 0.0

        while True:
            all_done = True
            # Evaluate ready candidates and sort by dynamic aging effective priority
            ready_candidates: list[tuple[float, DAGTaskNode, dict[str, Any]]] = []
            now = time.time()

            for node_id, node in list(self.nodes.items()):
                if node.status in (NodeStatus.COMPLETED, NodeStatus.CANCELLED, NodeStatus.FAILED):
                    continue

                all_done = False
                if node.status == NodeStatus.RUNNING:
                    continue

                # Check if prerequisites are satisfied
                prereqs_met = True
                prereq_results: dict[str, Any] = {}
                for dep_id in node.depends_on:
                    dep_node = self.nodes.get(dep_id)
                    if not dep_node or dep_node.status != NodeStatus.COMPLETED:
                        prereqs_met = False
                        if dep_node and dep_node.status in (NodeStatus.FAILED, NodeStatus.CANCELLED):
                            node.status = NodeStatus.CANCELLED
                            node.error = f"Prerequisite {dep_id} was {dep_node.status.value}"
                        elif dep_node is None:
                            node.status = NodeStatus.CANCELLED
                            node.error = f"Prerequisite {dep_id} does not exist"
                        break
                    prereq_results[dep_id] = dep_node.result

                if prereqs_met and node.status in (NodeStatus.PENDING, NodeStatus.WAITING_PREREQS):
                    ready_candidates.append((node.effective_priority(now), node, prereq_results))
                elif not prereqs_met and node.status == NodeStatus.PENDING:
                    node.status = NodeStatus.WAITING_PREREQS

            # Schedule ready tasks honoring concurrency limits and highest effective priority first
            ready_candidates.sort(key=lambda item: item[0], reverse=True)
            for _, node, prereq_results in ready_candidates:
                if len(running_tasks) >= self.max_concurrency:
                    break
                node.status = NodeStatus.RUNNING
                node.started_at = time.time()
                running_tasks[node.task_id] = asyncio.create_task(self._run_node(node, prereq_results, executor))

            if not running_tasks:
                if all_done or all(
                    n.status in (NodeStatus.COMPLETED, NodeStatus.FAILED, NodeStatus.CANCELLED)
                    for n in self.nodes.values()
                ):
                    break
                # Deadlock prevention: If no tasks are running and no remaining node can make progress, cancel stuck nodes
                stuck = False
                for n in self.nodes.values():
                    if n.status in (NodeStatus.PENDING, NodeStatus.WAITING_PREREQS):
                        # check if it depends on something that cannot complete
                        cannot_progress = any(
                            self.nodes.get(d) is None
                            or self.nodes[d].status in (NodeStatus.FAILED, NodeStatus.CANCELLED)
                            for d in n.depends_on
                        )
                        if cannot_progress or not any(
                            other.status in (NodeStatus.PENDING, NodeStatus.WAITING_PREREQS, NodeStatus.RUNNING)
                            for other in self.nodes.values()
                            if other.task_id != n.task_id
                        ):
                            n.status = NodeStatus.CANCELLED
                            n.error = "Unresolvable dependency or pipeline stall"
                            stuck = True
                if stuck:
                    idle_backoff_s = 0.0
                    continue
                idle_backoff_s = min(2.0, max(0.25, idle_backoff_s * 2.0))
                await asyncio.sleep(idle_backoff_s)
                continue

            idle_backoff_s = 0.0
            done, _ = await asyncio.wait(running_tasks.values(), return_when=asyncio.FIRST_COMPLETED)
            for t in done:
                for nid, task_ref in list(running_tasks.items()):
                    if task_ref == t:
                        del running_tasks[nid]
                        node = self.nodes[nid]
                        results[nid] = {
                            "status": node.status.value,
                            "result": node.result,
                            "error": node.error,
                            "healing_trace": node.healing_trace,
                        }

        return results

    async def _run_node(self, node: DAGTaskNode, prereq_results: dict[str, Any], executor: TaskExecutor) -> None:
        while node.retry_count <= node.max_retries:
            try:
                node.result = await executor(node, prereq_results)
                node.status = NodeStatus.COMPLETED
                node.completed_at = time.time()
                return
            except Exception as exc:
                node.retry_count += 1
                trace_msg = f"Attempt {node.retry_count} failed: {exc}"
                node.healing_trace.append(trace_msg)
                log.warning("DAG Node %s failed (%s). Triggering Reflect & Heal...", node.task_id, trace_msg)

                healed = False
                if self.reflect_healer:
                    try:
                        node.status = NodeStatus.HEALING
                        healed = await self.reflect_healer(node, exc)
                    except Exception as h_exc:
                        node.healing_trace.append(f"Reflection healer exception: {h_exc}")

                if healed:
                    node.healing_trace.append("Reflect & Heal: self-correction strategy applied.")
                    node.status = NodeStatus.RUNNING
                    continue

                if node.retry_count > node.max_retries:
                    node.status = NodeStatus.FAILED
                    node.error = str(exc)
                    node.completed_at = time.time()
                    self.dead_letter_queue.append(
                        {
                            "task_id": node.task_id,
                            "name": node.name,
                            "action_type": node.action_type,
                            "error": node.error,
                            "healing_trace": list(node.healing_trace),
                            "failed_at": node.completed_at,
                        }
                    )
                    while len(self.dead_letter_queue) > MAX_DEAD_LETTERS:
                        self.dead_letter_queue.pop(0)
                    log.error("DAG Node %s moved to dead-letter queue: %s", node.task_id, node.error)
                    return
                backoff_s = min(5.0, 0.25 * (2 ** (node.retry_count - 1)))
                await asyncio.sleep(backoff_s)

    def recover_dead_letters(self, reset_retries: bool = True) -> list[str]:
        """Re-queue nodes from the dead-letter queue for retry recovery."""
        recovered: list[str] = []
        while self.dead_letter_queue:
            entry = self.dead_letter_queue.pop(0)
            tid = entry.get("task_id", "")
            node = self.nodes.get(tid)
            if node:
                node.status = NodeStatus.PENDING
                node.error = None
                node.completed_at = None
                if reset_retries:
                    node.retry_count = 0
                node.healing_trace.append("Recovered from dead-letter queue")
                recovered.append(tid)
        return recovered

    def recover_stalled_nodes(self, stall_timeout_sec: float = 120.0, now: float | None = None) -> list[str]:
        """Detect and reset RUNNING/HEALING nodes that have stalled beyond stall_timeout_sec."""
        current_time = now if now is not None else time.time()
        recovered: list[str] = []
        for tid, node in self.nodes.items():
            if node.status in (NodeStatus.RUNNING, NodeStatus.HEALING):
                ref_ts = node.started_at or node.created_at
                if current_time - ref_ts > stall_timeout_sec:
                    task_ref = self._running_tasks.pop(tid, None)
                    if task_ref and not task_ref.done():
                        task_ref.cancel()
                    node.status = NodeStatus.PENDING
                    node.started_at = None
                    node.healing_trace.append(f"Stall detected after {current_time - ref_ts:.1f}s; reset to PENDING")
                    recovered.append(tid)
        return recovered
