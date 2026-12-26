# SPDX-License-Identifier: GPL-3.0-only
"""Tests for the integrated SwitchCraft backend router."""

from __future__ import annotations

import asyncio
import base64
import io
import struct
import threading
import time
import zipfile
from pathlib import Path
from types import SimpleNamespace
from typing import Any

import httpx
import pytest
from aiohttp.test_utils import TestClient as AioTestClient
from aiohttp.test_utils import TestServer as AioTestServer
from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.gateway import create_gateway_app
from server.switchcraft import build_switchcraft_router, load_packaging_core
from server.switchcraft.storage import SwitchCraftStore
from server.switchcraft.windows_relay import RELAY_ACTIONS, WindowsAgentRegistry


def _make_synthetic_pe() -> bytes:
    buf = bytearray(512)
    buf[0:2] = b"MZ"
    struct.pack_into("<I", buf, 0x3C, 0x80)
    buf[0x80:0x84] = b"PE\x00\x00"
    struct.pack_into("<HH", buf, 0x84, 0x8664, 0)
    buf[0x120:0x140] = b"Inno Setup Setup Data (6.2.0)\x00\x00\x00"
    return bytes(buf)


def _make_synthetic_msix() -> bytes:
    manifest = (
        '<?xml version="1.0" encoding="utf-8"?>'
        '<Package xmlns="http://schemas.microsoft.com/appx/manifest/foundation/windows10">'
        '<Identity Name="Contoso.SampleApp" Publisher="CN=Contoso" Version="2.3.4.0" '
        'ProcessorArchitecture="x64" />'
        "<Properties><DisplayName>Sample App</DisplayName>"
        "<PublisherDisplayName>Contoso Corp</PublisherDisplayName></Properties>"
        "<Capabilities /><Applications /></Package>"
    )
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("AppxManifest.xml", manifest.encode("utf-8"))
    return buf.getvalue()


def _make_synthetic_msi_header() -> bytes:
    return b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1" + b"\x00" * 504


def _build_app(tmp_path: Path, *, enabled: bool = True, **extra_state: Any) -> tuple[TestClient, SimpleNamespace]:
    state = SimpleNamespace(
        data_dir=tmp_path,
        options={"switchcraft_enabled": enabled},
        ui_prefs={},
        switchcraft_store=SwitchCraftStore(tmp_path / "switchcraft"),
        switchcraft_agents=WindowsAgentRegistry(),
    )
    for k, v in extra_state.items():
        setattr(state, k, v)
    app = FastAPI()
    app.include_router(build_switchcraft_router(state))
    return TestClient(app), state


