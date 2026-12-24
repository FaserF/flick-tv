# SPDX-License-Identifier: GPL-3.0-only
"""Resilient external HTTP client with ETag/304 caching, pacing, and ban protection.

Mirrors the ``FaserF/repo-template/shared/api_client`` contract using the
centralized ``server.config`` identity for mandatory ``User-Agent`` headers.
"""

from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import os
import sqlite3
import threading
import time
from dataclasses import dataclass
from email.utils import parsedate_to_datetime
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

import httpx

from server.config import get_app_identity

_LOGGER = logging.getLogger("media_hub.http_resilience")


def default_user_agent() -> str:
    ident = get_app_identity()
    slug = ident.slug or "smarthome-hub"
    return f"{slug}/1.0 (+https://github.com/{ident.repo_slug})"


def _parse_retry_after(raw: str | None, *, now: float | None = None) -> float | None:
    if not raw or not raw.strip():
        return None
    text = raw.strip()
    try:
        return max(0.0, float(text))
    except ValueError:
        pass
    try:
        ref = time.time() if now is None else now
        return max(0.0, parsedate_to_datetime(text).timestamp() - ref)
    except (TypeError, ValueError, OverflowError):
        return None


@dataclass(frozen=True)
class CachedJson:
    body: str
    etag: str | None
    expires_at: float

    @property
    def is_fresh(self) -> bool:
        return time.time() < self.expires_at

    def json(self) -> Any:
        return json.loads(self.body)


class SqliteJsonCache:
    """Thread-safe SQLite ETag/TTL cache for external GET JSON APIs."""

    def __init__(self, path: str | Path = ":memory:", *, default_ttl_s: float = 300.0) -> None:
        self.default_ttl_s = default_ttl_s
        self._lock = threading.Lock()
        self._path = str(path)
        if self._path != ":memory:":
            Path(self._path).parent.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(self._path, check_same_thread=False)
        self._conn.execute(
            """
            CREATE TABLE IF NOT EXISTS json_cache (
                cache_key TEXT PRIMARY KEY,
                body TEXT NOT NULL,
                etag TEXT,
                expires_at REAL NOT NULL
            )
            """
        )
        self._conn.commit()

    @staticmethod
    def build_key(url: str, params: dict[str, Any] | None = None) -> str:
        raw = json.dumps({"u": url, "p": sorted((params or {}).items())}, sort_keys=True, default=str)
        return hashlib.sha256(raw.encode("utf-8")).hexdigest()

    def get(self, key: str) -> CachedJson | None:
        with self._lock:
            row = self._conn.execute(
                "SELECT body, etag, expires_at FROM json_cache WHERE cache_key = ?", (key,)
            ).fetchone()
        return CachedJson(row[0], row[1], float(row[2])) if row else None

    def put(self, key: str, body: str, etag: str | None, *, ttl_s: float | None = None) -> CachedJson:
        ttl = self.default_ttl_s if ttl_s is None else ttl_s
        exp = time.time() + max(0.0, ttl)
        with self._lock:
            self._conn.execute(
                "INSERT OR REPLACE INTO json_cache (cache_key, body, etag, expires_at) VALUES (?, ?, ?, ?)",
                (key, body, etag, exp),
            )
            self._conn.commit()
        return CachedJson(body, etag, exp)

    def touch(self, key: str, *, ttl_s: float | None = None) -> None:
        ttl = self.default_ttl_s if ttl_s is None else ttl_s
        with self._lock:
            self._conn.execute(
                "UPDATE json_cache SET expires_at = ? WHERE cache_key = ?",
                (time.time() + max(0.0, ttl), key),
            )
            self._conn.commit()


