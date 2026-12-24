"""On-Demand Stack Lifecycle Controller for Jarvis / Hermes.

Provides lifecycle management (Start, Stop, Status, Idle Timeout)
for on-demand Komodo stacks (android-virtual, video-factory, ha-test, pr-agent).
Exposes a clean API for Jarvis Hub and tool calls for Hermes.
"""

from __future__ import annotations

import asyncio
import hmac
import json
import logging
import os
import socket
import time
from typing import Any

import aiohttp
from aiohttp import web

from . import config
from .auth import is_allowed, request_user

logger = logging.getLogger("jarvis.on_demand")

DELL_HOST = os.getenv("DELL_HOST", "127.0.0.1")
DELL_LAN_HOST = os.getenv("DELL_LAN_HOST", "")
DELL_MAC = os.getenv("DELL_MAC", "8c:04:ba:0d:87:31")
ORACLE_HOST = os.getenv("ORACLE_HOST", os.getenv("ANDROID_VIRTUAL_HOST", "127.0.0.1"))
HA_URL = os.getenv("HA_URL", "http://127.0.0.1:8123").rstrip("/")


def _service_token_valid(request: web.Request) -> bool:
    auth_hdr = request.headers.get("Authorization", "")
    token = auth_hdr[7:].strip() if auth_hdr.lower().startswith("bearer ") else ""
    if not token:
        token = request.headers.get("X-Mobile-Token", "").strip()
    if not token:
        return False
    for env_key in ("HUB_SHARED_SECRET", "MOBILE_LINK_TOKEN", "HERMES_API_KEY"):
        expected = os.getenv(env_key, "").strip()
        if expected and hmac.compare_digest(token, expected):
            return True
    return False


async def _check_auth(request: web.Request) -> str:
    if _service_token_valid(request):
        return "service"
    uid = request_user(request)
    if not uid or not is_allowed(uid):
        raise web.HTTPUnauthorized(text=json.dumps({"error": "Unauthorized"}), content_type="application/json")
    return uid


def _tcp_up(host: str, port: int = 22, timeout: float = 1.5) -> bool:
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return True
    except OSError:
        return False


async def _ensure_dell_online_async(timeout_sec: int = 90) -> str | None:
    for host in (DELL_HOST, DELL_LAN_HOST):
        if _tcp_up(host, 22, 1.5):
            return host
    ha_token = (os.getenv("HA_TOKEN") or os.getenv("HOME_ASSISTANT_TOKEN") or "").strip()
    if ha_token:
        timeout = aiohttp.ClientTimeout(total=8)
        async with aiohttp.ClientSession(timeout=timeout) as session:
            for service, payload in (
                (
                    "openwrt/wake_on_lan",
                    {"target": "01KVGA4W9XZ8EXGH8SQWYKQ5W1", "mac": DELL_MAC, "interface": "br-lan"},
                ),
                ("button/press", {"entity_id": "button.8c_04_ba_0d_87_31_wake_on_lan"}),
            ):
                try:
                    await session.post(
                        f"{HA_URL}/api/services/{service}",
                        json=payload,
                        headers={"Authorization": f"Bearer {ha_token}"},
                    )
                except Exception as exc:
                    logger.debug("HA WoL %s notice: %s", service, exc)
    deadline = time.time() + timeout_sec
    while time.time() < deadline:
        for host in (DELL_HOST, DELL_LAN_HOST):
            if _tcp_up(host, 22, 2.0):
                return host
        await asyncio.sleep(5)
    return None


