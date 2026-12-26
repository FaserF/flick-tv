"""Universal Cross-Platform Visual Node-Graph Automation Engine (Hybrid Edge + Hub Runtime)."""

from __future__ import annotations

import json
import logging
import os
import time
import uuid
import xml.etree.ElementTree as ET
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import DATA_DIR
from .live_sync import publish_sync_event
from .routines_routes import load_all_routines

log = logging.getLogger("hub.automation_engine")
automation_routes = web.RouteTableDef()

try:
    from defusedxml import ElementTree as _DEFUSED_ET
except ImportError:
    _DEFUSED_ET = None


def _safe_xml_fromstring(xml_text: str) -> ET.Element:
    """Parse XML safely via defusedxml when installed, rejecting DTD/ENTITY declarations."""
    if _DEFUSED_ET is not None:
        return _DEFUSED_ET.fromstring(xml_text)
    upper = xml_text.upper()
    if "<!DOCTYPE" in upper or "<!ENTITY" in upper:
        raise ET.ParseError("XML DTD/ENTITY declarations are prohibited")
    return ET.fromstring(xml_text)

FLOWS_FILE = os.path.join(DATA_DIR, "automation_flows.json")
RUNS_FILE = os.path.join(DATA_DIR, "automation_runs.json")


def _load_runs() -> dict[str, list[dict[str, Any]]]:
    if not os.path.isfile(RUNS_FILE):
        return {}
    try:
        with open(RUNS_FILE, encoding="utf-8") as f:
            data = json.load(f)
            return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _save_run_record(uid: str, run_record: dict[str, Any]) -> None:
    runs_all = _load_runs()
    lst = list(runs_all.get(str(uid), []))
    lst.insert(0, run_record)
    runs_all[str(uid)] = lst[:100]
    os.makedirs(os.path.dirname(RUNS_FILE), exist_ok=True)
    tmp = f"{RUNS_FILE}.tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(runs_all, f, indent=2, ensure_ascii=False)
    os.replace(tmp, RUNS_FILE)


async def _execute_flow_node(node: dict[str, Any], uid: str) -> dict[str, Any]:
    kind = str(node.get("kind") or "action").lower()
    cfg = node.get("config") if isinstance(node.get("config"), dict) else {}
    action = str(node.get("action") or cfg.get("action") or node.get("type") or "").lower()
    params = node.get("params") if isinstance(node.get("params"), dict) else cfg
    label = str(node.get("label") or action or node.get("id") or "step")
    if kind == "trigger":
        return {"node_id": node.get("id"), "label": label, "kind": kind, "status": "triggered"}
    if kind == "condition":
        expected = params.get("equals")
        val = params.get("value")
        passed = (val == expected) if "equals" in params else bool(params.get("result", True))
        return {
            "node_id": node.get("id"),
            "label": label,
            "kind": kind,
            "branch": "true" if passed else "false",
            "status": "evaluated",
        }
    if action in ("notify", "notification", "send_notification"):
        from .notification_router import route_user_notification

        await route_user_notification(
            user_id=uid,
            title=str(params.get("title") or label),
            body=str(params.get("body") or params.get("message") or f"Executed flow step: {label}"),
            category=str(params.get("category") or "automation"),
            priority=int(params.get("priority") or 3),
        )
        return {"node_id": node.get("id"), "label": label, "kind": kind, "status": "completed"}
    if action in ("smarthome_toggle", "ha_call", "device_action", "remote_command"):
        from .smarthome_routes import call_ha_service_safe

        entity = str(params.get("entity_id") or "")
        domain = str(params.get("domain") or (entity.split(".")[0] if "." in entity else "homeassistant"))
        service = str(params.get("service") or "toggle")
        svc_data = params.get("data") if isinstance(params.get("data"), dict) else None
        if entity:
            ok, err = await call_ha_service_safe(domain, service, entity_id=entity, data=svc_data)
            return {
                "node_id": node.get("id"),
                "label": label,
                "kind": kind,
                "status": "completed" if ok else "failed",
                "error": err,
            }
    if action in ("delay", "wait"):
        import asyncio

        sec = min(float(params.get("seconds") or 0.1), 5.0)
        await asyncio.sleep(max(0.0, sec))
        return {"node_id": node.get("id"), "label": label, "kind": kind, "status": "completed"}
    return {"node_id": node.get("id"), "label": label, "kind": kind, "status": "completed"}


