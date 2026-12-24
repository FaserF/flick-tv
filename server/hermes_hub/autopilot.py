"""Unified 360° Personal Life, Multi-Interface, Vector RAG & Passive Income Autopilot Engine (October 2026)."""

from __future__ import annotations

import logging
import os
import time
from datetime import datetime
from typing import Any
from zoneinfo import ZoneInfo

from aiohttp import web

from .autopilot_snapshots import (  # noqa: F401
    HA_CUSTOM_INTEGRATIONS,
    MCPHUB_DOMAIN_SERVERS,
    SHORTS_STATE_CANDIDATES,
    _load_github_and_coding_snapshot,
    _load_mail_and_office_snapshot,
    _load_passive_income_snapshot,
    _load_vector_rag_snapshot,
    _read_json_candidates,
)
from .company import build_company_organigram
from .hmas.memory.engine import memory_engine
from .hmas.routes import get_hmas_instances
from .mobile_link import get_all_devices
from .suggestions import query_live_ha_context

log = logging.getLogger("hub.autopilot")
autopilot_routes = web.RouteTableDef()
_AUTOPILOT_MODE_STATE: dict[str, Any] = {"mode": "active", "updated_at": 0.0}


async def get_autopilot_snapshot() -> dict[str, Any]:
    """Build the comprehensive 360-degree Personal Life, Multi-Interface, Passive Income & Vector Autopilot status."""
    try:
        now_dt = datetime.now(ZoneInfo("Europe/Berlin"))
    except Exception:
        now_dt = datetime.now()

    ha_ctx = await query_live_ha_context()
    devices = get_all_devices()
    organigram = build_company_organigram()
    ceo, hmas_loop = get_hmas_instances()
    passive_income = _load_passive_income_snapshot()
    mail_office = _load_mail_and_office_snapshot()
    github_coding = _load_github_and_coding_snapshot()
    vector_rag = _load_vector_rag_snapshot()

    employees = organigram.get("employees", [])
    recommendations: list[dict[str, str]] = []

    pending_yt = passive_income["youtube_shorts_factory"]["pending_approval_count"]
    if pending_yt > 0:
        recommendations.append(
            {
                "category": "passive_income",
                "title": f"{pending_yt} YouTube Short(s) awaiting Telegram 1-tap release",
                "action_prompt": "Show pending YouTube Shorts in pipeline and review viral hook scores.",
            }
        )

    pending_shop = passive_income.get("gumroad_digital_studio", {}).get("pending_review_count", 0)
    if pending_shop > 0:
        recommendations.append(
            {
                "category": "passive_income",
                "title": f"{pending_shop} Digital Shop Draft(s) awaiting review & release",
                "action_prompt": "Inspect and publish pending digital downloads in Atelier Nordlicht Gumroad Studio.",
            }
        )
    else:
        recommendations.append(
            {
                "category": "passive_income",
                "title": "SentinelTrader, Affiliate Factory & Yield Arbitrage active",
                "action_prompt": "Gib mir ein Update zu meinem passiven Einkommen (Trading 212, Alpaca, Zins-/Abo-Arbitrage & YouTube Shorts).",
            }
        )

    if mail_office["pending_reply_drafts_count"] > 0:
        recommendations.append(
            {
                "category": "mail_office",
                "title": f"{mail_office['pending_reply_drafts_count']} E-Mail Antwort-Entwürfe zur Freigabe bereit",
                "action_prompt": "Zeige mir die offenen E-Mail-Entwürfe aus M365, Gmail und Yahoo.",
            }
        )

    if 6 <= now_dt.hour <= 10 or 15 <= now_dt.hour <= 19:
        commute_label = os.getenv("COMMUTE_ROUTE_LABEL", "Local Transit & Weather")
        recommendations.append(
            {
                "category": "commute_mobility",
                "title": f"Commute Check: {commute_label}",
                "action_prompt": "Check upcoming local transit departures and current weather forecast.",
            }
        )

    recommendations.append(
        {
            "category": "github_and_ha",
            "title": "GitHub Repos, AGY Fleet & HA Custom Integrations monitored",
            "action_prompt": "Check status of configured GitHub repositories, fleet workers, and Home Assistant integrations.",
        }
    )

    return {
        "ok": True,
        "timestamp": time.time(),
        "berlin_time": now_dt.strftime("%Y-%m-%d %H:%M:%S"),
        "goal_alignment": {
            "mission": "Autonomous Hermes Coworker: Life Simplification, Full Automation, Passive Income & 360° Personalization",
            "status": "ACTIVE_AUTOPILOT",
            "staff_count": len(employees),
            "hmas_departments": len(ceo.department_heads),
            "hmas_heartbeat_running": bool(hmas_loop.is_running),
            "mcphub_domain_groups": len(MCPHUB_DOMAIN_SERVERS),
            "ha_custom_integrations_count": len(HA_CUSTOM_INTEGRATIONS),
        },
        "passive_income": passive_income,
        "mail_and_office": mail_office,
        "github_and_coding": github_coding,
        "personal_life": {
            "commute_route": os.getenv("COMMUTE_ROUTE_LABEL", "Configured Transit Route"),
            "smart_home": ha_ctx,
            "ha_custom_integrations": list(HA_CUSTOM_INTEGRATIONS),
            "appliances_monitored": [
                "Air Fryer (configured sensor)",
                "Washing Machine (configured sensor)",
                "Rice Cooker (configured sensor)",
                "Home Power Meter (configured sensor)",
            ],
            "connected_devices": len(devices),
            "devices": devices[:6],
        },
        "vector_intelligence": vector_rag,
        "digital_twin_personalization": {
            "learned_preferences": memory_engine.get_relevant_preferences(),
            "predicted_habits_now": memory_engine.predict_next_habits(now_dt.hour, now_dt.weekday()),
            "cross_domain_synergies": memory_engine.synthesize_cross_domain_synergies(ha_ctx),
            "episodic_lessons": memory_engine.get_past_failures_or_lessons(),
        },
        "mcphub_ecosystem": MCPHUB_DOMAIN_SERVERS,
        "recommendations": recommendations,
    }