async def _dell_android_ctl(host: str, cmd: str, arg: str = "", timeout_sec: int = 120) -> dict[str, Any]:
    token = (
        os.getenv("ANDROID_VIRTUAL_API_TOKEN")
        or os.getenv("HUB_SHARED_SECRET")
        or os.getenv("MOBILE_LINK_TOKEN")
        or os.getenv("HERMES_API_KEY")
        or ""
    ).strip()
    api_port = int(os.getenv("ANDROID_VIRTUAL_API_PORT", "8098"))
    if token:
        url = f"http://{host}:{api_port}/{cmd}"
        payload = {"minutes": int(arg)} if arg.isdigit() and cmd in ("start", "reap") else {}
        timeout = aiohttp.ClientTimeout(total=timeout_sec)
        try:
            async with aiohttp.ClientSession(timeout=timeout) as session:
                async with session.post(url, json=payload, headers={"Authorization": f"Bearer {token}"}) as resp:
                    text = await resp.text()
                    data = json.loads(text) if text.strip().startswith("{") else {"ok": resp.status < 400, "raw": text}
                    if resp.status >= 400:
                        raise RuntimeError(f"android-virtual-api {cmd} failed ({resp.status}): {text}")
                    return data
        except aiohttp.ClientError as exc:
            logger.debug("HTTP android-virtual-api fallback (%s): %s", url, exc)
    ssh_args = [
        "ssh",
        "-o",
        "ConnectTimeout=8",
        "-o",
        "BatchMode=yes",
        "-o",
        "StrictHostKeyChecking=no",
        f"root@{host}",
        "/usr/local/bin/android-virtual-ctl.sh",
        cmd,
    ]
    if arg:
        ssh_args.append(arg)
    proc = await asyncio.create_subprocess_exec(
        *ssh_args,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
    )
    stdout, stderr = await asyncio.wait_for(proc.communicate(), timeout=timeout_sec)
    raw = stdout.decode("utf-8", errors="replace").strip()
    if proc.returncode != 0:
        raise RuntimeError(
            f"android-virtual-ctl {cmd} failed ({proc.returncode}): {stderr.decode('utf-8', errors='replace').strip() or raw}"
        )
    return json.loads(raw) if raw.startswith("{") else {"ok": True, "raw": raw}


# Managed On-Demand Stacks (Name -> Komodo Stack ID or Oracle-VM API backend)
ON_DEMAND_STACKS: dict[str, dict[str, Any]] = {
    "android-virtual": {
        "id": os.getenv("ANDROID_VIRTUAL_STACK_ID", "oracle-android-virtual"),
        "backend": "oracle_vm",
        "host": ORACLE_HOST,
        "adb_target": f"{ORACLE_HOST}:5555",
        "scrcpy_url": f"http://{ORACLE_HOST}:8008",
        "idle_timeout_minutes": 20,
        "description": "Android 15 Virtual Testbed on Oracle-VM (Redroid & Web-Scrcpy)",
        "service_ports": [5555, 8008],
    },
    "video-factory": {
        "id": "6ad9b9e4768c68b25fa75e1a",
        "idle_timeout_minutes": 30,
        "description": "Video Factory Engine / Automated Video Pipeline",
        "service_ports": [],
    },
    "video-factory-oracle": {
        "id": "6ad9bbe6768c68b25fa75e60",
        "idle_timeout_minutes": 30,
        "description": "Video Factory Engine (Oracle A1 local worker)",
        "service_ports": [],
    },
    "ha-test": {
        "id": "6ad72f9c1135a36bc5bbf247",
        "idle_timeout_minutes": 45,
        "description": "Home Assistant Test & Sandbox Environment",
        "service_ports": [8123],
    },
    "pr-agent": {
        "id": "6adc0ec0768c68b25fa7aad6",
        "idle_timeout_minutes": 20,
        "description": "GitHub PR Auto-Reviewer & AI Assistant Agent",
        "service_ports": [],
    },
}

# State: stack_name -> {"status": "stopped"|"running"|"starting"|"stopping", "last_activity": float}
_STACK_STATE: dict[str, dict[str, Any]] = {}
_WATCHDOG_TASK: asyncio.Task | None = None


def _init_state() -> None:
    for name in ON_DEMAND_STACKS:
        if name not in _STACK_STATE:
            _STACK_STATE[name] = {
                "status": "stopped",
                "last_activity": time.time(),
                "inhibit_until": 0.0,
            }


