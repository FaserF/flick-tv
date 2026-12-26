# SPDX-License-Identifier: GPL-3.0-only
"""Spotify-Connect-style Media Hub Connect registry and unified multi-protocol aggregator.

Unifies:
- `media_hub_connect`: Live launcher TV/Phone/Desktop/Web devices over WS/HTTP with
  1-tap ms-accurate playback & queue transfer and remote Audio Only control.
- `spotify_connect`: On-device librespot receivers + Spotify Web API Connect devices
  when a Spotify OAuth access token is linked.
- `chromecast`, `airplay`, `dlna`, `matter`, `home_assistant`: Existing cast bridges.
"""

from __future__ import annotations

import logging
import time
from dataclasses import asdict, dataclass, field
from typing import Any

import httpx

_LOGGER = logging.getLogger("media_hub.connect_hub")
_STALE_DEVICE_SECONDS = 120.0
_SUPPORTED_COMMANDS = frozenset(
    {"play", "pause", "toggle", "stop", "next", "previous", "seek", "volume", "mute", "audio_only"}
)


@dataclass(slots=True)
class ConnectDevice:
    """Normalized playback target across Media Hub Connect, Spotify Connect, Cast, AirPlay, DLNA & HA."""

    device_id: str
    name: str
    device_type: str = "speaker"
    protocol: str = "media_hub_connect"
    is_active: bool = False
    is_playing: bool = False
    volume: float | None = None
    supports_audio_only: bool = False
    audio_only: bool = False
    capabilities: list[str] = field(default_factory=list)
    host: str = ""
    port: int | None = None
    last_seen: float = field(default_factory=time.time)
    playback: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


class SpotifyConnectClient:
    """Minimal async Spotify Connect Web API controller (active only when token is configured)."""

    API_BASE = "https://api.spotify.com/v1/me/player"

    def __init__(self, token_provider: Any = None) -> None:
        self._token_provider = token_provider

    def _resolve_token(self) -> str:
        if callable(self._token_provider):
            try:
                return str(self._token_provider() or "").strip()
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Spotify token lookup failed: %s", exc)
        return ""

    async def list_devices(self) -> list[ConnectDevice]:
        token = self._resolve_token()
        if not token:
            return []
        try:
            async with httpx.AsyncClient(timeout=4.0) as client:
                resp = await client.get(
                    f"{self.API_BASE}/devices",
                    headers={"Authorization": f"Bearer {token}"},
                )
            if resp.status_code != 200:
                return []
            payload = resp.json()
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Spotify Connect device list failed: %s", exc)
            return []
        devices: list[ConnectDevice] = []
        for raw in payload.get("devices") or []:
            did = str(raw.get("id") or "").strip()
            if not did:
                continue
            vol_pct = raw.get("volume_percent")
            devices.append(
                ConnectDevice(
                    device_id=f"spotify:{did}",
                    name=str(raw.get("name") or "Spotify Device"),
                    device_type=str(raw.get("type") or "speaker").lower(),
                    protocol="spotify_connect",
                    is_active=bool(raw.get("is_active", False)),
                    is_playing=bool(raw.get("is_active", False)),
                    volume=round(float(vol_pct) / 100.0, 2) if isinstance(vol_pct, (int, float)) else None,
                    capabilities=["play", "pause", "next", "previous", "seek", "volume", "transfer"],
                )
            )
        return devices

    async def transfer(self, raw_device_id: str, *, play: bool = True) -> dict[str, Any]:
        token = self._resolve_token()
        if not token:
            return {"ok": False, "error": "spotify_token_missing"}
        clean_id = raw_device_id.removeprefix("spotify:")
        try:
            async with httpx.AsyncClient(timeout=5.0) as client:
                resp = await client.put(
                    self.API_BASE,
                    headers={"Authorization": f"Bearer {token}", "Content-Type": "application/json"},
                    json={"device_ids": [clean_id], "play": bool(play)},
                )
            return {"ok": resp.status_code in (200, 204), "status": resp.status_code, "protocol": "spotify_connect"}
        except Exception as exc:  # noqa: BLE001
            return {"ok": False, "error": str(exc), "protocol": "spotify_connect"}

    async def send_command(self, raw_device_id: str, command: str, value: Any = None) -> dict[str, Any]:
        token = self._resolve_token()
        if not token:
            return {"ok": False, "error": "spotify_token_missing"}
        clean_id = raw_device_id.removeprefix("spotify:")
        headers = {"Authorization": f"Bearer {token}"}
        method = "PUT"
        endpoint = ""
        params: dict[str, Any] = {"device_id": clean_id}
        if command == "play":
            endpoint = "/play"
        elif command == "pause":
            endpoint = "/pause"
        elif command == "next":
            method = "POST"
            endpoint = "/next"
        elif command == "previous":
            method = "POST"
            endpoint = "/previous"
        elif command == "seek" and value is not None:
            endpoint = "/seek"
            params["position_ms"] = max(0, int(value))
        elif command == "volume" and value is not None:
            endpoint = "/volume"
            vol = float(value)
            params["volume_percent"] = max(0, min(100, round(vol * 100 if vol <= 1.0 else vol)))
        else:
            return {"ok": False, "error": f"unsupported_spotify_command:{command}"}
        try:
            async with httpx.AsyncClient(timeout=5.0) as client:
                resp = await client.request(method, f"{self.API_BASE}{endpoint}", headers=headers, params=params)
            return {"ok": resp.status_code in (200, 204), "status": resp.status_code, "protocol": "spotify_connect"}
        except Exception as exc:  # noqa: BLE001
            return {"ok": False, "error": str(exc), "protocol": "spotify_connect"}


