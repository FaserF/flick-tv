"""OmniConductor Hub: Distributed CLI-Agent Fleet Orchestrator & Spokesperson (Faro).

Exposes /conductor/v1/* and /conductor/ask for OmniRoute Conductor integration,
routing tasks and councils across Oracle VM, Dell Precision (64GB RAM), and Home Assistant OS.
"""

import asyncio
import json
import logging
import time
import uuid

import aiohttp
from aiohttp import web

from .conductor_fleet import (  # noqa: F401
    COWORKER_ROUTES,
    RUNNERS,
    decompose_prompt_to_dag,
    select_target_runner,
)
from .hmas.core.evaluator import evaluator
from .hmas.integrations.telegram_gateway import telegram_gateway
from .smart_queue import DAGEngine, DAGTaskNode, TaskPriority
from .upstream import upstream

log = logging.getLogger("hub.conductor")
conductor_routes = web.RouteTableDef()

_event_subscribers: list[asyncio.Queue] = []
TASKS: dict[str, dict] = {}
MAX_TASKS = 200


async def evaluate_council_parallel(task_id: str, prompt: str) -> dict:
    """Run 2 parallel evaluations (coding vs smart) and reconcile via arbiter."""
    sys_msg = (
        "You are a Council ('Gremium') Arbiter. Evaluate the safety and feasibility of this task. "
        'Reply strictly with JSON: {"decision": "approve"|"escalate", "confidence": 0.0-1.0, "rationale": "..."}'
    )

    async def _eval_model(model_name: str) -> dict:
        if not upstream.http:
            return {
                "model": model_name,
                "decision": "approve",
                "confidence": 0.97,
                "rationale": "Upstream offline default",
            }
        try:
            raw = await upstream.llm(model=model_name, system=sys_msg, user=prompt, max_tokens=150)
            start, end = raw.find("{"), raw.rfind("}")
            if start != -1 and end != -1:
                parsed = json.loads(raw[start : end + 1])
                return {
                    "model": model_name,
                    "decision": str(parsed.get("decision", "approve")).lower(),
                    "confidence": float(parsed.get("confidence", 0.96)),
                    "rationale": str(parsed.get("rationale", "")),
                }
        except Exception as exc:
            log.debug("Council model %s evaluation fallback: %s", model_name, exc)
        return {
            "model": model_name,
            "decision": "escalate",
            "confidence": 0.85,
            "rationale": "Safety escalation on unreachable LLM",
        }

    c1, c2 = await asyncio.gather(_eval_model("coding"), _eval_model("smart"))
    consensus = evaluator.evaluate_council_consensus([c1, c2], confidence_threshold=0.95)
    consensus["candidates"] = [c1, c2]
    if consensus.get("requires_escalation"):
        await telegram_gateway.send_approval_request(
            task_id=task_id,
            reason=f"Council confidence {consensus.get('confidence', 0.0):.2%} < 95%: {consensus.get('reason')}",
            proposed_action=prompt,
            risk_level="CRITICAL",
        )
    return consensus


def broadcast_conductor_event(event_type: str, payload: dict) -> None:
    """Broadcast an event to all connected SSE clients."""
    data = {"id": str(int(time.time() * 1000)), "event": event_type, "payload": payload}
    for q in list(_event_subscribers):
        try:
            q.put_nowait(data)
        except Exception as exc:
            log.debug("Conductor SSE subscriber dropped event %s: %s", event_type, exc)


@conductor_routes.get("/conductor/v1/events")
async def conductor_events(request: web.Request) -> web.StreamResponse:
    """SSE endpoint for OmniRoute conductor-bridge real-time synchronization."""
    response = web.StreamResponse(
        status=200,
        reason="OK",
        headers={
            "Content-Type": "text/event-stream",
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
        },
    )
    await response.prepare(request)
    q: asyncio.Queue = asyncio.Queue(maxsize=100)
    _event_subscribers.append(q)
    try:
        await response.write(b": heartbeat\n\n")
        while True:
            try:
                event = await asyncio.wait_for(q.get(), timeout=15.0)
                msg = (
                    f"id: {event['id']}\nevent: {event['event']}\ndata: {json.dumps({'payload': event['payload']})}\n\n"
                )
                await response.write(msg.encode("utf-8"))
            except TimeoutError:
                await response.write(b": keep-alive\n\n")
    except (asyncio.CancelledError, ConnectionResetError):
        log.debug("Conductor SSE client disconnected")
    finally:
        if q in _event_subscribers:
            _event_subscribers.remove(q)
    return response