def test_disabled_gate(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.delenv("SWITCHCRAFT_ENABLED", raising=False)
    client, _ = _build_app(tmp_path, enabled=False)

    status = client.get("/api/v1/switchcraft/status")
    assert status.status_code == 200
    data = status.json()
    assert data["enabled"] is False
    assert data["windows_agent_online"] is False
    assert "winget_list" in data["relay_actions"]
    assert "winget_list" in RELAY_ACTIONS

    assert client.post("/api/v1/switchcraft/generate/ps", json={"app_name": "Demo", "installer_file": "d.exe"}).status_code == 503
    assert client.get("/api/v1/switchcraft/history").status_code == 503
    assert client.post("/api/v1/switchcraft/windows-relay/detect", json={}).status_code == 503


def test_analyze_pe_msi_and_msix_flat_and_nested(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")
    client, _ = _build_app(tmp_path)

    pe_data = client.post(
        "/api/v1/switchcraft/analyze",
        files={"file": ("setup.exe", _make_synthetic_pe(), "application/octet-stream")},
    ).json()
    assert pe_data["ok"] is True
    for key in (
        "filename", "file_name", "engine", "installer_type", "sha256",
        "product_name", "product_version", "version", "silent_install",
        "silent_uninstall", "detection_hint", "osv_status", "vt_status", "security", "analysis",
    ):
        assert key in pe_data
    assert pe_data["filename"] == pe_data["file_name"] == "setup.exe"
    assert len(pe_data["sha256"]) == 64

    msix_data = client.post(
        "/api/v1/switchcraft/analyze",
        files={"file": ("sample.msix", _make_synthetic_msix(), "application/octet-stream")},
    ).json()
    assert msix_data["installer_type"] == "MSIX Package"
    assert msix_data["version"] == msix_data["product_version"] == "2.3.4.0"
    assert msix_data["analysis"]["identity_name"] == "Contoso.SampleApp"

    msi_data = client.post(
        "/api/v1/switchcraft/analyze",
        files={"file": ("sample.msi", _make_synthetic_msi_header(), "application/octet-stream")},
    ).json()
    assert msi_data["installer_type"] == "MSI Database"
    assert len(client.get("/api/v1/switchcraft/history").json()["items"]) == 3


def test_intunewin_round_trip_and_artifact_download(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")
    assert load_packaging_core() is True
    from faserf_packaging.packers.intunewin_packer import verify_and_decrypt_intunewin

    client, _ = _build_app(tmp_path)
    payload_bytes = b"synthetic-installer-payload-12345"

    resp = client.post(
        "/api/v1/switchcraft/intunewin",
        files={"file": ("installer.exe", payload_bytes, "application/octet-stream")},
        data={"package_name": "SamplePkg", "output_name": "sample.intunewin", "return_base64": "true"},
    )
    assert resp.status_code == 200
    data = resp.json()
    assert data["ok"] is True
    assert data["artifact_id"]
    assert data["download_url"] == f"/api/v1/switchcraft/artifacts/{data['artifact_id']}"
    assert data["size_bytes"] > 0
    assert "<ApplicationInfo" in data["detection_xml"]

    art_resp = client.get(data["download_url"])
    assert art_resp.status_code == 200
    assert art_resp.content == base64.b64decode(data["intunewin_b64"])

    assert client.get("/api/v1/switchcraft/artifacts/INVALID_ID!").status_code == 404
    assert client.get("/api/v1/switchcraft/artifacts/00000000-0000-0000-0000-000000000000").status_code == 404

    out_file = tmp_path / "out.intunewin"
    out_file.write_bytes(art_resp.content)
    extract_dir = tmp_path / "extracted"
    assert verify_and_decrypt_intunewin(out_file, extract_dir=extract_dir)["valid"] is True
    assert (extract_dir / "installer.exe").read_bytes() == payload_bytes


def test_generators_winget_community_and_ai(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")
    monkeypatch.delenv("OMNIROUTE_URL", raising=False)

    class _FakeWinget:
        def search_packages(self, query: str, *, take: int = 10) -> list[Any]:
            return [
                SimpleNamespace(
                    package_identifier="7zip.7zip", name="7-Zip", publisher="Igor Pavlov",
                    latest_version="24.09", description="Archiver", homepage="https://example.com",
                    license="LGPL", tags=["archive"], source="winget.run",
                )
            ]

        def get_package(self, package_identifier: str) -> Any | None:
            if package_identifier == "7zip.7zip":
                return self.search_packages(package_identifier)[0]
            return None

    client, state = _build_app(tmp_path, switchcraft_winget_client=_FakeWinget())

    ps = client.post("/api/v1/switchcraft/generate/ps", json={"app_name": "DemoApp", "installer_file": "demo.msi"}).json()
    assert ps["ok"] and ps["content"] and ps["filename"] == "install.ps1" and "install.ps1" in ps["files"]

    psadt = client.post("/api/v1/switchcraft/generate/psadt", json={"app_name": "DemoApp", "installer_file": "demo.exe"}).json()
    assert psadt["ok"] and "Open-ADTSession" in psadt["content"] and psadt["files"]

    mac = client.post("/api/v1/switchcraft/generate/macos", json={"file_path": "Demo.pkg", "include_mobileconfig": True}).json()
    assert mac["ok"] and "#!/bin/bash" in mac["content"] and "profile.mobileconfig" in mac["files"]

    wg = client.post(
        "/api/v1/switchcraft/generate/winget-manifest",
        json={
            "package_identifier": "Contoso.DemoApp", "package_version": "1.0.0", "publisher": "Contoso",
            "package_name": "DemoApp", "short_description": "Demo", "license_name": "MIT",
            "installers": [{"architecture": "x64", "installer_url": "https://example.com/demo.exe", "installer_sha256": "a" * 64, "installer_type": "inno"}],
        },
    ).json()
    assert wg["ok"] and len(wg["files"]) == 3 and wg["content"] and wg["filename"]

    wsb = client.post("/api/v1/switchcraft/generate/wsb", json={"mapped_folders": [{"host_folder": "C:\\Temp"}]}).json()
    assert wsb["ok"] and "<Configuration>" in wsb["content"] and "sandbox.wsb" in wsb["files"]

    sr = client.get("/api/v1/switchcraft/winget/search?q=7zip").json()
    pkg = sr["packages"][0]
    assert pkg["id"] == pkg["package_identifier"] == "7zip.7zip"
    assert pkg["version"] == pkg["latest_version"] == "24.09"

    detail = client.get("/api/v1/switchcraft/winget/package/7zip.7zip")
    assert detail.status_code == 200 and detail.json()["package"]["id"] == "7zip.7zip"
    assert client.get("/api/v1/switchcraft/winget/package/nonexistent.pkg").status_code == 404

    all_sw = client.get("/api/v1/switchcraft/community-switches").json()
    assert all_sw["ok"] and len(all_sw["items"]) >= 30
    filtered = client.get("/api/v1/switchcraft/community-switches?q=tailscale").json()
    assert any("Tailscale" in item["name"] for item in filtered["items"])

    assert client.post("/api/v1/switchcraft/ai/suggest", json={"prompt": "flags?"}).status_code == 503

    async def _fake_chat(base_url: str, messages: Any, **kwargs: Any) -> str:
        return '{"silent_install": "/S", "silent_uninstall": "uninstall.exe /S", "detection_key": "HKLM\\\\SOFTWARE\\\\7-Zip", "rationale": "Standard NSIS flags"}'

    monkeypatch.setattr("server.switchcraft.ops.omniroute_chat_text", _fake_chat)
    state.options["omniroute_url"] = "https://omni.example.test/v1"
    ai_on = client.post("/api/v1/switchcraft/ai/suggest", json={"prompt": "flags?"}).json()
    assert ai_on["ok"] and ai_on["silent_install"] == "/S" and ai_on["detection_key"] and ai_on["rationale"] and ai_on["suggestion"]


def test_graph_full_routes_mocked(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")

    class _FakeIntune:
        def list_apps(self, token: str, filter_query: str | None = None) -> list[dict[str, Any]]:
            return [{"id": "app-1", "displayName": "Demo"}]

        def upload_lob_msi(self, token: str, path: Path, info: dict[str, Any]) -> str:
            return "msi-app-1"

        def create_and_upload_win32_app(self, token: str, pkg: Any, info: dict[str, Any]) -> str:
            return "win32-app-1"

        def list_scripts(self, token: str, kind: str = "powershell") -> list[dict[str, Any]]:
            return [{"id": "scr-1", "kind": kind}]

        def list_groups(self, token: str, filter_query: str | None = None) -> list[dict[str, Any]]:
            return [{"id": "grp-1", "displayName": "Pkg-Users"}]

        def create_group(self, token: str, name: str, desc: str, group_types: Any = None) -> dict[str, Any]:
            return {"id": "grp-2", "displayName": name}

        def list_group_members(self, token: str, group_id: str) -> list[dict[str, Any]]:
            return [{"id": "usr-1", "displayName": "Alice"}]

        def add_group_member(self, token: str, group_id: str, user_id: str) -> bool:
            return True

        def remove_group_member(self, token: str, group_id: str, user_id: str) -> bool:
            return True

        def search_users(self, token: str, query: str) -> list[dict[str, Any]]:
            return [{"id": "usr-1", "displayName": f"Match {query}"}]

    class _FakeExchange:
        def send_test_email(self, token: str, sender: str, recipient: str, **kwargs: Any) -> bool:
            return True

        def search_messages(self, token: str, mailbox: str, query: str | None = None, top: int = 20) -> list[dict[str, Any]]:
            return [{"id": "msg-1"}]

        def get_oof_settings(self, token: str, mailbox: str) -> dict[str, Any]:
            return {"status": "disabled"}

        def set_oof_settings(self, token: str, mailbox: str, oof_data: dict[str, Any]) -> bool:
            return True

        def get_delegates(self, token: str, mailbox: str) -> list[dict[str, Any]]:
            return [{"user": "bob@example.com"}]

        def get_mail_traffic_stats(self, token: str, period: str = "D7") -> list[dict[str, Any]]:
            return [{"period": period, "sent": 42}]

    client, _ = _build_app(tmp_path, switchcraft_intune_client=_FakeIntune(), switchcraft_exchange_client=_FakeExchange())
    hdr = {"X-Graph-Token": "tok"}

    up = client.post(
        "/api/v1/switchcraft/intune/apps/upload",
        headers=hdr,
        files={"file": ("demo.msi", b"msi-bytes", "application/octet-stream")},
        data={"app_info": '{"displayName": "Demo"}'},
    )
    assert up.status_code == 200 and up.json()["app_id"] == "msi-app-1"

    assert client.get("/api/v1/switchcraft/entra/groups/grp-1/members", headers=hdr).json()["members"][0]["id"] == "usr-1"
    assert client.post("/api/v1/switchcraft/entra/groups/grp-1/members", json={"token": "tok", "user_id": "usr-2"}).json()["ok"] is True
    assert client.delete("/api/v1/switchcraft/entra/groups/grp-1/members?user_id=usr-2", headers=hdr).json()["ok"] is True
    assert client.get("/api/v1/switchcraft/entra/users?q=alice", headers=hdr).json()["users"][0]["id"] == "usr-1"

    for payload in (
        {"token": "tok", "action": "test_mail", "sender": "a@e.com", "recipient": "b@e.com"},
        {"token": "tok", "action": "search_messages", "mailbox": "a@e.com"},
        {"token": "tok", "action": "get_oof", "mailbox": "a@e.com"},
        {"token": "tok", "action": "set_oof", "mailbox": "a@e.com", "oof_data": {"status": "disabled"}},
        {"token": "tok", "action": "get_delegates", "mailbox": "a@e.com"},
        {"token": "tok", "action": "traffic_stats", "period": "D7"},
    ):
        resp = client.post("/api/v1/switchcraft/exchange/mailflow", json=payload)
        assert resp.status_code == 200 and resp.json()["ok"] is True


def test_long_poll_relay_round_trip_and_timeout(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")
    client, state = _build_app(tmp_path)

    # Offline -> 503
    off = client.post("/api/v1/switchcraft/windows-relay/winget_list", json={})
    assert off.status_code == 503 and off.json()["error"] == "paired_windows_required"

    # Register Windows companion
    reg = client.post("/api/v1/switchcraft/windows-agent/register", json={"agent_id": "win-lp-1", "hostname": "box"})
    assert reg.status_code == 200

    # Real HTTP long-poll round-trip via httpx AsyncClient + ASGITransport
    async def _run_round_trip() -> None:
        app = FastAPI()
        app.include_router(build_switchcraft_router(state))
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as ac:
            relay_task = asyncio.create_task(
                ac.post("/api/v1/switchcraft/windows-relay/winget_list", json={"agent_id": "win-lp-1", "timeout_s": 5.0})
            )
            await asyncio.sleep(0.05)
            polled = await ac.get("/api/v1/switchcraft/windows-agent/tasks/win-lp-1")
            assert polled.status_code == 200
            tasks = polled.json()["tasks"]
            assert len(tasks) == 1 and tasks[0]["action"] == "winget_list"
            task_id = tasks[0]["task_id"]

            submitted = await ac.post(
                f"/api/v1/switchcraft/windows-agent/results/{task_id}",
                json={"result": {"packages": [{"id": "7zip.7zip"}]}},
            )
            assert submitted.status_code == 200 and submitted.json()["matched"] is True

            relay_resp = await relay_task
            assert relay_resp.status_code == 200
            assert relay_resp.json()["result"]["packages"][0]["id"] == "7zip.7zip"

    asyncio.run(_run_round_trip())

    # Timeout -> 504 when agent never replies
    to = client.post("/api/v1/switchcraft/windows-relay/winget_list", json={"agent_id": "win-lp-1", "timeout_s": 0.1})
    assert to.status_code == 504 and to.json()["error"] == "relay_timeout"


def test_crud_and_health_feature_flags(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")
    monkeypatch.setenv("MORPHE_ENABLED", "true")
    monkeypatch.setenv("NEXSCORE_ENABLED", "false")
    client, _ = _build_app(tmp_path)

    for col in ("library", "stacks"):
        created = client.post(f"/api/v1/switchcraft/{col}", json={"name": f"{col}-ü-item"})
        assert created.status_code == 201 and created.json()["item"]["name"] == f"{col}-ü-item"
        item_id = created.json()["item"]["id"]
        assert client.get(f"/api/v1/switchcraft/{col}").json()["items"][0]["id"] == item_id
        assert client.put(f"/api/v1/switchcraft/{col}/{item_id}", json={"name": "updated"}).json()["item"]["name"] == "updated"
        assert client.delete(f"/api/v1/switchcraft/{col}/{item_id}").status_code == 200

    async def _check_health() -> None:
        gw = create_gateway_app(media_url="http://127.0.0.1:1", hermes_url="http://127.0.0.1:1")
        async with AioTestClient(AioTestServer(gw)) as ac:
            health = await (await ac.get("/api/health")).json()
            assert health["features"]["switchcraft"] is True
            assert health["features"]["morphe"] is True
            assert health["features"]["nexscore"] is False

    asyncio.run(_check_health())


def test_mounted_in_media_hub_routes() -> None:
    routes_src = Path("server/media_hub/routes.py").read_text(encoding="utf-8")
    assert "build_switchcraft_router" in routes_src
    assert "build_morphe_router" in routes_src
