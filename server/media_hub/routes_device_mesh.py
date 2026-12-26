# SPDX-License-Identifier: GPL-3.0-only
"""Unified Device Mesh & Remote Settings bridge routes for Web PWA and standalone Hub."""

from __future__ import annotations

import logging
import os
import time
import uuid
from typing import Any

import httpx
from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field

from .routes_connect import get_connect_registry

_LOGGER = logging.getLogger("media_hub.routes_device_mesh")


class MeshConnectRequest(BaseModel):
    target_device_id: str
    action: str
    request_id: str = Field(default_factory=lambda: uuid.uuid4().hex)
    bool_value: bool | None = None
    number_value: float | None = None
    string_value: str | None = None
    queue_track: dict[str, Any] | None = None
    from_index: int | None = None
    to_index: int | None = None


class MeshHandoffRequest(BaseModel):
    target_device_id: str
    kind: str = "music_audio"
    title: str = ""
    subtitle: str | None = None
    artwork_url: str | None = None
    stream_url: str | None = None
    item_id: str | None = None
    video_id: str | None = None
    position_ms: int = 0
    duration_ms: int = 0
    is_playing: bool = True
    audio_stream_index: int | None = None
    subtitle_stream_index: int | None = None
    queue: list[dict[str, Any]] = Field(default_factory=list)
    queue_index: int = 0
    shuffle: bool = False
    repeat_mode: str = "off"
    virtual_app_id: str | None = None
    virtual_app_route: str | None = None
    virtual_app_state_json: str | None = None
    web_url: str | None = None
    clipboard_text: str | None = None
    together_room_id: str | None = None
    auto_execute: bool = True
    pause_source_on_ack: bool = True


class MeshClipboardRequest(BaseModel):
    text: str
    mime_type: str = "text/plain"
    source_device_id: str = "web_pwa"
    source_device_name: str = "Web PWA"


class MeshTogetherRequest(BaseModel):
    action: str = "create"
    room_id: str = ""
    kind: str = "music_audio"
    item_id: str = ""
    title: str = ""
    position_ms: int = 0
    is_playing: bool = True


def _map_connect_device_to_mesh(dev: dict[str, Any]) -> dict[str, Any]:
    dtype = str(dev.get("device_type") or "speaker").lower()
    if "tv" in dtype:
        platform = "android_tv"
    elif "desktop" in dtype or "pc" in dtype or "win" in dtype:
        platform = "windows_desktop"
    elif "web" in dtype or "browser" in dtype:
        platform = "web_pwa"
    else:
        platform = "android_phone"
    pb = dev.get("playback") or None
    activity = None
    if pb and isinstance(pb, dict):
        activity = {
            "appId": "music_hub",
            "kind": "music_audio",
            "title": str(pb.get("title") or dev.get("name") or ""),
            "subtitle": str(pb.get("artist") or ""),
            "playback": pb,
            "updatedAtEpochMs": int(time.time() * 1000),
        }
    return {
        "deviceId": str(dev.get("device_id") or ""),
        "name": str(dev.get("name") or dev.get("device_id") or "Device"),
        "platform": platform,
        "online": True,
        "isLocal": False,
        "transport": str(dev.get("protocol") or "media_hub_connect"),
        "capabilities": list(dev.get("capabilities") or []),
        **({"activeActivity": activity} if activity else {}),
    }


def _clipboard_buf(state: Any) -> list[dict[str, Any]]:
    buf = getattr(state, "_mesh_clipboard", None)
    if not isinstance(buf, list):
        buf = []
        try:
            state._mesh_clipboard = buf
        except Exception:  # noqa: BLE001
            _LOGGER.debug("State object does not allow setting _mesh_clipboard")
    return buf


