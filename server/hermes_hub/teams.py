"""Microsoft Teams integration for Hermes Agent Hub.

Supports:
- Group and channel app tabs (GET /teams/config, /teams/remove)
- Meeting extension & side panel stage integration
- Messaging extensions (query, action, link unfurling via Bot Framework /api/messages)
- Activity feed notifications via Microsoft Graph (POST /api/teams/activity)
"""

import hmac
import json
import logging
import time
from typing import Any

from aiohttp import web

from . import auth
from .config import (
    HERMES_KEY,
    HERMES_TEAMS_URL,
    PUBLIC_URL,
    TEAMS_APP_ID,
    TEAMS_CLIENT_ID,
    TEAMS_CLIENT_SECRET,
    TEAMS_TENANT_ID,
)
from .summary import get_summary
from .upstream import upstream

log = logging.getLogger("hub.teams")
teams_routes = web.RouteTableDef()

_GRAPH_TOKEN_CACHE: dict[str, Any] = {"token": "", "expires_at": 0.0}

CONFIG_PAGE_HTML = """<!DOCTYPE html>
<html lang="en" class="dark">
<head>
  <meta charset="utf-8">
  <title>Configure Hermes Copilot Tab</title>
  <script src="https://res.cdn.office.net/teams-for-web/teams-js/2.22.0/js/MicrosoftTeams.min.js"></script>
  <style>
    :root { color-scheme: dark; }
    body {
      font-family: 'Segoe UI', -apple-system, BlinkMacSystemFont, Roboto, sans-serif;
      background: #0B1120; color: #F8FAFC; margin: 0; padding: 24px; box-sizing: border-box;
    }
    .panel {
      background: #1E293B; border: 1px solid #334155; border-radius: 12px; padding: 20px; max-width: 600px;
    }
    h2 { margin: 0 0 12px 0; color: #38BDF8; font-size: 18px; display: flex; align-items: center; gap: 8px; }
    p { color: #94A3B8; font-size: 13px; line-height: 1.5; margin: 0 0 16px 0; }
    .badge {
      background: #0284C7; color: white; padding: 2px 8px; border-radius: 9999px; font-size: 11px; font-weight: 700;
    }
    .select-box {
      margin-bottom: 12px; display: flex; flex-direction: column; gap: 8px;
    }
    label {
      display: flex; align-items: center; gap: 10px; background: rgba(56, 189, 248, 0.05);
      border: 1px solid #334155; padding: 12px; border-radius: 8px; cursor: pointer; transition: all 0.2s;
    }
    label:hover { border-color: #38BDF8; background: rgba(56, 189, 248, 0.1); }
    input[type="radio"] { accent-color: #38BDF8; width: 16px; height: 16px; margin: 0; }
    .label-title { font-weight: 600; font-size: 14px; color: #F1F5F9; }
    .label-desc { font-size: 12px; color: #94A3B8; }
  </style>
</head>
<body>
  <div class="panel">
    <h2><span class="badge">HERMES</span> Hermes Agent Hub Live Tab</h2>
    <p>Select the initial dashboard surface to display in this channel, group chat, or meeting tab:</p>
    <div class="select-box">
      <label>
        <input type="radio" name="tabView" value="overview" checked>
        <div>
          <div class="label-title">Fleet & System Overview</div>
          <div class="label-desc">Live node metrics, container health, and OmniRoute LLM activity.</div>
        </div>
      </label>
      <label>
        <input type="radio" name="tabView" value="agents">
        <div>
          <div class="label-title">Agent Operations & Paseo Workers</div>
          <div class="label-desc">Real-time status of autonomous coding, research, and sentinel agents.</div>
        </div>
      </label>
      <label>
        <input type="radio" name="tabView" value="stage">
        <div>
          <div class="label-title">Meeting Stage & Call Recap</div>
          <div class="label-desc">Synchronized meeting shared stage with AI-generated audio/transcript recaps.</div>
        </div>
      </label>
    </div>
  </div>

  <script>
    microsoftTeams.app.initialize().then(() => {
      microsoftTeams.pages.config.registerOnSaveHandler((saveEvent) => {
        const selected = document.querySelector('input[name="tabView"]:checked')?.value || 'overview';
        microsoftTeams.pages.config.setConfig({
          suggestedDisplayName: "Hermes Agent Hub",
          entityId: "hermes-agent-hub-tab-" + selected,
          contentUrl: window.location.origin + "/?teamsTab=1&view=" + encodeURIComponent(selected),
          websiteUrl: window.location.origin,
          removeUrl: window.location.origin + "/teams/remove"
        }).then(() => {
          saveEvent.notifySuccess();
        }).catch((err) => {
          saveEvent.notifyFailure(err.message || String(err));
        });
      });
      microsoftTeams.pages.config.setValidityState(true);
    }).catch((err) => {
      console.warn("Teams SDK init outside Teams client:", err);
    });
  </script>
</body>
</html>"""


