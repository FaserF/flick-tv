# SPDX-License-Identifier: GPL-3.0-only
"""FastAPI router mounting Morphe Hub endpoints at ``/api/v1/morphe/*``."""

from __future__ import annotations

import os
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, Request
from fastapi.responses import FileResponse, JSONResponse

from .core_loader import get_morphe_config, load_morphe_core
from .store import MorpheRunStore, resolve_safe_local_file, verify_feed_token

_REQUIRED_RUN_FIELDS = ("app_name", "source", "cli_jar", "patches_file", "input_apk")


def _disabled() -> JSONResponse:
    return JSONResponse(
        status_code=503,
        content={
            "error": "morphe_disabled",
            "message": "Morphe Hub is disabled. Set MORPHE_ENABLED=true to enable.",
        },
    )


def _noop_auth() -> None:
    return None


def build_morphe_router(state: Any = None, get_user: Any | None = None) -> APIRouter:
    """Build the FastAPI APIRouter for ``/api/v1/morphe/*``."""
    router = APIRouter(prefix="/api/v1/morphe", tags=["morphe"])
    auth_deps = [Depends(get_user)] if get_user is not None else [Depends(_noop_auth)]
    run_store: MorpheRunStore = getattr(state, "morphe_run_store", None) or MorpheRunStore()

    @router.get("/status", dependencies=auth_deps)
    async def morphe_status() -> dict[str, Any]:
        return get_morphe_config(state).to_status_dict()

    @router.get("/catalog.json", dependencies=auth_deps)
    async def get_catalog() -> Any:
        cfg = get_morphe_config(state)
        if not cfg.enabled:
            return _disabled()
        if not load_morphe_core():
            return JSONResponse({"error": "morphe_core_unavailable"}, status_code=503)
        from faserf_morphe.publishers.fdroid import generate_automorph_catalog

        entries = run_store.load_manifest_entries(cfg)
        return generate_automorph_catalog(
            entries,
            base_url=cfg.base_url,
            repo_name=cfg.repo_name,
        )

    @router.get("/repo/index-v2.json")
    async def get_fdroid_index_v2(request: Request) -> Any:
        cfg = get_morphe_config(state)
        if not cfg.enabled:
            return _disabled()
        if cfg.feed_token:
            provided = request.headers.get("X-Feed-Token")
            if not verify_feed_token(provided, cfg.feed_token):
                return JSONResponse({"error": "invalid_feed_token"}, status_code=401)
        elif get_user is not None:
            get_user(request)
        if not load_morphe_core():
            return JSONResponse({"error": "morphe_core_unavailable"}, status_code=503)
        from faserf_morphe.publishers.fdroid import FDroidRepoConfig, generate_fdroid_index_v2

        entries = run_store.load_manifest_entries(cfg)
        repo_cfg = FDroidRepoConfig(name=cfg.repo_name, address=cfg.repo_address)
        return generate_fdroid_index_v2(entries, repo_cfg, base_url=cfg.base_url)

    @router.get("/runs", dependencies=auth_deps)
    async def list_runs() -> Any:
        cfg = get_morphe_config(state)
        if not cfg.enabled:
            return _disabled()
        return {"ok": True, "runs": run_store.list_runs(cfg)}

    @router.post("/run", dependencies=auth_deps)
    async def trigger_run(request: Request) -> Any:
        cfg = get_morphe_config(state)
        if not cfg.enabled:
            return _disabled()
        if not load_morphe_core():
            return JSONResponse({"error": "morphe_core_unavailable"}, status_code=503)
        body = await request.json()
        if not isinstance(body, dict):
            return JSONResponse({"error": "invalid_payload"}, status_code=400)
        missing = [k for k in _REQUIRED_RUN_FIELDS if not str(body.get(k) or "").strip()]
        if missing:
            return JSONResponse(
                {"error": "missing_fields", "fields": missing},
                status_code=400,
            )
        if body.get("publish", True) and cfg.storage_mode == "private_github":
            from faserf_morphe.models import PublicRepoRefusedError
            from faserf_morphe.publishers.storage import build_publisher_from_env

            env = dict(os.environ)
            env.setdefault("MORPHE_STORAGE_MODE", cfg.storage_mode)
            if cfg.release_repo:
                env.setdefault("MORPHE_RELEASE_REPO", cfg.release_repo)
            try:
                publisher = build_publisher_from_env(
                    env,
                    http_session=getattr(state, "morphe_http_session", None),
                )
                if hasattr(publisher, "verify_repo_is_private"):
                    publisher.verify_repo_is_private()
            except PublicRepoRefusedError as exc:
                return JSONResponse(
                    {"ok": False, "error": "public_repo_refused", "message": str(exc)},
                    status_code=403,
                )
            except ValueError as exc:
                return JSONResponse({"ok": False, "error": "invalid_storage_config", "message": str(exc)}, status_code=400)

        record = run_store.enqueue_run(state, body, cfg=cfg)
        return JSONResponse(
            {"ok": True, "run_id": record["run_id"], "status": record["status"], "run": record},
            status_code=202,
        )

    @router.get("/download/{filename:path}", dependencies=auth_deps)
    async def download_artifact(filename: str) -> Any:
        cfg = get_morphe_config(state)
        if not cfg.enabled:
            return _disabled()
        if cfg.storage_mode != "local":
            return JSONResponse(
                {"error": "download_unavailable", "message": "Direct downloads require local storage mode."},
                status_code=404,
            )
        if not filename or "/" in filename or "\\" in filename or ".." in filename or "\x00" in filename:
            return JSONResponse({"error": "invalid_filename"}, status_code=400)
        resolved = resolve_safe_local_file(cfg.local_dir, filename)
        if resolved is None:
            return JSONResponse({"error": "not_found"}, status_code=404)
        return FileResponse(
            path=str(resolved),
            filename=Path(resolved).name,
            media_type="application/vnd.android.package-archive",
        )

    @router.post("/deploy", dependencies=auth_deps)
    async def trigger_deploy(request: Request) -> Any:
        cfg = get_morphe_config(state)
        if not cfg.enabled:
            return _disabled()
        if not load_morphe_core():
            return JSONResponse({"error": "morphe_core_unavailable"}, status_code=503)
        from faserf_morphe.deploy.adb_deployer import deploy_to_targets
        from faserf_morphe.models import DeployTarget, ReleaseArtifact

        body = await request.json()
        if not isinstance(body, dict):
            return JSONResponse({"error": "invalid_payload"}, status_code=400)

        raw_targets = body.get("targets")
        if not raw_targets:
            endpoint = str(body.get("endpoint") or os.getenv("MORPHE_DEPLOY_ENDPOINT") or "").strip()
            transport = str(body.get("transport") or os.getenv("MORPHE_DEPLOY_TRANSPORT") or "mcphub_adb").strip()
            if not endpoint:
                return JSONResponse({"error": "missing_deploy_target"}, status_code=400)
            raw_targets = [
                {
                    "name": str(body.get("target_name") or "default"),
                    "transport": transport,
                    "endpoint": endpoint,
                    "token": str(body.get("token") or os.getenv("MORPHE_DEPLOY_TOKEN") or ""),
                    "device_id": str(body.get("device_id") or os.getenv("MORPHE_DEPLOY_DEVICE_ID") or ""),
                    "topic": str(body.get("topic") or os.getenv("MORPHE_DEPLOY_TOPIC") or ""),
                }
            ]

        targets = [
            DeployTarget(
                name=str(t.get("name") or "target"),
                transport=str(t.get("transport") or "mcphub_adb"),
                endpoint=str(t.get("endpoint") or ""),
                token=str(t.get("token") or ""),
                device_id=str(t.get("device_id") or ""),
                topic=str(t.get("topic") or ""),
                timeout_seconds=int(t.get("timeout_seconds") or 120),
                enabled=bool(t.get("enabled", True)),
                headers=dict(t.get("headers") or {}),
            )
            for t in raw_targets
            if isinstance(t, dict)
        ]

        raw_artifacts = body.get("artifacts")
        artifacts: list[ReleaseArtifact] = []
        if isinstance(raw_artifacts, list) and raw_artifacts:
            for item in raw_artifacts:
                if not isinstance(item, dict) or not item.get("name"):
                    continue
                artifacts.append(
                    ReleaseArtifact(
                        path=Path(str(item.get("path") or item["name"])),
                        name=str(item["name"]),
                        sha256=str(item.get("sha256") or ""),
                        url=str(item.get("url") or ""),
                        package_name=str(item.get("package_name") or ""),
                        version=str(item.get("version") or ""),
                    )
                )
        else:
            entries = run_store.load_manifest_entries(cfg)
            for entry in entries.values():
                if entry.apk:
                    artifacts.append(
                        ReleaseArtifact(
                            path=cfg.local_dir / entry.apk,
                            name=entry.apk,
                            sha256=entry.sha256,
                            size=entry.size,
                            url=entry.download_url or f"{cfg.base_url}/{entry.apk}",
                            app_name=entry.app_name,
                            source=entry.source,
                            arch=entry.arch,
                            version=entry.built_version,
                            package_name=entry.package_name,
                            version_code=entry.version_code,
                        )
                    )

        poster = getattr(state, "morphe_http_post", None)
        results = deploy_to_targets(targets, artifacts, http_post=poster)
        return {
            "ok": all(r.success for r in results) if results else False,
            "results": [
                {
                    "target_name": r.target_name,
                    "transport": r.transport,
                    "success": r.success,
                    "skipped": r.skipped,
                    "status_code": r.status_code,
                    "detail": r.detail,
                }
                for r in results
            ],
        }

    return router
