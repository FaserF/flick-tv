# SPDX-License-Identifier: GPL-3.0-only
"""Shared OmniRoute adapter wrapping ``faserf_ai_core.omniroute`` with graceful fallback."""

from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import re
import time
from collections import OrderedDict
from collections.abc import Awaitable, Callable, Mapping, Sequence
from typing import Any
from urllib.parse import urlparse

log = logging.getLogger("hub.shared_omniroute")

DEFAULT_OMNIROUTE_MODEL = "auto/fast"
DEFAULT_CACHE_TTL_S = 86_400.0
_RETRY_STATUS_CODES = frozenset({429, 502, 503, 504})

_THINK_RE = re.compile(r"<think\b[^>]*>.*?</think>", re.IGNORECASE | re.DOTALL)
_UNCLOSED_THINK_RE = re.compile(r"<think\b[^>]*>.*$", re.IGNORECASE | re.DOTALL)
_FENCE_RE = re.compile(r"^\s*```(?:[a-zA-Z0-9_+-]+)?\s*\r?\n?(.*?)\r?\n?```\s*$", re.DOTALL)
_EMBEDDED_FENCE_RE = re.compile(r"```(?:json|[a-zA-Z0-9_+-]+)?\s*\r?\n?(.*?)\r?\n?```", re.IGNORECASE | re.DOTALL)

try:
    from faserf_ai_core.omniroute import AsyncOmniRouteClient as _CoreAsyncClient
    from faserf_ai_core.omniroute import OmniRouteConfig as _CoreOmniRouteConfig
    from faserf_ai_core.omniroute import OmniRouteError as _CoreOmniRouteError
    from faserf_ai_core.omniroute import TTLLRUCache as _CoreTTLLRUCache
    from faserf_ai_core.omniroute import (
        extract_balanced_json as _core_extract_balanced_json,
    )
    from faserf_ai_core.omniroute import (
        extract_choice_content as _core_extract_choice_content,
    )
    from faserf_ai_core.omniroute import parse_llm_json as _core_parse_llm_json
    from faserf_ai_core.omniroute import strip_code_fences as _core_strip_code_fences
    from faserf_ai_core.omniroute import strip_think_tags as _core_strip_think_tags

    USING_FASERF_OMNIROUTE = True
except ImportError:
    _CoreAsyncClient = None  # type: ignore[assignment,misc]
    _CoreOmniRouteConfig = None  # type: ignore[assignment,misc]
    _CoreOmniRouteError = RuntimeError  # type: ignore[assignment,misc]
    _CoreTTLLRUCache = None  # type: ignore[assignment,misc]
    _core_extract_balanced_json = None
    _core_extract_choice_content = None
    _core_parse_llm_json = None
    _core_strip_code_fences = None
    _core_strip_think_tags = None
    USING_FASERF_OMNIROUTE = False


def strip_think_tags(text: str) -> str:
    """Remove ``<think>...</think>`` reasoning blocks (including unclosed trailing tags)."""
    if _core_strip_think_tags is not None:
        return _core_strip_think_tags(text)
    if not text:
        return ""
    return _UNCLOSED_THINK_RE.sub("", _THINK_RE.sub("", text)).strip()


def strip_code_fences(text: str) -> str:
    """Unwrap surrounding or embedded markdown code fences."""
    if _core_strip_code_fences is not None:
        return _core_strip_code_fences(text)
    if not text:
        return ""
    stripped = text.strip()
    m = _FENCE_RE.match(stripped)
    if m:
        return m.group(1).strip()
    emb = _EMBEDDED_FENCE_RE.search(stripped)
    return emb.group(1).strip() if emb else stripped


def extract_balanced_json(text: str) -> str | None:
    """Extract the first balanced JSON object or array from text."""
    if _core_extract_balanced_json is not None:
        return _core_extract_balanced_json(text)
    if not text:
        return None
    cleaned = strip_code_fences(strip_think_tags(text))
    start_idx, open_ch, close_ch = -1, "", ""
    for i, ch in enumerate(cleaned):
        if ch in ("{", "["):
            start_idx, open_ch, close_ch = i, ch, ("}" if ch == "{" else "]")
            break
    if start_idx == -1:
        return None
    depth, in_str, escaped = 0, False, False
    for i in range(start_idx, len(cleaned)):
        ch = cleaned[i]
        if in_str:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_str = False
            continue
        if ch == '"':
            in_str = True
        elif ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return cleaned[start_idx : i + 1]
    return None


