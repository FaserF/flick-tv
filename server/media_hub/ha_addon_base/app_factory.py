"""FastAPI application factory with standardized health, Ingress, and WebSocket endpoints."""

from __future__ import annotations

from collections.abc import AsyncIterator, Callable
from contextlib import AbstractAsyncContextManager, asynccontextmanager
from typing import Any

from fastapi import FastAPI, WebSocket, WebSocketDisconnect

from .events import WebSocketBus
from .middleware import IngressPrefixMiddleware


def create_addon_app(
    *,
    title: str,
    version: str,
    ws_bus: WebSocketBus | None = None,
    ws_auth: Callable[[WebSocket], Any] | None = None,
    lifespan_hook: Callable[[FastAPI], AbstractAsyncContextManager[None]] | None = None,
    health_provider: Callable[[], dict[str, Any]] | None = None,
) -> FastAPI:
    """Create a standardized FastAPI add-on app with Ingress middleware, /health, and /ws."""
    bus = ws_bus or WebSocketBus()

    @asynccontextmanager
    async def _lifespan(app: FastAPI) -> AsyncIterator[None]:
        if lifespan_hook is not None:
            async with lifespan_hook(app):
                yield
        else:
            yield

    app = FastAPI(title=title, version=version, lifespan=_lifespan)
    app.add_middleware(IngressPrefixMiddleware)
    app.state.ws_bus = bus

    @app.get("/health")
    @app.get("/api/health")
    async def _health() -> dict[str, Any]:
        payload: dict[str, Any] = {"status": "ok", "version": version}
        if health_provider is not None:
            payload.update(health_provider())
        return payload

    @app.websocket("/ws")
    async def _ws_endpoint(websocket: WebSocket) -> None:
        auth_check = ws_auth or getattr(app.state, "ws_auth", None)
        if auth_check is not None:
            if not auth_check(websocket):
                await websocket.close(code=1008)
                return
        elif getattr(app.state, "auth", None) is not None:
            import os

            sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
            principal = app.state.auth.resolve_request(websocket, supervisor_token=sup_tok)
            if principal is None:
                tok = (websocket.query_params.get("token") or "").strip()
                if not (tok and app.state.auth.verify_token(tok)):
                    await websocket.close(code=1008)
                    return
        else:
            await websocket.close(code=1008)
            return
        await bus.connect(websocket)
        try:
            while True:
                msg = await websocket.receive_text()
                if msg == "ping":
                    await websocket.send_json({"type": "pong"})
        except WebSocketDisconnect:
            await bus.disconnect(websocket)

    return app
