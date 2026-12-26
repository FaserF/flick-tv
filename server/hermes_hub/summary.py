"""Smart overview: collect recent activity and summarize via OmniRoute (cached)."""

import asyncio
import logging
import time
from datetime import datetime

from .config import SUMMARY_MODEL, SUMMARY_TTL
from .upstream import upstream

log = logging.getLogger("hub.summary")
_cache: dict = {"ts": 0.0, "data": None}
_lock = asyncio.Lock()

SYSTEM = (
    "You are Hermes' operations analyst. Summarize the recent activity of Owner's AI agent platform "
    "(Hermes sessions, cron jobs, Paseo coding agents, Docker containers) in GERMAN. "
    "Output Markdown: one bold headline sentence with the overall state, then max 6 short bullets "
    "(most important first: failures, finished coding work/PRs, running work, notable Hermes conversations), "
    "then one line '➡️ Empfehlung:' with the single most useful next action. No filler, max 120 words."
)


def _ago(ts) -> str:
    try:
        if isinstance(ts, str):
            ts = datetime.fromisoformat(ts.replace("Z", "+00:00")).timestamp()
        diff = int(time.time() - float(ts))
    except (TypeError, ValueError):
        return "?"
    if diff < 3600:
        return f"vor {diff // 60} min"
    if diff < 86400:
        return f"vor {diff // 3600} h"
    return f"vor {diff // 86400} d"


async def collect_activity() -> dict:
    """Gather raw activity from all sources in parallel (errors are tolerated per source)."""

    async def safe(coro, default):
        try:
            return await coro
        except Exception as exc:
            log.warning("activity source failed: %s", exc)
            return default

    from .mobile_link import get_all_devices

    sessions, jobs, agents, containers = await asyncio.gather(
        safe(upstream.hermes("GET", "/api/sessions?limit=25"), {}),
        safe(upstream.hermes("GET", "/api/jobs"), {}),
        safe(upstream.paseo("list_agents", {"limit": 20}), {}),
        safe(upstream.komodo("ListAllContainers"), []),
    )
    devices = get_all_devices()
    day = time.time() - 86400
    sess = [s for s in sessions.get("data", []) if (s.get("last_active") or 0) >= day and s.get("source") != "cron"]
    return {
        "sessions": sess,
        "jobs": jobs.get("jobs", []),
        "agents": agents.get("agents", []) if isinstance(agents, dict) else [],
        "containers": containers if isinstance(containers, list) else [],
        "devices": devices,
    }


def _digest(act: dict) -> str:
    lines = ["## Hermes sessions (24h)"]
    for s in act["sessions"][:15]:
        lines.append(
            f"- [{s.get('source')}] {s.get('title') or s.get('preview') or s.get('id')} "
            f"({s.get('message_count')} msgs, {s.get('tool_call_count')} tools, {_ago(s.get('last_active'))})"
        )
    lines.append("## Cron jobs")
    for j in act["jobs"]:
        err = j.get("last_error") or ""
        lines.append(
            f"- {j.get('name')} [{j.get('state')}] last={j.get('last_status')} "
            f"{_ago(j.get('last_run_at')) if j.get('last_run_at') else 'never'} {err[:120]}"
        )
    lines.append("## Paseo coding agents")
    for a in act["agents"]:
        lines.append(
            f"- {a.get('title')} status={a.get('status')} attention={a.get('attentionReason')} "
            f"repo={a.get('cwd')} updated {_ago(a.get('updatedAt'))}"
        )
    bad = [f"{c.get('name')}={c.get('state')}" for c in act["containers"] if str(c.get("state")).lower() != "running"]
    lines.append(
        f"## Containers: {len(act['containers']) - len(bad)}/{len(act['containers'])} running; problems: {', '.join(bad) or 'none'}"
    )
    lines.append("## Hermes Devices / Clients")
    for d in act.get("devices", []):
        avail = (
            "ONLINE"
            if d.get("ws_connected")
            else ("RECENT" if (time.time() - float(d.get("last_seen", 0))) < 3600 else "STANDBY")
        )
        ver = d.get("app_version") or "unknown"
        lines.append(
            f"- {d.get('name', d.get('device_id'))} [{avail}] ver={ver} plat={d.get('platform')} bat={d.get('battery_pct')}%"
        )
    return "\n".join(lines)


