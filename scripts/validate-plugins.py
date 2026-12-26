#!/usr/bin/env python3
"""Validate SmartHome Launcher plugins monorepo (schema v1.0 & v2.0, zero deps)."""

from __future__ import annotations

import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

REQUIRED_PLUGIN_FILES = (
    "config.yaml", "DOCS.md", "README.md", "icon.svg",
    "translations/en.yaml", "translations/de.yaml",
)
SUPPORTED_SCHEMA_VERSIONS = ("1.0", "2.0")
VALID_KINDS = frozenset({
    "virtual_app", "audio_provider", "media_provider",
    "interface", "system_feature", "hybrid", "autonomous_assistant",
    "notification_source", "update_source",
})
VALID_PLATFORMS = frozenset({"android_tv", "android_phone", "windows", "web"})
VALID_AVAILABILITY = frozenset({"core_os", "default_on", "opt_in"})
VALID_PRESETS = frozenset({"minimal_standalone", "default", "faserf_default"})
VALID_PLATFORM_CAPABILITIES = frozenset({"native", "remote_relay", "unsupported"})
VALID_FACETS = frozenset({
    "home_shelves", "virtual_app", "audio_provider",
    "media_provider", "connector_interface", "search_provider",
    "notification_assistant", "notification_source", "update_source",
})
CORE_PROTECTED_SLUGS = frozenset({"app-store"})
SLUG_RE = re.compile(r"^[a-z0-9][a-z0-9-]{1,62}[a-z0-9]$")

REQUIRED_OFFICIAL_SLUGS = (
    # 20 Virtual App / Hybrid plugins
    "media-hub", "jellyfin", "seerr", "homeassistant", "antigravity",
    "streaming-hub", "messaging-hub", "app-store", "google-home", "video-hub",
    "shorts-hub", "hermes-ai", "routines", "tv-remote", "private-dns",
    "virtual-android", "integrations-hub", "updates-hub", "switchcraft", "nexscore",
    # 10 External Interface / Connector plugins
    "mqtt-bridge", "tailscale", "paperless", "shielddns", "aegisbot",
    "dbf-transit", "finance-hub", "openwrt", "morphe", "omniroute",
    # 8 OS System Feature plugins
    "pwa-apps", "ambilight-spatial", "eye-care-wellbeing", "soundscapes",
    "cast-handoff", "notification-blocker", "kids-profiles", "omnidesk-peripherals",
    # 4 Autonomous Assistant plugins
    "action-loop-assistant", "noise-janitor-digest", "otp-parcel-extractor", "smart-reply-drafter",
)

EXPECTED_EXAMPLE_HOOKS: dict[str, tuple[str, ...]] = {
    "hello-virtual-app": ("onVirtualAppPage", "onHomeShelves"),
    "custom-audio-provider": ("onAudioSearch", "onAudioResolveStream"),
    "custom-media-connector": ("onMediaBrowse", "onMediaResolveStream", "onSearch"),
    "custom-rest-interface": ("onConnectorCards", "onAction"),
}


def _parse_scalar(raw: str) -> Any:
    val = raw.strip()
    if (val.startswith('"') and val.endswith('"')) or (val.startswith("'") and val.endswith("'")):
        return val[1:-1]
    low = val.lower()
    if low == "true":
        return True
    if low == "false":
        return False
    if val == "[]":
        return []
    try:
        return int(val)
    except ValueError:
        return val


def parse_simple_yaml(text: str) -> dict[str, Any]:
    """Parse nested maps and string lists for config.yaml and translation files."""
    lines = [
        (len(raw) - len(raw.lstrip(" ")), raw.strip())
        for raw in text.splitlines()
        if raw.strip() and not raw.lstrip().startswith("#")
    ]
    root: dict[str, Any] = {}
    stack: list[tuple[int, Any]] = [(-1, root)]
    for idx, (indent, line) in enumerate(lines):
        while len(stack) > 1 and indent <= stack[-1][0]:
            stack.pop()
        parent = stack[-1][1]
        if line.startswith("- "):
            if not isinstance(parent, list):
                raise ValueError(f"Unexpected list item: {line}")
            parent.append(_parse_scalar(line[2:]))
            continue
        if ":" not in line:
            raise ValueError(f"Invalid YAML line: {line}")
        key, rest = line.split(":", 1)
        key, rest = key.strip(), rest.strip()
        if rest == "":
            is_list = (
                idx + 1 < len(lines)
                and lines[idx + 1][0] > indent
                and lines[idx + 1][1].startswith("- ")
            )
            child: Any = [] if is_list else {}
            parent[key] = child
            stack.append((indent, child))
        else:
            parent[key] = _parse_scalar(rest)
    return root