async def execute_flow_on_hub(flow: dict[str, Any], uid: str) -> dict[str, Any]:
    """Execute automation flow graph nodes sequentially following true/false branches and record trace."""
    nodes_by_id = {str(n.get("id")): n for n in (flow.get("nodes") or []) if isinstance(n, dict) and n.get("id")}
    edges = [e for e in (flow.get("edges") or []) if isinstance(e, dict)]
    incoming = {str(e.get("to")) for e in edges if e.get("to")}
    queue = [nid for nid in nodes_by_id if nid not in incoming] or list(nodes_by_id.keys())[:1]
    visited: set[str] = set()
    steps: list[dict[str, Any]] = []
    failed = 0
    while queue and len(steps) < 50:
        nid = queue.pop(0)
        if nid in visited or nid not in nodes_by_id:
            continue
        visited.add(nid)
        res = await _execute_flow_node(nodes_by_id[nid], uid)
        steps.append(res)
        if res.get("status") == "failed":
            failed += 1
        branch = res.get("branch")
        for edge in edges:
            if str(edge.get("from")) == nid:
                eb = str(edge.get("branch") or "next").lower()
                if branch and eb in ("true", "false") and eb != branch:
                    continue
                nxt = str(edge.get("to") or "")
                if nxt and nxt not in visited:
                    queue.append(nxt)
    return {
        "run_id": f"run_{uuid.uuid4().hex[:10]}",
        "flow_id": flow.get("flow_id"),
        "name": flow.get("name"),
        "scope": flow.get("scope"),
        "status": "completed" if failed == 0 else "partial",
        "steps_count": len(steps),
        "steps": steps,
        "started_at": time.time(),
        "finished_at": time.time(),
    }


def _load_flows() -> dict[str, dict[str, Any]]:
    if not os.path.isfile(FLOWS_FILE):
        return {}
    try:
        with open(FLOWS_FILE, encoding="utf-8") as f:
            data = json.load(f)
            return data if isinstance(data, dict) else {}
    except (OSError, ValueError) as exc:
        log.warning("Failed reading automation flows: %s", exc)
        return {}


def _save_flows(flows: dict[str, dict[str, Any]]) -> None:
    os.makedirs(os.path.dirname(FLOWS_FILE), exist_ok=True)
    tmp = f"{FLOWS_FILE}.tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(flows, f, indent=2, ensure_ascii=False)
    os.replace(tmp, FLOWS_FILE)


def validate_flow_graph(flow: dict[str, Any]) -> tuple[bool, str]:
    """Validate node/edge schema and prevent dangling references."""
    nodes = flow.get("nodes")
    edges = flow.get("edges")
    if not isinstance(nodes, list) or not nodes:
        return False, "Flow must contain at least one node"
    if not isinstance(edges, list):
        return False, "edges must be a list"
    node_ids = {str(n.get("id") or "") for n in nodes if isinstance(n, dict) and n.get("id")}
    if len(node_ids) != len(nodes):
        return False, "Every node must have a unique id"
    for edge in edges:
        if not isinstance(edge, dict):
            return False, "Invalid edge object"
        src = str(edge.get("from") or edge.get("from_node") or "")
        dst = str(edge.get("to") or edge.get("to_node") or "")
        if src not in node_ids or dst not in node_ids:
            return False, f"Edge references unknown node ({src} -> {dst})"
    return True, ""


def routine_to_flow(routine: dict[str, Any], user_id: str) -> dict[str, Any]:
    """Convert a legacy Teach-Once routine into a visual Node-Graph flow."""
    rid = str(routine.get("playbook_id") or routine.get("routine_id") or uuid.uuid4().hex[:8])
    steps = list(routine.get("stage2_continuation") or routine.get("steps") or [])
    nodes: list[dict[str, Any]] = [
        {
            "id": "n_trigger",
            "kind": "trigger",
            "type": "manual_or_prompt",
            "label": str(routine.get("trigger_pattern") or routine.get("name") or "Trigger"),
            "position": {"x": 80, "y": 140},
            "config": {"stage1": routine.get("stage1_action", "")},
        }
    ]
    edges: list[dict[str, Any]] = []
    prev_id = "n_trigger"
    for idx, step in enumerate(steps[:8]):
        nid = f"n_act_{idx + 1}"
        nodes.append(
            {
                "id": nid,
                "kind": "action",
                "type": "hub_step",
                "label": str(step)[:80],
                "position": {"x": 320 + idx * 220, "y": 140},
                "config": {"command": str(step)},
            }
        )
        edges.append({"from": prev_id, "to": nid, "branch": "default"})
        prev_id = nid

    return {
        "flow_id": f"flow_{rid}",
        "user_id": str(user_id),
        "name": str(routine.get("name") or rid),
        "scope": "hybrid",
        "enabled": bool(routine.get("autonomous", True)),
        "target_platforms": ["android", "windows", "web"],
        "nodes": nodes,
        "edges": edges,
        "updated_at": float(routine.get("updated_at") or time.time()),
    }


