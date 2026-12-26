# SPDX-License-Identifier: GPL-3.0-only
"""Sanitized live system environment telemetry endpoint (`GET /api/v1/system/info`)."""

from __future__ import annotations

import importlib.metadata
import json
import logging
import os
import platform
import shutil
import subprocess
import time
from collections.abc import Callable
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends

from server.config import get_app_identity, get_feature_flags

_LOGGER = logging.getLogger(__name__)
_START_MONOTONIC = time.monotonic()
_REPO_ROOT = Path(__file__).resolve().parents[2]
_STATS_FILE = _REPO_ROOT / "web" / "src" / "assets" / "project_stats.json"


def _pkg_version(name: str) -> str:
    try:
        return importlib.metadata.version(name)
    except importlib.metadata.PackageNotFoundError:
        return "unknown"


def _resolve_commit_id() -> str:
    env_sha = (os.getenv("GIT_COMMIT") or os.getenv("BUILD_COMMIT") or "").strip()
    if env_sha:
        return env_sha[:7]
    if _STATS_FILE.is_file():
        try:
            data = json.loads(_STATS_FILE.read_text(encoding="utf-8"))
            sha = str(data.get("commit_id") or "").strip()
            if sha and sha != "unknown":
                return sha[:7]
        except (OSError, json.JSONDecodeError) as exc:
            _LOGGER.debug("Ignoring unreadable stats file %s: %s", _STATS_FILE, exc)
    try:
        res = subprocess.run(
            ["git", "rev-parse", "--short", "HEAD"],
            cwd=_REPO_ROOT,
            capture_output=True,
            text=True,
            encoding="utf-8",
            check=False,
            timeout=2,
        )
        if res.returncode == 0 and res.stdout.strip():
            return res.stdout.strip()[:7]
    except (OSError, subprocess.SubprocessError):
        return "unknown"
    return "unknown"


def _storage_summary(state: Any) -> dict[str, Any]:
    data_dir = Path(os.getenv("DATA_DIR", "/data"))
    probe = data_dir if data_dir.exists() else Path.cwd()
    disk_total_mb: int | None = None
    disk_free_mb: int | None = None
    disk_used_pct: float | None = None
    try:
        usage = shutil.disk_usage(probe)
        disk_total_mb = int(usage.total // (1024 * 1024))
        disk_free_mb = int(usage.free // (1024 * 1024))
        if usage.total > 0:
            disk_used_pct = round(((usage.total - usage.free) / usage.total) * 100.0, 1)
    except OSError:
        disk_total_mb = None
        disk_free_mb = None
        disk_used_pct = None

    db_obj = getattr(state, "db", None)
    cache_obj = getattr(state, "cache", None)
    return {
        "db_backend": str(getattr(db_obj, "backend", "sqlite")),
        "cache_max_mb": int(getattr(cache_obj, "max_mb", 0) or 0),
        "data_dir_ready": data_dir.exists(),
        "disk_total_mb": disk_total_mb,
        "disk_free_mb": disk_free_mb,
        "disk_used_pct": disk_used_pct,
    }


def collect_system_info(state: Any) -> dict[str, Any]:
    """Build sanitized runtime telemetry payload with zero private hostnames/IPs/secrets."""
    identity = get_app_identity()
    features = get_feature_flags()
    ext_mgr = getattr(state, "extensions", None)
    exts_map = getattr(ext_mgr, "extensions", None) or {}
    caps_fn = getattr(ext_mgr, "private_capabilities_status", None)
    caps = caps_fn() if callable(caps_fn) else {}
    private_loaded = int(caps.get("private_plugins_loaded", 0) or 0) if isinstance(caps, dict) else 0

    status_fn = getattr(state, "status_payload", None)
    status = status_fn() if callable(status_fn) else {}
    hub_version = str(
        (status.get("version") if isinstance(status, dict) else None) or os.getenv("APP_VERSION", "1.0.0")
    )
    cdp_obj = getattr(state, "cdp", None)
    group_sessions = getattr(getattr(state, "group_sessions", None), "sessions", None) or {}

    return {
        "ok": True,
        "service": identity.service_id,
        "app_name": identity.display_name,
        "repo_slug": identity.repo_slug,
        "hub_version": hub_version,
        "commit_id": _resolve_commit_id(),
        "uptime_seconds": max(0, int(time.monotonic() - _START_MONOTONIC)),
        "runtime": {
            "python": platform.python_version(),
            "fastapi": _pkg_version("fastapi"),
            "pydantic": _pkg_version("pydantic"),
            "uvicorn": _pkg_version("uvicorn"),
            "aiohttp": _pkg_version("aiohttp"),
        },
        "platform": {
            "os": platform.system(),
            "release": platform.release(),
            "arch": platform.machine(),
        },
        "features": features,
        "enabled_subapps": sorted(k for k, enabled in features.items() if enabled),
        "plugins": {
            "installed_count": len(exts_map),
            "private_loaded_count": private_loaded,
        },
        "storage": _storage_summary(state),
        "capabilities": {
            "cdp_connected": bool(getattr(cdp_obj, "connected", False)),
            "novnc_enabled": bool(getattr(state, "novnc_enabled", False)),
            "active_group_sessions": len(group_sessions),
        },
    }


def build_system_info_router(state: Any, get_user: Callable[..., Any]) -> APIRouter:
    """Create authenticated `/api/v1/system/info` router following Hub auth conventions."""
    router = APIRouter()

    @router.get("/api/v1/system/info", dependencies=[Depends(get_user)])
    async def get_system_info() -> dict[str, Any]:
        return collect_system_info(state)

    return router
