"""Server-side Music Extension Update Manager, GitHub Release Installer & Community Discovery."""

from __future__ import annotations

import logging
import os
import time
from typing import Any

import aiohttp
from aiohttp import web

from .auth import request_user
from .music_extensions import (
    _read_state,
    _user_bucket,
    _write_state,
    install_extension_zip_bytes,
)
from .security import is_safe_url

log = logging.getLogger("hub.music_ext_updater")
music_ext_updater_routes = web.RouteTableDef()

_DISCOVER_CACHE: dict[str, Any] = {"ts": 0.0, "items": []}


async def safe_download_zip(url: str) -> bytes:
    """Download an extension ZIP up to 5 MB, validating every redirect hop against SSRF."""
    cur = url.strip()
    async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=20.0)) as session:
        for _ in range(5):
            ok, reason = is_safe_url(cur, allow_tailnet=True)
            if not ok:
                raise ValueError(f"Blocked unsafe URL: {reason}")
            async with session.get(cur, allow_redirects=False, headers={"User-Agent": "HermesMusic/1.0"}) as resp:
                if 300 <= resp.status < 400 and resp.headers.get("Location"):
                    cur = resp.headers["Location"].strip()
                    continue
                if resp.status >= 400:
                    raise ValueError(f"Extension download HTTP {resp.status}")
                raw = await resp.read()
                if len(raw) > 5 * 1024 * 1024:
                    raise ValueError("Extension ZIP exceeds 5 MB limit")
                return raw
    raise ValueError("Too many redirects while downloading extension")


def _github_headers() -> dict[str, str]:
    headers = {"Accept": "application/vnd.github+json", "User-Agent": "HermesMusic/1.0"}
    gh_tok = os.getenv("GITHUB_TOKEN", "").strip()
    if gh_tok:
        headers["Authorization"] = f"Bearer {gh_tok}"
    return headers


async def _fetch_github_latest_zip(repo: str) -> tuple[str, str]:
    """Return (version, zip_download_url) for a GitHub owner/repo's latest release."""
    clean = repo.strip().strip("/")
    if "/" not in clean or " " in clean:
        raise ValueError("Invalid GitHub repository format (expected owner/repo)")
    api_url = f"https://api.github.com/repos/{clean}/releases/latest"
    async with (
        aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=10.0)) as session,
        session.get(api_url, headers=_github_headers()) as resp,
    ):
            if resp.status >= 400:
                raise ValueError(f"GitHub release lookup HTTP {resp.status} for {clean}")
            data = await resp.json(content_type=None)
    tag = str(data.get("tag_name") or "").lstrip("v")
    for asset in data.get("assets") or []:
        if isinstance(asset, dict) and str(asset.get("name") or "").endswith(".zip"):
            dl = str(asset.get("browser_download_url") or "").strip()
            if dl:
                return tag or "latest", dl
    raise ValueError(f"No .zip asset found in latest release of {clean}")


def _install_preserving_state(
    uid: str | None,
    raw: bytes,
    *,
    source_url: str = "",
    source_repo: str = "",
) -> dict[str, Any]:
    prev_state = _read_state()
    prev_bucket = _user_bucket(prev_state, uid)
    prev_exts = dict(prev_bucket.get("extensions") or {})
    res = install_extension_zip_bytes(uid, raw, approved=True)
    ext = res.get("extension") or {}
    ext_id = str(ext.get("id") or "")
    if ext_id:
        state = _read_state()
        bucket = _user_bucket(state, uid)
        rec = bucket["extensions"].get(ext_id) or {}
        if ext_id in prev_exts:
            old = prev_exts[ext_id]
            if isinstance(old.get("settings"), dict):
                rec["settings"] = old["settings"]
            if isinstance(old.get("storage"), dict):
                rec["storage"] = old["storage"]
            rec["enabled"] = bool(old.get("enabled", True))
        if source_url:
            rec["source_url"] = source_url
        if source_repo:
            rec["source_repo"] = source_repo
        bucket["extensions"][ext_id] = rec
        _write_state(state)
        res["extension"] = rec
    return res


