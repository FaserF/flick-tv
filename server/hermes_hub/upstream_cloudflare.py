"""Cloudflare D1/Vectorize and memory-search helpers mixed into ``Upstream``."""

import logging

import aiohttp

from . import config as cfg

log = logging.getLogger("hub.upstream")

CLOUDFLARE_ACCOUNT_ID, CLOUDFLARE_API_TOKEN = cfg.CLOUDFLARE_ACCOUNT_ID, cfg.CLOUDFLARE_API_TOKEN
CLOUDFLARE_D1_DATABASE_ID, CLOUDFLARE_VECTORIZE_INDEX = cfg.CLOUDFLARE_D1_DATABASE_ID, cfg.CLOUDFLARE_VECTORIZE_INDEX


class CloudflareMemoryMixin:
    """D1, Vectorize and memory search; expects ``self.http`` and ``self.mcphub_call_tool``."""

    http: aiohttp.ClientSession | None

    async def d1_query(self, sql: str, params: list | None = None) -> list[dict]:
        """Execute SQL query against Cloudflare D1 distributed database."""
        if not self.http or not CLOUDFLARE_API_TOKEN or not CLOUDFLARE_D1_DATABASE_ID:
            return []
        url = f"https://api.cloudflare.com/client/v4/accounts/{CLOUDFLARE_ACCOUNT_ID}/d1/database/{CLOUDFLARE_D1_DATABASE_ID}/query"
        headers = {"Authorization": f"Bearer {CLOUDFLARE_API_TOKEN}", "Content-Type": "application/json"}
        try:
            async with self.http.post(
                url, headers=headers, json={"sql": sql, "params": params or []}, timeout=aiohttp.ClientTimeout(total=10)
            ) as resp:
                data = await resp.json(content_type=None)
                if data.get("success") and data.get("result"):
                    return data["result"][0].get("results", [])
        except Exception as exc:
            log.warning("Cloudflare D1 query failed: %s", exc)
        return []

    async def vectorize_query(self, vector: list[float], top_k: int = 5) -> list[dict]:
        """Query Cloudflare Vectorize for semantic agent memory matches."""
        if not self.http or not CLOUDFLARE_API_TOKEN or not CLOUDFLARE_VECTORIZE_INDEX:
            return []
        url = f"https://api.cloudflare.com/client/v4/accounts/{CLOUDFLARE_ACCOUNT_ID}/vectorize/v2/indexes/{CLOUDFLARE_VECTORIZE_INDEX}/query"
        headers = {"Authorization": f"Bearer {CLOUDFLARE_API_TOKEN}", "Content-Type": "application/json"}
        try:
            async with self.http.post(
                url,
                headers=headers,
                json={"vector": vector, "topK": top_k, "returnMetadata": "all"},
                timeout=aiohttp.ClientTimeout(total=10),
            ) as resp:
                data = await resp.json(content_type=None)
                if data.get("success"):
                    return data.get("result", {}).get("matches", [])
        except Exception as exc:
            log.warning("Cloudflare Vectorize query failed: %s", exc)
        return []

    async def search_memory(self, query: str, limit: int = 3) -> list[dict]:
        """Search PostgreSQL 18 hermes_memory or vector memory via MCPHub postgres/rag tool."""
        try:
            res = await self.mcphub_call_tool("postgres", "pg_search_memory", {"query": query, "limit": limit})
            return res if isinstance(res, list) else res.get("matches", []) if isinstance(res, dict) else []
        except Exception as exc:
            log.debug("search_memory via MCPHub postgres tool failed: %s", exc)
        return []
