# SPDX-License-Identifier: GPL-3.0-only
"""FastAPI router mounting the opt-in Media Hub MCP server at /api/mcp and /api/mcp/capabilities."""

from __future__ import annotations

import os
from pathlib import Path
from typing import Any

from .capabilities_bridge import (
    DEFAULT_CAPABILITY_VERSION,
    build_capability_bridge_payload,
    build_capability_manifest,
)
from .ha_addon_base.mcp_core import McpServerConfig, McpServerCore
from .ha_addon_base.mcp_server import build_fastapi_mcp_router, ensure_mcp_token
from .mcp_tools_launcher import register_launcher_and_ecosystem_tools
from .mcp_tools_media import register_media_tools


def _read_bool(raw: Any, default: bool = False) -> bool:
    if isinstance(raw, bool):
        return raw
    if raw is None:
        return default
    return str(raw).strip().lower() in {"1", "true", "yes", "on"}


def get_media_hub_mcp_config(state: Any) -> McpServerConfig:
    """Resolve dynamic opt-in MCP config from env vars and Media Hub options."""
    opts = getattr(state, "options", {}) or {}
    enabled_env = os.environ.get("MCP_ENABLED")
    enabled = _read_bool(enabled_env if enabled_env is not None else opts.get("mcp_enabled"), False)
    ro_env = os.environ.get("MCP_READ_ONLY")
    read_only = _read_bool(ro_env if ro_env is not None else opts.get("mcp_read_only"), False)
    raw_token = str(os.environ.get("MCP_API_TOKEN") or opts.get("mcp_api_token") or "").strip()
    data_dir = Path(os.environ.get("DATA_DIR", "/data"))
    api_token = ensure_mcp_token(data_dir, raw_token) if enabled else raw_token
    return McpServerConfig(enabled=enabled, api_token=api_token, read_only=read_only, path="/api/mcp")


def build_mcp_router(state: Any) -> Any:
    """Build the FastAPI APIRouter for Media Hub's /api/mcp and /api/mcp/capabilities endpoints."""
    core = McpServerCore(
        server_name="media-hub",
        server_version=os.getenv("APP_VERSION", "2.0.0"),
        instructions=(
            "Smart Home Launcher Media Hub MCP server: playback status/control, hybrid search, queue, "
            "library, playlists, AI vibe mix, lyrics, cast, Together Rooms, Jellyfin, Seerr, TV pairing, "
            "launcher backups, and installed extensions."
        ),
    )
    register_media_tools(core, state)
    register_launcher_and_ecosystem_tools(core, state)
    router = build_fastapi_mcp_router(core, lambda: get_media_hub_mcp_config(state), path="/api/mcp")

    @router.get("/api/mcp/capabilities")
    async def _mcp_capabilities(format: str = "all") -> dict[str, Any]:
        fmt = format.strip().lower()
        version = os.getenv("CAPABILITY_SCHEMA_VERSION", DEFAULT_CAPABILITY_VERSION)
        if fmt == "manifest":
            return build_capability_manifest(version=version)
        payload = build_capability_bridge_payload(version=version)
        if fmt == "mcp":
            return {
                "protocolVersion": payload["mcp_protocol_version"],
                "tools": payload["mcp_tools"],
            }
        if fmt == "ha":
            return {"services": payload["ha_services"]}
        if fmt == "android":
            return {
                "android_id_map": payload["android_id_map"],
                "appFunctions": payload["android_app_functions"],
            }
        return payload

    return router
