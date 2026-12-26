# SPDX-License-Identifier: GPL-3.0-only
"""Unified runner for all E2E Python aiohttp mock servers (Windows CI & local dev)."""

from __future__ import annotations

import argparse
import asyncio
import json
import logging
import os
import signal
from pathlib import Path

from aiohttp import web

from .ha_oidc_server import HaOidcFixture
from .jellyfin_mock import build_jellyfin_mock_app
from .media_mock import build_media_mock_app

_LOGGER = logging.getLogger("e2e.mock_servers")


async def _start_site(app: web.Application, host: str, port: int) -> web.AppRunner:
    runner = web.AppRunner(app)
    await runner.setup()
    site = web.TCPSite(runner, host, port)
    await site.start()
    return runner


async def run_all_mocks(
    *,
    host: str,
    ha_port: int,
    jellyfin_port: int,
    hub_port: int,
    ready_file: str = "",
) -> None:
    ha_fixture = HaOidcFixture(f"http://{host}:{ha_port}")
    runners = [
        await _start_site(ha_fixture.build_app(), host, ha_port),
        await _start_site(build_jellyfin_mock_app(), host, jellyfin_port),
        await _start_site(build_media_mock_app(oidc_issuer=ha_fixture.issuer), host, hub_port),
    ]
    endpoints = {
        "FASERF_E2E_HA_URL": f"http://{host}:{ha_port}",
        "FASERF_E2E_HA_OIDC_ISSUER": ha_fixture.issuer,
        "FASERF_E2E_JELLYFIN_URL": f"http://{host}:{jellyfin_port}",
        "FASERF_E2E_HUB_URL": f"http://{host}:{hub_port}",
    }
    if ready_file:
        ready_path = Path(ready_file)
        ready_path.parent.mkdir(parents=True, exist_ok=True)
        tmp_path = ready_path.with_name(f".{ready_path.name}.{os.getpid()}.tmp")
        tmp_path.write_text(json.dumps(endpoints, indent=2), encoding="utf-8")
        os.replace(tmp_path, ready_path)
    print(json.dumps(endpoints), flush=True)

    stop_event = asyncio.Event()
    loop = asyncio.get_running_loop()
    for sig in (signal.SIGINT, signal.SIGTERM):
        try:
            loop.add_signal_handler(sig, stop_event.set)
        except NotImplementedError:
            _LOGGER.debug("Signal handler %s not supported on this platform", sig)
    try:
        await stop_event.wait()
    finally:
        for runner in runners:
            await runner.cleanup()


def main() -> None:
    parser = argparse.ArgumentParser(description="Start all SmartHome Launcher E2E mock servers")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--ha-port", type=int, default=18123)
    parser.add_argument("--jellyfin-port", type=int, default=18096)
    parser.add_argument("--hub-port", type=int, default=18198)
    parser.add_argument("--ready-file", default="")
    args = parser.parse_args()
    try:
        asyncio.run(
            run_all_mocks(
                host=args.host,
                ha_port=args.ha_port,
                jellyfin_port=args.jellyfin_port,
                hub_port=args.hub_port,
                ready_file=args.ready_file,
            )
        )
    except KeyboardInterrupt:
        return


if __name__ == "__main__":
    main()
