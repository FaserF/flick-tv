# SPDX-License-Identifier: GPL-3.0-only
"""Matter Casting 1.3-1.5 discovery, UDC commissioning state, and cluster adapter."""

from __future__ import annotations

import json
import logging
import os
from dataclasses import dataclass, field
from typing import Any

_LOGGER = logging.getLogger("media_hub.cast_matter")

CLUSTER_CONTENT_LAUNCHER = 0x050A
CLUSTER_MEDIA_PLAYBACK = 0x0506
CLUSTER_APPLICATION_LAUNCHER = 0x050C
MATTER_SERVICE_TYPES = ("_matterd._udp.local.", "_matter._tcp.local.")


@dataclass(slots=True)
class MatterCastingDevice:
    """Discovered Matter Casting VideoPlayer or Commissionable Node."""

    node_id: str
    name: str
    host: str
    port: int = 5540
    vendor_id: int = 0
    product_id: int = 0
    commissioned: bool = False
    udc_state: str = "idle"  # idle | prompting | commissioned | rejected
    clusters: list[int] = field(
        default_factory=lambda: [
            CLUSTER_CONTENT_LAUNCHER,
            CLUSTER_MEDIA_PLAYBACK,
            CLUSTER_APPLICATION_LAUNCHER,
        ]
    )

    def to_target_dict(self) -> dict[str, Any]:
        return {
            "target_id": f"matter:{self.node_id}",
            "name": self.name,
            "protocol": "matter_casting",
            "device_type": "tv",
            "model": f"Matter Casting ({self.vendor_id}:{self.product_id})",
            "host": self.host,
            "port": self.port,
            "supports_video": True,
            "supports_audio": True,
            "supports_virtual_app": CLUSTER_APPLICATION_LAUNCHER in self.clusters,
            "supports_multi_room": False,
            "online": True,
            "requires_pairing": not self.commissioned,
            "extra": {
                "udc_state": self.udc_state,
                "clusters": [hex(c) for c in self.clusters],
            },
        }