def _leaf_keys(node: dict[str, Any], prefix: str = "") -> set[str]:
    keys: set[str] = set()
    for k, v in node.items():
        path = f"{prefix}.{k}" if prefix else k
        if isinstance(v, dict):
            keys.update(_leaf_keys(v, path))
        else:
            keys.add(path)
    return keys


def _validate_svg(path: Path, errors: list[str]) -> None:
    try:
        root = ET.fromstring(path.read_text(encoding="utf-8"))
    except (ET.ParseError, OSError) as exc:
        errors.append(f"{path}: invalid SVG ({exc})")
        return
    if not root.tag.endswith("svg"):
        errors.append(f"{path}: root element is '{root.tag}', expected svg")


def _validate_v2_metadata(
    label: str,
    data: dict[str, Any],
    errors: list[str],
    *,
    is_official: bool,
    slug: str,
) -> None:
    kind = data.get("kind")
    if kind not in VALID_KINDS:
        errors.append(f"{label}: invalid kind {kind!r} (expected one of {sorted(VALID_KINDS)})")

    platforms = data.get("platforms")
    if not isinstance(platforms, list) or not platforms:
        errors.append(f"{label}: platforms must be a non-empty list")
    else:
        invalid = [p for p in platforms if p not in VALID_PLATFORMS]
        if invalid:
            errors.append(f"{label}: invalid platform(s) {invalid} (allowed {sorted(VALID_PLATFORMS)})")
        if len(set(platforms)) != len(platforms):
            errors.append(f"{label}: duplicate entries in platforms {platforms}")

    facets = data.get("facets")
    if not isinstance(facets, list):
        errors.append(f"{label}: facets must be a list")
    else:
        invalid_f = [f for f in facets if f not in VALID_FACETS]
        if invalid_f:
            errors.append(f"{label}: invalid facet(s) {invalid_f} (allowed {sorted(VALID_FACETS)})")

    if not isinstance(data.get("default_enabled"), bool):
        errors.append(f"{label}: default_enabled must be a boolean")

    availability = data.get("availability", "default_on")
    if availability not in VALID_AVAILABILITY:
        errors.append(f"{label}: invalid availability {availability!r} (allowed {sorted(VALID_AVAILABILITY)})")
    preset_defaults = data.get("preset_defaults")
    if availability == "opt_in" and not isinstance(preset_defaults, dict):
        errors.append(f"{label}: opt_in plugins must define preset_defaults mapping")
    elif preset_defaults is not None:
        if not isinstance(preset_defaults, dict):
            errors.append(f"{label}: preset_defaults must be a mapping")
        else:
            bad_p = sorted(set(preset_defaults) - VALID_PRESETS)
            if bad_p:
                errors.append(f"{label}: unknown preset_defaults key(s) {bad_p} (allowed {sorted(VALID_PRESETS)})")
            if availability == "opt_in" and set(preset_defaults) != VALID_PRESETS:
                errors.append(f"{label}: opt_in preset_defaults must cover {sorted(VALID_PRESETS)}")
            for pk, pv in preset_defaults.items():
                if not isinstance(pv, bool):
                    errors.append(f"{label}: preset_defaults.{pk} must be a boolean")
    plat_caps = data.get("platform_capabilities")
    if plat_caps is not None:
        if not isinstance(plat_caps, dict):
            errors.append(f"{label}: platform_capabilities must be a mapping")
        else:
            for pk, pv in plat_caps.items():
                if pk not in VALID_PLATFORMS:
                    errors.append(f"{label}: invalid platform_capabilities key {pk!r}")
                if pv not in VALID_PLATFORM_CAPABILITIES:
                    errors.append(f"{label}: invalid platform_capabilities.{pk} value {pv!r}")
    comp_req = data.get("companion_requirements")
    if comp_req is not None and (not isinstance(comp_req, list) or any(not isinstance(x, str) or not x.strip() for x in comp_req)):
        errors.append(f"{label}: companion_requirements must be a list of non-empty strings")

    core_protected = data.get("core_protected")
    removable = data.get("removable")
    if not isinstance(core_protected, bool):
        errors.append(f"{label}: core_protected must be a boolean")
    if not isinstance(removable, bool):
        errors.append(f"{label}: removable must be a boolean")
    if core_protected is True and removable is True:
        errors.append(f"{label}: core_protected=true requires removable=false")

    if is_official:
        if availability != "opt_in" and data.get("default_enabled") is not True:
            errors.append(f"{label}: default_on official plugins must set default_enabled=true")
        if slug in CORE_PROTECTED_SLUGS:
            if core_protected is not True or removable is not False:
                errors.append(f"{label}: core-protected plugin must set core_protected=true and removable=false")
        else:
            if core_protected is not False or removable is not True:
                errors.append(f"{label}: non-core official plugin must set core_protected=false and removable=true")


