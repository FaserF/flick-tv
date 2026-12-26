#!/usr/bin/env python3
"""Scaffold a schema v2.0 SmartHome Launcher plugin bundle (zero external deps)."""

from __future__ import annotations

import argparse
import sys
import tempfile
from pathlib import Path

VALID_KINDS = (
    "virtual_app",
    "audio_provider",
    "media_provider",
    "interface",
    "system_feature",
    "hybrid",
    "autonomous_assistant",
    "notification_source",
    "update_source",
)
VALID_PLATFORMS = ("android_tv", "android_phone", "windows", "web")
VALID_AVAILABILITY = ("core_os", "default_on", "opt_in")
VALID_FACETS = (
    "home_shelves",
    "virtual_app",
    "audio_provider",
    "media_provider",
    "connector_interface",
    "search_provider",
    "notification_assistant",
    "notification_source",
    "update_source",
)

DEFAULT_FACETS_BY_KIND: dict[str, list[str]] = {
    "virtual_app": ["virtual_app", "home_shelves"],
    "audio_provider": ["audio_provider", "search_provider"],
    "media_provider": ["media_provider", "search_provider"],
    "interface": ["connector_interface"],
    "system_feature": [],
    "hybrid": ["virtual_app", "home_shelves", "connector_interface"],
    "autonomous_assistant": ["notification_assistant"],
    "notification_source": ["notification_source"],
    "update_source": ["update_source"],
}

HOOK_TEMPLATES: dict[str, str] = {
    "virtual_app": (
        "function onVirtualAppPage(ctx) {\n"
        "  return {\n"
        "    title: ctx && ctx.title ? ctx.title : '{{NAME}}',\n"
        "    blocks: [\n"
        "      { type: 'hero', heading: '{{NAME}}', subtitle: 'Powered by SmartHome Launcher SPI v2.0' }\n"
        "    ]\n"
        "  };\n"
        "}\n"
    ),
    "home_shelves": (
        "function onHomeShelves() {\n"
        "  return [\n"
        "    {\n"
        "      id: '{{SLUG}}-shelf',\n"
        "      title: '{{NAME}}',\n"
        "      items: [{ id: 'item-1', title: 'Sample Item', subtitle: '{{SLUG}}' }]\n"
        "    }\n"
        "  ];\n"
        "}\n"
    ),
    "audio_provider": (
        "function onAudioSearch(query) {\n"
        "  return [{ id: 'track-1', title: String(query || 'Sample Track'), artist: '{{NAME}}' }];\n"
        "}\n\n"
        "function onAudioResolveStream(trackId) {\n"
        "  return { trackId: String(trackId || ''), url: 'https://example.org/stream.mp3', mimeType: 'audio/mpeg' };\n"
        "}\n"
    ),
    "media_provider": (
        "function onMediaBrowse(folderId) {\n"
        "  return { folderId: String(folderId || 'root'), items: [{ id: 'media-1', title: '{{NAME}} Sample', type: 'movie' }] };\n"
        "}\n\n"
        "function onMediaResolveStream(itemId) {\n"
        "  return { itemId: String(itemId || ''), url: 'https://example.org/video.m3u8', mimeType: 'application/x-mpegURL' };\n"
        "}\n"
    ),
    "connector_interface": (
        "function onConnectorCards() {\n"
        "  return [{ id: '{{SLUG}}-status', title: '{{NAME}}', status: 'ready', actions: [{ id: 'refresh', label: 'Refresh' }] }];\n"
        "}\n\n"
        "function onAction(actionId, payload) {\n"
        "  return { ok: true, actionId: String(actionId || ''), payload: payload || {} };\n"
        "}\n"
    ),
    "search_provider": (
        "function onSearch(query) {\n"
        "  return [{ id: '{{SLUG}}-res-1', title: String(query || 'Result'), source: '{{SLUG}}' }];\n"
        "}\n"
    ),
}


def _yaml_list(items: list[str]) -> str:
    if not items:
        return " []\n"
    return "\n" + "".join(f"  - {item}\n" for item in items)


def _render_plugin_js(slug: str, name: str, facets: list[str]) -> str:
    parts = [
        "// SPDX-License-Identifier: GPL-3.0-only",
        f"// SmartHome Launcher schema v2.0 plugin: {name} ({slug})",
        "// Runs inside Rhino 1.7.15 (Android/Desktop) and Node.js 24 node:vm (Server).",
        "",
    ]
    emitted = False
    for facet in facets:
        tpl = HOOK_TEMPLATES.get(facet)
        if tpl:
            parts.append(tpl.replace("{{SLUG}}", slug).replace("{{NAME}}", name))
            emitted = True
    if not emitted:
        parts.append("function onInit() {\n  return { ok: true, slug: '" + slug + "' };\n}\n")
    return "\n".join(parts)


