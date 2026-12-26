# SPDX-License-Identifier: GPL-3.0-only
"""FastAPI router mounting SwitchCraft endpoints at ``/api/v1/switchcraft/*``."""

from __future__ import annotations

import base64
import json
import os
import tempfile
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, File, Form, Request, UploadFile
from fastapi.responses import FileResponse, JSONResponse, Response

from .community_switches import search_community_switches
from .core_loader import (
    get_max_upload_bytes,
    get_switchcraft_data_dir,
    is_switchcraft_enabled,
    load_packaging_core,
)
from .ops import (
    analyze_installer_file,
    build_intunewin_from_uploads,
    request_ai_suggestion,
    resolve_artifact_path,
    save_intunewin_artifact,
    save_upload_limited,
)
from .routes_graph import register_graph_crud_and_relay_routes
from .storage import SwitchCraftStore
from .windows_relay import RELAY_ACTIONS, WindowsAgentRegistry

CAPABILITIES: tuple[str, ...] = (
    "analyze",
    "intunewin",
    "artifacts",
    "generate_ps",
    "generate_psadt",
    "generate_macos",
    "generate_winget_manifest",
    "generate_wsb",
    "winget_search",
    "community_switches",
    "ai_suggest",
    "graph_intune",
    "graph_entra",
    "graph_exchange",
    "history_crud",
    "library_crud",
    "stacks_crud",
    "windows_relay",
)


def _disabled() -> JSONResponse:
    return JSONResponse(
        status_code=503,
        content={
            "error": "switchcraft_disabled",
            "message": "SwitchCraft is disabled. Set SWITCHCRAFT_ENABLED=true to enable.",
        },
    )


def _noop_auth() -> None:
    return None


def _serialize_winget_pkg(pkg: Any) -> dict[str, Any]:
    pkg_id = getattr(pkg, "package_identifier", "")
    version = getattr(pkg, "latest_version", "")
    return {
        "id": pkg_id,
        "package_identifier": pkg_id,
        "name": getattr(pkg, "name", ""),
        "publisher": getattr(pkg, "publisher", ""),
        "version": version,
        "latest_version": version,
        "description": getattr(pkg, "description", ""),
        "homepage": getattr(pkg, "homepage", ""),
        "license": getattr(pkg, "license", ""),
        "tags": list(getattr(pkg, "tags", []) or []),
        "source": getattr(pkg, "source", ""),
    }