def validate_plugin_bundle(
    pdir: Path,
    slug: str,
    errors: list[str],
    *,
    repo_schema: str,
    is_official: bool,
    known_slugs: set[str],
    require_js: bool = False,
    expected_hooks: tuple[str, ...] = (),
) -> dict[str, Any] | None:
    if not SLUG_RE.match(slug):
        errors.append(f"{slug}: invalid slug format")
    if not pdir.is_dir():
        errors.append(f"Missing plugin directory for '{slug}': {pdir}")
        return None
    for rel in REQUIRED_PLUGIN_FILES:
        if not (pdir / rel).is_file():
            errors.append(f"{slug}: missing required file '{rel}'")
    svg = pdir / "icon.svg"
    if svg.is_file():
        _validate_svg(svg, errors)
    cfg_file = pdir / "config.yaml"
    if not cfg_file.is_file():
        return None
    try:
        cfg = parse_simple_yaml(cfg_file.read_text(encoding="utf-8"))
    except (ValueError, OSError) as exc:
        errors.append(f"{slug}/config.yaml: parse error ({exc})")
        return None
    if cfg.get("slug") != slug:
        errors.append(f"{slug}/config.yaml: slug '{cfg.get('slug')}' != '{slug}'")
    schema_ver = str(cfg.get("schema_version", ""))
    if schema_ver not in SUPPORTED_SCHEMA_VERSIONS:
        errors.append(f"{slug}/config.yaml: schema_version must be one of {SUPPORTED_SCHEMA_VERSIONS}")
    if schema_ver != repo_schema and is_official:
        errors.append(f"{slug}/config.yaml: schema_version {schema_ver!r} != repository {repo_schema!r}")

    if is_official:
        if cfg.get("builtin") is not True:
            errors.append(f"{slug}/config.yaml: official plugins must set builtin=true")
        if schema_ver == "1.0" and cfg.get("removable") is not False:
            errors.append(f"{slug}/config.yaml: v1.0 official plugins must set removable=false")
    if schema_ver == "2.0":
        _validate_v2_metadata(f"{slug}/config.yaml", cfg, errors, is_official=is_official, slug=slug)

    requires = cfg.get("requires_plugins")
    if requires is not None:
        if not isinstance(requires, list):
            errors.append(f"{slug}/config.yaml: requires_plugins must be a list")
        else:
            for dep in requires:
                if str(dep).strip() not in known_slugs:
                    errors.append(f"{slug}/config.yaml: unknown required plugin '{dep}'")

    options = cfg.get("options") if isinstance(cfg.get("options"), dict) else {}
    schema = cfg.get("schema") if isinstance(cfg.get("schema"), dict) else {}
    if set(options.keys()) != set(schema.keys()):
        errors.append(f"{slug}/config.yaml: options keys {sorted(options)} != schema keys {sorted(schema)}")
    schema_type_re = re.compile(
        r"^(?:bool|str|url|password|int|float|(?:int|float)\(\s*-?\d+(?:\.\d+)?\s*,\s*-?\d+(?:\.\d+)?\s*\)|list\(\s*[^)]+\s*\))\??$",
        re.IGNORECASE,
    )
    for skey, sspec in schema.items():
        sval = str(sspec).strip()
        if not schema_type_re.match(sval):
            errors.append(f"{slug}/config.yaml: invalid schema type '{sval}' for '{skey}' (see PluginYamlParser)")
    if isinstance(cfg.get("default_enabled"), bool) and isinstance(options.get("enabled"), bool):
        if cfg["default_enabled"] != options["enabled"]:
            errors.append(
                f"{slug}/config.yaml: default_enabled ({cfg['default_enabled']}) != options.enabled ({options['enabled']})"
            )

    engine = str(cfg.get("engine", "")).strip()
    if engine.startswith("js:") and not (pdir / "plugin.js").is_file():
        errors.append(f"{slug}: engine '{engine}' requires 'plugin.js'")

    en_file, de_file = pdir / "translations/en.yaml", pdir / "translations/de.yaml"
    if en_file.is_file() and de_file.is_file():
        en_keys = _leaf_keys(parse_simple_yaml(en_file.read_text(encoding="utf-8")))
        de_keys = _leaf_keys(parse_simple_yaml(de_file.read_text(encoding="utf-8")))
        if en_keys != de_keys:
            errors.append(f"{slug}: EN/DE translation mismatch (diff={sorted(en_keys ^ de_keys)})")
        for opt_key in options:
            if f"configuration.{opt_key}.name" not in en_keys:
                errors.append(f"{slug}: missing translation configuration.{opt_key}.name")
        for sec_key in cfg.get("secrets", []) if isinstance(cfg.get("secrets"), list) else []:
            if f"secrets.{sec_key}.name" not in en_keys:
                errors.append(f"{slug}: missing translation secrets.{sec_key}.name")

    if require_js:
        js_file = pdir / "plugin.js"
        if not js_file.is_file():
            errors.append(f"{slug}: missing required file 'plugin.js'")
        else:
            js_text = js_file.read_text(encoding="utf-8")
            for hook in expected_hooks:
                if f"function {hook}" not in js_text:
                    errors.append(f"{slug}/plugin.js: missing required hook function '{hook}'")
    return cfg


