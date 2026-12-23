"""Graph layer builders for infrastructure topology (containers, MCPs, providers, clients, stats)."""

from __future__ import annotations

import time
from collections.abc import Callable
from typing import Any


def build_container_mcp_provider_layers(
    raw: dict[str, Any],
    *,
    seen_nodes: set[str],
    server_nodes_map: dict[str, str],
    add_node: Callable[[dict[str, Any]], None],
    add_edge: Callable[..., None],
) -> None:
    """Populate Layers 3-7 (containers, MCP connectors, AI providers, runners, client devices)."""
    # Layer 3: Docker Stacks & Containers
    for c in raw["containers"]:
        if not isinstance(c, dict):
            continue
        c_name = c.get("name", "unknown")
        cid = f"cont-{c_name}"
        state = str(c.get("state", "running")).lower()
        c_status = "online" if state == "running" else "offline"

        ports = [f":{p['PublicPort']}" for p in c.get("ports", []) if isinstance(p, dict) and p.get("PublicPort")]
        ports_str = " ".join(ports) if ports else (c.get("network_mode") or "")
        srv_name = c.get("server_name") or ""
        srv_node = server_nodes_map.get(c.get("server_id", "")) or server_nodes_map.get(srv_name)
        stats = c.get("stats") or {}

        add_node(
            {
                "id": cid,
                "label": c_name,
                "sublabel": ports_str[:22],
                "category": "container",
                "status": c_status,
                "tier": 2,
                "hostNode": srv_node,
                "metadata": {
                    "image": c.get("image"),
                    "state": c.get("state"),
                    "status": c.get("status"),
                    "server": srv_name,
                    "ports": c.get("ports", []),
                    "networks": c.get("networks", []),
                    "cpu": stats.get("cpu_perc", "0%"),
                    "mem": stats.get("mem_usage", "-"),
                },
            }
        )
        if srv_node:
            add_edge(srv_node, cid, "Hosts", "host", False)

    # Connect Cloudflare Ingress to public-facing containers
    public_containers = {
        "cont-hermes-agent-hub": "hub.example.com",
        "cont-jarvis-hub": "hub.example.com",
        "cont-hermes": "hub.example.com",
        "cont-paseo": "hub.example.com",
        "cont-komodo-core-1": "komodo.tailnet",
        "cont-jellyfin": "localhost",
        "cont-spotube": "hub.example.com",
    }
    for cid, domain in public_containers.items():
        if cid in seen_nodes:
            add_edge("gw-cloudflare", cid, domain, "tunnel", True)

    for hub_id in ("cont-hermes-agent-hub", "cont-jarvis-hub"):
        if hub_id in seen_nodes:
            for target in (
                "cont-hermes",
                "cont-omniroute",
                "cont-paseo",
                "cont-mcphub",
                "cont-komodo-core-1",
                "cont-spotube",
            ):
                if target in seen_nodes:
                    add_edge(hub_id, target, "API / RPC", "rpc", True)

    if "cont-hermes" in seen_nodes:
        if "cont-omniroute" in seen_nodes:
            add_edge("cont-hermes", "cont-omniroute", "LLM Inference", "rpc", True)
        if "cont-mcphub" in seen_nodes:
            add_edge("cont-hermes", "cont-mcphub", "MCP Tool Bridge", "rpc", True)

    # Layer 4: MCP Connectors
    for m in raw["mcphub_servers"]:
        if not isinstance(m, dict):
            continue
        m_name = m.get("name", "mcp")
        mid = f"mcp-{m_name}"
        m_status = "online" if m.get("status") == "connected" else "offline"
        tools_cnt = m.get("tools_count", 0)
        add_node(
            {
                "id": mid,
                "label": f"MCP: {m_name}",
                "sublabel": f"{tools_cnt} Tools ({m.get('status')})",
                "category": "mcp",
                "status": m_status,
                "tier": 3,
                "metadata": {
                    "name": m_name,
                    "status": m.get("status"),
                    "tools_count": tools_cnt,
                    "error": m.get("error"),
                },
            }
        )
        if "cont-mcphub" in seen_nodes:
            add_edge("cont-mcphub", mid, f"{tools_cnt} tools", "mcp", m_status == "online")
        if "home-assistant" in m_name and "runner-ha-paseo" in seen_nodes:
            add_edge(mid, "runner-ha-paseo", "Home Assistant Core", "mcp", True)
        elif "build-worker" in m_name and "node-worker-nb" in seen_nodes:
            add_edge(mid, "node-worker-nb", "SSH / RPC", "mcp", True)
        elif "jules" in m_name and "runner-jules-cloud" in seen_nodes:
            add_edge(mid, "runner-jules-cloud", "Google AI Fleet", "mcp", True)
        elif "spotube" in m_name and "cont-spotube" in seen_nodes:
            add_edge(mid, "cont-spotube", "Spotube Connect WS", "mcp", True)

    # Layer 5: AI Providers & Upstreams from OmniRoute
    active_providers: dict[str, dict[str, Any]] = {}
    for c in raw["omni_conns"]:
        if not isinstance(c, dict) or not c.get("isActive"):
            continue
        prov = str(c.get("provider", "other")).lower()
        bucket = active_providers.setdefault(prov, {"count": 0, "accounts": [], "name": prov.upper()})
        bucket["count"] += 1
        acc_name = c.get("name") or c.get("email") or c.get("id", "")
        if acc_name and len(bucket["accounts"]) < 5:
            bucket["accounts"].append(acc_name)

    for prov, data in active_providers.items():
        pid = f"prov-{prov}"
        cnt = data["count"]
        add_node(
            {
                "id": pid,
                "label": data["name"],
                "sublabel": f"{cnt} Account{'s' if cnt > 1 else ''} Active",
                "category": "provider",
                "status": "online",
                "tier": 4,
                "metadata": {
                    "provider": prov,
                    "active_connections": cnt,
                    "sample_accounts": data["accounts"],
                },
            }
        )
        if "cont-omniroute" in seen_nodes:
            add_edge("cont-omniroute", pid, f"Cascade Routing ({cnt}x)", "ai", True)

    # Layer 6: Conductor Fleet Orchestration
    hub_cid = "cont-hermes-agent-hub" if "cont-hermes-agent-hub" in seen_nodes else "cont-jarvis-hub"
    for runner in raw["runners"]:
        runner_node_id = f"runner-{runner['id']}"
        if runner_node_id in seen_nodes and hub_cid in seen_nodes:
            add_edge(hub_cid, runner_node_id, "Fleet Agent", "rpc", runner["online"])

    # Layer 7: Hermes Client Devices
    for dev in raw.get("devices", []):
        did = dev.get("device_id", "unknown")
        cid = f"client-{did}"
        ws_online = bool(dev.get("ws_connected"))
        last_seen = float(dev.get("last_seen", 0))
        status = "online" if ws_online else ("warning" if (time.time() - last_seen) < 3600 else "offline")
        plat = dev.get("platform", "android")
        ver = dev.get("app_version") or "unknown"
        sub = f"{ver} | {dev.get('network_type', 'net')}"
        if dev.get("battery_pct") is not None:
            sub += f" | {dev.get('battery_pct')}%"
        add_node(
            {
                "id": cid,
                "label": dev.get("name") or f"Hermes {plat.title()}",
                "sublabel": sub,
                "category": "agent",
                "status": status,
                "tier": 1,
                "metadata": {
                    "device_id": did,
                    "platform": plat,
                    "version": ver,
                    "model": dev.get("model"),
                    "tailnet_host": dev.get("tailnet_host"),
                    "battery": dev.get("battery_pct"),
                    "charging": dev.get("charging"),
                    "network": dev.get("network_type"),
                    "wifi": dev.get("wifi_ssid"),
                    "features": dev.get("features", []),
                    "ws_connected": ws_online,
                },
            }
        )
        if "cont-jarvis-hub" in seen_nodes:
            add_edge("cont-jarvis-hub", cid, "WebSocket / Telemetry", "rpc", ws_online)
        if "gw-tailnet" in seen_nodes:
            add_edge("gw-tailnet", cid, "Tailnet", "vpn", False)


def compute_topology_stats(nodes: list[dict[str, Any]], edges: list[dict[str, Any]]) -> dict[str, Any]:
    """Compute summary counts for topology graph nodes and edges."""
    return {
        "total_nodes": len(nodes),
        "total_edges": len(edges),
        "online_nodes": sum(1 for n in nodes if n["status"] == "online"),
        "warning_nodes": sum(1 for n in nodes if n["status"] == "warning"),
        "offline_nodes": sum(1 for n in nodes if n["status"] == "offline"),
        "categories": {
            "hosts": sum(1 for n in nodes if n["category"] in ("host", "cloud")),
            "containers": sum(1 for n in nodes if n["category"] == "container"),
            "mcps": sum(1 for n in nodes if n["category"] == "mcp"),
            "providers": sum(1 for n in nodes if n["category"] == "provider"),
            "gateways": sum(1 for n in nodes if n["category"] == "gateway"),
            "clients": sum(1 for n in nodes if n["category"] == "agent"),
        },
    }
