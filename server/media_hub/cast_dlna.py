# SPDX-License-Identifier: GPL-3.0-only
"""Async SSDP discovery, UPnP device XML parser, and SOAP MediaRenderer adapter."""

from __future__ import annotations

import asyncio
import html
import logging
import socket
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from typing import Any
from urllib.parse import urljoin, urlparse

import httpx

_LOGGER = logging.getLogger("media_hub.cast_dlna")

try:
    from defusedxml import ElementTree as _DEFUSED_ET
except ImportError:
    _DEFUSED_ET = None


def _safe_xml_fromstring(xml_text: str) -> ET.Element:
    """Parse XML safely via defusedxml when installed, rejecting DTD/ENTITY declarations."""
    if _DEFUSED_ET is not None:
        return _DEFUSED_ET.fromstring(xml_text)
    upper = xml_text.upper()
    if "<!DOCTYPE" in upper or "<!ENTITY" in upper:
        raise ET.ParseError("XML DTD/ENTITY declarations are prohibited")
    return ET.fromstring(xml_text)

SSDP_ADDR = "239.255.255.250"
SSDP_PORT = 1900
MEDIA_RENDERER_ST = "urn:schemas-upnp-org:device:MediaRenderer:1"
AV_TRANSPORT_NS = "urn:schemas-upnp-org:service:AVTransport:1"
RENDERING_CONTROL_NS = "urn:schemas-upnp-org:service:RenderingControl:1"


def _has_async_upnp_client() -> bool:
    try:
        import async_upnp_client  # noqa: F401

        return True
    except ImportError:
        return False


def _strip_ns(tag: str) -> str:
    return tag.rsplit("}", 1)[-1] if "}" in tag else tag


def _find_child_text(parent: ET.Element, name: str) -> str:
    for elem in parent:
        if _strip_ns(elem.tag) == name and elem.text:
            return elem.text.strip()
    return ""


def _parse_hhmmss_to_ms(raw: str) -> int:
    text = (raw or "").strip()
    if not text or text.upper() == "NOT_IMPLEMENTED":
        return 0
    parts = text.split(":")
    if len(parts) != 3:
        return 0
    try:
        hours = int(parts[0])
        minutes = int(parts[1])
        seconds = float(parts[2])
        return max(0, int((hours * 3600 + minutes * 60 + seconds) * 1000))
    except ValueError:
        return 0


