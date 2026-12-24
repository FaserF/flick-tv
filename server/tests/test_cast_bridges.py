# SPDX-License-Identifier: GPL-3.0-only
"""Tests for DLNA/UPnP, AirPlay 2, Matter Casting, and Google Cast extended adapters."""

from __future__ import annotations

import asyncio
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

from server.media_hub.cast_airplay import AirPlayCastAdapter, AirPlayDevice
from server.media_hub.cast_dlna import (
    AV_TRANSPORT_NS,
    DlnaCastAdapter,
    build_didl_lite,
    build_soap_envelope,
    parse_device_xml,
    parse_ssdp_response,
)
from server.media_hub.cast_google_extra import (
    CUSTOM_HANDOFF_NAMESPACE,
    HA_CAST_APP_ID,
    YOUTUBE_CAST_APP_ID,
    GoogleCastExtraAdapter,
)
from server.media_hub.cast_matter import (
    CLUSTER_APPLICATION_LAUNCHER,
    CLUSTER_CONTENT_LAUNCHER,
    CLUSTER_MEDIA_PLAYBACK,
    MatterCastAdapter,
    MatterCastingDevice,
)

SAMPLE_UPNP_XML = """<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
  <device>
    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
    <friendlyName>Living Room TV</friendlyName>
    <modelName>SmartTV X</modelName>
    <UDN>uuid:1111-2222-3333</UDN>
    <serviceList>
      <service>
        <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
        <controlURL>/upnp/control/AVTransport1</controlURL>
      </service>
      <service>
        <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
        <controlURL>/upnp/control/RenderingControl1</controlURL>
      </service>
    </serviceList>
  </device>
</root>"""


def test_dlna_ssdp_xml_didl_and_soap_actions() -> None:
    ssdp = b"HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.40:8060/desc.xml\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"
    hdrs = parse_ssdp_response(ssdp, fallback_host="192.168.1.40")
    assert hdrs["location"] == "http://192.168.1.40:8060/desc.xml"

    dev = parse_device_xml(SAMPLE_UPNP_XML, hdrs["location"])
    assert dev is not None
    assert dev.friendly_name == "Living Room TV"
    assert dev.av_transport_url == "http://192.168.1.40:8060/upnp/control/AVTransport1"
    assert dev.rendering_control_url == "http://192.168.1.40:8060/upnp/control/RenderingControl1"

    didl = build_didl_lite("http://192.168.1.5:8198/s.mp4", title="Film <HD>", mime_type="video/mp4", is_video=True)
    assert "object.item.videoItem" in didl
    assert "Film &lt;HD&gt;" in didl
    assert "http-get:*:video/mp4:" in didl

    soap = build_soap_envelope(AV_TRANSPORT_NS, "Play", {"InstanceID": 0, "Speed": "1"}).decode("utf-8")
    assert f'u:Play xmlns:u="{AV_TRANSPORT_NS}"' in soap

    adapter = DlnaCastAdapter()
    adapter.register_device(dev)
    adapter._soap_call = AsyncMock(  # type: ignore[method-assign]
        return_value=(
            True,
            (
                '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">'
                "<s:Body><RelTime>00:01:30</RelTime><TrackDuration>00:05:00</TrackDuration></s:Body></s:Envelope>"
            ),
        )
    )
    play_res = asyncio.run(adapter.play_uri(dev.udn, "http://192.168.1.5:8198/a.mp3", position_ms=5000))
    assert play_res["ok"] is True
    pos = asyncio.run(adapter.get_position_info(dev.udn))
    assert pos["position_ms"] == 90_000
    assert pos["duration_ms"] == 300_000


def test_airplay_degrades_gracefully_and_supports_http_play_fallback() -> None:
    adapter = AirPlayCastAdapter()
    adapter.register_device(AirPlayDevice(identifier="ap-1", name="Bedroom AppleTV", host="192.168.1.77", port=7000))
    with patch("server.media_hub.cast_airplay._load_pyatv", return_value=None):
        diag = adapter.diagnostics()
        assert diag["available"] is False
        assert diag["status"] == "pyatv_not_installed_degraded_http_only"
        pair = asyncio.run(adapter.begin_pairing("ap-1"))
        assert pair["ok"] is False
        assert pair["status"] == "pyatv_not_installed"

        fake_resp = MagicMock(status_code=200)
        fake_http = AsyncMock()
        fake_http.__aenter__.return_value = fake_http
        fake_http.post.return_value = fake_resp
        with patch("httpx.AsyncClient", return_value=fake_http):
            res = asyncio.run(adapter.play_multi_room(["airplay:ap-1"], "http://192.168.1.5:8198/stream.m3u8", is_video=True))
        assert res["ok"] is True
        assert res["ok_count"] == 1
        assert res["results"][0]["backend"] == "http_play"