async def _komodo_request(endpoint: str, payload: dict) -> dict:
    url = f"{config.KOMODO_URL}{endpoint}"
    headers = {
        "X-Api-Key": config.KOMODO_KEY,
        "X-Api-Secret": config.KOMODO_SECRET,
        "Content-Type": "application/json",
    }
    timeout = aiohttp.ClientTimeout(total=20)
    async with aiohttp.ClientSession(timeout=timeout) as session:
        async with session.post(url, json=payload, headers=headers) as resp:
            if resp.status >= 400:
                text = await resp.text()
                raise RuntimeError(f"Komodo {endpoint} failed ({resp.status}): {text}")
            return await resp.json()


async def get_stack_status(name: str) -> dict[str, Any]:
    _init_state()
    cfg = ON_DEMAND_STACKS.get(name)
    if not cfg:
        raise ValueError(f"Unknown on-demand stack: {name}")

    sid = cfg["id"]
    if cfg.get("backend") == "oracle_vm":
        host = str(cfg.get("host") or ORACLE_HOST)
        adb_up = _tcp_up(host, 5555, 1.5)
        try:
            res = await _dell_android_ctl(host, "status", timeout_sec=10)
            status = str(res.get("status") or ("running" if adb_up else "stopped"))
            _STACK_STATE[name]["status"] = status
            return {
                "name": name,
                "id": sid,
                "host": host,
                "description": cfg["description"],
                "status": status,
                "booted": bool(res.get("booted", adb_up)),
                "adb_target": res.get("adb_target", cfg.get("adb_target")),
                "scrcpy_url": res.get("scrcpy_url", cfg.get("scrcpy_url")),
                "last_activity": res.get("last_activity", _STACK_STATE[name]["last_activity"]),
                "idle_timeout_minutes": cfg["idle_timeout_minutes"],
            }
        except Exception as exc:
            status = "running" if adb_up else "stopped"
            _STACK_STATE[name]["status"] = status
            return {
                "name": name,
                "id": sid,
                "host": host,
                "description": cfg["description"],
                "status": status,
                "booted": adb_up,
                "adb_target": cfg.get("adb_target"),
                "scrcpy_url": cfg.get("scrcpy_url"),
                "error": str(exc),
                "idle_timeout_minutes": cfg["idle_timeout_minutes"],
            }
    if cfg.get("backend") == "dell_ssh":
        if not _tcp_up(cfg.get("host", DELL_HOST), 22, 1.5) and not _tcp_up(DELL_LAN_HOST, 22, 1.5):
            _STACK_STATE[name]["status"] = "sleeping"
            return {"name": name, "id": sid, "description": cfg["description"], "status": "sleeping", "booted": False, "adb_target": cfg.get("adb_target"), "scrcpy_url": cfg.get("scrcpy_url"), "last_activity": _STACK_STATE[name]["last_activity"], "idle_timeout_minutes": cfg["idle_timeout_minutes"]}
        host = DELL_HOST if _tcp_up(DELL_HOST, 22, 1.5) else DELL_LAN_HOST
        try:
            res = await _dell_android_ctl(host, "status", timeout_sec=15)
            status = str(res.get("status") or "unknown")
            _STACK_STATE[name]["status"] = status
            return {"name": name, "id": sid, "description": cfg["description"], "status": status, "booted": bool(res.get("booted")), "adb_target": res.get("adb_target", cfg.get("adb_target")), "scrcpy_url": res.get("scrcpy_url", cfg.get("scrcpy_url")), "last_activity": res.get("last_activity", _STACK_STATE[name]["last_activity"]), "idle_timeout_minutes": cfg["idle_timeout_minutes"]}
        except Exception as exc:
            logger.warning("Error querying Dell %s: %s", name, exc)
            return {"name": name, "id": sid, "description": cfg["description"], "status": "unknown", "error": str(exc), "idle_timeout_minutes": cfg["idle_timeout_minutes"]}
    try:
        data = await _komodo_request("/read", {"type": "ListStacks", "params": {}})
        stacks = data if isinstance(data, list) else data.get("data", [])
        for s in stacks:
            if (s.get("id") or s.get("_id")) == sid:
                status = s.get("status", "unknown")
                _STACK_STATE[name]["komodo_status"] = status
                return {
                    "name": name,
                    "id": sid,
                    "description": cfg["description"],
                    "status": status,
                    "last_activity": _STACK_STATE[name]["last_activity"],
                    "idle_timeout_minutes": cfg["idle_timeout_minutes"],
                }
    except Exception as exc:
        logger.warning(f"Error querying Komodo for {name}: {exc}")

    return {
        "name": name,
        "id": sid,
        "description": cfg["description"],
        "status": _STACK_STATE[name].get("status", "unknown"),
        "last_activity": _STACK_STATE[name]["last_activity"],
        "idle_timeout_minutes": cfg["idle_timeout_minutes"],
    }