def _render_config(
    slug: str, name: str, kind: str, platforms: list[str], facets: list[str], availability: str
) -> str:
    caps = list(facets) + (["settings_panel"] if "settings_panel" not in facets else [])
    is_opt_in = availability == "opt_in"
    default_enabled = "false" if is_opt_in else "true"
    presets = (
        "  minimal_standalone: false\n  default: false\n  faserf_default: true\n"
        if is_opt_in
        else "  minimal_standalone: true\n  default: true\n  faserf_default: true\n"
    )
    plat_caps = "".join(f"  {p}: native\n" for p in platforms)
    return (
        f"slug: {slug}\n"
        f"name: {name}\n"
        "version: 0.1.0\n"
        'schema_version: "2.0"\n'
        "author: community\n"
        f"description: Custom {kind} plugin for SmartHome Launcher.\n"
        f"url: https://example.org/plugins/{slug}\n"
        f"kind: {kind}\n"
        "category: community\n"
        f"virtual_app_id: {slug.replace('-', '_') if kind in ('virtual_app', 'hybrid') else ''}\n"
        "builtin: false\n"
        f"default_enabled: {default_enabled}\n"
        "core_protected: false\n"
        "removable: true\n"
        f"availability: {availability}\n"
        f"preset_defaults:\n{presets}"
        f"engine: js:{slug}\n"
        f"platforms:{_yaml_list(platforms)}"
        f"platform_capabilities:\n{plat_caps}"
        "companion_requirements: []\n"
        f"facets:{_yaml_list(facets)}"
        f"capabilities:{_yaml_list(caps)}"
        "permissions:\n"
        "  - network\n"
        "allowed_domains: []\n"
        "options:\n"
        f"  enabled: {default_enabled}\n"
        '  endpoint_url: ""\n'
        "schema:\n"
        "  enabled: bool\n"
        "  endpoint_url: url\n"
        "secrets: []\n"
    )


def _render_icon(name: str) -> str:
    letter = (name.strip()[:1] or "P").upper()
    return (
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64" width="64" height="64">\n'
        '  <rect width="64" height="64" rx="16" fill="#0F172A"/>\n'
        '  <rect x="8" y="8" width="48" height="48" rx="12" fill="#38BDF8" fill-opacity="0.16" '
        'stroke="#38BDF8" stroke-width="2.5"/>\n'
        f'  <text x="32" y="40" text-anchor="middle" fill="#E0F2FE" '
        f'font-family="sans-serif" font-size="24" font-weight="700">{letter}</text>\n'
        "</svg>\n"
    )


