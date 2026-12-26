# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Spotify-Connect-style Media Hub Connect hub & unified multi-protocol aggregation."""

from __future__ import annotations

import asyncio

from server.media_hub.connect_hub import ConnectDevice, MediaHubConnectRegistry


class _FakeSpotify:
    def __init__(self) -> None:
        self.calls: list[tuple[str, str, object]] = []

    async def list_devices(self) -> list[ConnectDevice]:
        return [
            ConnectDevice(
                device_id="spotify:sp-kitchen",
                name="Kitchen Spotify",
                device_type="speaker",
                protocol="spotify_connect",
                volume=0.5,
            )
        ]

    async def transfer(self, raw_device_id: str, *, play: bool = True) -> dict[str, object]:
        self.calls.append(("transfer", raw_device_id, play))
        return {"ok": True, "protocol": "spotify_connect", "target": raw_device_id}

    async def send_command(self, raw_device_id: str, command: str, value: object = None) -> dict[str, object]:
        self.calls.append((command, raw_device_id, value))
        return {"ok": True, "protocol": "spotify_connect", "command": command}


def test_connect_register_transfer_and_audio_only_command() -> None:
    async def _run() -> None:
        reg = MediaHubConnectRegistry(spotify_client=_FakeSpotify())
        pushed: dict[str, list[dict[str, object]]] = {"phone-1": [], "tv-living": []}

        async def _send_phone(payload: dict[str, object]) -> None:
            pushed["phone-1"].append(payload)

        async def _send_tv(payload: dict[str, object]) -> None:
            pushed["tv-living"].append(payload)

        reg.attach_ws("phone-1", _send_phone)
        reg.attach_ws("tv-living", _send_tv)
        reg.register_device("phone-1", "Pixel 10 Pro", device_type="phone", is_playing=True, playback={"position_ms": 12345})
        reg.register_device("tv-living", "Living Room TV", device_type="tv", supports_audio_only=True)

        tr = await reg.transfer_playback(
            "tv-living",
            source_device_id="phone-1",
            position_ms=42000,
            queue=[{"id": "trk-1", "title": "Song A"}],
            play=True,
        )
        assert tr["ok"] is True
        assert tr["active_device_id"] == "tv-living"
        assert tr["position_ms"] == 42000
        assert pushed["phone-1"][0]["type"] == "connect_pause_for_transfer"
        assert pushed["tv-living"][0]["type"] == "connect_transfer_in"

        ao = await reg.send_command("audio_only", value=True)
        assert ao["ok"] is True
        assert ao["device"]["audio_only"] is True
        assert pushed["tv-living"][1]["command"] == "audio_only"

    asyncio.run(_run())


def test_unified_connect_aggregates_all_protocols() -> None:
    async def _run() -> None:
        sp = _FakeSpotify()
        reg = MediaHubConnectRegistry(spotify_client=sp)
        reg.register_device("tv-living", "Living Room TV", device_type="tv", supports_audio_only=True)
        data = await reg.list_unified_devices(
            chromecasts=[{"id": "cc-1", "name": "Living Cast"}],
            airplay_devices=[{"id": "airplay:ap-1", "name": "Bedroom AppleTV", "kind": "airplay"}],
            dlna_devices=[{"id": "dlna:d-1", "name": "Office HiFi", "kind": "dlna"}],
            ha_devices=[{"id": "media_player.kitchen_speaker", "name": "Kitchen", "kind": "home_assistant"}],
        )
        summary = data["protocol_summary"]
        assert summary["media_hub_connect"] == 1
        assert summary["spotify_connect"] == 1
        assert summary["chromecast"] == 1
        assert summary["airplay"] == 1
        assert summary["dlna"] == 1
        assert summary["home_assistant"] == 1

        sp_tr = await reg.transfer_playback("spotify:sp-kitchen", play=True)
        assert sp_tr["ok"] is True
        assert sp.calls[0] == ("transfer", "spotify:sp-kitchen", True)

    asyncio.run(_run())
