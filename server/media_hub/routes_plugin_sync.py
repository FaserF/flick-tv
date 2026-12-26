# SPDX-License-Identifier: GPL-3.0-only
"""Bidirectional Launcher <-> Media Hub Plugin Fleet Sync API and shared merge engine."""

from __future__ import annotations

import json
import logging
import re
import time
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field

from .auth import AuthPrincipal
from .plugin_catalog_service import load_plugin_catalog

_LOGGER = logging.getLogger("media_hub.plugin_sync")
_SEMVER_PART_RE = re.compile(r"\d+")


class PluginSyncEntry(BaseModel):
    slug: str = Field(..., min_length=1, max_length=128)
    schema_version: str = Field(default="2.0", max_length=16)
    kind: str = Field(default="", max_length=48)
    version: str = Field(default="0.0.0", max_length=48)
    repo_url: str = Field(default="", max_length=512)
    download_url: str = Field(default="", max_length=512)
    bundle_sha256: str = Field(default="", max_length=128)
    inline_bundle_json: str = Field(default="", max_length=1_000_000)
    installed: bool = True
    enabled: bool = True
    platforms: list[str] = Field(default_factory=list)
    platform_overrides: dict[str, bool] = Field(default_factory=dict)
    options: dict[str, Any] = Field(default_factory=dict)
    encrypted_secrets_blob: str = Field(default="", max_length=256_000)
    approved_domains: list[str] = Field(default_factory=list)
    updated_at_ms: int = 0


class PluginSyncLedgerPayload(BaseModel):
    custom_repos: list[str] = Field(default_factory=list)
    entries: dict[str, PluginSyncEntry] = Field(default_factory=dict)
    tombstones: dict[str, int] = Field(default_factory=dict)
    pwa_apps: list[dict[str, Any]] = Field(default_factory=list)
    updated_at_ms: int = 0


def parse_semver(raw: str) -> tuple[int, int, int, int]:
    """Parse SemVer-like strings into a comparable 4-tuple (major, minor, patch, prerelease_rank)."""
    text = str(raw or "").strip().lstrip("vV")
    if not text:
        return (0, 0, 0, 1)
    core, _, pre = text.partition("-")
    nums = [int(x) for x in _SEMVER_PART_RE.findall(core)[:3]]
    while len(nums) < 3:
        nums.append(0)
    pre_rank = 0 if pre else 1
    return (nums[0], nums[1], nums[2], pre_rank)


def empty_ledger() -> dict[str, Any]:
    return {"custom_repos": [], "entries": {}, "tombstones": {}, "pwa_apps": [], "updated_at_ms": 0}


def _normalize_schema_version(raw: Any) -> str:
    ver = str(raw or "").strip()
    return ver if ver in {"1.0", "2.0"} else "2.0"


def _normalize_platform_overrides(raw: Any) -> dict[str, bool]:
    if not isinstance(raw, dict):
        return {}
    out: dict[str, bool] = {}
    for k, v in raw.items():
        key = str(k).strip().lower()
        if key:
            out[key] = bool(v)
    return out


def _normalize_entry(slug: str, raw: dict[str, Any]) -> dict[str, Any]:
    raw_platforms = raw.get("platforms")
    platforms = (
        [str(p).strip().lower() for p in raw_platforms if str(p).strip()]
        if isinstance(raw_platforms, list)
        else []
    )
    return {
        "slug": str(raw.get("slug") or slug).strip(),
        "schema_version": _normalize_schema_version(raw.get("schema_version")),
        "kind": str(raw.get("kind") or "").strip(),
        "version": str(raw.get("version") or "0.0.0").strip(),
        "repo_url": str(raw.get("repo_url") or "").strip(),
        "download_url": str(raw.get("download_url") or "").strip(),
        "bundle_sha256": str(raw.get("bundle_sha256") or "").strip(),
        "inline_bundle_json": str(raw.get("inline_bundle_json") or ""),
        "installed": bool(raw.get("installed", True)),
        "enabled": bool(raw.get("enabled", True)),
        "platforms": platforms,
        "platform_overrides": _normalize_platform_overrides(raw.get("platform_overrides")),
        "options": dict(raw.get("options") or {}) if isinstance(raw.get("options"), dict) else {},
        "encrypted_secrets_blob": str(raw.get("encrypted_secrets_blob") or ""),
        "approved_domains": [str(d).strip() for d in (raw.get("approved_domains") or []) if str(d).strip()],
        "updated_at_ms": int(raw.get("updated_at_ms") or 0),
    }


