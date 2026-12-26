"""Async Hub ADB TV Bridge providing TvRemote parity for LAN/Tailnet Android TVs."""

from __future__ import annotations

import asyncio
import logging
import re
import shlex
import shutil
import uuid
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from typing import Any

from aiohttp import web

from .auth import request_user
from .mobile_link import is_session_approved
from .mobile_link_events import classify_mobile_action
from .tv_remote_adb_extra import (  # noqa: F401
    _SAFE_DNS_RE,
    _safe_folder,
    dispatch_extra_adb_action,
)
from .users import has_perm
from .webhooks import TOPIC_OFFICE, _send_telegram

log = logging.getLogger("hub.tv_remote_adb")
tv_adb_routes = web.RouteTableDef()

_SAFE_PKG_RE = re.compile(r"^[a-zA-Z0-9][a-zA-Z0-9._-]{1,120}$")
_SAFE_HOST_RE = re.compile(r"^[a-zA-Z0-9._:-]{2,120}$")

_DEBLOAT_CATALOG: dict[str, list[tuple[str, str]]] = {
    "google_tv": [
        ("com.google.android.videos", "Google TV Movies"),
        ("com.google.android.music", "Google Play Music"),
        ("com.google.android.feedback", "Market Feedback Agent"),
    ],
    "tcl": [
        ("com.tcl.partner.custom", "TCL Partner Customization"),
        ("com.tcl.tvweishi", "TCL TV Guard"),
        ("com.tcl.browser", "TCL Browser"),
    ],
    "sony": [
        ("com.sony.dtv.braviashop", "Sony Bravia Shop"),
        ("com.sony.dtv.demos", "Sony Retail Demo"),
    ],
    "amazon": [
        ("com.amazon.device.sale.service", "Amazon Offers"),
        ("com.amazon.hedwig", "Fire TV Telemetry"),
    ],
}

_PROTECTED_PACKAGES = frozenset(
    {
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.tv.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "de.fabiseitz.hermeslink",
        "de.fabiseitz.hermeslink.tv",
    }
)


def _is_virtual_serial(serial: str) -> bool:
    low = serial.lower()
    return any(k in low for k in ("virtual", "redroid", "testbed", "127.0.0.1:", "localhost:"))


async def _run_adb(args: list[str], timeout: float = 10.0) -> tuple[int, str, str]:
    adb_bin = shutil.which("adb")
    if not adb_bin:
        return 127, "", "adb binary not installed on Hub host"
    proc = await asyncio.create_subprocess_exec(
        adb_bin,
        *args,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
    )
    try:
        out_b, err_b = await asyncio.wait_for(proc.communicate(), timeout=timeout)
    except TimeoutError:
        proc.kill()
        await proc.wait()
        return 124, "", "adb command timed out"
    return (
        proc.returncode or 0,
        out_b.decode("utf-8", errors="replace"),
        err_b.decode("utf-8", errors="replace"),
    )


async def _run_adb_bytes(args: list[str], timeout: float = 12.0) -> tuple[int, bytes, str]:
    adb_bin = shutil.which("adb")
    if not adb_bin:
        return 127, b"", "adb binary not installed on Hub host"
    proc = await asyncio.create_subprocess_exec(
        adb_bin,
        *args,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
    )
    try:
        out_b, err_b = await asyncio.wait_for(proc.communicate(), timeout=timeout)
    except TimeoutError:
        proc.kill()
        await proc.wait()
        return 124, b"", "adb command timed out"
    return proc.returncode or 0, out_b, err_b.decode("utf-8", errors="replace")


ADB_LEASE_TTL_SECONDS = 15.0
_ADB_LEASE_REFCOUNTS: dict[str, int] = {}
_ADB_LEASE_TIMERS: dict[str, asyncio.Task[None]] = {}


def active_adb_leases() -> dict[str, int]:
    """Return active per-serial ADB lease refcounts (no adb devices polling)."""
    return {serial: count for serial, count in _ADB_LEASE_REFCOUNTS.items() if count > 0 or serial in _ADB_LEASE_TIMERS}


def _cancel_lease_timer(serial: str) -> None:
    task = _ADB_LEASE_TIMERS.pop(serial, None)
    if task is not None and not task.done():
        task.cancel()


