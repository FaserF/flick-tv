# SPDX-License-Identifier: GPL-3.0-only
"""One-time central server bootstrap config importer & runtime registry reader.

On server startup, checks ``HUB_BOOTSTRAP_CONFIG_PATH`` or
``<data_dir>/import/server-config.{yaml,yml,json}``. When found:
1. Parses YAML (safe_load) or JSON with optional ``${ENV_VAR}`` substitution.
2. Validates schema version, preset, features, integrations, smarthome entities,
   fleet nodes, client defaults, and automation templates.
3. Merges atomically into persistent state (``server_config_state.json``,
   ``instance_config.json``, ``automation_flows.json``, ``learned_routines.json``).
4. Moves the consumed file atomically to ``<data_dir>/import/processed/<stem>.<ts>.imported<ext>``
   (or ``.failed<ext>`` + ``.failed.error.txt`` on parse/validation errors).
"""

from __future__ import annotations

import json
import logging
import os
import re
import shutil
import time
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from server.presets import PRESET_IDS, get_preset, normalize_preset_id

log = logging.getLogger("hub.bootstrap_config")

STATE_FILENAME = "server_config_state.json"
SUPPORTED_SCHEMA_VERSION = 1
_ENV_REF_RE = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)\}")
_SECRET_KEY_PARTS = ("password", "secret", "api_key", "token", "oauth", "private_key")
_CANDIDATE_NAMES = ("server-config.yaml", "server-config.yml", "server-config.json")


def _default_data_dir() -> Path:
    raw = os.getenv("HUB_DATA_DIR") or os.getenv("DATA_DIR") or "/data"
    return Path(raw)


def _atomic_write_json(path: Path, data: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding="utf-8")
    os.replace(tmp, path)


def _expand_env(value: Any, *, key_path: str, warnings: list[str]) -> Any:
    if isinstance(value, dict):
        return {str(k): _expand_env(v, key_path=f"{key_path}.{k}" if key_path else str(k), warnings=warnings) for k, v in value.items()}
    if isinstance(value, list):
        return [_expand_env(item, key_path=f"{key_path}[]", warnings=warnings) for item in value]
    if isinstance(value, str):
        leaf = key_path.rsplit(".", 1)[-1].lower()
        has_env_ref = bool(_ENV_REF_RE.search(value))
        if value.strip() and not has_env_ref and any(part in leaf for part in _SECRET_KEY_PARTS):
            warnings.append(f"Plaintext secret-like field detected at '{key_path}'; prefer ${{ENV_VAR}} references.")
        return _ENV_REF_RE.sub(lambda m: os.getenv(m.group(1), ""), value)
    return value


def _strip_secrets_recursive(value: Any) -> Any:
    if isinstance(value, dict):
        out: dict[str, Any] = {}
        for k, v in value.items():
            kl = str(k).lower()
            if any(part in kl for part in _SECRET_KEY_PARTS):
                continue
            out[str(k)] = _strip_secrets_recursive(v)
        return out
    if isinstance(value, list):
        return [_strip_secrets_recursive(item) for item in value]
    return value


def _parse_config_file(path: Path) -> dict[str, Any]:
    text = path.read_text(encoding="utf-8")
    suffix = path.suffix.lower()
    if suffix == ".json":
        parsed = json.loads(text)
    elif suffix in (".yaml", ".yml"):
        try:
            import yaml
        except ImportError as exc:
            raise RuntimeError("PyYAML is required to parse YAML bootstrap configs.") from exc
        parsed = yaml.safe_load(text)
    else:
        raise ValueError(f"Unsupported config extension: {suffix}")
    if parsed is None:
        return {}
    if not isinstance(parsed, dict):
        raise ValueError("Bootstrap config root must be a YAML/JSON object.")
    return parsed


