"""REST API routes for Hermes Memory & Temporal Knowledge Graph inspection/editing (M7)."""

from __future__ import annotations

import logging
import os
import sys
from pathlib import Path

from aiohttp import web

from .auth import is_allowed, request_user

log = logging.getLogger("hub.memory")
memory_routes = web.RouteTableDef()

_SCRIPTS_DIR = str(Path(__file__).resolve().parent.parent / "personal" / "hermes" / "scripts")
if _SCRIPTS_DIR not in sys.path:
    sys.path.insert(0, _SCRIPTS_DIR)


def _require_auth(request: web.Request) -> None:
    uid = request_user(request)
    if not uid or not is_allowed(uid):
        raise web.HTTPUnauthorized(text="Unauthorized")


def _read_core_memory_lines(limit: int = 40) -> list[dict[str, str]]:
    hermes_dir = os.getenv("HERMES_DATA_DIR", "/hermes-data")
    for cand in (
        os.path.join(hermes_dir, "memories", "MEMORY.md"),
        os.path.join(hermes_dir, "MEMORY.md"),
        "/hermes-data/memories/MEMORY.md",
        "/hermes-data/MEMORY.md",
    ):
        if os.path.isfile(cand):
            try:
                items = []
                for ln in Path(cand).read_text(encoding="utf-8", errors="ignore").splitlines():
                    s = ln.strip()
                    if s.startswith("- "):
                        items.append({"text": s[2:], "source": os.path.basename(cand)})
                return items[:limit]
            except Exception as exc:
                log.debug("Failed reading %s: %s", cand, exc)
    return []


@memory_routes.get("/api/memory")
async def list_memories(request: web.Request) -> web.Response:
    """List knowledge graph entities/facts from FalkorDB and core MEMORY.md facts."""
    _require_auth(request)
    q = (request.query.get("q") or "").strip().replace("'", "")
    limit = min(int(request.query.get("limit") or 50), 200)

    graph_facts = []
    try:
        from graph_memory import query_knowledge_graph

        if q:
            cypher = (
                f"MATCH (n) WHERE toLower(n.name) CONTAINS toLower('{q}') "
                f"OR toLower(coalesce(n.summary, '')) CONTAINS toLower('{q}') "
                f"RETURN labels(n)[0] AS label, n.name AS name, coalesce(n.summary, n.role, n.rule, n.host, '') AS summary, "
                f"coalesce(n.source, 'graph') AS source, coalesce(n.valid_from, 0) AS valid_from LIMIT {limit}"
            )
        else:
            cypher = (
                f"MATCH (n) RETURN labels(n)[0] AS label, n.name AS name, "
                f"coalesce(n.summary, n.role, n.rule, n.host, '') AS summary, "
                f"coalesce(n.source, 'graph') AS source, coalesce(n.valid_from, 0) AS valid_from LIMIT {limit}"
            )
        graph_facts = query_knowledge_graph(cypher)
    except Exception as exc:
        log.warning("Graph memory query failed: %s", exc)

    core_facts = _read_core_memory_lines(limit=30)
    if q:
        core_facts = [c for c in core_facts if q.lower() in c["text"].lower()]

    return web.json_response(
        {
            "ok": True,
            "graph_count": len(graph_facts),
            "graph_facts": graph_facts,
            "core_facts": core_facts,
        }
    )


@memory_routes.post("/api/memory")
async def upsert_memory_item(request: web.Request) -> web.Response:
    """Create or update a fact/entity in FalkorDB."""
    _require_auth(request)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    name = str(body.get("name") or "").strip()
    label = str(body.get("label") or "Fact").strip()
    summary = str(body.get("summary") or "").strip()
    source = str(body.get("source") or "hub_ui").strip()
    if not name:
        return web.json_response({"error": "name is required"}, status=400)

    from graph_memory import upsert_entity

    ok = upsert_entity(label, name, {"summary": summary, "source": source})
    return web.json_response({"ok": ok, "name": name, "label": label, "summary": summary})


@memory_routes.delete("/api/memory/{name}")
async def delete_memory_item(request: web.Request) -> web.Response:
    """Forget/delete an entity by name from FalkorDB."""
    _require_auth(request)
    name = request.match_info.get("name", "").strip()
    if not name:
        return web.json_response({"error": "name required"}, status=400)

    from graph_memory import delete_entity

    ok = delete_entity(name)
    return web.json_response({"ok": ok, "deleted": name})
