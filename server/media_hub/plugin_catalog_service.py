# SPDX-License-Identifier: GPL-3.0-only
"""Read-only official plugin catalog & changelog service for Media Hub / Web PWA."""

from __future__ import annotations

import json
import logging
from pathlib import Path
from typing import Any

_LOGGER = logging.getLogger("media_hub.plugin_catalog")
_DEFAULT_SITE_URL = "https://faserf.github.io/smarthome-launcher"
_DEFAULT_REPO_URL = "https://github.com/FaserF/smarthome-launcher"

_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}


def _resolve_plugins_dir(repo_root: Path | None = None) -> Path | None:
    candidates = []
    if repo_root is not None:
        candidates.append(repo_root / "plugins")
    here = Path(__file__).resolve()
    candidates.extend([here.parents[2] / "plugins", Path.cwd() / "plugins", Path("/app/plugins")])
    for cand in candidates:
        if (cand / "repository.json").is_file():
            return cand
    return None


def load_plugin_catalog(repo_root: Path | None = None) -> dict[str, Any]:
    """Load 1:1 catalog metadata from `plugins/repository.json` + `changelog-cache.json`."""
    plugins_dir = _resolve_plugins_dir(repo_root)
    if plugins_dir is None:
        return {
            "schema_version": "2.0",
            "site_url": _DEFAULT_SITE_URL,
            "repo_url": _DEFAULT_REPO_URL,
            "plugins": [],
            "audio_extensions": [],
        }

    repo_file = plugins_dir / "repository.json"
    cache_file = plugins_dir / "changelog-cache.json"
    mtime = repo_file.stat().st_mtime + (cache_file.stat().st_mtime if cache_file.is_file() else 0.0)
    cache_key = str(plugins_dir)
    cached = _CACHE.get(cache_key)
    if cached and cached[0] == mtime:
        return cached[1]

    try:
        repo = json.loads(repo_file.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        _LOGGER.warning("Failed reading repository.json: %s", exc)
        return {"schema_version": "2.0", "site_url": _DEFAULT_SITE_URL, "repo_url": _DEFAULT_REPO_URL, "plugins": [], "audio_extensions": []}

    changelog_cache: dict[str, Any] = {}
    if cache_file.is_file():
        try:
            changelog_cache = json.loads(cache_file.read_text(encoding="utf-8"))
        except (OSError, ValueError) as exc:
            _LOGGER.warning("Failed reading changelog-cache.json: %s", exc)

    repo_url = str(repo.get("url") or _DEFAULT_REPO_URL).rstrip("/")
    site_url = str(changelog_cache.get("site_url") or _DEFAULT_SITE_URL).rstrip("/")
    cached_plugins = changelog_cache.get("plugins") if isinstance(changelog_cache.get("plugins"), dict) else {}
    cached_audio = changelog_cache.get("audio_extensions") if isinstance(changelog_cache.get("audio_extensions"), dict) else {}

    plugins_out: list[dict[str, Any]] = []
    for entry in repo.get("plugins") or []:
        if not isinstance(entry, dict):
            continue
        slug = str(entry.get("slug") or "").strip()
        if not slug:
            continue
        rel_path = str(entry.get("path") or slug).strip("/")
        meta = cached_plugins.get(slug) if isinstance(cached_plugins.get(slug), dict) else {}
        docs_path = plugins_dir / rel_path / "DOCS.md"
        docs_md = ""
        if docs_path.is_file():
            try:
                docs_md = docs_path.read_text(encoding="utf-8")[:6000]
            except OSError:
                docs_md = ""
        plugins_out.append({
            "slug": slug,
            "name": str(entry.get("name") or slug),
            "version": str(entry.get("version") or "0.0.0"),
            "description": str(entry.get("description") or ""),
            "kind": str(entry.get("kind") or "hybrid"),
            "category": str(entry.get("category") or "general"),
            "engine": str(entry.get("engine") or ""),
            "virtual_app_id": entry.get("virtual_app_id"),
            "platforms": list(entry.get("platforms") or []),
            "platform_capabilities": dict(entry.get("platform_capabilities") or {}),
            "preset_defaults": dict(entry.get("preset_defaults") or {}),
            "facets": list(entry.get("facets") or []),
            "availability": str(entry.get("availability") or "default_on"),
            "core_protected": bool(entry.get("core_protected", False)),
            "removable": bool(entry.get("removable", True)),
            "updated_at": str(meta.get("updated_at") or ""),
            "created_at": str(meta.get("created_at") or ""),
            "commit_count": int(meta.get("commit_count") or 0),
            "changelog": list(meta.get("changelog") or []),
            "docs_markdown": docs_md,
            "store_url": str(meta.get("store_url") or f"{site_url}/store/{slug}/"),
            "docs_url": str(meta.get("docs_url") or f"{site_url}/docs/plugins/{slug}/"),
            "source_url": str(meta.get("source_url") or f"{repo_url}/tree/main/plugins/{rel_path}"),
            "issues_url": str(meta.get("issues_url") or f"{repo_url}/issues/new?title=%5BPlugin%3A+{slug}%5D+&labels=plugin"),
            "my_url": str(meta.get("my_url") or f"{site_url}/my/?redirect=plugin&slug={slug}"),
            "app_link": str(meta.get("app_link") or f"faserf-app://store/plugin/{slug}"),
        })

    audio_out: list[dict[str, Any]] = []
    audio_index = plugins_dir / str(repo.get("audio_extensions_index") or "audio-extensions/index.json").strip("/")
    if audio_index.is_file():
        try:
            raw_audio = json.loads(audio_index.read_text(encoding="utf-8"))
            for ext in raw_audio.get("extensions") or []:
                if not isinstance(ext, dict) or not ext.get("id"):
                    continue
                eid = str(ext["id"])
                ameta = cached_audio.get(eid) if isinstance(cached_audio.get(eid), dict) else {}
                audio_out.append({
                    **ext,
                    "updated_at": str(ameta.get("updated_at") or ""),
                    "commit_count": int(ameta.get("commit_count") or 0),
                    "changelog": list(ameta.get("changelog") or []),
                    "source_url": str(ameta.get("source_url") or repo_url),
                    "my_url": str(ameta.get("my_url") or f"{site_url}/my/?redirect=audio&id={eid}"),
                    "app_link": str(ameta.get("app_link") or f"faserf-app://store/audio/{eid}"),
                })
        except (OSError, ValueError) as exc:
            _LOGGER.warning("Failed reading audio extensions index: %s", exc)

    payload = {
        "schema_version": str(repo.get("schema_version") or "2.0"),
        "site_url": site_url,
        "repo_url": repo_url,
        "plugins": plugins_out,
        "audio_extensions": audio_out,
    }
    _CACHE[cache_key] = (mtime, payload)
    return payload
