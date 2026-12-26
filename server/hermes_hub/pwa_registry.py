"""Registry & live refresh routes for Optional PWA Apps and Custom Third-Party Repositories."""

from __future__ import annotations

import asyncio
import logging
import os
import re
import time
import uuid
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import DATA_DIR
from .live_sync import publish_sync_event
from .pg_state import read_namespace_map, register_state_file, write_namespace_map
from .pwa_inspector import inspect_pwa_url
from .security import is_safe_url
from .upstream import upstream

log = logging.getLogger("hub.pwa_registry")
pwa_routes = web.RouteTableDef()

PWA_APPS_FILE = os.path.join(DATA_DIR, "pwa_apps.json")
CUSTOM_REPOS_FILE = os.path.join(DATA_DIR, "custom_repos.json")
register_state_file("pwa_apps", PWA_APPS_FILE)
register_state_file("custom_repos", CUSTOM_REPOS_FILE)


def _load_json(path: str, default: Any) -> Any:
    ns = "custom_repos" if path == CUSTOM_REPOS_FILE else "pwa_apps"
    data = read_namespace_map(ns, path)
    return data if data else default


def _save_json(path: str, data: Any) -> None:
    ns = "custom_repos" if path == CUSTOM_REPOS_FILE else "pwa_apps"
    write_namespace_map(ns, path, data if isinstance(data, dict) else {})


def load_user_pwas(user_id: str) -> list[dict[str, Any]]:
    raw = _load_json(PWA_APPS_FILE, {})
    if isinstance(raw, dict):
        items = raw.get(str(user_id), [])
        return items if isinstance(items, list) else []
    return []


def save_user_pwas(user_id: str, apps: list[dict[str, Any]]) -> None:
    raw = _load_json(PWA_APPS_FILE, {})
    if not isinstance(raw, dict):
        raw = {}
    raw[str(user_id)] = apps
    _save_json(PWA_APPS_FILE, raw)


def load_custom_repos(user_id: str) -> list[dict[str, Any]]:
    raw = _load_json(CUSTOM_REPOS_FILE, {})
    if isinstance(raw, dict):
        items = raw.get(str(user_id), [])
        return items if isinstance(items, list) else []
    return []


def save_custom_repos(user_id: str, repos: list[dict[str, Any]]) -> None:
    raw = _load_json(CUSTOM_REPOS_FILE, {})
    if not isinstance(raw, dict):
        raw = {}
    raw[str(user_id)] = repos
    _save_json(CUSTOM_REPOS_FILE, raw)


def get_third_party_catalog_items(user_id: str) -> list[dict[str, Any]]:
    """Flatten enabled custom third-party repo apps/plugins into catalog entries."""
    out: list[dict[str, Any]] = []
    for repo in load_custom_repos(user_id):
        if repo.get("enabled") is False:
            continue
        rname = str(repo.get("name") or "Custom Repo")
        rid = str(repo.get("repo_id") or "")
        for app in repo.get("apps") or []:
            if not isinstance(app, dict) or not app.get("id"):
                continue
            entry = dict(app)
            entry["repo_id"] = rid
            entry["repo_name"] = rname
            entry["trust"] = "third_party_unverified"
            out.append(entry)
    return out


async def _fetch_repo_index(repo_url: str) -> dict[str, Any]:
    url = repo_url.strip()
    safe, reason = is_safe_url(url, allow_tailnet=True)
    if not safe:
        raise ValueError(f"Blocked repo URL: {reason}")
    async with upstream.http.get(
        url,
        headers={"Accept": "application/json", "User-Agent": "Hermes-Super-App-Repo/1.0"},
    ) as resp:
        if resp.status >= 400:
            raise ValueError(f"Repository returned HTTP {resp.status}")
        data = await resp.json(content_type=None)
    if not isinstance(data, dict) or not isinstance(data.get("apps"), list):
        raise ValueError("Repository JSON must contain an 'apps' array")
    return data


@pwa_routes.post("/api/v1/pwa/inspect")
async def api_inspect_pwa(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    url = str(body.get("url") or "").strip()
    if not url:
        return web.json_response({"error": "url required"}, status=400)
    try:
        info = await inspect_pwa_url(url)
        return web.json_response({"ok": True, "pwa": info})
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)