def _merge_entry(server_e: dict[str, Any], incoming_e: dict[str, Any]) -> dict[str, Any]:
    """Merge two live entries: highest SemVer always wins; tie breaks by updated_at_ms."""
    s_ver = parse_semver(server_e.get("version", "0.0.0"))
    i_ver = parse_semver(incoming_e.get("version", "0.0.0"))
    s_ts = int(server_e.get("updated_at_ms") or 0)
    i_ts = int(incoming_e.get("updated_at_ms") or 0)

    if i_ver > s_ver:
        winner, loser = dict(incoming_e), server_e
    elif s_ver > i_ver:
        winner, loser = dict(server_e), incoming_e
    elif i_ts >= s_ts:
        winner, loser = dict(incoming_e), server_e
    else:
        winner, loser = dict(server_e), incoming_e

    if not winner.get("encrypted_secrets_blob") and loser.get("encrypted_secrets_blob"):
        winner["encrypted_secrets_blob"] = loser["encrypted_secrets_blob"]
    if not winner.get("approved_domains") and loser.get("approved_domains"):
        winner["approved_domains"] = list(loser["approved_domains"])
    if not winner.get("repo_url") and loser.get("repo_url"):
        winner["repo_url"] = loser["repo_url"]
    if not winner.get("download_url") and loser.get("download_url"):
        winner["download_url"] = loser["download_url"]
    if not winner.get("bundle_sha256") and loser.get("bundle_sha256"):
        winner["bundle_sha256"] = loser["bundle_sha256"]
    if not winner.get("kind") and loser.get("kind"):
        winner["kind"] = loser["kind"]
    if not winner.get("platforms") and loser.get("platforms"):
        winner["platforms"] = list(loser["platforms"])
    merged_overrides = dict(_normalize_platform_overrides(loser.get("platform_overrides")))
    merged_overrides.update(_normalize_platform_overrides(winner.get("platform_overrides")))
    winner["platform_overrides"] = merged_overrides
    if winner.get("schema_version") == "1.0" and loser.get("schema_version") == "2.0":
        winner["schema_version"] = "2.0"
    winner["installed"] = bool(winner.get("installed", True))
    winner["updated_at_ms"] = max(s_ts, i_ts)
    return winner


def _merge_pwa_apps(server_apps: Any, incoming_apps: Any) -> list[dict[str, Any]]:
    """Deterministic LWW merge of user-configured generic PWA entries by ``id`` + ``updated_at_ms``."""
    by_id: dict[str, dict[str, Any]] = {}
    for source in (server_apps, incoming_apps):
        if not isinstance(source, list):
            continue
        for raw in source:
            if not isinstance(raw, dict):
                continue
            app_id = str(raw.get("id") or "").strip()
            if not app_id:
                continue
            entry = dict(raw)
            entry["id"] = app_id
            entry["updated_at_ms"] = int(entry.get("updated_at_ms") or 0)
            if "deleted" in entry:
                entry["deleted"] = bool(entry["deleted"])
            existing = by_id.get(app_id)
            if existing is None or entry["updated_at_ms"] >= int(existing.get("updated_at_ms") or 0):
                by_id[app_id] = entry
    return [by_id[k] for k in sorted(by_id)]