async def start_stack(name: str, inhibit_minutes: int | None = None) -> dict[str, Any]:
    _init_state()
    cfg = ON_DEMAND_STACKS.get(name)
    if not cfg:
        raise ValueError(f"Unknown on-demand stack: {name}")

    sid = cfg["id"]
    if cfg.get("backend") == "oracle_vm":
        inhib = int(inhibit_minutes or cfg["idle_timeout_minutes"])
        host = str(cfg.get("host") or ORACLE_HOST)
        res = await _dell_android_ctl(host, "start", str(inhib), timeout_sec=120)
        now = time.time()
        _STACK_STATE[name]["status"] = "running" if res.get("booted", True) else "starting"
        _STACK_STATE[name]["last_activity"] = now
        _STACK_STATE[name]["inhibit_until"] = now + (inhib * 60)
        return {"name": name, "id": sid, "host": host, "action": "start", "inhibit_minutes": inhib, **res}
    if cfg.get("backend") == "dell_ssh":
        inhib = int(inhibit_minutes or cfg["idle_timeout_minutes"])
        host = await _ensure_dell_online_async(90)
        if not host:
            raise RuntimeError("Dell worker did not wake via WoL within 90s")
        res = await _dell_android_ctl(host, "start", str(inhib), timeout_sec=120)
        now = time.time()
        _STACK_STATE[name]["status"] = "running" if res.get("booted") else "starting"
        _STACK_STATE[name]["last_activity"] = now
        _STACK_STATE[name]["inhibit_until"] = now + (inhib * 60)
        return {
            "name": name,
            "id": sid,
            "action": "start",
            "inhibit_minutes": inhib,
            **res,
        }

    logger.info(f"Starting on-demand stack {name} ({sid})...")
    res = await _komodo_request("/execute", {"type": "DeployStack", "params": {"stack": sid}})

    now = time.time()
    inhibit = (inhibit_minutes or cfg["idle_timeout_minutes"]) * 60
    _STACK_STATE[name]["status"] = "running"
    _STACK_STATE[name]["last_activity"] = now
    _STACK_STATE[name]["inhibit_until"] = now + inhibit

    return {
        "name": name,
        "id": sid,
        "result": res,
        "action": "start",
        "inhibit_minutes": inhibit // 60,
    }


async def stop_stack(name: str) -> dict[str, Any]:
    _init_state()
    cfg = ON_DEMAND_STACKS.get(name)
    if not cfg:
        raise ValueError(f"Unknown on-demand stack: {name}")

    sid = cfg["id"]
    if cfg.get("backend") == "oracle_vm":
        host = str(cfg.get("host") or ORACLE_HOST)
        res = await _dell_android_ctl(host, "stop", timeout_sec=30)
        _STACK_STATE[name]["status"] = "stopped"
        _STACK_STATE[name]["inhibit_until"] = 0.0
        return {"name": name, "id": sid, "host": host, "action": "stop", **res}
    if cfg.get("backend") == "dell_ssh":
        host = (
            DELL_HOST if _tcp_up(DELL_HOST, 22, 1.5) else (DELL_LAN_HOST if _tcp_up(DELL_LAN_HOST, 22, 1.5) else None)
        )
        if not host:
            _STACK_STATE[name]["status"] = "sleeping"
            return {"name": name, "id": sid, "action": "stop", "status": "sleeping", "ok": True}
        res = await _dell_android_ctl(host, "stop", timeout_sec=30)
        _STACK_STATE[name]["status"] = "stopped"
        _STACK_STATE[name]["inhibit_until"] = 0.0
        return {"name": name, "id": sid, "action": "stop", **res}

    logger.info(f"Stopping on-demand stack {name} ({sid})...")
    res = await _komodo_request("/execute", {"type": "StopStack", "params": {"stack": sid}})

    _STACK_STATE[name]["status"] = "stopped"
    _STACK_STATE[name]["inhibit_until"] = 0.0

    return {
        "name": name,
        "id": sid,
        "result": res,
        "action": "stop",
    }