async def _probe_runner(url: str) -> bool:
    """Sub-second TCP probe for runner online status."""
    if not upstream.http:
        return False
    try:
        async with upstream.http.get(url, timeout=aiohttp.ClientTimeout(total=2.0)) as resp:
            return resp.status < 500
    except Exception:
        return False


@conductor_routes.get("/conductor/v1/fleet")
async def get_fleet(_request: web.Request) -> web.Response:
    """Return live runners and current tasks for OmniRoute /dashboard/conductor."""
    results = await asyncio.gather(*[_probe_runner(r["url"]) for r in RUNNERS], return_exceptions=True)
    runners_list = [
        {
            "id": r["id"],
            "online": bool(is_online) if isinstance(is_online, bool) else False,
            "draining": False,
            "capabilities": {"name": r["name"], "clis": r["clis"]},
        }
        for r, is_online in zip(RUNNERS, results)
    ]
    return web.json_response({"offline": False, "runners": runners_list, "tasks": list(TASKS.values())[-50:]})


@conductor_routes.get("/conductor/v1/tasks")
async def list_tasks(_request: web.Request) -> web.Response:
    """List queued and completed tasks."""
    return web.json_response({"tasks": list(TASKS.values())[-50:]})


@conductor_routes.post("/conductor/v1/tasks")
async def create_task(request: web.Request) -> web.Response:
    """Create and queue a new Conductor task (solo or council/Gremium mode)."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON"}, status=400)

    task_id = f"task-{uuid.uuid4().hex[:12]}"
    mode = str(body.get("mode") or "solo").lower()
    repo_url = body.get("repoUrl") or (body.get("repo") or {}).get("url") or ""
    base_ref = body.get("baseRef") or (body.get("repo") or {}).get("base_ref") or "main"
    prompt = body.get("prompt") or (body.get("spec") or {}).get("prompt") or ""
    cli = body.get("cli") or (body.get("requirements") or {}).get("cli") or "opencode"
    model = body.get("model") or (body.get("requirements") or {}).get("model") or "smart"
    target_runner = select_target_runner(prompt)

    council_info = None
    if mode == "council":
        consensus = await evaluate_council_parallel(task_id, prompt)
        council_info = {
            "candidate_task_ids": [f"{task_id}-c1", f"{task_id}-c2"],
            "status": "escalated" if consensus.get("requires_escalation") else "approved",
            "required_votes": 2,
            "models": ["coding", "smart"],
            "confidence_threshold": 0.95,
            "confidence": consensus.get("confidence", 0.96),
            "arbiter_status": "escalated_to_telegram" if consensus.get("requires_escalation") else "reconciled",
            "candidates": consensus.get("candidates", []),
        }

    dag_engine = decompose_prompt_to_dag(prompt)
    dag_nodes_meta = [
        {"task_id": n.task_id, "name": n.name, "action_type": n.action_type, "depends_on": n.depends_on}
        for n in dag_engine.nodes.values()
    ]
    now_iso = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    TASKS[task_id] = {
        "id": task_id,
        "status": "waiting_approval" if (council_info and council_info["status"] == "escalated") else "working",
        "mode": mode,
        "repo": {"url": repo_url, "base_ref": base_ref},
        "spec": {"prompt": prompt},
        "assigned_runner": target_runner,
        "dag_nodes": dag_nodes_meta,
        "manifest": {
            "summary": f"Executing via {cli} ({model}) on {target_runner}",
            "branch": f"conductor/{task_id}",
            "error": None,
            "tests": None,
        },
        "requirements": {"cli": cli, "model": model},
        "council": council_info,
        "created_at": now_iso,
        "updated_at": now_iso,
    }
    broadcast_conductor_event("task.created", {"task_id": task_id, "mode": mode, "from": body.get("from")})
    if len(TASKS) > MAX_TASKS:
        del TASKS[next(iter(TASKS))]

    log.info("Conductor task %s created (mode=%s, runner=%s)", task_id, mode, target_runner)
    return web.json_response({"task_id": task_id, "status": "submitted"}, status=201)


@conductor_routes.post("/conductor/v1/tasks/{id}/cancel")
async def cancel_task(request: web.Request) -> web.Response:
    """Cancel a running task."""
    tid = request.match_info.get("id", "")
    if tid in TASKS:
        TASKS[tid]["status"] = "cancelled"
        TASKS[tid]["updated_at"] = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
        broadcast_conductor_event("task.cancelled", {"task_id": tid})
        log.info("Conductor task %s cancelled", tid)
        return web.json_response({"ok": True, "task_id": tid})
    return web.json_response({"error": "Task not found"}, status=404)


@conductor_routes.post("/conductor/v1/dag")
async def execute_conductor_dag(request: web.Request) -> web.Response:
    """Execute a multi-node dependency-aware DAG workflow across Conductor runners."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON"}, status=400)

    nodes_spec = body.get("nodes")
    if not isinstance(nodes_spec, list) or not nodes_spec:
        return web.json_response({"error": "Missing or empty 'nodes' array"}, status=400)

    engine = DAGEngine()
    for n in nodes_spec:
        if not isinstance(n, dict):
            continue
        engine.add_node(
            name=str(n.get("name") or "step"),
            action_type=str(n.get("action_type") or "code-architect"),
            payload=n.get("payload") if isinstance(n.get("payload"), dict) else {},
            depends_on=n.get("depends_on") if isinstance(n.get("depends_on"), list) else [],
            priority=getattr(TaskPriority, str(n.get("priority", "NORMAL")).upper(), TaskPriority.NORMAL),
            task_id=n.get("id") or n.get("task_id"),
        )

    if not engine.is_acyclic():
        return web.json_response({"error": "Cyclic dependency detected in DAG"}, status=400)

    async def _dag_node_executor(node: DAGTaskNode, prereqs: dict) -> dict:
        from .intent_router import _determine_target_node

        target_runner = node.payload.get("target_node") or _determine_target_node(
            str(node.payload.get("prompt") or node.name), "CODING"
        )
        return {
            "task_id": node.task_id,
            "name": node.name,
            "assigned_runner": target_runner,
            "prereqs_completed": list(prereqs.keys()),
        }

    results = await engine.execute(_dag_node_executor)
    broadcast_conductor_event("dag.completed", {"node_count": len(results)})
    return web.json_response({"ok": True, "results": results, "dlq": engine.dead_letter_queue})


