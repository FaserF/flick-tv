# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for the unified v11 MCP <-> HA <-> Android @AppFunction capability bridge."""

from __future__ import annotations

import json
import sys
from pathlib import Path

from fastapi import FastAPI
from fastapi.testclient import TestClient

REPO_ROOT = Path(__file__).resolve().parents[2]
if str(REPO_ROOT) not in sys.path:
    sys.path.insert(0, str(REPO_ROOT))

from server.media_hub.capabilities_bridge import (  # noqa: E402
    ANDROID_SHORT_ID_MAP,
    UNIFIED_CAPABILITY_SPECS,
    build_capability_bridge_payload,
    build_capability_manifest,
    validate_capability_manifest,
)
from server.media_hub.routes_mcp import build_mcp_router  # noqa: E402

SCHEMA_PATH = REPO_ROOT.parent / "repo-template" / "shared" / "ecosystem" / "capability-bridge.schema.json"


class _DummyState:
    def __init__(self) -> None:
        self.options: dict[str, object] = {}


def test_capability_manifest_validates_against_v11_schema() -> None:
    manifest = build_capability_manifest()
    if SCHEMA_PATH.is_file():
        errors = validate_capability_manifest(manifest, schema_path=SCHEMA_PATH)
        schema = json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))
        assert schema["properties"]["capabilities"]["type"] == "array"
    else:
        errors = validate_capability_manifest(manifest)
    assert errors == []
    ids = {item["id"] for item in manifest["capabilities"]}
    assert {
        "de.faserf.launcher.run_routine",
        "de.faserf.launcher.list_routines",
        "de.faserf.launcher.cinema_search",
        "de.faserf.launcher.cinema_play",
        "de.faserf.launcher.cinema_watch_party",
        "de.faserf.launcher.video_resolve",
        "de.faserf.launcher.smarthome_control",
        "de.faserf.launcher.timer_schedule",
        "de.faserf.launcher.tv_remote",
        "de.faserf.launcher.private_dns",
        "de.faserf.launcher.media_hub",
    }.issubset(ids)


def test_android_short_id_map_and_projections_align_1_to_1() -> None:
    payload = build_capability_bridge_payload()
    assert payload["validation_errors"] == []
    spec_ids = {s.id for s in UNIFIED_CAPABILITY_SPECS}
    for short_id, full_id in ANDROID_SHORT_ID_MAP.items():
        assert short_id
        assert full_id in spec_ids

    mcp_names = {t["name"] for t in payload["mcp_tools"]}
    ha_keys = {(s["domain"], s["service"]) for s in payload["ha_services"]}
    android_ids = {fn["functionId"] for fn in payload["android_app_functions"]}
    assert mcp_names == spec_ids
    assert android_ids == spec_ids
    assert ("script", "turn_on") in ha_keys
    assert ("media_player", "play_media") in ha_keys
    assert ("timer", "start") in ha_keys
    assert ("homeassistant", "turn_on") in ha_keys


def test_mcp_capabilities_endpoint_formats() -> None:
    app = FastAPI()
    app.include_router(build_mcp_router(_DummyState()))
    client = TestClient(app)

    res_all = client.get("/api/mcp/capabilities")
    assert res_all.status_code == 200
    body = res_all.json()
    assert body["validation_errors"] == []
    assert len(body["mcp_tools"]) == len(UNIFIED_CAPABILITY_SPECS)

    res_manifest = client.get("/api/mcp/capabilities?format=manifest")
    assert res_manifest.status_code == 200
    assert res_manifest.json()["namespace"] == "de.faserf.launcher"

    res_mcp = client.get("/api/mcp/capabilities?format=mcp")
    assert res_mcp.status_code == 200
    assert res_mcp.json()["protocolVersion"] == "2025-03-26"

    res_ha = client.get("/api/mcp/capabilities?format=ha")
    assert res_ha.status_code == 200
    assert len(res_ha.json()["services"]) == len(UNIFIED_CAPABILITY_SPECS)

    res_android = client.get("/api/mcp/capabilities?format=android")
    assert res_android.status_code == 200
    assert res_android.json()["android_id_map"]["run_routine"] == "de.faserf.launcher.run_routine"
