"""OmniRoute LLM Gateway Client supporting Smart Mode & Search Mode via shared upstream pool."""

from __future__ import annotations

import logging
from typing import Any

import aiohttp

from ...upstream import upstream
from ..core.config import OMNIROUTE_API_KEY, OMNIROUTE_BASE_URL, OMNIROUTE_TIMEOUT

log = logging.getLogger("hmas.omniroute")


class OmniRouteClient:
    """Production-grade client for the OmniRoute gateway reusing `upstream.http`."""

    def __init__(self, base_url: str = OMNIROUTE_BASE_URL, api_key: str = OMNIROUTE_API_KEY) -> None:
        self.base_url = base_url.rstrip("/")
        self.api_key = api_key

    def _get_headers(self, smart_mode: bool = True, search_mode: bool = False) -> dict[str, str]:
        headers = {
            "Content-Type": "application/json",
            "Authorization": f"Bearer {self.api_key}",
        }
        if smart_mode:
            headers["X-OmniRoute-Mode"] = "smart"
            headers["X-OmniRoute-Smart-Routing"] = "true"
        if search_mode:
            headers["X-OmniRoute-Search-Mode"] = "true"
            headers["X-OmniRoute-Web-Search"] = "true"
        return headers

    async def chat_completion(
        self,
        messages: list[dict[str, Any]],
        model: str = "smart",
        smart_mode: bool = True,
        search_mode: bool = False,
        temperature: float = 0.2,
        max_tokens: int | None = None,
        tools: list[dict[str, Any]] | None = None,
        tool_choice: str | None = None,
    ) -> dict[str, Any]:
        """Invoke LLM via OmniRoute gateway."""
        url = f"{self.base_url}/chat/completions"
        headers = self._get_headers(smart_mode=smart_mode, search_mode=search_mode)
        payload: dict[str, Any] = {
            "model": model,
            "messages": messages,
            "temperature": temperature,
        }
        if max_tokens:
            payload["max_tokens"] = max_tokens
        if tools:
            payload["tools"] = tools
        if tool_choice:
            payload["tool_choice"] = tool_choice

        timeout = aiohttp.ClientTimeout(total=OMNIROUTE_TIMEOUT)
        try:
            if upstream.http and not upstream.http.closed:
                async with upstream.http.post(url, headers=headers, json=payload, timeout=timeout) as resp:
                    if resp.status >= 400:
                        err_text = await resp.text()
                        raise RuntimeError(f"OmniRoute call failed ({resp.status}): {err_text[:200]}")
                    return await resp.json()
            async with (
                aiohttp.ClientSession(timeout=timeout) as session,
                session.post(url, headers=headers, json=payload) as resp,
            ):
                if resp.status >= 400:
                    err_text = await resp.text()
                    raise RuntimeError(f"OmniRoute call failed ({resp.status}): {err_text[:200]}")
                return await resp.json()
        except aiohttp.ClientError as exc:
            log.error("OmniRoute client network error: %s", exc)
            raise RuntimeError(f"OmniRoute network connection error: {exc}") from exc


omniroute_client = OmniRouteClient()
