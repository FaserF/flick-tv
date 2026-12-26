# SPDX-License-Identifier: GPL-3.0-only
"""Unified HTTP/WebSocket gateway for Smart Home Launcher Super-App Hub.

Routes Media Hub API traffic to the internal FastAPI engine (127.0.0.1:8199),
routes Hermes Agent Hub / Smart Home / Fleet / Comms / Webhook traffic to the
internal aiohttp engine (127.0.0.1:8091), and serves the unified React PWA
from ``web/dist`` with Home Assistant Ingress relative-path compatibility.
"""

from __future__ import annotations

import asyncio
import logging
import os
import re
from pathlib import Path
from typing import Any

import aiohttp
from aiohttp import WSMsgType, web

from server.config import (
    DEFAULT_HERMES_INTERNAL_PORT,
    DEFAULT_HOST,
    DEFAULT_MEDIA_INTERNAL_PORT,
    DEFAULT_PORT,
    FEATURE_FLAG_KEYS,
    env_bool,
    get_app_identity,
    get_feature_flags,
    get_stream_gateway_url,
    get_subapp_yaml_config,
    get_upstream_hub_url,
)
from server.subapps import (
    build_public_subapp_config,
    build_subapp_manifest,
    find_subapp,
    inject_subapp_head,
    load_subapp_config,
    render_subapp_icon_svg,
    render_subapp_sw,
    resolve_subapp_from_host,
    rewrite_sso_set_cookie,
)

__all__ = [
    "FEATURE_FLAG_KEYS",
    "MEDIA_HUB_PREFIXES",
    "create_gateway_app",
    "env_bool",
    "get_feature_flags",
    "main",
    "resolve_upstream",
]

log = logging.getLogger("hub.gateway")

KEY_MEDIA_URL = web.AppKey("media_url", str)
KEY_HERMES_URL = web.AppKey("hermes_url", str)
KEY_STATIC_DIR = web.AppKey("static_dir", Path)
KEY_HTTP_SESSION = web.AppKey("http", aiohttp.ClientSession)

MEDIA_HUB_PREFIXES: tuple[str, ...] = (
    "/api/mcp",
    "/api/media/",
    "/api/playback/",
    "/api/extensions/",
    "/api/v1/status",
    "/api/v1/system/info",
    "/api/v1/extensions/",
    "/api/v1/launcher/plugins/",
    "/api/v1/auth/",
    "/api/v1/playback/",
    "/api/v1/audio/",
    "/api/v1/library/",
    "/api/v1/home",
    "/api/v1/history/",
    "/api/v1/search",
    "/api/v1/collection/",
    "/api/v1/stream/",
    "/api/v1/resolve/",
    "/api/v1/lyrics",
    "/api/v1/stats",
    "/api/v1/mixes",
    "/api/v1/queue/",
    "/api/v1/playlists/",
    "/api/v1/scrobble",
    "/api/v1/sleep-timer",
    "/api/v1/content-filter",
    "/api/v1/radio/",
    "/api/v1/user/",
    "/api/v1/cache/",
    "/api/v1/pass/",
    "/api/v1/vault/",
    "/api/v1/ecosystem/",
    "/api/v1/sync/",
    "/api/v1/video/",
    "/api/v1/shorts/",
    "/api/v1/cinema/",
    "/api/v1/guides/",
    "/api/v1/settings/",
    "/api/v1/launcher/backups",
    "/api/cast/",
    "/api/v1/cast/",
    "/api/together/",
    "/api/v1/together/",
    "/api/backups/",
    "/api/tv/",
    "/api/library/",
    "/api/search/",
    "/api/vault/",
    "/api/settings/media",
    "/api/handoff/",
    "/api/v1/handoff/",
    "/api/v1/remote/",
    "/api/pass/",
    "/api/v1/launcher/plugins/sync",
    "/api/v1/connect/",
    "/api/v1/mesh/",
    "/api/v1/sessions",
    "/api/v1/group-sessions",
    "/api/v1/podcasts",
    "/api/ws/sessions/",
    "/api/ws/together/",
    "/api/ws/watch-party/",
    "/api/ws/ha-bridge",
    "/api/v1/music/",
    "/api/v1/podcasts/",
    "/api/v1/sponsorblock/",
    "/api/v1/catalog/",
    "/api/v1/debug/",
    "/api/v1/accounts/sync",
    "/api/v1/switchcraft/",
    "/api/v1/morphe/",
    "/api/v1/nexscore/",
    "/api/ws/playback",
    "/api/ws/watch-party/v2",
    "/v2/relay",
    "/ws/playback",
)

