"""Paseo & Unified Agent Fleet HTTP Routes.

Handles agent listing, status polling, detail viewing, prompt sending,
lifecycle action approval/cancellation, and load-aware cascade dispatching.
"""

from __future__ import annotations

import json
import logging
import re

from aiohttp import web

from .config import OMNIROUTE_ADMIN_KEY, OMNIROUTE_URL, PASEO_DEFAULT_PROVIDER
from .upstream import UpstreamError, upstream
from .users import has_perm

log = logging.getLogger("hub.paseo_routes")
routes = web.RouteTableDef()
SAFE_ID = re.compile(r"^[A-Za-z0-9_.:-]{1,128}$")


def _uid(request: web.Request) -> str:
    from .config import ALLOWED_USER_ID

    return str(request.get("user_id") or ALLOWED_USER_ID.split(",")[0].strip())


def _require_perm(request: web.Request, perm: str) -> None:
    if not has_perm(_uid(request), perm):
        raise web.HTTPForbidden(
            text=json.dumps({"error": f"Access denied: permission '{perm}' required."}),
            content_type="application/json",
        )


def _id(request: web.Request, key: str) -> str:
    value = request.match_info[key]
    if not SAFE_ID.match(value):
        raise web.HTTPBadRequest(text="invalid id")
    return value


def _err(exc: Exception, status: int = 502) -> web.Response:
    log.warning("upstream error: %s", exc)
    return web.json_response({"error": str(exc)}, status=status)


@routes.get("/api/paseo/agents")
async def paseo_agents(request: web.Request):
    if not has_perm(_uid(request), "manage_paseo"):
        return web.json_response({"agents": [], "quotas": {}})
    try:
        from .agents_unified import get_unified_agents_snapshot

        snap = await get_unified_agents_snapshot(include_archived=request.query.get("archived") == "1")
        return web.json_response(snap)
    except Exception as exc:
        log.warning("get_unified_agents_snapshot error: %s", exc)
        return web.json_response({"agents": [], "quotas": {}})


