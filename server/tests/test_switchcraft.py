# SPDX-License-Identifier: GPL-3.0-only
"""Tests for the integrated SwitchCraft backend router."""

from __future__ import annotations

import base64
import io
import struct
import zipfile
from pathlib import Path
from types import SimpleNamespace
from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from server.switchcraft import build_switchcraft_router, load_packaging_core
from server.switchcraft.storage import SwitchCraftStore
from server.switchcraft.windows_relay import WindowsAgentRegistry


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
        "<Properties>"
        "<DisplayName>Sample App</DisplayName>"
        "<PublisherDisplayName>Contoso Corp</PublisherDisplayName>"
        "</Properties>"
        "<Capabilities />"
        "<Applications />"
        "</Package>"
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
    assert "analyze" in data["capabilities"]

    resp = client.post(
        "/api/v1/switchcraft/generate/ps",
        json={"app_name": "Demo", "installer_file": "demo.exe"},
    )
    assert resp.status_code == 503
    assert resp.json()["error"] == "switchcraft_disabled"

    hist = client.get("/api/v1/switchcraft/history")
    assert hist.status_code == 503
    assert hist.json()["error"] == "switchcraft_disabled"

    relay = client.post("/api/v1/switchcraft/windows-relay/detect", json={})
    assert relay.status_code == 503
    assert relay.json()["error"] == "switchcraft_disabled"


