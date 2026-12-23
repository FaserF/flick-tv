"""Runner Lease and Ephemeral Worker Pool Engine.

Coordinates pull-based workers (Google Colab Pro, Dell DinD, on-demand GPU nodes)
using short-lived leases, capability matching, and checkpoint recovery.
"""

from __future__ import annotations

import logging
import time
import uuid
from dataclasses import dataclass, field
from enum import StrEnum
from typing import Any

log = logging.getLogger("runner_pool")


class RunnerStatus(StrEnum):
    IDLE = "idle"
    BUSY = "busy"
    DRAINING = "draining"
    OFFLINE = "offline"


class JobLeaseStatus(StrEnum):
    QUEUED = "queued"
    LEASED = "leased"
    COMPLETED = "completed"
    FAILED = "failed"
    EXPIRED = "expired"


@dataclass
class RunnerNode:
    """Registered worker runner."""

    runner_id: str
    name: str
    capabilities: list[str] = field(default_factory=list)  # e.g. ["gpu:a100", "vram:80gb", "capability:train"]
    status: RunnerStatus = RunnerStatus.IDLE
    current_lease_id: str | None = None
    last_heartbeat: float = field(default_factory=time.time)
    metadata: dict[str, Any] = field(default_factory=dict)

    def is_alive(self, timeout_sec: float = 60.0) -> bool:
        return (time.time() - self.last_heartbeat) < timeout_sec


@dataclass
class LeasedJob:
    """Job awaiting or assigned to a runner lease."""

    job_id: str
    task_type: str
    payload: dict[str, Any] = field(default_factory=dict)
    required_capabilities: list[str] = field(default_factory=list)
    lease_id: str | None = None
    runner_id: str | None = None
    status: JobLeaseStatus = JobLeaseStatus.QUEUED
    lease_expires_at: float = 0.0
    checkpoint: dict[str, Any] = field(default_factory=dict)
    retries: int = 0
    max_retries: int = 3
    result: Any = None
    error: str | None = None
    created_at: float = field(default_factory=time.time)


