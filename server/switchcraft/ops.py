# SPDX-License-Identifier: GPL-3.0-only
"""Analyzer, packer, and OmniRoute helper functions for SwitchCraft routes."""

from __future__ import annotations

import logging
import os
import tempfile
from pathlib import Path
from typing import Any

from fastapi import HTTPException, UploadFile

from server.shared_omniroute import normalize_omniroute_base_url, omniroute_chat_text

from .core_loader import get_max_upload_bytes, load_packaging_core

_LOGGER = logging.getLogger("hub.switchcraft.ops")
_UPLOAD_CHUNK = 1024 * 1024


async def save_upload_limited(upload: UploadFile, dest_path: Path, max_bytes: int) -> int:
    """Stream an UploadFile to ``dest_path`` while enforcing ``max_bytes`` limit."""
    total = 0
    with dest_path.open("wb") as handle:
        while chunk := await upload.read(_UPLOAD_CHUNK):
            total += len(chunk)
            if total > max_bytes:
                raise HTTPException(
                    status_code=413,
                    detail={"error": "file_too_large", "max_bytes": max_bytes},
                )
            handle.write(chunk)
    return total


def analyze_installer_file(
    file_path: Path,
    *,
    original_name: str,
    check_vt: bool = False,
    vt_api_key: str | None = None,
    osv_packages: list[dict[str, str]] | None = None,
) -> dict[str, Any]:
    """Run ``faserf_packaging`` analyzers + hashing/security scan on ``file_path``."""
    if not load_packaging_core():
        raise RuntimeError("faserf-packaging-core is not available")

    from faserf_packaging.analyzers import (
        ArchiveInspector,
        ExeAnalyzer,
        MacOsAnalyzer,
        MsiAnalyzer,
        MsixAnalyzer,
    )
    from faserf_packaging.security.scanner import compute_file_hashes, scan_file

    suffix = Path(original_name).suffix.lower()
    analysis_dict: dict[str, Any]
    archive_info: dict[str, Any] | None = None

    if suffix == ".msi":
        meta = MsiAnalyzer().analyze(file_path)
        analysis_dict = meta.to_analysis().to_dict()
        analysis_dict["source"] = meta.source
    elif suffix in {".msix", ".appx", ".msixbundle", ".appxbundle"}:
        meta = MsixAnalyzer().analyze(file_path)
        analysis_dict = meta.to_analysis().to_dict()
        analysis_dict["identity_name"] = meta.identity_name
        analysis_dict["architecture"] = meta.architecture
        analysis_dict["capabilities"] = list(meta.capabilities)
    elif suffix in {".pkg", ".dmg", ".ipa"}:
        meta = MacOsAnalyzer().analyze(file_path)
        analysis_dict = meta.to_analysis().to_dict()
        analysis_dict["package_kind"] = meta.package_kind
    elif suffix in {".zip", ".7z"}:
        insp = ArchiveInspector().inspect(file_path)
        archive_info = {
            "archive_format": insp.archive_format,
            "entries": list(insp.entries),
            "installer_entries": list(insp.installer_entries),
            "wrapper_type": insp.wrapper_type,
            "silent_disabled_reason": insp.silent_disabled_reason,
            "nested_findings": [item.to_dict() for item in insp.nested_findings],
        }
        if insp.nested_findings:
            analysis_dict = insp.nested_findings[0].to_dict()
        else:
            mac_meta = MacOsAnalyzer().analyze(file_path)
            analysis_dict = mac_meta.to_analysis().to_dict() if mac_meta.bundle_id else {
                "file_path": original_name,
                "installer_type": f"Archive ({insp.archive_format})",
                "confidence": 0.4,
            }
    else:
        exe_analysis = ExeAnalyzer().analyze(file_path)
        analysis_dict = exe_analysis.to_dict()

    analysis_dict["file_name"] = Path(original_name).name
    hashes = compute_file_hashes(file_path)
    analysis_dict["sha256"] = hashes["sha256"]
    analysis_dict["hashes"] = hashes

    if check_vt or osv_packages:
        sec_report = scan_file(
            file_path,
            packages=osv_packages or None,
            virustotal_api_key=vt_api_key if check_vt else None,
        )
        analysis_dict["security"] = {
            "osv_checked": sec_report.osv_checked,
            "virustotal_checked": sec_report.virustotal_checked,
            "virustotal_skipped_reason": sec_report.virustotal_skipped_reason,
            "virustotal_stats": dict(sec_report.virustotal_stats),
            "findings": [
                {
                    "source": f.source,
                    "finding_id": f.finding_id,
                    "summary": f.summary,
                    "severity": f.severity,
                    "package": f.package,
                    "version": f.version,
                    "details_url": f.details_url,
                }
                for f in sec_report.findings
            ],
            "errors": list(sec_report.errors),
        }

    result: dict[str, Any] = {"ok": True, "analysis": analysis_dict}
    if archive_info is not None:
        result["archive"] = archive_info
    return result