def parse_llm_json(text: str, *, default: Any = None) -> Any:
    """Strip think tags and markdown fences, then parse JSON with balanced fallback."""
    if _core_parse_llm_json is not None:
        return _core_parse_llm_json(text, default=default)
    if not text:
        return default
    cleaned = strip_code_fences(strip_think_tags(str(text)))
    if not cleaned:
        return default
    try:
        return json.loads(cleaned)
    except ValueError:
        extracted = extract_balanced_json(cleaned)
        if extracted is None:
            return default
        try:
            return json.loads(extracted)
        except ValueError:
            return default


def parse_llm_json_object(text: str) -> dict[str, Any] | None:
    """Parse a JSON object (``dict``) from raw LLM output."""
    parsed = parse_llm_json(str(text or ""), default=None)
    return parsed if isinstance(parsed, dict) else None


def extract_choice_content(payload: Mapping[str, Any]) -> str:
    """Extract assistant text from OpenAI/OmniRoute chat completion payloads."""
    if _core_extract_choice_content is not None:
        return _core_extract_choice_content(payload)
    choices = payload.get("choices")
    if not isinstance(choices, list) or not choices or not isinstance(choices[0], Mapping):
        return ""
    msg = choices[0].get("message")
    if isinstance(msg, Mapping):
        for key in ("content", "reasoning_content"):
            val = msg.get(key)
            if isinstance(val, str) and val.strip():
                return val
            if isinstance(val, list):
                joined = "".join(
                    part if isinstance(part, str) else str(part.get("text") or "")
                    for part in val
                    if isinstance(part, (str, Mapping))
                )
                if joined.strip():
                    return joined
    legacy = choices[0].get("text")
    return legacy if isinstance(legacy, str) else ""


class _FallbackTTLLRUCache:
    """Minimal TTL/LRU cache matching ``faserf_ai_core.omniroute.TTLLRUCache``."""

    def __init__(self, *, max_entries: int = 512, default_ttl_seconds: float = DEFAULT_CACHE_TTL_S) -> None:
        self._max_entries = max(1, int(max_entries))
        self._default_ttl = float(default_ttl_seconds)
        self._entries: OrderedDict[str, tuple[float, Any]] = OrderedDict()
        self._in_flight: dict[str, asyncio.Future[Any]] = {}
        self.hits = 0
        self.misses = 0

    def get(self, key: str) -> Any | None:
        entry = self._entries.get(key)
        if entry is None or entry[0] <= time.time():
            self._entries.pop(key, None)
            self.misses += 1
            return None
        self._entries.move_to_end(key)
        self.hits += 1
        return entry[1]

    def set(self, key: str, value: Any, *, ttl_seconds: float | None = None) -> None:
        ttl = self._default_ttl if ttl_seconds is None else float(ttl_seconds)
        if ttl <= 0:
            self._entries.pop(key, None)
            return
        self._entries[key] = (time.time() + ttl, value)
        self._entries.move_to_end(key)
        while len(self._entries) > self._max_entries:
            self._entries.popitem(last=False)

    def clear(self) -> None:
        self._entries.clear()

    async def get_or_compute(
        self,
        key: str,
        factory: Callable[[], Awaitable[Any]],
        *,
        ttl_seconds: float | None = None,
    ) -> Any:
        cached = self.get(key)
        if cached is not None:
            return cached
        existing = self._in_flight.get(key)
        if existing is not None:
            return await asyncio.shield(existing)
        fut: asyncio.Future[Any] = asyncio.get_running_loop().create_future()
        self._in_flight[key] = fut
        try:
            res = await factory()
            self.set(key, res, ttl_seconds=ttl_seconds)
            fut.set_result(res)
            return res
        except BaseException as exc:
            if not fut.done():
                fut.set_exception(exc)
            raise
        finally:
            self._in_flight.pop(key, None)


TTLLRUCache: Any = _CoreTTLLRUCache if _CoreTTLLRUCache is not None else _FallbackTTLLRUCache

MUSIC_RECS_CACHE = TTLLRUCache(max_entries=256, default_ttl_seconds=DEFAULT_CACHE_TTL_S)
LYRICS_TRANSLATION_CACHE = TTLLRUCache(max_entries=512, default_ttl_seconds=DEFAULT_CACHE_TTL_S)


def make_cache_key(*parts: Any) -> str:
    """Build a deterministic SHA-256 cache key from JSON-serializable parts."""
    encoded = json.dumps(parts, sort_keys=True, ensure_ascii=False, default=str).encode("utf-8")
    return hashlib.sha256(encoded).hexdigest()


def normalize_omniroute_base_url(raw_url: str, *, validate_scheme: bool = False) -> str:
    """Normalize an OmniRoute base URL (strips trailing slash and ``/chat/completions``)."""
    cleaned = str(raw_url or "").strip().rstrip("/")
    if not cleaned:
        return ""
    if cleaned.endswith("/chat/completions"):
        cleaned = cleaned[: -len("/chat/completions")].rstrip("/")
    if validate_scheme:
        parsed = urlparse(cleaned)
        if parsed.scheme not in ("http", "https") or not parsed.netloc:
            raise ValueError("omniroute_url must be a valid http:// or https:// URL")
    return cleaned


