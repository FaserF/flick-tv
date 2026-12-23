"""Routes for telemetry events, opt-out management, and automation proposals."""

from __future__ import annotations

import logging

from aiohttp import web

from . import telemetry_events
from .routes import _require_perm, _uid
from .telemetry import get_diagnostics_report, get_recent_logs, record_client_telemetry
from .upstream import upstream

log = logging.getLogger("hub.telemetry_routes")
telemetry_routes = web.RouteTableDef()


@telemetry_routes.post("/api/telemetry/client")
async def telemetry_client(request: web.Request) -> web.Response:
    """Ingest browser / Mini App / Android JS & runtime error events."""
    uid = _uid(request)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "Malformed JSON payload"}, status=400)
    ua = request.headers.get("User-Agent", "")
    entry = record_client_telemetry(user_id=uid, payload=body if isinstance(body, dict) else {}, user_agent=ua)
    return web.json_response({"ok": True, "logged": entry.get("ts")})


@telemetry_routes.get("/api/logs")
async def logs_list(request: web.Request) -> web.Response:
    _require_perm(request, "view_telemetry")
    limit = min(int(request.query.get("limit", "100")), 300)
    min_level = request.query.get("level", "INFO")
    source = request.query.get("source", "")
    return web.json_response({"logs": get_recent_logs(limit=limit, min_level=min_level, source=source)})


@telemetry_routes.get("/api/diagnostics")
async def diagnostics_report(request: web.Request) -> web.Response:
    _require_perm(request, "view_telemetry")
    return web.json_response(get_diagnostics_report())


@telemetry_routes.get("/api/oauth/spotify/callback")
async def spotify_oauth_callback(request: web.Request) -> web.Response:
    """Handle Spotify OAuth2 PKCE or Authorization Code redirect."""
    code = request.query.get("code", "").strip()
    error = request.query.get("error", "").strip()
    if error:
        return web.Response(
            text=f"<html><body style='background:#0f172a;color:#f87171;font-family:sans-serif;padding:40px'><h2>Spotify Auth Failed: {error}</h2></body></html>",
            content_type="text/html",
            status=400,
        )
    if not code:
        return web.Response(
            text="<html><body style='background:#0f172a;color:#fbbf24;font-family:sans-serif;padding:40px'><h2>Missing authorization code</h2></body></html>",
            content_type="text/html",
            status=400,
        )
    try:
        await upstream.mcphub_call_tool("spotify", "spotify_exchange_code", {"code": code})
    except Exception as exc:
        log.info("Spotify code received (manual/MCP exchange note: %s)", exc)
    return web.Response(
        text="<html><body style='background:#0f172a;color:#34d399;font-family:sans-serif;padding:40px'><h2>Spotify Connected Successfully!</h2><p>You can close this window and return to Hermes.</p></body></html>",
        content_type="text/html",
    )


@telemetry_routes.post("/api/telemetry/event")
async def record_telemetry_event(request: web.Request) -> web.Response:
    """Record a usage event from any Jarvis client application."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    if not isinstance(body, dict):
        return web.json_response({"error": "invalid payload"}, status=400)

    app = str(body.get("app") or "unknown").strip()
    platform = str(body.get("platform") or "unknown").strip()
    device_id = str(body.get("device_id") or "unknown-device").strip()
    event_type = str(body.get("event_type") or "action").strip()
    action = str(body.get("action") or "unspecified").strip()
    metadata = body.get("metadata") if isinstance(body.get("metadata"), dict) else {}
    opt_out_flag = bool(body.get("opt_out", False))
    user_id = _uid(request)

    res = telemetry_events.record_event(
        app=app,
        platform=platform,
        device_id=device_id,
        event_type=event_type,
        action=action,
        metadata=metadata,
        user_id=user_id,
        opt_out_flag=opt_out_flag,
    )
    return web.json_response(res)


@telemetry_routes.get("/api/telemetry/opt-out")
async def get_opt_out_status(request: web.Request) -> web.Response:
    """Check opt-out status for a specific device or user."""
    device_id = request.query.get("device_id", "").strip()
    user_id = _uid(request)
    opted_out = telemetry_events.is_opted_out(device_id, user_id)
    return web.json_response({"device_id": device_id, "opted_out": opted_out})


@telemetry_routes.post("/api/telemetry/opt-out")
async def update_opt_out_status(request: web.Request) -> web.Response:
    """Update opt-out preference for a specific device or user."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    if not isinstance(body, dict):
        return web.json_response({"error": "invalid payload"}, status=400)

    device_id = str(body.get("device_id") or "").strip()
    opted_out = bool(body.get("opted_out", True))
    identifier = device_id or _uid(request) or "global"

    success = telemetry_events.set_opt_out(identifier, opted_out)
    return web.json_response({"ok": success, "identifier": identifier, "opted_out": opted_out})


@telemetry_routes.get("/api/telemetry/stats")
async def telemetry_stats(request: web.Request) -> web.Response:
    """Get aggregated usage stats across apps and actions."""
    days_str = request.query.get("days", "7")
    try:
        days = int(days_str)
    except ValueError:
        days = 7
    stats = telemetry_events.get_telemetry_stats(days=days)
    return web.json_response(stats)


@telemetry_routes.get("/api/telemetry/events")
async def telemetry_recent_events(request: web.Request) -> web.Response:
    """Retrieve raw recent telemetry events (requires telemetry permission)."""
    _require_perm(request, "view_telemetry")
    limit_str = request.query.get("limit", "50")
    app = request.query.get("app")
    try:
        limit = int(limit_str)
    except ValueError:
        limit = 50
    events = telemetry_events.get_recent_events(limit=limit, app=app)
    return web.json_response({"events": events})


@telemetry_routes.get("/api/automations/proposals")
async def list_automation_proposals(request: web.Request) -> web.Response:
    """Get proposed Home Assistant automations generated by Hermes."""
    status = request.query.get("status")
    proposals = telemetry_events.get_suggestions(status=status)
    return web.json_response({"proposals": proposals})


@telemetry_routes.post("/api/automations/proposals/update")
async def update_automation_proposal(request: web.Request) -> web.Response:
    """Update status of an automation proposal (e.g. applied, dismissed)."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    if not isinstance(body, dict):
        return web.json_response({"error": "invalid payload"}, status=400)

    sug_id = str(body.get("id") or "").strip()
    status = str(body.get("status") or "").strip()
    if not sug_id or status not in ("proposed", "applied", "dismissed"):
        return web.json_response({"error": "invalid id or status"}, status=400)

    ok = telemetry_events.update_suggestion_status(sug_id, status)
    return web.json_response({"ok": ok, "id": sug_id, "status": status})