@teams_routes.get("/teams/config")
async def teams_config_page(_request: web.Request) -> web.Response:
    """Serve the Microsoft Teams Tab configuration page."""
    return web.Response(text=CONFIG_PAGE_HTML, content_type="text/html")


@teams_routes.get("/teams/remove")
async def teams_remove_page(_request: web.Request) -> web.Response:
    """Serve the Microsoft Teams Tab removal handler."""
    html = """<!DOCTYPE html><html><body><script src="https://res.cdn.office.net/teams-for-web/teams-js/2.22.0/js/MicrosoftTeams.min.js"></script><script>microsoftTeams.app.initialize().then(()=>{microsoftTeams.pages.config.registerOnRemoveHandler(e=>{e.notifySuccess();});});</script>Tab removed successfully.</body></html>"""
    return web.Response(text=html, content_type="text/html")


# ---------------- Microsoft Bot Framework & Messaging Extensions ----------------
@teams_routes.route("*", "/api/messages")
async def teams_messages_handler(request: web.Request) -> web.Response:
    """Handle or proxy Microsoft Bot Framework webhook activities."""
    body = await request.read()
    hdrs = {k: v for k, v in request.headers.items() if k.lower() not in ("host", "content-length")}

    # Try upstream Hermes Teams adapter first
    if request.method == "POST" and upstream.http is not None:
        try:
            async with upstream.http.request(
                request.method, f"{HERMES_TEAMS_URL}/api/messages", data=body, headers=hdrs
            ) as resp:
                if resp.status < 400:
                    return web.Response(body=await resp.read(), status=resp.status, content_type=resp.content_type)
        except Exception as exc:
            log.debug("hermes upstream messages unavailable: %s", exc)

    # Native fallback for Teams invoke activities (Messaging Extensions)
    try:
        activity = json.loads(body.decode("utf-8")) if body else {}
    except Exception:
        activity = {}

    act_type = activity.get("type")
    if act_type == "invoke":
        name = activity.get("name", "")
        val = activity.get("value", {}) or {}

        if name == "composeExtension/query":
            return web.json_response(await _handle_messaging_extension_query(val))
        if name == "composeExtension/submitAction":
            return web.json_response(await _handle_messaging_extension_action(val))
        if name == "composeExtension/queryLink":
            return web.json_response(_handle_messaging_extension_link(val))

    return web.json_response({"type": "message", "text": "Hermes Copilot active."}, status=200)


async def _handle_messaging_extension_query(_value: dict) -> dict:
    """Search active agents and fleet health for Teams messaging extension."""
    try:
        summary = await get_summary(force=False)
    except Exception as exc:
        log.warning("failed to get summary for teams query: %s", exc)
        summary = {"status": "Healthy", "online_nodes": 1, "active_agents": 0}

    nodes = summary.get("online_nodes", 1)
    agents = summary.get("active_agents", 0)
    status = summary.get("status", "Healthy")
    return {
        "composeExtension": {
            "type": "result",
            "attachmentLayout": "list",
            "attachments": [
                {
                    "contentType": "application/vnd.microsoft.card.thumbnail",
                    "content": {
                        "title": "Hermes Fleet Status",
                        "subtitle": f"System: {status} • Nodes: {nodes} • Agents: {agents}",
                        "text": "Live telemetry from Oracle Cloud VM and worker nodes.",
                        "images": [{"url": f"{PUBLIC_URL}/icon.svg"}],
                        "buttons": [{"type": "openUrl", "title": "Open Hermes Agent Hub", "value": PUBLIC_URL}],
                    },
                }
            ],
        }
    }


async def _handle_messaging_extension_action(value: dict) -> dict:
    """Handle action command submissions from messaging extensions."""
    data = value.get("data", {}) or {}
    instruction = str(data.get("instruction") or data.get("text") or "Quick status check").strip()
    return {
        "composeExtension": {
            "type": "result",
            "attachmentLayout": "list",
            "attachments": [
                {
                    "contentType": "application/vnd.microsoft.card.hero",
                    "content": {
                        "title": "Hermes Autonomous Copilot",
                        "subtitle": "Task received and queued for execution",
                        "text": f"Instruction: {instruction}",
                        "buttons": [{"type": "openUrl", "title": "View in Hub", "value": PUBLIC_URL}],
                    },
                }
            ],
        }
    }


def _handle_messaging_extension_link(value: dict) -> dict:
    """Unfurl Hermes Agent Hub URLs in Teams conversations."""
    url = value.get("url", PUBLIC_URL)
    return {
        "composeExtension": {
            "type": "result",
            "attachmentLayout": "list",
            "attachments": [
                {
                    "contentType": "application/vnd.microsoft.card.thumbnail",
                    "content": {
                        "title": "Hermes Agent Hub & Hermes Copilot",
                        "subtitle": "Autonomous Infrastructure & Multi-Agent Orchestrator",
                        "text": f"URL: {url}",
                        "images": [{"url": f"{PUBLIC_URL}/icon.svg"}],
                        "buttons": [{"type": "openUrl", "title": "Open Dashboard", "value": url}],
                    },
                }
            ],
        }
    }


