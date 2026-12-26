"""Universal instance configuration, capability discovery, and first-run setup for multi-user & self-hosted Hubs."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import (
    ALLOWED_USER_ID,
    BOT_TOKEN,
    BOT_USERNAME,
    DATA_DIR,
    HA_INTERNAL_URL,
    HERMES_INTERNAL_URL,
    JELLYFIN_INTERNAL_URL,
    JELLYSEERR_INTERNAL_URL,
    KOMODO_INTERNAL_URL,
    KOMODO_KEY,
    MCPHUB_INTERNAL_URL,
    OMNIROUTE_INTERNAL_URL,
    OMNIROUTE_KEY,
    PASEO_INTERNAL_URL,
    PUBLIC_URL,
)
from .upstream import upstream
from .users import has_perm

log = logging.getLogger("hub.instance_config")
instance_routes = web.RouteTableDef()

INSTANCE_CONFIG_FILE = os.path.join(DATA_DIR, "instance_config.json")

_DEFAULT_SPECIALISTS = [
    {"slug": "general", "title": "General Assistant", "department": "Core", "icon": "Sparkles", "profile": "default"},
]


def load_instance_config() -> dict[str, Any]:
    """Load persisted instance configuration merged with environment defaults."""
    stored: dict[str, Any] = {}
    if os.path.isfile(INSTANCE_CONFIG_FILE):
        try:
            with open(INSTANCE_CONFIG_FILE, encoding="utf-8") as f:
                raw = json.load(f)
                if isinstance(raw, dict):
                    stored = raw
        except (OSError, ValueError) as exc:
            log.warning("Failed reading instance config: %s", exc)

    return {
        "instance_name": stored.get("instance_name") or os.getenv("HUB_INSTANCE_NAME", "Smart Home Launcher Hub"),
        "preset": stored.get("preset") or os.getenv("HUB_PRESET", "default"),
        "public_url": stored.get("public_url") or PUBLIC_URL,
        "default_locale": stored.get("default_locale") or os.getenv("HUB_DEFAULT_LOCALE", "en"),
        "multi_user_enabled": bool(
            stored.get("multi_user_enabled", os.getenv("HUB_MULTI_USER", "true").lower() == "true")
        ),
        "allow_local_auth": bool(
            stored.get("allow_local_auth", os.getenv("ENABLE_LOCAL_AUTH", "false").lower() == "true")
        ),
        "setup_completed": bool(stored.get("setup_completed", bool(ALLOWED_USER_ID or BOT_TOKEN))),
        "telegram_bot_username": stored.get("telegram_bot_username") or BOT_USERNAME,
        "specialists": stored.get("specialists") or _DEFAULT_SPECIALISTS,
        "updated_at": stored.get("updated_at", 0),
    }


def save_instance_config(patch: dict[str, Any]) -> dict[str, Any]:
    """Persist safe non-secret instance configuration fields atomically."""
    current = load_instance_config()
    allowed_keys = {
        "instance_name",
        "preset",
        "public_url",
        "default_locale",
        "multi_user_enabled",
        "allow_local_auth",
        "setup_completed",
        "telegram_bot_username",
        "specialists",
    }
    for key in allowed_keys:
        if key in patch:
            current[key] = patch[key]
    current["updated_at"] = int(time.time())

    os.makedirs(os.path.dirname(INSTANCE_CONFIG_FILE), exist_ok=True)
    tmp_path = f"{INSTANCE_CONFIG_FILE}.tmp"
    with open(tmp_path, "w", encoding="utf-8") as f:
        json.dump(current, f, indent=2, ensure_ascii=False)
    os.replace(tmp_path, INSTANCE_CONFIG_FILE)
    return current


def detect_capabilities(user_id: str | None = None) -> dict[str, Any]:
    """Detect enabled integrations and capabilities for UI module gating."""
    cfg = load_instance_config()
    caps = {
        "chats": True,
        "control_center": True,
        "remote_devices": True,
        "automations": True,
        "central_settings": True,
        "hermes_agent": bool(HERMES_INTERNAL_URL),
        "omniroute": bool(OMNIROUTE_INTERNAL_URL and (OMNIROUTE_KEY or os.getenv("OPENAI_API_KEY"))),
        "paseo": bool(PASEO_INTERNAL_URL),
        "home_assistant": bool(
            os.getenv("HASS_TOKEN") or os.getenv("HA_TOKEN") or os.getenv("HOME_ASSISTANT_TOKEN") or HA_INTERNAL_URL
        ),
        "komodo": bool(KOMODO_INTERNAL_URL and KOMODO_KEY),
        "mcphub": bool(MCPHUB_INTERNAL_URL),
        "jellyfin": bool(os.getenv("JELLYFIN_API_KEY") and JELLYFIN_INTERNAL_URL),
        "jellyseerr": bool(os.getenv("JELLYSEERR_API_KEY") and JELLYSEERR_INTERNAL_URL),
        "spotify": bool(os.getenv("SPOTIFY_CLIENT_ID") or os.getenv("SPOTIFY_REFRESH_TOKEN")),
        "shop_studio": os.getenv("ENABLE_SHOP_STUDIO", "false").lower() == "true",
        "gameseerr": os.getenv("ENABLE_GAMESEERR", "false").lower() == "true",
        "telegram_auth": bool(BOT_TOKEN),
        "local_auth": cfg["allow_local_auth"],
        "news_ready": True,
        "personalization_ready": True,
    }
    if user_id:
        caps["admin"] = has_perm(user_id, "manage_users")
        caps["paseo"] = caps["paseo"] and has_perm(user_id, "manage_paseo")
        caps["komodo"] = caps["komodo"] and has_perm(user_id, "view_telemetry")
    return {
        "ok": True,
        "instance_name": cfg["instance_name"],
        "default_locale": cfg["default_locale"],
        "setup_completed": cfg["setup_completed"],
        "capabilities": caps,
        "enabled_list": [k for k, v in caps.items() if v],
    }


_MCPHUB_CAP_CACHE: dict[str, Any] = {"ts": 0.0, "servers": []}
_MCPHUB_CAP_TTL = 60.0
_MCPHUB_SERVER_CAP_MAP: dict[str, tuple[str, ...]] = {
    "google-news": ("google_news", "news_ready"),
    "dwd-weather": ("weather",),
    "weather": ("weather",),
    "youtube": ("youtube",),
    "home-assistant": ("home_assistant",),
    "jellyfin": ("jellyfin",),
    "jellyseerr": ("jellyseerr",),
    "overseerr": ("jellyseerr",),
    "spotify": ("spotify",),
    "traderepublic": ("finance",),
    "yahoo-finance": ("finance",),
    "gmail": ("personal_workspace",),
    "google-calendar": ("personal_workspace",),
    "google-fit": ("personal_workspace",),
    "postgres": ("rag_memory",),
    "paseo": ("paseo",),
}


async def _get_live_mcphub_servers() -> list[dict[str, Any]]:
    now = time.time()
    if _MCPHUB_CAP_CACHE["servers"] and (now - _MCPHUB_CAP_CACHE["ts"] < _MCPHUB_CAP_TTL):
        return _MCPHUB_CAP_CACHE["servers"]
    try:
        servers = await asyncio.wait_for(upstream.mcphub_servers(), timeout=2.0)
        if isinstance(servers, list):
            _MCPHUB_CAP_CACHE.update(ts=now, servers=servers)
            return servers
    except Exception as exc:
        log.debug("MCPHub live server discovery skipped: %s", exc)
    return _MCPHUB_CAP_CACHE.get("servers") or []


async def detect_capabilities_live(user_id: str | None = None) -> dict[str, Any]:
    """Extend static capability detection with live connected MCPHub service domains."""
    base = detect_capabilities(user_id)
    caps = dict(base["capabilities"])
    servers = await _get_live_mcphub_servers()
    active_count = 0
    for srv in servers:
        if not isinstance(srv, dict) or not srv.get("enabled", True):
            continue
        status = str(srv.get("status") or "").lower()
        if status in ("error", "disconnected", "offline"):
            continue
        active_count += 1
        name = str(srv.get("name") or "").strip().lower()
        for cap_key in _MCPHUB_SERVER_CAP_MAP.get(name, ()):
            if cap_key == "paseo" and user_id:
                caps["paseo"] = has_perm(user_id, "manage_paseo")
            else:
                caps[cap_key] = True
    caps["mcphub"] = caps.get("mcphub", False) or active_count > 0
    base["capabilities"] = caps
    base["mcphub_connected"] = active_count > 0
    base["enabled_list"] = [k for k, v in caps.items() if v]
    return base


@instance_routes.get("/api/v1/capabilities")
async def get_capabilities(request: web.Request) -> web.Response:
    """Return instance capabilities for modular mini-app discovery & gating."""
    uid = request_user(request)
    return web.json_response(await detect_capabilities_live(uid))


@instance_routes.get("/api/v1/client-bootstrap")
async def get_client_bootstrap(request: web.Request) -> web.Response:
    """Return strictly non-secret central defaults for connecting TV, Phone, Web & Desktop clients."""
    from server.bootstrap_config import build_client_bootstrap_payload
    from server.config import get_feature_flags

    uid = request_user(request)
    caps_resp = await detect_capabilities_live(uid)
    inst = load_instance_config()
    payload = build_client_bootstrap_payload(
        capabilities=caps_resp.get("capabilities") or {},
        instance_cfg=inst,
    )
    payload["features"] = {**(payload.get("features") or {}), **get_feature_flags()}
    return web.json_response(payload)


@instance_routes.get("/api/v1/setup")
async def get_setup_status(request: web.Request) -> web.Response:
    """Return sanitized first-run setup wizard state."""
    cfg = load_instance_config()
    uid = request_user(request)
    if cfg["setup_completed"] and not (uid and has_perm(uid, "manage_users")):
        return web.json_response(
            {
                "ok": True,
                "setup_completed": True,
                "instance_name": cfg["instance_name"],
                "default_locale": cfg["default_locale"],
                "telegram_auth": bool(BOT_TOKEN),
                "local_auth": cfg["allow_local_auth"],
            }
        )
    return web.json_response({"ok": True, **cfg})


@instance_routes.post("/api/v1/setup")
async def update_setup(request: web.Request) -> web.Response:
    """Complete initial instance setup or update instance settings (owner only once configured)."""
    cfg = load_instance_config()
    uid = request_user(request)
    if cfg["setup_completed"] and not (uid and has_perm(uid, "manage_users")):
        return web.json_response({"error": "forbidden"}, status=403)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)
    updated = save_instance_config({**body, "setup_completed": True})
    if any(k in body for k in ("preset", "integrations", "smarthome", "features", "plugin_defaults")):
        from pathlib import Path

        from server.bootstrap_config import (
            STATE_FILENAME,
            _atomic_write_json,
            _deep_merge,
            load_server_config_state,
        )
        from server.presets import get_preset, normalize_preset_id

        state = load_server_config_state(DATA_DIR)
        preset_id = normalize_preset_id(body.get("preset") or state.get("preset") or "default")
        preset_data = get_preset(preset_id)
        state["preset"] = preset_id
        state["instance"] = _deep_merge(state.get("instance") or {}, {"instance_name": updated["instance_name"], "default_locale": updated["default_locale"], "public_url": updated["public_url"]})
        if isinstance(body.get("features"), dict):
            state["features"] = _deep_merge(state.get("features") or preset_data["features"], body["features"])
        if isinstance(body.get("plugin_defaults"), dict):
            state["plugin_defaults"] = _deep_merge(
                state.get("plugin_defaults") or dict(preset_data.get("plugin_defaults") or {}),
                body["plugin_defaults"],
            )
        if isinstance(body.get("integrations"), dict):
            state["integrations"] = _deep_merge(state.get("integrations") or {}, body["integrations"])
        if isinstance(body.get("smarthome"), dict):
            prev_sh = state.get("smarthome") or {"entities": preset_data["smarthome_entities"]}
            merged_sh = _deep_merge(prev_sh, body["smarthome"])
            state["smarthome"] = merged_sh
        state["client_defaults"] = _deep_merge(preset_data["client_defaults"], state.get("client_defaults") or {})
        state["updated_at"] = int(time.time())
        _atomic_write_json(Path(DATA_DIR) / STATE_FILENAME, state)
    return web.json_response({"ok": True, "config": updated})
