# SPDX-License-Identifier: GPL-3.0-only
"""Spotify-Connect-style Media Hub Connect REST & WebSocket routes."""

from __future__ import annotations

import asyncio
import logging
import os
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, WebSocket, WebSocketDisconnect
from pydantic import BaseModel, Field

from .connect_hub import MediaHubConnectRegistry, SpotifyConnectClient

_LOGGER = logging.getLogger("media_hub.routes_connect")


class ConnectRegisterRequest(BaseModel):
    device_id: str
    name: str
    device_type: str = "speaker"
    protocol: str = "media_hub_connect"
    capabilities: list[str] = Field(default_factory=list)
    supports_audio_only: bool = False
    audio_only: bool = False
    volume: float | None = None
    is_playing: bool = False
    host: str = ""
    port: int | None = None
    playback: dict[str, Any] | None = None


class ConnectTransferRequest(BaseModel):
    target_device_id: str
    source_device_id: str | None = None
    position_ms: int | None = None
    queue: list[dict[str, Any]] | None = None
    track: dict[str, Any] | None = None
    play: bool = True


class ConnectCommandRequest(BaseModel):
    command: str
    target_device_id: str | None = None
    value: Any = None


def get_connect_registry(state: Any) -> MediaHubConnectRegistry:
    reg = getattr(state, "connect_registry", None)
    if isinstance(reg, MediaHubConnectRegistry):
        return reg

    def _spotify_token() -> str:
        sync_store = getattr(state, "account_sync", None)
        if sync_store is not None and hasattr(sync_store, "get_token"):
            return str(sync_store.get_token("spotify") or "")
        return ""

    reg = MediaHubConnectRegistry(spotify_client=SpotifyConnectClient(token_provider=_spotify_token))
    try:
        state.connect_registry = reg
    except Exception:  # noqa: BLE001
        _LOGGER.debug("State object does not allow setting connect_registry attribute")
    return reg


def _collect_cast_targets(state: Any) -> tuple[list[dict[str, Any]], list[dict[str, Any]], list[dict[str, Any]]]:
    chromecasts: list[dict[str, Any]] = []
    airplays: list[dict[str, Any]] = []
    dlnas: list[dict[str, Any]] = []
    hub = getattr(state, "handoff_hub", None)
    if hub is not None:
        ap = getattr(hub, "airplay", None)
        if ap is not None and hasattr(ap, "_devices"):
            airplays = [d.to_target_dict() for d in ap._devices.values()]
        dl = getattr(hub, "dlna", None)
        if dl is not None and hasattr(dl, "list_cached"):
            dlnas = [d.to_target_dict() for d in dl.list_cached()]
    audio = getattr(state, "audio", None)
    if audio is not None and hasattr(audio, "cached_chromecasts"):
        chromecasts = list(audio.cached_chromecasts or [])
    return chromecasts, airplays, dlnas


def build_connect_router(state: Any, get_user: Any) -> APIRouter:
    router = APIRouter()
    user_auth = [Depends(get_user)]

    @router.get("/api/v1/connect/devices", dependencies=user_auth)
    async def list_connect_devices(refresh: bool = False) -> dict[str, Any]:
        reg = get_connect_registry(state)
        chromecasts, airplays, dlnas = _collect_cast_targets(state)
        if refresh and hasattr(getattr(state, "audio", None), "discover_chromecasts"):
            chromecasts = await asyncio.to_thread(state.audio.discover_chromecasts, 2.5, force_refresh=True)
        return await reg.list_unified_devices(
            chromecasts=chromecasts,
            airplay_devices=airplays,
            dlna_devices=dlnas,
        )

    @router.post("/api/v1/connect/register", dependencies=user_auth)
    async def register_connect_device(req: ConnectRegisterRequest) -> dict[str, Any]:
        reg = get_connect_registry(state)
        dev = reg.register_device(
            req.device_id,
            req.name,
            device_type=req.device_type,
            protocol=req.protocol,
            capabilities=req.capabilities,
            supports_audio_only=req.supports_audio_only,
            audio_only=req.audio_only,
            volume=req.volume,
            is_playing=req.is_playing,
            host=req.host,
            port=req.port,
            playback=req.playback,
        )
        return {"ok": True, "device": dev.to_dict()}

    @router.post("/api/v1/connect/transfer", dependencies=user_auth)
    async def transfer_connect_playback(req: ConnectTransferRequest) -> dict[str, Any]:
        reg = get_connect_registry(state)
        res = await reg.transfer_playback(
            req.target_device_id,
            source_device_id=req.source_device_id,
            position_ms=req.position_ms,
            queue=req.queue,
            track=req.track,
            play=req.play,
        )
        if not res.get("ok"):
            raise HTTPException(status_code=404 if "not_found" in str(res.get("error")) else 400, detail=res.get("error"))
        return res

    @router.post("/api/v1/connect/command", dependencies=user_auth)
    async def connect_command(req: ConnectCommandRequest) -> dict[str, Any]:
        reg = get_connect_registry(state)
        res = await reg.send_command(req.command, target_device_id=req.target_device_id, value=req.value)
        if not res.get("ok"):
            raise HTTPException(status_code=400, detail=res.get("error"))
        return res

    @router.websocket("/api/v1/connect/ws/{device_id}")
    async def connect_ws(ws: WebSocket, device_id: str) -> None:
        auth = getattr(state, "auth", None)
        principal = None
        if auth is not None:
            sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
            principal = auth.resolve_request(ws, supervisor_token=sup_tok)
            if principal is None:
                tok = (ws.query_params.get("token") or "").strip()
                if tok and auth.verify_token(tok):
                    principal = True
        if principal is None:
            await ws.close(code=1008)
            return
        await ws.accept()
        reg = get_connect_registry(state)
        reg.attach_ws(device_id, ws.send_json)
        try:
            await ws.send_json({"type": "connect_hello", "device_id": device_id})
            while True:
                msg = await ws.receive_json()
                if not isinstance(msg, dict):
                    continue
                mtype = str(msg.get("type") or "").lower()
                if mtype == "heartbeat":
                    reg.register_device(
                        device_id,
                        str(msg.get("name") or device_id),
                        device_type=str(msg.get("device_type") or "speaker"),
                        supports_audio_only=bool(msg.get("supports_audio_only", False)),
                        audio_only=bool(msg.get("audio_only", False)),
                        is_playing=bool(msg.get("is_playing", False)),
                        volume=msg.get("volume") if isinstance(msg.get("volume"), (int, float)) else None,
                        playback=msg.get("playback") if isinstance(msg.get("playback"), dict) else None,
                    )
                elif mtype == "command":
                    await reg.send_command(
                        str(msg.get("command") or ""),
                        target_device_id=msg.get("target_device_id"),
                        value=msg.get("value"),
                    )
        except WebSocketDisconnect:
            _LOGGER.debug("Connect WS disconnected: %s", device_id)
        finally:
            reg.detach_ws(device_id)

    return router
