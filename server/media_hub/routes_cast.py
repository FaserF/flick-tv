# SPDX-License-Identifier: GPL-3.0-only
"""Chromecast, DLNA, AirPlay, Matter, and Home Assistant casting routes."""

from __future__ import annotations

import asyncio
import logging
import os
import re
from typing import Any

import httpx
from fastapi import APIRouter, Depends, HTTPException, Request
from pydantic import BaseModel

from server.config import APP_DISPLAY_NAME

from .auth import AuthPrincipal
from .routes_auth_helpers import request_base_url

_LOGGER = logging.getLogger("media_hub.routes_cast")


class CastPlayRequest(BaseModel):
    device_id: str
    title: str = APP_DISPLAY_NAME


class RemoteCastUrlRequest(BaseModel):
    track_url: str
    ttl_seconds: int = 14400
    mime_type: str = ""
    source_kind: str = "generic"


def _norm_name(raw: str) -> str:
    return re.sub(r"[^a-z0-9]+", "", raw.lower())


def _is_virtual_ha_player(entity_id: str, attrs: dict[str, Any]) -> bool:
    eid = entity_id.lower()
    friendly = str(attrs.get("friendly_name") or "").lower()
    virtual_markers = ("jellyha_jellyfin_", "browser_mod_", "library_browser", "_browser")
    return any(m in eid for m in virtual_markers) or "library browser" in friendly


def _routable_base(state: Any, request: Request) -> str:
    raw = request_base_url(state, request)
    resolver = getattr(getattr(state, "cast", None), "resolve_external_base_url", None)
    if callable(resolver):
        return str(resolver(raw))
    return raw


