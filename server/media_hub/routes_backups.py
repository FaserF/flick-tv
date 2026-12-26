"""Single-latest-per-device automated backup & restore API (JSON + ZIP v2)."""

from __future__ import annotations

import hashlib
import json
import os
import re
import time
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, File, Form, HTTPException, UploadFile
from fastapi.responses import FileResponse

_SAFE_ID_RE = re.compile(r"^[a-zA-Z0-9._-]{1,64}$")
_MAX_BACKUP_BYTES = 128 * 1024 * 1024


def _safe_id(raw: str) -> str:
    clean = raw.strip()
    if not _SAFE_ID_RE.match(clean):
        raise HTTPException(status_code=400, detail="Invalid backup/device identifier.")
    return clean


def _detect_format(raw: bytes, filename: str = "", content_type: str = "") -> str:
    if raw.startswith(b"PK\x03\x04"):
        return "zip"
    if filename.lower().endswith(".zip") or "zip" in content_type.lower():
        return "zip"
    if raw.lstrip().startswith(b"{") or filename.lower().endswith(".json") or "json" in content_type.lower():
        return "json"
    return "zip"


def _atomic_write_bytes(target: Path, data: bytes) -> None:
    tmp = target.with_name(f".{target.name}.{os.getpid()}.tmp")
    tmp.write_bytes(data)
    tmp.replace(target)


def _list_device_backups(base_dir: Path, device_id: str) -> list[dict[str, Any]]:
    dev_dir = base_dir / _safe_id(device_id)
    if not dev_dir.is_dir():
        return []
    items: list[dict[str, Any]] = []
    seen_ids: set[str] = set()
    for meta_path in sorted(dev_dir.glob("*.meta.json"), reverse=True):
        try:
            meta = json.loads(meta_path.read_text(encoding="utf-8"))
            bid = meta["backup_id"]
            fmt = meta.get("format", "zip")
            ext = "json" if fmt == "json" else "zip"
            if (dev_dir / f"{bid}.{ext}").is_file() or (dev_dir / f"{bid}.zip").is_file():
                items.append(meta)
                seen_ids.add(bid)
        except (OSError, ValueError, KeyError):
            continue
    for meta_path in sorted(dev_dir.glob("*.json"), reverse=True):
        if meta_path.name.endswith(".meta.json"):
            continue
        try:
            meta = json.loads(meta_path.read_text(encoding="utf-8"))
            if not isinstance(meta, dict) or "backup_id" not in meta:
                continue
            bid = meta["backup_id"]
            if bid in seen_ids:
                continue
            if (dev_dir / f"{bid}.zip").is_file():
                items.append(meta)
                seen_ids.add(bid)
        except (OSError, ValueError, KeyError):
            continue
    items.sort(key=lambda x: int(x.get("created_at") or 0), reverse=True)
    return items


def _find_archive(base_dir: Path, device_id: str, meta: dict[str, Any]) -> Path | None:
    dev_dir = base_dir / _safe_id(device_id)
    bid = meta["backup_id"]
    ext = "json" if meta.get("format") == "json" else "zip"
    for candidate in (dev_dir / f"{bid}.{ext}", dev_dir / f"{bid}.zip", dev_dir / f"{bid}.json"):
        if candidate.is_file():
            return candidate
    return None


def _prune_device(base_dir: Path, device_id: str, max_count: int) -> None:
    dev_dir = base_dir / _safe_id(device_id)
    all_items = _list_device_backups(base_dir, device_id)
    keep_ids = {item["backup_id"] for item in all_items[:max_count]}
    for path in list(dev_dir.iterdir()):
        if not path.is_file() or path.name.startswith("."):
            continue
        stem = path.name[: -len(".meta.json")] if path.name.endswith(".meta.json") else path.stem
        if stem not in keep_ids:
            path.unlink(missing_ok=True)


