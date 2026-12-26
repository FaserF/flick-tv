"""Hermes Agent Hub entrypoint: Telegram Mini App + browser dashboard for Hermes & Paseo."""

import asyncio
import logging
import os
from urllib.parse import urlparse

from aiohttp import web

from . import auth
from . import oidc as auth_oidc
from .a2a_bridge import a2a_routes
from .account_links import account_routes
from .action_receipts import receipt_routes
from .agents_unified import get_unified_agents_snapshot  # noqa: F401
from .agora_routes import agora_routes
from .agy_routes import agy_routes
from .assistant_context import assistant_context_routes
from .athena_governance import governance_routes
from .automation_engine import automation_routes
from .autopilot import autopilot_routes
from .bot_templates import template_routes
from .calls import voice_routes
from .company import company_routes
from .conductor import conductor_events, conductor_routes
from .config import (
    PORT,
    PUBLIC_URL,
    get_bot_username,
)
from .device_settings import device_settings_routes
from .devices import update_routes
from .endpoints import endpoints_routes
from .finance_engine import finance_routes, init_finance_db
from .finance_market import finance_market_routes, init_finance_market_db
from .gameseerr import gameseerr_routes
from .ha_exec import ha_exec_routes
from .hermes_mcp_api import hermes_mcp_routes
from .hmas.routes import get_hmas_instances, hmas_routes
from .instance_config import instance_routes
from .interactive_chat_routes import interactive_routes
from .jobs_routes import jobs_routes
from .kanban_routes import kanban_routes
from .launcher_insights_routes import launcher_insights_routes
from .live_sync import live_sync_routes
from .mcp_fleet_server import mcp_fleet_routes
from .media_backdrop import media_backdrop_routes
from .media_converter import media_converter_routes
from .media_gateway import media_gateway_routes
from .media_music_routes import register_media_music_routes
from .memory_routes import memory_routes
from .mobile_link import mobile_routes
from .mobile_link_media_routes import mobile_media_routes
from .news_engine import news_routes
from .news_reader import news_reader_routes
from .newsletter import newsletter_routes
from .notification_mesh import notification_mesh_routes
from .notification_router import notification_router_routes
from .notification_source_registry import notification_source_routes
from .notifications import notification_routes
from .omni_hud import omni_hud_routes
from .on_demand import (
    handle_action_ondemand,
    handle_list_ondemand,
    start_on_demand_watchdog,
)
from .pages_routes import pages_routes
from .pairing import pairing_routes
from .paseo_bridge import start_paseo_bridge, stop_paseo_bridge
from .paseo_routes import routes as paseo_routes
from .persona_card import persona_routes
from .personalization import personalization_routes
from .pg_pool import close_shared_pg_pool
from .pg_state import close_pg_state, init_pg_state
from .pwa_registry import pwa_routes
from .routes import routes
from .routes_routines import routine_studio_routes
from .routines_routes import routine_routes
from .runner_routes import runner_routes
from .savings_and_boundary import savings_boundary_routes
from .security_guard import guard_routes
from .seerr_interceptor import seerr_routes
from .self_test import self_test_routes
from .shorts_vector_routes import shorts_vector_routes
from .smart_home import sync_ha_entities_from_mcp
from .smarthome_routes import smarthome_routes
from .surface_deliver import surface_deliver_routes
from .teams import teams_routes
from .telegram_sync import telegram_sync_routes
from .telegram_sync_actions import telegram_sync_action_routes
from .telegram_sync_sse import telegram_sync_sse_routes
from .telegram_sync_stream import telegram_sync_stream_routes
from .telemetry import request_trace_middleware, setup_logging
from .telemetry_routes import telemetry_routes
from .timers import timer_routes
from .topology import topology_routes
from .trading_webhooks import trading_routes
from .tv_launcher_wallpaper import tv_launcher_wallpaper_routes
from .tv_remote_adb import tv_adb_routes
from .tv_screensaver import tv_screensaver_routes
from .update_engine_api import update_engine_routes
from .updates import updates_v1_routes
from .upstream import upstream
from .voice_gateway import voice_gateway_routes
from .voice_oversight import oversight_routes
from .voice_talker import talker_routes
from .webhooks import webhook_routes
from .webhooks_extra import extra_webhook_routes
from .webrtc_remote import webrtc_remote_routes
from .webrtc_signaling import webrtc_routes
from .wellbeing_routes import wellbeing_routes