HOP_BY_HOP_HEADERS = frozenset(
    {
        "connection",
        "keep-alive",
        "proxy-authenticate",
        "proxy-authorization",
        "te",
        "trailers",
        "transfer-encoding",
        "upgrade",
        "host",
    }
)

UNTRUSTED_PROXY_HEADERS = frozenset(
    {
        "x-ingress-path",
        "x-forwarded-prefix",
        "x-forwarded-for",
        "x-forwarded-host",
        "x-forwarded-proto",
    }
)


def _build_proxy_headers(request: web.Request, *, drop_ws: bool = False) -> dict[str, str]:
    headers = {
        k: v
        for k, v in request.headers.items()
        if k.lower() not in HOP_BY_HOP_HEADERS
        and k.lower() not in UNTRUSTED_PROXY_HEADERS
        and (not drop_ws or not k.lower().startswith("sec-websocket-"))
    }
    headers["X-Forwarded-Proto"] = request.scheme
    headers["X-Forwarded-Host"] = request.host
    if request.remote:
        headers["X-Forwarded-For"] = request.remote
    return headers


def resolve_upstream(path: str, media_url: str, hermes_url: str) -> tuple[str, str]:
    """Return ``(service_name, base_url)`` for a given request path."""
    if path == "/api/mcp/music" or path.startswith("/api/mcp/music/"):
        return ("hermes_hub", hermes_url.rstrip("/"))
    if path.startswith(("/api/v1/shorts/vector/", "/api/v1/shorts/wellbeing/")):
        return ("hermes_hub", hermes_url.rstrip("/"))
    for prefix in MEDIA_HUB_PREFIXES:
        if path == prefix.rstrip("/") or path.startswith(prefix):
            return ("media_hub", media_url.rstrip("/"))
    return ("hermes_hub", hermes_url.rstrip("/"))


async def _probe(session: aiohttp.ClientSession, url: str) -> dict[str, Any]:
    try:
        async with session.get(url, timeout=aiohttp.ClientTimeout(total=2.0)) as resp:
            return {"ok": resp.status < 500, "status": resp.status}
    except (aiohttp.ClientError, TimeoutError, OSError) as exc:
        return {"ok": False, "error": type(exc).__name__}


_SENSITIVE_QUERY_RE = re.compile(
    r"([?&](?:api[_-]?key|token|auth|access[_-]?token|password|secret|x-emby-token)=)[^&]+",
    re.IGNORECASE,
)


def _redact_url(url: str) -> str:
    return _SENSITIVE_QUERY_RE.sub(r"\1[REDACTED]", url)