class MatterCastAdapter:
    """Adapter for Matter Casting clusters with optional python-matter-server WS bridge."""

    def __init__(self, ws_url: str | None = None) -> None:
        self.ws_url = (ws_url if ws_url is not None else os.getenv("MATTER_SERVER_WS_URL", "")).strip()
        self._devices: dict[str, MatterCastingDevice] = {}

    def diagnostics(self) -> dict[str, Any]:
        return {
            "protocol": "matter_casting",
            "available": bool(self.ws_url),
            "ws_bridge_configured": bool(self.ws_url),
            "service_types": list(MATTER_SERVICE_TYPES),
            "clusters": {
                "ContentLauncher": hex(CLUSTER_CONTENT_LAUNCHER),
                "MediaPlayback": hex(CLUSTER_MEDIA_PLAYBACK),
                "ApplicationLauncher": hex(CLUSTER_APPLICATION_LAUNCHER),
            },
            "cached_devices": len(self._devices),
        }

    def register_device(self, device: MatterCastingDevice) -> None:
        self._devices[device.node_id] = device

    def get_device(self, target_id: str) -> MatterCastingDevice | None:
        return self._devices.get(target_id.removeprefix("matter:"))

    async def discover(self, timeout: float = 2.0) -> list[MatterCastingDevice]:
        """Browse _matterd._udp. / _matter._tcp. via zeroconf when available."""
        try:
            from zeroconf import ServiceBrowser, ServiceListener, Zeroconf
        except ImportError:
            _LOGGER.debug("zeroconf unavailable; Matter discovery returns cached nodes only")
            return list(self._devices.values())

        import asyncio

        found: dict[str, MatterCastingDevice] = {}

        class _Listener(ServiceListener):
            def add_service(self, zc: Zeroconf, stype: str, name: str) -> None:
                info = zc.get_service_info(stype, name, timeout=1500)
                if info is None:
                    return
                addrs = info.parsed_addresses()
                host = addrs[0] if addrs else ""
                props = {
                    k.decode("utf-8", errors="ignore"): v.decode("utf-8", errors="ignore")
                    for k, v in (info.properties or {}).items()
                    if isinstance(v, (bytes, bytearray))
                }
                node_id = props.get("ID") or name.split(".", 1)[0]
                friendly = props.get("DN") or props.get("RI") or node_id
                found[node_id] = MatterCastingDevice(
                    node_id=node_id,
                    name=friendly,
                    host=host,
                    port=int(info.port or 5540),
                    commissioned=stype.startswith("_matter._tcp"),
                )

            def update_service(self, zc: Zeroconf, stype: str, name: str) -> None:
                self.add_service(zc, stype, name)

            def remove_service(self, zc: Zeroconf, stype: str, name: str) -> None:
                return

        def _scan() -> None:
            zc = Zeroconf()
            listener = _Listener()
            browsers = [ServiceBrowser(zc, st, listener) for st in MATTER_SERVICE_TYPES]
            try:
                import time

                time.sleep(max(0.2, timeout))
            finally:
                for b in browsers:
                    b.cancel()
                zc.close()

        try:
            await asyncio.to_thread(_scan)
        except OSError as exc:
            _LOGGER.debug("Matter mDNS scan failed: %s", exc)
        for nid, dev in found.items():
            self._devices[nid] = dev
        return list(self._devices.values())

    async def start_udc_commissioning(
        self,
        device_id: str,
        *,
        setup_code: str = "",
        account_id: str = "",
    ) -> dict[str, Any]:
        """Track User-Directed Commissioning (UDC) prompt state and optionally relay to Matter server."""
        dev = self.get_device(device_id)
        if dev is None:
            return {"ok": False, "error": "Matter device not found", "device_id": device_id}
        dev.udc_state = "prompting"
        if not self.ws_url:
            return {
                "ok": True,
                "device_id": f"matter:{dev.node_id}",
                "udc_state": dev.udc_state,
                "bridge": "local_state_only",
                "note": "Configure MATTER_SERVER_WS_URL to complete live commissioning.",
            }
        res = await self._ws_command(
            "commission_with_code" if setup_code else "commission_on_network",
            {"node_id": dev.node_id, "code": setup_code, "account_id": account_id},
        )
        if res.get("ok"):
            dev.commissioned = True
            dev.udc_state = "commissioned"
        return {**res, "device_id": f"matter:{dev.node_id}", "udc_state": dev.udc_state}

    async def _ws_command(self, command: str, args: dict[str, Any]) -> dict[str, Any]:
        if not self.ws_url:
            return {
                "ok": False,
                "status": "matter_server_not_configured",
                "error": "MATTER_SERVER_WS_URL is not configured",
                "command": command,
            }
        try:
            import websockets

            async with websockets.connect(self.ws_url, open_timeout=4.0, close_timeout=2.0) as ws:
                msg = {"message_id": "1", "command": command, "args": args}
                await ws.send(json.dumps(msg))
                raw = await ws.recv()
                data = json.loads(raw) if isinstance(raw, (str, bytes)) else {}
                ok = "error_code" not in data
                return {"ok": ok, "response": data, "error": str(data.get("details") or "") if not ok else ""}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("Matter WS bridge command '%s' failed: %s", command, exc)
            return {"ok": False, "error": f"Matter WS error: {exc}"}

    async def launch_url(self, target_id: str, url: str, *, title: str = "") -> dict[str, Any]:
        """Invoke ContentLauncher (0x050A) LaunchURL command."""
        dev = self.get_device(target_id)
        if dev is None:
            return {"ok": False, "error": "Matter device not found"}
        return await self._ws_command(
            "device_command",
            {
                "node_id": dev.node_id,
                "endpoint_id": 1,
                "cluster_id": CLUSTER_CONTENT_LAUNCHER,
                "command_name": "LaunchURL",
                "payload": {"contentURL": url, "displayString": title},
            },
        )

    async def launch_app(self, target_id: str, app_id: str, *, data: str = "") -> dict[str, Any]:
        """Invoke ApplicationLauncher (0x050C) LaunchApp command."""
        dev = self.get_device(target_id)
        if dev is None:
            return {"ok": False, "error": "Matter device not found"}
        return await self._ws_command(
            "device_command",
            {
                "node_id": dev.node_id,
                "endpoint_id": 1,
                "cluster_id": CLUSTER_APPLICATION_LAUNCHER,
                "command_name": "LaunchApp",
                "payload": {"application": {"applicationID": app_id}, "data": data},
            },
        )

    async def media_playback_command(self, target_id: str, action: str, *, position_ms: int = 0) -> dict[str, Any]:
        """Invoke MediaPlayback (0x0506) cluster command."""
        dev = self.get_device(target_id)
        if dev is None:
            return {"ok": False, "error": "Matter device not found"}
        cmd_map = {
            "play": ("Play", {}),
            "pause": ("Pause", {}),
            "stop": ("Stop", {}),
            "seek": ("Seek", {"position": max(0, int(position_ms))}),
        }
        entry = cmd_map.get(action.lower())
        if entry is None:
            return {"ok": False, "error": f"Unsupported Matter MediaPlayback action: {action}"}
        command_name, payload = entry
        return await self._ws_command(
            "device_command",
            {
                "node_id": dev.node_id,
                "endpoint_id": 1,
                "cluster_id": CLUSTER_MEDIA_PLAYBACK,
                "command_name": command_name,
                "payload": payload,
            },
        )