setup_logging()
log = logging.getLogger("hub")
try:
    from .shop_studio import shop_studio_routes
except ImportError as err:
    log.warning("Shop studio routes unavailable: %s", err)
    shop_studio_routes = None
STATIC = os.path.join(os.path.dirname(__file__), "static")
BOT = {"username": ""}


async def on_startup(_app: web.Application) -> None:
    await init_pg_state()
    await init_finance_db()
    await init_finance_market_db()
    await upstream.start()
    await start_paseo_bridge(_app)
    asyncio.create_task(sync_ha_entities_from_mcp())
    start_on_demand_watchdog()
    from .update_engine_api import get_update_engine
    from .update_scheduler import start_update_scheduler

    start_update_scheduler(get_update_engine)
    _, hmas_loop = get_hmas_instances()
    hmas_loop.start()
    BOT["username"] = get_bot_username()


async def on_cleanup(_app: web.Application) -> None:
    from .calls import notify_server_restarting
    from .conductor import broadcast_conductor_event
    from .mobile_link import drain_mobile_connections

    # 1. Inform active SSE listeners with an explicit server_restarting frame
    try:
        notify_server_restarting()
        broadcast_conductor_event("server_restarting", {"status": "draining"})
    except Exception as exc:
        log.debug("SSE shutdown notification error: %s", exc)

    # 2. Cleanly close active WebSocket channels (mobile_link & paseo_bridge)
    try:
        await drain_mobile_connections()
    except Exception as exc:
        log.debug("Mobile link drain error: %s", exc)

    _, hmas_loop = get_hmas_instances()
    hmas_loop.stop()
    from .update_scheduler import stop_update_scheduler

    await stop_update_scheduler()
    await stop_paseo_bridge(_app)
    await close_pg_state()
    await close_shared_pg_pool()
    await upstream.close()

    # 3. Cancel and drain all pending background asyncio tasks cleanly
    current_task = asyncio.current_task()
    pending = [t for t in asyncio.all_tasks() if t is not current_task and not t.done()]
    if pending:
        for t in pending:
            t.cancel()
        try:
            await asyncio.wait_for(asyncio.gather(*pending, return_exceptions=True), timeout=5.0)
        except (TimeoutError, asyncio.CancelledError) as exc:
            log.debug("Background task shutdown drain interrupted: %s", exc)


async def index(_request: web.Request) -> web.FileResponse:
    return web.FileResponse(os.path.join(STATIC, "index.html"), headers={"Cache-Control": "no-cache"})


async def static_root(request: web.Request) -> web.StreamResponse:
    fname = request.path.lstrip("/")
    fpath = os.path.join(STATIC, fname)
    if not os.path.isfile(fpath) and fname in ("favicon.ico", "favicon.png"):
        fpath = os.path.join(STATIC, "logo.png")
    if os.path.isfile(fpath):
        no_cache = ("sw.js", "flutter_service_worker.js", "flutter_bootstrap.js", "version.json")
        headers = {"Cache-Control": "no-cache"} if fname in no_cache else {}
        return web.FileResponse(fpath, headers=headers)
    raise web.HTTPNotFound()


async def bot_info(_request: web.Request) -> web.Response:
    return web.json_response(
        {
            "bot_username": get_bot_username(),
            "public_url": PUBLIC_URL,
        }
    )