def build_switchcraft_router(state: Any = None, get_user: Any | None = None) -> APIRouter:
    """Build the FastAPI APIRouter for ``/api/v1/switchcraft/*``."""
    router = APIRouter(prefix="/api/v1/switchcraft", tags=["switchcraft"])
    auth_deps = [Depends(get_user)] if get_user is not None else [Depends(_noop_auth)]
    store: SwitchCraftStore = getattr(state, "switchcraft_store", None) or SwitchCraftStore(
        get_switchcraft_data_dir(state) if getattr(state, "data_dir", None) is not None else None
    )
    agents: WindowsAgentRegistry = getattr(state, "switchcraft_agents", None) or WindowsAgentRegistry()

    def _gate() -> JSONResponse | None:
        return None if is_switchcraft_enabled(state) else _disabled()

    @router.get("/status", dependencies=auth_deps)
    async def switchcraft_status() -> dict[str, Any]:
        online = [rec.to_dict() for rec in agents.list_online()]
        return {
            "enabled": is_switchcraft_enabled(state),
            "windows_agent_online": bool(online),
            "capabilities": list(CAPABILITIES),
            "relay_actions": sorted(RELAY_ACTIONS),
            "core_available": load_packaging_core(),
            "max_upload_bytes": get_max_upload_bytes(state),
            "windows_agents": online,
        }

    @router.post("/analyze", dependencies=auth_deps)
    async def analyze_upload(
        file: UploadFile = File(...),
        check_vt: bool = Form(False),
        osv_packages: str = Form(""),
        record_history: bool = Form(True),
    ) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)

        orig_name = Path(file.filename or "installer.bin").name or "installer.bin"
        parsed_osv: list[dict[str, str]] | None = None
        if osv_packages.strip():
            try:
                raw_osv = json.loads(osv_packages)
                if isinstance(raw_osv, list):
                    parsed_osv = [p for p in raw_osv if isinstance(p, dict) and p.get("name") and p.get("version")]
            except ValueError:
                return JSONResponse({"error": "invalid_osv_packages"}, status_code=400)

        vt_key = os.getenv("VIRUSTOTAL_API_KEY", "").strip() or None
        max_bytes = get_max_upload_bytes(state)
        with tempfile.TemporaryDirectory(prefix="sc-analyze-") as tmp:
            dest = Path(tmp) / orig_name
            await save_upload_limited(file, dest, max_bytes)
            try:
                result = analyze_installer_file(
                    dest,
                    original_name=orig_name,
                    check_vt=check_vt,
                    vt_api_key=vt_key,
                    osv_packages=parsed_osv,
                )
            except Exception as exc:  # noqa: BLE001
                return JSONResponse({"ok": False, "error": "analyze_failed", "message": str(exc)}, status_code=400)

        if record_history:
            store.add_item(
                "history",
                {
                    "kind": "analyze",
                    "file_name": orig_name,
                    "installer_type": result.get("installer_type"),
                    "product_name": result.get("product_name"),
                    "product_version": result.get("product_version"),
                    "sha256": result.get("sha256"),
                },
                state=state,
                max_items=500,
            )
        return result

    @router.post("/intunewin", dependencies=auth_deps)
    async def build_intunewin_endpoint(
        file: UploadFile = File(...),
        extra_files: list[UploadFile] = File(default=[]),
        setup_file: str | None = Form(None),
        package_name: str | None = Form(None),
        output_filename: str | None = Form(None),
        output_name: str | None = Form(None),
        return_base64: bool = Form(True),
    ) -> Any:
        if (resp := _gate()) is not None:
            return resp
        try:
            raw_bytes, meta = await build_intunewin_from_uploads(
                file,
                extra_files,
                setup_file=setup_file,
                package_name=package_name,
                output_filename=output_filename or output_name,
                state=state,
            )
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"ok": False, "error": "intunewin_failed", "message": str(exc)}, status_code=400)

        artifact_id, _ = save_intunewin_artifact(raw_bytes, state=state)
        download_url = f"/api/v1/switchcraft/artifacts/{artifact_id}"

        if not return_base64:
            headers = {
                "Content-Disposition": f'attachment; filename="{meta["output_filename"]}"',
                "X-Setup-File": meta["setup_file"],
                "X-Artifact-Id": artifact_id,
            }
            return Response(content=raw_bytes, media_type="application/octet-stream", headers=headers)

        return {
            "ok": True,
            "artifact_id": artifact_id,
            "download_url": download_url,
            **meta,
            "intunewin_b64": base64.b64encode(raw_bytes).decode("ascii"),
        }

    @router.get("/artifacts/{artifact_id}", dependencies=auth_deps)
    async def get_artifact(artifact_id: str) -> Any:
        if (resp := _gate()) is not None:
            return resp
        path = resolve_artifact_path(artifact_id, state=state)
        if path is None:
            return JSONResponse({"ok": False, "error": "not_found"}, status_code=404)
        return FileResponse(
            path=str(path),
            filename=f"{artifact_id}.intunewin",
            media_type="application/octet-stream",
        )

    @router.post("/generate/ps", dependencies=auth_deps)
    async def generate_ps(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.generators import (
            generate_intune_detection_ps1,
            generate_intune_ps1,
        )

        body = await request.json()
        app_name = str(body.get("app_name") or "").strip()
        installer_file = str(body.get("installer_file") or "").strip()
        if not app_name or not installer_file:
            return JSONResponse({"error": "app_name and installer_file are required"}, status_code=400)
        script = generate_intune_ps1(
            app_name=app_name,
            installer_file=installer_file,
            install_args=str(body.get("install_args") or "/qn /norestart"),
            uninstall_args=str(body.get("uninstall_args") or ""),
            publisher=str(body.get("publisher") or "Unknown Publisher"),
            version=str(body.get("version") or "1.0.0"),
            product_code=body.get("product_code"),
        )
        files: dict[str, str] = {"install.ps1": script}
        result: dict[str, Any] = {
            "ok": True,
            "content": script,
            "script": script,
            "filename": "install.ps1",
            "files": files,
        }
        if body.get("include_detection", True):
            det = generate_intune_detection_ps1(
                app_name=app_name,
                min_version=body.get("min_version") or body.get("version"),
                product_code=body.get("product_code"),
                file_path=body.get("detection_file_path"),
            )
            result["detection_script"] = det
            files["detect.ps1"] = det
        return result

    @router.post("/generate/psadt", dependencies=auth_deps)
    async def generate_psadt(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.generators import generate_psadt_v4_script

        body = await request.json()
        app_name = str(body.get("app_name") or "").strip()
        installer_file = str(body.get("installer_file") or "").strip()
        if not app_name or not installer_file:
            return JSONResponse({"error": "app_name and installer_file are required"}, status_code=400)
        script = generate_psadt_v4_script(
            app_vendor=str(body.get("app_vendor") or body.get("publisher") or "Unknown Vendor"),
            app_name=app_name,
            app_version=str(body.get("app_version") or body.get("version") or "1.0.0"),
            installer_file=installer_file,
            install_args=str(body.get("install_args") or "/qn /norestart"),
            uninstall_args=str(body.get("uninstall_args") or ""),
            app_arch=str(body.get("app_arch") or "x64"),
            app_lang=str(body.get("app_lang") or "EN"),
        )
        fname = "Invoke-AppDeployToolkit.ps1"
        return {"ok": True, "content": script, "script": script, "filename": fname, "files": {fname: script}}

    @router.post("/generate/macos", dependencies=auth_deps)
    async def generate_macos(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.generators import (
            generate_macos_install_sh,
            generate_macos_mobileconfig,
        )
        from faserf_packaging.models import MacOsMetadata

        body = await request.json()
        meta = MacOsMetadata(
            file_path=str(body.get("file_path") or body.get("installer_file") or "app.pkg"),
            package_kind=str(body.get("package_kind") or "pkg"),
            bundle_id=body.get("bundle_id"),
            product_name=str(body.get("product_name") or body.get("app_name") or "App"),
            product_version=str(body.get("product_version") or body.get("version") or "1.0.0"),
            min_os_version=body.get("min_os_version"),
            package_ids=list(body.get("package_ids") or []),
        )
        script = generate_macos_install_sh(
            meta,
            install_cmd=body.get("install_cmd"),
            pre_install=str(body.get("pre_install") or ""),
            post_install=str(body.get("post_install") or ""),
        )
        files: dict[str, str] = {"install.sh": script}
        result: dict[str, Any] = {
            "ok": True,
            "content": script,
            "script": script,
            "filename": "install.sh",
            "files": files,
        }
        if body.get("include_mobileconfig"):
            profile = generate_macos_mobileconfig(
                identifier=str(body.get("profile_identifier") or f"{meta.bundle_id or 'com.example.app'}.profile"),
                display_name=str(meta.product_name or "Managed App"),
                payload_type=str(body.get("payload_type") or "com.apple.security.firewall"),
                payload_content=body.get("payload_content"),
                organization=str(body.get("organization") or "Organization"),
                description=str(body.get("description") or "Managed configuration profile"),
            )
            result["mobileconfig"] = profile
            files["profile.mobileconfig"] = profile
        return result

    @router.post("/generate/winget-manifest", dependencies=auth_deps)
    async def generate_winget_manifest_endpoint(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.generators import generate_winget_manifests
        from faserf_packaging.models import WingetInstallerEntry

        body = await request.json()
        try:
            raw_installers = body.get("installers") or []
            installers = [
                WingetInstallerEntry(
                    architecture=str(item["architecture"]),
                    installer_url=str(item["installer_url"]),
                    installer_sha256=str(item["installer_sha256"]),
                    installer_type=str(item["installer_type"]),
                    scope=item.get("scope"),
                    installer_switches=dict(item.get("installer_switches") or {}),
                    product_code=item.get("product_code"),
                )
                for item in raw_installers
            ]
            bundle = generate_winget_manifests(
                package_identifier=str(body.get("package_identifier") or ""),
                package_version=str(body.get("package_version") or ""),
                publisher=str(body.get("publisher") or ""),
                package_name=str(body.get("package_name") or ""),
                short_description=str(body.get("short_description") or ""),
                license_name=str(body.get("license_name") or body.get("license") or ""),
                installers=installers,
                default_locale=str(body.get("default_locale") or "en-US"),
                manifest_version=str(body.get("manifest_version") or "1.6.0"),
                publisher_url=body.get("publisher_url"),
                package_url=body.get("package_url"),
                license_url=body.get("license_url"),
                description=body.get("description"),
                tags=list(body["tags"]) if body.get("tags") else None,
            )
            first_name, first_content = next(iter(bundle.files.items()), ("", ""))
            return {
                "ok": True,
                "content": first_content,
                "filename": first_name,
                "package_identifier": bundle.package_identifier,
                "package_version": bundle.package_version,
                "default_locale": bundle.default_locale,
                "files": bundle.files,
            }
        except (KeyError, ValueError) as exc:
            return JSONResponse({"ok": False, "error": "invalid_manifest", "message": str(exc)}, status_code=400)

    @router.post("/generate/wsb", dependencies=auth_deps)
    async def generate_wsb(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.generators import generate_windows_sandbox_wsb

        body = await request.json()
        folders = body.get("mapped_folders") or []
        if not isinstance(folders, list) or not all(isinstance(f, dict) and f.get("host_folder") for f in folders):
            return JSONResponse(
                {"error": "mapped_folders must be a list of objects containing host_folder"},
                status_code=400,
            )
        wsb_xml = generate_windows_sandbox_wsb(
            mapped_folders=folders,
            logon_command=body.get("logon_command"),
            networking=bool(body.get("networking", False)),
            vgpu=bool(body.get("vgpu", True)),
            memory_in_mb=int(body["memory_in_mb"]) if body.get("memory_in_mb") is not None else None,
            default_read_only=bool(body.get("default_read_only", True)),
        )
        return {"ok": True, "content": wsb_xml, "wsb": wsb_xml, "filename": "sandbox.wsb", "files": {"sandbox.wsb": wsb_xml}}

    @router.get("/winget/search", dependencies=auth_deps)
    async def winget_search(q: str = "", take: int = 10) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.clients.winget_client import WingetClient

        client = getattr(state, "switchcraft_winget_client", None) or WingetClient()
        try:
            packages = client.search_packages(q, take=max(1, min(take, 50)))
            return {"ok": True, "query": q, "packages": [_serialize_winget_pkg(p) for p in packages]}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"ok": False, "error": "winget_error", "message": str(exc)}, status_code=502)

    @router.get("/winget/package/{pkg_id:path}", dependencies=auth_deps)
    async def winget_package_detail(pkg_id: str) -> Any:
        if (resp := _gate()) is not None:
            return resp
        if not load_packaging_core():
            return JSONResponse({"error": "packaging_core_unavailable"}, status_code=503)
        from faserf_packaging.clients.winget_client import WingetClient

        clean_id = pkg_id.strip()
        if not clean_id or ".." in clean_id or "\x00" in clean_id:
            return JSONResponse({"ok": False, "error": "invalid_package_id"}, status_code=400)
        client = getattr(state, "switchcraft_winget_client", None) or WingetClient()
        try:
            pkg = client.get_package(clean_id)
            if pkg is None:
                return JSONResponse({"ok": False, "error": "not_found"}, status_code=404)
            return {"ok": True, "package": _serialize_winget_pkg(pkg)}
        except Exception as exc:  # noqa: BLE001
            return JSONResponse({"ok": False, "error": "winget_error", "message": str(exc)}, status_code=502)

    @router.get("/community-switches", dependencies=auth_deps)
    async def community_switches(q: str = "") -> Any:
        if (resp := _gate()) is not None:
            return resp
        matches = search_community_switches(q)
        return {"ok": True, "query": q, "items": matches, "switches": matches}

    @router.post("/ai/suggest", dependencies=auth_deps)
    async def ai_suggest(request: Request) -> Any:
        if (resp := _gate()) is not None:
            return resp
        body = await request.json()
        status_code, payload = await request_ai_suggestion(state, body if isinstance(body, dict) else {})
        return JSONResponse(payload, status_code=status_code)

    register_graph_crud_and_relay_routes(router, state, store, agents, auth_deps)
    return router
