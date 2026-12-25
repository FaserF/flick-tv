# SPDX-License-Identifier: GPL-3.0-only
"""Unified v11 capability bridge mapping MCP tools, HA services, and Android @AppFunction IDs.

Conforms strictly to ``shared/ecosystem/capability-bridge.schema.json`` (``faserf-ai-core`` v11)
with a lightweight structural fallback so capability discovery works even without the wheel.
"""

from __future__ import annotations

import copy
import json
import re
from collections.abc import Mapping
from dataclasses import dataclass
from typing import Any

CAPABILITY_SCHEMA_URL = (
    "https://raw.githubusercontent.com/FaserF/repo-template/main/shared/ecosystem/capability-bridge.schema.json"
)
CAPABILITY_NAMESPACE = "de.faserf.launcher"
DEFAULT_CAPABILITY_VERSION = "11.0.0"

_CAP_ID_RE = re.compile(r"^[a-z][a-z0-9_.-]*$")
_HA_SLUG_RE = re.compile(r"^[a-z0-9_]+$")
_VALID_PLATFORMS = frozenset({"mcp", "ha", "android", "desktop", "web", "cli"})
_VALID_RISKS = frozenset({"low", "medium", "high", "critical"})

try:
    from faserf_ai_core.capabilities import (
        MCP_PROTOCOL_VERSION,
        CapabilitySpec,
        to_android_app_function_spec,
        to_ha_service_schema,
        to_mcp_tool,
        validate_capability_manifest,
    )

    USING_FASERF_AI_CORE = True