async def build_intunewin_from_uploads(
    primary: UploadFile,
    extra_files: list[UploadFile],
    *,
    setup_file: str | None,
    package_name: str | None,
    output_filename: str | None,
    state: Any,
) -> tuple[bytes, dict[str, Any]]:
    """Stage uploaded files into a temp dir, build ``.intunewin``, and return bytes + metadata."""
    if not load_packaging_core():
        raise RuntimeError("faserf-packaging-core is not available")
    from faserf_packaging.packers.intunewin_packer import build_intunewin

    max_bytes = get_max_upload_bytes(state)
    with tempfile.TemporaryDirectory(prefix="sc-intunewin-") as tmp:
        src_dir = Path(tmp) / "src"
        out_dir = Path(tmp) / "out"
        src_dir.mkdir(parents=True, exist_ok=True)
        out_dir.mkdir(parents=True, exist_ok=True)

        primary_name = Path(primary.filename or "installer.exe").name or "installer.exe"
        await save_upload_limited(primary, src_dir / primary_name, max_bytes)
        for extra in extra_files:
            if extra.filename:
                safe_name = Path(extra.filename).name
                if safe_name:
                    await save_upload_limited(extra, src_dir / safe_name, max_bytes)

        resolved_setup = Path(setup_file).name if setup_file else primary_name
        resolved_out = Path(output_filename).name if output_filename else None
        pkg = build_intunewin(
            source_dir=src_dir,
            setup_file=resolved_setup,
            output_dir=out_dir,
            package_name=package_name,
            output_filename=resolved_out,
        )
        raw_bytes = Path(pkg.output_path).read_bytes()
        meta = {
            "package_name": pkg.package_name,
            "setup_file": pkg.setup_file,
            "output_filename": Path(pkg.output_path).name,
            "unencrypted_content_size": pkg.unencrypted_content_size,
            "encrypted_size": pkg.encrypted_size,
            "detection_xml": pkg.detection_xml,
            "encryption_info": pkg.to_graph_encryption_info(),
        }
        return raw_bytes, meta


def resolve_omniroute_settings(state: Any) -> tuple[str, str, str]:
    """Return ``(base_url, api_key, model)`` from prefs/options/env."""
    prefs = getattr(state, "ui_prefs", None) or {}
    opts = getattr(state, "options", None) or {}
    raw_url = str(prefs.get("omniroute_url") or opts.get("omniroute_url") or os.getenv("OMNIROUTE_URL", "")).strip()
    api_key = str(
        prefs.get("omniroute_api_key") or opts.get("omniroute_api_key") or os.getenv("OMNIROUTE_API_KEY", "")
    ).strip()
    model = str(
        prefs.get("omniroute_model") or opts.get("omniroute_model") or os.getenv("OMNIROUTE_MODEL", "auto/fast")
    ).strip()
    return normalize_omniroute_base_url(raw_url), api_key, model or "auto/fast"


async def request_ai_suggestion(state: Any, body: dict[str, Any]) -> tuple[int, dict[str, Any]]:
    """Request packaging guidance from OmniRoute with graceful offline handling."""
    base_url, api_key, default_model = resolve_omniroute_settings(state)
    if not base_url:
        return (
            503,
            {
                "ok": False,
                "error": "omniroute_not_configured",
                "message": "OmniRoute URL is not configured on this Hub instance.",
            },
        )
    prompt = str(body.get("prompt") or "").strip()
    context = body.get("context") or {}
    if not prompt and not context:
        return 400, {"ok": False, "error": "empty_prompt", "message": "Provide prompt or context."}

    messages = [
        {
            "role": "system",
            "content": (
                "You are an enterprise software packaging assistant. Provide concise, safe silent "
                "install/uninstall switches, detection rules, and Intune deployment notes."
            ),
        },
        {
            "role": "user",
            "content": f"{prompt}\n\nContext: {context}" if context else prompt,
        },
    ]
    model = str(body.get("model") or default_model).strip() or default_model
    try:
        suggestion = await omniroute_chat_text(
            base_url,
            messages,
            api_key=api_key,
            model=model,
            ensure_v1=True,
            timeout_s=float(body.get("timeout_s") or 20.0),
            max_retries=1,
        )
        return 200, {"ok": True, "model": model, "suggestion": suggestion}
    except Exception as exc:  # noqa: BLE001
        _LOGGER.warning("SwitchCraft AI suggestion failed: %s", exc)
        return (
            502,
            {
                "ok": False,
                "error": "omniroute_unavailable",
                "message": f"OmniRoute request failed: {exc}",
            },
        )
