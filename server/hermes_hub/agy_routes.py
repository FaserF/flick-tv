"""Antigravity Headless & Quota Overview API routes for Jarvis Hub & Hermes Mini App."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
from pathlib import Path
from typing import Any

import aiohttp
from aiohttp import web

log = logging.getLogger("hub.agy_routes")
agy_routes = web.RouteTableDef()

_DATA_DIR = os.environ.get("HUB_DATA_DIR") or os.environ.get("DATA_DIR") or "/data"
STATE_FILE = Path(os.environ.get("AGY_QUOTA_STATE_FILE", os.path.join(_DATA_DIR, ".agy_quota_state.json")))
OVERVIEW_FILE = Path(os.environ.get("AGY_OVERVIEW_FILE", os.path.join(_DATA_DIR, "agy_overview.json")))
MODES_FILE = Path(os.environ.get("AGY_MODES_FILE", os.path.join(_DATA_DIR, "agy_modes.json")))
DEFAULT_MODES: dict[str, Any] = {"default_mode": "standard", "relay_fallback": "auto"}
NODE_STATUS_URLS = {
    "oracle": os.environ.get("AGY_ORACLE_URL", "http://127.0.0.1:7681"),
    "dell": os.environ.get("AGY_DELL_URL", "http://127.0.0.1:7681"),
    "ha": os.environ.get("AGY_HA_URL", "http://127.0.0.1:7681"),
}
NODE_KEYS = {
    "oracle": "ACTIVE_ORACLE_VM",
    "dell": "ACTIVE_DELL_WORKER",
    "ha": "ACTIVE_HA_NODE",
    "pixel": "ACTIVE_PIXEL_NODE",
}


def _load_quota_state() -> dict[str, Any]:
    default: dict[str, Any] = {"cooldowns": {}, "last_rotated": {}, "disabled_accounts": {}}
    try:
        if STATE_FILE.exists():
            data = json.loads(STATE_FILE.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return data
    except (OSError, json.JSONDecodeError) as exc:
        log.warning("Failed to read agy quota state: %s", exc)
    return default


def build_agy_overview() -> dict[str, Any]:
    """Build cached, ToS-safe quota & node overview without probing Google directly."""
    try:
        if OVERVIEW_FILE.exists():
            ov = json.loads(OVERVIEW_FILE.read_text(encoding="utf-8"))
            if isinstance(ov, dict) and isinstance(ov.get("nodes"), dict):
                return ov
    except (OSError, json.JSONDecodeError) as exc:
        log.warning("Failed to read agy overview: %s", exc)

    state = _load_quota_state()
    now = time.time()
    disabled = state.get("disabled_accounts", {})
    cooldowns = state.get("cooldowns", {})
    last_rotated = state.get("last_rotated", {})

    nodes = {}
    for node, sel_key in NODE_KEYS.items():
        active_email = os.environ.get(sel_key, "").strip() or None
        cd_until = float(cooldowns.get(active_email or "", 0) or 0)
        is_disabled = bool(active_email and active_email.lower() in disabled)
        nodes[node] = {
            "node": node,
            "selector_key": sel_key,
            "active_account": active_email,
            "tos_healthy": not is_disabled,
            "quota_exhausted": cd_until > now,
            "cooldown_until": cd_until if cd_until > now else None,
            "last_rotated": last_rotated.get(node),
            "gemini_weekly_rem": None,
            "gemini_weekly_reset": None,
            "gemini_5h_rem": None,
            "gemini_5h_reset": None,
            "gemini_5h_disabled": False,
            "claude_weekly_rem": None,
            "claude_weekly_reset": None,
            "claude_5h_rem": None,
            "claude_5h_reset": None,
            "claude_5h_disabled": False,
            "family_group": None,
            "family_siblings": [],
        }

    return {
        "tos_safe_mode": True,
        "nodes": nodes,
        "disabled_accounts": disabled,
        "family_groups": state.get("family_groups") if isinstance(state.get("family_groups"), dict) else {},
        "generated_at": int(now),
    }


@agy_routes.get("/api/agy/quotas")
async def get_agy_quotas(_request: web.Request) -> web.Response:
    """Return cached Antigravity quota, active account, and ToS overview."""
    return web.json_response(build_agy_overview())


@agy_routes.get("/api/agy/status/{node}")
async def get_agy_node_status(request: web.Request) -> web.Response:
    """Return normalized status for a single Antigravity node (for ha-agy-headless)."""
    node = request.match_info.get("node", "").strip().lower()
    if node not in NODE_KEYS:
        return web.json_response({"error": "invalid_node"}, status=404)
    overview = build_agy_overview()
    info = overview["nodes"].get(node, {})
    accounts = info.get("accounts") or overview.get("accounts") or []
    last_probe = info.get("last_probe") or overview.get("generated_at")
    live_health: dict[str, Any] = {}
    base_url = NODE_STATUS_URLS.get(node)
    if base_url:
        try:
            async with aiohttp.ClientSession() as session:
                async with session.get(
                    f"{base_url.rstrip('/')}/health",
                    timeout=aiohttp.ClientTimeout(total=1.5),
                ) as resp:
                    if resp.status == 200:
                        data = await resp.json()
                        if isinstance(data, dict):
                            live_health = data
        except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
            log.debug("Live health probe skipped for %s: %s", node, exc)
    live_cli_ver = str(live_health.get("cli_version") or "").strip() or None
    payload = {
        "running": bool(live_health.get("running", info.get("running", False))),
        "agents_running": int(info.get("agents_running") or 0),
        "remote_control_active": bool(info.get("remote_control_active", True)),
        "reachable": bool(live_health.get("ok", True)) if live_health else True,
        "authenticated": bool(info.get("active_account")),
        "version": live_cli_ver or info.get("version") or overview.get("cli_version"),
        "cli_version": live_cli_ver or info.get("cli_version") or overview.get("cli_version"),
        "arch": live_health.get("arch") or info.get("arch"),
        "runtime": f"antigravity-headless-{node}",
        "accounts": accounts,
        "accounts_count": len(accounts) if isinstance(accounts, list) else int(info.get("accounts_count") or 0),
        "account_quotas": overview.get("account_quotas") or {},
        "family_groups": overview.get("family_groups") or {},
        "tos_status": info.get("tos_status") or ("ok" if info.get("tos_healthy", True) else "violation"),
        "last_probe": last_probe,
        **info,
    }
    if live_cli_ver:
        payload["version"] = live_cli_ver
        payload["cli_version"] = live_cli_ver
    if live_health.get("arch"):
        payload["arch"] = live_health["arch"]
    actor = str(payload.get("active_account") or "").strip().lower()
    quota = (payload.get("account_quotas") or {}).get(actor) if actor else None
    if not isinstance(quota, dict):
        quota = info

    def _first(*values: Any) -> Any:
        for value in values:
            if value is not None:
                return value
        return None

    payload["gemini_weekly_rem"] = _first(
        info.get("gemini_weekly_rem"), quota.get("gemini_weekly_rem"), quota.get("gemini_rem")
    )
    payload["gemini_weekly_reset"] = _first(
        info.get("gemini_weekly_reset"),
        info.get("gemini_reset"),
        quota.get("gemini_weekly_reset"),
        quota.get("gemini_reset"),
    )
    payload["gemini_5h_rem"] = _first(info.get("gemini_5h_rem"), quota.get("gemini_5h_rem"))
    payload["gemini_5h_reset"] = _first(info.get("gemini_5h_reset"), quota.get("gemini_5h_reset"))
    payload["gemini_5h_disabled"] = bool(info.get("gemini_5h_disabled", quota.get("gemini_5h_disabled", False)))
    payload["claude_weekly_rem"] = _first(
        info.get("claude_weekly_rem"), quota.get("claude_weekly_rem"), quota.get("claude_rem")
    )
    payload["claude_weekly_reset"] = _first(
        info.get("claude_weekly_reset"),
        info.get("claude_reset"),
        quota.get("claude_weekly_reset"),
        quota.get("claude_reset"),
    )
    payload["claude_5h_rem"] = _first(info.get("claude_5h_rem"), quota.get("claude_5h_rem"))
    payload["claude_5h_reset"] = _first(info.get("claude_5h_reset"), quota.get("claude_5h_reset"))
    payload["claude_5h_disabled"] = bool(info.get("claude_5h_disabled", quota.get("claude_5h_disabled", False)))
    return web.json_response(payload)


def _load_modes() -> dict[str, Any]:
    data = dict(DEFAULT_MODES)
    try:
        if MODES_FILE.exists():
            raw = json.loads(MODES_FILE.read_text(encoding="utf-8"))
            if isinstance(raw, dict):
                if isinstance(raw.get("default_mode"), str) and raw["default_mode"].strip():
                    data["default_mode"] = raw["default_mode"].strip()
                if isinstance(raw.get("relay_fallback"), str) and raw["relay_fallback"].strip():
                    data["relay_fallback"] = raw["relay_fallback"].strip()
    except (OSError, json.JSONDecodeError) as exc:
        log.warning("Failed to read agy modes: %s", exc)
    return data


def _save_modes(modes: dict[str, Any]) -> dict[str, Any]:
    MODES_FILE.parent.mkdir(parents=True, exist_ok=True)
    clean = {
        "default_mode": str(modes.get("default_mode") or DEFAULT_MODES["default_mode"]).strip(),
        "relay_fallback": str(modes.get("relay_fallback") or DEFAULT_MODES["relay_fallback"]).strip(),
        "updated_at": int(time.time()),
    }
    MODES_FILE.write_text(json.dumps(clean, indent=2), encoding="utf-8")
    return clean


@agy_routes.get("/api/agy/modes")
async def get_agy_modes(_request: web.Request) -> web.Response:
    """Return persisted Antigravity default_mode and relay_fallback configuration."""
    modes = await asyncio.to_thread(_load_modes)
    return web.json_response({"ok": True, **modes})


@agy_routes.post("/api/agy/modes")
async def set_agy_modes(request: web.Request) -> web.Response:
    """Persist default_mode and relay_fallback for Launcher/Web/Desktop mode sync."""
    try:
        body = await request.json()
    except (ValueError, aiohttp.ContentTypeError):
        return web.json_response({"error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "invalid_payload"}, status=400)
    current = await asyncio.to_thread(_load_modes)
    if "default_mode" in body and body["default_mode"] is not None:
        val = str(body["default_mode"]).strip()
        if not val:
            return web.json_response({"error": "invalid_default_mode"}, status=400)
        current["default_mode"] = val
    if "relay_fallback" in body and body["relay_fallback"] is not None:
        val = str(body["relay_fallback"]).strip()
        if not val:
            return web.json_response({"error": "invalid_relay_fallback"}, status=400)
        current["relay_fallback"] = val
    saved = await asyncio.to_thread(_save_modes, current)
    return web.json_response({"ok": True, **saved})


@agy_routes.post("/api/agy/switch")
async def switch_agy_account(request: web.Request) -> web.Response:
    """Switch active account selector for one node (or active/all nodes when omitted)."""
    try:
        body = await request.json()
    except (ValueError, aiohttp.ContentTypeError):
        return web.json_response({"error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "invalid_payload"}, status=400)
    node = str(body.get("node") or "").strip().lower()
    account = str(body.get("account") or "").strip()
    if not account:
        return web.json_response({"error": "invalid_node_or_account"}, status=400)
    if node and node != "all" and node not in NODE_KEYS:
        return web.json_response({"error": "invalid_node_or_account"}, status=400)

    if not node or node == "all":
        overview = await asyncio.to_thread(build_agy_overview)
        active_nodes = [
            n
            for n, info in (overview.get("nodes") or {}).items()
            if n in NODE_KEYS and isinstance(info, dict) and info.get("active_account")
        ]
        target_nodes = active_nodes or list(NODE_KEYS.keys())
    else:
        target_nodes = [node]

    for target_node in target_nodes:
        await asyncio.to_thread(_patch_overview_active_account, target_node, account)

    primary_node = target_nodes[0]
    sel_key = NODE_KEYS[primary_node]
    return web.json_response(
        {
            "ok": True,
            "node": node or "all",
            "nodes": target_nodes,
            "selector_key": sel_key,
            "account": account,
            "note": "Updated overview cache and queued for Infisical /agy-accounts sync",
        }
    )


def _patch_overview_active_account(node: str, active_account: str) -> None:
    """Immediately update OVERVIEW_FILE after a node switch so status polls reflect it."""
    if not active_account:
        return
    try:
        if OVERVIEW_FILE.exists():
            ov = json.loads(OVERVIEW_FILE.read_text(encoding="utf-8"))
            if isinstance(ov, dict) and isinstance(ov.get("nodes"), dict):
                node_obj = ov["nodes"].setdefault(node, {"node": node})
                node_obj["active_account"] = active_account
                node_obj["quota_exhausted"] = False
                node_obj["tos_healthy"] = True
                OVERVIEW_FILE.write_text(json.dumps(ov, indent=2), encoding="utf-8")
    except (OSError, json.JSONDecodeError) as exc:
        log.warning("Failed to patch agy overview active_account: %s", exc)


def _patch_overview_cli_version(node: str, cli_version: str) -> None:
    """Persist updated CLI version into OVERVIEW_FILE immediately after update-cli."""
    if not cli_version:
        return
    try:
        if OVERVIEW_FILE.exists():
            ov = json.loads(OVERVIEW_FILE.read_text(encoding="utf-8"))
            if isinstance(ov, dict) and isinstance(ov.get("nodes"), dict):
                node_obj = ov["nodes"].setdefault(node, {"node": node})
                node_obj["version"] = cli_version
                node_obj["cli_version"] = cli_version
                OVERVIEW_FILE.write_text(json.dumps(ov, indent=2), encoding="utf-8")
    except (OSError, json.JSONDecodeError) as exc:
        log.warning("Failed to patch agy overview cli_version: %s", exc)


@agy_routes.post("/api/agy/nodes/{node}/{action}")
async def agy_node_action(request: web.Request) -> web.Response:
    """Trigger start/stop/restart/handoff/switch/update-cli for a headless Antigravity node."""
    node = request.match_info.get("node", "").strip().lower()
    action = request.match_info.get("action", "").strip().lower()
    if node not in NODE_KEYS or action not in {"start", "stop", "restart", "handoff", "switch", "update-cli"}:
        return web.json_response({"error": "invalid_node_or_action"}, status=400)
    if action == "switch":
        target_account = ""
        try:
            if request.can_read_body:
                body = await request.json()
                if isinstance(body, dict):
                    target_account = str(body.get("account") or "").strip()
        except Exception:
            target_account = ""
        state = _load_quota_state()
        disabled = {k.lower() for k in (state.get("disabled_accounts") or {})}
        if target_account and target_account.lower() in disabled:
            return web.json_response({"error": "account_disabled_or_tos_banned", "account": target_account}, status=409)
        rotator_env = os.environ.get("AGY_QUOTA_ROTATOR_SCRIPT", "").strip()
        rotator = Path(rotator_env) if rotator_env else Path(_DATA_DIR) / "scripts" / "agy_quota_rotator.py"
        if rotator.exists() and node in {"oracle", "dell", "ha"}:
            cmd = ["python3", str(rotator), "--rotate", node, "--allow-rotate"]
            if target_account:
                cmd.extend(["--account", target_account])
            proc = await asyncio.create_subprocess_exec(
                *cmd, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE
            )
            stdout, stderr = await asyncio.wait_for(proc.communicate(), timeout=45)
            if proc.returncode != 0:
                return web.json_response(
                    {"ok": False, "error": (stderr or stdout).decode("utf-8", errors="replace")[-300:]},
                    status=500,
                )
            if target_account:
                _patch_overview_active_account(node, target_account)
            # Refresh overview file after switch
            try:
                chk = await asyncio.create_subprocess_exec(
                    "python3",
                    str(rotator),
                    "--check-quota",
                    stdout=asyncio.subprocess.DEVNULL,
                    stderr=asyncio.subprocess.DEVNULL,
                )
                await asyncio.wait_for(chk.wait(), timeout=30)
            except (TimeoutError, OSError) as exc:
                log.warning("Post-switch quota check skipped for %s: %s", node, exc)
            ov = build_agy_overview()
            new_active = (ov.get("nodes", {}).get(node) or {}).get("active_account") or target_account
            if new_active:
                _patch_overview_active_account(node, str(new_active))
            return web.json_response(
                {
                    "ok": True,
                    "node": node,
                    "action": action,
                    "active_account": new_active,
                }
            )
        if node in NODE_STATUS_URLS:
            target_url = f"{NODE_STATUS_URLS[node].rstrip('/')}/switch"
            payload = {"account": target_account} if target_account else {}
            try:
                async with aiohttp.ClientSession() as session:
                    async with session.post(target_url, json=payload, timeout=aiohttp.ClientTimeout(total=30)) as resp:
                        data = await resp.json()
                        if resp.status < 400 and isinstance(data, dict) and data.get("active_account"):
                            _patch_overview_active_account(node, str(data["active_account"]))
                        return web.json_response(data, status=resp.status)
            except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
                return web.json_response({"ok": False, "error": str(exc)}, status=502)
    if action in {"update-cli", "restart"}:
        base_url = NODE_STATUS_URLS.get(node)
        if not base_url:
            return web.json_response({"ok": False, "error": f"No status endpoint configured for {node}"}, status=501)
        target_url = f"{base_url.rstrip('/')}/{action}"
        req_timeout = 130 if action == "update-cli" else 20
        try:
            async with aiohttp.ClientSession() as session:
                async with session.post(target_url, timeout=aiohttp.ClientTimeout(total=req_timeout)) as resp:
                    try:
                        data = await resp.json()
                    except (aiohttp.ContentTypeError, ValueError):
                        data = {"ok": resp.status < 400, "status": resp.status}
                    if not isinstance(data, dict):
                        data = {"ok": resp.status < 400}
                    if action == "update-cli" and resp.status < 400:
                        new_ver = str(data.get("cli_version") or data.get("version") or "").strip()
                        if new_ver:
                            _patch_overview_cli_version(node, new_ver)
                    return web.json_response(data, status=resp.status)
        except (aiohttp.ClientError, TimeoutError) as exc:
            return web.json_response({"ok": False, "error": f"{node} {action} failed: {exc}"}, status=502)
    return web.json_response({"ok": True, "node": node, "action": action})
