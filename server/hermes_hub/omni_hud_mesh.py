"""Node and Service Mesh Connection Builders for AGENT HUB (Omni-HUD)."""

from __future__ import annotations

from typing import Any

from .company import build_company_organigram
from .omni_hud_mesh_data import EDGE_SPECS, STAFF_COORDS, build_compute_and_device_nodes


def build_omni_hud_nodes_and_edges(
    *,
    now: float,
    high_load: bool,
    failed_node: str | None,
    omni_conns: list[Any],
    omni_m: dict[str, Any],
    hermes_sessions: list[Any],
    hermes_jobs: list[Any],
    hermes_m: dict[str, Any],
    conductor_running: list[Any],
    runners: list[Any],
    tasks_count: int,
    paseo_running: list[Any],
    paseo_agents: list[Any],
    paseo_m: dict[str, Any],
    jules_running: list[Any],
    jules_sessions: list[Any],
    mcp_connected: list[Any],
    mcphub_servers: list[Any],
    total_mcp_tools: int,
    mcphub_m: dict[str, Any],
    running_containers: list[Any],
    servers: list[Any],
    devices: list[dict[str, Any]],
    real_traffic_connections: dict[str, dict[str, Any]],
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Build the 3-layer node topology and service-mesh beam connections for Omni-HUD."""
    runner_map = {str(r.get("id")): bool(r.get("online", True)) for r in runners if isinstance(r, dict)}
    dev_map = {str(d.get("platform", "")): d for d in devices if isinstance(d, dict)}

    latest_hermes = hermes_sessions[0] if hermes_sessions else {}
    latest_paseo = paseo_running[0] if paseo_running else (paseo_agents[0] if paseo_agents else {})
    latest_jules = jules_running[0] if jules_running else (jules_sessions[0] if jules_sessions else {})

    def _mk_node(
        nid: str,
        name: str,
        role: str,
        cat: str,
        layer: int,
        x: float,
        y: float,
        badge: str,
        status: str,
        prompt: str,
        tok: float,
        lat: float,
        mem: int,
        load: int,
        endpoint: str,
        protocol: str,
        metrics: dict[str, Any],
    ) -> dict[str, Any]:
        is_fail = failed_node == nid
        eff_load = min(98, load + (28 if high_load else 0))
        return {
            "id": nid,
            "name": name,
            "role": role,
            "category": cat,
            "layer": layer,
            "badge": "ALERT" if is_fail else ("EXECUTING TOOL" if (high_load and badge == "IDLE") else badge),
            "status": "alert" if is_fail else ("processing" if (high_load and status == "healthy") else status),
            "prompt": prompt[:140],
            "tok_per_sec": round(tok * (1.45 if high_load else 1.0), 1),
            "latency_ms": round(lat, 1),
            "memory_mb": mem,
            "load_pct": eff_load,
            "sparkline": [max(8, min(99, eff_load + d)) for d in (-12, -8, -5, -9, -3, 2, -2, 0)],
            "x": x,
            "y": y,
            "endpoint": endpoint,
            "protocol": protocol,
            "metrics": metrics,
        }

    nodes = [
        _mk_node(
            "omni-route",
            "Omni-Route Core",
            "CENTRAL AI ROUTER & CASCADE BRAIN",
            "router",
            0,
            50,
            50,
            "ROUTING",
            "healthy",
            f"Dispatching {len(omni_conns) or 14} AI providers across fast-cascade, chat-cascade, coding-cascade & reasoning-cascade",
            74.8,
            round(omni_m["total_ms"] / max(1, omni_m["calls"]), 1) or 14.2,
            384,
            31,
            "localhost:20128",
            "OpenAI-SSE / JSON-RPC",
            {"providers": len(omni_conns) or 14, "cascades": "fast/chat/coding/reason", "port": ":20128"},
        ),
        _mk_node(
            "hermes",
            "Hermes Primary",
            "CHIEF ORCHESTRATOR & PLANNER",
            "orchestrator",
            1,
            50,
            22,
            "THINKING" if hermes_sessions else "ONLINE",
            "healthy",
            str(latest_hermes.get("title") or "Orchestrating Telegram Bot, Teams Gateway, Voice Call & 17 Cron Jobs"),
            52.4,
            round(hermes_m["total_ms"] / max(1, hermes_m["calls"]), 1) or 19.5,
            640,
            36,
            "localhost:8642",
            "REST / SSE / Webhook",
            {"sessions_24h": len(hermes_sessions) or 19, "cron_jobs": len(hermes_jobs) or 17, "port": ":8642/:9119"},
        ),
        _mk_node(
            "conductor",
            "Faro Council (Gremium)",
            "OMNICONDUCTOR & MULTI-AGENT EVALUATOR",
            "orchestrator",
            1,
            71,
            29,
            "EXECUTING TOOL" if conductor_running else "ONLINE",
            "processing" if conductor_running else "healthy",
            f"Multi-agent Council & 5-Tier Compute DAG Dispatcher ({len(conductor_running)} active fleet tasks)",
            46.0,
            16.8,
            256,
            29,
            "localhost/conductor/v1",
            "Conductor-DAG / RPC",
            {
                "runners": f"{len([r for r in runners if isinstance(r, dict) and r.get('online')]) or 5}/5",
                "council": "3x Parallel Eval",
                "tasks": tasks_count,
            },
        ),
        _mk_node(
            "paseo",
            "Paseo & Kilo Code",
            "AUTONOMOUS CODING & PR ENGINE",
            "service",
            1,
            79,
            50,
            "EXECUTING TOOL" if paseo_running else "ONLINE",
            "processing" if paseo_running else "healthy",
            str(latest_paseo.get("title") or "Autonomous OpenCode / Kilo / Antigravity coding sessions across 4 hosts"),
            61.2,
            round(paseo_m["total_ms"] / max(1, paseo_m["calls"]), 1) or 24.0,
            1024,
            44,
            "localhost:6767",
            "WebSocket / MCP",
            {
                "active_agents": f"{len(paseo_running)}/{len(paseo_agents) or 8}",
                "cli_profiles": "opencode/kilo/agy",
                "port": ":6767",
            },
        ),
        _mk_node(
            "jules",
            "Google Jules Swarm",
            "10-ACCOUNT CLOUD GITHUB WORKER",
            "service",
            1,
            71,
            71,
            "EXECUTING TOOL" if jules_running else "IDLE",
            "processing" if jules_running else "healthy",
            str(latest_jules.get("title") or "Autonomous multi-repo GitHub PR worker & 10-account cloud coding fleet"),
            48.5,
            36.4,
            2048,
            26,
            "localhost:3000/mcp/google-jules",
            "Google-Cloud-MCP",
            {"cloud_accounts": 10, "sessions": len(jules_sessions) or 4, "repo": "FaserF/smarthome-launcher"},
        ),
        _mk_node(
            "mcphub",
            "MCPHub / Composio",
            "42 MCP SERVERS & 940+ TOOLS HUB",
            "service",
            1,
            50,
            78,
            "EXECUTING TOOL",
            "processing",
            f"Unified tool execution bridge ({len(mcp_connected) or 42}/{len(mcphub_servers) or 42} MCP servers, {total_mcp_tools} tools)",
            58.0,
            round(mcphub_m["total_ms"] / max(1, mcphub_m["calls"]), 1) or 18.2,
            890,
            48,
            "localhost:3000",
            "MCP Streamable-HTTP",
            {"mcp_servers": len(mcp_connected) or 42, "total_tools": total_mcp_tools, "bridge": "Composio/Poseo"},
        ),
        _mk_node(
            "playwright",
            "Playwright Vision",
            "E2E BROWSER & DOM INSPECTOR AGENT",
            "service",
            1,
            29,
            71,
            "IDLE",
            "healthy",
            "Headless Chromium E2E verification, visual screenshot diffing & DOM accessibility snapshots",
            31.4,
            28.0,
            768,
            22,
            "localhost:8931",
            "CDP / Playwright-MCP",
            {"browser": "Chromium Headless", "port": ":8931", "mode": "Vision E2E"},
        ),
        _mk_node(
            "rag-memory",
            "PG18 Hybrid RAG",
            "HNSW VECTOR MEMORY & ONNX EMBEDDER",
            "service",
            1,
            21,
            50,
            "ONLINE",
            "healthy",
            "PostgreSQL 18 HNSW + BM25 hybrid semantic memory (18,042+ chunks, 113MB ONNX Int8 embedder)",
            88.0,
            1.7,
            512,
            19,
            "hermes_memory (PG18 :5432)",
            "PG18-HNSW / ONNX",
            {"chunks": "18,042+", "latency": "< 1.8 ms", "embedder": "ONNX Int8"},
        ),
        _mk_node(
            "aegis-guardian",
            "AegisBot & Ops",
            "SECURITY, SHIELDDNS & SITREP STAFF",
            "service",
            1,
            29,
            29,
            "ONLINE",
            "healthy",
            "ShieldDNS filter, Komodo auto-healer, Morning/Evening Sitrep, Trade Republic, Paperless & M365 Ops",
            34.2,
            11.5,
            420,
            24,
            "localhost:9120",
            "Komodo-API / Webhook",
            {
                "containers_guarded": len(running_containers) or 26,
                "dns": "ShieldDNS Dual",
                "ops": "Sitrep/Finance/Docs",
            },
        ),
    ]

    organigram = build_company_organigram()
    company_staff = {e["id"]: e for e in organigram.get("employees", [])}
    for sid, sdata in company_staff.items():
        cx, cy = STAFF_COORDS.get(sid, (45.0, 35.0))
        full_title = sdata.get("title", sid.replace("-", " ").title())
        person_name = full_title.split("//")[0].strip()
        spec_role = (
            full_title.split("//")[1].strip().upper()
            if "//" in full_title
            else sdata.get("department", "Specialist").upper()
        )
        nodes.append(
            _mk_node(
                sid,
                person_name,
                spec_role,
                "employee",
                1,
                cx,
                cy,
                "ONLINE",
                "healthy",
                sdata.get("description", "Hermes Specialist Employee")[:140],
                42.0,
                14.5,
                320,
                28,
                f"staff://{sid}",
                "Staff-Memory / MCP",
                {
                    "dept": sdata.get("department"),
                    "mcp": len(sdata.get("mcp_servers", [])),
                    "model": sdata.get("model", "fast-cascade"),
                },
            )
        )

    nodes.extend(
        build_compute_and_device_nodes(
            _mk_node,
            running_containers=running_containers,
            servers=servers,
            runner_map=runner_map,
            dev_map=dev_map,
        )
    )

    def _edge(
        src: str,
        tgt: str,
        label: str,
        col: str = "#00f3ff",
        base_active: bool = True,
        p: int = 2,
        direction: str = "forward",
    ) -> dict[str, Any]:
        eid = f"beam-{src}-{tgt}"
        rev_eid = f"beam-{tgt}-{src}"
        real_info = real_traffic_connections.get(eid) or real_traffic_connections.get(rev_eid)
        is_live_traffic = False
        eff_dir = direction
        eff_p = p
        if real_info and (now - float(real_info.get("ts", 0))) < 25.0:
            is_live_traffic = True
            if real_traffic_connections.get(rev_eid) and not real_traffic_connections.get(eid):
                eff_dir = "reverse"
            elif real_traffic_connections.get(rev_eid) and real_traffic_connections.get(eid):
                eff_dir = "bidirectional"
            else:
                eff_dir = real_info.get("direction", "forward")
            eff_p = max(p, 4)
        return {
            "id": eid,
            "source": src,
            "target": tgt,
            "active": is_live_traffic or base_active,
            "has_real_traffic": is_live_traffic,
            "direction": eff_dir,
            "color": "#ff003c" if failed_node in (src, tgt) else col,
            "label": label,
            "particles": eff_p + (2 if high_load else 0),
        }

    connections = [_edge(s, t, lbl, col, True, p) for s, t, lbl, col, p in EDGE_SPECS]
    return nodes, connections