def test_matter_casting_udc_and_clusters() -> None:
    adapter = MatterCastAdapter(ws_url="")
    dev = MatterCastingDevice(node_id="node-42", name="Office TV", host="192.168.1.88")
    adapter.register_device(dev)
    diag = adapter.diagnostics()
    assert diag["clusters"]["ContentLauncher"] == hex(CLUSTER_CONTENT_LAUNCHER)
    assert diag["clusters"]["MediaPlayback"] == hex(CLUSTER_MEDIA_PLAYBACK)
    assert diag["clusters"]["ApplicationLauncher"] == hex(CLUSTER_APPLICATION_LAUNCHER)

    udc = asyncio.run(adapter.start_udc_commissioning("matter:node-42", setup_code="12345678"))
    assert udc["ok"] is True
    assert udc["udc_state"] == "prompting"
    assert udc["bridge"] == "local_state_only"

    adapter._ws_command = AsyncMock(return_value={"ok": True})  # type: ignore[method-assign]
    assert asyncio.run(adapter.launch_url("matter:node-42", "https://example.org/v.mp4", title="Demo"))["ok"] is True
    assert asyncio.run(adapter.launch_app("matter:node-42", "de.faserf.launcher"))["ok"] is True
    assert asyncio.run(adapter.media_playback_command("matter:node-42", "seek", position_ms=42000))["ok"] is True


def test_google_cast_extra_media_error_custom_receiver_and_youtube_fallback() -> None:
    mc = MagicMock()
    mc.status = SimpleNamespace(player_state="IDLE", media_session_id=None, idle_reason="ERROR", current_time=0.0, duration=0.0)
    cc = MagicMock()
    cc.media_controller = mc
    cc.status = SimpleNamespace(volume_level=0.5)
    audio = SimpleNamespace(_cast_devices={"cc-1": cc}, discover_chromecasts=lambda timeout=2.5: [])
    adapter = GoogleCastExtraAdapter(audio)

    # Error idle_reason must report ok=False
    bad = asyncio.run(adapter.cast_media("cc-1", "http://192.168.1.5:8198/x.mp3"))
    assert bad["ok"] is False

    # Healthy BUFFERING/PLAYING status reports ok=True
    mc.status = SimpleNamespace(player_state="PLAYING", media_session_id=7, idle_reason="", current_time=12.5, duration=120.0)
    good = asyncio.run(adapter.cast_media("cc-1", "http://192.168.1.5:8198/x.mp3", is_live=True))
    assert good["ok"] is True
    assert good["media_session_id"] == 7

    # Custom CAF v3 receiver namespace
    with patch.dict("os.environ", {"CAST_WEB_RECEIVER_APP_ID": "ABCD1234"}):
        caf = asyncio.run(adapter.cast_custom_receiver_payload("cc-1", {"kind": "web_url", "web_url": "https://example.org"}))
    assert caf["ok"] is True
    assert caf["namespace"] == CUSTOM_HANDOFF_NAMESPACE
    assert HA_CAST_APP_ID == "B12CE3CA"
    assert YOUTUBE_CAST_APP_ID == "233637DE"

    # YouTube native failure falls back to proxy stream
    with patch.dict("sys.modules", {"pychromecast.controllers.youtube": None}):
        yt = asyncio.run(
            adapter.cast_youtube("cc-1", "dQw4w9WgXcQ", fallback_stream_url="http://192.168.1.5:8198/yt.mp4")
        )
    assert yt["ok"] is True

    # Status control reports live values
    ctrl = asyncio.run(adapter.control("cc-1", "status"))
    assert ctrl["ok"] is True
    assert ctrl["current_time_ms"] == 12500
    assert ctrl["volume"] == 0.5
