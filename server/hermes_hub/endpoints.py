"""Universal Dual-URL Endpoints & Failover Manager for Jarvis & Hermes Stack."""

from __future__ import annotations

import hmac
import json
import logging
import os
import time
from dataclasses import asdict, dataclass
from typing import Any

import aiohttp
from aiohttp import web

from . import auth
from .config import (
    DATA_DIR,
    DNS_EXTERNAL_URL,
    DNS_INTERNAL_URL,
    HA_EXTERNAL_URL,
    HA_INTERNAL_URL,
    HERMES_EXTERNAL_URL,
    HERMES_INTERNAL_URL,
    HUB_EXTERNAL_URL,
    HUB_INTERNAL_URL,
    JELLYFIN_EXTERNAL_URL,
    JELLYFIN_INTERNAL_URL,
    JELLYSEERR_EXTERNAL_URL,
    JELLYSEERR_INTERNAL_URL,
    KOMODO_EXTERNAL_URL,
    KOMODO_INTERNAL_URL,
    MCPHUB_EXTERNAL_URL,
    MCPHUB_INTERNAL_URL,
    OMNIROUTE_EXTERNAL_URL,
    OMNIROUTE_INTERNAL_URL,
    PASEO_EXTERNAL_URL,
    PASEO_INTERNAL_URL,
    SIGNAL_EXTERNAL_URL,
    SIGNAL_INTERNAL_URL,
    VPN_EXTERNAL_URL,
    VPN_INTERNAL_URL,
)
from .security import is_safe_url

log = logging.getLogger("hub.endpoints")
endpoints_routes = web.RouteTableDef()

ENDPOINTS_FILE = os.path.join(DATA_DIR, "endpoints_config.json")


@dataclass
class ServiceEndpoint:
    name: str
    label: str
    internal_url: str
    external_url: str
    check_path: str = "/"
    active_mode: str = "auto"  # "auto", "internal_only", "external_only"
    description: str = ""
    active_route: str = "internal"  # "internal", "external", "unknown", "unreachable"
    last_checked: float = 0.0
    latency_ms: float = 0.0
    last_error: str = ""


# Default catalog resolved cleanly from environment / optional personal overlay
DEFAULT_ENDPOINTS: dict[str, dict[str, str]] = {
    "hub": {
        "label": "Hermes Hub (Control Center)",
        "internal_url": HUB_INTERNAL_URL,
        "external_url": HUB_EXTERNAL_URL,
        "check_path": "/api/health",
        "description": "Mini App & Control Center Backend",
    },
    "hermes": {
        "label": "Hermes Agent (AI Gateway)",
        "internal_url": HERMES_INTERNAL_URL,
        "external_url": HERMES_EXTERNAL_URL,
        "check_path": "/health",
        "description": "Hermes Core Agent, Cron & RAG Engine",
    },
    "paseo": {
        "label": "Paseo Web IDE & MCP",
        "internal_url": PASEO_INTERNAL_URL,
        "external_url": PASEO_EXTERNAL_URL,
        "check_path": "/health",
        "description": "Remote IDE & Autonomous Agent Coding Worker",
    },
    "omniroute": {
        "label": "OmniRoute (LLM Cascade)",
        "internal_url": OMNIROUTE_INTERNAL_URL,
        "external_url": OMNIROUTE_EXTERNAL_URL,
        "check_path": "/",
        "description": "Unified Multi-Provider LLM Gateway",
    },
    "komodo": {
        "label": "Komodo Core (Stack Ops)",
        "internal_url": KOMODO_INTERNAL_URL,
        "external_url": KOMODO_EXTERNAL_URL,
        "check_path": "/",
        "description": "Container & Build Orchestrator",
    },
    "mcphub": {
        "label": "MCPHub (Tool Gateway)",
        "internal_url": MCPHUB_INTERNAL_URL,
        "external_url": MCPHUB_EXTERNAL_URL,
        "check_path": "/health",
        "description": "Central Model Context Protocol Server Hub",
    },
    "ha": {
        "label": "Home Assistant OS",
        "internal_url": HA_INTERNAL_URL,
        "external_url": HA_EXTERNAL_URL,
        "check_path": "/api/",
        "description": "Smart Home & Automation Core",
    },
    "jellyfin": {
        "label": "Jellyfin Media",
        "internal_url": JELLYFIN_INTERNAL_URL,
        "external_url": JELLYFIN_EXTERNAL_URL,
        "check_path": "/System/Info/Public",
        "description": "Media Streaming Server",
    },
    "jellyseerr": {
        "label": "Jellyseerr Media Requests",
        "internal_url": JELLYSEERR_INTERNAL_URL,
        "external_url": JELLYSEERR_EXTERNAL_URL,
        "check_path": "/api/v1/status",
        "description": "Media Discovery & Request Manager",
    },
    "dns": {
        "label": "ShieldDNS (DNS-over-HTTPS)",
        "internal_url": DNS_INTERNAL_URL,
        "external_url": DNS_EXTERNAL_URL,
        "check_path": "/",
        "description": "Ad-Blocking & Security DNS Gateway",
    },
    "vpn": {
        "label": "Headscale WireGuard Mesh",
        "internal_url": VPN_INTERNAL_URL,
        "external_url": VPN_EXTERNAL_URL,
        "check_path": "/health",
        "description": "Headscale Control Plane & Tailnet VPN",
    },
    "signal": {
        "label": "Signal REST API Gateway",
        "internal_url": SIGNAL_INTERNAL_URL,
        "external_url": SIGNAL_EXTERNAL_URL,
        "check_path": "/v1/about",
        "description": "Signal Messenger Bridge",
    },
}