def _validate_config(raw: dict[str, Any]) -> None:
    version = raw.get("schema_version", SUPPORTED_SCHEMA_VERSION)
    if version != SUPPORTED_SCHEMA_VERSION:
        raise ValueError(f"Unsupported schema_version={version!r}; expected {SUPPORTED_SCHEMA_VERSION}.")
    preset = raw.get("preset")
    if preset is not None and str(preset).strip().lower() not in PRESET_IDS:
        raise ValueError(f"Unknown preset={preset!r}; expected one of {PRESET_IDS}.")
    for dict_key in ("instance", "features", "plugin_defaults", "integrations", "smarthome", "client_defaults"):
        if dict_key in raw and not isinstance(raw[dict_key], dict):
            raise ValueError(f"'{dict_key}' must be an object/mapping.")
    if "fleet" in raw and not isinstance(raw["fleet"], (dict, list)):
        raise ValueError("'fleet' must be a mapping or list of node objects.")
    if "automations" in raw and not isinstance(raw["automations"], list):
        raise ValueError("'automations' must be a list of automation definitions.")


def _deep_merge(base: dict[str, Any], patch: dict[str, Any]) -> dict[str, Any]:
    result = dict(base)
    for k, v in patch.items():
        if isinstance(v, dict) and isinstance(result.get(k), dict):
            result[k] = _deep_merge(result[k], v)
        else:
            result[k] = v
    return result


def _discover_config_file(data_dir: Path, explicit_path: str | Path | None) -> Path | None:
    candidate_env = explicit_path or os.getenv("HUB_BOOTSTRAP_CONFIG_PATH", "").strip()
    if candidate_env:
        p = Path(candidate_env)
        return p if p.is_file() else None
    import_dir = data_dir / "import"
    for name in _CANDIDATE_NAMES:
        p = import_dir / name
        if p.is_file():
            return p
    return None


def _move_processed(src: Path, data_dir: Path, status: str, error_text: str = "") -> Path:
    stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
    processed_dir = (src.parent if src.parent.name == "import" else data_dir / "import") / "processed"
    processed_dir.mkdir(parents=True, exist_ok=True)
    dest = processed_dir / f"{src.stem}.{stamp}.{status}{src.suffix}"
    shutil.move(str(src), str(dest))
    if error_text:
        err_file = processed_dir / f"{src.stem}.{stamp}.{status}.error.txt"
        err_file.write_text(error_text, encoding="utf-8")
    return dest


