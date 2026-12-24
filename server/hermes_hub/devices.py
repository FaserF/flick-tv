"""Dynamic device registry for Hermes Clients (Android, TV, Windows, etc.)."""

from __future__ import annotations

import json
import logging
import os
import re
import time
from typing import Any

import aiohttp
from aiohttp import web

log = logging.getLogger("hub.devices")

DEVICES_FILE = os.path.join(
    os.getenv("HUB_DATA_DIR", "/data"),
    "hermes_devices.json",
)

_DEVICES: dict[str, dict[str, Any]] = {}


def load_devices_store() -> dict[str, dict[str, Any]]:
    try:
        if os.path.isfile(DEVICES_FILE):
            with open(DEVICES_FILE, encoding="utf-8") as f:
                d = json.load(f)
                if isinstance(d, dict):
                    return d
    except Exception as exc:
        log.debug("Could not load devices store: %s", exc)
    return {}


def save_devices_store(data: dict[str, dict[str, Any]]) -> None:
    try:
        os.makedirs(os.path.dirname(DEVICES_FILE), exist_ok=True)
        with open(DEVICES_FILE, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2, ensure_ascii=False)
    except Exception as exc:
        log.warning("Could not save devices store: %s", exc)


def normalize_device_id(raw_id: str | None) -> str:
    """Normalize arbitrary client identifiers without hardcoding restricted lists."""
    if not raw_id:
        return "hermes-client-1"
    clean = re.sub(r"[^a-zA-Z0-9_.-]", "-", str(raw_id).strip().lower()).strip("-")
    if clean in (
        "pixel",
        "pixel-10",
        "pixel-10-pro",
        "google-pixel-10-pro",
        "fabian-pixel10p",
        "phone",
        "hermes-mobile",
    ):
        return "pixel-10-pro"
    return clean or "hermes-client-1"


def infer_platform(norm_id: str, model: str, raw_platform: str | None) -> str:
    if raw_platform:
        p = raw_platform.lower()
        if "tv" in p:
            return "android-tv"
        if "win" in p or "pc" in p:
            return "windows"
        if "mac" in p or "darwin" in p:
            return "macos"
        if "linux" in p:
            return "linux"
        if "android" in p:
            return "android"
        return p
    combined = f"{norm_id} {model}".lower()
    if "tv" in combined:
        return "android-tv"
    if any(k in combined for k in ("windows", "pc", "desktop", "win32", "gaming")):
        return "windows"
    if any(k in combined for k in ("mac", "darwin", "apple")):
        return "macos"
    return "android"


def ensure_device_record(
    device_id: str,
    meta: dict[str, Any] | None = None,
    ws_connections: dict[str, Any] | None = None,
) -> dict[str, Any]:
    norm_id = normalize_device_id(device_id)
    now = time.time()
    stored = load_devices_store()
    if norm_id in stored and norm_id not in _DEVICES:
        _DEVICES[norm_id] = stored[norm_id]

    dev = _DEVICES.setdefault(
        norm_id,
        {
            "device_id": norm_id,
            "name": f"Hermes Client ({norm_id})",
            "platform": infer_platform(norm_id, "", None),
            "model": "Generic Hermes Client",
            "app_version": "unknown",
            "tailnet_host": f"{norm_id}.localhost",
            "home_gateway": "localhost",
            "remote_gateway": "localhost",
            "battery_pct": None,
            "charging": False,
            "wifi_ssid": "",
            "network_type": "unknown",
            "at_home": False,
            "dnd_mode": "off",
            "ringer_mode": "normal",
            "clipboard": "",
            "features": [],
            "installed_apps": [],
            "media_items": [],
            "last_screenshot_b64": None,
            "last_ui_tree": None,
            "last_seen": now,
            "ws_connected": False,
        },
    )
    if ws_connections is not None:
        ws = ws_connections.get(norm_id)
        dev["ws_connected"] = ws is not None and not ws.closed
    if meta:
        dev["last_seen"] = now
        raw_plat = meta.get("platform") or meta.get("variant")
        raw_model = meta.get("model") or dev.get("model", "")
        if raw_plat or raw_model:
            dev["platform"] = infer_platform(norm_id, str(raw_model), str(raw_plat) if raw_plat else None)

        for k in (
            "name",
            "model",
            "app_version",
            "version",
            "client_version",
            "tailnet_host",
            "battery_pct",
            "charging",
            "wifi_ssid",
            "network_type",
            "at_home",
            "dnd_mode",
            "ringer_mode",
            "torch_enabled",
            "storage_free_gb",
            "storage_total_gb",
            "music_active",
            "media_track",
            "clipboard",
            "features",
            "capabilities",
            "installed_apps",
            "media_items",
        ):
            if k in meta and meta[k] is not None:
                if k in ("version", "client_version"):
                    dev["app_version"] = str(meta[k])
                elif k == "capabilities":
                    dev["features"] = meta[k] if isinstance(meta[k], list) else [str(meta[k])]
                else:
                    dev[k] = meta[k]

        if not dev.get("name") or dev.get("name") == f"Hermes Client ({norm_id})":
            plat_name = dev["platform"].replace("-", " ").title()
            dev["name"] = f"Hermes {plat_name} ({dev.get('model', norm_id)})"

        stored[norm_id] = dev
        save_devices_store(stored)

    return dev