@pwa_routes.get("/api/v1/pwa/apps")
async def api_list_pwas(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    apps = await asyncio.to_thread(load_user_pwas, uid)
    return web.json_response({"ok": True, "apps": apps})


@pwa_routes.post("/api/v1/pwa/apps")
async def api_install_pwa(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    url = str(body.get("url") or "").strip()
    if not url:
        return web.json_response({"error": "url required"}, status=400)
    try:
        inspected = await inspect_pwa_url(url)
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)

    custom_id = re.sub(r"[^a-zA-Z0-9_-]", "", str(body.get("id") or "").strip())
    app_id = custom_id or inspected["id"]
    override_icon = str(body.get("icon_url") or "").strip()
    parent_id = str(body.get("parent_app_id") or "").strip()
    record = {
        **inspected,
        "id": app_id,
        "title": str(body.get("title") or inspected["title"]).strip()[:48],
        "icon_url": override_icon or inspected["icon_url"],
        "parent_app_id": parent_id,
        "url": url if parent_id else inspected["url"],
        "pinned": bool(body.get("pinned", False)),
        "trust": str(body.get("trust") or "local_pwa"),
        "installed_at": time.time(),
    }
    apps = await asyncio.to_thread(load_user_pwas, uid)
    apps = [a for a in apps if a.get("id") != app_id] + [record]
    if body.get("install_shortcuts") is True and not parent_id:
        for sc in inspected.get("shortcuts") or []:
            sc_name = str(sc.get("name") or "").strip()
            sc_url = str(sc.get("url") or "").strip()
            if not sc_name or not sc_url:
                continue
            sc_slug = re.sub(r"[^a-z0-9]+", "_", sc_name.lower()).strip("_")
            sc_id = f"{app_id}_{sc_slug}"
            sc_rec = {
                **record,
                "id": sc_id,
                "title": f"{record['title']}: {sc_name}"[:48],
                "url": sc_url,
                "icon_url": str(sc.get("icon_url") or record["icon_url"]),
                "parent_app_id": app_id,
                "shortcuts": [],
            }
            apps = [a for a in apps if a.get("id") != sc_id] + [sc_rec]
    await asyncio.to_thread(save_user_pwas, uid, apps)
    await publish_sync_event(uid, "apps.updated", {"action": "installed", "app": record})
    return web.json_response({"ok": True, "app": record})


@pwa_routes.post("/api/v1/pwa/apps/refresh")
async def api_refresh_pwas(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    apps = await asyncio.to_thread(load_user_pwas, uid)
    if not apps:
        return web.json_response({"ok": True, "apps": [], "updated": 0})

    async def _refresh_one(app: dict[str, Any]) -> dict[str, Any]:
        target_url = str(app.get("base_url") or app.get("url") or "")
        try:
            fresh = await inspect_pwa_url(target_url)
            return {
                **app,
                "version": fresh["version"],
                "version_source": fresh["version_source"],
                "online": fresh["online"],
                "icon_url": fresh["icon_url"] or app.get("icon_url", ""),
                "checked_at": fresh["checked_at"],
            }
        except Exception:
            return {**app, "online": False, "checked_at": time.time()}

    refreshed = list(await asyncio.gather(*[_refresh_one(a) for a in apps]))
    changed = sum(1 for old, new in zip(apps, refreshed, strict=False) if old.get("version") != new.get("version"))
    await asyncio.to_thread(save_user_pwas, uid, refreshed)
    if changed:
        await publish_sync_event(uid, "apps.updated", {"action": "refreshed", "changed": changed})
    return web.json_response({"ok": True, "apps": refreshed, "updated": changed})


@pwa_routes.delete("/api/v1/pwa/apps/{app_id}")
async def api_delete_pwa(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    app_id = request.match_info["app_id"]
    apps = await asyncio.to_thread(load_user_pwas, uid)
    next_apps = [a for a in apps if a.get("id") != app_id]
    if len(next_apps) == len(apps):
        return web.json_response({"error": "app not found"}, status=404)
    await asyncio.to_thread(save_user_pwas, uid, next_apps)
    await publish_sync_event(uid, "apps.updated", {"action": "removed", "app_id": app_id})
    return web.json_response({"ok": True, "removed": app_id})


@pwa_routes.get("/api/v1/repos")
async def api_list_repos(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    repos = await asyncio.to_thread(load_custom_repos, uid)
    return web.json_response({"ok": True, "repos": repos, "third_party_apps": get_third_party_catalog_items(uid)})


@pwa_routes.post("/api/v1/repos")
async def api_add_repo(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    repo_url = str(body.get("url") or "").strip()
    if not repo_url:
        return web.json_response({"error": "url required"}, status=400)
    try:
        index = await _fetch_repo_index(repo_url)
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)

    rid = f"repo_{uuid.uuid4().hex[:10]}"
    record = {
        "repo_id": rid,
        "url": repo_url,
        "name": str(index.get("name") or body.get("name") or repo_url)[:80],
        "description": str(index.get("description") or "")[:200],
        "enabled": True,
        "trust": "third_party_unverified",
        "apps": index.get("apps") or [],
        "updated_at": time.time(),
    }
    repos = await asyncio.to_thread(load_custom_repos, uid)
    repos = [r for r in repos if r.get("url") != repo_url] + [record]
    await asyncio.to_thread(save_custom_repos, uid, repos)
    return web.json_response({"ok": True, "repo": record})


@pwa_routes.patch("/api/v1/repos/{repo_id}")
async def api_toggle_repo(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    rid = request.match_info["repo_id"]
    body = await request.json()
    repos = await asyncio.to_thread(load_custom_repos, uid)
    updated = None
    for r in repos:
        if r.get("repo_id") == rid:
            if "enabled" in body:
                r["enabled"] = bool(body["enabled"])
            updated = r
    if not updated:
        return web.json_response({"error": "repo not found"}, status=404)
    await asyncio.to_thread(save_custom_repos, uid, repos)
    return web.json_response({"ok": True, "repo": updated})


@pwa_routes.delete("/api/v1/repos/{repo_id}")
async def api_delete_repo(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    rid = request.match_info["repo_id"]
    repos = await asyncio.to_thread(load_custom_repos, uid)
    next_repos = [r for r in repos if r.get("repo_id") != rid]
    if len(next_repos) == len(repos):
        return web.json_response({"error": "repo not found"}, status=404)
    await asyncio.to_thread(save_custom_repos, uid, next_repos)
    return web.json_response({"ok": True, "removed": rid})