def validate_examples_dir(examples_dir: Path, errors: list[str]) -> None:
    if not examples_dir.is_dir():
        errors.append(f"Missing examples directory: {examples_dir}")
        return
    for slug, hooks in EXPECTED_EXAMPLE_HOOKS.items():
        pdir = examples_dir / slug
        cfg = validate_plugin_bundle(
            pdir,
            slug,
            errors,
            repo_schema="2.0",
            is_official=False,
            known_slugs=set(EXPECTED_EXAMPLE_HOOKS) | set(REQUIRED_OFFICIAL_SLUGS),
            require_js=True,
            expected_hooks=hooks,
        )
        if cfg and cfg.get("builtin") is not False:
            errors.append(f"examples/{slug}/config.yaml: example plugins must set builtin=false")
        if cfg and cfg.get("core_protected") is not False:
            errors.append(f"examples/{slug}/config.yaml: example plugins must set core_protected=false")


def validate_changelog_cache(plugins_dir: Path, known_slugs: set[str], errors: list[str]) -> None:
    """Validate plugins/changelog-cache.json when present."""
    cache_path = plugins_dir / "changelog-cache.json"
    if not cache_path.is_file():
        return
    try:
        cache = json.loads(cache_path.read_text(encoding="utf-8"))
    except (json.JSONDecodeError, OSError) as exc:
        errors.append(f"changelog-cache.json: invalid JSON ({exc})")
        return
    if not isinstance(cache, dict) or cache.get("schema_version") != "1.0":
        errors.append("changelog-cache.json: schema_version must be '1.0'")
        return
    cached_plugins = cache.get("plugins")
    if not isinstance(cached_plugins, dict):
        errors.append("changelog-cache.json: 'plugins' must be an object")
        return
    missing = sorted(s for s in known_slugs if s and s not in cached_plugins)
    if missing:
        errors.append(f"changelog-cache.json: missing plugin slug(s) {missing}")
    iso_re = re.compile(r"^\d{4}-\d{2}-\d{2}$")
    private_markers = ("100.64.", "tailnet.")
    raw_text = cache_path.read_text(encoding="utf-8").lower()
    for marker in private_markers:
        if marker in raw_text:
            errors.append(f"changelog-cache.json: forbidden private marker '{marker}' found")
    for slug, meta in cached_plugins.items():
        if not isinstance(meta, dict):
            errors.append(f"changelog-cache.json[{slug}]: entry must be an object")
            continue
        for date_key in ("updated_at", "created_at"):
            val = str(meta.get(date_key) or "")
            if val and not iso_re.match(val):
                errors.append(f"changelog-cache.json[{slug}].{date_key}: invalid ISO date {val!r}")
        entries = meta.get("changelog")
        if not isinstance(entries, list):
            errors.append(f"changelog-cache.json[{slug}].changelog: must be a list")
            continue
        for idx, item in enumerate(entries):
            if not isinstance(item, dict):
                errors.append(f"changelog-cache.json[{slug}].changelog[{idx}]: must be an object")
                continue
            for req in ("date", "sha", "short_sha", "subject", "type"):
                if req not in item or not str(item[req]).strip():
                    errors.append(f"changelog-cache.json[{slug}].changelog[{idx}]: missing '{req}'")


