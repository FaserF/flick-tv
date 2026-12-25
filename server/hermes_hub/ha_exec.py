"""Allowlisted Home Assistant script and systemd execution gateway for Jarvis Hub."""

from __future__ import annotations

import asyncio
import hmac
import logging
import os
import time
import uuid
from typing import Any

from aiohttp import web

from .config import HERMES_KEY, HERMES_URL
from .upstream import upstream

log = logging.getLogger("hub.ha_exec")

ha_exec_routes = web.RouteTableDef()

SSH_KEY_PATH = os.getenv("HA_EXEC_SSH_KEY", "/data/.ssh/ha_exec_key")
SSH_TARGET = os.getenv("HA_EXEC_SSH_TARGET", "ubuntu@localhost")

# Static allowlist of Hermes /opt/data/scripts/*.py jobs and their permitted CLI arguments.
ALLOWED_HERMES_SCRIPTS: dict[str, set[str]] = {
    "qc_briefing.py": {""},
    "mail_supervisor.py": {""},
    "cloud_pool_guard.py": {""},
    "media_integrity_guard.py": {""},
    "backup_restic.py": {""},
    "container_watchdog.py": {""},
    "ha_errors.py": {""},
    "autonomous_repo_engine.py": {"", "--status-only"},
    "vertex_credit_watchdog.py": {""},
    "idle_self_optimizer.py": {""},
    "session_hygiene_watchdog.py": {""},
    "sentinel_trader.py": {""},
    "cascade_apply.py": {""},
    "faceless_shorts_daemon.py": {""},
    "jellyfin_newsletter.py": {""},
    "world_state_engine.py": {""},
    "staff_evolution_engine.py": {""},
    "autonomous_coworker_daemon.py": {""},
    "kanban_supervisor.py": {""},
    "autonomous_android_qa.py": {""},
    "langfuse_eval_runner.py": {""},
    "sentinel_daily_report.py": {""},
    "anime_episode_producer.py": {"", "--offload-dell"},
    "anime_daily_shorts_cutter.py": {""},
    "shorts_analytics.py": {""},
    "youtube_upload_drainer.py": {""},
    "studio_i2v_queue.py": {"", "--drain --max-jobs 3"},
}

# Static allowlist of Oracle VM Tier B systemd .service units.
ALLOWED_SYSTEMD_UNITS: set[str] = {
    "komodo-backup-sync.service",
    "ha-ssl-sync.service",
    "jarvis-maintenance.service",
    "oracle-hygiene.service",
    "media-library-normalize.service",
    "jarvis-backup.service",
    "ha-hygiene.service",
    "github-runner-prune.service",
    "paseo-cli-autoupdate.service",
    "sync-certs-ds920.service",
    "trivy-security-scan.service",
    "jellyfin-livetv-cleanup.service",
    "jellyfin-db-healthcheck.service",
    "anime-dual-audio-upgrade.service",
    "dispatcharr-channel-sorter.service",
    "jarvis-synthetic-probes.service",
    "jarvis-budget-guard.service",
    "jarvis-memory-consolidate.service",
    "jarvis-langfuse-eval.service",
    "jarvis-auto-maintenance.service",
}

_EXEC_HISTORY: dict[str, dict[str, Any]] = {}
_MAX_HISTORY = 200


def _is_authorized(request: web.Request) -> bool:
    """Verify Bearer token against HERMES_API_KEY."""
    if request.get("user_id"):
        return True
    auth_hdr = request.headers.get("Authorization", "")
    token = auth_hdr[7:].strip() if auth_hdr.startswith("Bearer ") else ""
    expected = HERMES_KEY or os.getenv("HERMES_API_KEY", "")
    return bool(expected and token and hmac.compare_digest(token, expected))


def _record_status(exec_id: str, entry: dict[str, Any]) -> None:
    if len(_EXEC_HISTORY) >= _MAX_HISTORY:
        oldest = next(iter(_EXEC_HISTORY))
        _EXEC_HISTORY.pop(oldest, None)
    _EXEC_HISTORY[exec_id] = entry


def _is_silent_output(stdout: str) -> bool:
    stripped = stdout.strip()
    if not stripped:
        return True
    return "[SILENT]" in stripped or stripped == "SILENT_OK"


async def _deliver_telegram(title: str, message: str, deliver: str, thread_id: str | None) -> None:
    """Forward non-silent execution output or failures to Hermes /api/ha/notify."""
    if not HERMES_URL:
        return
    chat_id = os.getenv("HA_EXEC_TELEGRAM_CHAT_ID", "").strip()
    if ":" in deliver:
        _, _, custom_chat = deliver.partition(":")
        if custom_chat.strip().isdigit():
            chat_id = custom_chat.strip()
    if not chat_id:
        log.debug("Skipping Telegram notify for %s: HA_EXEC_TELEGRAM_CHAT_ID not configured", title)
        return
    default_thread = os.getenv("HA_EXEC_TELEGRAM_THREAD_ID", "").strip()
    payload: dict[str, Any] = {
        "title": title,
        "message": message[:3800],
        "chat_id": chat_id,
        "thread_id": str(thread_id) if thread_id else default_thread,
        "enrich": False,
        "disable_notification": False,
    }
    headers = {"Authorization": f"Bearer {HERMES_KEY}"} if HERMES_KEY else {}
    try:
        async with upstream.http.post(
            f"{HERMES_URL.rstrip('/')}/api/ha/notify",
            json=payload,
            headers=headers,
            timeout=15,
        ) as resp:
            if resp.status >= 400:
                log.warning("Telegram notify failed with HTTP %s", resp.status)
    except Exception as exc:
        log.warning("Telegram notify error: %s", exc)


