"""Core REST, WebSocket, Pass QR, diagnostics, and noVNC Ingress proxy router for Smart Home Launcher Hub."""

from __future__ import annotations

import asyncio
import ipaddress
import logging
import os
from typing import Any
from urllib.parse import urlparse

import httpx
import websockets
from fastapi import (
    APIRouter,
    Depends,
    HTTPException,
    Request,
    WebSocket,
    WebSocketDisconnect,
)
from fastapi.responses import Response
from server.morphe import build_morphe_router
from server.nexscore import build_nexscore_router
from server.switchcraft import build_switchcraft_router

from .auth import AuthPrincipal, require_principal
from .lyrics_meaning import build_lyrics_meaning_router
from .playback_ws import build_playback_ws_router
from .routes_accounts import build_accounts_router
from .routes_backups import build_backups_router
from .routes_cast import build_cast_router
from .routes_connect import build_connect_router
from .routes_device_mesh import build_device_mesh_router
from .routes_ecosystem import build_ecosystem_router
from .routes_extensions import build_extensions_router
from .routes_handoff import build_handoff_router
from .routes_library import build_library_router
from .routes_lyrics import build_lyrics_router
from .routes_music_parity import build_music_parity_router
from .routes_music_pro import build_music_pro_router
from .routes_playback import build_playback_router
from .routes_plugin_sync import build_plugin_sync_router
from .routes_podcasts import build_podcasts_router
from .routes_radio import build_radio_router
from .routes_settings import build_settings_router
from .routes_shared_sessions import build_shared_sessions_router
from .routes_shorts import build_shorts_router
from .routes_sync_outbox import build_sync_outbox_router
from .routes_synthesis import build_synthesis_router
from .routes_video import build_video_router
from .store_models import build_custom_extension_ai_guide
from .system_info_routes import build_system_info_router
from .windows_remote_routes import build_windows_remote_router

_LOGGER = logging.getLogger("media_hub.routes")