def touch_stack_activity(name: str) -> None:
    _init_state()
    if name in _STACK_STATE:
        _STACK_STATE[name]["last_activity"] = time.time()


async def _idle_watchdog_loop() -> None:
    _init_state()
    while True:
        try:
            await asyncio.sleep(60)
            now = time.time()
            for name, cfg in ON_DEMAND_STACKS.items():
                state = _STACK_STATE.get(name, {})
                if state.get("inhibit_until", 0.0) > now:
                    continue

                timeout = cfg["idle_timeout_minutes"] * 60
                last_active = state.get("last_activity", now)

                # Check if it has exceeded idle timeout and should be stopped
                if (now - last_active) > timeout and state.get("status") == "running":
                    logger.info(f"Auto-stopping idle stack: {name} (idle for {int(now - last_active)}s)")
                    try:
                        await stop_stack(name)
                    except Exception as exc:
                        logger.error(f"Failed to auto-stop idle stack {name}: {exc}")
        except asyncio.CancelledError:
            break
        except Exception as exc:
            logger.error(f"Error in on-demand idle watchdog: {exc}")


def start_on_demand_watchdog() -> asyncio.Task:
    global _WATCHDOG_TASK
    if _WATCHDOG_TASK is None or _WATCHDOG_TASK.done():
        _WATCHDOG_TASK = asyncio.create_task(_idle_watchdog_loop())
    return _WATCHDOG_TASK


# --- REST API Endpoints for Jarvis Hub ---


async def handle_list_ondemand(request: web.Request) -> web.Response:
    await _check_auth(request)
    _init_state()
    statuses = []
    for name in ON_DEMAND_STACKS:
        statuses.append(await get_stack_status(name))
    return web.json_response({"ok": True, "stacks": statuses})


async def handle_action_ondemand(request: web.Request) -> web.Response:
    await _check_auth(request)
    data = await request.json()
    action = data.get("action")
    stack_name = data.get("stack")
    inhibit_minutes = data.get("inhibit_minutes")

    if not stack_name or stack_name not in ON_DEMAND_STACKS:
        return web.json_response({"error": f"Invalid stack name: {stack_name}"}, status=400)

    try:
        if action == "start":
            res = await start_stack(stack_name, inhibit_minutes=inhibit_minutes)
            return web.json_response({"ok": True, "data": res})
        elif action == "stop":
            res = await stop_stack(stack_name)
            return web.json_response({"ok": True, "data": res})
        elif action == "touch":
            touch_stack_activity(stack_name)
            cfg = ON_DEMAND_STACKS[stack_name]
            if cfg.get("backend") == "oracle_vm":
                await _dell_android_ctl(str(cfg.get("host") or ORACLE_HOST), "touch", timeout_sec=10)
            elif cfg.get("backend") == "dell_ssh":
                host = (
                    DELL_HOST
                    if _tcp_up(DELL_HOST, 22, 1.5)
                    else (DELL_LAN_HOST if _tcp_up(DELL_LAN_HOST, 22, 1.5) else None)
                )
                if host:
                    await _dell_android_ctl(host, "touch", timeout_sec=10)
            return web.json_response({"ok": True, "data": {"name": stack_name, "action": "touch"}})
        elif action == "status":
            res = await get_stack_status(stack_name)
            return web.json_response({"ok": True, "data": res})
        else:
            return web.json_response({"error": f"Invalid action: {action}"}, status=400)
    except Exception as exc:
        logger.exception(f"Error executing {action} on {stack_name}")
        return web.json_response({"error": str(exc)}, status=500)
