# SPDX-License-Identifier: GPL-3.0-only
"""Run persistence, safe download resolution, and background build queue for Morphe Hub."""

from __future__ import annotations

import hmac
import logging
import os
import threading
import time
import uuid
from pathlib import Path
from typing import Any

from .core_loader import MorpheConfig, get_morphe_config, load_morphe_core, read_json_list, write_json_atomic

_LOGGER = logging.getLogger("hub.morphe.store")


def verify_feed_token(provided: str | None, expected: str) -> bool:
    """Constant-time validation for ``X-Feed-Token`` when configured."""
    if not expected:
        return True
    if not provided:
        return False
    return hmac.compare_digest(provided.strip(), expected.strip())


def resolve_safe_local_file(local_dir: Path, filename: str) -> Path | None:
    """Resolve ``filename`` inside ``local_dir`` blocking any path traversal or symlink escape."""
    if not filename or "\x00" in filename:
        return None
    if "/" in filename or "\\" in filename or ".." in filename:
        return None
    if filename in {".", ".."}:
        return None
    base = local_dir.resolve()
    candidate = (base / filename).resolve()
    try:
        if not candidate.is_relative_to(base):
            return None
    except ValueError:
        return None
    if candidate.is_file():
        return candidate
    # Check one-level release tag subdirectories (e.g. local_dir/latest/app.apk)
    if base.is_dir():
        for sub in sorted(base.iterdir()):
            if not sub.is_dir():
                continue
            nested = (sub / filename).resolve()
            if nested.is_relative_to(base) and nested.is_file():
                return nested
    return None