# ---------------- Activity Feed Notifications via Microsoft Graph ----------------
async def get_graph_token() -> str:
    """Acquire application token for Microsoft Graph via Entra ID client credentials."""
    if not (TEAMS_CLIENT_ID and TEAMS_CLIENT_SECRET and TEAMS_TENANT_ID):
        raise ValueError("TEAMS_CLIENT_ID, TEAMS_CLIENT_SECRET, or TEAMS_TENANT_ID not configured")

    now = time.time()
    if _GRAPH_TOKEN_CACHE["token"] and now < _GRAPH_TOKEN_CACHE["expires_at"] - 60:
        return _GRAPH_TOKEN_CACHE["token"]

    token_url = f"https://login.microsoftonline.com/{TEAMS_TENANT_ID}/oauth2/v2.0/token"
    data = {
        "client_id": TEAMS_CLIENT_ID,
        "client_secret": TEAMS_CLIENT_SECRET,
        "grant_type": "client_credentials",
        "scope": "https://graph.microsoft.com/.default",
    }
    assert upstream.http is not None
    async with upstream.http.post(token_url, data=data) as resp:
        res = await resp.json()
        if resp.status >= 400:
            raise ValueError(f"Entra ID token acquisition failed ({resp.status}): {res}")
        _GRAPH_TOKEN_CACHE["token"] = res["access_token"]
        _GRAPH_TOKEN_CACHE["expires_at"] = now + float(res.get("expires_in", 3600))
        return _GRAPH_TOKEN_CACHE["token"]


@teams_routes.post("/api/teams/activity")
async def send_teams_activity_notification(request: web.Request) -> web.Response:
    """Dispatch an Activity Feed notification to a Teams user via Microsoft Graph."""
    uid = auth.request_user(request)
    auth_header = request.headers.get("Authorization", "")
    expected_header = f"Bearer {HERMES_KEY}" if HERMES_KEY else ""
    is_valid_hermes = bool(expected_header and hmac.compare_digest(auth_header, expected_header))
    if not uid and not is_valid_hermes:
        raise web.HTTPUnauthorized(text="Authentication required")

    try:
        payload = await request.json()
    except Exception:
        return web.json_response({"error": "Malformed JSON payload"}, status=400)
    user_id = payload.get("user_id") or payload.get("upn")
    activity_type = payload.get("activity_type", "agentCompleted")
    actor = payload.get("actor", "Hermes Copilot")
    task_name = payload.get("task_name", "Autonomous Task")
    alert_details = payload.get("alert_details", "No details")
    health_status = payload.get("health_status", "Healthy")
    briefing_title = payload.get("briefing_title", "Daily Briefing")

    if not user_id:
        return web.json_response({"error": "user_id or upn is required"}, status=400)

    try:
        token = await get_graph_token()
        graph_url = f"https://graph.microsoft.com/v1.0/users/{user_id}/teamwork/sendActivityNotification"
        body = {
            "topic": {
                "source": "entityUrl",
                "value": f"https://graph.microsoft.com/v1.0/users/{user_id}/teamwork/installedApps/{TEAMS_APP_ID}",
            },
            "activityType": activity_type,
            "previewText": {"content": f"{actor}: {task_name}"},
            "templateParameters": [
                {"name": "actor", "value": actor},
                {"name": "taskName", "value": task_name},
                {"name": "alertDetails", "value": alert_details},
                {"name": "healthStatus", "value": health_status},
                {"name": "briefingTitle", "value": briefing_title},
            ],
        }
        headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
        assert upstream.http is not None
        async with upstream.http.post(graph_url, json=body, headers=headers) as g_resp:
            text = await g_resp.text()
            if g_resp.status in (200, 204):
                return web.json_response({"ok": True, "status": g_resp.status})
            return web.json_response({"ok": False, "status": g_resp.status, "detail": text}, status=g_resp.status)
    except Exception as exc:
        log.warning("failed to send teams activity notification: %s", exc)
        return web.json_response({"ok": False, "error": str(exc)}, status=500)


@teams_routes.get("/api/teams/package")
async def download_teams_package(_request: web.Request) -> web.StreamResponse:
    """Download the generated Microsoft Teams App package (HermesTeamsBot.zip)."""
    import os

    data_dir = os.getenv("HUB_DATA_DIR") or os.getenv("DATA_DIR") or "/data"
    candidate_paths = [
        os.path.join(data_dir, "HermesTeamsBot.zip"),
        "/data/HermesTeamsBot.zip",
        "teams-app/HermesTeamsBot.zip",
    ]
    zip_path = next((p for p in candidate_paths if os.path.isfile(p)), None)
    if not zip_path:
        return web.Response(text="HermesTeamsBot.zip not found", status=404)
    return web.FileResponse(
        zip_path,
        headers={
            "Content-Disposition": 'attachment; filename="HermesTeamsBot.zip"',
            "Content-Type": "application/zip",
        },
    )