def build_backups_router(state: Any, get_user: Any, data_dir: Path) -> APIRouter:
    router = APIRouter(prefix="/api/v1/launcher/backups", tags=["launcher-backups"])
    user_auth = [Depends(get_user)]
    base_dir = data_dir / "launcher_backups"
    base_dir.mkdir(parents=True, exist_ok=True)
    raw_max = state.options.get("launcher_backup_max_count")
    max_count = max(1, int(raw_max) if raw_max is not None else 1)

    @router.get("", dependencies=user_auth)
    async def list_backups(device_id: str = "default") -> dict[str, Any]:
        return {"device_id": _safe_id(device_id), "backups": _list_device_backups(base_dir, device_id)}

    @router.get("/devices", dependencies=user_auth)
    async def list_backup_devices() -> dict[str, Any]:
        devices: list[dict[str, Any]] = []
        if base_dir.is_dir():
            for child in sorted(base_dir.iterdir()):
                if not child.is_dir() or not _SAFE_ID_RE.match(child.name):
                    continue
                items = _list_device_backups(base_dir, child.name)
                if items:
                    devices.append(items[0])
        devices.sort(key=lambda x: int(x.get("last_checked_at") or x.get("created_at") or 0), reverse=True)
        return {"devices": devices}

    @router.post("", dependencies=user_auth)
    async def upload_backup(
        device_id: str = Form("default"),
        platform: str = Form("android_tv"),
        app_version: str = Form(""),
        note: str = Form(""),
        content_sha256: str = Form(""),
        auto: bool = Form(False),
        archive: UploadFile = File(...),
    ) -> dict[str, Any]:
        dev = _safe_id(device_id)
        raw = await archive.read(_MAX_BACKUP_BYTES + 1)
        if not raw or len(raw) > _MAX_BACKUP_BYTES:
            raise HTTPException(status_code=413, detail="Backup archive empty or exceeds size limit.")
        now = int(time.time())
        sha256 = hashlib.sha256(raw).hexdigest()
        effective_content_sha = content_sha256.strip().lower() or sha256
        fmt = _detect_format(raw, archive.filename or "", archive.content_type or "")
        dev_dir = base_dir / dev
        dev_dir.mkdir(parents=True, exist_ok=True)

        existing = _list_device_backups(base_dir, dev)
        if existing and (
            existing[0].get("content_sha256") == effective_content_sha
            or existing[0].get("sha256") == sha256
        ):
            meta = dict(existing[0])
            meta["last_checked_at"] = now
            _atomic_write_bytes(dev_dir / f"{meta['backup_id']}.meta.json", json.dumps(meta).encode("utf-8"))
            _prune_device(base_dir, dev, max_count)
            return {"ok": True, "unchanged": True, "backup": meta}

        backup_id = "latest" if max_count == 1 else f"{int(time.time() * 1000)}_{sha256[:8]}"
        ext = "json" if fmt == "json" else "zip"
        other_ext = "zip" if ext == "json" else "json"
        _atomic_write_bytes(dev_dir / f"{backup_id}.{ext}", raw)
        if max_count == 1:
            (dev_dir / f"{backup_id}.{other_ext}").unlink(missing_ok=True)
        meta = {
            "backup_id": backup_id,
            "device_id": dev,
            "platform": platform.strip() or "android_tv",
            "created_at": now,
            "last_checked_at": now,
            "size_bytes": len(raw),
            "sha256": sha256,
            "content_sha256": effective_content_sha,
            "format": fmt,
            "app_version": app_version.strip(),
            "note": note.strip()[:200],
            "auto": bool(auto),
        }
        _atomic_write_bytes(dev_dir / f"{backup_id}.meta.json", json.dumps(meta).encode("utf-8"))
        _prune_device(base_dir, dev, max_count)
        return {"ok": True, "unchanged": False, "backup": meta}

    @router.get("/latest/meta", dependencies=user_auth)
    async def get_latest_meta(device_id: str = "default") -> dict[str, Any]:
        items = _list_device_backups(base_dir, device_id)
        if not items:
            raise HTTPException(status_code=404, detail="No backups found for device.")
        return {"ok": True, "backup": items[0]}

    @router.get("/latest", dependencies=user_auth)
    async def download_latest(device_id: str = "default") -> FileResponse:
        items = _list_device_backups(base_dir, device_id)
        if not items:
            raise HTTPException(status_code=404, detail="No backups found for device.")
        latest = items[0]
        path = _find_archive(base_dir, device_id, latest)
        if path is None:
            raise HTTPException(status_code=404, detail="No backups found for device.")
        media_type = "application/json" if latest.get("format") == "json" else "application/zip"
        return FileResponse(
            path,
            media_type=media_type,
            filename=path.name,
            headers={
                "X-Backup-Sha256": str(latest.get("content_sha256") or latest.get("sha256") or ""),
                "X-Backup-Platform": str(latest.get("platform") or "android_tv"),
            },
        )

    @router.get("/{backup_id}", dependencies=user_auth)
    async def download_backup(backup_id: str, device_id: str = "default") -> FileResponse:
        bid = _safe_id(backup_id)
        items = _list_device_backups(base_dir, device_id)
        match = next((m for m in items if m.get("backup_id") == bid), None)
        if match is not None:
            path = _find_archive(base_dir, device_id, match)
            if path is not None:
                media_type = "application/json" if match.get("format") == "json" else "application/zip"
                return FileResponse(path, media_type=media_type, filename=path.name)
        zip_path = base_dir / _safe_id(device_id) / f"{bid}.zip"
        if not zip_path.is_file():
            raise HTTPException(status_code=404, detail="Backup not found.")
        return FileResponse(zip_path, media_type="application/zip", filename=zip_path.name)

    @router.delete("/{backup_id}", dependencies=user_auth)
    async def delete_backup(backup_id: str, device_id: str = "default") -> dict[str, Any]:
        bid = _safe_id(backup_id)
        dev_dir = base_dir / _safe_id(device_id)
        targets = [dev_dir / f"{bid}.zip", dev_dir / f"{bid}.json", dev_dir / f"{bid}.meta.json"]
        existed = any(p.is_file() for p in targets)
        for p in targets:
            p.unlink(missing_ok=True)
        if not existed:
            raise HTTPException(status_code=404, detail="Backup not found.")
        return {"ok": True, "deleted": bid}

    return router