class RunnerPoolCoordinator:
    """Coordinates registration, leasing, heartbeats, and re-queueing of runner jobs."""

    def __init__(self, lease_duration_sec: float = 300.0, heartbeat_timeout_sec: float = 60.0) -> None:
        self.lease_duration_sec = lease_duration_sec
        self.heartbeat_timeout_sec = heartbeat_timeout_sec
        self.runners: dict[str, RunnerNode] = {}
        self.jobs: dict[str, LeasedJob] = {}

    def register_runner(self, name: str, capabilities: list[str], metadata: dict[str, Any] | None = None) -> RunnerNode:
        """Register or heartbeat an active runner node."""
        runner_id = f"runner-{name.lower().replace(' ', '-')}-{uuid.uuid4().hex[:6]}"
        node = RunnerNode(
            runner_id=runner_id,
            name=name,
            capabilities=capabilities,
            status=RunnerStatus.IDLE,
            last_heartbeat=time.time(),
            metadata=metadata or {},
        )
        self.runners[runner_id] = node
        log.info("Registered runner %s (%s) with capabilities %s", runner_id, name, capabilities)
        return node

    def heartbeat(self, runner_id: str) -> bool:
        """Renew heartbeat for a runner and extend its active job lease if running."""
        node = self.runners.get(runner_id)
        if not node:
            return False
        node.last_heartbeat = time.time()
        if node.current_lease_id and node.current_lease_id in self.jobs:
            job = self.jobs[node.current_lease_id]
            if job.status == JobLeaseStatus.LEASED:
                job.lease_expires_at = time.time() + self.lease_duration_sec
        return True

    def submit_job(
        self,
        task_type: str,
        payload: dict[str, Any],
        required_capabilities: list[str] | None = None,
        max_retries: int = 3,
    ) -> LeasedJob:
        """Submit a job to be pulled by a capable runner."""
        job_id = f"job-{uuid.uuid4().hex[:8]}"
        job = LeasedJob(
            job_id=job_id,
            task_type=task_type,
            payload=payload,
            required_capabilities=required_capabilities or [],
            max_retries=max_retries,
        )
        self.jobs[job_id] = job
        log.info("Submitted job %s (type: %s, caps: %s)", job_id, task_type, required_capabilities)
        return job

    def match_and_lease(self, runner_id: str) -> LeasedJob | None:
        """Pull the highest priority compatible job for a runner."""
        self.reclaim_expired_leases()
        node = self.runners.get(runner_id)
        if not node or node.status != RunnerStatus.IDLE:
            return None

        # Find compatible queued job
        for job in self.jobs.values():
            if job.status != JobLeaseStatus.QUEUED:
                continue

            # Check capabilities match
            if all(cap in node.capabilities for cap in job.required_capabilities):
                lease_id = f"lease-{uuid.uuid4().hex[:8]}"
                job.lease_id = lease_id
                job.runner_id = runner_id
                job.status = JobLeaseStatus.LEASED
                job.lease_expires_at = time.time() + self.lease_duration_sec

                node.status = RunnerStatus.BUSY
                node.current_lease_id = job.job_id
                log.info("Leased job %s to runner %s (lease %s)", job.job_id, runner_id, lease_id)
                return job

        return None

    def update_checkpoint(self, runner_id: str, job_id: str, checkpoint: dict[str, Any]) -> bool:
        """Save job checkpoint so interrupted work can resume."""
        job = self.jobs.get(job_id)
        if not job or job.runner_id != runner_id:
            return False
        job.checkpoint.update(checkpoint)
        self.heartbeat(runner_id)
        return True

    def complete_job(self, runner_id: str, job_id: str, result: Any) -> bool:
        """Mark job as successfully finished."""
        job = self.jobs.get(job_id)
        node = self.runners.get(runner_id)
        if not job or not node or job.runner_id != runner_id:
            return False

        job.status = JobLeaseStatus.COMPLETED
        job.result = result
        node.status = RunnerStatus.IDLE
        node.current_lease_id = None
        log.info("Job %s completed by runner %s", job_id, runner_id)
        return True

    def fail_job(self, runner_id: str, job_id: str, error: str) -> bool:
        """Handle runner reporting a job failure."""
        job = self.jobs.get(job_id)
        node = self.runners.get(runner_id)
        if not job or not node or job.runner_id != runner_id:
            return False

        job.retries += 1
        node.status = RunnerStatus.IDLE
        node.current_lease_id = None

        if job.retries <= job.max_retries:
            job.status = JobLeaseStatus.QUEUED
            job.lease_id = None
            job.runner_id = None
            log.warning("Job %s failed (%s), requeued (retry %d/%d)", job_id, error, job.retries, job.max_retries)
        else:
            job.status = JobLeaseStatus.FAILED
            job.error = error
            log.error("Job %s permanently failed after %d retries: %s", job_id, job.retries, error)

        return True

    def reclaim_expired_leases(self) -> int:
        """Reclaim jobs where runner lease expired or runner went offline."""
        now = time.time()
        reclaimed = 0

        # Mark dead runners
        for r_id, node in list(self.runners.items()):
            if not node.is_alive(self.heartbeat_timeout_sec):
                node.status = RunnerStatus.OFFLINE

        for job in self.jobs.values():
            if job.status == JobLeaseStatus.LEASED:
                runner = self.runners.get(job.runner_id or "")
                runner_dead = not runner or runner.status == RunnerStatus.OFFLINE
                lease_expired = now > job.lease_expires_at

                if runner_dead or lease_expired:
                    job.retries += 1
                    if job.retries <= job.max_retries:
                        job.status = JobLeaseStatus.QUEUED
                        job.lease_id = None
                        job.runner_id = None
                        log.warning("Reclaimed expired lease for job %s (checkpoint preserved)", job.job_id)
                    else:
                        job.status = JobLeaseStatus.EXPIRED
                        job.error = "Lease expired and max retries exceeded."
                        log.error("Job %s expired permanently", job.job_id)

                    if runner and runner.current_lease_id == job.job_id:
                        runner.current_lease_id = None
                        if runner.status != RunnerStatus.OFFLINE:
                            runner.status = RunnerStatus.IDLE
                    reclaimed += 1

        return reclaimed


# Global singleton coordinator
runner_coordinator = RunnerPoolCoordinator()