def chat_completions_url(base_url: str, *, ensure_v1: bool = False) -> str:
    """Build the full OmniRoute ``/chat/completions`` endpoint URL."""
    cleaned = normalize_omniroute_base_url(base_url)
    if not cleaned:
        return ""
    if ensure_v1 and not cleaned.endswith("/v1"):
        cleaned = f"{cleaned}/v1"
    return f"{cleaned}/chat/completions"


def build_auth_headers(api_key: str = "", *, extra: Mapping[str, str] | None = None) -> dict[str, str]:
    """Build JSON + optional bearer auth headers for OmniRoute requests."""
    headers: dict[str, str] = {"Content-Type": "application/json"}
    if api_key.strip():
        headers["Authorization"] = f"Bearer {api_key.strip()}"
    if extra:
        headers.update(extra)
    return headers


def _build_httpx_transport(
    httpx_client: Any,
    extra_headers: Mapping[str, str] | None,
    timeout_s: float,
) -> Callable[[str, dict[str, str], dict[str, Any], float], Awaitable[tuple[int, Mapping[str, str], str]]]:
    async def _transport(
        url: str, headers: dict[str, str], payload: dict[str, Any], t_s: float
    ) -> tuple[int, Mapping[str, str], str]:
        merged = {**headers, **(dict(extra_headers) if extra_headers else {})}
        if httpx_client is not None:
            resp = await httpx_client.post(url, headers=merged, json=payload)
            return resp.status_code, dict(resp.headers), resp.text
        import httpx

        async with httpx.AsyncClient(timeout=max(1.0, t_s or timeout_s)) as client:
            resp = await client.post(url, headers=merged, json=payload)
            return resp.status_code, dict(resp.headers), resp.text

    return _transport


def _build_aiohttp_transport(
    aiohttp_session: Any,
    extra_headers: Mapping[str, str] | None,
    timeout_s: float,
) -> Callable[[str, dict[str, str], dict[str, Any], float], Awaitable[tuple[int, Mapping[str, str], str]]]:
    async def _transport(
        url: str, headers: dict[str, str], payload: dict[str, Any], t_s: float
    ) -> tuple[int, Mapping[str, str], str]:
        import aiohttp

        merged = {**headers, **(dict(extra_headers) if extra_headers else {})}
        timeout = aiohttp.ClientTimeout(total=max(1.0, t_s or timeout_s))
        if aiohttp_session is not None and not getattr(aiohttp_session, "closed", False):
            async with aiohttp_session.post(url, headers=merged, json=payload, timeout=timeout) as resp:
                return resp.status, dict(resp.headers), await resp.text(encoding="utf-8", errors="replace")
        async with aiohttp.ClientSession(timeout=timeout) as session:
            async with session.post(url, headers=merged, json=payload) as resp:
                return resp.status, dict(resp.headers), await resp.text(encoding="utf-8", errors="replace")

    return _transport