except ImportError:
    USING_FASERF_AI_CORE = False
    MCP_PROTOCOL_VERSION = "2025-03-26"

    @dataclass(frozen=True, slots=True)
    class CapabilitySpec:  # type: ignore[no-redef]
        """Fallback capability spec matching ``faserf_ai_core.capabilities.CapabilitySpec``."""

        id: str
        title: str
        description: str
        parameters: dict[str, Any]
        ha_domain: str | None = None
        ha_service: str | None = None
        locus_tag: str | None = None
        risk_level: str = "low"
        requires_confirmation: bool = False
        platforms: tuple[str, ...] = ("mcp", "ha", "android")

        def to_dict(self) -> dict[str, Any]:
            return {
                "id": self.id,
                "title": self.title,
                "description": self.description,
                "parameters": copy.deepcopy(self.parameters),
                "ha_domain": self.ha_domain,
                "ha_service": self.ha_service,
                "locus_tag": self.locus_tag,
                "risk_level": self.risk_level,
                "requires_confirmation": self.requires_confirmation,
                "platforms": list(self.platforms),
            }

    def validate_capability_manifest(  # type: ignore[no-redef]
        manifest: Mapping[str, Any],
        *,
        schema_path: Any = None,
    ) -> list[str]:
        del schema_path
        errors: list[str] = []
        raw_caps = manifest.get("capabilities")
        if not isinstance(raw_caps, list):
            return ["capabilities: must be a list"]
        seen: set[str] = set()
        for idx, entry in enumerate(raw_caps):
            prefix = f"capabilities[{idx}]"
            if not isinstance(entry, Mapping):
                errors.append(f"{prefix}: must be an object")
                continue
            cid = entry.get("id")
            if not isinstance(cid, str) or not _CAP_ID_RE.match(cid):
                errors.append(f"{prefix}.id: invalid capability id")
            elif cid in seen:
                errors.append(f"{prefix}.id: duplicate '{cid}'")
            else:
                seen.add(cid)
            ha_domain, ha_service = entry.get("ha_domain"), entry.get("ha_service")
            if (ha_domain is None) != (ha_service is None):
                errors.append(f"{prefix}: ha_domain and ha_service must both be set or null")
            if isinstance(ha_domain, str) and not _HA_SLUG_RE.match(ha_domain):
                errors.append(f"{prefix}.ha_domain: invalid slug")
            if isinstance(ha_service, str) and not _HA_SLUG_RE.match(ha_service):
                errors.append(f"{prefix}.ha_service: invalid slug")
            if entry.get("risk_level") not in _VALID_RISKS:
                errors.append(f"{prefix}.risk_level: invalid risk level")
            if not isinstance(entry.get("requires_confirmation"), bool):
                errors.append(f"{prefix}.requires_confirmation: must be boolean")
            platforms = entry.get("platforms")
            if not isinstance(platforms, list) or not platforms or any(p not in _VALID_PLATFORMS for p in platforms):
                errors.append(f"{prefix}.platforms: invalid platforms list")
        return errors

    def to_mcp_tool(spec: CapabilitySpec) -> dict[str, Any]:  # type: ignore[no-redef]
        meta: dict[str, Any] = {
            "protocolVersion": MCP_PROTOCOL_VERSION,
            "riskLevel": spec.risk_level,
            "requiresConfirmation": spec.requires_confirmation,
            "platforms": list(spec.platforms),
        }
        if spec.ha_domain:
            meta["haDomain"] = spec.ha_domain
        if spec.ha_service:
            meta["haService"] = spec.ha_service
        if spec.locus_tag:
            meta["locusTag"] = spec.locus_tag
        return {
            "name": spec.id,
            "title": spec.title,
            "description": spec.description,
            "inputSchema": copy.deepcopy(spec.parameters),
            "annotations": {
                "title": spec.title,
                "readOnlyHint": spec.risk_level == "low" and not spec.requires_confirmation,
                "destructiveHint": spec.risk_level in {"high", "critical"},
            },
            "_meta": meta,
        }

    def to_ha_service_schema(spec: CapabilitySpec) -> dict[str, Any]:  # type: ignore[no-redef]
        domain = spec.ha_domain or "faserf"
        service = spec.ha_service or spec.id.replace(".", "_")
        props = spec.parameters.get("properties") if isinstance(spec.parameters, Mapping) else {}
        req = set(spec.parameters.get("required") or []) if isinstance(spec.parameters, Mapping) else set()
        fields = {
            str(name): {
                "name": str(name),
                "description": str(ps.get("description", "")) if isinstance(ps, Mapping) else "",
                "required": name in req,
                "selector": {"text": {}},
            }
            for name, ps in (props.items() if isinstance(props, Mapping) else [])
        }
        return {
            "domain": domain,
            "service": service,
            "name": spec.title,
            "description": spec.description,
            "fields": fields,
            "risk_level": spec.risk_level,
            "requires_confirmation": spec.requires_confirmation,
        }

    def to_android_app_function_spec(spec: CapabilitySpec) -> dict[str, Any]:  # type: ignore[no-redef]
        return {
            "functionId": spec.id,
            "title": spec.title,
            "description": spec.description,
            "parametersSchemaJson": json.dumps(spec.parameters, sort_keys=True, ensure_ascii=False),
            "locusTag": spec.locus_tag or f"faserf.capability.{spec.id}",
            "riskLevel": spec.risk_level,
            "requiresConfirmation": spec.requires_confirmation,
        }


ANDROID_SHORT_ID_MAP: dict[str, str] = {
    "run_routine": "de.faserf.launcher.run_routine",
    "tv_remote": "de.faserf.launcher.tv_remote",
    "private_dns": "de.faserf.launcher.private_dns",
    "media_hub": "de.faserf.launcher.media_hub",
    "smarthome": "de.faserf.launcher.smarthome_control",
}

