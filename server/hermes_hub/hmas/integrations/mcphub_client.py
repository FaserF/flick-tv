"""MCPHub Dynamic Tool Client with Smart & Search Modes and Watchdog Interceptor."""

from __future__ import annotations

import logging
from collections.abc import Awaitable, Callable
from typing import Any

import aiohttp

from ...upstream import upstream
from ..core.config import MCPHUB_TIMEOUT, MCPHUB_TOKEN, MCPHUB_URL

log = logging.getLogger("hmas.mcphub")

WatchdogHook = Callable[[str, dict[str, Any], str], Awaitable[bool]]


class MCPHubClient:
    """Client for dynamic tool discovery and execution via central MCPHub."""

    def __init__(self, base_url: str = MCPHUB_URL, token: str = MCPHUB_TOKEN) -> None:
        self.base_url = base_url.rstrip("/")
        self.token = token
        self._watchdog_hook: WatchdogHook | None = None

    def set_watchdog_interceptor(self, hook: WatchdogHook) -> None:
        """Register the governance watchdog hook."""
        self._watchdog_hook = hook

    def _get_headers(self, smart_mode: bool = True, search_mode: bool = True) -> dict[str, str]:
        headers = {"Content-Type": "application/json"}
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
        if smart_mode:
            headers["X-MCPHub-Smart-Routing"] = "true"
        if search_mode:
            headers["X-MCPHub-Search-Mode"] = "true"
        return headers

    async def _post(self, url: str, headers: dict[str, str], payload: dict[str, Any]) -> tuple[int, Any]:
        timeout = aiohttp.ClientTimeout(total=MCPHUB_TIMEOUT)
        if upstream.http and not upstream.http.closed:
            async with upstream.http.post(url, headers=headers, json=payload, timeout=timeout) as resp:
                return resp.status, (await resp.json(content_type=None) if resp.status < 400 else await resp.text())
        async with (
            aiohttp.ClientSession(timeout=timeout) as session,
            session.post(url, headers=headers, json=payload) as resp,
        ):
            return resp.status, (await resp.json(content_type=None) if resp.status < 400 else await resp.text())

    async def search_tools(
        self,
        query: str,
        server: str | None = None,
        limit: int = 10,
        smart_mode: bool = True,
        search_mode: bool = True,
    ) -> list[dict[str, Any]]:
        """Dynamic zero-token tool discovery via MCPHub semantic search."""
        url = f"{self.base_url}/api/tools/search"
        headers = self._get_headers(smart_mode=smart_mode, search_mode=search_mode)
        payload: dict[str, Any] = {"query": query, "limit": limit}
        if server:
            payload["server"] = server
        try:
            status, data = await self._post(url, headers, payload)
            if status == 200 and isinstance(data, dict):
                return data.get("tools", [])
            log.warning("MCPHub search returned HTTP %s", status)
            return []
        except Exception as exc:
            log.warning("MCPHub tool search failed: %s", exc)
            return []

    async def call_tool(
        self,
        tool_name: str,
        arguments: dict[str, Any],
        caller_agent_id: str,
    ) -> dict[str, Any]:
        """Execute a tool through MCPHub with mandatory Watchdog interception."""
        if self._watchdog_hook:
            allowed = await self._watchdog_hook(tool_name, arguments, caller_agent_id)
            if not allowed:
                log.warning("Watchdog BLOCKED tool execution: %s by %s", tool_name, caller_agent_id)
                raise PermissionError(f"Action '{tool_name}' was blocked by the Watchdog Governance Policy.")

        url = f"{self.base_url}/api/tools/call"
        headers = self._get_headers()
        payload = {"name": tool_name, "arguments": arguments, "caller": caller_agent_id}
        try:
            status, data = await self._post(url, headers, payload)
            if status >= 400:
                raise RuntimeError(f"MCPHub call error ({status}): {str(data)[:200]}")
            return data if isinstance(data, dict) else {"result": data}
        except aiohttp.ClientError as exc:
            log.error("MCPHub network error for %s: %s", tool_name, exc)
            raise RuntimeError(f"MCPHub unreachable: {exc}") from exc


mcphub_client = MCPHubClient()
