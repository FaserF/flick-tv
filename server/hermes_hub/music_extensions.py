"""Hermes Music extensions hook runner and management API routes."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import shutil
import time
from typing import Any

import aiohttp
from aiohttp import web

from .auth import request_user
from .music_extensions_runtime import (  # noqa: F401
    EXT_DIR,
    EXT_STATE_FILE,
    _build_host_context,
    _exec_sandbox,
    _read_state,
    _user_bucket,
    _write_state,
    install_extension_bundle,
    install_extension_zip_bytes,
    list_user_extensions,
    music_ext_routes,
)
from .pg_state import read_namespace_map, write_namespace_map
from .security import is_safe_url

log = logging.getLogger("hub.music_extensions")

async def _apply_sandbox_mutations(uid: str, bucket: dict[str, Any], muts: dict[str, Any]) -> None:
    if not isinstance(muts, dict):
        return
    if muts.get("playlists"):
        pls = list(bucket.get("playlists") or [])
        for op in muts["playlists"]:
            if isinstance(op, dict):
                pls.insert(0, {**op, "ts": int(time.time())})
        bucket["playlists"] = pls[:50]
    if muts.get("library"):
        from . import music_library

        lib_path = music_library.OFFLINE_LIBRARY_FILE
        lib = read_namespace_map("hermes_music_offline_library", lib_path)
        items = list(lib.get(uid) or [])
        for op in muts["library"]:
            if isinstance(op, dict) and op.get("op") == "save" and isinstance(op.get("track"), dict):
                items.insert(0, op["track"])
            elif isinstance(op, dict) and op.get("op") == "remove":
                tid = str(op.get("trackId") or "")
                items = [x for x in items if x.get("id") != tid and x.get("uri") != tid]
        lib[uid] = items[:200]
        write_namespace_map("hermes_music_offline_library", lib_path, lib)
    if muts.get("playback"):
        from .media_sync import apply_media_command

        for cmd in muts["playback"]:
            if isinstance(cmd, dict) and cmd.get("action"):
                await apply_media_command(uid, cmd)


async def run_music_hook(
    user_id: str | None,
    hook_name: str,
    hook_input: dict[str, Any],
    *,
    locale: str = "en",
    first_answer_only: bool = True,
) -> list[dict[str, Any]]:
    """Run all eligible enabled extensions in user order for [hook_name], isolating script vs network errors."""
    uid = str(user_id or "default")
    state = _read_state()
    bucket = _user_bucket(state, uid)
    order: list[str] = list(bucket.get("order") or [])
    ext_map: dict[str, Any] = dict(bucket.get("extensions") or {})
    ordered_ids = [eid for eid in order if eid in ext_map] + [eid for eid in ext_map if eid not in order]

    answers: list[dict[str, Any]] = []
    mutated = False
    for eid in ordered_ids:
        rec = ext_map[eid]
        if not rec.get("enabled"):
            continue
        ext_dir = os.path.join(EXT_DIR, uid, eid)
        m_path = os.path.join(ext_dir, "manifest.json")
        c_path = os.path.join(ext_dir, rec.get("main") or "main.js")
        def _load_ext(mp: str = m_path, cp: str = c_path) -> tuple[dict[str, Any], str] | None:
            if not (os.path.isfile(mp) and os.path.isfile(cp)):
                return None
            with open(mp, encoding="utf-8") as mf, open(cp, encoding="utf-8") as cf:
                return json.load(mf), cf.read()

        loaded = await asyncio.to_thread(_load_ext)
        if loaded is None:
            continue
        manifest, code = loaded

        host_ctx = _build_host_context(uid, manifest, bucket)
        res = await _exec_sandbox(
            manifest,
            code,
            hook_name,
            hook_input,
            rec.get("settings") or {},
            rec.get("storage") or {},
            locale,
            host_context=host_ctx,
        )
        mutated = True
        if isinstance(res.get("storage"), dict):
            rec["storage"] = res["storage"]
        if res.get("ok"):
            rec["failure_streak"] = 0
            if isinstance(res.get("mutations"), dict):
                await _apply_sandbox_mutations(uid, bucket, res["mutations"])
            if res.get("result") is not None:
                answers.append({"extension_id": eid, "extension_name": rec["name"], "result": res["result"], "outcome": res.get("outcome")})
                bucket["logs"].append(f"{hook_name} answered by {rec['name']}")
                if first_answer_only:
                    break
        else:
            err_msg = str(res.get("error") or "Hook failed")[:200]
            rec["last_error"] = err_msg
            bucket["logs"].append(f"{rec['name']} error: {err_msg}")
            if not res.get("network"):
                rec["failure_streak"] = int(rec.get("failure_streak") or 0) + 1
                if rec["failure_streak"] >= 3:
                    rec["enabled"] = False
    if mutated:
        bucket["logs"] = list(bucket["logs"])[-80:]
        _write_state(state)
    return answers


@music_ext_routes.get("/api/v1/hermes_music/extensions")
async def api_list_music_extensions(request: web.Request) -> web.Response:
    return web.json_response(list_user_extensions(request_user(request)))


@music_ext_routes.post("/api/v1/hermes_music/extensions/install")
async def api_install_hermes_music_extension(request: web.Request) -> web.Response:
    """Install a Music extension from inline manifest+code or remote ZIP URL after permission check."""
    uid = request_user(request)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)

    approved = bool(body.get("approved", True))
    url = str(body.get("url") or "").strip()
    try:
        if url:
            from .music_ext_updater import safe_download_zip

            raw = await safe_download_zip(url)
            result = install_extension_zip_bytes(uid, raw, approved=approved)
            return web.json_response(result)

        manifest = body.get("manifest")
        code = str(body.get("code") or "")
        result = install_extension_bundle(uid, manifest=manifest, code=code, approved=approved)
        return web.json_response(result)
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)


@music_ext_routes.patch("/api/v1/hermes_music/extensions/{ext_id}")
async def api_update_hermes_music_extension(request: web.Request) -> web.Response:
    uid = request_user(request)
    ext_id = request.match_info["ext_id"]
    body = await request.json()
    state = _read_state()
    bucket = _user_bucket(state, uid)
    rec = bucket["extensions"].get(ext_id)
    if not rec:
        return web.json_response({"error": "extension not found"}, status=404)
    if "enabled" in body:
        rec["enabled"] = bool(body["enabled"])
        rec["failure_streak"] = 0
    if isinstance(body.get("settings"), dict):
        rec["settings"] = {**dict(rec.get("settings") or {}), **body["settings"]}
    _write_state(state)
    return web.json_response({"ok": True, "extension": rec})


@music_ext_routes.post("/api/v1/hermes_music/extensions/order")
async def api_reorder_music_extensions(request: web.Request) -> web.Response:
    uid = request_user(request)
    body = await request.json()
    order = [str(x) for x in (body.get("order") or []) if str(x).strip()]
    state = _read_state()
    bucket = _user_bucket(state, uid)
    bucket["order"] = order
    _write_state(state)
    return web.json_response(list_user_extensions(uid))


@music_ext_routes.delete("/api/v1/hermes_music/extensions/{ext_id}")
async def api_delete_hermes_music_extension(request: web.Request) -> web.Response:
    uid = request_user(request)
    ext_id = request.match_info["ext_id"]
    state = _read_state()
    bucket = _user_bucket(state, uid)
    removed = bucket["extensions"].pop(ext_id, None)
    bucket["order"] = [x for x in bucket["order"] if x != ext_id]
    _write_state(state)
    if isinstance(removed, dict) and ext_id and "/" not in ext_id and "\\" not in ext_id and ".." not in ext_id:
        uid_clean = os.path.basename(str(uid or "default"))

        def _rm_ext_dir() -> None:
            ext_root = os.path.realpath(EXT_DIR)
            target_dir = os.path.realpath(os.path.join(EXT_DIR, uid_clean, ext_id))
            if not target_dir.startswith(ext_root + os.sep):
                return
            if os.path.isdir(target_dir):
                shutil.rmtree(target_dir)
            elif os.path.isfile(target_dir):
                os.remove(target_dir)

        try:
            await asyncio.to_thread(_rm_ext_dir)
        except OSError as exc:
            log.debug("Failed removing uninstalled extension dir for %s: %s", ext_id, exc)
    return web.json_response(list_user_extensions(uid))


def _normalize_repo_items(raw: Any, repo_url: str) -> tuple[str, list[dict[str, Any]]]:
    repo_name = repo_url.split("/")[2] if "://" in repo_url else "Music Repo"
    raw_items = raw
    if isinstance(raw, dict):
        repo_name = str(raw.get("name") or raw.get("title") or repo_name)[:80]
        raw_items = raw.get("extensions") or raw.get("apps") or raw.get("items") or []
    items: list[dict[str, Any]] = []
    for entry in raw_items if isinstance(raw_items, list) else []:
        if not isinstance(entry, dict):
            continue
        dl_url = str(entry.get("download_url") or entry.get("zip_url") or entry.get("url") or "").strip()
        if not dl_url:
            continue
        items.append(
            {
                "id": str(entry.get("id") or entry.get("name") or dl_url)[:80],
                "name": str(entry.get("name") or entry.get("id") or "Extension")[:60],
                "version": str(entry.get("version") or "1.0.0")[:24],
                "author": str(entry.get("author") or repo_name)[:60],
                "description": str(entry.get("description") or "")[:200],
                "category": str(entry.get("category") or "other")[:32],
                "url": dl_url,
                "repo_url": repo_url,
            }
        )
    return repo_name, items


@music_ext_routes.get("/api/v1/hermes_music/extensions/repos")
async def api_list_hermes_music_repos(request: web.Request) -> web.Response:
    uid = request_user(request)
    state = _read_state()
    bucket = _user_bucket(state, uid)
    repos = [r for r in (bucket.get("repos") or []) if isinstance(r, dict)]
    catalog = [it for r in repos for it in (r.get("items") or []) if isinstance(it, dict)]
    return web.json_response({"ok": True, "repos": repos, "catalog": catalog})


@music_ext_routes.post("/api/v1/hermes_music/extensions/repos")
async def api_add_hermes_music_repo(request: web.Request) -> web.Response:
    """Register or refresh a Music/Myspoti extension repository index URL."""
    uid = request_user(request)
    body = await request.json()
    url = str((body or {}).get("url") or "").strip()
    ok, reason = is_safe_url(url, allow_tailnet=True)
    if not ok:
        return web.json_response({"error": f"Blocked unsafe repo URL: {reason}"}, status=400)
    raw: Any = body.get("index")
    if raw is None:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=10.0)) as session:
            async with session.get(url, headers={"Accept": "application/json"}, allow_redirects=False) as resp:
                if 300 <= resp.status < 400:
                    return web.json_response({"error": "Repo index redirect blocked"}, status=400)
                if resp.status >= 400:
                    return web.json_response({"error": f"Repo index HTTP {resp.status}"}, status=400)
                raw = await resp.json(content_type=None)
    repo_name, items = _normalize_repo_items(raw, url)
    state = _read_state()
    bucket = _user_bucket(state, uid)
    repos = [r for r in (bucket.get("repos") or []) if isinstance(r, dict) and r.get("url") != url]
    repos.insert(0, {"url": url, "name": repo_name, "items": items, "updated_at": int(time.time())})
    bucket["repos"] = repos[:25]
    _write_state(state)
    catalog = [it for r in bucket["repos"] for it in (r.get("items") or []) if isinstance(it, dict)]
    return web.json_response({"ok": True, "repos": bucket["repos"], "catalog": catalog})


@music_ext_routes.delete("/api/v1/hermes_music/extensions/repos")
async def api_remove_hermes_music_repo(request: web.Request) -> web.Response:
    uid = request_user(request)
    url = str(request.query.get("url") or "").strip()
    state = _read_state()
    bucket = _user_bucket(state, uid)
    bucket["repos"] = [r for r in (bucket.get("repos") or []) if isinstance(r, dict) and r.get("url") != url]
    _write_state(state)
    catalog = [it for r in bucket["repos"] for it in (r.get("items") or []) if isinstance(it, dict)]
    return web.json_response({"ok": True, "repos": bucket["repos"], "catalog": catalog})


@music_ext_routes.post("/api/v1/hermes_music/extensions/{ext_id}/page")
async def api_hermes_music_extension_page(request: web.Request) -> web.Response:
    """Execute extension webview.page (`page` or `message`) hook for a specific extension."""
    uid = str(request_user(request) or "default")
    ext_id = request.match_info["ext_id"]
    body = await request.json() if request.can_read_body else {}
    hook = str((body or {}).get("hook") or "page").strip()
    if hook not in ("page", "message"):
        return web.json_response({"error": "hook must be 'page' or 'message'"}, status=400)
    state = _read_state()
    bucket = _user_bucket(state, uid)
    rec = bucket["extensions"].get(ext_id)
    if not rec:
        return web.json_response({"error": "extension not found"}, status=404)
    ext_dir = os.path.join(EXT_DIR, uid, ext_id)
    m_path = os.path.join(ext_dir, "manifest.json")
    c_path = os.path.join(ext_dir, rec.get("main") or "main.js")
    def _load_page_ext() -> tuple[dict[str, Any], str] | None:
        if not (os.path.isfile(m_path) and os.path.isfile(c_path)):
            return None
        with open(m_path, encoding="utf-8") as mf, open(c_path, encoding="utf-8") as cf:
            return json.load(mf), cf.read()

    loaded_page = await asyncio.to_thread(_load_page_ext)
    if loaded_page is None:
        return web.json_response({"error": "extension files missing"}, status=404)
    manifest, code = loaded_page
    host_ctx = _build_host_context(uid, manifest, bucket)
    res = await _exec_sandbox(
        manifest,
        code,
        hook,
        (body or {}).get("input") or {},
        rec.get("settings") or {},
        rec.get("storage") or {},
        "en",
        host_context=host_ctx,
    )
    if isinstance(res.get("storage"), dict):
        rec["storage"] = res["storage"]
        _write_state(state)
    return web.json_response({"ok": bool(res.get("ok")), "page": res.get("result"), "logs": res.get("logs"), "error": res.get("error")})


@music_ext_routes.get("/api/v1/launcher/plugins/sync")
async def api_get_launcher_plugin_sync(request: web.Request) -> web.Response:
    """Return merged plugin sync ledger (aiohttp parity for standalone hermes_hub mode)."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    from pathlib import Path

    from server.media_hub.routes_plugin_sync import (
        bridge_hermes_music_extensions,
        load_ledger,
        save_ledger,
    )

    from .config import DATA_DIR

    data_dir = Path(DATA_DIR)
    ledger = load_ledger(data_dir, uid)
    ledger = bridge_hermes_music_extensions(ledger, uid)
    save_ledger(data_dir, uid, ledger)
    return web.json_response(ledger)


@music_ext_routes.post("/api/v1/launcher/plugins/sync")
async def api_post_launcher_plugin_sync(request: web.Request) -> web.Response:
    """Merge incoming plugin sync ledger and bridge AUDIO_EXTENSION state (aiohttp parity)."""
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)
    from pathlib import Path

    from server.media_hub.routes_plugin_sync import (
        bridge_hermes_music_extensions,
        load_ledger,
        merge_ledgers,
        save_ledger,
    )

    from .config import DATA_DIR

    data_dir = Path(DATA_DIR)
    server = load_ledger(data_dir, uid)
    merged = merge_ledgers(server, body)
    merged = bridge_hermes_music_extensions(merged, uid)
    save_ledger(data_dir, uid, merged)
    return web.json_response(merged)
