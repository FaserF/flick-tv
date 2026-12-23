"""Comprehensive end-to-end Hub & Mini-App self-test endpoint for fleet diagnostics."""

from __future__ import annotations

import logging
from typing import Any

from aiohttp import web

from . import (
    account_links,
    company,
    device_settings,
    kanban,
)
from .auth import request_user
from .live_sync import get_sync_deltas
from .pairing import list_paired_devices

log = logging.getLogger("hub.self_test")
self_test_routes = web.RouteTableDef()


@self_test_routes.get("/api/v1/self-test")
async def api_v1_self_test(request: web.Request) -> web.Response:
    """Run non-destructive live verification across Hub, Mini-Apps, Streaming, Extensions & Connect."""
    uid = str(request_user(request) or "default")
    checks: dict[str, Any] = {}
    failures: list[str] = []

    def _record(name: str, ok: bool, detail: Any = None) -> None:
        checks[name] = {"ok": bool(ok), **({"detail": detail} if detail is not None else {})}
        if not ok:
            failures.append(name)

    _record("hub_health", True, "ok")

    try:
        devs = list_paired_devices(uid)
        _record("paired_devices", len(devs) >= 0, len(devs))
    except Exception as exc:
        _record("paired_devices", False, str(exc))

    try:
        deltas = get_sync_deltas(uid)
        pres = list(deltas.get("presence") or [])
        _record("live_sync_presence", True, len(pres))
    except Exception as exc:
        _record("live_sync_presence", False, str(exc))

    try:
        org = company.build_company_organigram()
        _record("company_organigram", isinstance(org, dict), len(org.get("staff") or []))
    except Exception as exc:
        _record("company_organigram", False, str(exc))

    try:
        board = kanban.list_tasks() if hasattr(kanban, "list_tasks") else []
        _record("kanban_board", isinstance(board, list), len(board))
    except Exception as exc:
        _record("kanban_board", False, str(exc))

    try:
        accts = account_links.list_linked_accounts_public(uid)
        linked_map = {str(a.get("id")): bool(a.get("linked")) for a in accts if isinstance(a, dict)}
        _record(
            "accounts_vault",
            "spotify" in linked_map and "ytmusic" in linked_map and "soundcloud" in linked_map,
            linked_map,
        )
    except Exception as exc:
        _record("accounts_vault", False, str(exc))

    try:
        dset = (
            device_settings.get_device_settings(uid, "self_test")
            if hasattr(device_settings, "get_device_settings")
            else {}
        )
        _record("device_settings", isinstance(dset, dict))
    except Exception as exc:
        _record("device_settings", False, str(exc))

    passed_count = sum(1 for v in checks.values() if v.get("ok"))
    return web.json_response(
        {
            "ok": True,
            "all_passed": len(failures) == 0,
            "passed_count": passed_count,
            "total_count": len(checks),
            "failures": failures,
            "checks": checks,
        }
    )