def load_server_config_state(data_dir: str | Path | None = None) -> dict[str, Any]:
    dd = Path(data_dir) if data_dir is not None else _default_data_dir()
    state_path = dd / STATE_FILENAME
    if state_path.is_file():
        try:
            loaded = json.loads(state_path.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                return loaded
        except (OSError, ValueError) as exc:
            log.warning("Failed reading %s: %s", state_path, exc)
    preset = get_preset("default")
    return {
        "schema_version": SUPPORTED_SCHEMA_VERSION,
        "preset": preset["id"],
        "instance": {},
        "features": preset["features"],
        "plugin_defaults": dict(preset.get("plugin_defaults") or {}),
        "integrations": {},
        "smarthome": {
            "entities": preset["smarthome_entities"],
            "custom_integrations": [],
            "systemd_allowlist": [],
            "excluded_entities": [],
            "excluded_patterns": [],
        },
        "fleet": [],
        "client_defaults": preset["client_defaults"],
        "automations": preset["automations"],
        "updated_at": 0,
    }


def _merge_automations_into_store(data_dir: Path, automations: list[dict[str, Any]]) -> None:
    if not automations:
        return
    routines_path = data_dir / "learned_routines.json"
    existing: list[dict[str, Any]] = []
    if routines_path.is_file():
        try:
            raw = json.loads(routines_path.read_text(encoding="utf-8"))
            if isinstance(raw, list):
                existing = [r for r in raw if isinstance(r, dict)]
        except (OSError, ValueError):
            existing = []
    by_id = {str(item.get("id")): item for item in existing if item.get("id")}
    for auto in automations:
        if isinstance(auto, dict) and auto.get("id"):
            aid = str(auto["id"])
            if aid not in by_id:
                existing.append(auto)
                by_id[aid] = auto
    _atomic_write_json(routines_path, existing)


def _sync_instance_config(data_dir: Path, state: dict[str, Any]) -> None:
    inst_path = data_dir / "instance_config.json"
    existing: dict[str, Any] = {}
    if inst_path.is_file():
        try:
            raw = json.loads(inst_path.read_text(encoding="utf-8"))
            if isinstance(raw, dict):
                existing = raw
        except (OSError, ValueError):
            existing = {}
    merged = _deep_merge(existing, state.get("instance") or {})
    merged["preset"] = state.get("preset", "default")
    merged["updated_at"] = int(time.time())
    _atomic_write_json(inst_path, merged)


def run_startup_bootstrap_import(
    data_dir: str | Path | None = None,
    config_path: str | Path | None = None,
) -> dict[str, Any]:
    """Import one-time bootstrap config if present and move it to processed/."""
    dd = Path(data_dir) if data_dir is not None else _default_data_dir()
    src = _discover_config_file(dd, config_path)
    if src is None:
        return {"ok": True, "imported": False, "reason": "no_config_file"}

    warnings: list[str] = []
    try:
        raw = _parse_config_file(src)
        _validate_config(raw)
        expanded = _expand_env(raw, key_path="", warnings=warnings)
        for msg in warnings:
            log.warning("Bootstrap config warning: %s", msg)

        prev = load_server_config_state(dd)
        preset_id = normalize_preset_id(expanded.get("preset") or prev.get("preset") or "default")
        preset_data = get_preset(preset_id)

        raw_fleet = expanded.get("fleet")
        if isinstance(raw_fleet, dict):
            fleet_nodes = raw_fleet.get("nodes", [])
        elif isinstance(raw_fleet, list):
            fleet_nodes = raw_fleet
        else:
            fleet_nodes = prev.get("fleet", [])

        smarthome_patch = expanded.get("smarthome") or {}
        merged_entities = _deep_merge(preset_data["smarthome_entities"], smarthome_patch.get("entities") or {})
        automations = expanded.get("automations")
        if not isinstance(automations, list):
            automations = preset_data["automations"]

        next_state = {
            "schema_version": SUPPORTED_SCHEMA_VERSION,
            "preset": preset_id,
            "instance": _deep_merge(prev.get("instance") or {}, expanded.get("instance") or {}),
            "features": _deep_merge(preset_data["features"], expanded.get("features") or {}),
            "plugin_defaults": _deep_merge(
                dict(preset_data.get("plugin_defaults") or {}),
                expanded.get("plugin_defaults") or {},
            ),
            "integrations": _deep_merge(prev.get("integrations") or {}, expanded.get("integrations") or {}),
            "smarthome": {
                "entities": merged_entities,
                "custom_integrations": smarthome_patch.get("custom_integrations") or prev.get("smarthome", {}).get("custom_integrations", []),
                "systemd_allowlist": smarthome_patch.get("systemd_allowlist") or prev.get("smarthome", {}).get("systemd_allowlist", []),
                "excluded_entities": _clean_str_list(
                    smarthome_patch.get("excluded_entities")
                    if "excluded_entities" in smarthome_patch
                    else prev.get("smarthome", {}).get("excluded_entities", [])
                ),
                "excluded_patterns": _clean_str_list(
                    smarthome_patch.get("excluded_patterns")
                    if "excluded_patterns" in smarthome_patch
                    else prev.get("smarthome", {}).get("excluded_patterns", [])
                ),
            },
            "fleet": fleet_nodes if isinstance(fleet_nodes, list) else [],
            "client_defaults": _deep_merge(preset_data["client_defaults"], expanded.get("client_defaults") or {}),
            "automations": automations,
            "updated_at": int(time.time()),
            "last_import_file": src.name,
        }
        _atomic_write_json(dd / STATE_FILENAME, next_state)
        _sync_instance_config(dd, next_state)
        _merge_automations_into_store(dd, automations)
        dest = _move_processed(src, dd, status="imported")
        log.info("Imported bootstrap config %s (preset=%s) -> %s", src, preset_id, dest)
        return {"ok": True, "imported": True, "preset": preset_id, "moved_to": str(dest), "warnings": warnings}
    except Exception as exc:
        err = f"{type(exc).__name__}: {exc}\n"
        log.error("Failed to import bootstrap config %s: %s", src, err.strip())
        dest = _move_processed(src, dd, status="failed", error_text=err)
        return {"ok": False, "imported": False, "error": str(exc), "moved_to": str(dest)}


def get_configured_smarthome_entities(data_dir: str | Path | None = None) -> dict[str, str]:
    state = load_server_config_state(data_dir)
    entities = (state.get("smarthome") or {}).get("entities") or {}
    return {str(k): str(v) for k, v in entities.items() if k and v}


def _clean_str_list(raw: Any) -> list[str]:
    if isinstance(raw, str):
        items = raw.replace("\n", ",").replace(";", ",").split(",")
    elif isinstance(raw, (list, tuple, set)):
        items = [str(x) for x in raw]
    else:
        return []
    out: list[str] = []
    seen: set[str] = set()
    for item in items:
        clean = item.strip().lower()
        if clean and clean not in seen:
            seen.add(clean)
            out.append(clean)
    return out


def get_configured_smarthome_exclusions(data_dir: str | Path | None = None) -> dict[str, list[str]]:
    state = load_server_config_state(data_dir)
    sh = state.get("smarthome") or {}
    return {
        "excluded_entities": _clean_str_list(sh.get("excluded_entities")),
        "excluded_patterns": _clean_str_list(sh.get("excluded_patterns")),
    }


def save_configured_smarthome_exclusions(
    excluded_entities: Any,
    excluded_patterns: Any,
    data_dir: str | Path | None = None,
) -> dict[str, list[str]]:
    dd = Path(data_dir) if data_dir is not None else _default_data_dir()
    state = load_server_config_state(dd)
    sh = dict(state.get("smarthome") or {})
    cleaned_entities = _clean_str_list(excluded_entities)
    cleaned_patterns = _clean_str_list(excluded_patterns)
    sh["excluded_entities"] = cleaned_entities
    sh["excluded_patterns"] = cleaned_patterns
    state["smarthome"] = sh
    state["updated_at"] = int(time.time())
    _atomic_write_json(dd / STATE_FILENAME, state)
    return {"excluded_entities": cleaned_entities, "excluded_patterns": cleaned_patterns}


def get_configured_custom_integrations(data_dir: str | Path | None = None) -> list[str]:
    state = load_server_config_state(data_dir)
    raw = (state.get("smarthome") or {}).get("custom_integrations") or []
    return [str(item) for item in raw if str(item).strip()]


def get_configured_systemd_allowlist(data_dir: str | Path | None = None) -> set[str]:
    env_raw = os.getenv("HUB_SYSTEMD_ALLOWLIST", "").strip()
    if env_raw:
        return {u.strip() for u in env_raw.split(",") if u.strip()}
    state = load_server_config_state(data_dir)
    raw = (state.get("smarthome") or {}).get("systemd_allowlist") or []
    return {str(u).strip() for u in raw if str(u).strip()}


def get_configured_fleet_nodes(data_dir: str | Path | None = None) -> list[dict[str, Any]]:
    state = load_server_config_state(data_dir)
    nodes = state.get("fleet") or []
    return [dict(n) for n in nodes if isinstance(n, dict)]


def build_client_bootstrap_payload(
    capabilities: dict[str, Any] | None = None,
    instance_cfg: dict[str, Any] | None = None,
    data_dir: str | Path | None = None,
) -> dict[str, Any]:
    """Build strictly sanitized, non-secret central defaults payload for connecting clients."""
    state = load_server_config_state(data_dir)
    inst = instance_cfg or state.get("instance") or {}
    preset_data = get_preset(state.get("preset", "default"))
    features = _deep_merge(preset_data.get("features") or {}, state.get("features") or {})
    plugin_defaults = _deep_merge(preset_data.get("plugin_defaults") or {}, state.get("plugin_defaults") or {})
    return {
        "ok": True,
        "schema_version": SUPPORTED_SCHEMA_VERSION,
        "preset": state.get("preset", "default"),
        "instance_name": inst.get("instance_name") or "Smart Home Launcher Hub",
        "default_locale": inst.get("default_locale") or "en",
        "capabilities": capabilities or {},
        "features": {str(k): bool(v) for k, v in features.items()},
        "plugin_defaults": {str(k): bool(v) for k, v in plugin_defaults.items()},
        "client_defaults": _strip_secrets_recursive(state.get("client_defaults") or {}),
        "smarthome_entities": get_configured_smarthome_entities(data_dir),
        "smarthome_exclusions": get_configured_smarthome_exclusions(data_dir),
        "automation_templates": _strip_secrets_recursive(state.get("automations") or []),
        "updated_at": state.get("updated_at", 0),
    }