def merge_ledgers(server: dict[str, Any], incoming: dict[str, Any]) -> dict[str, Any]:
    """Deterministic LWW + SemVer merge between persisted server ledger and incoming client ledger."""
    s_repos = {str(r).strip() for r in (server.get("custom_repos") or []) if str(r).strip()}
    i_repos = {str(r).strip() for r in (incoming.get("custom_repos") or []) if str(r).strip()}

    s_entries = {str(k): _normalize_entry(str(k), v) for k, v in (server.get("entries") or {}).items() if isinstance(v, dict)}
    i_entries = {str(k): _normalize_entry(str(k), v) for k, v in (incoming.get("entries") or {}).items() if isinstance(v, dict)}
    s_tombs = {str(k): int(v or 0) for k, v in (server.get("tombstones") or {}).items()}
    i_tombs = {str(k): int(v or 0) for k, v in (incoming.get("tombstones") or {}).items()}

    all_slugs = set(s_entries) | set(i_entries) | set(s_tombs) | set(i_tombs)
    merged_entries: dict[str, dict[str, Any]] = {}
    merged_tombs: dict[str, int] = {}

    for slug in sorted(all_slugs):
        best_tomb = max(s_tombs.get(slug, -1), i_tombs.get(slug, -1))
        has_tomb = best_tomb >= 0
        s_e = s_entries.get(slug)
        i_e = i_entries.get(slug)

        if s_e and i_e:
            candidate = _merge_entry(s_e, i_e)
        elif i_e:
            candidate = dict(i_e)
        elif s_e:
            candidate = dict(s_e)
        else:
            candidate = None

        if candidate is None:
            if has_tomb:
                merged_tombs[slug] = best_tomb
            continue

        entry_ts = int(candidate.get("updated_at_ms") or 0)
        if has_tomb and best_tomb >= entry_ts:
            merged_tombs[slug] = best_tomb
        else:
            merged_entries[slug] = candidate

    now_ms = int(time.time() * 1000)
    return {
        "custom_repos": sorted(s_repos | i_repos),
        "entries": merged_entries,
        "tombstones": merged_tombs,
        "pwa_apps": _merge_pwa_apps(server.get("pwa_apps"), incoming.get("pwa_apps")),
        "updated_at_ms": max(int(server.get("updated_at_ms") or 0), int(incoming.get("updated_at_ms") or 0), now_ms),
    }


def _ledger_path(data_dir: Path, user_id: str) -> Path:
    safe_uid = re.sub(r"[^a-zA-Z0-9._-]", "_", user_id or "default")[:64]
    return data_dir / "plugin_sync" / f"{safe_uid}.json"


def load_ledger(data_dir: Path, user_id: str) -> dict[str, Any]:
    path = _ledger_path(data_dir, user_id)
    if not path.is_file():
        return empty_ledger()
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(raw, dict):
            return {
                "custom_repos": list(raw.get("custom_repos") or []),
                "entries": dict(raw.get("entries") or {}),
                "tombstones": dict(raw.get("tombstones") or {}),
                "pwa_apps": list(raw.get("pwa_apps") or []) if isinstance(raw.get("pwa_apps"), list) else [],
                "updated_at_ms": int(raw.get("updated_at_ms") or 0),
            }
    except (OSError, ValueError) as exc:
        _LOGGER.warning("Failed reading plugin sync ledger %s: %s", path, exc)
    return empty_ledger()


def save_ledger(data_dir: Path, user_id: str, ledger: dict[str, Any]) -> None:
    path = _ledger_path(data_dir, user_id)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(ledger, indent=2, sort_keys=True), encoding="utf-8")
    tmp.replace(path)


def bridge_media_hub_extensions(ledger: dict[str, Any], ext_mgr: Any) -> dict[str, Any]:
    """Synchronize AUDIO_EXTENSION entries between ``ledger`` and media_hub ``ExtensionManager``."""
    if ext_mgr is None or not hasattr(ext_mgr, "extensions"):
        return ledger

    ext_map = ext_mgr.extensions
    tombstones = ledger.get("tombstones") or {}
    entries = ledger.get("entries") or {}

    for raw_slug, deleted_at in tombstones.items():
        slug = str(raw_slug).removeprefix("audio:")
        if slug in ext_map and deleted_at >= 0 and hasattr(ext_mgr, "uninstall_extension"):
            try:
                ext_mgr.uninstall_extension(slug)
            except Exception as exc:  # noqa: BLE001
                _LOGGER.warning("Failed uninstalling tombstoned extension %s: %s", slug, exc)

    for raw_slug, entry in entries.items():
        if str(entry.get("kind") or "AUDIO_EXTENSION").upper() != "AUDIO_EXTENSION":
            continue
        slug = str(raw_slug).removeprefix("audio:")
        ext = ext_map.get(slug)
        if ext is not None:
            want_enabled = bool(entry.get("enabled", True))
            if bool(getattr(ext, "enabled", True)) != want_enabled and hasattr(ext_mgr, "set_enabled"):
                ext_mgr.set_enabled(slug, want_enabled)
            opts = entry.get("options")
            if isinstance(opts, dict) and opts and hasattr(ext_mgr, "update_settings"):
                ext_mgr.update_settings(slug, opts)

    now_ms = int(time.time() * 1000)
    for eid, ext in list(ext_map.items()):
        if eid in tombstones or f"audio:{eid}" in tombstones:
            continue
        manifest = getattr(ext, "manifest", None)
        version = str(getattr(manifest, "version", "0.0.0") or "0.0.0")
        current = entries.get(eid)
        if current is None or parse_semver(version) > parse_semver(current.get("version", "0.0.0")):
            entries[eid] = _normalize_entry(
                eid,
                {
                    "slug": eid,
                    "kind": "AUDIO_EXTENSION",
                    "version": version,
                    "repo_url": str(getattr(ext, "repo_url", "") or ""),
                    "bundle_sha256": str(getattr(ext, "sha256", "") or ""),
                    "enabled": bool(getattr(ext, "enabled", True)),
                    "options": dict(getattr(ext, "settings", {}) or {}),
                    "encrypted_secrets_blob": (current or {}).get("encrypted_secrets_blob", ""),
                    "approved_domains": list(getattr(manifest, "network_hosts", []) or []),
                    "updated_at_ms": int((current or {}).get("updated_at_ms") or now_ms),
                },
            )
    ledger["entries"] = entries
    return ledger