async def release_adb_lease(serial: str) -> bool:
    """Immediately disconnect an ADB serial and cancel any pending idle timer."""
    _cancel_lease_timer(serial)
    _ADB_LEASE_REFCOUNTS.pop(serial, None)
    if not _SAFE_HOST_RE.match(serial):
        return False
    rc, _, _ = await _run_adb(["disconnect", serial], timeout=8.0)
    return rc == 0


def _schedule_idle_disconnect(serial: str, ttl_seconds: float) -> None:
    _cancel_lease_timer(serial)

    async def _expire() -> None:
        try:
            await asyncio.sleep(max(0.01, float(ttl_seconds)))
            if _ADB_LEASE_REFCOUNTS.get(serial, 0) <= 0:
                await _run_adb(["disconnect", serial], timeout=8.0)
                _ADB_LEASE_REFCOUNTS.pop(serial, None)
        except asyncio.CancelledError:
            return
        finally:
            if _ADB_LEASE_TIMERS.get(serial) is asyncio.current_task():
                _ADB_LEASE_TIMERS.pop(serial, None)

    _ADB_LEASE_TIMERS[serial] = asyncio.create_task(_expire())


@asynccontextmanager
async def with_adb_lease(
    serial: str,
    *,
    ttl_seconds: float = ADB_LEASE_TTL_SECONDS,
    connect: bool = True,
) -> AsyncIterator[str]:
    """Acquire a 15-second ephemeral per-serial ADB lease with automatic idle disconnect."""
    target = str(serial or "").removeprefix("adb:").strip()
    if not _SAFE_HOST_RE.match(target):
        raise ValueError(f"Invalid ADB serial: {serial}")
    _cancel_lease_timer(target)
    first_holder = _ADB_LEASE_REFCOUNTS.get(target, 0) == 0
    _ADB_LEASE_REFCOUNTS[target] = _ADB_LEASE_REFCOUNTS.get(target, 0) + 1
    if connect and first_holder and ":" in target:
        await _run_adb(["connect", target], timeout=8.0)
    try:
        yield target
    finally:
        remaining = max(0, _ADB_LEASE_REFCOUNTS.get(target, 1) - 1)
        _ADB_LEASE_REFCOUNTS[target] = remaining
        if remaining == 0:
            _schedule_idle_disconnect(target, ttl_seconds)


async def list_adb_devices() -> list[dict[str, Any]]:
    rc, out, _ = await _run_adb(["devices", "-l"], timeout=5.0)
    if rc != 0:
        return []
    devices: list[dict[str, Any]] = []
    for line in out.splitlines()[1:]:
        line = line.strip()
        if not line:
            continue
        parts = line.split()
        serial = parts[0]
        state = parts[1] if len(parts) > 1 else "unknown"
        model = serial
        for tok in parts[2:]:
            if tok.startswith("model:"):
                model = tok.split(":", 1)[1].replace("_", " ")
        devices.append(
            {
                "device_id": f"adb:{serial}",
                "serial": serial,
                "name": model,
                "platform": "androidTv",
                "online": state == "device",
                "state": state,
                "transport": "adb",
            }
        )
    return devices