async def _run_ssh_command(remote_cmd: str, timeout: int) -> tuple[int, str, str]:
    """Execute an allowlisted command on the Oracle VM host via SSH."""
    known_hosts = os.getenv("HA_SSH_KNOWN_HOSTS", os.getenv("HA_EXEC_SSH_KNOWN_HOSTS", "")).strip()
    host_key_opts = (
        ["-o", "StrictHostKeyChecking=yes", "-o", f"UserKnownHostsFile={known_hosts}"]
        if known_hosts
        else ["-o", "StrictHostKeyChecking=accept-new"]
    )
    proc = await asyncio.create_subprocess_exec(
        "ssh",
        "-i",
        SSH_KEY_PATH,
        *host_key_opts,
        "-o",
        "BatchMode=yes",
        "-o",
        "ConnectTimeout=10",
        SSH_TARGET,
        remote_cmd,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
    )
    try:
        stdout_b, stderr_b = await asyncio.wait_for(proc.communicate(), timeout=timeout)
    except TimeoutError:
        proc.kill()
        await proc.wait()
        return 124, "", f"Execution timed out after {timeout}s"
    return (
        proc.returncode if proc.returncode is not None else 1,
        stdout_b.decode("utf-8", errors="replace"),
        stderr_b.decode("utf-8", errors="replace"),
    )


def _build_remote_cmd(mode: str, target: str, args: list[str], wait: bool) -> str | None:
    """Validate mode/target/args against static allowlists and return remote command."""
    if mode == "hermes_script":
        if target not in ALLOWED_HERMES_SCRIPTS:
            return None
        joined_args = " ".join(str(a).strip() for a in args if str(a).strip())
        if joined_args not in ALLOWED_HERMES_SCRIPTS[target]:
            return None
        suffix = f" {joined_args}" if joined_args else ""
        return f"docker exec hermes python3 /opt/data/scripts/{target}{suffix}"
    if mode == "systemd_unit":
        if target not in ALLOWED_SYSTEMD_UNITS or args:
            return None
        flag = "" if wait else "--no-block "
        return f"sudo systemctl start {flag}{target}"
    return None


@ha_exec_routes.post("/api/ha/exec")
async def ha_exec_post(request: web.Request) -> web.Response:
    """Execute an allowlisted Hermes script or Oracle VM systemd unit."""
    if not _is_authorized(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "invalid_payload"}, status=400)

    mode = str(body.get("mode", "")).strip()
    target = str(body.get("target", "")).strip()
    raw_args = body.get("args") or []
    args = [str(a) for a in raw_args] if isinstance(raw_args, list) else []
    wait = bool(body.get("wait", True))
    deliver = str(body.get("deliver", "local")).strip()
    thread_id = body.get("thread_id")
    timeout = min(max(int(body.get("timeout", 120)), 5), 300)

    remote_cmd = _build_remote_cmd(mode, target, args, wait)
    if remote_cmd is None:
        return web.json_response(
            {"error": "forbidden_target", "mode": mode, "target": target},
            status=403,
        )

    exec_id = uuid.uuid4().hex[:12]
    entry: dict[str, Any] = {
        "exec_id": exec_id,
        "mode": mode,
        "target": target,
        "status": "running",
        "started_at": time.time(),
    }
    _record_status(exec_id, entry)

    async def _execute_and_finalize(run_timeout: int) -> dict[str, Any]:
        code, stdout, stderr = await _run_ssh_command(remote_cmd, run_timeout)
        entry["status"] = "completed" if code == 0 else "failed"
        entry["exit_code"] = code
        entry["stdout"] = stdout[-8000:]
        entry["stderr"] = stderr[-4000:]
        entry["finished_at"] = time.time()

        if code != 0:
            err_msg = (stderr or stdout or f"exit_code={code}").strip()
            await _deliver_telegram(f"⚠️ {target} failed (exit {code})", err_msg, deliver, thread_id)
        elif deliver.startswith("telegram") and not _is_silent_output(stdout):
            await _deliver_telegram(f"📋 {target}", stdout.strip(), deliver, thread_id)
        return entry

    if not wait:
        asyncio.create_task(_execute_and_finalize(300))
        return web.json_response({"exec_id": exec_id, "status": "running"}, status=202)

    result = await _execute_and_finalize(timeout)
    status_code = 200 if result["exit_code"] == 0 else 500
    return web.json_response(result, status=status_code)


@ha_exec_routes.get("/api/ha/exec/{exec_id}")
async def ha_exec_status(request: web.Request) -> web.Response:
    """Return status of an asynchronous /api/ha/exec invocation."""
    if not _is_authorized(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    exec_id = request.match_info["exec_id"]
    entry = _EXEC_HISTORY.get(exec_id)
    if entry is None:
        return web.json_response({"error": "not_found"}, status=404)
    return web.json_response(entry)
