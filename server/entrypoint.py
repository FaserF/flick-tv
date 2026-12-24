# SPDX-License-Identifier: GPL-3.0-only
"""Process supervisor starting Media Hub, Hermes Hub, and the unified Gateway."""

from __future__ import annotations

import logging
import os
import signal
import subprocess
import sys
import time
from dataclasses import dataclass
from typing import Any

from server.gateway import env_bool

log = logging.getLogger("smarthome_hub.entrypoint")

RESTART_BASE_DELAY_S = 2.0
RESTART_MAX_DELAY_S = 60.0
STABLE_UPTIME_RESET_S = 60.0


@dataclass
class _ManagedChild:
    name: str
    cmd: list[str]
    env: dict[str, str]
    proc: subprocess.Popen[Any]
    started_at: float
    critical: bool = False
    restart_delay: float = RESTART_BASE_DELAY_S
    next_restart_at: float = 0.0


def _spawn(cmd: list[str], env: dict[str, str], name: str) -> subprocess.Popen[Any]:
    log.info("Starting %s: %s", name, " ".join(cmd))
    return subprocess.Popen(cmd, env=env)


def main() -> int:
    logging.basicConfig(level=os.environ.get("LOG_LEVEL", "INFO").upper())
    base_env = os.environ.copy()
    children: list[_ManagedChild] = []

    media_port = base_env.get("MEDIA_HUB_INTERNAL_PORT", "8199")
    hermes_port = base_env.get("HERMES_HUB_INTERNAL_PORT", "8091")
    gateway_port = base_env.get("HUB_PORT", "8198")
    now = time.monotonic()

    if env_bool("HUB_ENABLE_MEDIA", True):
        env_m = dict(base_env, PORT=media_port)
        cmd_m = [sys.executable, "-m", "uvicorn", "server.media_hub.main:app", "--host", "127.0.0.1", "--port", media_port]
        children.append(_ManagedChild("media_hub", cmd_m, env_m, _spawn(cmd_m, env_m, "media_hub"), now))

    if env_bool("HUB_ENABLE_HERMES", True):
        env_h = dict(base_env, PORT=hermes_port, HUB_PORT=hermes_port)
        cmd_h = [sys.executable, "-m", "server.hermes_hub.main"]
        children.append(_ManagedChild("hermes_hub", cmd_h, env_h, _spawn(cmd_h, env_h, "hermes_hub"), now))

    env_g = dict(
        base_env,
        HUB_PORT=gateway_port,
        MEDIA_HUB_INTERNAL_URL=f"http://127.0.0.1:{media_port}",
        HERMES_HUB_INTERNAL_URL=f"http://127.0.0.1:{hermes_port}",
    )
    cmd_g = [sys.executable, "-m", "server.gateway"]
    children.append(_ManagedChild("gateway", cmd_g, env_g, _spawn(cmd_g, env_g, "gateway"), now, critical=True))

    stopping = False

    def _handle_stop(signum: int, _frame: Any) -> None:
        nonlocal stopping
        stopping = True
        log.info("Received signal %s; shutting down child processes", signum)
        for child in children:
            if child.proc.poll() is None:
                log.info("Terminating %s (pid=%s)", child.name, child.proc.pid)
                child.proc.terminate()

    signal.signal(signal.SIGTERM, _handle_stop)
    signal.signal(signal.SIGINT, _handle_stop)

    try:
        while not stopping:
            now = time.monotonic()
            for child in children:
                code = child.proc.poll()
                if code is None:
                    if now - child.started_at >= STABLE_UPTIME_RESET_S and child.restart_delay != RESTART_BASE_DELAY_S:
                        child.restart_delay = RESTART_BASE_DELAY_S
                    continue
                if child.critical:
                    log.error("Gateway exited with code %s; stopping supervisor", code)
                    _handle_stop(signal.SIGTERM, None)
                    return code
                if child.next_restart_at == 0.0:
                    log.warning("%s exited with code %s; restarting in %.1fs", child.name, code, child.restart_delay)
                    child.next_restart_at = now + child.restart_delay
                elif now >= child.next_restart_at:
                    child.proc = _spawn(child.cmd, child.env, child.name)
                    child.started_at = now
                    child.next_restart_at = 0.0
                    child.restart_delay = min(child.restart_delay * 2.0, RESTART_MAX_DELAY_S)
            time.sleep(1.0)
    finally:
        for child in children:
            if child.proc.poll() is None:
                try:
                    child.proc.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    child.proc.kill()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