def _together_buf(state: Any) -> dict[str, dict[str, Any]]:
    buf = getattr(state, "_mesh_together_rooms", None)
    if not isinstance(buf, dict):
        buf = {}
        try:
            state._mesh_together_rooms = buf
        except Exception:  # noqa: BLE001
            _LOGGER.debug("State object does not allow setting _mesh_together_rooms")
    return buf


async def _ha_ws_call(msg_type: str, payload: dict[str, Any]) -> dict[str, Any] | None:
    sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
    if not sup_tok:
        return None
    try:
        async with httpx.AsyncClient(timeout=4.0) as client:
            resp = await client.post(
                "http://supervisor/core/api/services/smarthome_launcher/handoff",
                headers={"Authorization": f"Bearer {sup_tok}"},
                json=payload,
            )
            if resp.status_code == 200:
                return {"ok": True, "transport": "home_assistant", "type": msg_type}
    except httpx.HTTPError as exc:
        _LOGGER.debug("HA mesh forward skipped (%s): %s", msg_type, exc)
    return None


def build_device_mesh_router(state: Any, get_user: Any) -> APIRouter:
    """Create unified `/api/v1/mesh/*` router bridging Connect, Handoff, Clipboard & Together."""
    router = APIRouter(prefix="/api/v1/mesh", tags=["device_mesh"])
    user_auth = [Depends(get_user)]

    @router.get("/devices", dependencies=user_auth)
    async def list_mesh_devices() -> dict[str, Any]:
        reg = get_connect_registry(state)
        devices: list[dict[str, Any]] = []
        seen: set[str] = set()
        for dev in reg.list_local_devices():
            d = _map_connect_device_to_mesh(dev.to_dict())
            if d["deviceId"] and d["deviceId"] not in seen:
                seen.add(d["deviceId"])
                devices.append(d)
        hub = getattr(state, "playback_hub", None)
        if hub is not None and hasattr(hub, "snapshot"):
            for raw in hub.snapshot().get("devices") or []:
                did = str(raw.get("device_id") or "")
                if did and did not in seen:
                    seen.add(did)
                    devices.append(
                        _map_connect_device_to_mesh(
                            {
                                "device_id": did,
                                "name": raw.get("device_name") or did,
                                "device_type": raw.get("device_type") or "peer",
                                "protocol": "faserf_peer",
                                "capabilities": raw.get("capabilities") or [],
                            }
                        )
                    )
        return {
            "ok": True,
            "devices": devices,
            "clipboard": list(_clipboard_buf(state)),
            "togetherRooms": list(_together_buf(state).values()),
        }

    @router.post("/connect", dependencies=user_auth)
    async def send_mesh_connect(req: MeshConnectRequest) -> dict[str, Any]:
        reg = get_connect_registry(state)
        val = req.number_value if req.number_value is not None else (req.bool_value if req.bool_value is not None else req.string_value)
        res = await reg.send_command(req.target_device_id, req.action, val)
        if res.get("ok"):
            return {"handoffId": req.request_id, "targetDeviceId": req.target_device_id, **res}
        ha_res = await _ha_ws_call("connect", req.model_dump(exclude_none=True))
        if ha_res is not None:
            return {"handoffId": req.request_id, "targetDeviceId": req.target_device_id, **ha_res}
        return {"handoffId": req.request_id, "targetDeviceId": req.target_device_id, "ok": False, "message": str(res.get("error") or "Target unreachable")}

    @router.post("/handoff", dependencies=user_auth)
    async def dispatch_mesh_handoff(req: MeshHandoffRequest) -> dict[str, Any]:
        handoff_id = uuid.uuid4().hex
        hub = getattr(state, "handoff_hub", None)
        if hub is not None and hasattr(hub, "dispatch"):
            try:
                from .handoff_models import (
                    HandoffContentKind,
                    HandoffDispatchRequest,
                    UniversalHandoffPayload,
                )

                kind = HandoffContentKind(req.kind) if req.kind in {k.value for k in HandoffContentKind} else HandoffContentKind.VIRTUAL_APP
                dispatch_res = await hub.dispatch(
                    HandoffDispatchRequest(
                        target_ids=[req.target_device_id],
                        payload=UniversalHandoffPayload(
                            kind=kind,
                            title=req.title,
                            item_id=req.item_id,
                            video_id=req.video_id,
                            stream_url=req.stream_url,
                            position_ms=req.position_ms,
                            virtual_app_id=req.virtual_app_id,
                            virtual_app_route=req.virtual_app_route,
                            virtual_app_state_json=req.virtual_app_state_json,
                            web_url=req.web_url,
                            clipboard_text=req.clipboard_text,
                            together_room_id=req.together_room_id,
                            pause_source_on_success=req.pause_source_on_ack,
                        ),
                    )
                )
                return {"handoffId": handoff_id, "targetDeviceId": req.target_device_id, "ok": bool(dispatch_res.get("ok", True)), "message": str(dispatch_res.get("message") or "Dispatched")}
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Handoff hub dispatch fallback: %s", exc)
        ha_res = await _ha_ws_call("handoff", {"kind": req.kind, "title": req.title, "target_ids": [req.target_device_id], "position_ms": req.position_ms, **({"item_id": req.item_id} if req.item_id else {})})
        if ha_res is not None:
            return {"handoffId": handoff_id, "targetDeviceId": req.target_device_id, **ha_res}
        return {"handoffId": handoff_id, "targetDeviceId": req.target_device_id, "ok": False, "message": f"Target {req.target_device_id} unreachable"}

    @router.post("/pull/{source_device_id}", dependencies=user_auth)
    async def pull_mesh_activity(source_device_id: str) -> dict[str, Any]:
        reg = get_connect_registry(state)
        for dev in reg.list_local_devices():
            if dev.device_id == source_device_id and dev.playback:
                return {"ok": True, "envelope": {"handoffId": uuid.uuid4().hex, "sourceDeviceId": source_device_id, "targetDeviceId": "web_pwa", "kind": "music_audio", "title": dev.playback.get("title") or "Track", "positionMs": int(dev.playback.get("positionMs") or 0), "isPlaying": bool(dev.is_playing), "autoExecute": True}}
        raise HTTPException(status_code=404, detail="No active media on source device")

    @router.post("/clipboard", dependencies=user_auth)
    async def push_mesh_clipboard(req: MeshClipboardRequest) -> dict[str, Any]:
        text = req.text.strip()
        if not text:
            return {"ok": False}
        entry = {
            "id": uuid.uuid4().hex,
            "text": text,
            "mimeType": req.mime_type,
            "sourceDeviceId": req.source_device_id,
            "sourceDeviceName": req.source_device_name,
            "updatedAtEpochMs": int(time.time() * 1000),
        }
        buf = _clipboard_buf(state)
        buf[:] = [entry, *[x for x in buf if x.get("text") != text]][:20]
        return {"ok": True, "item": entry}

    @router.post("/together", dependencies=user_auth)
    async def mesh_together_action(req: MeshTogetherRequest) -> dict[str, Any]:
        rooms = _together_buf(state)
        rid = req.room_id.strip() or uuid.uuid4().hex[:6].upper()
        now_ms = int(time.time() * 1000)
        act = req.action.strip().lower()
        if act == "leave":
            rooms.pop(rid, None)
            return {"ok": True, "room": None}
        room = {
            "roomId": rid,
            "hostDeviceId": rooms.get(rid, {}).get("hostDeviceId") or "web_pwa",
            "kind": req.kind,
            "itemId": req.item_id,
            "title": req.title,
            "positionMs": max(0, req.position_ms),
            "isPlaying": req.is_playing,
            "participants": sorted(set([*(rooms.get(rid, {}).get("participants") or []), "web_pwa"])),
            "serverTimestampMs": now_ms,
        }
        rooms[rid] = room
        return {"ok": True, "room": room}

    return router
