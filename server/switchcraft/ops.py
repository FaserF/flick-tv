# SPDX-License-Identifier: GPL-3.0-only
"""Analyzer, packer, artifact store, and OmniRoute helpers for SwitchCraft routes."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import re
import tempfile
import uuid
from pathlib import Path
from typing import Any

from fastapi import HTTPException, UploadFile

from server.shared_omniroute import normalize_omniroute_base_url, omniroute_chat_text

from .core_loader import (
    get_max_upload_bytes,
    get_switchcraft_data_dir,
    load_packaging_core,
)

_LOGGER = logging.getLogger("hub.switchcraft.ops")
_UPLOAD_CHUNK = 1024 * 1024
_ARTIFACT_ID_RE = re.compile(r"^[a-f0-9-]+$")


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


def _artifacts_dir(state: Any = None) -> Path:
    return get_switchcraft_data_dir(state) / "artifacts"


def save_intunewin_artifact(raw_bytes: bytes, state: Any = None) -> tuple[str, Path]:
    """Persist built ``.intunewin`` bytes under ``DATA_DIR/switchcraft/artifacts/<id>.intunewin``."""
    artifact_id = str(uuid.uuid4())
    folder = _artifacts_dir(state)
    folder.mkdir(parents=True, exist_ok=True)
    target = folder / f"{artifact_id}.intunewin"
    target.write_bytes(raw_bytes)
    return artifact_id, target


def resolve_artifact_path(artifact_id: str, state: Any = None) -> Path | None:
    """Validate ``artifact_id`` strictly and resolve its ``.intunewin`` file path."""
    if not _ARTIFACT_ID_RE.fullmatch(artifact_id):
        return None
    base = _artifacts_dir(state).resolve()
    candidate = (base / f"{artifact_id}.intunewin").resolve()
    if candidate.is_symlink() or not candidate.is_relative_to(base):
        return None
    if not candidate.is_file():
        return None
    return candidate


def _derive_security_statuses(sec_dict: dict[str, Any] | None) -> tuple[str, str]:
    if not sec_dict:
        return "not_checked", "not_checked"
    findings = sec_dict.get("findings") or []
    errors = sec_dict.get("errors") or []
    if sec_dict.get("osv_checked"):
        osv_findings = [f for f in findings if str(f.get("source") or "").lower() == "osv"]
        osv_status = "vulnerable" if osv_findings else "clean"
    elif any("osv" in str(e).lower() for e in errors):
        osv_status = "error"
    else:
        osv_status = "not_checked"

    if sec_dict.get("virustotal_checked"):
        stats = sec_dict.get("virustotal_stats") or {}
        malicious = int(stats.get("malicious") or 0) + int(stats.get("suspicious") or 0)
        vt_status = "flagged" if malicious > 0 else "clean"
    elif sec_dict.get("virustotal_skipped_reason"):
        vt_status = "skipped"
    elif any("virustotal" in str(e).lower() or "vt" in str(e).lower() for e in errors):
        vt_status = "error"
    else:
        vt_status = "not_checked"
    return osv_status, vt_status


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

    safe_name = Path(original_name).name
    suffix = Path(safe_name).suffix.lower()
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
            analysis_dict = (
                mac_meta.to_analysis().to_dict()
                if mac_meta.bundle_id
                else {
                    "file_path": safe_name,
                    "installer_type": f"Archive ({insp.archive_format})",
                    "confidence": 0.4,
                }
            )
    else:
        exe_analysis = ExeAnalyzer().analyze(file_path)
        analysis_dict = exe_analysis.to_dict()

    analysis_dict["file_name"] = safe_name
    hashes = compute_file_hashes(file_path)
    analysis_dict["sha256"] = hashes["sha256"]
    analysis_dict["hashes"] = hashes

    sec_dict: dict[str, Any] | None = None
    if check_vt or osv_packages:
        sec_report = scan_file(
            file_path,
            packages=osv_packages or None,
            virustotal_api_key=vt_api_key if check_vt else None,
        )
        sec_dict = {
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
        analysis_dict["security"] = sec_dict

    osv_status, vt_status = _derive_security_statuses(sec_dict)
    install_switches = analysis_dict.get("install_switches") or []
    uninstall_switches = analysis_dict.get("uninstall_switches") or []
    detection_hints = analysis_dict.get("detection_hints") or []
    installer_type = str(analysis_dict.get("installer_type") or "Unknown")
    product_version = str(analysis_dict.get("product_version") or "")
    silent_install = " ".join(str(s) for s in install_switches) if isinstance(install_switches, list) else str(install_switches)
    silent_uninstall = " ".join(str(s) for s in uninstall_switches) if isinstance(uninstall_switches, list) else str(uninstall_switches)
    detection_hint = str(detection_hints[0]) if isinstance(detection_hints, list) and detection_hints else ""

    result: dict[str, Any] = {
        "ok": True,
        "filename": safe_name,
        "file_name": safe_name,
        "engine": installer_type,
        "installer_type": installer_type,
        "sha256": hashes["sha256"],
        "product_name": str(analysis_dict.get("product_name") or ""),
        "product_version": product_version,
        "version": product_version,
        "silent_install": silent_install,
        "silent_uninstall": silent_uninstall,
        "detection_hint": detection_hint,
        "osv_status": osv_status,
        "vt_status": vt_status,
        "security": sec_dict,
        "analysis": analysis_dict,
    }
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
        raw_bytes = await asyncio.to_thread(Path(pkg.output_path).read_bytes)
        out_name = Path(pkg.output_path).name
        meta = {
            "package_name": pkg.package_name,
            "setup_file": pkg.setup_file,
            "filename": out_name,
            "output_filename": out_name,
            "size_bytes": len(raw_bytes),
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


def _parse_ai_fields(suggestion: str) -> dict[str, str]:
    parsed = {"silent_install": "", "silent_uninstall": "", "detection_key": "", "rationale": suggestion.strip()}
    match = re.search(r"\{[^{}]*\}", suggestion, re.DOTALL)
    if match:
        try:
            raw = json.loads(match.group(0))
            if isinstance(raw, dict):
                for key in ("silent_install", "silent_uninstall", "detection_key", "rationale"):
                    if raw.get(key):
                        parsed[key] = str(raw[key]).strip()
                return parsed
        except ValueError:
            pass
    for line in suggestion.splitlines():
        low = line.strip().lower()
        if low.startswith("install:") or low.startswith("silent install:"):
            parsed["silent_install"] = line.split(":", 1)[1].strip()
        elif low.startswith("uninstall:") or low.startswith("silent uninstall:"):
            parsed["silent_uninstall"] = line.split(":", 1)[1].strip()
        elif low.startswith("detection:") or low.startswith("detection key:"):
            parsed["detection_key"] = line.split(":", 1)[1].strip()
    return parsed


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
                "install/uninstall switches, detection rules, and Intune deployment notes. "
                "Prefer JSON with keys: silent_install, silent_uninstall, detection_key, rationale."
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
        fields = _parse_ai_fields(suggestion)
        return 200, {
            "ok": True,
            "model": model,
            "silent_install": fields["silent_install"],
            "silent_uninstall": fields["silent_uninstall"],
            "detection_key": fields["detection_key"],
            "rationale": fields["rationale"],
            "suggestion": suggestion,
        }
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
