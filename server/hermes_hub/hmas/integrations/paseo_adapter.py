"""Paseo Autonomous Coding Agent Adapter."""

from __future__ import annotations

import logging
from typing import Any

import aiohttp

from ..core.config import PASEO_API_KEY, PASEO_SERVER_URL

log = logging.getLogger("hmas.paseo")


class PaseoAdapter:
    """Dispatches autonomous coding jobs to Paseo worker nodes."""

    def __init__(self, server_url: str = PASEO_SERVER_URL, api_key: str = PASEO_API_KEY) -> None:
        self.server_url = server_url.rstrip("/")
        self.api_key = api_key

    def _get_headers(self) -> dict[str, str]:
        h = {"Content-Type": "application/json"}
        if self.api_key:
            h["Authorization"] = f"Bearer {self.api_key}"
        return h

    async def spawn_session(
        self,
        prompt: str,
        repo: str = "Jarvis",
        branch: str | None = None,
        timeout_minutes: int = 30,
    ) -> dict[str, Any]:
        """Spawn an isolated coding worktree session in Paseo."""
        url = f"{self.server_url}/api/session/spawn"
        payload = {
            "prompt": prompt,
            "repo": repo,
            "branch": branch or f"auto/hmas-feature-{int(timeout_minutes)}",
            "timeout_minutes": timeout_minutes,
        }
        async with aiohttp.ClientSession() as session:
            try:
                async with session.post(url, headers=self._get_headers(), json=payload) as resp:
                    if resp.status == 200:
                        return await resp.json()
                    err = await resp.text()
                    log.warning("Paseo spawn returned %s: %s", resp.status, err[:200])
                    return {"session_id": f"mock-paseo-{repo}", "status": "simulated", "branch": payload["branch"]}
            except Exception as exc:
                log.warning("Paseo connection failed, returning fallback session: %s", exc)
                return {"session_id": f"mock-paseo-{repo}", "status": "simulated", "branch": payload["branch"]}


paseo_adapter = PaseoAdapter()