def _format_ms_to_hhmmss(position_ms: int) -> str:
    total_s = max(0, int(position_ms) // 1000)
    hours, rem = divmod(total_s, 3600)
    minutes, seconds = divmod(rem, 60)
    return f"{hours:02d}:{minutes:02d}:{seconds:02d}"


def build_didl_lite(url: str, *, title: str = "Media", mime_type: str = "audio/mpeg", is_video: bool = False) -> str:
    """Build a minimal DIDL-Lite metadata XML envelope with protocolInfo flags."""
    upnp_class = "object.item.videoItem" if is_video else "object.item.audioItem.musicTrack"
    dlna_flags = "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
    protocol_info = f"http-get:*:{mime_type}:{dlna_flags}"
    safe_title = html.escape(title or "Media")
    safe_url = html.escape(url)
    return (
        '<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" '
        'xmlns:dc="http://purl.org/dc/elements/1.1/" '
        'xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">'
        '<item id="0" parentID="-1" restricted="1">'
        f"<dc:title>{safe_title}</dc:title>"
        f"<upnp:class>{upnp_class}</upnp:class>"
        f'<res protocolInfo="{html.escape(protocol_info)}">{safe_url}</res>'
        "</item></DIDL-Lite>"
    )


def build_soap_envelope(service_ns: str, action: str, args: dict[str, Any]) -> bytes:
    """Construct a SOAP 1.1 action request body."""
    body_items = "".join(f"<{k}>{html.escape(str(v))}</{k}>" for k, v in args.items())
    xml = (
        '<?xml version="1.0" encoding="utf-8"?>'
        '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
        's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">'
        "<s:Body>"
        f'<u:{action} xmlns:u="{service_ns}">{body_items}</u:{action}>'
        "</s:Body></s:Envelope>"
    )
    return xml.encode("utf-8")


@dataclass(slots=True)
class DlnaDevice:
    """Parsed UPnP MediaRenderer description."""

    udn: str
    friendly_name: str
    location: str
    host: str
    port: int | None
    model_name: str = ""
    av_transport_url: str = ""
    rendering_control_url: str = ""
    extra: dict[str, Any] = field(default_factory=dict)

    def to_target_dict(self) -> dict[str, Any]:
        return {
            "target_id": f"dlna:{self.udn}",
            "name": self.friendly_name,
            "protocol": "dlna_upnp",
            "device_type": "renderer",
            "model": self.model_name or "DLNA Renderer",
            "host": self.host,
            "port": self.port,
            "supports_video": True,
            "supports_audio": True,
            "supports_virtual_app": False,
            "supports_multi_room": False,
            "online": True,
            "extra": {
                "location": self.location,
                "av_transport_url": self.av_transport_url,
                "rendering_control_url": self.rendering_control_url,
            },
        }


def parse_ssdp_response(raw: bytes, fallback_host: str = "") -> dict[str, str]:
    """Parse HTTP-like SSDP response headers into a lowercase dictionary."""
    text = raw.decode("utf-8", errors="ignore")
    headers: dict[str, str] = {}
    for line in text.splitlines()[1:]:
        if ":" not in line:
            continue
        k, v = line.split(":", 1)
        headers[k.strip().lower()] = v.strip()
    if fallback_host and "source_ip" not in headers:
        headers["source_ip"] = fallback_host
    return headers


def parse_device_xml(xml_text: str, location: str) -> DlnaDevice | None:
    """Parse a UPnP MediaRenderer XML description into a DlnaDevice."""
    try:
        root = _safe_xml_fromstring(xml_text)
    except (ET.ParseError, ValueError) as exc:
        _LOGGER.debug("Invalid UPnP XML from %s: %s", location, exc)
        return None
    device_el = next((el for el in root.iter() if _strip_ns(el.tag) == "device"), None)
    if device_el is None:
        return None
    udn = _find_child_text(device_el, "UDN") or location
    friendly = _find_child_text(device_el, "friendlyName") or "DLNA Device"
    model = _find_child_text(device_el, "modelName")
    av_url = ""
    rc_url = ""
    for svc in device_el.iter():
        if _strip_ns(svc.tag) != "service":
            continue
        st = _find_child_text(svc, "serviceType")
        ctrl = _find_child_text(svc, "controlURL")
        if not ctrl:
            continue
        abs_ctrl = urljoin(location, ctrl)
        if "AVTransport" in st:
            av_url = abs_ctrl
        elif "RenderingControl" in st:
            rc_url = abs_ctrl
    if not av_url:
        return None
    parsed = urlparse(location)
    return DlnaDevice(
        udn=udn,
        friendly_name=friendly,
        location=location,
        host=parsed.hostname or "",
        port=parsed.port,
        model_name=model,
        av_transport_url=av_url,
        rendering_control_url=rc_url,
    )


class _SsdpProtocol(asyncio.DatagramProtocol):
    def __init__(self) -> None:
        self.responses: dict[str, dict[str, str]] = {}

    def datagram_received(self, data: bytes, addr: tuple[str, int]) -> None:
        hdrs = parse_ssdp_response(data, fallback_host=addr[0])
        loc = hdrs.get("location")
        if loc:
            self.responses[loc] = hdrs


class DlnaCastAdapter:
    """Discovers UPnP MediaRenderer devices and dispatches SOAP playback commands."""

    def __init__(self) -> None:
        self._devices: dict[str, DlnaDevice] = {}
        self.backend = "async_upnp_client" if _has_async_upnp_client() else "pure_asyncio_httpx"

    def diagnostics(self) -> dict[str, Any]:
        return {
            "protocol": "dlna_upnp",
            "available": True,
            "backend": self.backend,
            "cached_devices": len(self._devices),
        }

    def list_cached(self) -> list[DlnaDevice]:
        return list(self._devices.values())

    def register_device(self, device: DlnaDevice) -> None:
        self._devices[device.udn] = device

    def get_device(self, target_id: str) -> DlnaDevice | None:
        key = target_id.removeprefix("dlna:")
        return self._devices.get(key)

    async def discover(self, timeout: float = 2.5) -> list[DlnaDevice]:
        """Run SSDP M-SEARCH for MediaRenderer:1 and fetch device XML descriptions."""
        loop = asyncio.get_running_loop()
        locations: dict[str, dict[str, str]] = {}
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.setblocking(False)
        try:
            sock.bind(("0.0.0.0", 0))
            transport, protocol = await loop.create_datagram_endpoint(lambda: _SsdpProtocol(), sock=sock)
            msg = (
                "M-SEARCH * HTTP/1.1\r\n"
                f"HOST: {SSDP_ADDR}:{SSDP_PORT}\r\n"
                'MAN: "ssdp:discover"\r\n'
                f"MX: {max(1, int(timeout))}\r\n"
                f"ST: {MEDIA_RENDERER_ST}\r\n\r\n"
            ).encode("ascii")
            try:
                transport.sendto(msg, (SSDP_ADDR, SSDP_PORT))
                await asyncio.sleep(timeout)
                locations = dict(protocol.responses)
            finally:
                transport.close()
        except OSError as exc:
            _LOGGER.debug("SSDP discovery unavailable: %s", exc)
            sock.close()
            return list(self._devices.values())

        found: list[DlnaDevice] = []
        async with httpx.AsyncClient(timeout=3.0) as client:
            for loc in locations:
                try:
                    resp = await client.get(loc)
                    if resp.status_code != 200:
                        continue
                    dev = parse_device_xml(resp.text, loc)
                    if dev is not None:
                        self._devices[dev.udn] = dev
                        found.append(dev)
                except httpx.HTTPError as exc:
                    _LOGGER.debug("UPnP description fetch failed for %s: %s", loc, exc)
        return found

    async def _soap_call(
        self,
        control_url: str,
        service_ns: str,
        action: str,
        args: dict[str, Any],
        timeout: float = 5.0,
    ) -> tuple[bool, str]:
        if not control_url:
            return False, "Missing controlURL"
        headers = {
            "Content-Type": 'text/xml; charset="utf-8"',
            "SOAPAction": f'"{service_ns}#{action}"',
        }
        body = build_soap_envelope(service_ns, action, args)
        try:
            async with httpx.AsyncClient(timeout=timeout) as client:
                resp = await client.post(control_url, content=body, headers=headers)
            if resp.status_code >= 400:
                return False, f"SOAP {action} failed ({resp.status_code})"
            return True, resp.text
        except httpx.HTTPError as exc:
            return False, f"SOAP {action} error: {exc}"

    async def play_uri(
        self,
        target_id: str,
        url: str,
        *,
        title: str = "Media",
        mime_type: str = "audio/mpeg",
        is_video: bool = False,
        position_ms: int = 0,
    ) -> dict[str, Any]:
        dev = self.get_device(target_id)
        if dev is None:
            return {"ok": False, "error": "DLNA device not found", "target_id": target_id}
        didl = build_didl_lite(url, title=title, mime_type=mime_type, is_video=is_video)
        ok, err = await self._soap_call(
            dev.av_transport_url,
            AV_TRANSPORT_NS,
            "SetAVTransportURI",
            {"InstanceID": 0, "CurrentURI": url, "CurrentURIMetaData": didl},
        )
        if not ok:
            return {"ok": False, "error": err, "target_id": target_id}
        ok, err = await self._soap_call(
            dev.av_transport_url,
            AV_TRANSPORT_NS,
            "Play",
            {"InstanceID": 0, "Speed": "1"},
        )
        if not ok:
            return {"ok": False, "error": err, "target_id": target_id}
        if position_ms > 0:
            await self.seek(target_id, position_ms)
        return {"ok": True, "protocol": "dlna_upnp", "target_id": target_id}

    async def pause(self, target_id: str) -> dict[str, Any]:
        dev = self.get_device(target_id)
        if dev is None:
            return {"ok": False, "error": "DLNA device not found"}
        ok, err = await self._soap_call(dev.av_transport_url, AV_TRANSPORT_NS, "Pause", {"InstanceID": 0})
        return {"ok": ok, "error": "" if ok else err}

    async def resume(self, target_id: str) -> dict[str, Any]:
        dev = self.get_device(target_id)
        if dev is None:
            return {"ok": False, "error": "DLNA device not found"}
        ok, err = await self._soap_call(
            dev.av_transport_url, AV_TRANSPORT_NS, "Play", {"InstanceID": 0, "Speed": "1"}
        )
        return {"ok": ok, "error": "" if ok else err}

    async def stop(self, target_id: str) -> dict[str, Any]:
        dev = self.get_device(target_id)
        if dev is None:
            return {"ok": False, "error": "DLNA device not found"}
        ok, err = await self._soap_call(dev.av_transport_url, AV_TRANSPORT_NS, "Stop", {"InstanceID": 0})
        return {"ok": ok, "error": "" if ok else err}

    async def seek(self, target_id: str, position_ms: int) -> dict[str, Any]:
        dev = self.get_device(target_id)
        if dev is None:
            return {"ok": False, "error": "DLNA device not found"}
        ok, err = await self._soap_call(
            dev.av_transport_url,
            AV_TRANSPORT_NS,
            "Seek",
            {"InstanceID": 0, "Unit": "REL_TIME", "Target": _format_ms_to_hhmmss(position_ms)},
        )
        return {"ok": ok, "error": "" if ok else err}

    async def set_volume(self, target_id: str, level: float) -> dict[str, Any]:
        dev = self.get_device(target_id)
        if dev is None:
            return {"ok": False, "error": "DLNA device not found"}
        desired = max(0, min(100, round(level * 100)))
        ok, err = await self._soap_call(
            dev.rendering_control_url,
            RENDERING_CONTROL_NS,
            "SetVolume",
            {"InstanceID": 0, "Channel": "Master", "DesiredVolume": desired},
        )
        return {"ok": ok, "volume": desired / 100.0, "error": "" if ok else err}

    async def get_position_info(self, target_id: str) -> dict[str, Any]:
        dev = self.get_device(target_id)
        if dev is None:
            return {"ok": False, "error": "DLNA device not found"}
        ok, body = await self._soap_call(
            dev.av_transport_url, AV_TRANSPORT_NS, "GetPositionInfo", {"InstanceID": 0}
        )
        if not ok:
            return {"ok": False, "error": body}
        rel_time = "00:00:00"
        duration = "00:00:00"
        try:
            root = _safe_xml_fromstring(body)
            for el in root.iter():
                tag = _strip_ns(el.tag)
                if tag == "RelTime" and el.text:
                    rel_time = el.text.strip()
                elif tag == "TrackDuration" and el.text:
                    duration = el.text.strip()
        except (ET.ParseError, ValueError) as exc:
            _LOGGER.debug("GetPositionInfo XML parse failed: %s", exc)
        return {
            "ok": True,
            "position_ms": _parse_hhmmss_to_ms(rel_time),
            "duration_ms": _parse_hhmmss_to_ms(duration),
            "rel_time": rel_time,
        }