def build_router(state: Any) -> APIRouter:
    """Create the aggregated Media Hub API router bound to shared application services."""
    router = APIRouter()

    def _get_user(request: Request) -> AuthPrincipal:
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        return require_principal(state.auth.resolve_request(request, supervisor_token=sup_tok))

    def _get_admin(request: Request) -> AuthPrincipal:
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        return require_principal(state.auth.resolve_request(request, supervisor_token=sup_tok), admin_only=True)

    user_auth = [Depends(_get_user)]
    admin_auth = [Depends(_get_admin)]

    router.include_router(build_playback_router(state, _get_user))
    router.include_router(build_playback_ws_router(state))
    router.include_router(build_library_router(state, _get_user, _get_admin))
    router.include_router(build_extensions_router(state, _get_admin))
    router.include_router(build_settings_router(state, _get_user, _get_admin))
    router.include_router(build_cast_router(state, _get_user))
    router.include_router(build_handoff_router(state, _get_user))
    router.include_router(build_ecosystem_router(state, _get_user))
    import os as _os
    from pathlib import Path

    router.include_router(build_backups_router(state, _get_user, Path(_os.getenv("DATA_DIR", "/data"))))
    router.include_router(build_plugin_sync_router(state, _get_user, Path(_os.getenv("DATA_DIR", "/data"))))
    router.include_router(build_synthesis_router(state, _get_user, _get_admin))
    router.include_router(build_sync_outbox_router(state, _get_user))
    router.include_router(build_video_router(state, _get_user))
    router.include_router(build_shorts_router(state, _get_user))
    router.include_router(build_radio_router(_get_user))
    router.include_router(build_podcasts_router(_get_user))
    router.include_router(build_lyrics_meaning_router(_get_user))
    router.include_router(build_lyrics_router(state, _get_user))
    router.include_router(build_music_pro_router(state, _get_user))
    router.include_router(build_music_parity_router(state, _get_user))
    router.include_router(build_accounts_router(state, _get_user))
    router.include_router(build_switchcraft_router(state, _get_user))
    router.include_router(build_morphe_router(state, _get_user))
    router.include_router(build_nexscore_router(state, _get_user))
    router.include_router(build_windows_remote_router(state, _get_user))
    router.include_router(build_connect_router(state, _get_user))
    router.include_router(build_device_mesh_router(state, _get_user))
    router.include_router(build_shared_sessions_router(state, _get_user))
    router.include_router(build_system_info_router(state, _get_user))

    @router.get("/api/v1/status", dependencies=user_auth)
    async def get_status(principal: AuthPrincipal = Depends(_get_user)) -> dict[str, Any]:
        payload = state.status_payload()
        payload["user"] = {
            "user_id": principal.user_id,
            "role": principal.role,
            "anonymous_only": principal.role == "guest",
        }
        return payload

    @router.get("/api/playback/state", dependencies=user_auth)
    async def get_playback_state_alias() -> dict[str, Any]:
        """Web SPA alias matching `/api/v1/playback/state`."""
        return dict(getattr(state, "_last_playback", {"state": "idle"}))

    @router.get("/api/backups/list", dependencies=user_auth)
    async def list_backups_alias(device_id: str = "default") -> dict[str, Any]:
        """Web SPA alias listing backup metadata for SmartHomeView."""
        from pathlib import Path as _Path

        from .routes_backups import _list_device_backups

        safe_dev = "".join(c for c in device_id.strip() if c.isalnum() or c in "._-")[:64] or "default"
        base_dir = _Path(_os.getenv("DATA_DIR", "/data")) / "launcher_backups"
        return {"device_id": safe_dev, "backups": _list_device_backups(base_dir, safe_dev)}

    @router.get("/api/v1/guides/custom-extension", dependencies=admin_auth)
    async def get_custom_extension_guide() -> dict[str, Any]:
        return build_custom_extension_ai_guide()

    @router.get("/api/v1/pass/qr", dependencies=admin_auth)
    async def create_pass_qr(request: Request) -> dict[str, Any]:
        fwd_host = (request.headers.get("x-forwarded-host") or request.headers.get("host") or "").split(":")[0].strip()
        pub_host = urlparse(state.public_url).hostname or "" if state.public_url else ""
        host_override = pub_host or (
            fwd_host if fwd_host and not fwd_host.startswith(("127.", "172.30.", "localhost")) else None
        )
        sess = state.pass_receiver.create_session(host_override=host_override)
        return {
            "invite_uri": sess.invite_uri(),
            "qr_png_base64": sess.qr_png_base64(),
            "last_transfer": state.pass_receiver.last_transfer,
        }

    @router.post("/pass")
    async def receive_pass_payload(request: Request) -> Response:
        raw = await request.body()
        try:
            payload = state.pass_receiver.open_binary_frame(raw)
            await state.apply_pass_payload(payload)
            return Response(content="ok", status_code=200, media_type="text/plain")
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("Rejected invalid /pass payload (%s)", type(exc).__name__)
            return Response(content="Invalid encrypted pass payload", status_code=400, media_type="text/plain")

    @router.get("/api/v1/debug/diagnostics", dependencies=admin_auth)
    async def debug_diagnostics() -> dict[str, Any]:
        exts = [
            {
                "id": e.manifest.id,
                "version": e.manifest.version,
                "enabled": e.enabled,
                "error_count": e.error_count,
                "last_error": e.last_error,
            }
            for e in state.extensions.extensions.values()
        ]
        return {
            "cdp_connected": state.cdp.connected,
            "novnc_enabled": state.novnc_enabled,
            "public_url": state.public_url,
            "db_backend": state.db.backend,
            "capabilities": state.extensions.private_capabilities_status(),
            "extensions": exts,
            "repos": list(state.extensions.repos),
            "active_group_sessions": len(state.group_sessions.sessions),
        }

    def _has_novnc_access(request: Request) -> bool:
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        principal = state.auth.resolve_request(request, supervisor_token=sup_tok)
        if principal and principal.is_admin:
            return True
        ticket = request.cookies.get("mediahub_login_ticket", "")
        data = state.auth.verify_token(ticket)
        return bool(data and data.get("purpose") == "provider_login")

    _novnc_client = httpx.AsyncClient(
        timeout=10.0,
        limits=httpx.Limits(max_connections=64, max_keepalive_connections=32),
    )

    @router.api_route("/novnc/{subpath:path}", methods=["GET", "HEAD"])
    async def proxy_novnc_http(subpath: str, request: Request) -> Response:
        if not _has_novnc_access(request):
            raise HTTPException(status_code=403, detail="Admin or active login session required")
        if not state.novnc_enabled:
            raise HTTPException(status_code=404, detail="noVNC disabled")
        target = f"http://127.0.0.1:6080/{subpath}"
        if request.url.query:
            target = f"{target}?{request.url.query}"
        resp = await _novnc_client.get(target)
        return Response(
            content=resp.content,
            status_code=resp.status_code,
            media_type=resp.headers.get("content-type", "application/octet-stream"),
        )

    @router.websocket("/novnc/websockify")
    async def proxy_novnc_ws(websocket: WebSocket) -> None:
        if not state.novnc_enabled:
            await websocket.close(code=1008)
            return
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        ticket = websocket.cookies.get("mediahub_login_ticket", "")
        ticket_data = state.auth.verify_token(ticket)
        allowed = bool(ticket_data and ticket_data.get("purpose") == "provider_login")
        if not allowed:
            client_host = websocket.client.host if websocket.client else ""
            try:
                is_local_ingress = ipaddress.ip_address(client_host).is_private
            except ValueError:
                is_local_ingress = False
            if websocket.headers.get("X-Ingress-Path") and is_local_ingress:
                allowed = True
            elif sup_tok and websocket.headers.get("Authorization") == f"Bearer {sup_tok}":
                allowed = True
            else:
                sess = websocket.cookies.get("mediahub_session", "")
                sess_data = state.auth.verify_token(sess)
                allowed = bool(sess_data and sess_data.get("role") == "owner")
        if not allowed:
            await websocket.close(code=1008)
            return

        await websocket.accept(subprotocol="binary")
        try:
            async with websockets.connect("ws://127.0.0.1:6080/websockify", subprotocols=["binary"]) as upstream:

                async def _c2u() -> None:
                    while True:
                        msg = await websocket.receive()
                        if msg["type"] == "websocket.disconnect":
                            break
                        if msg.get("bytes") is not None:
                            await upstream.send(msg["bytes"])
                        elif msg.get("text") is not None:
                            await upstream.send(msg["text"])

                async def _u2c() -> None:
                    async for data in upstream:
                        if isinstance(data, bytes):
                            await websocket.send_bytes(data)
                        else:
                            await websocket.send_text(data)

                await asyncio.gather(_c2u(), _u2c())
        except WebSocketDisconnect:
            return
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("noVNC websockify proxy ended: %s", exc)

    return router