@routes.get("/api/paseo/agents/{aid}")
async def paseo_agent(request: web.Request):
    _require_perm(request, "manage_paseo")
    aid = _id(request, "aid")
    if aid.startswith("cloud_"):
        base = OMNIROUTE_URL.rsplit("/v1", 1)[0]
        ext_id = aid.replace("cloud_", "")
        headers = {"Authorization": f"Bearer {OMNIROUTE_ADMIN_KEY}"} if OMNIROUTE_ADMIN_KEY else {}
        try:
            async with upstream.http.get(f"{base}/api/v1/agents/tasks/{ext_id}", headers=headers) as r:
                if r.status < 400:
                    task_data = await r.json(content_type=None)
                    t = task_data.get("task", task_data) if isinstance(task_data, dict) else {}
                    acts = t.get("activities", []) if isinstance(t, dict) else []
                    act_text = "\n".join(str(a.get("message") or a) for a in acts) if acts else ""
                    if not act_text:
                        act_text = f"CLOUD AGENT TASK [{ext_id.upper()}] — STATUS: {t.get('status', 'running').upper()}\nTitle: {t.get('description') or t.get('title') or aid}"
                    return web.json_response(
                        {
                            "status": t.get("status", "running"),
                            "title": t.get("description") or t.get("title") or aid,
                            "snapshot": t,
                            "activities": acts,
                            "activity": act_text,
                        }
                    )
        except Exception as exc:
            log.warning("OmniRoute cloud agent detail fetch failed: %s", exc)
        from .agents_unified import (
            get_omniroute_cloud_agents,
            get_omniroute_cloud_tasks,
        )

        providers = await get_omniroute_cloud_agents()
        tasks = await get_omniroute_cloud_tasks(limit=10)
        prov = next((p for p in providers if p.get("id") == ext_id), {})
        prov_tasks = [t for t in tasks if t.get("provider_id") == ext_id]
        conn_state = "CONNECTED" if prov.get("connected") else "STANDBY / DISCONNECTED"
        lines = [
            f"=== CLOUD AGENT BRIDGE: {prov.get('name', ext_id.upper())} ===",
            f"Provider ID : {ext_id}",
            f"Uplink      : {conn_state} ({prov.get('latencyMs', 0)} ms)",
            f"Active Tasks: {len(prov_tasks)}",
        ]
        if prov.get("error"):
            lines.append(f"Diagnostic  : {prov.get('error')}")
        if prov_tasks:
            lines.append("\n--- RECENT CLOUD TASKS ---")
            for pt in prov_tasks[:5]:
                lines.append(f"• [{pt.get('status', 'idle')}] {pt.get('title') or pt.get('id')}")
        else:
            lines.append("\nReady for autonomous task dispatch via Chat Composer below.")
        return web.json_response(
            {
                "status": "connected" if prov.get("connected") else "standby",
                "title": f"Cloud Agent: {prov.get('name', ext_id)}",
                "snapshot": prov,
                "activities": prov_tasks,
                "activity": "\n".join(lines),
            }
        )

    try:
        status = await upstream.paseo("get_agent_status", {"agentId": aid})
        activity = await upstream.paseo(
            "get_agent_activity", {"agentId": aid, "limit": int(request.query.get("limit", "25"))}
        )
    except UpstreamError as exc:
        return _err(exc)
    snap = status.get("snapshot", {}) if isinstance(status, dict) else {}
    acts = activity.get("activities", []) if isinstance(activity, dict) else []
    act_lines = []
    for item in acts if isinstance(acts, list) else []:
        if isinstance(item, dict):
            ts = item.get("timestamp") or item.get("createdAt") or ""
            kind = item.get("type") or item.get("role") or "event"
            msg = item.get("text") or item.get("message") or item.get("content") or json.dumps(item)
            act_lines.append(f"[{ts}] ({kind}) {msg}" if ts else f"({kind}) {msg}")
        else:
            act_lines.append(str(item))
    act_str = (
        "\n".join(act_lines)
        if act_lines
        else (
            activity
            if isinstance(activity, str)
            else f"PASEO AGENT [{aid}] — STATUS: {status.get('status', 'idle') if isinstance(status, dict) else 'idle'}\nAwaiting telemetry output…"
        )
    )
    return web.json_response(
        {
            "status": status.get("status") if isinstance(status, dict) else None,
            "title": snap.get("title"),
            "role": snap.get("role"),
            "repo": snap.get("repo"),
            "snapshot": snap,
            "activities": acts,
            "activity": act_str,
        }
    )


@routes.post("/api/paseo/agents/{aid}/prompt")
async def paseo_prompt(request: web.Request):
    _require_perm(request, "manage_paseo")
    aid = _id(request, "aid")
    body = await request.json()
    prompt = str(body.get("prompt", "")).strip()
    if not prompt:
        return web.json_response({"error": "empty prompt"}, status=400)
    if aid.startswith("cloud_"):
        base = OMNIROUTE_URL.rsplit("/v1", 1)[0]
        ext_id = aid.replace("cloud_", "")
        headers = {"Authorization": f"Bearer {OMNIROUTE_ADMIN_KEY}"} if OMNIROUTE_ADMIN_KEY else {}
        try:
            async with upstream.http.post(
                f"{base}/api/v1/agents/tasks/{ext_id}",
                headers=headers,
                json={"action": "message", "message": prompt},
            ) as r:
                res = await r.json(content_type=None)
                return web.json_response({"ok": True, "result": res})
        except Exception as exc:
            return web.json_response({"error": str(exc)}, status=502)

    try:
        res = await upstream.paseo("send_agent_prompt", {"agentId": aid, "prompt": prompt, "background": True})
    except UpstreamError as exc:
        return _err(exc)
    return web.json_response({"ok": True, "result": res})


