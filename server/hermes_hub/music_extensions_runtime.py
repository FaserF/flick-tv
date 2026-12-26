"""Music / Orpheon / Myspoti Extension API v1 registry, permission validator & sandbox runner."""

from __future__ import annotations

import asyncio
import contextlib
import io
import json
import logging
import os
import re
import time
import zipfile
from typing import Any

from aiohttp import web

from .config import DATA_DIR
from .pg_state import read_namespace_map, register_state_file, write_namespace_map

log = logging.getLogger("hub.hermes_music_ext")
music_ext_routes = web.RouteTableDef()

EXT_DIR = os.path.join(DATA_DIR, "music_extensions")
EXT_STATE_FILE = os.path.join(DATA_DIR, "music_extensions_state.json")
register_state_file("music_extensions_state", EXT_STATE_FILE)
SANDBOX_HOST = os.path.join(
    os.path.dirname(os.path.dirname(__file__)), "plugins", "music", "runtime", "sandbox_host.mjs"
)
if not os.access(SANDBOX_HOST, os.R_OK) and os.path.isfile(os.path.join(DATA_DIR, "sandbox_host.mjs")):
    SANDBOX_HOST = os.path.join(DATA_DIR, "sandbox_host.mjs")

_ID_RE = re.compile(r"^[a-z][a-z0-9_]*(\.[a-z0-9_]+)+$")
_KNOWN_ACTIONS = {
    "network", "storage", "notify", "lyrics.provide", "lyrics.romanize", "audio.source", "download.source",
    "trackinfo.provide", "home.sections", "search.provide", "menu.items", "player.buttons",
    "webview.page", "settings.page", "settings.section", "ui.style", "library.read", "library.write",
    "playlists.write", "playback.events", "playback.control", "spotify.catalog",
}
_CRITICAL_ACTIONS = {"audio.source", "download.source", "library.write", "playlists.write", "playback.control"}


def validate_hermes_music_manifest(manifest: dict[str, Any]) -> tuple[bool, str, dict[str, Any]]:
    """Validate Music / Myspoti manifest.json and summarize critical permissions for UI approval."""
    if not isinstance(manifest, dict):
        return False, "manifest must be a JSON object", {}
    ext_id = str(manifest.get("id") or "").strip()
    if not _ID_RE.match(ext_id):
        return False, f"Invalid extension id '{ext_id}' (expected reverse domain)", {}
    name = str(manifest.get("name") or "").strip()
    if not (1 <= len(name) <= 40):
        return False, "Extension name must be 1..40 characters", {}
    main_js = str(manifest.get("main") or "main.js").strip()
    if "/" in main_js or "\\" in main_js or not main_js.endswith(".js"):
        return False, "main must be a root .js file", {}
    actions = manifest.get("actions")
    if not isinstance(actions, list) or not actions:
        legacy_actions: list[dict[str, Any]] = []
        for p in manifest.get("provides") or []:
            pname = str(p or "").strip()
            mapped = {
                "lyrics": "lyrics.provide",
                "audio": "audio.source",
                "download": "download.source",
                "trackinfo": "trackinfo.provide",
                "home": "home.sections",
                "search": "search.provide",
            }.get(pname, pname)
            if mapped in _KNOWN_ACTIONS:
                legacy_actions.append({"name": mapped, "why": f"Legacy capability: {mapped}"})
        perms = manifest.get("permissions")
        if isinstance(perms, dict) and isinstance(perms.get("network"), list) and perms["network"]:
            legacy_actions.append({"name": "network", "hosts": perms["network"], "why": "Network access"})
        if legacy_actions:
            manifest["actions"] = legacy_actions
            actions = legacy_actions
    if not isinstance(actions, list) or not actions:
        return False, "actions array required", {}

    critical_warnings: list[str] = []
    for act in actions:
        if not isinstance(act, dict):
            return False, "each action entry must be an object", {}
        aname = str(act.get("name") or "").strip()
        why = str(act.get("why") or "").strip()
        if aname not in _KNOWN_ACTIONS:
            return False, f"Unknown action: {aname}", {}
        if not (1 <= len(why) <= 80):
            return False, f"Action {aname} missing 1..80 char 'why' reason", {}
        if aname == "network":
            hosts = act.get("hosts")
            if not isinstance(hosts, list) or not hosts:
                return False, "network action requires non-empty hosts list", {}
            for h in hosts:
                hs = str(h).strip().lower()
                if hs == "*":
                    critical_warnings.append("Can contact any public website (*)")
                elif hs == "localhost" or "://" in hs or "/" in hs or ":" in hs:
                    return False, f"Invalid host pattern: {hs}", {}
        if aname in _CRITICAL_ACTIONS:
            critical_warnings.append(f"{aname}: {why}")

    return True, "", {"id": ext_id, "name": name, "critical_warnings": critical_warnings, "main": main_js}


