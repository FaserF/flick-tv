# SPDX-License-Identifier: GPL-3.0-only
"""Central deduplicating target registry, Trust Zone gate, and multi-protocol dispatcher."""

from __future__ import annotations

import asyncio
import ipaddress
import logging
import os
import re
from typing import Any

import httpx

from .cast_airplay import AirPlayCastAdapter
from .cast_dlna import DlnaCastAdapter
from .cast_google_extra import GoogleCastExtraAdapter
from .cast_matter import MatterCastAdapter
from .clipboard_drop import check_clipboard_privacy
from .handoff_models import (
    PROTOCOL_PRIORITY,
    HandoffContentKind,
    HandoffControlRequest,
    HandoffDeviceGroup,
    HandoffDispatchRequest,
    HandoffProtocol,
    HandoffTargetInfo,
    HandoffTargetRoute,
    TrustZone,
    UniversalHandoffPayload,
)

_LOGGER = logging.getLogger("media_hub.handoff_hub")
_CGNAT_NET = ipaddress.IPv4Network((0x64400000, 10))
_HOME_LAN_NETS = (
    ipaddress.IPv4Network((0x0A000000, 8)),
    ipaddress.IPv4Network((0xAC100000, 12)),
    ipaddress.IPv4Network((0xC0A80000, 16)),
    ipaddress.ip_network("fc00::/7"),
)


def _norm_name(raw: str) -> str:
    return re.sub(r"[^a-z0-9]+", "", raw.lower())


def classify_trust_zone(remote_ip: str) -> TrustZone:
    """Classify caller IP: private/ULA/loopback/link-local = HOME_LAN; CGNAT or public = REMOTE_WAN."""
    cleaned = (remote_ip or "").strip().split(",")[0].strip().strip("[]")
    if not cleaned or cleaned in ("testclient", "localhost"):
        return TrustZone.HOME_LAN
    try:
        ip = ipaddress.ip_address(cleaned)
    except ValueError:
        return TrustZone.REMOTE_WAN
    if ip.version == 4 and ip in _CGNAT_NET:
        return TrustZone.REMOTE_WAN
    if ip.is_loopback or ip.is_link_local:
        return TrustZone.HOME_LAN
    if any(ip in net for net in _HOME_LAN_NETS if net.version == ip.version):
        return TrustZone.HOME_LAN
    return TrustZone.REMOTE_WAN


def _is_virtual_ha_player(entity_id: str, attrs: dict[str, Any]) -> bool:
    eid = entity_id.lower()
    friendly = str(attrs.get("friendly_name") or "").lower()
    markers = ("jellyha_jellyfin_", "browser_mod_", "library_browser", "_browser")
    return any(m in eid for m in markers) or "library browser" in friendly


