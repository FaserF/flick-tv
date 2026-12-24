#!/usr/bin/env python3
"""Validate HA-style SmartHome Launcher plugins monorepo (zero external deps)."""

from __future__ import annotations

import argparse
import json
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

REQUIRED_PLUGIN_FILES = ("config.yaml", "DOCS.md", "README.md", "icon.svg", "translations/en.yaml", "translations/de.yaml")
REQUIRED_OFFICIAL_SLUGS = (
    "media-hub",
    "jellyfin",
    "seerr",
    "homeassistant",
    "antigravity",
    "streaming-hub",
    "messaging-hub",
    "app-store",
    "google-home",
)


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
            is_list = idx + 1 < len(lines) and lines[idx + 1][0] > indent and lines[idx + 1][1].startswith("- ")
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


def validate_plugins_dir(plugins_dir: Path, require_official: bool = True) -> list[str]:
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
    if repo.get("schema_version") != "1.0":
        errors.append(f"repository.json schema_version must be '1.0', got {repo.get('schema_version')!r}")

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
    seen_slugs: set[str] = set()
    for entry in entries:
        slug = str(entry.get("slug", "")).strip()
        seen_slugs.add(slug)
        pdir = plugins_dir / str(entry.get("path", slug))
        if not pdir.is_dir():
            errors.append(f"Missing plugin directory for '{slug}': {pdir}")
            continue
        for rel in REQUIRED_PLUGIN_FILES:
            if not (pdir / rel).is_file():
                errors.append(f"{slug}: missing required file '{rel}'")
        svg = pdir / "icon.svg"
        if svg.is_file():
            _validate_svg(svg, errors)
        cfg_file = pdir / "config.yaml"
        if not cfg_file.is_file():
            continue
        try:
            cfg = parse_simple_yaml(cfg_file.read_text(encoding="utf-8"))
        except (ValueError, OSError) as exc:
            errors.append(f"{slug}/config.yaml: parse error ({exc})")
            continue
        if cfg.get("slug") != slug:
            errors.append(f"{slug}/config.yaml: slug '{cfg.get('slug')}' != '{slug}'")
        if cfg.get("schema_version") != "1.0":
            errors.append(f"{slug}/config.yaml: schema_version must be '1.0'")
        if cfg.get("builtin") is not True or cfg.get("removable") is not False:
            errors.append(f"{slug}/config.yaml: official plugins must set builtin=true and removable=false")
        requires = cfg.get("requires_plugins")
        if requires is not None:
            if not isinstance(requires, list):
                errors.append(f"{slug}/config.yaml: requires_plugins must be a list")
            else:
                known_slugs = {str(e.get("slug", "")).strip() for e in entries}
                for dep in requires:
                    if str(dep).strip() not in known_slugs:
                        errors.append(f"{slug}/config.yaml: unknown required plugin '{dep}'")
        options = cfg.get("options") if isinstance(cfg.get("options"), dict) else {}
        schema = cfg.get("schema") if isinstance(cfg.get("schema"), dict) else {}
        if set(options.keys()) != set(schema.keys()):
            errors.append(f"{slug}/config.yaml: options keys {sorted(options)} != schema keys {sorted(schema)}")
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

    if require_official:
        for req in REQUIRED_OFFICIAL_SLUGS:
            if req not in seen_slugs:
                errors.append(f"repository.json missing official plugin '{req}'")
    return errors


def run_self_test() -> int:
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        (root / "audio-extensions").mkdir()
        (root / "audio-extensions/index.json").write_text(json.dumps({"extensions": [{"id": "a"}]}), encoding="utf-8")
        p = root / "sample"
        (p / "translations").mkdir(parents=True)
        (root / "repository.json").write_text(
            json.dumps({
                "name": "Test", "url": "https://example.com", "maintainer": "Test",
                "schema_version": "1.0", "channels": ["stable"],
                "audio_extensions_index": "audio-extensions/index.json",
                "plugins": [{"slug": "sample", "path": "sample"}],
            }),
            encoding="utf-8",
        )
        (p / "config.yaml").write_text(
            'slug: sample\nschema_version: "1.0"\nbuiltin: true\nremovable: false\n'
            "options:\n  enabled: true\nschema:\n  enabled: bool\nsecrets:\n  - token\n",
            encoding="utf-8",
        )
        (p / "DOCS.md").write_text("# Docs\n", encoding="utf-8")
        (p / "README.md").write_text("# Readme\n", encoding="utf-8")
        (p / "icon.svg").write_text('<svg xmlns="http://www.w3.org/2000/svg"></svg>', encoding="utf-8")
        tr = "configuration:\n  enabled:\n    name: On\nsecrets:\n  token:\n    name: Token\n"
        (p / "translations/en.yaml").write_text(tr, encoding="utf-8")
        (p / "translations/de.yaml").write_text(tr, encoding="utf-8")
        assert validate_plugins_dir(root, require_official=False) == [], "Expected valid fixture"
        (p / "translations/de.yaml").write_text("configuration:\n  enabled:\n    name: An\n", encoding="utf-8")
        errs = validate_plugins_dir(root, require_official=False)
        assert any("translation mismatch" in e for e in errs), errs
    print("validate-plugins.py self-test: OK")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Validate SmartHome Launcher plugins monorepo.")
    parser.add_argument("--plugins-dir", type=Path, default=Path(__file__).resolve().parent.parent / "plugins")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        return run_self_test()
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