def get_all_registered_devices(ws_connections: dict[str, Any] | None = None) -> list[dict[str, Any]]:
    stored = load_devices_store()
    for did, d in stored.items():
        if did not in _DEVICES:
            _DEVICES[did] = d
    for did in list(_DEVICES.keys()):
        ensure_device_record(did, ws_connections=ws_connections)
    return list(_DEVICES.values())


# ---------------- GitHub Release & Asset Proxy for Private Repo OTA ----------------

update_routes = web.RouteTableDef()
_RELEASES_CACHE: dict[str, Any] = {"ts": 0.0, "data": []}


@update_routes.get("/api/updates/check")
@update_routes.get("/api/v1/mobile/updates")
async def updates_check_proxy(request: web.Request) -> web.Response:
    """Proxy GitHub releases for FaserF/smarthome-launcher using server GITHUB_TOKEN so clients never hit 404 on private repos."""
    now = time.time()
    force = request.query.get("refresh") == "1"
    if not force and _RELEASES_CACHE["data"] and (now - _RELEASES_CACHE["ts"] < 60):
        return web.json_response(_RELEASES_CACHE["data"])

    gh_token = os.getenv("GITHUB_TOKEN") or os.getenv("GH_TOKEN") or ""
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "Hermes-Agent-Hub-Updater",
    }
    if gh_token:
        headers["Authorization"] = f"Bearer {gh_token}"

    base_url = os.getenv("HUB_PUBLIC_URL", "https://hub.example.com").rstrip("/")
    req_host = request.headers.get("Host", "")
    req_scheme = request.headers.get("X-Forwarded-Proto") or request.scheme or "http"
    if req_host:
        base_url = f"{req_scheme}://{req_host}"

    try:
        async with aiohttp.ClientSession() as session:
            async with session.get(
                "https://api.github.com/repos/FaserF/smarthome-launcher/releases?per_page=20",
                headers=headers,
                timeout=aiohttp.ClientTimeout(total=15),
            ) as resp:
                if resp.status != 200:
                    log.warning("GitHub releases API returned %s", resp.status)
                    return web.json_response(_RELEASES_CACHE["data"] or [])
                raw_releases = await resp.json()
                if not isinstance(raw_releases, list):
                    return web.json_response([])

                rewritten = []
                for rel in raw_releases:
                    if not isinstance(rel, dict):
                        continue
                    rel_copy = dict(rel)
                    assets = []
                    for a in rel.get("assets") or []:
                        if not isinstance(a, dict):
                            continue
                        a_copy = dict(a)
                        aid = a.get("id")
                        aname = a.get("name", "update.bin")
                        if aid:
                            a_copy["browser_download_url"] = f"{base_url}/api/updates/asset/{aid}/{aname}"
                        assets.append(a_copy)
                    rel_copy["assets"] = assets
                    rewritten.append(rel_copy)

                _RELEASES_CACHE["ts"] = now
                _RELEASES_CACHE["data"] = rewritten
                return web.json_response(rewritten)
    except Exception as exc:
        log.warning("Failed to fetch GitHub releases: %s", exc)
        return web.json_response(_RELEASES_CACHE["data"] or [])


@update_routes.get("/api/updates/asset/{asset_id}/{filename}")
@update_routes.get("/api/updates/asset/{asset_id}")
async def updates_asset_proxy(request: web.Request) -> web.StreamResponse:
    """Stream a release asset from private GitHub repo FaserF/smarthome-launcher to Android/TV/Desktop clients."""
    asset_id = re.sub(r"[^0-9]", "", request.match_info.get("asset_id", ""))
    filename = request.match_info.get("filename", f"asset-{asset_id}.bin")
    if not asset_id:
        raise web.HTTPBadRequest(text="invalid asset_id")

    gh_token = os.getenv("GITHUB_TOKEN") or os.getenv("GH_TOKEN") or ""
    headers = {
        "Accept": "application/octet-stream",
        "User-Agent": "Hermes-Agent-Hub-Updater",
    }
    if gh_token:
        headers["Authorization"] = f"Bearer {gh_token}"

    url = f"https://api.github.com/repos/FaserF/smarthome-launcher/releases/assets/{asset_id}"
    async with aiohttp.ClientSession() as session:
        async with session.get(
            url, headers=headers, allow_redirects=True, timeout=aiohttp.ClientTimeout(total=300)
        ) as gh_resp:
            if gh_resp.status != 200:
                return web.json_response(
                    {"error": f"GitHub asset returned HTTP {gh_resp.status}"}, status=gh_resp.status
                )
            resp = web.StreamResponse(
                status=200,
                headers={
                    "Content-Type": gh_resp.headers.get("Content-Type", "application/octet-stream"),
                    "Content-Disposition": f'attachment; filename="{filename}"',
                },
            )
            if "Content-Length" in gh_resp.headers:
                resp.headers["Content-Length"] = gh_resp.headers["Content-Length"]
            await resp.prepare(request)
            async for chunk in gh_resp.content.iter_chunked(64 * 1024):
                await resp.write(chunk)
            await resp.write_eof()
            return resp


@update_routes.get("/api/updates/status")
async def updates_status_summary(_request: web.Request) -> web.Response:
    """Return lightweight update check status for Web SPA SmartHomeView."""
    releases = _RELEASES_CACHE.get("data") or []
    latest_tag = ""
    if releases and isinstance(releases[0], dict):
        latest_tag = str(releases[0].get("tag_name") or releases[0].get("name") or "")
    return web.json_response(
        {
            "ok": True,
            "latest_tag": latest_tag,
            "cached_releases": len(releases),
            "checked_at": _RELEASES_CACHE.get("ts") or 0.0,
        }
    )
