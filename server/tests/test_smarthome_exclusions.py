"""Tests for unified Home Assistant entity exclusion filtering & bootstrap config."""

from __future__ import annotations

from pathlib import Path

from server.bootstrap_config import (
    build_client_bootstrap_payload,
    get_configured_smarthome_exclusions,
    save_configured_smarthome_exclusions,
)
from server.hermes_hub.smart_home_catalog import (
    build_aliases_and_catalog,
    is_excluded_entity,
)


def test_is_excluded_entity_exact_glob_and_hidden() -> None:
    exact = {"switch.legacy_plug"}
    patterns = ("switch.*_route_*", "*.mcp_*")
    assert is_excluded_entity("light.any", hidden=True)
    assert is_excluded_entity("switch.legacy_plug", excluded_entities=exact)
    assert is_excluded_entity("switch.node_route_0", excluded_patterns=patterns)
    assert is_excluded_entity("switch.mcp_server_enabled", excluded_patterns=patterns)
    assert not is_excluded_entity("light.living_room", excluded_entities=exact, excluded_patterns=patterns)


def test_build_aliases_and_catalog_respects_exclusions() -> None:
    pairs = [
        ("light.desk", "Desk Light", "on"),
        ("switch.node_route_0", "Node Route 0", "on"),
        ("switch.skip_me", "Skip Me", "off"),
    ]
    _, catalog = build_aliases_and_catalog(
        pairs,
        excluded_entities={"switch.skip_me"},
        excluded_patterns=("switch.*_route_*",),
    )
    assert [c["entity_id"] for c in catalog] == ["light.desk"]


def test_bootstrap_persists_and_exposes_smarthome_exclusions(tmp_path: Path) -> None:
    saved = save_configured_smarthome_exclusions(
        ["Switch.One ", "switch.one", ""],
        ["SWITCH.*_ROUTE_*", "*.mcp_*"],
        data_dir=tmp_path,
    )
    assert saved == {
        "excluded_entities": ["switch.one"],
        "excluded_patterns": ["switch.*_route_*", "*.mcp_*"],
    }
    assert get_configured_smarthome_exclusions(tmp_path) == saved
    payload = build_client_bootstrap_payload(data_dir=tmp_path)
    assert payload["smarthome_exclusions"] == saved