@music_ext_updater_routes.get("/api/v1/hermes_music/extensions/discover")
async def api_discover_music_extensions(request: web.Request) -> web.Response:
    """Discover community music extensions via GitHub topic (cached 10 minutes)."""
    now = time.time()
    if _DISCOVER_CACHE["items"] and (now - float(_DISCOVER_CACHE["ts"])) < 600:
        return web.json_response({"ok": True, "items": _DISCOVER_CACHE["items"]})
    items: list[dict[str, Any]] = []
    try:
        url = "https://api.github.com/search/repositories?q=topic:myspoti-extension&sort=stars&per_page=12"
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=8.0)) as session:
            async with session.get(url, headers=_github_headers()) as resp:
                if resp.status == 200:
                    data = await resp.json(content_type=None)
                    for it in (data.get("items") or []) if isinstance(data, dict) else []:
                        if isinstance(it, dict) and it.get("full_name"):
                            items.append({
                                "repo": str(it["full_name"]),
                                "name": str(it.get("name") or it["full_name"]),
                                "description": str(it.get("description") or "")[:180],
                                "stars": int(it.get("stargazers_count") or 0),
                                "url": str(it.get("html_url") or ""),
                            })
        if items:
            _DISCOVER_CACHE["ts"] = now
            _DISCOVER_CACHE["items"] = items
    except Exception as exc:
        log.debug("Community extension discovery skipped: %s", exc)
    return web.json_response({"ok": True, "items": items or _DISCOVER_CACHE["items"]})


@music_ext_updater_routes.post("/api/v1/hermes_music/extensions/install-github")
async def api_install_from_github(request: web.Request) -> web.Response:
    """Install a community extension onto jarvis-hub directly from a GitHub owner/repo."""
    uid = request_user(request)
    body = await request.json()
    repo = str((body or {}).get("repo") or "").strip()
    try:
        _, dl_url = await _fetch_github_latest_zip(repo)
        raw = await safe_download_zip(dl_url)
        res = _install_preserving_state(uid, raw, source_url=dl_url, source_repo=repo)
        return web.json_response(res)
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)


@music_ext_updater_routes.post("/api/v1/hermes_music/extensions/check-updates")
async def api_check_extension_updates(request: web.Request) -> web.Response:
    """Check registered repos and GitHub source_repo releases for newer extension versions."""
    uid = request_user(request)
    state = _read_state()
    bucket = _user_bucket(state, uid)
    catalog_by_id = {
        str(it.get("id")): it
        for r in (bucket.get("repos") or [])
        if isinstance(r, dict)
        for it in (r.get("items") or [])
        if isinstance(it, dict) and it.get("id")
    }
    updates: list[dict[str, Any]] = []
    for eid, rec in (bucket.get("extensions") or {}).items():
        if not isinstance(rec, dict):
            continue
        cur_ver = str(rec.get("version") or "0.0.0")
        latest_ver = ""
        update_url = ""
        if eid in catalog_by_id:
            cat = catalog_by_id[eid]
            latest_ver = str(cat.get("version") or "")
            update_url = str(cat.get("url") or "")
        elif rec.get("source_repo"):
            try:
                latest_ver, update_url = await _fetch_github_latest_zip(str(rec["source_repo"]))
            except Exception as exc:
                log.debug("Update check skipped for %s: %s", eid, exc)
        if latest_ver and latest_ver != cur_ver and update_url:
            rec["update_available"] = True
            rec["latest_version"] = latest_ver
            rec["update_url"] = update_url
            updates.append({"id": eid, "name": rec.get("name"), "current_version": cur_ver, "latest_version": latest_ver, "update_url": update_url})
        else:
            rec["update_available"] = False
    _write_state(state)
    return web.json_response({"ok": True, "updates": updates})


@music_ext_updater_routes.post("/api/v1/hermes_music/extensions/update-all")
async def api_update_all_extensions(request: web.Request) -> web.Response:
    """Download and apply all pending extension updates on jarvis-hub."""
    uid = request_user(request)
    state = _read_state()
    bucket = _user_bucket(state, uid)
    updated: list[str] = []
    errors: list[dict[str, str]] = []
    for eid, rec in list((bucket.get("extensions") or {}).items()):
        if not isinstance(rec, dict) or not rec.get("update_url"):
            continue
        try:
            raw = await safe_download_zip(str(rec["update_url"]))
            _install_preserving_state(uid, raw, source_url=str(rec["update_url"]), source_repo=str(rec.get("source_repo") or ""))
            updated.append(eid)
        except Exception as exc:
            errors.append({"id": eid, "error": str(exc)})
    return web.json_response({"ok": True, "updated": updated, "errors": errors})
