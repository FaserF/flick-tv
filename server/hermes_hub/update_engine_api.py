"""Modular Update Engine v2 REST + WebSocket API for Hermes Hub & Web UI."""

from __future__ import annotations

import asyncio
import json
import logging
import os
from typing import Any

from aiohttp import ClientError, web

from . import __version__
from .auth import request_user
from .upstream import upstream

log = logging.getLogger("hub.update_engine")
update_engine_routes = web.RouteTableDef()

_ENGINE: Any = None
_ENGINE_LOCK = asyncio.Lock()


def _create_default_engine() -> Any:
    from faserf_update_core import (
        AiohttpTransport,
        GitHubReleaseUpdateProvider,
        HaUpdateProviderConfig,
        HomeAssistantUpdateProvider,
        OsUpdateProvider,
        PluginsCatalogUpdateProvider,
        UpdateChecker,
        UpdateEngine,
    )

    from .updates import load_local_plugin_manifests

    engine = UpdateEngine()
    repo = os.getenv("GITHUB_REPOSITORY", "FaserF/smarthome-launcher").strip()
    transport = AiohttpTransport(upstream.http)
    checker = UpdateChecker(transport, app_name="smarthome-hub", app_version=__version__)

    engine.register_provider(OsUpdateProvider())
    engine.register_provider(
        GitHubReleaseUpdateProvider(
            checker,
            owner_repo_provider=lambda: repo,
            installed_version_provider=lambda: __version__,
        )
    )
    engine.register_provider(PluginsCatalogUpdateProvider(load_local_plugin_manifests))

    def _ha_cfg() -> HaUpdateProviderConfig:
        url = os.getenv("HA_URL", "").strip()
        token = os.getenv("HA_TOKEN", "").strip()
        backup = os.getenv("HA_UPDATE_BACKUP_DEFAULT", "true").lower() in ("1", "true", "yes")
        use_ws = os.getenv("HA_UPDATE_USE_WS", "true").lower() in ("1", "true", "yes")
        include_ok = os.getenv("HA_UPDATE_INCLUDE_UP_TO_DATE", "false").lower() in ("1", "true", "yes")
        globs_raw = os.getenv("HA_UPDATE_EXCLUDE_GLOBS", "").strip()
        globs = [g.strip() for g in globs_raw.split(",") if g.strip()]
        return HaUpdateProviderConfig(
            ha_url=url,
            ha_token=token,
            backup_before_update=backup,
            use_websocket=use_ws,
            include_up_to_date=include_ok,
            entity_exclude_globs=globs,
        )

    engine.register_provider(
        HomeAssistantUpdateProvider(
            session_factory=lambda: upstream.http,
            config_provider=_ha_cfg,
            on_item_update=engine.upsert_item,
        )
    )
    return engine


async def get_update_engine() -> Any:
    global _ENGINE
    async with _ENGINE_LOCK:
        if _ENGINE is None:
            _ENGINE = _create_default_engine()
        return _ENGINE


def set_update_engine(engine: Any) -> None:
    """Allow tests to inject a custom UpdateEngine instance."""
    global _ENGINE
    _ENGINE = engine


@update_engine_routes.get("/api/v1/updates/items")
async def api_list_update_items(request: web.Request) -> web.Response:
    """List modular update items, providers, and dynamic categories.

    Pass `?exclude_ha=true` (or `?export_for_ha=true`) for loop-safe export to Home Assistant.
    """
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    exclude_ha = request.query.get("exclude_ha", "").lower() in ("1", "true", "yes") or (
        request.query.get("export_for_ha", "").lower() in ("1", "true", "yes")
    )
    engine = await get_update_engine()
    items = engine.all_items(exclude_ha=exclude_ha)
    return web.json_response(
        {
            "ok": True,
            "items": [i.to_dict() for i in items],
            "categories": [c.to_dict() for c in engine.categories()],
            "providers": engine.provider_descriptors(),
            "errors": engine.provider_errors(),
        }
    )


@update_engine_routes.post("/api/v1/updates/check")
async def api_check_all_updates(request: web.Request) -> web.Response:
    """Trigger concurrent check across all enabled update-source providers."""
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body: dict[str, Any] = {}
    if request.can_read_body:
        try:
            body = await request.json()
        except (ValueError, TypeError):
            body = {}
    cfg = {}
    try:
        from .update_scheduler import get_update_settings

        cfg = get_update_settings()
    except (ImportError, OSError, ValueError, RuntimeError) as exc:
        log.debug("Failed loading update settings: %s", exc)
    engine = await get_update_engine()
    items = await engine.check_all(
        {
            "device_id": str(body.get("device_id") or "hub_server"),
            "device_name": str(body.get("device_name") or "SmartHome Hub"),
            "channel": str(body.get("channel") or cfg.get("channel") or "stable"),
            "force": bool(body.get("force", True)),
        }
    )
    return web.json_response(
        {
            "ok": True,
            "items": [i.to_dict() for i in items],
            "categories": [c.to_dict() for c in engine.categories()],
            "errors": engine.provider_errors(),
        }
    )