_ENDPOINTS: dict[str, ServiceEndpoint] = {}
_RESOLVED_CACHE: dict[str, tuple[str, float]] = {}  # name -> (url, expiry_ts)
CACHE_TTL_SEC = 45.0


def _load_endpoints() -> None:
    """Load endpoints from persistent JSON file or initialize from defaults."""
    global _ENDPOINTS
    _ENDPOINTS.clear()

    saved_data: dict[str, Any] = {}
    if os.path.isfile(ENDPOINTS_FILE):
        try:
            with open(ENDPOINTS_FILE, encoding="utf-8") as f:
                saved_data = json.load(f)
        except Exception as exc:
            log.warning("Could not load endpoints config %s: %s", ENDPOINTS_FILE, exc)

    for name, defaults in DEFAULT_ENDPOINTS.items():
        override = saved_data.get(name, {})
        cp = override.get("check_path") or defaults["check_path"]
        if name == "omniroute" and cp in ("/", "/models"):
            cp = "/v1/models"
        _ENDPOINTS[name] = ServiceEndpoint(
            name=name,
            label=override.get("label") or defaults["label"],
            internal_url=(override.get("internal_url") or defaults["internal_url"]).rstrip("/"),
            external_url=(override.get("external_url") or defaults["external_url"]).rstrip("/"),
            check_path=cp,
            active_mode=override.get("active_mode") or "auto",
            description=override.get("description") or defaults["description"],
        )

    # Load any extra custom domains added by user
    for name, item in saved_data.items():
        if name not in _ENDPOINTS and isinstance(item, dict):
            _ENDPOINTS[name] = ServiceEndpoint(
                name=name,
                label=item.get("label", name),
                internal_url=(item.get("internal_url") or "").rstrip("/"),
                external_url=(item.get("external_url") or "").rstrip("/"),
                check_path=item.get("check_path", "/"),
                active_mode=item.get("active_mode", "auto"),
                description=item.get("description", "Custom service"),
            )


def _save_endpoints() -> None:
    """Persist configured endpoints to JSON disk storage."""
    try:
        os.makedirs(os.path.dirname(ENDPOINTS_FILE), exist_ok=True)
        dump = {name: asdict(ep) for name, ep in _ENDPOINTS.items()}
        with open(ENDPOINTS_FILE, "w", encoding="utf-8") as f:
            json.dump(dump, f, indent=2)
    except Exception as exc:
        log.error("Failed to save endpoints to %s: %s", ENDPOINTS_FILE, exc)


