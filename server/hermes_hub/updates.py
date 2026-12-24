"""Universal OTA release checker & optional plugin catalog across Windows, Android, Android TV, and Web/PWA."""

from __future__ import annotations

import glob
import json
import logging
import os
import time
from typing import Any

import aiohttp
from aiohttp import web

from . import __version__
from .auth import request_user
from .pwa_registry import get_third_party_catalog_items, load_user_pwas
from .upstream import upstream

log = logging.getLogger("hub.updates")
updates_v1_routes = web.RouteTableDef()

_RELEASE_CACHE: dict[str, tuple[float, list[dict[str, Any]]]] = {}
CACHE_TTL_SEC = 300.0
SERVER_DIR = os.path.dirname(os.path.dirname(__file__))
REPO_ROOT = os.path.dirname(SERVER_DIR)
PLUGINS_DIR = os.path.join(SERVER_DIR, "plugins")
MONO_PLUGINS_DIR = os.path.join(REPO_ROOT, "plugins")


def _split_version(ver: str) -> tuple[list[int], str]:
    clean = str(ver or "").strip().lstrip("vV").split("+", 1)[0]
    core_str, _, pre_str = clean.partition("-")
    core: list[int] = []
    for part in core_str.split("."):
        digits = ""
        for ch in part:
            if ch.isdigit():
                digits += ch
            else:
                break
        core.append(int(digits) if digits else 0)
    return core, pre_str


def _is_newer_version(candidate: str, current: str) -> bool:
    """Return True strictly when candidate SemVer is newer than current."""
    cand_s = str(candidate or "").strip().lstrip("vV")
    curr_s = str(current or "").strip().lstrip("vV")
    if not cand_s or not curr_s or cand_s == curr_s:
        return False
    c_core, c_pre = _split_version(cand_s)
    k_core, k_pre = _split_version(curr_s)
    n = max(len(c_core), len(k_core))
    for i in range(n):
        cv = c_core[i] if i < len(c_core) else 0
        kv = k_core[i] if i < len(k_core) else 0
        if cv != kv:
            return cv > kv
    if c_pre == k_pre:
        return False
    if not c_pre:
        return True
    if not k_pre:
        return False
    return c_pre.split(".") > k_pre.split(".")


def _pick_asset(assets: list[dict[str, Any]], platform: str) -> dict[str, Any] | None:
    plat = platform.lower()
    apks = [
        a
        for a in assets
        if "plugin-" not in str(a.get("name") or "").lower() and str(a.get("name") or "").lower().endswith(".apk")
    ]
    if plat in ("android-tv", "androidtv"):
        for asset in apks:
            if "tv" in str(asset.get("name") or "").lower():
                return asset
        for asset in apks:
            if "android" in str(asset.get("name") or "").lower():
                return asset
        return apks[0] if apks else None
    if plat == "android":
        for asset in apks:
            name = str(asset.get("name") or "").lower()
            if "android" in name or "tv" not in name:
                return asset
        return apks[0] if apks else None
    for asset in assets:
        name = str(asset.get("name") or "").lower()
        if "plugin-" in name:
            continue
        if (
            plat == "windows"
            and "hub" not in name
            and (name.endswith(".exe") or name.endswith(".zip") or "windows" in name)
        ):
            return asset
    return None


def _pick_plugin_asset(assets: list[dict[str, Any]], plugin_id: str, platform: str) -> dict[str, Any] | None:
    pid = plugin_id.lower()
    plat = platform.lower()
    universal_match: dict[str, Any] | None = None
    for asset in assets:
        name = str(asset.get("name") or "").lower()
        if f"plugin-{pid}" not in name or not name.endswith(".zip"):
            continue
        if plat and plat in name:
            return asset
        if "universal" in name and universal_match is None:
            universal_match = asset
    return universal_match


async def _fetch_releases(repo: str) -> list[dict[str, Any]]:
    now = time.time()
    cached = _RELEASE_CACHE.get(repo)
    if cached and (now - cached[0]) < CACHE_TTL_SEC:
        return cached[1]
    try:
        url = f"https://api.github.com/repos/{repo}/releases?per_page=50"
        headers = {"User-Agent": "Hermes-Super-App-Updater", "Accept": "application/vnd.github.v3+json"}
        gh_tok = os.getenv("GITHUB_TOKEN", "").strip()
        if gh_tok:
            headers["Authorization"] = f"Bearer {gh_tok}"
        async with upstream.http.get(
            url,
            headers=headers,
            timeout=aiohttp.ClientTimeout(total=6),
        ) as resp:
            if resp.status == 200:
                data = await resp.json(content_type=None)
                if isinstance(data, list):
                    _RELEASE_CACHE[repo] = (now, data)
                    return data
    except Exception as exc:
        log.debug("GitHub release check skipped: %s", exc)
    return []


