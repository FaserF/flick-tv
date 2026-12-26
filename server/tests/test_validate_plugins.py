"""Unit tests for scripts/validate-plugins.py (extracted from inline self-tests)."""

from __future__ import annotations

import importlib.util
import json
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]
SCRIPT_PATH = REPO_ROOT / "scripts" / "validate-plugins.py"

_SPEC = importlib.util.spec_from_file_location("validate_plugins", SCRIPT_PATH)
assert _SPEC is not None and _SPEC.loader is not None
vp = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(vp)


def _make_fixture(
    root: Path,
    schema_version: str,
    removable: bool,
    core_protected: bool,
    *,
    availability: str | None = None,
    default_enabled: bool = True,
    options_enabled: bool = True,
    preset_defaults: dict[str, bool] | None = None,
    engine: str | None = None,
) -> Path:
    (root / "audio-extensions").mkdir(parents=True, exist_ok=True)
    (root / "audio-extensions/index.json").write_text(json.dumps({"extensions": [{"id": "a"}]}), encoding="utf-8")
    p = root / "sample"
    (p / "translations").mkdir(parents=True, exist_ok=True)
    entry: dict[str, Any] = {"slug": "sample", "path": "sample"}
    extra_cfg = ""
    if schema_version == "2.0":
        entry.update({
            "kind": "virtual_app", "platforms": ["android_tv", "web"], "facets": ["virtual_app"],
            "default_enabled": default_enabled, "removable": removable, "core_protected": core_protected,
        })
        extra_cfg = (
            "kind: virtual_app\nplatforms:\n  - android_tv\n  - web\n"
            f"facets:\n  - virtual_app\ndefault_enabled: {str(default_enabled).lower()}\n"
            f"core_protected: {str(core_protected).lower()}\n"
        )
        if availability is not None:
            entry["availability"] = availability
            extra_cfg += f"availability: {availability}\n"
        if preset_defaults is not None:
            entry["preset_defaults"] = preset_defaults
            extra_cfg += "preset_defaults:\n" + "".join(
                f"  {k}: {str(v).lower()}\n" for k, v in preset_defaults.items()
            )
    if engine is not None:
        extra_cfg += f"engine: {engine}\n"
    (root / "repository.json").write_text(
        json.dumps({
            "name": "Test", "url": "https://example.com", "maintainer": "Test",
            "schema_version": schema_version, "channels": ["stable"],
            "audio_extensions_index": "audio-extensions/index.json", "plugins": [entry],
        }),
        encoding="utf-8",
    )
    (p / "config.yaml").write_text(
        f'slug: sample\nschema_version: "{schema_version}"\nbuiltin: true\n'
        f"removable: {str(removable).lower()}\n{extra_cfg}"
        f"options:\n  enabled: {str(options_enabled).lower()}\nschema:\n  enabled: bool\nsecrets:\n  - token\n",
        encoding="utf-8",
    )
    (p / "DOCS.md").write_text("# Docs\n", encoding="utf-8")
    (p / "README.md").write_text("# Readme\n", encoding="utf-8")
    (p / "icon.svg").write_text('<svg xmlns="http://www.w3.org/2000/svg"></svg>', encoding="utf-8")
    tr = "configuration:\n  enabled:\n    name: On\nsecrets:\n  token:\n    name: Token\n"
    (p / "translations/en.yaml").write_text(tr, encoding="utf-8")
    (p / "translations/de.yaml").write_text(tr, encoding="utf-8")
    return p


def test_valid_v1_and_v2_fixtures(tmp_path: Path) -> None:
    r1 = tmp_path / "v1"
    _make_fixture(r1, "1.0", removable=False, core_protected=False)
    assert vp.validate_plugins_dir(r1, require_official=False, validate_examples=False) == []

    r2 = tmp_path / "v2"
    _make_fixture(r2, "2.0", removable=True, core_protected=False)
    assert vp.validate_plugins_dir(r2, require_official=False, validate_examples=False) == []


def test_translation_mismatch_and_core_protected(tmp_path: Path) -> None:
    r2 = tmp_path / "v2"
    p2 = _make_fixture(r2, "2.0", removable=True, core_protected=False)
    (p2 / "translations/de.yaml").write_text("configuration:\n  enabled:\n    name: An\n", encoding="utf-8")
    errs = vp.validate_plugins_dir(r2, require_official=False, validate_examples=False)
    assert any("translation mismatch" in e for e in errs)

    r_bad = tmp_path / "bad"
    _make_fixture(r_bad, "2.0", removable=True, core_protected=True)
    errs_bad = vp.validate_plugins_dir(r_bad, require_official=False, validate_examples=False)
    assert any("core_protected" in e for e in errs_bad)