def scaffold_plugin(
    slug: str,
    name: str,
    kind: str,
    platforms: list[str],
    facets: list[str],
    output_dir: Path,
    availability: str = "default_on",
) -> Path:
    if kind not in VALID_KINDS:
        raise ValueError(f"Invalid kind {kind!r}; choose from {VALID_KINDS}")
    if availability not in VALID_AVAILABILITY:
        raise ValueError(f"Invalid availability {availability!r}; choose from {VALID_AVAILABILITY}")
    if not platforms or any(p not in VALID_PLATFORMS for p in platforms):
        raise ValueError(f"Invalid platforms {platforms!r}; choose subset of {VALID_PLATFORMS}")
    if any(f not in VALID_FACETS for f in facets):
        raise ValueError(f"Invalid facets {facets!r}; choose subset of {VALID_FACETS}")

    default_enabled = "false" if availability == "opt_in" else "true"
    target = output_dir / slug
    (target / "translations").mkdir(parents=True, exist_ok=True)
    (target / "config.yaml").write_text(
        _render_config(slug, name, kind, platforms, facets, availability), encoding="utf-8"
    )
    (target / "plugin.js").write_text(_render_plugin_js(slug, name, facets), encoding="utf-8")
    (target / "icon.svg").write_text(_render_icon(name), encoding="utf-8")
    (target / "README.md").write_text(
        f"# {name}\n\n"
        f"Schema `2.0` `{kind}` plugin (`slug: {slug}`, `availability: {availability}`) targeting: {', '.join(platforms)}.\n\n"
        "See [DOCS.md](DOCS.md) for configuration options and JS SPI hooks.\n",
        encoding="utf-8",
    )
    (target / "DOCS.md").write_text(
        f"# {name}\n\n"
        f"Custom SmartHome Launcher plugin (`kind: {kind}`, `schema_version: \"2.0\"`, `availability: {availability}`).\n\n"
        "## Overview\n\n"
        f"- **Kind:** `{kind}`\n"
        f"- **Availability:** `{availability}`\n"
        f"- **Platforms:** {', '.join(f'`{p}`' for p in platforms)}\n"
        f"- **Facets:** {', '.join(f'`{f}`' for f in facets) or 'none'}\n\n"
        "## Prerequisites & Companion Requirements\n\n"
        "None.\n\n"
        "## Configuration Options\n\n"
        "| Key | Type | Default | Description |\n"
        "|---|---|---|---|\n"
        f"| `enabled` | `bool` | `{default_enabled}` | Enables or disables the plugin. |\n"
        "| `endpoint_url` | `url` | `\"\"` | Optional remote API base URL. |\n\n"
        "## Secrets\n\n"
        "None.\n\n"
        "## Presets\n\n"
        f"Enabled by default in `minimal_standalone` and `default`: `{default_enabled}`; `faserf_default`: `true`.\n",
        encoding="utf-8",
    )
    (target / "translations/en.yaml").write_text(
        "configuration:\n"
        "  enabled:\n"
        f"    name: Enable {name}\n"
        f"    description: Activate the {name} plugin.\n"
        "  endpoint_url:\n"
        "    name: Endpoint URL\n"
        "    description: Optional HTTPS endpoint URL for remote data.\n",
        encoding="utf-8",
    )
    (target / "translations/de.yaml").write_text(
        "configuration:\n"
        "  enabled:\n"
        f"    name: {name} aktivieren\n"
        f"    description: Aktiviert das Plugin {name}.\n"
        "  endpoint_url:\n"
        "    name: Endpunkt-URL\n"
        "    description: Optionale HTTPS-Endpunkt-URL fuer entfernte Daten.\n",
        encoding="utf-8",
    )
    return target


def _csv(raw: str) -> list[str]:
    return [part.strip() for part in raw.split(",") if part.strip()]


def run_self_test() -> int:
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import importlib.util

    spec = importlib.util.spec_from_file_location(
        "validate_plugins", Path(__file__).resolve().parent / "validate-plugins.py"
    )
    assert spec and spec.loader
    vp = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(vp)

    with tempfile.TemporaryDirectory() as tmp:
        out = Path(tmp)
        for avail in ("default_on", "opt_in"):
            slug = f"demo-{avail.replace('_', '-')}"
            target = scaffold_plugin(
                slug=slug,
                name="Demo Widget",
                kind="virtual_app",
                platforms=["android_tv", "web"],
                facets=["virtual_app", "home_shelves"],
                output_dir=out,
                availability=avail,
            )
            errors: list[str] = []
            vp.validate_plugin_bundle(
                target,
                slug,
                errors,
                repo_schema="2.0",
                is_official=False,
                known_slugs={slug},
                require_js=True,
                expected_hooks=("onVirtualAppPage", "onHomeShelves"),
            )
            assert errors == [], f"Scaffolded {avail} plugin failed validation: {errors}"
            docs_text = (target / "DOCS.md").read_text(encoding="utf-8")
            for section in ("## Overview", "## Configuration Options", "## Secrets", "## Presets"):
                assert section in docs_text, f"Missing {section} in {avail} DOCS.md"
    print("scaffold-plugin.py self-test: OK")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Scaffold a SmartHome Launcher schema v2.0 plugin.")
    parser.add_argument("--slug", help="Plugin slug (lowercase kebab-case).")
    parser.add_argument("--name", help="Human-readable plugin display name.")
    parser.add_argument("--kind", choices=VALID_KINDS, default="virtual_app")
    parser.add_argument("--availability", choices=VALID_AVAILABILITY, default="default_on")
    parser.add_argument("--platforms", default="android_tv,android_phone,windows,web")
    parser.add_argument("--facets", default="")
    parser.add_argument("--output", type=Path, default=Path("."))
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        return run_self_test()

    slug = args.slug or input("Plugin slug (kebab-case): ").strip()
    name = args.name or input("Display name: ").strip()
    facets = _csv(args.facets) if args.facets else list(DEFAULT_FACETS_BY_KIND[args.kind])
    platforms = _csv(args.platforms)
    target = scaffold_plugin(
        slug, name, args.kind, platforms, facets, args.output.resolve(), availability=args.availability
    )
    print(f"Scaffolded plugin at: {target}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