@autopilot_routes.get("/api/autopilot/status")
@autopilot_routes.get("/api/v1/autopilot/status")
async def autopilot_status(_request: web.Request) -> web.Response:
    """Return the unified 360-degree Life, Multi-Interface, Vector RAG & Passive Income Autopilot telemetry."""
    return web.json_response(await get_autopilot_snapshot())


@autopilot_routes.get("/api/autopilot/badge")
@autopilot_routes.get("/api/v1/autopilot/badge")
async def autopilot_badge(_request: web.Request) -> web.Response:
    """Return compact AutopilotStatusBadge JSON matching the unified notify-core contract."""
    snap = await get_autopilot_snapshot()
    pending = (
        int(snap.get("passive_income", {}).get("youtube_shorts_factory", {}).get("pending_approval_count", 0))
        + int(snap.get("passive_income", {}).get("gumroad_digital_studio", {}).get("pending_review_count", 0))
        + int(snap.get("mail_and_office", {}).get("pending_reply_drafts_count", 0))
    )
    mode = str(_AUTOPILOT_MODE_STATE.get("mode") or "active")
    active = mode == "active"
    return web.json_response(
        {
            "ok": True,
            "mode": mode,
            "label": "Autopilot" if active else f"Autopilot ({mode})",
            "active": active,
            "pending_approvals": pending,
            "summary": f"{pending} Freigaben" if pending else "Alle Systeme im Fluss",
            "accent_hex": "#34D399" if active and pending == 0 else ("#FBBF24" if pending > 0 else "#94A3B8"),
        }
    )


@autopilot_routes.post("/api/autopilot/mode")
@autopilot_routes.post("/api/v1/autopilot/mode")
async def autopilot_set_mode(request: web.Request) -> web.Response:
    """Switch Autopilot mode (`active`, `paused`, `safe`) and return updated badge state."""
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "Invalid JSON body"}, status=400)
    mode = str((body or {}).get("mode") or "active").strip().lower()
    if mode not in ("active", "paused", "safe"):
        return web.json_response({"error": "Invalid autopilot mode"}, status=400)
    _AUTOPILOT_MODE_STATE["mode"] = mode
    _AUTOPILOT_MODE_STATE["updated_at"] = time.time()
    return web.json_response({"ok": True, **_AUTOPILOT_MODE_STATE})


