# SPDX-License-Identifier: GPL-3.0-only
"""Run persistence, safe download resolution, signing, and build queue for Morphe Hub."""

from __future__ import annotations

import hmac
import logging
import os
import re
import threading
import uuid
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from .core_loader import (
    MorpheConfig,
    get_morphe_config,
    load_morphe_core,
    read_json_list,
    write_json_atomic,
)

_LOGGER = logging.getLogger("hub.morphe.store")
_SAFE_SEGMENT_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")


def _now_iso() -> str:
    return datetime.now(UTC).isoformat()


def verify_feed_token(provided: str | None, expected: str) -> bool:
    """Constant-time validation for ``X-Feed-Token`` when configured."""
    if not expected:
        return True
    if not provided:
        return False
    return hmac.compare_digest(provided.strip(), expected.strip())


def is_safe_segment(segment: str) -> bool:
    """Return True iff a URL path segment matches the strict filename/tag allowlist."""
    if not segment or "\x00" in segment or ".." in segment:
        return False
    if "/" in segment or "\\" in segment:
        return False
    return bool(_SAFE_SEGMENT_RE.fullmatch(segment))


def resolve_safe_local_file(local_dir: Path, filename: str) -> Path | None:
    """Resolve ``filename`` inside ``local_dir`` blocking traversal and symlink escapes."""
    if not is_safe_segment(filename):
        return None
    base = local_dir.resolve()
    raw_candidate = base / filename
    if raw_candidate.is_symlink():
        return None
    candidate = raw_candidate.resolve()
    if not candidate.is_relative_to(base):
        return None
    if candidate.is_file():
        return candidate
    if base.is_dir():
        for sub in sorted(base.iterdir()):
            if not sub.is_dir() or sub.is_symlink():
                continue
            raw_nested = sub / filename
            if raw_nested.is_symlink():
                continue
            nested = raw_nested.resolve()
            if nested.is_relative_to(base) and nested.is_file():
                return nested
    return None


def resolve_safe_tagged_file(local_dir: Path, tag: str, filename: str) -> Path | None:
    """Resolve ``local_dir/<tag>/<filename>`` blocking traversal, null bytes, and symlinks."""
    if not is_safe_segment(tag) or not is_safe_segment(filename):
        return None
    base = local_dir.resolve()
    tag_dir = base / tag
    if tag_dir.is_symlink():
        return None
    raw_candidate = tag_dir / filename
    if raw_candidate.is_symlink():
        return None
    candidate = raw_candidate.resolve()
    if not candidate.is_relative_to(base) or not candidate.is_file():
        return None
    return candidate