class MorpheRunStore:
    """Persists build run records under ``DATA_DIR/morphe/runs.json`` and dispatches jobs."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._threads: list[threading.Thread] = []

    def _runs_path(self, cfg: MorpheConfig) -> Path:
        return cfg.data_dir / "runs.json"

    def list_runs(self, cfg: MorpheConfig) -> list[dict[str, Any]]:
        with self._lock:
            return read_json_list(self._runs_path(cfg))

    def load_manifest_entries(self, cfg: MorpheConfig) -> dict[str, Any]:
        """Load manifest entries from local dir or data dir via ``faserf_morphe``."""
        if not load_morphe_core():
            return {}
        from faserf_morphe.engine.update_checker import load_manifest

        for candidate in (cfg.local_dir / "manifest.json", cfg.data_dir / "manifest.json"):
            if candidate.is_file():
                return load_manifest(candidate)
        return {}

    def _upsert_run(self, cfg: MorpheConfig, record: dict[str, Any]) -> None:
        with self._lock:
            path = self._runs_path(cfg)
            runs = read_json_list(path)
            rid = record["run_id"]
            for idx, existing in enumerate(runs):
                if existing.get("run_id") == rid:
                    runs[idx] = record
                    write_json_atomic(path, runs[:200])
                    return
            runs.insert(0, record)
            write_json_atomic(path, runs[:200])

    def enqueue_run(
        self,
        state: Any,
        spec: dict[str, Any],
        *,
        cfg: MorpheConfig | None = None,
    ) -> dict[str, Any]:
        """Persist a queued run and spawn a daemon worker thread executing patch + publish."""
        eff_cfg = cfg or get_morphe_config(state)
        run_id = uuid.uuid4().hex[:16]
        now_ms = int(time.time() * 1000)
        record: dict[str, Any] = {
            "run_id": run_id,
            "status": "queued",
            "app_name": str(spec["app_name"]),
            "source": str(spec["source"]),
            "arch": str(spec.get("arch") or "universal"),
            "version": str(spec.get("version") or ""),
            "release_tag": str(spec.get("release_tag") or "latest"),
            "publish": bool(spec.get("publish", True)),
            "created_at": now_ms,
            "updated_at": now_ms,
            "error": None,
            "error_type": None,
            "artifact_url": None,
        }
        self._upsert_run(eff_cfg, record)

        thread = threading.Thread(
            target=self._execute_run,
            args=(state, eff_cfg, dict(record), dict(spec)),
            name=f"morphe-run-{run_id[:8]}",
            daemon=True,
        )
        with self._lock:
            self._threads = [t for t in self._threads if t.is_alive()]
            self._threads.append(thread)
        thread.start()
        return record

    def _execute_run(
        self,
        state: Any,
        cfg: MorpheConfig,
        record: dict[str, Any],
        spec: dict[str, Any],
    ) -> None:
        record["status"] = "running"
        record["updated_at"] = int(time.time() * 1000)
        self._upsert_run(cfg, record)

        if not load_morphe_core():
            record["status"] = "failed"
            record["error_type"] = "CoreUnavailable"
            record["error"] = "faserf-morphe-core is not available"
            record["updated_at"] = int(time.time() * 1000)
            self._upsert_run(cfg, record)
            return

        from faserf_morphe.engine.patcher import run_patch_job
        from faserf_morphe.models import PatchJobConfig, PublicRepoRefusedError, ReleaseArtifact
        from faserf_morphe.publishers.storage import build_publisher_from_env

        try:
            job_cfg = PatchJobConfig(
                app_name=str(spec["app_name"]),
                source=str(spec["source"]),
                cli_jar=Path(str(spec["cli_jar"])),
                patches_file=Path(str(spec["patches_file"])),
                input_apk=Path(str(spec["input_apk"])),
                output_apk=Path(
                    str(spec.get("output_apk") or (cfg.data_dir / "work" / f"{spec['app_name']}-{record['run_id']}.apk"))
                ),
                arch=str(spec.get("arch") or "universal"),
                version=str(spec.get("version") or ""),
                include_patches=tuple(spec.get("include_patches") or ()),
                exclude_patches=tuple(spec.get("exclude_patches") or ()),
                force_flag=bool(spec.get("force_flag", False)),
            )
            runner = getattr(state, "morphe_command_runner", None)
            result = run_patch_job(job_cfg, runner=runner) if runner is not None else run_patch_job(job_cfg)
            if not result.success or result.output_apk is None:
                record["status"] = "failed"
                record["error_type"] = "PatchFailed"
                record["error"] = result.failure_reason or result.stderr or f"exit={result.return_code}"
                record["updated_at"] = int(time.time() * 1000)
                self._upsert_run(cfg, record)
                return

            if record["publish"]:
                env = dict(os.environ)
                env.setdefault("MORPHE_STORAGE_MODE", cfg.storage_mode)
                if cfg.storage_mode == "local":
                    env.setdefault("MORPHE_LOCAL_DIR", str(cfg.local_dir))
                    env.setdefault("MORPHE_BASE_URL", cfg.base_url)
                if cfg.release_repo:
                    env.setdefault("MORPHE_RELEASE_REPO", cfg.release_repo)
                http_session = getattr(state, "morphe_http_session", None)
                publisher = build_publisher_from_env(env, http_session=http_session)
                artifact = ReleaseArtifact(
                    path=result.output_apk,
                    name=result.output_apk.name,
                    app_name=job_cfg.app_name,
                    source=job_cfg.source,
                    arch=job_cfg.arch,
                    version=result.resolved_version or job_cfg.version,
                )
                published = publisher.publish(artifact, release_tag=record["release_tag"])
                record["artifact_url"] = published.url
                record["sha256"] = published.sha256

            record["status"] = "succeeded"
            record["resolved_version"] = result.resolved_version
            record["updated_at"] = int(time.time() * 1000)
            self._upsert_run(cfg, record)
        except PublicRepoRefusedError as exc:
            _LOGGER.error("Morphe release refused by privacy guard: %s", exc)
            record["status"] = "failed"
            record["error_type"] = "PublicRepoRefusedError"
            record["error"] = str(exc)
            record["updated_at"] = int(time.time() * 1000)
            self._upsert_run(cfg, record)
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("Morphe run %s failed: %s", record["run_id"], exc)
            record["status"] = "failed"
            record["error_type"] = type(exc).__name__
            record["error"] = str(exc)
            record["updated_at"] = int(time.time() * 1000)
            self._upsert_run(cfg, record)