class HostCircuitGuard:
    """Per-host Retry-After & circuit breaker preventing API bans."""

    def __init__(self, *, threshold: int = 3, max_backoff_s: float = 180.0) -> None:
        self.threshold = threshold
        self.max_backoff_s = max_backoff_s
        self._lock = threading.Lock()
        self._hits: dict[str, int] = {}
        self._blocked_until: dict[str, float] = {}

    def is_blocked(self, host: str, *, now: float | None = None) -> bool:
        ref = time.time() if now is None else now
        with self._lock:
            return self._blocked_until.get(host, 0.0) > ref

    def record(self, host: str, status: int, headers: dict[str, str], *, now: float | None = None) -> float:
        ref = time.time() if now is None else now
        low = {k.lower(): v for k, v in headers.items()}
        retry_after = _parse_retry_after(low.get("retry-after"), now=ref)
        remaining = low.get("x-ratelimit-remaining")
        is_limit = status == 429 or (status == 403 and (retry_after is not None or remaining == "0"))
        with self._lock:
            if is_limit:
                hits = self._hits.get(host, 0) + 1
                self._hits[host] = hits
                delay = min(self.max_backoff_s, retry_after if retry_after is not None else (2.0**hits))
                if hits >= self.threshold:
                    self._blocked_until[host] = ref + delay
                    _LOGGER.warning("API circuit opened for %s (hits=%d, wait=%.1fs)", host, hits, delay)
                return delay
            if 200 <= status < 400:
                self._hits[host] = 0
                self._blocked_until.pop(host, None)
            return 0.0


_DEFAULT_CACHE: SqliteJsonCache | None = None
_DEFAULT_GUARD = HostCircuitGuard()


def get_shared_cache() -> SqliteJsonCache:
    global _DEFAULT_CACHE
    if _DEFAULT_CACHE is None:
        data_dir = Path(os.getenv("DATA_DIR", "/data"))
        _DEFAULT_CACHE = SqliteJsonCache(data_dir / "external_api_cache.db", default_ttl_s=600.0)
    return _DEFAULT_CACHE


async def fetch_json_resilient(
    url: str,
    *,
    params: dict[str, Any] | None = None,
    headers: dict[str, str] | None = None,
    ttl_s: float = 600.0,
    timeout_s: float = 8.0,
    max_retries: int = 2,
    cache: SqliteJsonCache | None = None,
    guard: HostCircuitGuard | None = None,
    client: httpx.AsyncClient | None = None,
) -> Any:
    """GET JSON with mandatory User-Agent, ETag/304 caching, and ban protection."""
    active_cache = cache or get_shared_cache()
    active_guard = guard or _DEFAULT_GUARD
    key = active_cache.build_key(url, params)
    cached = active_cache.get(key)
    if cached is not None and cached.is_fresh:
        return cached.json()

    host = urlparse(url).netloc.lower()
    if active_guard.is_blocked(host):
        if cached is not None:
            return cached.json()
        raise httpx.HTTPError(f"Circuit open for {host}")

    req_headers = {
        "User-Agent": default_user_agent(),
        "Accept": "application/json",
        "Accept-Encoding": "gzip, deflate",
    }
    if headers:
        req_headers.update(headers)
    if cached is not None and cached.etag:
        req_headers.setdefault("If-None-Match", cached.etag)

    owns_client = client is None
    active_client = client or httpx.AsyncClient(timeout=timeout_s, follow_redirects=True)
    try:
        for attempt in range(max_retries + 1):
            resp = await active_client.get(url, params=params, headers=req_headers)
            delay = active_guard.record(host, resp.status_code, dict(resp.headers))
            if resp.status_code == 304 and cached is not None:
                active_cache.touch(key, ttl_s=ttl_s)
                return cached.json()
            if 200 <= resp.status_code < 300:
                entry = active_cache.put(key, resp.text, resp.headers.get("etag"), ttl_s=ttl_s)
                return entry.json()
            if (resp.status_code in (429, 502, 503, 504) or (resp.status_code == 403 and delay > 0)) and attempt < max_retries:
                await asyncio.sleep(delay if delay > 0 else 0.5 * (2**attempt))
                continue
            resp.raise_for_status()
    finally:
        if owns_client:
            await active_client.aclose()
    raise httpx.HTTPError(f"Failed to fetch {url}")
