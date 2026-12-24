# SPDX-License-Identifier: GPL-3.0-only
"""Extended pychromecast adapter: HA Cast, CAF v3 receiver, YouTube MDX, and verified status."""

from __future__ import annotations

import asyncio
import json
import logging
import os
from typing import Any

_LOGGER = logging.getLogger("media_hub.cast_google_extra")

HA_CAST_APP_ID = "B12CE3CA"
YOUTUBE_CAST_APP_ID = "233637DE"
CUSTOM_HANDOFF_NAMESPACE = "urn:x-cast:de.faserf.launcher.handoff"


def custom_web_receiver_app_id() -> str:
    return os.getenv("CAST_WEB_RECEIVER_APP_ID", "").strip()


class GoogleCastExtraAdapter:
    """Extends AudioPipeline's pychromecast discovery with HA Cast, CAF v3, YouTube, and controls."""

    def __init__(self, audio_pipeline: Any) -> None:
        self.audio = audio_pipeline

    def _get_cc(self, device_id: str) -> Any | None:
        key = device_id.removeprefix("cast:")
        devices = getattr(self.audio, "_cast_devices", {}) or {}
        cc = devices.get(key)
        if cc is None and hasattr(self.audio, "discover_chromecasts"):
            self.audio.discover_chromecasts(timeout=2.5)
            devices = getattr(self.audio, "_cast_devices", {}) or {}
            cc = devices.get(key)
        return cc

    async def cast_media(
        self,
        device_id: str,
        stream_url: str,
        *,
        content_type: str = "audio/mpeg",
        title: str = "Smart Home Launcher",
        artwork_url: str = "",
        is_live: bool = False,
        position_ms: int = 0,
        timeout: float = 6.0,
    ) -> dict[str, Any]:
        """Play media on Chromecast and verify media_status before reporting success."""
        def _run() -> dict[str, Any]:
            cc = self._get_cc(device_id)
            if cc is None:
                return {"ok": False, "error": "Chromecast target not found"}
            cc.wait(timeout=timeout)
            mc = cc.media_controller
            metadata: dict[str, Any] = {"title": title}
            if artwork_url:
                metadata["images"] = [{"url": artwork_url}]
            mc.play_media(
                stream_url,
                content_type,
                title=title,
                current_time=max(0.0, position_ms / 1000.0) if not is_live else None,
                stream_type="LIVE" if is_live else "BUFFERED",
                metadata=metadata,
            )
            mc.block_until_active(timeout=timeout)
            status = getattr(mc, "status", None)
            player_state = str(getattr(status, "player_state", "") or "").upper()
            media_session_id = getattr(status, "media_session_id", None)
            idle_reason = str(getattr(status, "idle_reason", "") or "").upper()
            if player_state == "IDLE" and idle_reason in ("ERROR", "CANCELLED"):
                return {
                    "ok": False,
                    "protocol": "google_cast",
                    "error": f"Cast media load rejected ({idle_reason})",
                    "player_state": player_state,
                }
            return {
                "ok": media_session_id is not None or player_state in ("BUFFERING", "PLAYING", "PAUSED"),
                "protocol": "google_cast",
                "media_session_id": media_session_id,
                "player_state": player_state or "UNKNOWN",
                "idle_reason": idle_reason,
            }

        try:
            return await asyncio.to_thread(_run)
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("Google Cast media failed for %s: %s", device_id, exc)
            return {"ok": False, "protocol": "google_cast", "error": str(exc)}

    async def cast_home_assistant_view(
        self,
        device_id: str,
        *,
        hass_url: str,
        dashboard_path: str = "lovelace",
        view_path: str = "0",
        timeout: float = 6.0,
    ) -> dict[str, Any]:
        """Launch Home Assistant Cast app (B12CE3CA) and show a Lovelace view."""
        def _run() -> dict[str, Any]:
            cc = self._get_cc(device_id)
            if cc is None:
                return {"ok": False, "error": "Chromecast target not found"}
            cc.wait(timeout=timeout)
            from pychromecast.controllers.homeassistant import HomeAssistantController

            ha_ctrl = HomeAssistantController(hass_url=hass_url, client_id="smarthome-launcher")
            cc.register_handler(ha_ctrl)
            ha_ctrl.show_lovelace_view(view_path=view_path, url_path=dashboard_path)
            return {"ok": True, "protocol": "google_cast", "app_id": HA_CAST_APP_ID}

        try:
            return await asyncio.to_thread(_run)
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("HA Cast launch failed for %s: %s", device_id, exc)
            return {"ok": False, "protocol": "google_cast", "app_id": HA_CAST_APP_ID, "error": str(exc)}

    async def cast_custom_receiver_payload(
        self,
        device_id: str,
        payload: dict[str, Any],
        *,
        app_id: str = "",
        timeout: float = 6.0,
    ) -> dict[str, Any]:
        """Launch custom CAF v3 Web Receiver and send a JSON message on the handoff namespace."""
        resolved_app = (app_id or custom_web_receiver_app_id()).strip()
        if not resolved_app:
            return {
                "ok": False,
                "protocol": "google_cast",
                "error": "CAST_WEB_RECEIVER_APP_ID is not configured",
            }

        def _run() -> dict[str, Any]:
            cc = self._get_cc(device_id)
            if cc is None:
                return {"ok": False, "error": "Chromecast target not found"}
            cc.wait(timeout=timeout)
            cc.start_app(resolved_app)
            cc.socket_client.send_app_message(CUSTOM_HANDOFF_NAMESPACE, json.dumps(payload))
            return {
                "ok": True,
                "protocol": "google_cast",
                "app_id": resolved_app,
                "namespace": CUSTOM_HANDOFF_NAMESPACE,
            }

        try:
            return await asyncio.to_thread(_run)
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("CAF v3 receiver dispatch failed for %s: %s", device_id, exc)
            return {"ok": False, "protocol": "google_cast", "app_id": resolved_app, "error": str(exc)}

    async def cast_youtube(
        self,
        device_id: str,
        video_id: str,
        *,
        position_ms: int = 0,
        fallback_stream_url: str = "",
        title: str = "YouTube",
        timeout: float = 6.0,
    ) -> dict[str, Any]:
        """Play a YouTube video via native YouTubeController (233637DE) with proxy stream fallback."""
        def _run_native() -> dict[str, Any]:
            cc = self._get_cc(device_id)
            if cc is None:
                return {"ok": False, "error": "Chromecast target not found"}
            cc.wait(timeout=timeout)
            from pychromecast.controllers.youtube import YouTubeController

            yt = YouTubeController()
            cc.register_handler(yt)
            yt.play_video(video_id)
            if position_ms > 1000:
                cc.media_controller.seek(position_ms / 1000.0)
            return {"ok": True, "protocol": "google_cast", "app_id": YOUTUBE_CAST_APP_ID, "video_id": video_id}

        try:
            res = await asyncio.to_thread(_run_native)
            if res.get("ok"):
                return res
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("Native YouTube Cast failed for %s (%s); checking fallback", device_id, exc)
            res = {"ok": False, "error": str(exc)}

        if fallback_stream_url:
            return await self.cast_media(
                device_id,
                fallback_stream_url,
                content_type="video/mp4",
                title=title,
                position_ms=position_ms,
                timeout=timeout,
            )
        return {**res, "protocol": "google_cast", "app_id": YOUTUBE_CAST_APP_ID}

    async def control(
        self,
        device_id: str,
        action: str,
        *,
        position_ms: int | None = None,
        volume: float | None = None,
    ) -> dict[str, Any]:
        """Execute verified playback control (play/pause/seek/volume/stop/status)."""
        def _run() -> dict[str, Any]:
            cc = self._get_cc(device_id)
            if cc is None:
                return {"ok": False, "error": "Chromecast target not found"}
            cc.wait(timeout=4.0)
            mc = cc.media_controller
            act = action.lower()
            if act == "play":
                mc.play()
            elif act == "pause":
                mc.pause()
            elif act == "stop":
                mc.stop()
            elif act == "seek" and position_ms is not None:
                mc.seek(max(0.0, position_ms / 1000.0))
            elif act == "volume" and volume is not None:
                cc.set_volume(max(0.0, min(1.0, float(volume))))
            elif act != "status":
                return {"ok": False, "error": f"Unsupported Cast action: {action}"}
            mc.update_status()
            st = getattr(mc, "status", None)
            return {
                "ok": True,
                "protocol": "google_cast",
                "player_state": str(getattr(st, "player_state", "") or "UNKNOWN"),
                "current_time_ms": int(float(getattr(st, "current_time", 0.0) or 0.0) * 1000),
                "duration_ms": int(float(getattr(st, "duration", 0.0) or 0.0) * 1000),
                "volume": float(getattr(getattr(cc, "status", None), "volume_level", 1.0) or 0.0),
            }

        try:
            return await asyncio.to_thread(_run)
        except Exception as exc:  # noqa: BLE001
            return {"ok": False, "protocol": "google_cast", "error": str(exc)}
