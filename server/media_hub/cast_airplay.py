# SPDX-License-Identifier: GPL-3.0-only
"""Graceful AirPlay 2 / RAOP adapter with optional pyatv integration."""

from __future__ import annotations

import logging
from dataclasses import dataclass, field
from typing import Any

import httpx

_LOGGER = logging.getLogger("media_hub.cast_airplay")

AIRPLAY_SERVICE_TYPES = ("_airplay._tcp.local.", "_raop._tcp.local.")


def _load_pyatv() -> Any | None:
    try:
        import pyatv

        return pyatv
    except ImportError:
        return None


@dataclass(slots=True)
class AirPlayDevice:
    """Discovered AirPlay 2 or RAOP target."""

    identifier: str
    name: str
    host: str
    port: int = 7000
    model: str = "AirPlay"
    supports_video: bool = True
    supports_audio: bool = True
    requires_pairing: bool = False
    paired: bool = False
    credentials: dict[str, str] = field(default_factory=dict)

    def to_target_dict(self) -> dict[str, Any]:
        return {
            "target_id": f"airplay:{self.identifier}",
            "name": self.name,
            "protocol": "airplay_2",
            "device_type": "tv" if self.supports_video else "speaker",
            "model": self.model,
            "host": self.host,
            "port": self.port,
            "supports_video": self.supports_video,
            "supports_audio": self.supports_audio,
            "supports_virtual_app": False,
            "supports_multi_room": True,
            "online": True,
            "requires_pairing": self.requires_pairing and not self.paired,
        }


