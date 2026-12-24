"""Shared asyncpg connection pool helper using POSTGRES_URL with safe None fallback."""

from __future__ import annotations

import logging
import os
from typing import Any

from . import pg_state
from .config import POSTGRES_URL

try:
    import asyncpg  # type: ignore[import-not-found]
except ImportError:
    asyncpg = None

log = logging.getLogger("hub.pg_pool")
_SHARED_POOL: Any = None


def resolve_postgres_dsn(dsn_override: str = "") -> str:
    """Resolve PostgreSQL DSN from override, POSTGRES_URL, HERMES_PG_DSN, or config."""
    return (
        dsn_override
        or os.getenv("POSTGRES_URL")
        or os.getenv("HERMES_PG_DSN")
        or os.getenv("DATABASE_URL")
        or POSTGRES_URL
        or ""
    ).strip()


def get_shared_pg_pool() -> Any:
    """Return active shared asyncpg pool (from pg_state or local pool), or None when disabled."""
    return pg_state.get_pg_pool() or _SHARED_POOL


async def ensure_shared_pg_pool(dsn_override: str = "") -> Any:
    """Initialize or return a shared asyncpg pool, falling back safely to None on error."""
    global _SHARED_POOL
    existing = get_shared_pg_pool()
    if existing is not None:
        return existing
    dsn = resolve_postgres_dsn(dsn_override)
    if not dsn or asyncpg is None:
        log.debug("Shared asyncpg pool disabled (%s)", "no asyncpg" if asyncpg is None else "no POSTGRES_URL")
        return None
    try:
        _SHARED_POOL = await asyncpg.create_pool(dsn, min_size=1, max_size=5, timeout=5.0)
        return _SHARED_POOL
    except (OSError, TimeoutError, ValueError, RuntimeError) as exc:
        log.warning("Shared asyncpg pool connect failed (safe fallback active): %s", exc)
        _SHARED_POOL = None
        return None


async def pg_fetch(query: str, *args: Any) -> list[dict[str, Any]]:
    """Run a SELECT query against the shared pool, returning [] safely when unavailable."""
    pool = await ensure_shared_pg_pool()
    if pool is None:
        return []
    try:
        async with pool.acquire() as conn:
            rows = await conn.fetch(query, *args)
            return [dict(r) for r in rows]
    except (OSError, TimeoutError, ValueError, RuntimeError) as exc:
        log.warning("pg_fetch fallback: %s", exc)
        return []


async def pg_execute(query: str, *args: Any) -> bool:
    """Execute a statement against the shared pool, returning False safely when unavailable."""
    pool = await ensure_shared_pg_pool()
    if pool is None:
        return False
    try:
        async with pool.acquire() as conn:
            await conn.execute(query, *args)
            return True
    except (OSError, TimeoutError, ValueError, RuntimeError) as exc:
        log.warning("pg_execute fallback: %s", exc)
        return False


async def close_shared_pg_pool() -> None:
    """Close locally managed shared asyncpg pool cleanly."""
    global _SHARED_POOL
    if _SHARED_POOL is not None:
        try:
            await _SHARED_POOL.close()
        except (OSError, TimeoutError, RuntimeError) as exc:
            log.debug("Shared asyncpg pool close skipped: %s", exc)
        finally:
            _SHARED_POOL = None