async def me(request: web.Request) -> web.Response:
    from .users import get_user_profile

    uid = auth.request_user(request)
    return web.json_response(
        {
            "authenticated": bool(uid),
            "user_id": uid,
            "user": get_user_profile(uid) if uid else None,
        }
    )


def _is_trusted_cors_origin(origin: str) -> bool:
    if not origin:
        return False
    if origin == "app://.":
        return True
    try:
        parsed = urlparse(origin)
    except ValueError:
        return False
    scheme = (parsed.scheme or "").lower()
    host = (parsed.hostname or "").lower()
    if scheme not in ("http", "https") or not host or parsed.username or parsed.password:
        return False
    if parsed.path not in ("", "/") or parsed.params or parsed.query or parsed.fragment:
        return False
    if host in ("localhost", "127.0.0.1"):
        return True
    return scheme == "https" and (host == "hub.example.com" or host.endswith(".hub.example.com"))


def _apply_cors_headers(request: web.Request, response: web.StreamResponse) -> None:
    cors_orig = request.get("_cors_origin", "")
    if cors_orig:
        response.headers.setdefault("Access-Control-Allow-Origin", cors_orig)
        response.headers.setdefault("Vary", "Origin")
        response.headers.setdefault("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS")
        response.headers.setdefault(
            "Access-Control-Allow-Headers",
            "Content-Type, Authorization, X-Device-Id, X-Mobile-Token, X-Telegram-User-Id, X-Telegram-Init-Data",
        )
        response.headers.setdefault("Access-Control-Allow-Credentials", "true")


@web.middleware
async def security_headers(request: web.Request, handler):
    origin = request.headers.get("Origin", "")
    is_trusted_origin = _is_trusted_cors_origin(origin)
    request["_cors_origin"] = origin if is_trusted_origin else ""

    def _apply_headers(_req: web.Request, r: web.StreamResponse) -> None:
        _apply_cors_headers(_req, r)
        r.headers.setdefault("X-Content-Type-Options", "nosniff")
        r.headers.setdefault("Referrer-Policy", "strict-origin")
        r.headers.setdefault("Permissions-Policy", "microphone=*, autoplay=*")
        r.headers.setdefault(
            "Content-Security-Policy",
            "frame-ancestors 'self' https://web.telegram.org https://*.telegram.org https://telegram.org https://teams.microsoft.com https://*.teams.microsoft.com https://*.skype.com https://*.office.com https://*.sharepoint.com https://*.cloud.microsoft;",
        )

    if request.method == "OPTIONS" and is_trusted_origin:
        resp = web.Response(status=204)
    else:
        try:
            resp = await handler(request)
        except web.HTTPException as exc:
            resp = exc
    if not resp.prepared:
        _apply_headers(request, resp)
    return resp


async def _on_response_prepare(request: web.Request, response: web.StreamResponse) -> None:
    _apply_cors_headers(request, response)


async def _assetlinks_json(request: web.Request) -> web.Response:
    """Serve Android App Links Digital Asset Links for de.fabiseitz.hermeslink."""
    raw = os.getenv("ANDROID_APP_SHA256_FINGERPRINTS", "").strip()
    fps = [fp.strip() for fp in raw.split(",") if fp.strip()]
    payload = (
        [
            {
                "relation": ["delegate_permission/common.handle_all_urls"],
                "target": {
                    "namespace": "android_app",
                    "package_name": "de.fabiseitz.hermeslink",
                    "sha256_cert_fingerprints": fps,
                },
            }
        ]
        if fps
        else []
    )
    return web.json_response(payload)


_COMPRESSIBLE_PREFIXES = (
    "application/json",
    "text/",
    "application/javascript",
    "image/svg+xml",
)