class HandoffHub:
    """Merges FaserF peers, Cast, Matter, AirPlay 2, DLNA, and HA entities with ranked fallback."""

    def __init__(self, state: Any) -> None:
        self.state = state
        self.dlna = DlnaCastAdapter()
        self.airplay = AirPlayCastAdapter()
        self.matter = MatterCastAdapter()
        self.google_extra = GoogleCastExtraAdapter(getattr(state, "audio", None))
        self._trusted_devices: set[str] = set()
        self._last_targets: dict[str, HandoffTargetInfo] = {}

    def diagnostics(self) -> dict[str, Any]:
        return {
            "google_cast": {"protocol": "google_cast", "available": True},
            "dlna_upnp": self.dlna.diagnostics(),
            "airplay_2": self.airplay.diagnostics(),
            "matter_casting": self.matter.diagnostics(),
            "trusted_remote_devices": sorted(self._trusted_devices),
        }

    def trust_device(self, device_id: str) -> None:
        if device_id.strip():
            self._trusted_devices.add(device_id.strip())

    def _collect_ws_peers(self) -> list[HandoffTargetInfo]:
        hub = getattr(self.state, "playback_hub", None)
        if hub is None:
            return []
        snap = hub.snapshot()
        out: list[HandoffTargetInfo] = []
        for dev in snap.get("devices") or []:
            if not isinstance(dev, dict):
                continue
            did = str(dev.get("device_id") or "").strip()
            if not did:
                continue
            caps = [str(c) for c in (dev.get("capabilities") or [])]
            dtype = str(dev.get("device_type") or "peer")
            out.append(HandoffTargetInfo(
                target_id=did, name=str(dev.get("device_name") or did), protocol=HandoffProtocol.FASERF_PEER,
                device_type=dtype, room=str(dev.get("room") or ""), host=str(dev.get("host") or ""),
                supports_video="audio_only" not in caps, supports_audio=True, supports_virtual_app=True,
                supports_multi_room=True, online=True, active_app=str(dev.get("active_app") or ""),
                active_state=str(dev.get("active_state") or ("playing" if dev.get("is_playing") else "idle")),
                capabilities=caps,
            ))
        return out

    async def _collect_ha_players(self, *, include_virtual: bool = False) -> list[HandoffTargetInfo]:
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        if not sup_tok:
            return []
        out: list[HandoffTargetInfo] = []
        try:
            async with httpx.AsyncClient(timeout=3.0) as client:
                resp = await client.get(
                    "http://supervisor/core/api/states",
                    headers={"Authorization": f"Bearer {sup_tok}"},
                )
                if resp.status_code != 200:
                    return []
                for st in resp.json():
                    eid = str(st.get("entity_id") or "")
                    if not eid.startswith("media_player.") or st.get("state") == "unavailable":
                        continue
                    attrs = st.get("attributes") or {}
                    if _is_virtual_ha_player(eid, attrs) and not include_virtual:
                        continue
                    out.append(HandoffTargetInfo(
                        target_id=eid, name=str(attrs.get("friendly_name") or eid),
                        protocol=HandoffProtocol.HOME_ASSISTANT,
                        device_type=str(attrs.get("device_class") or "speaker"),
                        model=str(st.get("state") or "ready"), room=str(attrs.get("area_name") or ""),
                        host=str(attrs.get("host") or attrs.get("ip_address") or ""), entity_id=eid,
                        supports_video=bool(attrs.get("supported_features", 0)), supports_audio=True,
                    ))
        except (httpx.HTTPError, ValueError) as exc:
            _LOGGER.debug("HA media_player scan skipped: %s", exc)
        return out

    async def discover_flat(
        self,
        *,
        refresh: bool = False,
        include_virtual: bool = False,
    ) -> list[HandoffTargetInfo]:
        items: list[HandoffTargetInfo] = self._collect_ws_peers()
        audio = getattr(self.state, "audio", None)
        if audio is not None and hasattr(audio, "discover_chromecasts"):
            casts = await asyncio.to_thread(audio.discover_chromecasts, 2.5, force_refresh=refresh)
            for cc in casts or []:
                uid = str(cc.get("id") or "")
                if not uid:
                    continue
                items.append(HandoffTargetInfo(
                    target_id=uid, name=str(cc.get("name") or uid), protocol=HandoffProtocol.GOOGLE_CAST,
                    device_type="tv" if "tv" in str(cc.get("model") or "").lower() else "speaker",
                    model=str(cc.get("model") or "Chromecast"), host=str(cc.get("host") or ""),
                    port=int(cc.get("port") or 8009), supports_video=True, supports_audio=True,
                    supports_virtual_app=True,
                ))
        if refresh:
            await asyncio.gather(
                self.dlna.discover(timeout=1.5),
                self.airplay.discover(timeout=1.5),
                self.matter.discover(timeout=1.2),
                return_exceptions=True,
            )
        for dev in self.dlna.list_cached():
            items.append(HandoffTargetInfo(**dev.to_target_dict()))
        for ap in self.airplay._devices.values():
            items.append(HandoffTargetInfo(**ap.to_target_dict()))
        for md in self.matter._devices.values():
            items.append(HandoffTargetInfo(**md.to_target_dict()))
        items.extend(await self._collect_ha_players(include_virtual=include_virtual))
        self._last_targets = {t.target_id: t for t in items}
        return items

    def deduplicate_and_rank(
        self,
        targets: list[HandoffTargetInfo],
        *,
        kind: HandoffContentKind | None = None,
    ) -> list[HandoffDeviceGroup]:
        """Group physical devices by IPv4 host or normalized name and order routes by priority."""
        buckets: dict[str, list[HandoffTargetInfo]] = {}
        name_to_key: dict[str, str] = {}
        for t in targets:
            if kind is not None and kind.requires_video and not t.supports_video:
                continue
            host_key = t.host.strip()
            name_key = _norm_name(t.name)
            is_web_tab = t.device_type == "web" and not host_key
            if host_key and host_key in buckets:
                key = host_key
            elif not is_web_tab and name_key and name_key in name_to_key:
                key = name_to_key[name_key]
            else:
                key = f"web:{t.target_id}" if is_web_tab else (host_key or name_key or t.target_id)
            buckets.setdefault(key, []).append(t)
            if not is_web_tab and name_key:
                name_to_key.setdefault(name_key, key)

        groups: list[HandoffDeviceGroup] = []
        for key, group_items in buckets.items():
            ordered = sorted(group_items, key=lambda x: PROTOCOL_PRIORITY[x.protocol])
            best = ordered[0]
            routes = [
                HandoffTargetRoute(
                    target_id=x.target_id,
                    protocol=x.protocol,
                    host=x.host,
                    port=x.port,
                    entity_id=x.entity_id,
                    supports_video=x.supports_video,
                    supports_audio=x.supports_audio,
                    supports_virtual_app=x.supports_virtual_app,
                    supports_multi_room=x.supports_multi_room,
                    online=x.online,
                    requires_pairing=x.requires_pairing,
                    extra=x.extra,
                )
                for x in ordered
            ]
            groups.append(
                HandoffDeviceGroup(
                    device_key=key,
                    name=best.name,
                    device_type=best.device_type,
                    model=best.model,
                    room=next((x.room for x in ordered if x.room), ""),
                    host=next((x.host for x in ordered if x.host), ""),
                    online=any(x.online for x in ordered),
                    active_app=next((x.active_app for x in ordered if x.active_app), ""),
                    active_state=next((x.active_state for x in ordered if x.active_state != "idle"), "idle"),
                    preferred_protocol=best.protocol,
                    preferred_target_id=best.target_id,
                    supports_video=any(x.supports_video for x in ordered),
                    supports_audio=any(x.supports_audio for x in ordered),
                    supports_virtual_app=any(x.supports_virtual_app for x in ordered),
                    supports_multi_room=any(x.supports_multi_room for x in ordered),
                    routes=routes,
                )
            )
        groups.sort(key=lambda g: (PROTOCOL_PRIORITY[g.preferred_protocol], g.name.lower()))
        return groups

    async def list_targets(
        self,
        *,
        refresh: bool = False,
        include_virtual: bool = False,
        kind: HandoffContentKind | None = None,
    ) -> list[dict[str, Any]]:
        flat = await self.discover_flat(refresh=refresh, include_virtual=include_virtual)
        return [g.model_dump() for g in self.deduplicate_and_rank(flat, kind=kind)]

    def _resolve_routes(self, target_id: str, forced: HandoffProtocol | None) -> list[HandoffTargetInfo]:
        info = self._last_targets.get(target_id)
        if info is not None:
            candidates = [
                t
                for t in self._last_targets.values()
                if (t.host and t.host == info.host) or _norm_name(t.name) == _norm_name(info.name)
            ]
        elif target_id.startswith("dlna:"):
            candidates = [HandoffTargetInfo(target_id=target_id, name=target_id, protocol=HandoffProtocol.DLNA_UPNP)]
        elif target_id.startswith("airplay:"):
            candidates = [HandoffTargetInfo(target_id=target_id, name=target_id, protocol=HandoffProtocol.AIRPLAY_2)]
        elif target_id.startswith("matter:"):
            candidates = [HandoffTargetInfo(target_id=target_id, name=target_id, protocol=HandoffProtocol.MATTER_CASTING)]
        elif target_id.startswith("media_player."):
            candidates = [
                HandoffTargetInfo(
                    target_id=target_id, name=target_id, protocol=HandoffProtocol.HOME_ASSISTANT, entity_id=target_id
                )
            ]
        else:
            candidates = [HandoffTargetInfo(target_id=target_id, name=target_id, protocol=HandoffProtocol.FASERF_PEER)]
        if forced is not None:
            filtered = [c for c in candidates if c.protocol == forced]
            return filtered if filtered else [HandoffTargetInfo(target_id=target_id, name=target_id, protocol=forced)]
        return sorted(candidates, key=lambda x: PROTOCOL_PRIORITY[x.protocol])

    async def _dispatch_via_protocol(
        self,
        route: HandoffTargetInfo,
        payload: UniversalHandoffPayload,
        *,
        user_id: str,
        base_url: str,
        entry: dict[str, Any],
    ) -> dict[str, Any]:
        proto = route.protocol
        if proto in (HandoffProtocol.FASERF_PEER, HandoffProtocol.SERVER_RELAY):
            hub = getattr(self.state, "playback_hub", None)
            sent = await hub.broadcast_handoff(entry) if hub is not None else 0
            return {"ok": True, "protocol": proto.value, "target_id": route.target_id, "ws_broadcast_clients": sent}

        stream_url = payload.stream_url or payload.file_transfer_url or payload.web_url
        if stream_url and hasattr(self.state, "cast") and payload.kind.is_media:
            signed = self.state.cast.create_signed_stream_url(
                user_id=user_id, track_url=stream_url, base_url=base_url
            )
            stream_url = signed["stream_url"]

        if proto == HandoffProtocol.GOOGLE_CAST:
            if payload.kind == HandoffContentKind.VIDEO_YOUTUBE and payload.video_id:
                return await self.google_extra.cast_youtube(
                    route.target_id,
                    payload.video_id,
                    position_ms=payload.position_ms,
                    fallback_stream_url=stream_url,
                    title=payload.title or "YouTube",
                )
            if payload.kind in (HandoffContentKind.VIRTUAL_APP, HandoffContentKind.WEB_URL):
                return await self.google_extra.cast_custom_receiver_payload(
                    route.target_id, payload.model_dump(mode="json")
                )
            return await self.google_extra.cast_media(
                route.target_id,
                stream_url,
                content_type=payload.mime_type or ("video/mp4" if payload.kind.requires_video else "audio/mpeg"),
                title=payload.title or "Smart Home Launcher",
                artwork_url=payload.artwork_url,
                is_live=payload.is_live or payload.kind in (HandoffContentKind.LIVE_TV, HandoffContentKind.CAMERA_STREAM),
                position_ms=payload.position_ms,
            )

        if proto == HandoffProtocol.DLNA_UPNP:
            return await self.dlna.play_uri(
                route.target_id,
                stream_url,
                title=payload.title or "Media",
                mime_type=payload.mime_type or ("video/mp4" if payload.kind.requires_video else "audio/mpeg"),
                is_video=payload.kind.requires_video,
                position_ms=payload.position_ms,
            )

        if proto == HandoffProtocol.AIRPLAY_2:
            return await self.airplay.play_url(
                route.target_id, stream_url, position_ms=payload.position_ms, is_video=payload.kind.requires_video
            )

        if proto == HandoffProtocol.MATTER_CASTING:
            if payload.kind == HandoffContentKind.VIRTUAL_APP and payload.virtual_app_id:
                return await self.matter.launch_app(
                    route.target_id, payload.virtual_app_id, data=payload.virtual_app_state_json
                )
            return await self.matter.launch_url(route.target_id, stream_url, title=payload.title)

        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        if not sup_tok:
            return {"ok": False, "protocol": proto.value, "error": "Home Assistant Supervisor API unavailable"}
        mtype = "video" if payload.kind.requires_video else "music"
        async with httpx.AsyncClient(timeout=6.0) as client:
            resp = await client.post(
                "http://supervisor/core/api/services/media_player/play_media",
                headers={"Authorization": f"Bearer {sup_tok}", "Content-Type": "application/json"},
                json={
                    "entity_id": route.entity_id or route.target_id,
                    "media_content_id": stream_url,
                    "media_content_type": mtype,
                    "extra": {"title": payload.title or "Smart Home Launcher"},
                },
            )
        if resp.status_code >= 400:
            return {"ok": False, "protocol": proto.value, "error": f"HA play_media failed ({resp.status_code})"}
        return {"ok": True, "protocol": proto.value, "target_id": route.target_id}

    async def dispatch(
        self,
        req: HandoffDispatchRequest,
        *,
        user_id: str,
        base_url: str,
        client_ip: str = "",
        pass_invite_uri: str = "",
    ) -> dict[str, Any]:
        hub = getattr(self.state, "playback_hub", None)
        snap = hub.snapshot() if hub is not None else {}
        payload = req.resolved_payload(snap)
        if payload.kind == HandoffContentKind.CLIPBOARD_TEXT:
            allowed, reason = check_clipboard_privacy(payload.clipboard_text, kids_mode=req.kids_mode)
            if not allowed:
                return {"ok": False, "status": "blocked_privacy", "error": reason}

        targets = req.resolved_targets()
        if not targets:
            return {"ok": False, "status": "invalid_request", "error": "At least one target_id is required"}

        trust_zone = classify_trust_zone(client_ip or req.client_ip)
        requires_approval = trust_zone == TrustZone.REMOTE_WAN and any(t not in self._trusted_devices for t in targets)
        source_dev = req.source_device.strip() or str(snap.get("active_device_id") or "")
        legacy_track = {
            "id": payload.item_id,
            "title": payload.title,
            "artist": payload.artist,
            "artwork_url": payload.artwork_url,
            "duration_ms": payload.duration_ms,
        }
        primary_target = targets[0]
        entry: dict[str, Any] = {}
        if hub is not None:
            entry = hub.record_handoff(
                target_device=primary_target.lower(),
                source_device=source_dev,
                user_id=user_id,
                track=legacy_track if (payload.item_id or payload.title) else None,
                position_ms=payload.position_ms,
                is_playing=payload.is_playing,
                room_id=req.room_id.strip().upper(),
                pass_invite_uri=pass_invite_uri,
                payload=payload.model_dump(mode="json"),
                target_ids=targets,
                trust_zone=trust_zone.value,
                approval_status="pending_approval" if requires_approval else "approved",
            )

        if requires_approval:
            sent = await hub.broadcast_event("handoff_approval_required", {"handoff": entry}) if hub is not None else 0
            return {
                "ok": True,
                "status": "pending_approval",
                "trust_zone": trust_zone.value,
                **entry,
                "ws_broadcast_clients": sent,
            }

        results: list[dict[str, Any]] = []
        for tid in targets:
            routes = self._resolve_routes(tid, req.forced_protocol)
            last_res: dict[str, Any] = {"ok": False, "target_id": tid, "error": "No compatible route"}
            for route in routes:
                res = await self._dispatch_via_protocol(
                    route, payload, user_id=user_id, base_url=base_url, entry=entry
                )
                last_res = res
                if res.get("ok"):
                    break
            results.append(last_res)

        ok_any = any(r.get("ok") for r in results)
        return {
            "ok": ok_any,
            "status": "dispatched" if ok_any else "failed",
            "trust_zone": trust_zone.value,
            **entry,
            "ws_broadcast_clients": sum(int(r.get("ws_broadcast_clients") or 0) for r in results),
            "results": results,
        }

    async def control(self, req: HandoffControlRequest) -> dict[str, Any]:
        proto = req.protocol
        if proto is None:
            info = self._last_targets.get(req.target_id)
            proto = info.protocol if info else None
        if proto is None:
            if req.target_id.startswith("dlna:"):
                proto = HandoffProtocol.DLNA_UPNP
            elif req.target_id.startswith("matter:"):
                proto = HandoffProtocol.MATTER_CASTING
            else:
                proto = HandoffProtocol.GOOGLE_CAST

        if proto == HandoffProtocol.GOOGLE_CAST:
            return await self.google_extra.control(
                req.target_id, req.action, position_ms=req.position_ms, volume=req.volume
            )
        if proto == HandoffProtocol.DLNA_UPNP:
            act = req.action.lower()
            if act == "play":
                return await self.dlna.resume(req.target_id)
            if act == "pause":
                return await self.dlna.pause(req.target_id)
            if act == "stop":
                return await self.dlna.stop(req.target_id)
            if act == "seek" and req.position_ms is not None:
                return await self.dlna.seek(req.target_id, req.position_ms)
            if act == "volume" and req.volume is not None:
                return await self.dlna.set_volume(req.target_id, req.volume)
            if act == "status":
                return await self.dlna.get_position_info(req.target_id)
        if proto == HandoffProtocol.MATTER_CASTING:
            return await self.matter.media_playback_command(
                req.target_id, req.action, position_ms=req.position_ms or 0
            )
        return {"ok": False, "error": f"Control unsupported for {proto.value}:{req.action}"}