class AirPlayCastAdapter:
    """Discovers, pairs, and casts video/HLS/RAOP audio to AirPlay 2 targets."""

    def __init__(self) -> None:
        self._devices: dict[str, AirPlayDevice] = {}
        self._configs: dict[str, Any] = {}
        self._active_pairing: dict[str, Any] = {}

    @property
    def pyatv_installed(self) -> bool:
        return _load_pyatv() is not None

    def diagnostics(self) -> dict[str, Any]:
        installed = self.pyatv_installed
        return {
            "protocol": "airplay_2",
            "available": installed,
            "http_play_fallback": True,
            "service_types": list(AIRPLAY_SERVICE_TYPES),
            "cached_devices": len(self._devices),
            "status": "ready" if installed else "pyatv_not_installed_degraded_http_only",
        }

    def register_device(self, device: AirPlayDevice) -> None:
        self._devices[device.identifier] = device

    def get_device(self, target_id: str) -> AirPlayDevice | None:
        return self._devices.get(target_id.removeprefix("airplay:"))

    async def discover(self, timeout: float = 3.0) -> list[AirPlayDevice]:
        """Scan for _airplay._tcp. and _raop._tcp. receivers via pyatv when available."""
        pyatv = _load_pyatv()
        if pyatv is None:
            _LOGGER.debug("pyatv not installed; returning cached AirPlay devices only")
            return list(self._devices.values())
        import asyncio

        loop = asyncio.get_running_loop()
        try:
            configs = await pyatv.scan(loop, timeout=timeout)
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("AirPlay scan failed: %s", exc)
            return list(self._devices.values())

        found: list[AirPlayDevice] = []
        for cfg in configs:
            ident = str(cfg.identifier or cfg.address)
            services = list(getattr(cfg, "services", []) or [])
            has_airplay = any(str(getattr(s, "protocol", "")).lower().endswith("airplay") for s in services)
            has_raop = any(str(getattr(s, "protocol", "")).lower().endswith("raop") for s in services)
            port = int(services[0].port) if services else 7000
            dev = AirPlayDevice(
                identifier=ident,
                name=str(cfg.name),
                host=str(cfg.address),
                port=port,
                model=str(getattr(getattr(cfg, "device_info", None), "model_str", None) or "AirPlay 2"),
                supports_video=has_airplay or not has_raop,
                supports_audio=True,
                requires_pairing=any(
                    getattr(s, "pairing", None) is not None and str(s.pairing).lower().endswith("mandatory")
                    for s in services
                ),
            )
            self._devices[ident] = dev
            self._configs[ident] = cfg
            found.append(dev)
        return found

    async def begin_pairing(self, device_id: str, *, protocol: str = "airplay") -> dict[str, Any]:
        """Initiate HAP transient/PIN pairing for an AirPlay or RAOP receiver."""
        ident = device_id.removeprefix("airplay:")
        pyatv = _load_pyatv()
        if pyatv is None:
            return {
                "ok": False,
                "status": "pyatv_not_installed",
                "error": "Install optional dependency 'pyatv' to enable HAP/PIN pairing.",
            }
        cfg = self._configs.get(ident)
        if cfg is None:
            return {"ok": False, "status": "device_not_found", "error": f"Unknown AirPlay device: {ident}"}
        proto_enum = pyatv.const.Protocol.RAOP if protocol.lower() == "raop" else pyatv.const.Protocol.AirPlay
        import asyncio

        try:
            pairing = await pyatv.pair(cfg, proto_enum, asyncio.get_running_loop())
            await pairing.begin()
            self._active_pairing[ident] = pairing
            return {
                "ok": True,
                "device_id": f"airplay:{ident}",
                "status": "pin_required" if pairing.device_provides_pin else "confirm_pairing",
                "device_provides_pin": bool(pairing.device_provides_pin),
            }
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("AirPlay pairing start failed for %s: %s", ident, exc)
            return {"ok": False, "status": "pairing_error", "error": str(exc)}

    async def finish_pairing(self, device_id: str, pin: str) -> dict[str, Any]:
        """Complete an in-flight AirPlay HAP pairing session using the displayed PIN."""
        ident = device_id.removeprefix("airplay:")
        pairing = self._active_pairing.pop(ident, None)
        if pairing is None:
            return {"ok": False, "status": "no_active_pairing", "error": "Start pairing first"}
        try:
            if pin:
                pairing.pin(pin)
            await pairing.finish()
            has_paired = bool(pairing.has_paired)
            creds = getattr(pairing.service, "credentials", None)
            dev = self._devices.get(ident)
            if has_paired and dev is not None:
                dev.paired = True
                if creds:
                    dev.credentials["airplay"] = str(creds)
            await pairing.close()
            return {"ok": has_paired, "device_id": f"airplay:{ident}", "paired": has_paired}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("AirPlay pairing finish failed for %s: %s", ident, exc)
            return {"ok": False, "status": "pairing_failed", "error": str(exc)}

    async def play_url(
        self,
        target_id: str,
        url: str,
        *,
        position_ms: int = 0,
        is_video: bool = True,
    ) -> dict[str, Any]:
        """Cast video/HLS via AirPlay HTTP /play or pyatv stream_file/play_url."""
        dev = self.get_device(target_id)
        if dev is None:
            return {"ok": False, "error": "AirPlay device not found", "target_id": target_id}
        pyatv = _load_pyatv()
        cfg = self._configs.get(dev.identifier)
        if pyatv is not None and cfg is not None:
            import asyncio

            atv = None
            try:
                atv = await pyatv.connect(cfg, asyncio.get_running_loop())
                if is_video:
                    await atv.stream.play_url(url, position=max(0.0, position_ms / 1000.0))
                else:
                    await atv.stream.stream_file(url)
                return {"ok": True, "protocol": "airplay_2", "backend": "pyatv", "target_id": target_id}
            except Exception as exc:  # noqa: BLE001
                _LOGGER.warning("pyatv playback failed for %s, trying HTTP /play: %s", dev.name, exc)
            finally:
                if atv is not None:
                    atv.close()

        # Pure HTTP /play fallback for video/HLS streams on open AirPlay receivers.
        start_pos = max(0.0, min(1.0, 0.0)) if position_ms <= 0 else position_ms / 1000.0
        body = f"Content-Location: {url}\nStart-Position: {start_pos}\n".encode()
        try:
            async with httpx.AsyncClient(timeout=5.0) as client:
                resp = await client.post(
                    f"http://{dev.host}:{dev.port}/play",
                    content=body,
                    headers={"Content-Type": "text/parameters"},
                )
            if resp.status_code >= 400:
                return {
                    "ok": False,
                    "protocol": "airplay_2",
                    "status": "http_play_rejected",
                    "error": f"AirPlay HTTP /play returned {resp.status_code}",
                }
            return {"ok": True, "protocol": "airplay_2", "backend": "http_play", "target_id": target_id}
        except httpx.HTTPError as exc:
            return {"ok": False, "protocol": "airplay_2", "error": f"AirPlay HTTP /play failed: {exc}"}

    async def play_multi_room(self, target_ids: list[str], url: str, *, is_video: bool = False) -> dict[str, Any]:
        """Fan out AirPlay 2 / RAOP stream across multiple targets concurrently."""
        import asyncio

        results = await asyncio.gather(
            *(self.play_url(tid, url, is_video=is_video) for tid in target_ids),
            return_exceptions=False,
        )
        ok_count = sum(1 for r in results if r.get("ok"))
        return {"ok": ok_count > 0, "ok_count": ok_count, "total": len(target_ids), "results": results}