async def dispatch_adb_tv_command(serial: str, action: str, params: dict[str, Any] | None = None) -> dict[str, Any]:
    """Execute a typed TvRemote action against an ADB-connected Android TV."""
    params = params or {}
    if not _SAFE_HOST_RE.match(serial):
        return {"ok": False, "error": "invalid adb serial"}

    session_id = str(params.get("session_id") or "").strip()
    is_crit, cat = classify_mobile_action(action, params)
    if is_crit and not _is_virtual_serial(serial):
        if not (session_id and is_session_approved(session_id)):
            sid = session_id or f"hermes_adb_{uuid.uuid4().hex[:8]}"
            markup = {"inline_keyboard": [[{"text": "✅ Authorize TV Action", "callback_data": f"sg:approve:{sid}"}]]}
            _send_telegram(
                f"🛡️ <b>[Hermes Gate] TV ADB Action</b>\n<b>TV:</b> <code>{serial}</code>\n"
                f"<b>Category:</b> <code>{cat}</code> • <b>Action:</b> <code>{action}</code>\n"
                f"<b>Session:</b> <code>{sid}</code>",
                thread_id=TOPIC_OFFICE,
                reply_markup=markup,
            )
            return {
                "ok": False,
                "blocked": True,
                "status": "TELEGRAM_APPROVAL_REQUIRED",
                "session_id": sid,
                "device_id": f"adb:{serial}",
                "category": cat,
                "reason": f"SAFETY_GATE: Approval required for '{action}' on '{serial}'.",
            }

    act = action.lower().strip()
    if act == "adb_keyevent":
        key = str(params.get("key") or "DPAD_CENTER").upper().strip()
        if not re.match(r"^[A-Z0-9_]{2,32}$", key):
            return {"ok": False, "error": "invalid keycode"}
        rc, _, err = await _run_adb(
            ["-s", serial, "shell", "input", "keyevent", f"KEYCODE_{key.removeprefix('KEYCODE_')}"]
        )
        return {"ok": rc == 0, "key": key, "error": err if rc != 0 else ""}

    if act == "tv_type_text":
        text = str(params.get("text") or "")[:300]
        encoded = text.replace(" ", "%s")
        rc, _, err = await _run_adb(["-s", serial, "shell", "input", "text", shlex.quote(encoded)])
        return {"ok": rc == 0, "error": err if rc != 0 else ""}

    if act == "tv_list_apps":
        rc1, user_out, _ = await _run_adb(["-s", serial, "shell", "pm", "list", "packages", "-3"])
        _, sys_out, _ = await _run_adb(["-s", serial, "shell", "pm", "list", "packages", "-s"])
        _, dis_out, _ = await _run_adb(["-s", serial, "shell", "pm", "list", "packages", "-d"])
        disabled = {ln.replace("package:", "").strip() for ln in dis_out.splitlines() if ln.startswith("package:")}
        user_apps = []
        for ln in user_out.splitlines():
            if ln.startswith("package:"):
                pkg = ln.replace("package:", "").strip()
                user_apps.append(
                    {"package": pkg, "name": pkg.split(".")[-1], "enabled": pkg not in disabled, "is_system": False}
                )
        system_apps = []
        for ln in sys_out.splitlines()[:80]:
            if ln.startswith("package:"):
                pkg = ln.replace("package:", "").strip()
                system_apps.append(
                    {"package": pkg, "name": pkg.split(".")[-1], "enabled": pkg not in disabled, "is_system": True}
                )
        return {
            "ok": rc1 == 0,
            "apps": {
                "user_apps": user_apps,
                "system_apps": system_apps,
                "user_apps_count": len(user_apps),
                "system_apps_count": len(system_apps),
            },
        }

    if act == "tv_control_app":
        sub = str(params.get("action") or "open").lower().strip()
        pkg = str(params.get("package") or params.get("packageName") or "").strip()
        if not _SAFE_PKG_RE.match(pkg):
            return {"ok": False, "error": "invalid package name"}
        if sub in ("disable", "uninstall", "stop", "force_stop") and pkg in _PROTECTED_PACKAGES:
            return {"ok": False, "error": f"Protected system package: {pkg}"}
        if sub in ("open", "launch"):
            cmd = ["monkey", "-p", pkg, "-c", "android.intent.category.LEANBACK_LAUNCHER", "1"]
        elif sub in ("stop", "force_stop"):
            cmd = ["am", "force-stop", pkg]
        elif sub == "disable":
            cmd = ["pm", "disable-user", "--user", "0", pkg]
        elif sub == "enable":
            cmd = ["pm", "enable", "--user", "0", pkg]
        elif sub == "uninstall":
            cmd = ["pm", "uninstall", "--user", "0", pkg]
        else:
            return {"ok": False, "error": f"Unknown app action: {sub}"}
        rc, out, err = await _run_adb(["-s", serial, "shell", *cmd])
        return {
            "ok": rc == 0,
            "result": {"ok": rc == 0, "package": pkg, "action": sub, "output": out.strip()},
            "error": err,
        }

    if act == "tv_debloat_plan":
        brand = str(params.get("brand") or "google_tv").lower().strip()
        items = _DEBLOAT_CATALOG.get(brand, _DEBLOAT_CATALOG["google_tv"])
        candidates = [{"package": p, "label": lbl, "protected": p in _PROTECTED_PACKAGES} for p, lbl in items]
        return {"ok": True, "brand": brand, "candidates": candidates}

    if act == "tv_debloat_run":
        raw_pkgs = params.get("packages") or []
        results = []
        for raw_pkg in raw_pkgs:
            pkg = str(raw_pkg).strip()
            if not _SAFE_PKG_RE.match(pkg) or pkg in _PROTECTED_PACKAGES:
                results.append({"package": pkg, "ok": False, "reason": "protected_or_invalid"})
                continue
            rc, out, _ = await _run_adb(["-s", serial, "shell", "pm", "disable-user", "--user", "0", pkg])
            results.append({"package": pkg, "ok": rc == 0, "output": out.strip()})
        return {"ok": True, "results": results}

    if act == "tv_launcher_switch":
        target_pkg = str(params.get("target_package") or "").strip()
        stock_pkg = str(params.get("disable_stock_package") or "com.google.android.apps.tv.launcherx").strip()
        if not _SAFE_PKG_RE.match(target_pkg):
            return {"ok": False, "error": "invalid target_package"}
        await _run_adb(["-s", serial, "shell", "pm", "enable", "--user", "0", target_pkg])
        if (
            stock_pkg
            and _SAFE_PKG_RE.match(stock_pkg)
            and stock_pkg != target_pkg
            and stock_pkg not in _PROTECTED_PACKAGES
        ):
            await _run_adb(["-s", serial, "shell", "pm", "disable-user", "--user", "0", stock_pkg])
        rc, _, err = await _run_adb(
            ["-s", serial, "shell", "monkey", "-p", target_pkg, "-c", "android.intent.category.HOME", "1"]
        )
        return {"ok": rc == 0, "target_package": target_pkg, "error": err if rc != 0 else ""}

    extra_res = await dispatch_extra_adb_action(serial, act, params, _run_adb, _run_adb_bytes)
    if extra_res is not None:
        return extra_res

    return {"ok": False, "error": f"Unsupported TV ADB action: {action}"}