async def get_summary(force: bool = False, user_id: str = "") -> dict:
    from .config import ALLOWED_USER_ID
    from .users import build_dynamic_context, get_user_profile

    default_uid = (ALLOWED_USER_ID.split(",")[0].strip() if ALLOWED_USER_ID else "") or "owner"
    profile = get_user_profile(user_id or default_uid)
    perms = profile["permissions"]
    role = profile["role"]

    async with _lock:
        if not force and _cache["data"] and time.time() - _cache["ts"] < SUMMARY_TTL:
            cached = _cache["data"]
            act = cached.get("_raw_act") or await collect_activity()
        else:
            act = await collect_activity()
            digest = _digest(act)
            try:
                text = await upstream.llm(SUMMARY_MODEL, SYSTEM, digest)
            except Exception as exc:
                log.warning("summary LLM failed: %s", exc)
                text = f"⚠️ Summary not available ({exc}).\n\n```\n{digest[:1500]}\n```"
            bad = [c for c in act["containers"] if str(c.get("state")).lower() != "running"]
            cached = {
                "summary": text,
                "generated_at": time.time(),
                "stats": {
                    "hermes_sessions_24h": len(act["sessions"]),
                    "cron_jobs": len([j for j in act["jobs"] if j.get("enabled", True)]),
                    "cron_failing": len([j for j in act["jobs"] if j.get("last_error")]),
                    "paseo_agents": len(act["agents"]),
                    "paseo_running": len([a for a in act["agents"] if a.get("status") in ("running", "initializing")]),
                    "containers": len(act["containers"]),
                    "containers_down": len(bad),
                    "devices_count": len(act.get("devices", [])),
                    "devices_online": len([d for d in act.get("devices", []) if d.get("ws_connected")]),
                },
                "_raw_act": act,
            }
            _cache.update(ts=time.time(), data=cached)

    ha_status = {}
    autopilot_info = {}
    try:
        from .autopilot import get_autopilot_snapshot
        from .suggestions import query_live_ha_context

        ha_status = await query_live_ha_context()
        autopilot_info = await get_autopilot_snapshot()
    except Exception as exc:
        log.debug("Summary HA/Autopilot context query skipped: %s", exc)

    dyn = build_dynamic_context(
        user_id=profile["id"],
        stats=cached["stats"],
        sessions=act["sessions"],
        jobs=act["jobs"],
        agents=act["agents"],
        containers=act["containers"],
        ha_status=ha_status,
    )
    summary_text = cached["summary"]
    if not perms["view_telemetry"]:
        summary_text = (
            f"**Welcome to Hermes Agent Hub, {profile['first_name']} ({profile['role_title']})**\n\n"
            f"- Your personal AI assistant and voice call (`CALL`) are ready.\n"
            f"- Role `{role.upper()}`: System internals, container management, and other user chats are restricted."
        )
    return {
        "summary": summary_text,
        "generated_at": cached["generated_at"],
        "devices": act.get("devices", []),
        "stats": cached["stats"]
        if perms["view_telemetry"]
        else {
            "hermes_sessions_24h": len(dyn.get("priorities", [])),
            "cron_jobs": 0,
            "cron_failing": 0,
            "paseo_agents": 0,
            "paseo_running": 0,
            "containers": 0,
            "containers_down": 0,
            "devices_count": len(act.get("devices", [])),
            "devices_online": len([d for d in act.get("devices", []) if d.get("ws_connected")]),
        },
        "context": dyn,
        "autopilot": autopilot_info,
    }