UNIFIED_CAPABILITY_SPECS: tuple[CapabilitySpec, ...] = (
    CapabilitySpec(
        id="de.faserf.launcher.run_routine",
        title="Run Routine",
        description="Trigger a synced Routine Studio automation or Home Assistant scene playbook.",
        parameters={
            "type": "object",
            "properties": {
                "routine_id": {"type": "string", "description": "Routine identifier from Routine Studio."},
                "dry_run": {"type": "boolean", "default": False, "description": "Preview without dispatching."},
            },
            "required": ["routine_id"],
        },
        ha_domain="script",
        ha_service="turn_on",
        locus_tag="faserf.launcher.routines",
        risk_level="medium",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "web", "cli"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.list_routines",
        title="List Routines",
        description="List available Routine Studio rules synced across TV, Pixel, and Hermes Hub.",
        parameters={
            "type": "object",
            "properties": {
                "domain": {"type": "string", "description": "Optional domain filter (e.g. LAUNCHER, CINEMA)."},
                "enabled_only": {"type": "boolean", "default": True},
            },
        },
        ha_domain="script",
        ha_service="reload",
        locus_tag="faserf.launcher.routines",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.cinema_search",
        title="Cinema Search",
        description="Search Jellyfin/Emby movies, series, and libraries exposed by the Cinema hub.",
        parameters={
            "type": "object",
            "properties": {
                "query": {"type": "string", "description": "Search query title or keyword."},
                "limit": {"type": "integer", "minimum": 1, "maximum": 50, "default": 15},
            },
            "required": ["query"],
        },
        ha_domain="media_player",
        ha_service="browse_media",
        locus_tag="faserf.launcher.cinema",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.cinema_play",
        title="Cinema Play",
        description="Start or resume a Cinema item on the active libmpv or Cast target.",
        parameters={
            "type": "object",
            "properties": {
                "item_id": {"type": "string", "description": "Jellyfin/Emby item ID."},
                "target_device": {"type": "string", "description": "Optional target TV or device name."},
                "position_ms": {"type": "integer", "minimum": 0},
            },
            "required": ["item_id"],
        },
        ha_domain="media_player",
        ha_service="play_media",
        locus_tag="faserf.launcher.cinema",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.cinema_watch_party",
        title="Cinema Watch Party",
        description="Create, join, or inspect synchronized Cinema Watch-Party rooms.",
        parameters={
            "type": "object",
            "properties": {
                "action": {"type": "string", "enum": ["list", "create", "join"], "default": "list"},
                "room_id": {"type": "string", "description": "Existing Watch-Party room identifier."},
                "item_id": {"type": "string", "description": "Optional media item ID for new rooms."},
            },
        },
        ha_domain="media_player",
        ha_service="join",
        locus_tag="faserf.launcher.cinema",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.video_resolve",
        title="Video Hub Resolve",
        description="Resolve a video stream, SponsorBlock segments, or playback metadata via Video Hub.",
        parameters={
            "type": "object",
            "properties": {
                "video_id": {"type": "string", "description": "Video identifier or URL."},
                "include_sponsorblock": {"type": "boolean", "default": True},
            },
            "required": ["video_id"],
        },
        ha_domain="media_player",
        ha_service="play_media",
        locus_tag="faserf.launcher.video",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.smarthome_control",
        title="Smart Home Control",
        description="Execute Home Assistant scenes, entity toggles, or natural-language smart-home commands.",
        parameters={
            "type": "object",
            "properties": {
                "command": {"type": "string", "description": "Natural-language command or entity action."},
                "entity_id": {"type": "string", "description": "Optional explicit Home Assistant entity_id."},
                "service": {"type": "string", "description": "Optional explicit domain.service call."},
            },
        },
        ha_domain="homeassistant",
        ha_service="turn_on",
        locus_tag="faserf.launcher.smarthome",
        risk_level="medium",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "web", "cli"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.timer_schedule",
        title="Schedule Cross-Device Timer",
        description="Schedule, list, or cancel synchronized timers across Pixel, Google TV, and Hermes Hub.",
        parameters={
            "type": "object",
            "properties": {
                "action": {"type": "string", "enum": ["schedule", "list", "cancel"], "default": "schedule"},
                "duration": {"type": "string", "description": "Duration expression such as 10m or 90s."},
                "label": {"type": "string", "description": "Optional timer label."},
                "timer_id": {"type": "string", "description": "Timer ID when cancelling."},
            },
        },
        ha_domain="timer",
        ha_service="start",
        locus_tag="faserf.launcher.timers",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.tv_remote",
        title="TV Remote Control",
        description="Send D-Pad, media, or launch commands to a paired Google TV 16 launcher.",
        parameters={
            "type": "object",
            "properties": {
                "key": {
                    "type": "string",
                    "enum": ["up", "down", "left", "right", "enter", "back", "home", "play_pause"],
                },
                "device_id": {"type": "string", "description": "Optional target TV identifier."},
            },
            "required": ["key"],
        },
        ha_domain="remote",
        ha_service="send_command",
        locus_tag="faserf.launcher.tv_remote",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.private_dns",
        title="Private DNS Toggle",
        description="Switch Private DNS / ShieldDNS protection mode on the launcher device.",
        parameters={
            "type": "object",
            "properties": {
                "enabled": {"type": "boolean", "description": "Enable or disable Private DNS."},
                "profile": {"type": "string", "description": "Optional DNS profile identifier."},
            },
            "required": ["enabled"],
        },
        ha_domain="switch",
        ha_service="toggle",
        locus_tag="faserf.launcher.network",
        risk_level="medium",
        requires_confirmation=True,
        platforms=("mcp", "ha", "android"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.media_hub",
        title="Media Hub Playback",
        description="Control unified Music Hub playback, search, queue, and cast targets.",
        parameters={
            "type": "object",
            "properties": {
                "action": {
                    "type": "string",
                    "enum": ["status", "play", "pause", "toggle", "next", "prev", "search"],
                    "default": "status",
                },
                "query": {"type": "string", "description": "Optional search query or track URI."},
            },
        },
        ha_domain="media_player",
        ha_service="media_play",
        locus_tag="faserf.launcher.media_hub",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
)


def build_capability_manifest(version: str = DEFAULT_CAPABILITY_VERSION) -> dict[str, Any]:
    """Return the canonical ``capability-bridge.schema.json`` manifest dictionary."""
    return {
        "$schema": CAPABILITY_SCHEMA_URL,
        "version": version,
        "namespace": CAPABILITY_NAMESPACE,
        "description": (
            "Unified Smart Home Launcher v11 capability bridge for Gemini (@AppFunction on Pixel 10 Pro), "
            "Home Assistant Assist, Google TV 16, and Hermes MCP."
        ),
        "capabilities": [spec.to_dict() for spec in UNIFIED_CAPABILITY_SPECS],
    }


def build_capability_bridge_payload(version: str = DEFAULT_CAPABILITY_VERSION) -> dict[str, Any]:
    """Return the full cross-platform capability projection payload for ``/api/mcp/capabilities``."""
    manifest = build_capability_manifest(version=version)
    validation_errors = validate_capability_manifest(manifest)
    return {
        "schema_version": version,
        "mcp_protocol_version": MCP_PROTOCOL_VERSION,
        "using_faserf_ai_core": USING_FASERF_AI_CORE,
        "validation_errors": validation_errors,
        "android_id_map": dict(ANDROID_SHORT_ID_MAP),
        "manifest": manifest,
        "mcp_tools": [to_mcp_tool(spec) for spec in UNIFIED_CAPABILITY_SPECS],
        "ha_services": [to_ha_service_schema(spec) for spec in UNIFIED_CAPABILITY_SPECS],
        "android_app_functions": [to_android_app_function_spec(spec) for spec in UNIFIED_CAPABILITY_SPECS],
    }


__all__ = [
    "ANDROID_SHORT_ID_MAP",
    "CAPABILITY_NAMESPACE",
    "CAPABILITY_SCHEMA_URL",
    "DEFAULT_CAPABILITY_VERSION",
    "MCP_PROTOCOL_VERSION",
    "UNIFIED_CAPABILITY_SPECS",
    "USING_FASERF_AI_CORE",
    "build_capability_bridge_payload",
    "build_capability_manifest",
    "validate_capability_manifest",
]
