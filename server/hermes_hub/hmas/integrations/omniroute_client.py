"""OmniRoute LLM Gateway Client supporting Smart Mode & Search Mode via shared upstream pool."""

from __future__ import annotations

import logging
from typing import Any

from server.shared_omniroute import omniroute_chat_raw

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
        extra_headers: dict[str, str] = {}
        if smart_mode:
            extra_headers["X-OmniRoute-Mode"] = "smart"
            extra_headers["X-OmniRoute-Smart-Routing"] = "true"
        if search_mode:
            extra_headers["X-OmniRoute-Search-Mode"] = "true"
            extra_headers["X-OmniRoute-Web-Search"] = "true"
        extra_payload: dict[str, Any] = {}
        if tools:
            extra_payload["tools"] = tools
        if tool_choice:
            extra_payload["tool_choice"] = tool_choice
        try:
            session = upstream.http if upstream.http and not upstream.http.closed else None
            return await omniroute_chat_raw(
                self.base_url,
                messages,
                api_key=self.api_key,
                model=model,
                temperature=temperature,
                max_tokens=max_tokens,
                extra_payload=extra_payload or None,
                extra_headers=extra_headers or None,
                timeout_s=float(OMNIROUTE_TIMEOUT),
                aiohttp_session=session,
                use_aiohttp=True,
            )
        except Exception as exc:
            log.error("OmniRoute client error: %s", exc)
            raise RuntimeError(f"OmniRoute call failed: {exc}") from exc


omniroute_client = OmniRouteClient()