def bridge_hermes_music_extensions(ledger: dict[str, Any], user_id: str) -> dict[str, Any]:
    """Synchronize AUDIO_EXTENSION entries with hermes_hub music_extensions state when available."""
    try:
        from server.hermes_hub import music_extensions_runtime as mext
    except Exception as exc:  # noqa: BLE001
        _LOGGER.debug("hermes_hub music_extensions bridge unavailable: %s", exc)
        return ledger

    try:
        state = mext._read_state()
        bucket = mext._user_bucket(state, user_id)
        ext_map = bucket["extensions"]
        mutated = False

        for slug in list(ledger.get("tombstones") or {}):
            if slug in ext_map:
                ext_map.pop(slug, None)
                bucket["order"] = [x for x in bucket.get("order", []) if x != slug]
                mutated = True

        for slug, entry in (ledger.get("entries") or {}).items():
            if str(entry.get("kind") or "AUDIO_EXTENSION").upper() != "AUDIO_EXTENSION":
                continue
            existing = ext_map.get(slug)
            if existing is not None:
                want_enabled = bool(entry.get("enabled", True))
                if bool(existing.get("enabled", True)) != want_enabled:
                    existing["enabled"] = want_enabled
                    mutated = True
                if isinstance(entry.get("options"), dict) and entry["options"] != existing.get("settings"):
                    existing["settings"] = dict(entry["options"])
                    mutated = True

        if mutated:
            mext._write_state(state)
    except Exception as exc:  # noqa: BLE001
        _LOGGER.debug("Skipping hermes_hub music_extensions sync bridge: %s", exc)
    return ledger


def build_plugin_sync_router(state: Any, get_user: Any, data_dir: Path) -> APIRouter:
    """Create authenticated GET/POST `/api/v1/launcher/plugins/sync` routes."""
    router = APIRouter(tags=["launcher-plugin-sync"])
    user_auth = [Depends(get_user)]

    @router.get("/api/v1/launcher/plugins/catalog", dependencies=user_auth)
    async def get_plugin_catalog() -> dict[str, Any]:
        return load_plugin_catalog()

    @router.get("/api/v1/launcher/plugins/sync", dependencies=user_auth)
    async def get_plugin_sync(
        principal: AuthPrincipal = Depends(get_user),  # noqa: B008
    ) -> dict[str, Any]:
        ledger = load_ledger(data_dir, principal.user_id)
        ledger = bridge_media_hub_extensions(ledger, getattr(state, "extensions", None))
        ledger = bridge_hermes_music_extensions(ledger, principal.user_id)
        save_ledger(data_dir, principal.user_id, ledger)
        return ledger

    @router.post("/api/v1/launcher/plugins/sync", dependencies=user_auth)
    async def post_plugin_sync(
        payload: PluginSyncLedgerPayload,
        principal: AuthPrincipal = Depends(get_user),  # noqa: B008
    ) -> dict[str, Any]:
        server = load_ledger(data_dir, principal.user_id)
        merged = merge_ledgers(server, payload.model_dump())
        merged = bridge_media_hub_extensions(merged, getattr(state, "extensions", None))
        merged = bridge_hermes_music_extensions(merged, principal.user_id)
        save_ledger(data_dir, principal.user_id, merged)
        ws_bus = getattr(state, "ws_bus", None)
        if ws_bus is not None and hasattr(ws_bus, "broadcast"):
            await ws_bus.broadcast("extensions_updated", {"reason": "plugin_sync", "user_id": principal.user_id})
        return merged

    return router