def build_cast_router(state: Any, get_user: Any) -> APIRouter:
    router = APIRouter()
    user_auth = [Depends(get_user)]
    user_dep = Depends(get_user)

    @router.get("/api/v1/cast/devices", dependencies=user_auth)
    async def list_cast_devices(refresh: bool = False, include_virtual: bool = False) -> dict[str, Any]:
        devices: list[dict[str, Any]] = []
        seen_names: set[str] = set()
        seen_hosts: set[str] = set()
        local_casts = await asyncio.to_thread(state.audio.discover_chromecasts, 3.5, force_refresh=refresh)
        for cc in local_casts:
            name_norm = _norm_name(str(cc.get("name") or ""))
            if name_norm:
                seen_names.add(name_norm)
            host = str(cc.get("host") or "").strip()
            if host:
                seen_hosts.add(host)
            devices.append({**cc, "kind": "chromecast"})

        # Enrich with AirPlay, DLNA, Media Hub Connect & Spotify Connect receivers
        hub = getattr(state, "handoff_hub", None)
        if hub is not None:
            for attr, kind in (("airplay", "airplay"), ("dlna", "dlna")):
                adapter = getattr(hub, attr, None)
                if adapter is None:
                    continue
                rows = adapter.list_cached() if hasattr(adapter, "list_cached") else list(getattr(adapter, "_devices", {}).values())
                for d in rows:
                    td = d.to_target_dict() if hasattr(d, "to_target_dict") else {}
                    if td.get("id"):
                        devices.append({**td, "kind": kind})
        conn_reg = getattr(state, "connect_registry", None)
        if conn_reg is not None:
            for cd in conn_reg.list_local_devices():
                devices.append({"id": cd.device_id, "name": cd.name, "kind": cd.protocol, "device_type": cd.device_type, "supports_audio_only": cd.supports_audio_only, "audio_only": cd.audio_only})

        virtual_hidden_count = 0
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        if sup_tok:
            try:
                async with httpx.AsyncClient(timeout=3.0) as client:
                    resp = await client.get(
                        "http://supervisor/core/api/states",
                        headers={"Authorization": f"Bearer {sup_tok}"},
                    )
                    if resp.status_code == 200:
                        for st in resp.json():
                            eid = str(st.get("entity_id") or "")
                            if not eid.startswith("media_player.") or st.get("state") == "unavailable":
                                continue
                            attrs = st.get("attributes") or {}
                            friendly = str(attrs.get("friendly_name") or eid)
                            ha_name_norm = _norm_name(friendly)
                            ha_slug_norm = _norm_name(eid.removeprefix("media_player."))
                            ha_host = str(attrs.get("host") or attrs.get("ip_address") or "").strip()
                            if (
                                (ha_name_norm and ha_name_norm in seen_names)
                                or (ha_slug_norm and ha_slug_norm in seen_names)
                                or (ha_host and ha_host in seen_hosts)
                            ):
                                continue
                            is_virt = _is_virtual_ha_player(eid, attrs)
                            if is_virt and not include_virtual:
                                virtual_hidden_count += 1
                                continue
                            devices.append(
                                {
                                    "id": eid,
                                    "name": friendly,
                                    "model": str(st.get("state") or "ready"),
                                    "kind": "home_assistant",
                                    "virtual": is_virt,
                                }
                            )
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("HA media_player discovery skipped: %s", exc)
        return {"devices": devices, "virtual_hidden_count": virtual_hidden_count}

    @router.post("/api/v1/cast/ha-play", dependencies=user_auth)
    async def cast_to_ha_player(
        payload: dict[str, Any],
        request: Request,
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        entity_id = str(payload.get("entity_id") or "")
        track_url = str(payload.get("track_url") or "")
        title = str(payload.get("title") or APP_DISPLAY_NAME)
        if not entity_id.startswith("media_player."):
            raise HTTPException(status_code=400, detail="Invalid media_player entity_id")
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        if not sup_tok:
            raise HTTPException(status_code=503, detail="Home Assistant Supervisor API unavailable")
        base_url = _routable_base(state, request)
        media_url = track_url
        if track_url:
            signed = state.cast.create_signed_stream_url(
                user_id=principal.user_id,
                track_url=track_url,
                base_url=base_url,
            )
            media_url = signed["stream_url"]
        try:
            async with httpx.AsyncClient(timeout=6.0) as client:
                resp = await client.post(
                    "http://supervisor/core/api/services/media_player/play_media",
                    headers={"Authorization": f"Bearer {sup_tok}", "Content-Type": "application/json"},
                    json={
                        "entity_id": entity_id,
                        "media_content_id": media_url,
                        "media_content_type": str(payload.get("content_type") or "music"),
                        "extra": {"title": title},
                    },
                )
        except httpx.HTTPError as exc:
            raise HTTPException(status_code=502, detail=f"HA cast error: {exc}") from exc
        if resp.status_code >= 400:
            raise HTTPException(status_code=502, detail=f"HA cast failed ({resp.status_code})")
        return {"ok": True, "entity_id": entity_id, "stream_url": media_url}

    @router.post("/api/v1/cast/play", dependencies=user_auth)
    async def cast_to_device(req: CastPlayRequest, request: Request) -> dict[str, Any]:
        root = _routable_base(state, request)
        if not root:
            raise HTTPException(status_code=503, detail="No routable LAN or public HTTPS URL available for casting")
        stream_url = f"{root}/api/v1/audio/stream"
        ok = state.audio.cast_url(req.device_id, stream_url, title=req.title)
        if not ok:
            raise HTTPException(status_code=404, detail="Cast target unreachable")
        return {"ok": True, "device_id": req.device_id, "stream_url": stream_url}

    @router.post("/api/v1/cast/remote-url", dependencies=user_auth)
    async def create_remote_cast_url(
        req: RemoteCastUrlRequest,
        request: Request,
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        base = _routable_base(state, request)
        return state.cast.create_signed_stream_url(
            user_id=principal.user_id,
            track_url=req.track_url,
            base_url=base,
            ttl_seconds=req.ttl_seconds,
            mime_type=req.mime_type,
            source_kind=req.source_kind,
        )

    @router.get("/api/v1/cast/diagnostics", dependencies=user_auth)
    async def cast_diagnostics() -> dict[str, Any]:
        hub = getattr(state, "handoff_hub", None)
        if hub is not None and hasattr(hub, "diagnostics"):
            return hub.diagnostics()
        return {"google_cast": {"available": True}, "note": "handoff_hub not initialized"}

    return router