@routes.post("/api/paseo/agents/{aid}/{action}")
async def paseo_action(request: web.Request):
    _require_perm(request, "manage_paseo")
    aid, action = _id(request, "aid"), request.match_info["action"]
    if aid.startswith("cloud_"):
        base = OMNIROUTE_URL.rsplit("/v1", 1)[0]
        ext_id = aid.replace("cloud_", "")
        headers = {"Authorization": f"Bearer {OMNIROUTE_ADMIN_KEY}"} if OMNIROUTE_ADMIN_KEY else {}
        omni_action = "approve" if action == "approve" else "cancel"
        try:
            async with upstream.http.post(
                f"{base}/api/v1/agents/tasks/{ext_id}", headers=headers, json={"action": omni_action}
            ) as r:
                res = await r.json(content_type=None)
                return web.json_response({"ok": True, "result": res})
        except Exception as exc:
            return web.json_response({"error": str(exc)}, status=502)

    tool = {"cancel": "cancel_agent", "archive": "archive_agent", "approve": "approve_agent"}.get(action)
    if not tool:
        raise web.HTTPBadRequest(text="invalid action")
    try:
        res = await upstream.paseo(tool, {"agentId": aid})
        if action in ("cancel", "archive"):
            # Ensure child subprocesses spawned by this agent are also terminated (awesome-jarvis oversight rule)
            try:
                from .voice_oversight import terminate_agent_subprocesses

                await terminate_agent_subprocesses(aid)
            except Exception as cleanup_exc:
                log.debug("Subprocess cleanup skipped for %s: %s", aid, cleanup_exc)
        return web.json_response({"ok": True, "result": res})
    except UpstreamError as exc:
        return _err(exc)


@routes.post("/api/paseo/agents")
async def paseo_create(request: web.Request):
    _require_perm(request, "manage_paseo")
    body = await request.json()
    prompt = str(body.get("prompt", "")).strip()
    repo = re.sub(r"[^A-Za-z0-9_.-]", "", str(body.get("repo") or "Jarvis"))
    if not prompt:
        return web.json_response({"error": "empty prompt"}, status=400)

    target_mode = str(body.get("target") or "auto").lower()
    from .agents_unified import select_optimal_agent_target

    if target_mode == "auto":
        resolved_target, default_role = await select_optimal_agent_target(prompt, body.get("task_size", "auto"), repo)
    else:
        resolved_target = target_mode
        default_role = "code"

    raw_role = str(body.get("role") or body.get("mode") or default_role).lower()
    if raw_role in ("plan", "planner", "architecture"):
        role = "plan"
        provider = "opencode/omniroute/smart"
    elif raw_role in ("supervisor", "review", "audit"):
        role = "supervisor"
        provider = "opencode/omniroute/smart"
    else:
        role = "code"
        provider = PASEO_DEFAULT_PROVIDER

    if resolved_target == "jules":
        base = OMNIROUTE_URL.rsplit("/v1", 1)[0]
        headers = {"Authorization": f"Bearer {OMNIROUTE_ADMIN_KEY}"} if OMNIROUTE_ADMIN_KEY else {}
        try:
            async with upstream.http.post(
                f"{base}/api/v1/agents/tasks",
                headers=headers,
                json={
                    "providerId": "jules",
                    "description": prompt,
                    "source": {"repository": f"https://github.com/FaserF/{repo}"},
                },
            ) as r:
                res = await r.json(content_type=None)
                return web.json_response({"ok": True, "target": "jules", "result": res})
        except Exception as exc:
            log.warning("Jules spawn error: %s, fallback to local Paseo", exc)
            resolved_target = "oracle"

    args = {
        "title": str(body.get("title") or prompt)[:60],
        "provider": body.get("provider") or provider,
        "initialPrompt": prompt,
        "background": True,
        "settings": {"modeId": role},
        "labels": {"role": role, "repo": repo, "target": resolved_target, "orchestrator": "hermes-agent-hub"},
    }
    try:
        args["workspaceId"] = await _workspace_id(f"/workspace/{repo}", repo)
        res = await upstream.paseo("create_agent", args, timeout=60)
    except UpstreamError as exc:
        return _err(exc)
    return web.json_response({"ok": True, "target": resolved_target, "result": res})


async def _workspace_id(path: str, title: str) -> str:
    data = await upstream.paseo("list_workspaces", {})
    items = data.get("workspaces", data) if isinstance(data, dict) else data
    for w in items if isinstance(items, list) else []:
        if str(w.get("path") or w.get("cwd") or "").rstrip("/") == path:
            return w.get("id") or w.get("workspaceId")
    created = await upstream.paseo("create_workspace", {"isolation": "local", "path": path, "title": title})
    ws = created.get("workspace", created) if isinstance(created, dict) else {}
    return ws.get("id") or ws.get("workspaceId")