@web.middleware
async def gzip_compression_middleware(request: web.Request, handler):
    """Enable gzip compression for non-streaming text/JSON responses >= 1 KB."""
    resp = await handler(request)
    if (
        isinstance(resp, web.Response)
        and not isinstance(resp, web.FileResponse)
        and not resp.prepared
        and "gzip" in request.headers.get("Accept-Encoding", "").lower()
        and resp.content_type
        and resp.content_type.startswith(_COMPRESSIBLE_PREFIXES)
        and resp.content_length is not None
        and resp.content_length >= 1024
        and "Content-Encoding" not in resp.headers
    ):
        resp.enable_compression(web.ContentCoding.gzip)
    return resp


def create_app() -> web.Application:
    app = web.Application(
        middlewares=[gzip_compression_middleware, security_headers, request_trace_middleware, auth.auth_middleware],
        client_max_size=12 * 1024**2,
    )
    app.router.add_get("/", index)
    for pwa_file in (
        "/manifest.webmanifest",
        "/manifest.json",
        "/sw.js",
        "/flutter_bootstrap.js",
        "/flutter.js",
        "/flutter.js.map",
        "/flutter_service_worker.js",
        "/main.dart.js",
        "/version.json",
        "/icon.svg",
        "/apple-touch-icon.svg",
        "/logo.png",
        "/avatar.png",
        "/favicon.ico",
        "/favicon.png",
    ):
        app.router.add_get(pwa_file, static_root)
    app.router.add_get("/api/auth/bot", bot_info)
    app.router.add_get("/api/auth/me", me)
    app.router.add_get("/api/auth/oidc/config", auth_oidc.oidc_config)
    app.router.add_get("/api/auth/oidc/login", auth_oidc.oidc_login)
    app.router.add_get("/api/auth/oidc/callback", auth_oidc.oidc_callback)
    app.router.add_get("/api/auth/oidc/{provider}/login", auth_oidc.oidc_provider_login)
    app.router.add_get("/api/auth/oidc/{provider}/callback", auth_oidc.oidc_provider_callback)
    app.router.add_get("/api/auth/telegram", auth.login_widget)
    app.router.add_post("/api/auth/telegram", auth.login_widget)
    app.router.add_get("/api/auth/telegram/native", auth.login_telegram_native_page)
    app.router.add_post("/api/auth/webapp", auth.login_init_data)
    app.router.add_get("/api/auth/agent", auth.login_agent)
    app.router.add_post("/api/auth/agent", auth.login_agent)
    app.router.add_get("/api/auth/tv/code", auth.tv_create_code)
    app.router.add_post("/api/auth/tv/code", auth.tv_create_code)
    app.router.add_post("/api/auth/tv/approve", auth.tv_approve_code)
    app.router.add_get("/api/auth/tv/poll", auth.tv_poll_code)
    app.router.add_post("/api/auth/logout", auth.logout)
    app.router.add_post("/api/auth/token", auth.exchange_token)
    app.router.add_get("/api/auth/token", auth.exchange_token)
    app.router.add_get("/api/ondemand", handle_list_ondemand)
    app.router.add_post("/api/ondemand", handle_action_ondemand)
    app.router.add_routes(routes)
    app.router.add_routes(jobs_routes)
    app.router.add_routes(kanban_routes)
    app.router.add_routes(runner_routes)
    app.router.add_routes(paseo_routes)
    app.router.add_routes(company_routes)
    app.router.add_routes(conductor_routes)
    app.router.add_get("/v1/events", conductor_events)
    app.router.add_routes(mobile_routes)
    app.router.add_routes(mobile_media_routes)
    app.router.add_routes(update_routes)
    app.router.add_routes(updates_v1_routes)
    app.router.add_routes(update_engine_routes)
    app.router.add_routes(notification_router_routes)
    app.router.add_routes(notification_routes)
    app.router.add_routes(notification_mesh_routes)
    app.router.add_routes(notification_source_routes)
    app.router.add_routes(wellbeing_routes)
    app.router.add_routes(mcp_fleet_routes)
    app.router.add_routes(surface_deliver_routes)
    app.router.add_routes(device_settings_routes)
    app.router.add_routes(telegram_sync_sse_routes)
    app.router.add_routes(telegram_sync_action_routes)
    app.router.add_routes(telegram_sync_routes)
    app.router.add_routes(telegram_sync_stream_routes)
    app.router.add_routes(automation_routes)
    app.router.add_routes(webrtc_remote_routes)
    app.router.add_routes(timer_routes)
    app.router.add_routes(assistant_context_routes)
    app.router.add_routes(smarthome_routes)
    app.router.add_routes(tv_screensaver_routes)
    app.router.add_routes(tv_launcher_wallpaper_routes)
    app.router.add_routes(tv_adb_routes)
    app.router.add_routes(teams_routes)
    app.router.add_routes(voice_routes)
    app.router.add_routes(voice_gateway_routes)
    app.router.add_routes(oversight_routes)
    app.router.add_routes(talker_routes)
    app.router.add_routes(savings_boundary_routes)
    app.router.add_routes(persona_routes)
    app.router.add_routes(personalization_routes)
    app.router.add_routes(newsletter_routes)
    app.router.add_routes(news_routes)
    app.router.add_routes(news_reader_routes)
    app.router.add_routes(webhook_routes)
    app.router.add_routes(extra_webhook_routes)
    app.router.add_routes(seerr_routes)
    app.router.add_routes(receipt_routes)
    app.router.add_routes(governance_routes)
    app.router.add_routes(memory_routes)
    app.router.add_routes(launcher_insights_routes)
    app.router.add_routes(shorts_vector_routes)
    app.router.add_routes(guard_routes)
    app.router.add_routes(webrtc_routes)
    app.router.add_routes(trading_routes)
    app.router.add_routes(topology_routes)
    app.router.add_routes(omni_hud_routes)
    app.router.add_routes(endpoints_routes)
    app.router.add_routes(instance_routes)
    app.router.add_routes(pairing_routes)
    app.router.add_routes(live_sync_routes)
    app.router.add_routes(pwa_routes)
    app.router.add_routes(interactive_routes)
    app.router.add_routes(hmas_routes)
    app.router.add_routes(agora_routes)
    app.router.add_routes(a2a_routes)
    app.router.add_routes(agy_routes)
    app.router.add_routes(autopilot_routes)
    app.router.add_routes(self_test_routes)
    app.router.add_routes(telemetry_routes)
    app.router.add_routes(pages_routes)
    app.router.add_routes(template_routes)
    app.router.add_routes(routine_routes)
    app.router.add_routes(routine_studio_routes)
    app.router.add_routes(gameseerr_routes)
    app.router.add_routes(ha_exec_routes)
    app.router.add_routes(hermes_mcp_routes)
    app.router.add_routes(finance_routes)
    app.router.add_routes(finance_market_routes)
    app.router.add_routes(media_backdrop_routes)
    app.router.add_routes(media_converter_routes)
    app.router.add_routes(media_gateway_routes)
    register_media_music_routes(app)
    app.router.add_routes(account_routes)
    if shop_studio_routes is not None:
        app.router.add_routes(shop_studio_routes)
    for prefix, sub in (
        ("/assets/", "assets"),
        ("/canvaskit/", "canvaskit"),
        ("/icons/", "icons"),
        ("/static/", ""),
    ):
        path = os.path.join(STATIC, sub) if sub else STATIC
        if os.path.isdir(path):
            app.router.add_static(prefix, path)
    app.router.add_get("/.well-known/assetlinks.json", _assetlinks_json)
    app.router.add_get("/app/{tail:.*}", index)
    app.router.add_get(r"/{fname:[^/]+\.(?:js|mjs|wasm|json|png|svg|ico|webmanifest|map|css)}", static_root)
    app.on_response_prepare.append(_on_response_prepare)
    app.on_startup.append(on_startup)
    app.on_cleanup.append(on_cleanup)
    return app


if __name__ == "__main__":
    web.run_app(create_app(), host="0.0.0.0", port=PORT, access_log=None)