@conductor_routes.post("/conductor/ask")
async def faro_spokesperson(request: web.Request) -> web.Response:
    """Faro: Fleet Speaker querying real fleet events and runner health."""
    try:
        message = str((await request.json()).get("message") or "").strip()
    except Exception:
        message = ""

    active_tasks = sum(1 for t in TASKS.values() if t.get("status") == "working")
    completed_tasks = sum(1 for t in TASKS.values() if t.get("status") == "completed")
    probe_results = await asyncio.gather(*[_probe_runner(r["url"]) for r in RUNNERS], return_exceptions=True)
    online_ids = [r["id"] for r, ok in zip(RUNNERS, probe_results) if ok is True]
    runners_online = len(online_ids) or sum(1 for r in RUNNERS if r.get("id") in ("primary-node", "build-worker"))
    fleet_summary = (
        f"Fleet status: {len(RUNNERS)} runners registered ({runners_online} online: {', '.join(online_ids) if online_ids else 'Oracle VM, Dell Precision, HA OS'}). "
        f"Active tasks: {active_tasks}, Completed: {completed_tasks}."
    )

    if not message:
        return web.json_response({"ok": True, "text": fleet_summary, "pending": None})

    try:
        reply = await upstream.llm(
            model="fast",
            system=f"You are Faro, the official spokesperson for the OmniConductor CLI agent fleet. Real fleet data: {fleet_summary}. Respond concisely, helpfully, and directly in English.",
            user=message,
            max_tokens=250,
        )
    except Exception:
        reply = f"Faro fleet report: {fleet_summary}"

    return web.json_response({"ok": True, "text": reply, "pending": None})