async def _probe_url(url: str, check_path: str = "/") -> tuple[bool, float, str]:
    """Test connectivity to a candidate URL with a short timeout and SSRF validation."""
    if not url:
        return False, 0.0, "URL not set"
    safe, reason = is_safe_url(url, allow_tailnet=True)
    if not safe:
        log.warning("SSRF blocked candidate probe URL %s: %s", url, reason)
        return False, 0.0, f"SSRF Blocked: {reason}"
    clean_path = check_path if check_path.startswith("/") else f"/{check_path}"
    base_clean = url.rstrip("/")
    if base_clean.endswith("/v1") and clean_path.startswith("/v1/"):
        base_clean = base_clean[:-3]
    target = f"{base_clean}{clean_path}"
    t0 = time.perf_counter()
    timeout = aiohttp.ClientTimeout(total=2.5, connect=1.5)
    try:
        async with aiohttp.ClientSession(timeout=timeout) as session:
            async with session.get(target, ssl=False, allow_redirects=False) as resp:
                dur = (time.perf_counter() - t0) * 1000
                if 300 <= resp.status < 400:
                    loc = resp.headers.get("Location", "")
                    if loc and not loc.startswith("/"):
                        safe_loc, r_loc = is_safe_url(loc, allow_tailnet=True)
                        if not safe_loc:
                            return False, dur, f"SSRF Redirect Blocked: {r_loc}"
                if resp.status < 500:
                    return True, dur, ""
                return False, dur, f"HTTP {resp.status}"
    except (TimeoutError, aiohttp.ClientError, OSError) as exc:
        dur = (time.perf_counter() - t0) * 1000
        return False, dur, str(exc)


async def resolve_endpoint_url(name: str, force_probe: bool = False) -> str:
    """Universal resolver: prefer internal URL; if unreachable, fallback to external."""
    if not _ENDPOINTS:
        _load_endpoints()

    ep = _ENDPOINTS.get(name)
    if not ep:
        return ""

    if ep.active_mode == "internal_only":
        ep.active_route = "internal"
        return ep.internal_url
    if ep.active_mode == "external_only":
        ep.active_route = "external"
        return ep.external_url

    # Check cache if not forced
    now = time.time()
    cached = _RESOLVED_CACHE.get(name)
    if not force_probe and cached and cached[1] > now:
        return cached[0]

    # Universal rule: internal preferred if both configured
    if ep.internal_url and ep.external_url:
        ok, dur, err = await _probe_url(ep.internal_url, ep.check_path)
        ep.last_checked = now
        if ok:
            ep.active_route = "internal"
            ep.latency_ms = round(dur, 1)
            ep.last_error = ""
            _RESOLVED_CACHE[name] = (ep.internal_url, now + CACHE_TTL_SEC)
            return ep.internal_url

        # Fallback to external
        log.warning(
            "Endpoint '%s' internal URL %s failed (%s), falling back to external %s",
            name,
            ep.internal_url,
            err,
            ep.external_url,
        )
        ext_ok, ext_dur, ext_err = await _probe_url(ep.external_url, ep.check_path)
        ep.latency_ms = round(ext_dur, 1)
        if ext_ok:
            ep.active_route = "external"
            ep.last_error = f"Internal failed: {err}"
            _RESOLVED_CACHE[name] = (ep.external_url, now + CACHE_TTL_SEC)
            return ep.external_url

        ep.active_route = "unreachable"
        ep.last_error = f"Both failed: int={err}, ext={ext_err}"
        return ep.internal_url

    if ep.internal_url:
        ep.active_route = "internal"
        return ep.internal_url
    if ep.external_url:
        ep.active_route = "external"
        return ep.external_url

    return ""


def report_endpoint_failure(name: str, failed_url: str) -> None:
    """Invalidate cache when a call fails so immediate fallback engages."""
    cached = _RESOLVED_CACHE.get(name)
    if cached and cached[0] == failed_url:
        _RESOLVED_CACHE.pop(name, None)
    ep = _ENDPOINTS.get(name)
    if ep and ep.internal_url == failed_url:
        ep.active_route = "external"
        if ep.external_url:
            _RESOLVED_CACHE[name] = (ep.external_url, time.time() + CACHE_TTL_SEC)


def report_endpoint_success(name: str, url: str, latency_ms: float = 0.0) -> None:
    """Record positive health state for an endpoint."""
    ep = _ENDPOINTS.get(name)
    if ep:
        ep.active_route = "internal" if url == ep.internal_url else "external"
        ep.latency_ms = round(latency_ms, 1)
        ep.last_checked = time.time()
        ep.last_error = ""
        _RESOLVED_CACHE[name] = (url, time.time() + CACHE_TTL_SEC)


# ---------- REST Endpoints ----------