def test_analyze_pe_msi_and_msix(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")
    client, _ = _build_app(tmp_path)

    pe_resp = client.post(
        "/api/v1/switchcraft/analyze",
        files={"file": ("setup.exe", _make_synthetic_pe(), "application/octet-stream")},
    )
    assert pe_resp.status_code == 200
    pe_data = pe_resp.json()
    assert pe_data["ok"] is True
    assert pe_data["analysis"]["sha256"] and len(pe_data["analysis"]["sha256"]) == 64

    msix_resp = client.post(
        "/api/v1/switchcraft/analyze",
        files={"file": ("sample.msix", _make_synthetic_msix(), "application/octet-stream")},
    )
    assert msix_resp.status_code == 200
    msix_analysis = msix_resp.json()["analysis"]
    assert msix_analysis["installer_type"] == "MSIX Package"
    assert msix_analysis["identity_name"] == "Contoso.SampleApp"
    assert msix_analysis["product_version"] == "2.3.4.0"

    msi_resp = client.post(
        "/api/v1/switchcraft/analyze",
        files={"file": ("sample.msi", _make_synthetic_msi_header(), "application/octet-stream")},
    )
    assert msi_resp.status_code == 200
    assert msi_resp.json()["analysis"]["installer_type"] == "MSI Database"

    hist = client.get("/api/v1/switchcraft/history")
    assert hist.status_code == 200
    assert len(hist.json()["items"]) == 3


def test_intunewin_round_trip(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")
    assert load_packaging_core() is True
    from faserf_packaging.packers.intunewin_packer import verify_and_decrypt_intunewin

    client, _ = _build_app(tmp_path)
    payload_bytes = b"synthetic-installer-payload-12345"

    resp = client.post(
        "/api/v1/switchcraft/intunewin",
        files={"file": ("installer.exe", payload_bytes, "application/octet-stream")},
        data={"package_name": "SamplePkg", "return_base64": "true"},
    )
    assert resp.status_code == 200
    data = resp.json()
    assert data["ok"] is True
    assert data["setup_file"] == "installer.exe"
    assert "<ApplicationInfo" in data["detection_xml"]

    out_file = tmp_path / "out.intunewin"
    out_file.write_bytes(base64.b64decode(data["intunewin_b64"]))
    extract_dir = tmp_path / "extracted"
    assert verify_and_decrypt_intunewin(out_file, extract_dir=extract_dir)["valid"] is True
    assert (extract_dir / "installer.exe").read_bytes() == payload_bytes

    bin_resp = client.post(
        "/api/v1/switchcraft/intunewin",
        files={"file": ("installer.exe", payload_bytes, "application/octet-stream")},
        data={"return_base64": "false"},
    )
    assert bin_resp.status_code == 200
    assert bin_resp.headers["content-type"] == "application/octet-stream"
    assert bin_resp.content[:2] == b"PK"


def test_generators_ps_psadt_macos_winget_wsb(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")
    client, _ = _build_app(tmp_path)

    ps = client.post(
        "/api/v1/switchcraft/generate/ps",
        json={"app_name": "DemoApp", "installer_file": "demo.msi", "install_args": "/qn", "version": "1.2.3"},
    )
    assert ps.status_code == 200
    assert "DemoApp" in ps.json()["script"]
    assert "detection_script" in ps.json()

    psadt = client.post(
        "/api/v1/switchcraft/generate/psadt",
        json={
            "app_vendor": "Contoso",
            "app_name": "DemoApp",
            "app_version": "1.2.3",
            "installer_file": "demo.exe",
            "install_args": "/S",
        },
    )
    assert psadt.status_code == 200
    assert "Open-ADTSession" in psadt.json()["script"]

    mac = client.post(
        "/api/v1/switchcraft/generate/macos",
        json={
            "file_path": "Demo.pkg",
            "package_kind": "pkg",
            "bundle_id": "com.example.demo",
            "product_name": "Demo",
            "product_version": "1.0.0",
            "include_mobileconfig": True,
        },
    )
    assert mac.status_code == 200
    assert "#!/bin/bash" in mac.json()["script"]
    assert "PayloadIdentifier" in mac.json()["mobileconfig"]

    wg = client.post(
        "/api/v1/switchcraft/generate/winget-manifest",
        json={
            "package_identifier": "Contoso.DemoApp",
            "package_version": "1.0.0",
            "publisher": "Contoso",
            "package_name": "DemoApp",
            "short_description": "Demo installer package",
            "license_name": "MIT",
            "installers": [
                {
                    "architecture": "x64",
                    "installer_url": "https://example.com/demo.exe",
                    "installer_sha256": "a" * 64,
                    "installer_type": "inno",
                }
            ],
        },
    )
    assert wg.status_code == 200
    assert len(wg.json()["files"]) == 3

    wg_bad = client.post(
        "/api/v1/switchcraft/generate/winget-manifest",
        json={"package_identifier": "InvalidNoDot"},
    )
    assert wg_bad.status_code == 400

    wsb = client.post(
        "/api/v1/switchcraft/generate/wsb",
        json={"mapped_folders": [{"host_folder": "C:\\Temp", "read_only": True}], "networking": False},
    )
    assert wsb.status_code == 200
    assert "<Configuration>" in wsb.json()["wsb"]


def test_winget_search_and_ai_suggest(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")
    monkeypatch.delenv("OMNIROUTE_URL", raising=False)

    class _FakeWinget:
        def search_packages(self, query: str, *, take: int = 10) -> list[Any]:
            return [
                SimpleNamespace(
                    package_identifier="7zip.7zip",
                    name="7-Zip",
                    publisher="Igor Pavlov",
                    latest_version="24.09",
                    description="Archiver",
                    homepage="https://example.com",
                    license="LGPL",
                    tags=["archive"],
                    source="winget.run",
                )
            ]

    client, state = _build_app(tmp_path, switchcraft_winget_client=_FakeWinget())
    sr = client.get("/api/v1/switchcraft/winget/search?q=7zip")
    assert sr.status_code == 200
    assert sr.json()["packages"][0]["package_identifier"] == "7zip.7zip"

    ai_off = client.post("/api/v1/switchcraft/ai/suggest", json={"prompt": "silent flags?"})
    assert ai_off.status_code == 503
    assert ai_off.json()["error"] == "omniroute_not_configured"

    async def _fake_chat(base_url: str, messages: Any, **kwargs: Any) -> str:
        return "Use /S for silent installation."

    monkeypatch.setattr("server.switchcraft.ops.omniroute_chat_text", _fake_chat)
    state.options["omniroute_url"] = "https://omni.example.test/v1"
    ai_on = client.post("/api/v1/switchcraft/ai/suggest", json={"prompt": "silent flags?"})
    assert ai_on.status_code == 200
    assert "/S" in ai_on.json()["suggestion"]


def test_graph_endpoints_mocked(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")

    class _FakeIntune:
        def list_apps(self, token: str, filter_query: str | None = None) -> list[dict[str, Any]]:
            return [{"id": "app-1", "displayName": "Demo"}]

        def list_scripts(self, token: str, kind: str = "powershell") -> list[dict[str, Any]]:
            return [{"id": "scr-1", "kind": kind}]

        def list_groups(self, token: str, filter_query: str | None = None) -> list[dict[str, Any]]:
            return [{"id": "grp-1", "displayName": "Pkg-Users"}]

        def create_group(self, token: str, name: str, desc: str, group_types: Any = None) -> dict[str, Any]:
            return {"id": "grp-2", "displayName": name}

    class _FakeExchange:
        def send_test_email(self, token: str, sender: str, recipient: str, **kwargs: Any) -> bool:
            return True

    client, _ = _build_app(
        tmp_path,
        switchcraft_intune_client=_FakeIntune(),
        switchcraft_exchange_client=_FakeExchange(),
    )

    apps = client.get("/api/v1/switchcraft/intune/apps", headers={"X-Graph-Token": "tok"})
    assert apps.status_code == 200
    assert apps.json()["apps"][0]["id"] == "app-1"

    scripts = client.get("/api/v1/switchcraft/intune/scripts", headers={"X-Graph-Token": "tok"})
    assert scripts.status_code == 200
    assert scripts.json()["scripts"][0]["id"] == "scr-1"

    grp = client.post("/api/v1/switchcraft/entra/groups", json={"token": "tok", "name": "NewGroup"})
    assert grp.status_code == 200
    assert grp.json()["group"]["displayName"] == "NewGroup"

    exch = client.post(
        "/api/v1/switchcraft/exchange/mailflow",
        json={"token": "tok", "action": "test_email", "sender": "a@example.com", "recipient": "b@example.com"},
    )
    assert exch.status_code == 200
    assert exch.json()["ok"] is True


def test_crud_and_windows_relay(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    monkeypatch.setenv("SWITCHCRAFT_ENABLED", "true")
    client, state = _build_app(tmp_path)

    for col in ("library", "stacks"):
        created = client.post(f"/api/v1/switchcraft/{col}", json={"name": f"{col}-ü-item"})
        assert created.status_code == 201
        item_id = created.json()["item"]["id"]

        listed = client.get(f"/api/v1/switchcraft/{col}")
        assert listed.status_code == 200
        assert listed.json()["items"][0]["name"] == f"{col}-ü-item"

        updated = client.put(f"/api/v1/switchcraft/{col}/{item_id}", json={"name": "updated"})
        assert updated.status_code == 200
        assert updated.json()["item"]["name"] == "updated"

        deleted = client.delete(f"/api/v1/switchcraft/{col}/{item_id}")
        assert deleted.status_code == 200
        assert client.get(f"/api/v1/switchcraft/{col}").json()["items"] == []

    # Offline relay
    offline = client.post("/api/v1/switchcraft/windows-relay/sign", json={"file": "app.exe"})
    assert offline.status_code == 503
    assert offline.json()["error"] == "paired_windows_required"

    bad_action = client.post("/api/v1/switchcraft/windows-relay/unknown_action", json={})
    assert bad_action.status_code == 400

    # Register Windows companion -> online relay
    reg = client.post(
        "/api/v1/switchcraft/windows-agent/register",
        json={"agent_id": "win-node-1", "hostname": "workstation-1", "capabilities": ["sign", "detect"]},
    )
    assert reg.status_code == 200
    assert client.get("/api/v1/switchcraft/status").json()["windows_agent_online"] is True

    state.switchcraft_agents.set_dispatcher(lambda agent, action, payload: {"signed": True, "by": agent.agent_id})
    online = client.post("/api/v1/switchcraft/windows-relay/sign", json={"file": "app.exe"})
    assert online.status_code == 200
    assert online.json()["ok"] is True
    assert online.json()["result"]["signed"] is True


def test_mounted_in_media_hub_routes() -> None:
    routes_src = Path("server/media_hub/routes.py").read_text(encoding="utf-8")
    assert "build_switchcraft_router" in routes_src
    assert "build_morphe_router" in routes_src