@tv_adb_routes.post("/api/v1/remote/tv/adb/pair")
async def api_pair_adb_tv(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    if not has_perm(uid, "manage_users"):
        return web.json_response({"error": "forbidden"}, status=403)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    host = str(body.get("host") or "").strip()
    code = str(body.get("code") or "").strip()
    if not _SAFE_HOST_RE.match(host) or not re.match(r"^[0-9]{4,8}$", code):
        return web.json_response({"error": "valid host:port and numeric pairing code required"}, status=400)
    rc, out, err = await _run_adb(["pair", host, code], timeout=12.0)
    return web.json_response(
        {"ok": rc == 0, "output": out.strip(), "error": err.strip()}, status=200 if rc == 0 else 502
    )


@tv_adb_routes.post("/api/v1/remote/tv/adb/disconnect")
async def api_disconnect_adb_tv(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    if not has_perm(uid, "manage_users"):
        return web.json_response({"error": "forbidden"}, status=403)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    host = str(body.get("host") or "").removeprefix("adb:").strip()
    if not _SAFE_HOST_RE.match(host):
        return web.json_response({"error": "invalid host"}, status=400)
    rc, out, err = await _run_adb(["disconnect", host], timeout=8.0)
    return web.json_response(
        {"ok": rc == 0, "output": out.strip(), "error": err.strip()}, status=200 if rc == 0 else 502
    )


@tv_adb_routes.get("/api/v1/remote/tv/adb/devices")
async def api_list_adb_tvs(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    if not has_perm(uid, "manage_users"):
        return web.json_response({"ok": True, "devices": []})
    return web.json_response({"ok": True, "devices": await list_adb_devices()})


@tv_adb_routes.post("/api/v1/remote/tv/adb/connect")
async def api_connect_adb_tv(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    if not has_perm(uid, "manage_users"):
        return web.json_response({"error": "forbidden"}, status=403)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    host = str(body.get("host") or "").strip()
    if not _SAFE_HOST_RE.match(host):
        return web.json_response({"error": "invalid host"}, status=400)
    target = host if ":" in host else f"{host}:5555"
    rc, out, err = await _run_adb(["connect", target], timeout=8.0)
    return web.json_response(
        {"ok": rc == 0, "output": out.strip(), "error": err.strip()}, status=200 if rc == 0 else 502
    )


@tv_adb_routes.post("/api/v1/remote/tv/adb/command")
async def api_adb_tv_command(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    if not has_perm(uid, "manage_users"):
        return web.json_response({"error": "forbidden"}, status=403)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    serial = str(body.get("serial") or "").removeprefix("adb:").strip()
    action = str(body.get("action") or "").strip()
    if not serial or not action:
        return web.json_response({"error": "serial and action required"}, status=400)
    params = body.get("params") if isinstance(body.get("params"), dict) else {}
    res = await dispatch_adb_tv_command(serial, action, params)
    return web.json_response(res, status=403 if res.get("blocked") else 200)
