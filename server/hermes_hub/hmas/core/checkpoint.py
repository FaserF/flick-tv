"""Stateful Checkpointing and task persistence for HMAS."""

from __future__ import annotations

import json
import logging
import os
import sqlite3
import time

from .config import HMAS_SQLITE_PATH
from .types import TaskCheckpoint, TaskStatus

log = logging.getLogger("hmas.checkpoint")


class CheckpointStore:
    """Stores and restores frozen task state."""

    def __init__(self, db_path: str = HMAS_SQLITE_PATH) -> None:
        self.db_path = db_path
        self._db_ready = False

    def _ensure_db(self) -> None:
        if self._db_ready:
            return
        self._db_ready = True
        os.makedirs(os.path.dirname(self.db_path) or ".", exist_ok=True)
        with sqlite3.connect(self.db_path, timeout=15.0) as conn:
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS checkpoints (
                    task_id TEXT PRIMARY KEY,
                    initiator_id TEXT,
                    current_assignee TEXT,
                    status TEXT,
                    impact TEXT,
                    input_prompt TEXT,
                    loop_count INTEGER,
                    created_at REAL,
                    updated_at REAL,
                    waiting_on TEXT,
                    data_json TEXT
                )
                """
            )
            conn.commit()

    def save_checkpoint(self, checkpoint: TaskCheckpoint) -> None:
        self._ensure_db()
        checkpoint.updated_at = time.time()
        payload = json.dumps(checkpoint.model_dump())
        with sqlite3.connect(self.db_path) as conn:
            conn.execute(
                """
                INSERT OR REPLACE INTO checkpoints (
                    task_id, initiator_id, current_assignee, status,
                    impact, input_prompt, loop_count, created_at,
                    updated_at, waiting_on, data_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    checkpoint.task_id,
                    checkpoint.initiator_id,
                    checkpoint.current_assignee,
                    checkpoint.status.value,
                    checkpoint.impact.value,
                    checkpoint.input_prompt,
                    checkpoint.loop_count,
                    checkpoint.created_at,
                    checkpoint.updated_at,
                    checkpoint.waiting_on,
                    payload,
                ),
            )
            conn.commit()
        log.debug("Saved checkpoint for task %s [Status: %s]", checkpoint.task_id, checkpoint.status)

    def _from_dict(self, data: dict) -> TaskCheckpoint:
        from .types import (
            AgentMessage,
            AgentTier,
            StructuredHandoff,
            TaskImpact,
            TaskStatus,
        )

        if "status" in data:
            data["status"] = TaskStatus(data["status"])
        if "impact" in data:
            data["impact"] = TaskImpact(data["impact"])

        if "history" in data:
            history = []
            for item in data["history"]:
                if "sender_tier" in item:
                    item["sender_tier"] = AgentTier(item["sender_tier"])
                if "handoff" in item and item["handoff"]:
                    if "status" in item["handoff"]:
                        item["handoff"]["status"] = TaskStatus(item["handoff"]["status"])
                    item["handoff"] = StructuredHandoff(**item["handoff"])
                history.append(AgentMessage(**item))
            data["history"] = history

        return TaskCheckpoint(**data)

    def load_checkpoint(self, task_id: str) -> TaskCheckpoint | None:
        self._ensure_db()
        with sqlite3.connect(self.db_path) as conn:
            cursor = conn.cursor()
            cursor.execute("SELECT data_json FROM checkpoints WHERE task_id = ?", (task_id,))
            row = cursor.fetchone()
            if not row:
                return None
            return self._from_dict(json.loads(row[0]))

    def list_waiting(self) -> list[TaskCheckpoint]:
        self._ensure_db()
        with sqlite3.connect(self.db_path) as conn:
            cursor = conn.cursor()
            cursor.execute(
                "SELECT data_json FROM checkpoints WHERE status = ?",
                (TaskStatus.WAITING_APPROVAL.value,),
            )
            rows = cursor.fetchall()
            return [self._from_dict(json.loads(r[0])) for r in rows]

    def remove_checkpoint(self, task_id: str) -> None:
        self._ensure_db()
        with sqlite3.connect(self.db_path) as conn:
            conn.execute("DELETE FROM checkpoints WHERE task_id = ?", (task_id,))
            conn.commit()


checkpoint_store = CheckpointStore()