def _parse_simple_yaml_scalars(path: str) -> dict[str, str]:
    out: dict[str, str] = {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            if not line or line.startswith((" ", "\t", "#")) or ":" not in line:
                continue
            k, v = line.split(":", 1)
            key = k.strip()
            val = v.strip().strip('"').strip("'")
            if key and val and not val.startswith(("[", "{", "|", ">")):
                out[key] = val
    return out


def load_local_plugin_manifests() -> list[dict[str, Any]]:
    """Discover plugins from server/plugins/*/plugin.manifest.json and monorepo plugins/repository.json."""
    manifests: list[dict[str, Any]] = []
    seen_ids: set[str] = set()
    pattern = os.path.join(PLUGINS_DIR, "*", "plugin.manifest.json")
    for path in sorted(glob.glob(pattern)):
        try:
            with open(path, encoding="utf-8") as f:
                raw = json.load(f)
                if isinstance(raw, dict) and raw.get("id"):
                    pid = str(raw["id"]).strip().lower()
                    seen_ids.add(pid)
                    manifests.append(raw)
        except (OSError, ValueError) as exc:
            log.warning("Failed reading plugin manifest %s: %s", path, exc)

    repo_index = os.path.join(MONO_PLUGINS_DIR, "repository.json")
    if os.path.isfile(repo_index):
        try:
            with open(repo_index, encoding="utf-8") as f:
                index = json.load(f)
            for item in index.get("plugins") or [] if isinstance(index, dict) else []:
                if not isinstance(item, dict):
                    continue
                slug = str(item.get("slug") or item.get("id") or "").strip().lower()
                if not slug or slug in seen_ids:
                    continue
                cfg_path = os.path.join(MONO_PLUGINS_DIR, slug, "config.yaml")
                meta = _parse_simple_yaml_scalars(cfg_path) if os.path.isfile(cfg_path) else {}
                manifests.append(
                    {
                        "id": slug,
                        "slug": slug,
                        "name": str(item.get("name") or meta.get("name") or slug),
                        "version": str(item.get("version") or meta.get("version") or "1.0.0"),
                        "description": str(item.get("description") or meta.get("description") or ""),
                        "builtin": bool(item.get("builtin", True)),
                        "removable": bool(item.get("removable", False)),
                        "engine": str(meta.get("engine") or f"native:{slug}"),
                        "platforms": item.get("platforms") or ["universal"],
                        "url": str(item.get("url") or meta.get("url") or ""),
                    }
                )
                seen_ids.add(slug)
        except (OSError, ValueError) as exc:
            log.warning("Failed reading monorepo plugin repository %s: %s", repo_index, exc)
    return manifests


@updates_v1_routes.get("/api/v1/updates/check")
async def api_check_updates(request: web.Request) -> web.Response:
    """Return latest available release metadata for the requested platform & channel."""
    platform = str(request.query.get("platform") or "web").strip().lower()
    channel = str(request.query.get("channel") or "beta").strip().lower()
    current_ver = str(request.query.get("current") or __version__).strip().lstrip("vV")
    repo = os.getenv("GITHUB_REPOSITORY", "FaserF/smarthome-launcher").strip()
    releases = await _fetch_releases(repo)

    if not releases:
        return web.json_response(
            {
                "ok": True,
                "platform": platform,
                "channel": channel,
                "current_version": current_ver,
                "latest_version": current_ver,
                "has_update": False,
            }
        )

    if channel == "stable":
        filtered = [r for r in releases if not r.get("prerelease") and "b" not in str(r.get("tag_name", "")).lower()]
    elif channel == "beta":
        filtered = [r for r in releases if "dev" not in str(r.get("tag_name", "")).lower()]
    else:
        filtered = releases

    latest = (filtered or releases)[0]
    latest_ver = str(latest.get("tag_name") or "").lstrip("vV")
    asset = _pick_asset(list(latest.get("assets") or []), platform)
    return web.json_response(
        {
            "ok": True,
            "platform": platform,
            "channel": channel,
            "current_version": current_ver,
            "latest_version": latest_ver or current_ver,
            "has_update": _is_newer_version(latest_ver, current_ver),
            "release_url": latest.get("html_url", ""),
            "download_url": asset.get("browser_download_url") if asset else latest.get("html_url", ""),
            "asset_name": asset.get("name") if asset else "",
        }
    )


def _resolve_plugin_entry(
    item: dict[str, Any],
    releases: list[dict[str, Any]],
    repo: str,
    platform: str,
) -> dict[str, Any]:
    """Resolve active release tag & download URL for a plugin manifest."""
    pid = str(item["id"])
    platforms = [str(p).lower() for p in (item.get("platforms") or [])]
    norm_platforms = {p.replace("-", "") for p in platforms}
    eligible = platform == "all" or "universal" in norm_platforms or platform in norm_platforms
    entry = dict(item)
    entry["eligible"] = eligible
    target_plat = platform if platform != "all" else ""
    lookup_plat = target_plat or (
        "universal"
        if "universal" in norm_platforms and not item.get("binaries")
        else (platforms[0] if platforms else "windows")
    )

    matched_asset = None
    matched_release_tag = ""
    for rel in releases:
        matched_asset = _pick_plugin_asset(list(rel.get("assets") or []), pid, lookup_plat)
        if matched_asset:
            matched_release_tag = str(rel.get("tag_name") or "")
            break

    manifest_ver = str(item.get("version") or __version__).lstrip("vV")
    manifest_tag = str(item.get("release_tag") or "").strip()
    if not manifest_tag:
        latest = releases[0] if releases else {}
        manifest_tag = str(latest.get("tag_name") or f"v{manifest_ver}")

    fallback_plat = (
        "universal"
        if ("universal" in norm_platforms and not item.get("binaries"))
        else (platforms[0] if platforms else "universal")
    )
    fallback_name = f"hermes-plugin-{pid}-{fallback_plat}-{manifest_ver}.zip"
    active_tag = matched_release_tag or manifest_tag
    dl_url = (
        str(matched_asset.get("browser_download_url"))
        if matched_asset
        else f"https://github.com/{repo}/releases/download/{active_tag}/{fallback_name}"
    )
    entry["release_tag"] = active_tag
    entry["download_url"] = dl_url
    entry["sha256_url"] = f"{dl_url}.sha256"
    entry["asset_name"] = matched_asset.get("name") if matched_asset else fallback_name
    entry["latest_redirect_url"] = f"/api/v1/plugins/{pid}/latest?platform={lookup_plat}"
    return entry


@updates_v1_routes.get("/api/v1/plugins/catalog")
async def api_plugins_catalog(request: web.Request) -> web.Response:
    """List official optional plugins with platform eligibility and GitHub Release ZIP download URLs."""
    platform = str(request.query.get("platform") or "all").strip().lower().replace("-", "")
    repo = os.getenv("GITHUB_REPOSITORY", "FaserF/smarthome-launcher").strip()
    manifests = load_local_plugin_manifests()
    releases = await _fetch_releases(repo)
    catalog = [_resolve_plugin_entry(item, releases, repo, platform) for item in manifests]

    return web.json_response(
        {
            "ok": True,
            "platform": platform,
            "plugins": catalog,
            "third_party_apps": get_third_party_catalog_items(request_user(request) or ""),
            "pwa_apps": load_user_pwas(request_user(request) or ""),
        }
    )


@updates_v1_routes.get("/api/v1/plugins/{plugin_id}/latest")
async def api_plugin_latest_redirect(request: web.Request) -> web.Response:
    """Redirect directly to the newest GitHub Release asset that published this plugin."""
    plugin_id = str(request.match_info["plugin_id"]).strip().lower()
    platform = str(request.query.get("platform") or "all").strip().lower().replace("-", "")
    fmt = str(request.query.get("format") or "zip").strip().lower()
    repo = os.getenv("GITHUB_REPOSITORY", "FaserF/smarthome-launcher").strip()

    manifests = load_local_plugin_manifests()
    manifest = next((m for m in manifests if str(m.get("id") or "").strip().lower() == plugin_id), None)
    if manifest is None:
        return web.json_response({"ok": False, "error": f"Unknown plugin: {plugin_id}"}, status=404)

    releases = await _fetch_releases(repo)
    entry = _resolve_plugin_entry(manifest, releases, repo, platform)
    target = entry["sha256_url"] if fmt == "sha256" else entry["download_url"]
    raise web.HTTPFound(location=str(target))


@updates_v1_routes.post("/api/v1/updates/resolve")
async def api_resolve_store_update(request: web.Request) -> web.Response:
    """Optional cached store metadata resolver fallback for Android Launchers."""
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    from .updates_store_resolver import resolve_store_update

    result = await resolve_store_update(
        upstream.http,
        package_name=str(body.get("package_name") or ""),
        source_hint=str(body.get("source_hint") or "apkmirror"),
        slug=str(body.get("slug") or ""),
        arch=str(body.get("arch") or "arm64-v8a"),
    )
    return web.json_response(result)