def create_gateway_app(
    media_url: str | None = None,
    hermes_url: str | None = None,
    static_dir: Path | None = None,
    upstream_url: str | None = None,
) -> web.Application:
    identity = get_app_identity()
    resolved_upstream = (upstream_url if upstream_url is not None else get_upstream_hub_url()).rstrip("/")
    resolved_media = (
        media_url or os.environ.get("MEDIA_HUB_INTERNAL_URL", f"http://127.0.0.1:{DEFAULT_MEDIA_INTERNAL_PORT}")
    ).rstrip("/")
    resolved_hermes = (
        hermes_url or os.environ.get("HERMES_HUB_INTERNAL_URL", f"http://127.0.0.1:{DEFAULT_HERMES_INTERNAL_PORT}")
    ).rstrip("/")
    resolved_static = static_dir or Path(os.environ.get("HUB_STATIC_DIR", str(Path(__file__).resolve().parent.parent / "web" / "dist")))

    app = web.Application(client_max_size=260 * 1024 * 1024)
    app[KEY_MEDIA_URL] = resolved_media
    app[KEY_HERMES_URL] = resolved_hermes
    app[KEY_STATIC_DIR] = resolved_static

    async def on_startup(application: web.Application) -> None:
        application[KEY_HTTP_SESSION] = aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=120))

    async def on_cleanup(application: web.Application) -> None:
        session: aiohttp.ClientSession | None = application.get(KEY_HTTP_SESSION)
        if session and not session.closed:
            await session.close()

    app.on_startup.append(on_startup)
    app.on_cleanup.append(on_cleanup)

    async def handle_health(request: web.Request) -> web.Response:
        flags = get_feature_flags()
        session: aiohttp.ClientSession = request.app[KEY_HTTP_SESSION]
        if resolved_upstream:
            probe = await _probe(session, f"{resolved_upstream}/api/health")
            return web.json_response(
                {
                    "status": "ok" if probe.get("ok") else "degraded",
                    "service": identity.service_id,
                    "canonical_name": identity.slug,
                    "display_name": identity.display_name,
                    "mode": "thin-proxy",
                    "stream_gateway_configured": bool(get_stream_gateway_url()),
                    "features": flags,
                    "upstreams": {"hub": probe},
                }
            )
        checks: dict[str, Any] = {}
        if flags["media"]:
            checks["media_hub"] = await _probe(session, f"{resolved_media}/api/health")
        if flags["hermes"]:
            checks["hermes_hub"] = await _probe(session, f"{resolved_hermes}/api/health")
        return web.json_response(
            {
                "status": "ok",
                "service": identity.service_id,
                "canonical_name": identity.slug,
                "display_name": identity.display_name,
                "mode": "full",
                "stream_gateway_configured": bool(get_stream_gateway_url()),
                "features": flags,
                "upstreams": checks,
            }
        )

    async def handle_ws_proxy(request: web.Request, target_url: str) -> web.StreamResponse:
        ws_target = target_url.replace("http://", "ws://", 1).replace("https://", "wss://", 1)
        headers = _build_proxy_headers(request, drop_ws=True)
        session: aiohttp.ClientSession = request.app[KEY_HTTP_SESSION]
        try:
            ws_client = await session.ws_connect(ws_target, headers=headers, heartbeat=25)
        except aiohttp.WSServerHandshakeError as exc:
            if exc.status >= 500:
                log.warning("Upstream WS %s rejected handshake (%s): %s", _redact_url(ws_target), exc.status, exc.message)
            else:
                log.debug("Upstream WS %s rejected handshake (%s): %s", _redact_url(ws_target), exc.status, exc.message)
            return web.json_response({"error": exc.message or "upstream rejected websocket"}, status=exc.status)
        except (aiohttp.ClientError, TimeoutError, OSError) as exc:
            log.warning("Upstream WS %s unavailable (%s): %s", _redact_url(ws_target), type(exc).__name__, exc)
            return web.json_response({"error": f"upstream websocket unavailable: {type(exc).__name__}"}, status=502)

        async with ws_client:
            ws_server = web.WebSocketResponse(heartbeat=25)
            try:
                await ws_server.prepare(request)
            except (ConnectionResetError, OSError):
                log.debug("Client disconnected before WS upgrade completed for %s", request.rel_url)
                return web.Response(status=499)

            async def pump(src: Any, dst: Any) -> None:
                async for msg in src:
                    if msg.type == WSMsgType.TEXT:
                        await dst.send_str(msg.data)
                    elif msg.type == WSMsgType.BINARY:
                        await dst.send_bytes(msg.data)
                    elif msg.type in (WSMsgType.CLOSE, WSMsgType.ERROR):
                        break

            tasks = [
                asyncio.create_task(pump(ws_server, ws_client)),
                asyncio.create_task(pump(ws_client, ws_server)),
            ]
            done, pending = await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
            for task in pending:
                task.cancel()
            await asyncio.gather(*done, *pending, return_exceptions=True)
            if not ws_server.closed:
                await ws_server.close()
        return ws_server

    async def handle_proxy(request: web.Request) -> web.StreamResponse:
        if resolved_upstream:
            service, base = ("hub", resolved_upstream)
        else:
            service, base = resolve_upstream(request.path, resolved_media, resolved_hermes)
            flags = get_feature_flags()
            if service == "media_hub" and not flags["media"]:
                return web.json_response({"error": "media_hub disabled"}, status=503)
            if service == "hermes_hub" and not flags["hermes"]:
                return web.json_response(
                    {
                        "ok": True,
                        "enabled": False,
                        "service": "hermes_hub",
                        "items": [],
                        "threads": [],
                        "agents": [],
                        "sessions": [],
                    },
                    status=200,
                )

        target_url = f"{base}{request.rel_url}"
        if request.headers.get("Upgrade", "").lower() == "websocket":
            return await handle_ws_proxy(request, target_url)

        fwd_headers = _build_proxy_headers(request)

        body = await request.read() if request.can_read_body else None
        session: aiohttp.ClientSession = request.app[KEY_HTTP_SESSION]
        try:
            async with session.request(
                request.method,
                target_url,
                headers=fwd_headers,
                data=body,
                allow_redirects=False,
            ) as upstream_resp:
                resp_headers = {k: v for k, v in upstream_resp.headers.items() if k.lower() not in HOP_BY_HOP_HEADERS and k.lower() != "set-cookie"}
                if request.path.startswith("/api/v1/stream/"):
                    resp_headers.setdefault("Access-Control-Expose-Headers", "Content-Range, Accept-Ranges, Content-Length")
                stream = web.StreamResponse(status=upstream_resp.status, headers=resp_headers)
                subapp_cfg = load_subapp_config(get_subapp_yaml_config())
                for cookie_val in upstream_resp.headers.getall("Set-Cookie", []):
                    rewritten = (
                        rewrite_sso_set_cookie(cookie_val, subapp_cfg.sso_cookie_domain)
                        if subapp_cfg.sso_cookie_domain
                        else cookie_val
                    )
                    stream.headers.add("Set-Cookie", rewritten)
                await stream.prepare(request)
                try:
                    async for chunk in upstream_resp.content.iter_chunked(64 * 1024):
                        await stream.write(chunk)
                    await stream.write_eof()
                except (ConnectionResetError, ConnectionAbortedError, BrokenPipeError, RuntimeError) as exc:
                    msg = str(exc).lower()
                    if isinstance(exc, RuntimeError) and "closing transport" not in msg and "client disconnected" not in msg:
                        raise
                    log.debug("Client disconnected during proxied %s stream (%s)", service, _redact_url(target_url))
                return stream
        except aiohttp.ClientError as exc:
            log.warning("Upstream %s unavailable (%s): %s", service, _redact_url(target_url), exc)
            return web.json_response({"error": "upstream_unavailable", "service": service}, status=502)

    def _active_subapp(request: web.Request):
        cfg = load_subapp_config(get_subapp_yaml_config())
        host_hdr = request.headers.get("X-Forwarded-Host") or request.host
        return cfg, resolve_subapp_from_host(host_hdr, cfg)

    async def handle_subapp_config(request: web.Request) -> web.Response:
        cfg, active = _active_subapp(request)
        payload = build_public_subapp_config(cfg)
        payload["activeSubAppId"] = active.id if active else None
        return web.json_response(payload)

    async def handle_subapp_icon(request: web.Request) -> web.Response:
        app_id = request.match_info.get("app_id", "").strip().lower()
        spec = find_subapp(app_id)
        if spec is None:
            return web.json_response({"error": "unknown_subapp"}, status=404)
        return web.Response(
            text=render_subapp_icon_svg(spec),
            content_type="image/svg+xml",
            headers={"Cache-Control": "public, max-age=86400"},
        )

    async def handle_manifest(request: web.Request) -> web.StreamResponse:
        _, active = _active_subapp(request)
        if active is not None:
            return web.json_response(
                build_subapp_manifest(active),
                content_type="application/manifest+json",
                headers={"Cache-Control": "no-cache"},
            )
        manifest_file = resolved_static / "manifest.webmanifest"
        if manifest_file.is_file():
            return web.FileResponse(manifest_file)
        return web.json_response({"name": identity.display_name, "short_name": identity.short_name, "start_url": "./"}, content_type="application/manifest+json")

    async def handle_sw(request: web.Request) -> web.StreamResponse:
        _, active = _active_subapp(request)
        if active is not None:
            return web.Response(
                text=render_subapp_sw(active),
                content_type="application/javascript",
                headers={"Cache-Control": "no-cache", "Service-Worker-Allowed": "/"},
            )
        sw_file = resolved_static / "sw.js"
        if sw_file.is_file():
            return web.FileResponse(sw_file)
        return web.Response(text="", content_type="application/javascript")

    async def handle_spa(request: web.Request) -> web.StreamResponse:
        rel = request.match_info.get("tail", "").lstrip("/")
        if rel and rel != "index.html":
            candidate = (resolved_static / rel).resolve()
            if resolved_static.resolve() in candidate.parents and candidate.is_file():
                return web.FileResponse(candidate)
        index = resolved_static / "index.html"
        if index.is_file():
            cfg, active = _active_subapp(request)
            if active is not None:
                raw_html = await asyncio.to_thread(index.read_text, encoding="utf-8")
                return web.Response(
                    text=inject_subapp_head(raw_html, active, cfg),
                    content_type="text/html",
                    charset="utf-8",
                    headers={"Cache-Control": "no-cache"},
                )
            return web.FileResponse(index)
        return web.json_response({"service": identity.service_id, "canonical_name": identity.slug, "status": "spa_not_built"}, status=200)

    app.router.add_get("/api/health", handle_health)
    app.router.add_get("/api/v1/subapps/config", handle_subapp_config)
    app.router.add_get("/subapp-icon/{app_id}.svg", handle_subapp_icon)
    app.router.add_get("/manifest.webmanifest", handle_manifest)
    app.router.add_get("/sw.js", handle_sw)
    app.router.add_route("*", "/api/{tail:.*}", handle_proxy)
    app.router.add_route("*", "/a2a/{tail:.*}", handle_proxy)
    app.router.add_route("*", "/ws/{tail:.*}", handle_proxy)
    app.router.add_route("*", "/v2/{tail:.*}", handle_proxy)
    app.router.add_get("/", handle_spa)
    app.router.add_get("/{tail:.*}", handle_spa)
    return app


def main() -> None:
    logging.basicConfig(level=os.environ.get("LOG_LEVEL", "INFO").upper())
    identity = get_app_identity()
    host = os.environ.get("HUB_HOST", DEFAULT_HOST)
    port = int(os.environ.get("HUB_PORT", str(DEFAULT_PORT)))
    mode = "thin-proxy" if get_upstream_hub_url() else "full"
    log.info("Starting %s gateway (slug=%s, mode=%s) on %s:%s", identity.display_name, identity.slug, mode, host, port)
    web.run_app(create_gateway_app(), host=host, port=port, access_log=None)


if __name__ == "__main__":
    main()