async def omniroute_chat_raw(
    base_url: str,
    messages: Sequence[Mapping[str, Any]],
    *,
    api_key: str = "",
    model: str = DEFAULT_OMNIROUTE_MODEL,
    temperature: float | None = None,
    max_tokens: int | None = None,
    response_format: Mapping[str, Any] | None = None,
    extra_payload: Mapping[str, Any] | None = None,
    extra_headers: Mapping[str, str] | None = None,
    timeout_s: float = 15.0,
    max_retries: int = 2,
    ensure_v1: bool = False,
    httpx_client: Any = None,
    aiohttp_session: Any = None,
    use_aiohttp: bool = False,
) -> dict[str, Any]:
    """Send a chat completion request with retry/backoff via ``AsyncOmniRouteClient`` or fallback."""
    endpoint_base = normalize_omniroute_base_url(base_url)
    if ensure_v1 and endpoint_base and not endpoint_base.endswith("/v1"):
        endpoint_base = f"{endpoint_base}/v1"
    if not endpoint_base:
        raise RuntimeError("OmniRoute base URL is empty")

    transport = (
        _build_aiohttp_transport(aiohttp_session, extra_headers, timeout_s)
        if (aiohttp_session is not None or use_aiohttp)
        else _build_httpx_transport(httpx_client, extra_headers, timeout_s)
    )

    if USING_FASERF_OMNIROUTE and _CoreAsyncClient is not None and _CoreOmniRouteConfig is not None:
        cfg = _CoreOmniRouteConfig(
            base_url=endpoint_base,
            api_key=api_key.strip(),
            session_source="smarthome-launcher",
            read_timeout_ms=max(1_000, int(timeout_s * 1000)),
            max_retries_per_model=max(0, int(max_retries)),
            base_backoff_ms=250,
            max_backoff_ms=3_000,
        )
        client = _CoreAsyncClient(cfg, transport=transport)
        resp = await client.chat(
            messages,
            models=(model or DEFAULT_OMNIROUTE_MODEL,),
            temperature=temperature,
            max_tokens=max_tokens,
            response_format=response_format,
            extra=extra_payload,
            use_cache=False,
        )
        return resp.raw if isinstance(resp.raw, dict) else {"choices": [{"message": {"content": resp.content}}]}

    url = f"{endpoint_base}/chat/completions"
    headers = build_auth_headers(api_key, extra=extra_headers)
    payload: dict[str, Any] = {"model": model or DEFAULT_OMNIROUTE_MODEL, "messages": list(messages)}
    if temperature is not None:
        payload["temperature"] = temperature
    if max_tokens is not None:
        payload["max_tokens"] = max_tokens
    if response_format is not None:
        payload["response_format"] = dict(response_format)
    if extra_payload:
        payload.update(dict(extra_payload))

    last_err = "request failed"
    for attempt in range(max(0, int(max_retries)) + 1):
        try:
            status, _resp_headers, body = await transport(url, headers, payload, timeout_s)
        except (TimeoutError, OSError) as exc:
            last_err = str(exc)
            if attempt < max_retries:
                await asyncio.sleep(0.25 * (2**attempt))
                continue
            raise RuntimeError(f"OmniRoute network error ({model}): {exc}") from exc
        if 200 <= status < 300:
            data = json.loads(body) if body else {}
            if not isinstance(data, dict):
                raise RuntimeError("Invalid JSON object returned by OmniRoute")
            return data
        last_err = f"HTTP {status}: {body[:200]}"
        if status in _RETRY_STATUS_CODES and attempt < max_retries:
            await asyncio.sleep(0.25 * (2**attempt))
            continue
        raise RuntimeError(f"OmniRoute call failed ({status}): {body[:200]}")
    raise RuntimeError(f"OmniRoute call failed: {last_err}")


async def omniroute_chat_text(
    base_url: str,
    messages: Sequence[Mapping[str, Any]],
    *,
    cache: Any = None,
    cache_key: str | None = None,
    cache_ttl_seconds: float | None = None,
    **kwargs: Any,
) -> str:
    """Invoke OmniRoute and return ``strip_think_tags(extract_choice_content(raw))`` with optional TTL cache."""
    eff_key = cache_key or make_cache_key(
        normalize_omniroute_base_url(base_url),
        kwargs.get("model", DEFAULT_OMNIROUTE_MODEL),
        kwargs.get("temperature"),
        kwargs.get("response_format"),
        list(messages),
    )

    async def _run() -> str:
        raw = await omniroute_chat_raw(base_url, messages, **kwargs)
        return strip_think_tags(extract_choice_content(raw))

    if cache is not None:
        return str(await cache.get_or_compute(eff_key, _run, ttl_seconds=cache_ttl_seconds))
    return await _run()


async def omniroute_chat_json(
    base_url: str,
    messages: Sequence[Mapping[str, Any]],
    *,
    cache: Any = None,
    cache_key: str | None = None,
    cache_ttl_seconds: float | None = None,
    default: Any = None,
    **kwargs: Any,
) -> Any:
    """Invoke OmniRoute and parse JSON (stripping ``<think>`` blocks & code fences) with optional caching."""
    text = await omniroute_chat_text(
        base_url,
        messages,
        cache=cache,
        cache_key=cache_key,
        cache_ttl_seconds=cache_ttl_seconds,
        **kwargs,
    )
    return parse_llm_json(text, default=default)


OmniRouteError: Any = _CoreOmniRouteError

__all__ = [
    "DEFAULT_CACHE_TTL_S",
    "DEFAULT_OMNIROUTE_MODEL",
    "LYRICS_TRANSLATION_CACHE",
    "MUSIC_RECS_CACHE",
    "OmniRouteError",
    "TTLLRUCache",
    "USING_FASERF_OMNIROUTE",
    "build_auth_headers",
    "chat_completions_url",
    "extract_balanced_json",
    "extract_choice_content",
    "make_cache_key",
    "normalize_omniroute_base_url",
    "omniroute_chat_json",
    "omniroute_chat_raw",
    "omniroute_chat_text",
    "parse_llm_json",
    "parse_llm_json_object",
    "strip_code_fences",
    "strip_think_tags",
]
