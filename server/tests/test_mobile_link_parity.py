"""Tests for Phone Link paired-owner auth, Telegram gate, media routes, and WebRTC fallback frames."""

from __future__ import annotations

import asyncio
import base64
import importlib
import os
import sys
import types
from pathlib import Path
from unittest.mock import patch

from aiohttp import web
from aiohttp.test_utils import AioHTTPTestCase

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))


def _load_modules():
    hub_ml = importlib.import_module("hermes_hub.mobile_link")
    hub_helpers = importlib.import_module("hermes_hub.mobile_link_helpers")
    hub_media = importlib.import_module("hermes_hub.mobile_link_media_routes")
    hub_rtc = importlib.import_module("hermes_hub.webrtc_remote")
    return hub_ml, hub_helpers, hub_media, hub_rtc


class TestMobileLinkHelpers(AioHTTPTestCase):
    async def get_application(self) -> web.Application:
        _, _, hub_media, hub_rtc = _load_modules()
        app = web.Application()
        app.router.add_routes(hub_media.mobile_media_routes)
        app.router.add_routes(hub_rtc.webrtc_remote_routes)
        return app

    def test_paired_owner_bypass_policy(self) -> None:
        _, helpers, _, _ = _load_modules()
        devices = {
            "phone-1": {"device_id": "phone-1", "platform": "android"},
            "win-pc-1": {"device_id": "win-pc-1", "platform": "windows"},
        }
        assert helpers.is_paired_owner_bypass_allowed("phone-1", {"_owner_authenticated": True}, devices) is True
        assert helpers.is_paired_owner_bypass_allowed("phone-1", {"_owner_authenticated": False}, devices) is False
        assert (
            helpers.is_paired_owner_bypass_allowed("phone-1", {"_owner_authenticated": True, "caller": "mcp"}, devices)
            is False
        )
        assert helpers.is_paired_owner_bypass_allowed("win-pc-1", {"_owner_authenticated": True}, devices) is False
        assert helpers.is_windows_device_target("win-pc-1", devices) is True
        assert helpers.is_windows_device_target("phone-1", devices) is False

    async def test_owner_sms_reply_and_mcp_gate(self) -> None:
        ml, _, _, _ = _load_modules()
        seen_calls: list[tuple[str, dict]] = []

        async def fake_dispatch(action: str, params=None, device_id=None, timeout=15.0):
            seen_calls.append((action, dict(params or {})))
            if params and params.get("caller") == "mcp":
                return {"ok": False, "blocked": True, "status": "TELEGRAM_APPROVAL_REQUIRED"}
            return {"ok": True, "device_id": device_id or "phone-1", "result": {"sent": True}}

        with (
            patch("hermes_hub.mobile_link_media_routes.check_mobile_auth", return_value=True),
            patch("hermes_hub.mobile_link_media_routes.is_verified_owner_request", return_value=True),
            patch("hermes_hub.mobile_link_media_routes.dispatch_mobile_command", side_effect=fake_dispatch),
        ):
            r_ok = await self.client.post(
                "/api/v1/mobile/sms/send",
                json={"device_id": "phone-1", "to": "+15550001", "body": "Hello", "_owner_authenticated": True},
            )
            assert r_ok.status == 200
            assert seen_calls[-1][0] == "sms_send"
            assert seen_calls[-1][1]["_owner_authenticated"] is True

            r_blk = await self.client.post(
                "/api/v1/mobile/sms/send",
                json={"device_id": "phone-1", "to": "+15550001", "body": "Hello", "caller": "mcp"},
            )
            assert r_blk.status == 403
            data = await r_blk.json()
            assert data["blocked"] is True

        # Ensure internal flag is stripped before wire dispatch in mobile_link.dispatch_mobile_command
        sent_frames: list[dict] = []

        class FakeWs:
            closed = False

            async def send_json(self, frame):
                sent_frames.append(frame)
                fut = ml._PENDING_RPCS.get(frame["id"])
                if fut and not fut.done():
                    fut.set_result({"ok": True})

        ml._WS_CONNECTIONS["phone-test"] = FakeWs()  # type: ignore[assignment]
        try:
            res = await ml.dispatch_mobile_command(
                "sms_send",
                {"to": "+15550002", "body": "Ping", "_owner_authenticated": True},
                device_id="phone-test",
            )
            assert res["ok"] is True
            assert "_owner_authenticated" not in sent_frames[-1]["params"]
        finally:
            ml._WS_CONNECTIONS.pop("phone-test", None)

    async def test_photo_raw_proxy_and_files(self) -> None:
        raw_img = b"fake-webp-bytes"
        b64_img = base64.b64encode(raw_img).decode("ascii")

        async def fake_dispatch(action: str, params=None, device_id=None, timeout=15.0):
            if action == "photo_get":
                return {"ok": True, "result": {"data_b64": b64_img, "mime": "image/webp"}}
            if action == "file_write_b64":
                return {"ok": True, "result": {"saved": params["filename"]}}
            if action == "file_read_b64":
                return {"ok": True, "result": {"content_b64": b64_img, "mime": "application/octet-stream"}}
            return {"ok": True, "result": {"items": []}}

        with (
            patch("hermes_hub.mobile_link_media_routes.check_mobile_auth", return_value=True),
            patch("hermes_hub.mobile_link_media_routes.is_verified_owner_request", return_value=True),
            patch("hermes_hub.mobile_link_media_routes.dispatch_mobile_command", side_effect=fake_dispatch),
        ):
            r_photo = await self.client.get("/api/v1/mobile/photos/42?raw=1&device_id=phone-1")
            assert r_photo.status == 200
            assert r_photo.content_type == "image/webp"
            assert await r_photo.read() == raw_img

            r_up = await self.client.post(
                "/api/v1/mobile/files/upload",
                json={"device_id": "phone-1", "folder": "download", "filename": "a.bin", "content_b64": b64_img},
            )
            assert r_up.status == 200
            r_dl = await self.client.get("/api/v1/mobile/files/download?raw=1&folder=download&filename=a.bin")
            assert r_dl.status == 200
            assert await r_dl.read() == raw_img

    async def test_webrtc_windows_always_gated_and_frame_cache(self) -> None:
        _, _, _, rtc = _load_modules()
        rtc._REMOTE_SESSIONS.clear()
        rtc._LATEST_FRAMES.clear()

        async def fake_publish(*_args, **_kwargs):
            return None

        async def fake_dispatch(*_args, **_kwargs):
            return {"ok": True}

        with (
            patch("hermes_hub.webrtc_remote.request_user", return_value="owner-1"),
            patch("hermes_hub.webrtc_remote._assert_device_owner", return_value=True),
            patch("hermes_hub.webrtc_remote.is_verified_owner_request", return_value=True),
            patch("hermes_hub.webrtc_remote.is_session_approved", return_value=False),
            patch("hermes_hub.webrtc_remote._send_telegram", return_value=None),
            patch("hermes_hub.webrtc_remote.publish_sync_event", side_effect=fake_publish),
            patch("hermes_hub.webrtc_remote.dispatch_mobile_command", side_effect=fake_dispatch),
        ):
            r_win = await self.client.post("/api/v1/remote/webrtc/session", json={"target_device_id": "windows-pc"})
            assert r_win.status == 403
            assert (await r_win.json())["status"] == "TELEGRAM_APPROVAL_REQUIRED"

            r_phone = await self.client.post("/api/v1/remote/webrtc/session", json={"target_device_id": "phone-1"})
            assert r_phone.status == 200
            sid = (await r_phone.json())["session"]["session_id"]

            r_sig = await self.client.post(
                "/api/v1/remote/webrtc/signal",
                json={
                    "session_id": sid,
                    "signal_type": "fallback_frame",
                    "payload": {"frame_b64": "AAAA", "mime": "image/webp", "protected": False},
                },
            )
            assert r_sig.status == 200

            r_frame = await self.client.get(f"/api/v1/remote/webrtc/frame/{sid}")
            assert r_frame.status == 200
            fj = await r_frame.json()
            assert fj["has_frame"] is True
            assert fj["frame_b64"] == "AAAA"
            await asyncio.sleep(0)


_ = types.SimpleNamespace