@endpoints_routes.get("/api/v1/endpoints")
async def list_endpoints(request: web.Request) -> web.Response:
    """List all registered service endpoints with internal/external URLs and active state."""
    if not _ENDPOINTS:
        _load_endpoints()
    probe = request.query.get("probe", "false").lower() in ("1", "true", "yes")

    items = []
    for name, ep in _ENDPOINTS.items():
        if probe:
            await resolve_endpoint_url(name, force_probe=True)
        active_url = _RESOLVED_CACHE.get(name, (ep.internal_url or ep.external_url, 0))[0]
        data = asdict(ep)
        data["active_url"] = active_url
        items.append(data)

    return web.json_response({"ok": True, "endpoints": items})


@endpoints_routes.post("/api/v1/endpoints")
async def update_endpoint(request: web.Request) -> web.Response:
    """Update or register a service endpoint with internal/external URLs."""
    if not auth.request_user(request):
        token = request.headers.get("X-Mobile-Token") or request.query.get("token") or ""
        expected = os.getenv("MOBILE_LINK_TOKEN") or os.getenv("HUB_SHARED_SECRET", "")
        if not (expected and hmac.compare_digest(token, expected)):
            return web.json_response({"error": "unauthorized"}, status=401)

    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    name = str(body.get("name") or "").strip().lower()
    if not name:
        return web.json_response({"error": "missing endpoint name"}, status=400)

    if not _ENDPOINTS:
        _load_endpoints()

    ep = _ENDPOINTS.get(name)
    if not ep:
        ep = ServiceEndpoint(
            name=name,
            label=str(body.get("label") or name),
            internal_url=str(body.get("internal_url") or "").rstrip("/"),
            external_url=str(body.get("external_url") or "").rstrip("/"),
            check_path=str(body.get("check_path") or "/"),
            active_mode=str(body.get("active_mode") or "auto"),
            description=str(body.get("description") or ""),
        )
        _ENDPOINTS[name] = ep
    else:
        if "label" in body:
            ep.label = str(body["label"])
        if "internal_url" in body:
            ep.internal_url = str(body["internal_url"]).rstrip("/")
        if "external_url" in body:
            ep.external_url = str(body["external_url"]).rstrip("/")
        if "check_path" in body:
            ep.check_path = str(body["check_path"])
        if "active_mode" in body:
            ep.active_mode = str(body["active_mode"])
        if "description" in body:
            ep.description = str(body["description"])

    _save_endpoints()
    _RESOLVED_CACHE.pop(name, None)
    active_url = await resolve_endpoint_url(name, force_probe=True)
    return web.json_response({"ok": True, "endpoint": asdict(ep), "active_url": active_url})


@endpoints_routes.post("/api/v1/endpoints/resolve")
async def resolve_probe_api(request: web.Request) -> web.Response:
    """Universal candidate probe: given internal & external URL, return preferred reachable candidate."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    internal_url = str(body.get("internal_url") or "").rstrip("/")
    external_url = str(body.get("external_url") or "").rstrip("/")
    check_path = str(body.get("check_path") or "/")

    if not internal_url and not external_url:
        return web.json_response({"error": "must provide internal_url or external_url"}, status=400)

    int_ok, int_dur, int_err = await _probe_url(internal_url, check_path) if internal_url else (False, 0.0, "not set")
    if int_ok:
        return web.json_response(
            {
                "ok": True,
                "winner": "internal",
                "active_url": internal_url,
                "latency_ms": round(int_dur, 1),
                "internal": {"ok": True, "latency_ms": round(int_dur, 1)},
                "external": {"configured": bool(external_url)},
            }
        )

    ext_ok, ext_dur, ext_err = await _probe_url(external_url, check_path) if external_url else (False, 0.0, "not set")
    if ext_ok:
        return web.json_response(
            {
                "ok": True,
                "winner": "external",
                "active_url": external_url,
                "latency_ms": round(ext_dur, 1),
                "fallback_reason": f"Internal probe failed: {int_err}",
                "internal": {"ok": False, "error": int_err},
                "external": {"ok": True, "latency_ms": round(ext_dur, 1)},
            }
        )

    return web.json_response(
        {
            "ok": False,
            "winner": "none",
            "error": f"Both unreachable. int={int_err}, ext={ext_err}",
            "internal": {"ok": False, "error": int_err},
            "external": {"ok": False, "error": ext_err},
        },
        status=502,
    )