def validate_plugins_dir(
    plugins_dir: Path,
    require_official: bool = True,
    validate_examples: bool = True,
) -> list[str]:
    errors: list[str] = []
    repo_file = plugins_dir / "repository.json"
    if not repo_file.is_file():
        return [f"Missing {repo_file}"]
    try:
        repo = json.loads(repo_file.read_text(encoding="utf-8"))
    except (json.JSONDecodeError, OSError) as exc:
        return [f"Invalid repository.json: {exc}"]

    for field in ("name", "url", "maintainer", "schema_version", "channels", "audio_extensions_index", "plugins"):
        if field not in repo:
            errors.append(f"repository.json missing field '{field}'")
    repo_schema = str(repo.get("schema_version", ""))
    if repo_schema not in SUPPORTED_SCHEMA_VERSIONS:
        errors.append(f"repository.json schema_version must be one of {SUPPORTED_SCHEMA_VERSIONS}, got {repo_schema!r}")

    ext_path = plugins_dir / str(repo.get("audio_extensions_index", ""))
    if not ext_path.is_file():
        errors.append(f"Missing audio extensions index: {ext_path}")
    else:
        try:
            ext_data = json.loads(ext_path.read_text(encoding="utf-8"))
            if not isinstance(ext_data.get("extensions"), list) or not ext_data["extensions"]:
                errors.append(f"{ext_path}: 'extensions' must be a non-empty list")
        except (json.JSONDecodeError, OSError) as exc:
            errors.append(f"{ext_path}: invalid JSON ({exc})")

    entries = repo.get("plugins", [])
    known_slugs = {str(e.get("slug", "")).strip() for e in entries}
    seen_slugs: set[str] = set()
    for entry in entries:
        slug = str(entry.get("slug", "")).strip()
        if slug in seen_slugs:
            errors.append(f"repository.json duplicate plugin slug '{slug}'")
        seen_slugs.add(slug)
        if repo_schema == "2.0":
            _validate_v2_metadata(f"repository.json[{slug}]", entry, errors, is_official=True, slug=slug)
        pdir = plugins_dir / str(entry.get("path", slug))
        validate_plugin_bundle(
            pdir, slug, errors, repo_schema=repo_schema, is_official=True, known_slugs=known_slugs
        )

    if require_official:
        for req in REQUIRED_OFFICIAL_SLUGS:
            if req not in seen_slugs:
                errors.append(f"repository.json missing official plugin '{req}'")
        if len(entries) < len(REQUIRED_OFFICIAL_SLUGS):
            errors.append(f"repository.json expected at least {len(REQUIRED_OFFICIAL_SLUGS)} plugins, got {len(entries)}")
        for child in sorted(plugins_dir.iterdir()):
            if not child.is_dir() or child.name in {"examples", "audio-extensions"}:
                continue
            if (child / "config.yaml").is_file() and child.name not in seen_slugs:
                errors.append(f"plugins/{child.name}: orphan plugin dir missing from repository.json")

    if validate_examples:
        validate_examples_dir(plugins_dir / "examples", errors)
    validate_changelog_cache(plugins_dir, known_slugs, errors)
    return errors


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Validate SmartHome Launcher plugins monorepo.")
    parser.add_argument("--plugins-dir", type=Path, default=Path(__file__).resolve().parent.parent / "plugins")
    args = parser.parse_args(argv)
    errors = validate_plugins_dir(args.plugins_dir.resolve())
    if errors:
        for err in errors:
            print(err, file=sys.stderr)
        print(f"validate-plugins: FAILED ({len(errors)} error(s))", file=sys.stderr)
        return 1
    print(f"validate-plugins: OK ({args.plugins_dir.resolve()})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
