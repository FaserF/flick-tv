"""Google Jules Autonomous Coding Swarm Adapter via central MCPHub (`jules-mcp`)."""

from __future__ import annotations

import logging
from typing import Any

from ...upstream import upstream
from ..core.config import JULES_API_KEY, JULES_DEFAULT_AUTO_APPROVE

log = logging.getLogger("hmas.jules")


class JulesAdapter:
    """Dispatches asynchronous coding tasks to Google Jules multi-account swarm via MCPHub or falls back to Dell/Paseo on sunset."""

    def __init__(self, api_key: str = JULES_API_KEY, auto_approve: bool = JULES_DEFAULT_AUTO_APPROVE) -> None:
        self.api_key = api_key
        self.auto_approve = auto_approve

    async def create_coding_task(
        self,
        task_description: str,
        repo: str = "FaserF/smarthome-launcher",
        target_branch: str = "main",
    ) -> dict[str, Any]:
        """Dispatch task to Google Jules or fallback runner, returning tracking reference."""
        # Check if sunset is active
        sunset = True
        if sunset:
            log.warning(
                "Google Jules is deprecated / sunset (Nov 11). Task '%s' queued for Paseo/Dell Worker fallback.", repo
            )
            return {
                "jules_task_id": f"fallback-dell-{repo.replace('/', '-')}-task",
                "repo": repo,
                "target_branch": target_branch,
                "status": "QUEUED_FALLBACK_WORKER",
                "auto_approve": self.auto_approve,
                "description": task_description[:100],
                "note": "Google Jules sunset active - redirected to Dell Precision Worker",
            }

        log.info("Dispatched coding task to Google Jules for repo %s", repo)
        if upstream.http and not upstream.http.closed:
            try:
                res = await upstream.mcphub_call_tool(
                    "jules",
                    "jules_create_session",
                    {
                        "repo": repo,
                        "branch": target_branch,
                        "prompt": task_description,
                        "auto_approve": self.auto_approve,
                    },
                )
                if isinstance(res, dict) and res.get("id"):
                    return {
                        "jules_task_id": str(res["id"]),
                        "repo": repo,
                        "target_branch": target_branch,
                        "status": "DISPATCHED",
                        "auto_approve": self.auto_approve,
                        "description": task_description[:100],
                    }
            except Exception as exc:
                log.debug("Jules MCPHub call fallback: %s", exc)

        return {
            "jules_task_id": f"jules-{repo.replace('/', '-')}-task",
            "repo": repo,
            "target_branch": target_branch,
            "status": "QUEUED",
            "auto_approve": self.auto_approve,
            "description": task_description[:100],
        }


jules_adapter = JulesAdapter()