class MediaHubConnectRegistry:
    """In-memory live Connect session registry powering Spotify-Connect-style handoff."""

    def __init__(self, spotify_client: SpotifyConnectClient | None = None) -> None:
        self._devices: dict[str, ConnectDevice] = {}
        self._ws_senders: dict[str, Any] = {}
        self._active_device_id: str | None = None
        self.spotify = spotify_client or SpotifyConnectClient()

    def register_device(
        self,
        device_id: str,
        name: str,
        *,
        device_type: str = "speaker",
        protocol: str = "media_hub_connect",
        capabilities: list[str] | None = None,
        supports_audio_only: bool = False,
        audio_only: bool = False,
        volume: float | None = None,
        is_playing: bool = False,
        host: str = "",
        port: int | None = None,
        playback: dict[str, Any] | None = None,
    ) -> ConnectDevice:
        clean_id = device_id.strip()
        existing = self._devices.get(clean_id)
        caps = list(capabilities or ["play", "pause", "next", "previous", "seek", "volume", "transfer"])
        if supports_audio_only and "audio_only" not in caps:
            caps.append("audio_only")
        dev = ConnectDevice(
            device_id=clean_id,
            name=name.strip() or clean_id,
            device_type=device_type.strip().lower() or "speaker",
            protocol=protocol.strip().lower() or "media_hub_connect",
            is_active=(self._active_device_id == clean_id) or (existing.is_active if existing else False),
            is_playing=is_playing,
            volume=volume if volume is not None else (existing.volume if existing else None),
            supports_audio_only=supports_audio_only or ("audio_only" in caps),
            audio_only=audio_only,
            capabilities=caps,
            host=host or (existing.host if existing else ""),
            port=port if port is not None else (existing.port if existing else None),
            last_seen=time.time(),
            playback=dict(playback) if playback is not None else (dict(existing.playback) if existing else {}),
        )
        self._devices[clean_id] = dev
        if self._active_device_id is None and is_playing:
            self._active_device_id = clean_id
            dev.is_active = True
        return dev

    def attach_ws(self, device_id: str, sender: Any) -> None:
        self._ws_senders[device_id] = sender

    def detach_ws(self, device_id: str) -> None:
        self._ws_senders.pop(device_id, None)

    def prune_stale(self, max_age_seconds: float = _STALE_DEVICE_SECONDS) -> None:
        cutoff = time.time() - max_age_seconds
        stale = [did for did, dev in self._devices.items() if dev.last_seen < cutoff and did not in self._ws_senders]
        for did in stale:
            self._devices.pop(did, None)
            if self._active_device_id == did:
                self._active_device_id = None

    def get_device(self, device_id: str) -> ConnectDevice | None:
        return self._devices.get(device_id)

    def list_local_devices(self, *, prune: bool = True) -> list[ConnectDevice]:
        if prune:
            self.prune_stale()
        out: list[ConnectDevice] = []
        for dev in self._devices.values():
            dev.is_active = dev.device_id == self._active_device_id
            out.append(dev)
        return sorted(out, key=lambda d: (not d.is_active, not d.is_playing, d.name.lower()))

    async def _push_ws(self, device_id: str, payload: dict[str, Any]) -> bool:
        sender = self._ws_senders.get(device_id)
        if sender is None:
            return False
        try:
            await sender(payload)
            return True
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Connect WS push failed for %s: %s", device_id, exc)
            self._ws_senders.pop(device_id, None)
            return False

    async def transfer_playback(
        self,
        target_device_id: str,
        *,
        source_device_id: str | None = None,
        position_ms: int | None = None,
        queue: list[dict[str, Any]] | None = None,
        track: dict[str, Any] | None = None,
        play: bool = True,
    ) -> dict[str, Any]:
        if target_device_id.startswith("spotify:"):
            return await self.spotify.transfer(target_device_id, play=play)
        target = self._devices.get(target_device_id)
        if target is None:
            return {"ok": False, "error": "target_device_not_found"}

        src_id = source_device_id or self._active_device_id
        src = self._devices.get(src_id) if src_id and src_id != target_device_id else None
        merged_playback = dict(src.playback) if src else {}
        if track:
            merged_playback["track"] = track
        if position_ms is not None:
            merged_playback["position_ms"] = max(0, int(position_ms))
        if queue is not None:
            merged_playback["queue"] = list(queue)
            merged_playback["queue_len"] = len(queue)
        merged_playback["transferred_at_ms"] = int(time.time() * 1000)

        if src is not None:
            src.is_active = False
            src.is_playing = False
            await self._push_ws(src.device_id, {"type": "connect_pause_for_transfer", "target_device_id": target_device_id})

        self._active_device_id = target.device_id
        target.is_active = True
        target.is_playing = play
        target.playback = merged_playback
        target.last_seen = time.time()
        ws_delivered = await self._push_ws(
            target.device_id,
            {"type": "connect_transfer_in", "play": play, "playback": merged_playback},
        )
        return {
            "ok": True,
            "protocol": target.protocol,
            "active_device_id": target.device_id,
            "source_device_id": src.device_id if src else None,
            "position_ms": merged_playback.get("position_ms", 0),
            "ws_delivered": ws_delivered,
            "device": target.to_dict(),
        }

    async def send_command(
        self,
        command: str,
        *,
        target_device_id: str | None = None,
        value: Any = None,
    ) -> dict[str, Any]:
        cmd = command.strip().lower()
        if cmd not in _SUPPORTED_COMMANDS:
            return {"ok": False, "error": f"unsupported_command:{cmd}"}
        did = target_device_id or self._active_device_id
        if not did:
            return {"ok": False, "error": "no_active_device"}
        if did.startswith("spotify:"):
            return await self.spotify.send_command(did, cmd, value=value)
        dev = self._devices.get(did)
        if dev is None:
            return {"ok": False, "error": "target_device_not_found"}

        if cmd == "play":
            dev.is_playing = True
        elif cmd == "pause" or cmd == "stop":
            dev.is_playing = False
        elif cmd == "toggle":
            dev.is_playing = not dev.is_playing
        elif cmd == "seek" and value is not None:
            dev.playback["position_ms"] = max(0, int(value))
        elif cmd == "volume" and value is not None:
            v = float(value)
            dev.volume = round(max(0.0, min(1.0, v / 100.0 if v > 1.0 else v)), 2)
        elif cmd == "audio_only":
            dev.audio_only = (not dev.audio_only) if value is None else bool(value)

        dev.last_seen = time.time()
        ws_delivered = await self._push_ws(
            did,
            {"type": "connect_command", "command": cmd, "value": value, "audio_only": dev.audio_only},
        )
        return {
            "ok": True,
            "device_id": did,
            "command": cmd,
            "value": value,
            "ws_delivered": ws_delivered,
            "device": dev.to_dict(),
        }

    async def list_unified_devices(
        self,
        *,
        chromecasts: list[dict[str, Any]] | None = None,
        airplay_devices: list[dict[str, Any]] | None = None,
        dlna_devices: list[dict[str, Any]] | None = None,
        ha_devices: list[dict[str, Any]] | None = None,
        include_spotify_api: bool = True,
    ) -> dict[str, Any]:
        unified: list[ConnectDevice] = list(self.list_local_devices())
        seen_ids = {d.device_id for d in unified}

        if include_spotify_api:
            for sp in await self.spotify.list_devices():
                if sp.device_id not in seen_ids:
                    seen_ids.add(sp.device_id)
                    unified.append(sp)

        for proto, rows in (
            ("chromecast", chromecasts or ()),
            ("airplay", airplay_devices or ()),
            ("dlna", dlna_devices or ()),
            ("home_assistant", ha_devices or ()),
        ):
            for raw in rows:
                rid = str(raw.get("id") or raw.get("device_id") or "").strip()
                if not rid or rid in seen_ids:
                    continue
                seen_ids.add(rid)
                unified.append(
                    ConnectDevice(
                        device_id=rid,
                        name=str(raw.get("name") or rid),
                        device_type=str(raw.get("device_type") or "speaker"),
                        protocol=str(raw.get("kind") or proto),
                        host=str(raw.get("host") or ""),
                        port=raw.get("port") if isinstance(raw.get("port"), int) else None,
                        capabilities=["play", "pause", "volume", "transfer"],
                    )
                )

        summary: dict[str, int] = {}
        for dev in unified:
            summary[dev.protocol] = summary.get(dev.protocol, 0) + 1
        return {
            "active_device_id": self._active_device_id,
            "devices": [d.to_dict() for d in unified],
            "protocol_summary": summary,
        }
