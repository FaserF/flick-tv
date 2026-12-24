"""Paseo Autonomous Coding Agent Adapter."""

from __future__ import annotations

import logging
from typing import Any

import aiohttp

from ..core.config import PASEO_API_KEY, PASEO_SERVER_URL

log = logging.getLogger("hmas.paseo")


class PaseoUpstreamError(RuntimeError):
    """Raised when Paseo upstream fails or is unreachable."""

    def __init__(self, message: str, status_code: int = 502) -> None:
        super().__init__(message)
        self.status_code = status_code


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
        repo: str = "smarthome-launcher",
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
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=15)) as session:
            try:
                async with session.post(url, headers=self._get_headers(), json=payload) as resp:
                    if resp.status == 200:
                        return await resp.json()
                    err = await resp.text()
                    log.warning("Paseo spawn returned %s: %s", resp.status, err[:200])
                    raise PaseoUpstreamError(
                        f"Paseo spawn failed with HTTP {resp.status}",
                        status_code=502 if resp.status >= 500 else 502,
                    )
            except aiohttp.ClientConnectorError as exc:
                log.warning("Paseo unreachable at %s: %s", self.server_url, exc)
                raise PaseoUpstreamError("Paseo worker node unreachable", status_code=503) from exc
            except aiohttp.ClientError as exc:
                log.warning("Paseo request error: %s", exc)
                raise PaseoUpstreamError("Paseo upstream request failed", status_code=502) from exc


paseo_adapter = PaseoAdapter()