def _resolve_registry_inputs(
    state: Any,
    cfg: MorpheConfig,
    spec: dict[str, Any],
) -> tuple[Path, Path, Path, str, str]:
    """Download CLI JAR, patches file, and upstream APK via ``faserf_morphe`` registry."""
    from faserf_morphe.engine.config_registry import load_app_registry
    from faserf_morphe.engine.downloader import (
        download_github_release_asset,
        download_upstream_apk,
    )

    override = os.getenv("MORPHE_REGISTRY_PATH", "").strip() or None
    registry = load_app_registry(override)
    app_id = str(spec.get("app_id") or spec.get("app_name") or "").strip().lower()
    app_spec = registry.apps.get(app_id)
    if app_spec is None:
        raise ValueError(f"Unknown Morphe app_id: {app_id}")
    source_name = str(spec.get("source") or app_spec.source)
    source_spec = registry.sources.get(source_name)
    if source_spec is None:
        raise ValueError(f"Unknown Morphe patch source: {source_name}")

    work_dir = cfg.data_dir / "work" / "downloads" / app_spec.app_name
    work_dir.mkdir(parents=True, exist_ok=True)
    http_session = getattr(state, "morphe_http_session", None)
    gh_token = os.getenv("GITHUB_TOKEN", "").strip()

    cli_asset = download_github_release_asset(
        source_spec.cli_repo,
        source_spec.cli_asset_glob,
        work_dir,
        tag=source_spec.cli_tag,
        token=gh_token,
        http_session=http_session,
    )
    patches_asset = download_github_release_asset(
        source_spec.patches_repo,
        source_spec.patches_asset_glob,
        work_dir,
        tag=source_spec.patches_tag,
        token=gh_token,
        http_session=http_session,
    )
    upstream_url = str(spec.get("upstream_url") or "").strip()
    if not upstream_url:
        raise ValueError(f"No upstream_url provided for app_id '{app_spec.app_name}'")
    apk_asset = download_upstream_apk(
        upstream_url,
        work_dir / f"{app_spec.app_name}-upstream.apk",
        version=str(spec.get("version") or app_spec.version or ""),
        http_session=http_session,
    )
    return cli_asset.path, patches_asset.path, apk_asset.path, app_spec.app_name, source_spec.name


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
        """Persist a queued run and spawn a daemon worker thread executing patch + sign + publish."""
        eff_cfg = cfg or get_morphe_config(state)
        run_id = uuid.uuid4().hex[:16]
        now_iso = _now_iso()
        app_id = str(spec.get("app_id") or spec.get("app_name") or "").strip()
        app_name = str(spec.get("app_name") or app_id).strip()
        record: dict[str, Any] = {
            "id": run_id,
            "run_id": run_id,
            "status": "queued",
            "app_id": app_id,
            "app_name": app_name,
            "source": str(spec.get("source") or "morphe"),
            "arch": str(spec.get("arch") or "universal"),
            "version": str(spec.get("version") or ""),
            "release_tag": str(spec.get("release_tag") or "latest"),
            "publish": bool(spec.get("publish", True)),
            "started_at": now_iso,
            "created_at": now_iso,
            "updated_at": now_iso,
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

    def _fail(self, cfg: MorpheConfig, record: dict[str, Any], error_type: str, message: str) -> None:
        record["status"] = "failed"
        record["error_type"] = error_type
        record["error"] = message
        record["updated_at"] = _now_iso()
        self._upsert_run(cfg, record)

    def _execute_run(
        self,
        state: Any,
        cfg: MorpheConfig,
        record: dict[str, Any],
        spec: dict[str, Any],
    ) -> None:
        record["status"] = "running"
        record["updated_at"] = _now_iso()
        self._upsert_run(cfg, record)

        if not load_morphe_core():
            self._fail(cfg, record, "CoreUnavailable", "faserf-morphe-core is not available")
            return

        from faserf_morphe.engine.patcher import run_patch_job
        from faserf_morphe.engine.signer import sign_apk
        from faserf_morphe.models import (
            PatchJobConfig,
            PublicRepoRefusedError,
            ReleaseArtifact,
        )
        from faserf_morphe.publishers.storage import build_publisher_from_env

        try:
            has_explicit = all(str(spec.get(k) or "").strip() for k in ("cli_jar", "patches_file", "input_apk"))
            if has_explicit:
                cli_jar = Path(str(spec["cli_jar"]))
                patches_file = Path(str(spec["patches_file"]))
                input_apk = Path(str(spec["input_apk"]))
                app_name = str(spec["app_name"])
                source = str(spec["source"])
            else:
                cli_jar, patches_file, input_apk, app_name, source = _resolve_registry_inputs(state, cfg, spec)

            out_apk = Path(
                str(spec.get("output_apk") or (cfg.data_dir / "work" / f"{app_name}-{record['run_id']}.apk"))
            )
            job_cfg = PatchJobConfig(
                app_name=app_name,
                source=source,
                cli_jar=cli_jar,
                patches_file=patches_file,
                input_apk=input_apk,
                output_apk=out_apk,
                arch=str(spec.get("arch") or "universal"),
                version=str(spec.get("version") or ""),
                include_patches=tuple(spec.get("include_patches") or ()),
                exclude_patches=tuple(spec.get("exclude_patches") or ()),
                force_flag=bool(spec.get("force_flag", False)),
            )
            runner = getattr(state, "morphe_command_runner", None)
            result = run_patch_job(job_cfg, runner=runner) if runner is not None else run_patch_job(job_cfg)
            if not result.success or result.output_apk is None:
                self._fail(cfg, record, "PatchFailed", result.failure_reason or result.stderr or f"exit={result.return_code}")
                return

            final_apk = result.output_apk
            ks = cfg.build_keystore_config()
            if ks is not None:
                signed_apk = final_apk.with_name(final_apk.stem + "-signed.apk")
                sign_runner = getattr(state, "morphe_signer_runner", None)
                sign_res = sign_apk(final_apk, signed_apk, ks, runner=sign_runner)
                if not sign_res.success or sign_res.output_apk is None:
                    self._fail(cfg, record, "SigningFailed", sign_res.error or sign_res.stderr or "APK signing failed")
                    return
                final_apk = sign_res.output_apk
                record["signed"] = True
            elif cfg.sign_required:
                self._fail(cfg, record, "SigningKeystoreMissing", "MORPHE_SIGN_REQUIRED is set but no keystore is configured")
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
                    path=final_apk,
                    name=final_apk.name,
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
            record["updated_at"] = _now_iso()
            self._upsert_run(cfg, record)
        except PublicRepoRefusedError as exc:
            _LOGGER.error("Morphe release refused by privacy guard: %s", exc)
            self._fail(cfg, record, "PublicRepoRefusedError", str(exc))
        except Exception as exc:  # noqa: BLE001
            _LOGGER.warning("Morphe run %s failed: %s", record["run_id"], exc)
            self._fail(cfg, record, type(exc).__name__, str(exc))