@update_engine_routes.post("/api/v1/updates/items/{item_id:.+}/install")
async def api_install_update_item(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    item_id = request.match_info["item_id"]
    body: dict[str, Any] = {}
    if request.can_read_body:
        try:
            body = await request.json()
        except (ValueError, TypeError):
            body = {}
    backup = body.get("backup")
    if backup is not None:
        backup = bool(backup)
    version = str(body.get("version") or "").strip() or None
    engine = await get_update_engine()
    res = await engine.install(item_id, backup=backup, version=version)
    return web.json_response(res.to_dict(), status=200 if res.ok else 400)


@update_engine_routes.post("/api/v1/updates/items/{item_id:.+}/skip")
async def api_skip_update_item(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    engine = await get_update_engine()
    res = await engine.skip(request.match_info["item_id"])
    return web.json_response(res.to_dict(), status=200 if res.ok else 400)


@update_engine_routes.post("/api/v1/updates/items/{item_id:.+}/clear-skip")
async def api_clear_skip_update_item(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    engine = await get_update_engine()
    res = await engine.clear_skip(request.match_info["item_id"])
    return web.json_response(res.to_dict(), status=200 if res.ok else 400)


@update_engine_routes.post("/api/v1/updates/items/{item_id:.+}/refresh")
async def api_refresh_update_item(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    engine = await get_update_engine()
    updated = await engine.refresh_item(request.match_info["item_id"])
    if updated is None:
        return web.json_response({"ok": False, "error": "item_not_found_or_unsupported"}, status=404)
    return web.json_response({"ok": True, "item": updated.to_dict()})


@update_engine_routes.get("/api/v1/updates/items/{item_id:.+}/release-notes")
async def api_release_notes_update_item(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    engine = await get_update_engine()
    notes = await engine.fetch_release_notes(request.match_info["item_id"])
    return web.json_response({"ok": True, "item_id": request.match_info["item_id"], "release_notes": notes or ""})


@update_engine_routes.get("/api/v1/updates/settings")
async def api_get_update_settings(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    from .update_scheduler import get_update_settings

    return web.json_response({"ok": True, "settings": get_update_settings()})


@update_engine_routes.put("/api/v1/updates/settings")
async def api_put_update_settings(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "invalid_body"}, status=400)
    from .update_scheduler import update_settings

    saved = update_settings(body)
    return web.json_response({"ok": True, "settings": saved})


@update_engine_routes.get("/api/v1/updates/changelog")
async def api_get_aggregated_changelog(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    from .update_scheduler import fetch_aggregated_changelog, get_update_settings

    cfg = get_update_settings()
    repo = str(request.query.get("repo") or cfg.get("custom_repo") or os.getenv("GITHUB_REPOSITORY", "FaserF/smarthome-launcher")).strip()
    from_ver = str(request.query.get("from_version") or __version__).strip()
    to_ver = str(request.query.get("to_version") or "").strip()
    channel = str(request.query.get("channel") or cfg.get("channel") or "stable").strip()
    try:
        data = await fetch_aggregated_changelog(repo, from_version=from_ver, to_version=to_ver, channel=channel)
        return web.json_response({"ok": True, "repo": repo, "channel": channel, **data})
    except (ClientError, OSError, ValueError, RuntimeError, TimeoutError) as exc:
        log.warning("Failed fetching aggregated changelog for %s: %s", repo, exc)
        return web.json_response({"ok": False, "error": str(exc)}, status=502)


@update_engine_routes.get("/api/ws/updates")
async def api_updates_ws(request: web.Request) -> web.WebSocketResponse:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    ws = web.WebSocketResponse(heartbeat=30)
    await ws.prepare(request)
    engine = await get_update_engine()
    queue: asyncio.Queue[dict[str, Any]] = asyncio.Queue(maxsize=64)

    def _on_event(payload: dict[str, Any]) -> None:
        if not queue.full():
            queue.put_nowait(payload)

    unsub = engine.subscribe_events(_on_event)
    try:
        await ws.send_str(json.dumps({"type": "snapshot", "items": [i.to_dict() for i in engine.all_items()]}))
        while not ws.closed:
            try:
                payload = await asyncio.wait_for(queue.get(), timeout=25.0)
                await ws.send_str(json.dumps(payload))
            except TimeoutError:
                await ws.ping()
    finally:
        unsub()
    return ws