def automation_xml_to_flow(xml_text: str, user_id: str, name: str = "Imported Automation Profile") -> dict[str, Any]:
    """Parse Android Automation XML into a universal cross-platform Node-Graph flow."""
    root = _safe_xml_fromstring(xml_text)
    prof_name = root.findtext(".//Profile/nme") or root.findtext(".//Task/nme") or name
    actions = [el.text for el in root.findall(".//Action/Str") if el.text]
    nodes: list[dict[str, Any]] = [
        {
            "id": "n_trigger",
            "kind": "trigger",
            "type": "edge_state",
            "label": f"Trigger: {prof_name}",
            "position": {"x": 80, "y": 120},
            "config": {"source": "automation_import"},
        }
    ]
    edges: list[dict[str, Any]] = []
    prev = "n_trigger"
    if not actions:
        actions = ["sync_device_state"]
    for idx, act in enumerate(actions[:6]):
        nid = f"n_edge_{idx + 1}"
        nodes.append(
            {
                "id": nid,
                "kind": "action",
                "type": "device_action",
                "label": act[:80],
                "position": {"x": 320 + idx * 220, "y": 120},
                "config": {"raw_arg": act},
            }
        )
        edges.append({"from": prev, "to": nid, "branch": "default"})
        prev = nid
    return {
        "flow_id": f"flow_automation_{uuid.uuid4().hex[:8]}",
        "user_id": str(user_id),
        "name": prof_name[:100],
        "scope": "edge",
        "enabled": True,
        "target_platforms": ["android", "windows"],
        "nodes": nodes,
        "edges": edges,
        "updated_at": time.time(),
    }


@automation_routes.get("/api/v1/automations/flows")
async def api_list_flows(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    stored = _load_flows()
    user_flows = [f for f in stored.values() if str(f.get("user_id")) == str(uid)]
    if not user_flows:
        for r in load_all_routines():
            conv = routine_to_flow(r, uid)
            stored[conv["flow_id"]] = conv
            user_flows.append(conv)
        _save_flows(stored)
    return web.json_response({"ok": True, "flows": user_flows})


@automation_routes.post("/api/v1/automations/flows")
async def api_save_flow(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)

    ok, err = validate_flow_graph(body)
    if not ok:
        return web.json_response({"error": err}, status=400)

    fid = str(body.get("flow_id") or f"flow_{uuid.uuid4().hex[:10]}")
    stored = _load_flows()
    existing = stored.get(fid)
    if existing and str(existing.get("user_id")) != str(uid):
        return web.json_response({"error": "forbidden"}, status=403)

    flow = {
        "flow_id": fid,
        "user_id": str(uid),
        "name": str(body.get("name") or "Automation Flow")[:120],
        "scope": str(body.get("scope") or "hybrid"),
        "enabled": bool(body.get("enabled", True)),
        "target_platforms": list(body.get("target_platforms") or ["android", "windows", "web"]),
        "nodes": body["nodes"],
        "edges": body["edges"],
        "updated_at": time.time(),
    }
    stored[fid] = flow
    _save_flows(stored)
    await publish_sync_event(uid, "automation.flow_updated", flow)
    return web.json_response({"ok": True, "flow": flow})


@automation_routes.post("/api/v1/automations/flows/{fid}/run")
async def api_run_flow(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    fid = request.match_info["fid"]
    stored = _load_flows()
    flow = stored.get(fid)
    if not flow or str(flow.get("user_id")) != str(uid):
        return web.json_response({"error": "flow not found"}, status=404)

    run_record = await execute_flow_on_hub(flow, uid)
    _save_run_record(uid, run_record)
    await publish_sync_event(uid, "automation.execution", run_record)
    return web.json_response({"ok": True, "run": run_record})


@automation_routes.delete("/api/v1/automations/flows/{fid}")
async def api_delete_flow(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    fid = request.match_info["fid"]
    stored = _load_flows()
    flow = stored.get(fid)
    if not flow or str(flow.get("user_id")) != str(uid):
        return web.json_response({"error": "flow not found"}, status=404)
    del stored[fid]
    _save_flows(stored)
    await publish_sync_event(uid, "automation.flow_deleted", {"flow_id": fid})
    return web.json_response({"ok": True, "deleted": fid})


@automation_routes.get("/api/v1/automations/runs")
async def api_list_flow_runs(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    fid = str(request.query.get("flow_id") or "").strip()
    runs = list(_load_runs().get(str(uid), []))
    if fid:
        runs = [r for r in runs if str(r.get("flow_id") or "") == fid]
    return web.json_response({"ok": True, "runs": runs[:50]})


@automation_routes.post("/api/v1/automations/import-automation")
async def api_import_automation(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    xml_text = str(body.get("xml") or "").strip()
    if not xml_text:
        return web.json_response({"error": "xml required"}, status=400)
    try:
        flow = automation_xml_to_flow(xml_text, uid, name=str(body.get("name") or "Imported Automation Profile"))
    except (ET.ParseError, ValueError) as exc:
        return web.json_response({"error": f"Invalid Automation XML: {exc}"}, status=400)

    stored = _load_flows()
    stored[flow["flow_id"]] = flow
    _save_flows(stored)
    await publish_sync_event(uid, "automation.flow_updated", flow)
    return web.json_response({"ok": True, "flow": flow})