@autopilot_routes.get("/api/autopilot/interfaces")
async def autopilot_interfaces(_request: web.Request) -> web.Response:
    """Return the complete catalog of connected MCPHub servers, HA custom integrations, mail & broker bridges."""
    snap = await get_autopilot_snapshot()
    return web.json_response(
        {
            "ok": True,
            "mcphub_domains": MCPHUB_DOMAIN_SERVERS,
            "ha_custom_integrations": list(HA_CUSTOM_INTEGRATIONS),
            "mail_providers": snap["mail_and_office"]["mail_providers"],
            "office_integrations": snap["mail_and_office"]["office_integrations"],
            "github_and_coding": snap["github_and_coding"],
            "passive_income_streams": snap["passive_income"],
            "vector_domains": snap["vector_intelligence"]["domains"],
        }
    )


@autopilot_routes.post("/api/autopilot/run-cycle")
async def autopilot_run_cycle(request: web.Request) -> web.Response:
    """Trigger an immediate autonomous optimization & multi-interface evaluation cycle via HMAS."""
    try:
        body = await request.json()
    except Exception:
        body = {}

    _, hmas_loop = get_hmas_instances()
    cycle_res = await hmas_loop.run_evolution_cycle()
    snapshot = await get_autopilot_snapshot()
    return web.json_response(
        {
            "ok": True,
            "triggered_mode": body.get("mode", "full_autopilot"),
            "evolution_cycle": cycle_res,
            "autopilot": snapshot,
        }
    )


@autopilot_routes.post("/api/autopilot/feedback")
async def autopilot_feedback(request: web.Request) -> web.Response:
    """Record explicit Chairman preference feedback or habit event to continuously personalize Hermes."""
    try:
        body: dict[str, Any] = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON body"}, status=400)

    try:
        now_dt = datetime.now(ZoneInfo("Europe/Berlin"))
    except Exception:
        now_dt = datetime.now()

    task_id = str(body.get("task_id") or f"fb_{int(time.time())}")
    category = str(body.get("category") or "personalization")
    approach = str(body.get("approach") or body.get("action") or "user_feedback")
    approved = bool(body.get("approved", True))
    feedback_text = str(body.get("feedback") or "").strip()

    memory_engine.record_human_feedback(
        task_id=task_id,
        approach=approach,
        approved=approved,
        feedback=feedback_text,
        category=category,
    )
    memory_engine.record_habit_event(
        domain=category,
        action=approach,
        hour=int(body.get("hour", now_dt.hour)),
        weekday=int(body.get("weekday", now_dt.weekday())),
        metadata={"approved": approved, "feedback": feedback_text},
    )
    return web.json_response(
        {
            "ok": True,
            "task_id": task_id,
            "learned_preferences": memory_engine.get_relevant_preferences(feedback_text or category),
            "predicted_habits_now": memory_engine.predict_next_habits(now_dt.hour, now_dt.weekday()),
        }
    )


@autopilot_routes.get("/go/{slug}")
async def affiliate_shortlink_redirect(request: web.Request) -> web.StreamResponse:
    """Public affiliate & sponsor redirect funnel with click telemetry (`/go/tr`, `/go/audible`, `/go/sponsor`)."""
    from .shortlinks import resolve_affiliate_shortlink

    slug = request.match_info.get("slug", "")
    resolved = resolve_affiliate_shortlink(slug, record_click=True)
    if not resolved:
        return web.json_response({"error": "unknown_shortlink", "slug": slug}, status=404)
    raise web.HTTPFound(location=resolved["target_url"])


@autopilot_routes.get("/api/autopilot/media/{token}")
async def autopilot_signed_media(request: web.Request) -> web.StreamResponse:
    """Serve HMAC-signed temporary MP4 video files for Instagram Graph API & TikTok PULL_FROM_URL syndication."""
    from personal.hermes.scripts.passive_income_orchestrator import (
        verify_signed_media_token,
    )

    token = request.match_info.get("token", "")
    vid = verify_signed_media_token(token)
    if not vid:
        return web.json_response({"error": "invalid_or_expired_media_token"}, status=403)

    candidates = (
        f"/tmp/short_{vid}.mp4",
        "/tmp/cur_doc_short.mp4",
        "/opt/data/cur_doc_short.mp4",
    )
    for fpath in candidates:
        if os.path.isfile(fpath):
            return web.FileResponse(
                fpath, headers={"Content-Type": "video/mp4", "Cache-Control": "private, max-age=300"}
            )
    return web.json_response({"error": "media_file_not_found", "video_id": vid}, status=404)