def _read_state() -> dict[str, Any]:
    return read_namespace_map("music_extensions_state", EXT_STATE_FILE)


def _write_state(data: dict[str, Any]) -> None:
    write_namespace_map("music_extensions_state", EXT_STATE_FILE, data)


def _user_bucket(state: dict[str, Any], user_id: str | None) -> dict[str, Any]:
    uid = str(user_id or "default")
    bucket = state.setdefault(uid, {})
    bucket.setdefault("extensions", {})
    bucket.setdefault("repos", [])
    bucket.setdefault("order", [])
    bucket.setdefault("logs", [])
    return bucket


def list_user_extensions(user_id: str | None) -> dict[str, Any]:
    state = _read_state()
    bucket = _user_bucket(state, user_id)
    order: list[str] = list(bucket.get("order") or [])
    ext_map: dict[str, Any] = dict(bucket.get("extensions") or {})
    ordered_ids = [eid for eid in order if eid in ext_map] + [eid for eid in ext_map if eid not in order]
    items = [ext_map[eid] for eid in ordered_ids]
    return {"ok": True, "extensions": items, "repos": list(bucket.get("repos") or []), "logs": list(bucket.get("logs") or [])[-30:]}


def install_extension_bundle(
    user_id: str | None,
    *,
    manifest: dict[str, Any],
    code: str,
    approved: bool = True,
) -> dict[str, Any]:
    """Validate and persist an extension (manifest.json + main.js) for [user_id]."""
    ok, err, summary = validate_hermes_music_manifest(manifest)
    if not ok:
        raise ValueError(err)
    if not approved:
        return {"ok": False, "requires_approval": True, "summary": summary, "manifest": manifest}

    uid = str(user_id or "default")
    ext_id = summary["id"]
    target_dir = os.path.join(EXT_DIR, uid, ext_id)
    os.makedirs(target_dir, exist_ok=True)
    with open(os.path.join(target_dir, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=2, ensure_ascii=False)
    with open(os.path.join(target_dir, summary["main"]), "w", encoding="utf-8") as f:
        f.write(code)

    state = _read_state()
    bucket = _user_bucket(state, uid)
    prev = bucket["extensions"].get(ext_id) or {}
    bucket["extensions"][ext_id] = {
        "id": ext_id,
        "name": manifest["name"],
        "version": str(manifest.get("version") or "1.0.0"),
        "versionCode": int(manifest.get("versionCode") or 1),
        "author": str(manifest.get("author") or "Community"),
        "description": str(manifest.get("description") or ""),
        "category": str(manifest.get("category") or "other"),
        "actions": manifest.get("actions") or [],
        "settings_schema": manifest.get("settings") or [],
        "settings": dict(prev.get("settings") or {}),
        "storage": dict(prev.get("storage") or {}),
        "ui": manifest.get("ui"),
        "enabled": True,
        "failure_streak": 0,
        "last_error": "",
        "main": summary["main"],
        "installed_at": int(time.time()),
    }
    if ext_id not in bucket["order"]:
        bucket["order"].insert(0, ext_id)
    _write_state(state)
    return {"ok": True, "extension": bucket["extensions"][ext_id]}


def install_extension_zip_bytes(user_id: str | None, zip_bytes: bytes, *, approved: bool = True) -> dict[str, Any]:
    """Unpack a standard Music `.zip` extension package safely and install it."""
    if len(zip_bytes) > 5 * 1024 * 1024:
        raise ValueError("Extension ZIP exceeds 5 MB limit")
    with zipfile.ZipFile(io.BytesIO(zip_bytes)) as zf:
        total_uncompressed = sum(info.file_size for info in zf.infolist())
        if total_uncompressed > 10 * 1024 * 1024:
            raise ValueError("Extension ZIP uncompressed size exceeds 10 MB limit")
        if "manifest.json" not in zf.namelist():
            raise ValueError("Extension ZIP missing root manifest.json")
        manifest = json.loads(zf.read("manifest.json").decode("utf-8"))
        main_file = str(manifest.get("main") or "main.js")
        if main_file not in zf.namelist():
            raise ValueError(f"Extension ZIP missing entrypoint '{main_file}'")
        code = zf.read(main_file).decode("utf-8")
    return install_extension_bundle(user_id, manifest=manifest, code=code, approved=approved)


async def _exec_sandbox(
    manifest: dict[str, Any],
    code: str,
    hook: str,
    inp: dict[str, Any],
    settings: dict[str, Any],
    storage: dict[str, Any],
    locale: str,
    host_context: dict[str, Any] | None = None,
) -> dict[str, Any]:
    if not await asyncio.to_thread(os.path.isfile, SANDBOX_HOST):
        return {"ok": False, "network": False, "error": "Sandbox host script missing"}
    payload = json.dumps({
        "manifest": manifest,
        "code": code,
        "hook": hook,
        "input": inp,
        "settings": settings,
        "storage": storage,
        "locale": locale,
        "hostContext": host_context or {},
    }).encode("utf-8")
    sandbox_dir = os.path.dirname(await asyncio.to_thread(os.path.realpath, SANDBOX_HOST))
    scrubbed_env = {
        "PATH": os.environ.get("PATH", "/usr/local/bin:/usr/bin:/bin"),
        "NODE_ENV": "production",
    }
    proc = await asyncio.create_subprocess_exec(
        "node",
        "--permission",
        f"--allow-fs-read={sandbox_dir}",
        SANDBOX_HOST,
        stdin=asyncio.subprocess.PIPE,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
        env=scrubbed_env,
    )
    try:
        out, err = await asyncio.wait_for(proc.communicate(payload), timeout=16.0)
    except TimeoutError:
        with contextlib.suppress(ProcessLookupError):
            proc.kill()
        await proc.wait()
        return {"ok": False, "network": True, "error": "Extension hook timed out"}
    if not out:
        return {"ok": False, "network": False, "error": err.decode("utf-8", errors="replace")[:200]}
    try:
        return json.loads(out.decode("utf-8", errors="replace"))
    except ValueError as exc:
        return {"ok": False, "network": False, "error": f"Invalid sandbox output: {exc}"}


def _build_host_context(uid: str, manifest: dict[str, Any], bucket: dict[str, Any]) -> dict[str, Any]:
    from . import media_sync, music_library

    acts = {str(a.get("name") or "") for a in (manifest.get("actions") or []) if isinstance(a, dict)}
    ctx: dict[str, Any] = {}
    if "library.read" in acts:
        lib_map = read_namespace_map("hermes_music_offline_library", music_library.OFFLINE_LIBRARY_FILE)
        ctx["library"] = list(lib_map.get(uid) or [])
    if "playback.events" in acts:
        ms = read_namespace_map("media_player_state", media_sync.MEDIA_STATE_FILE)
        ctx["playbackState"] = dict(ms.get(uid) or {})
    if "spotify.catalog" in acts:
        ctx["catalog"] = list(bucket.get("playlists") or [])
    return ctx


