# SPDX-License-Identifier: GPL-3.0-only
"""Process supervisor starting Media Hub, Hermes Hub, and the unified Gateway."""

from __future__ import annotations

import logging
import os
import signal
import subprocess
import sys
import time
from typing import Any

from server.gateway import env_bool

log = logging.getLogger("smarthome_hub.entrypoint")


def _spawn(cmd: list[str], env: dict[str, str], name: str) -> subprocess.Popen[Any]:
    log.info("Starting %s: %s", name, " ".join(cmd))
    return subprocess.Popen(cmd, env=env)


def main() -> int:
    logging.basicConfig(level=os.environ.get("LOG_LEVEL", "INFO").upper())
    base_env = os.environ.copy()
    children: list[tuple[str, subprocess.Popen[Any]]] = []

    media_port = base_env.get("MEDIA_HUB_INTERNAL_PORT", "8199")
    hermes_port = base_env.get("HERMES_HUB_INTERNAL_PORT", "8091")
    gateway_port = base_env.get("HUB_PORT", "8198")

    if env_bool("HUB_ENABLE_MEDIA", True):
        env_m = dict(base_env, PORT=media_port)
        children.append(
            (
                "media_hub",
                _spawn(
                    [sys.executable, "-m", "uvicorn", "server.media_hub.main:app", "--host", "127.0.0.1", "--port", media_port],
                    env_m,
                    "media_hub",
                ),
            )
        )

    if env_bool("HUB_ENABLE_HERMES", True):
        env_h = dict(base_env, PORT=hermes_port, HUB_PORT=hermes_port)
        children.append(("hermes_hub", _spawn([sys.executable, "-m", "server.hermes_hub.main"], env_h, "hermes_hub")))

    env_g = dict(
        base_env,
        HUB_PORT=gateway_port,
        MEDIA_HUB_INTERNAL_URL=f"http://127.0.0.1:{media_port}",
        HERMES_HUB_INTERNAL_URL=f"http://127.0.0.1:{hermes_port}",
    )
    children.append(("gateway", _spawn([sys.executable, "-m", "server.gateway"], env_g, "gateway")))

    stopping = False

    def _handle_stop(signum: int, _frame: Any) -> None:
        nonlocal stopping
        stopping = True
        log.info("Received signal %s; shutting down child processes", signum)
        for name, proc in children:
            if proc.poll() is None:
                log.info("Terminating %s (pid=%s)", name, proc.pid)
                proc.terminate()

    signal.signal(signal.SIGTERM, _handle_stop)
    signal.signal(signal.SIGINT, _handle_stop)

    try:
        while not stopping:
            for name, proc in children:
                code = proc.poll()
                if code is not None and name == "gateway":
                    log.error("Gateway exited with code %s; stopping supervisor", code)
                    _handle_stop(signal.SIGTERM, None)
                    return code
            time.sleep(1.0)
    finally:
        for _, proc in children:
            if proc.poll() is None:
                try:
                    proc.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    proc.kill()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