def test_availability_and_preset_defaults(tmp_path: Path) -> None:
    opt_pd = {"minimal_standalone": False, "default": False, "faserf_default": True}
    r_opt = tmp_path / "opt"
    _make_fixture(
        r_opt, "2.0", removable=True, core_protected=False,
        availability="opt_in", default_enabled=False, options_enabled=False, preset_defaults=opt_pd,
    )
    assert vp.validate_plugins_dir(r_opt, require_official=False, validate_examples=False) == []

    r_opt_bad = tmp_path / "opt_bad"
    _make_fixture(
        r_opt_bad, "2.0", removable=True, core_protected=False,
        availability="opt_in", default_enabled=False, options_enabled=False,
    )
    errs_opt = vp.validate_plugins_dir(r_opt_bad, require_official=False, validate_examples=False)
    assert any("preset_defaults" in e for e in errs_opt)

    r_def_off = tmp_path / "def_off"
    _make_fixture(
        r_def_off, "2.0", removable=True, core_protected=False,
        availability="default_on", default_enabled=False, options_enabled=False,
    )
    errs_def = vp.validate_plugins_dir(r_def_off, require_official=False, validate_examples=False)
    assert any("default_on" in e for e in errs_def)


def test_default_enabled_mismatch_and_missing_js_engine(tmp_path: Path) -> None:
    r_mm = tmp_path / "mismatch"
    _make_fixture(r_mm, "2.0", removable=True, core_protected=False, default_enabled=True, options_enabled=False)
    errs_mm = vp.validate_plugins_dir(r_mm, require_official=False, validate_examples=False)
    assert any("default_enabled" in e and "options.enabled" in e for e in errs_mm)

    r_js = tmp_path / "missing_js"
    _make_fixture(r_js, "2.0", removable=True, core_protected=False, engine="js:sample")
    errs_js = vp.validate_plugins_dir(r_js, require_official=False, validate_examples=False)
    assert any("requires 'plugin.js'" in e for e in errs_js)


def test_repo_plugins_dir_passes() -> None:
    assert vp.validate_plugins_dir(REPO_ROOT / "plugins") == []


def test_changelog_cache_generator_and_validation(tmp_path: Path) -> None:
    gen_path = REPO_ROOT / "scripts" / "generate-plugin-changelog.py"
    gen_spec = importlib.util.spec_from_file_location("generate_plugin_changelog", gen_path)
    assert gen_spec is not None and gen_spec.loader is not None
    gen = importlib.util.module_from_spec(gen_spec)
    gen_spec.loader.exec_module(gen)

    assert gen.parse_commit_type("feat(plugins): add store") == "feat"
    assert gen.parse_commit_type("fix: repair link") == "fix"
    assert gen.parse_commit_type("Update README") == "change"

    urls = gen.build_plugin_urls("homeassistant", "plugins/homeassistant", gen.DEFAULT_REPO_URL, gen.DEFAULT_SITE_URL, "faserf-app")
    assert urls["store_url"] == "https://faserf.github.io/smarthome-launcher/store/homeassistant/"
    assert urls["my_url"] == "https://faserf.github.io/smarthome-launcher/my/?redirect=plugin&slug=homeassistant"
    assert urls["app_link"] == "faserf-app://store/plugin/homeassistant"

    cache_path = REPO_ROOT / "plugins" / "changelog-cache.json"
    assert cache_path.is_file(), "plugins/changelog-cache.json must exist"
    cache = json.loads(cache_path.read_text(encoding="utf-8"))
    repo = json.loads((REPO_ROOT / "plugins" / "repository.json").read_text(encoding="utf-8"))
    repo_slugs = {e["slug"] for e in repo["plugins"]}
    assert cache["schema_version"] == "1.0"
    assert repo_slugs.issubset(set(cache["plugins"].keys()))
    assert "spotify-bridge" in cache["audio_extensions"]
    assert "hello-virtual-app" in cache["examples"]
    assert gen.main(["--check"]) == 0

    bad = tmp_path / "bad"
    _make_fixture(bad, "2.0", removable=True, core_protected=False)
    (bad / "changelog-cache.json").write_text(
        json.dumps({"schema_version": "1.0", "plugins": {}}),
        encoding="utf-8",
    )
    errs = vp.validate_plugins_dir(bad, require_official=False, validate_examples=False)
    assert any("missing plugin slug" in e for e in errs)
