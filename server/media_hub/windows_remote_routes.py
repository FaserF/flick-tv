# SPDX-License-Identifier: GPL-3.0-only
"""Authenticated proxy routes for paired Windows Desktop Remote Agents (:8765).

Routes requests under ``/api/v1/remote/windows/{host_id}/...`` strictly to
registered, SSRF-validated Desktop Companion hosts while transparently
forwarding caller Bearer authentication and Tier 2 ``telegram_approved`` flags
and preserving ``401`` / ``403`` approval-required responses unchanged.
"""

from __future__ import annotations

import ipaddress
import logging
import os
import re
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any
from urllib.parse import urlsplit

import httpx
from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import Response

from .auth import AuthPrincipal, require_principal

_LOGGER = logging.getLogger("media_hub.windows_remote")

_HOST_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
_ACTION_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{0,47}$")

_BLOCKED_HOSTNAMES: frozenset[str] = frozenset(
    {
        "metadata",
        "metadata.goog",
        "metadata.google.internal",
        "instance-data",
    }
)

_METADATA_NET = ipaddress.ip_network("169.254.0.0/16")
_DEFAULT_TIMEOUT_S = 15.0
_MAX_PROXY_BODY_BYTES = 10 * 1024 * 1024


@dataclass(frozen=True)
class RemoteHostEntry:
    """Registered Windows Desktop Remote Agent host metadata."""

    host_id: str
    endpoint: str
    hostname: str = ""
    platform: str = "windows"
    version: str = ""
    capabilities: tuple[str, ...] = ()
    online: bool = True

    def to_public_dict(self) -> dict[str, Any]:
        return {
            "host_id": self.host_id,
            "hostname": self.hostname or self.host_id,
            "platform": self.platform,
            "version": self.version,
            "capabilities": list(self.capabilities),
            "online": self.online,
        }


def validate_remote_endpoint(raw_url: str) -> str:
    """Validate a registered Desktop Companion endpoint and reject SSRF targets.

    Raises ``ValueError`` for non-HTTP(S) schemes, embedded credentials,
    cloud metadata hostnames, link-local / unspecified / multicast IPs, or
    IPv4-mapped IPv6 equivalents.
    """
    value = (raw_url or "").strip().rstrip("/")
    if not value:
        raise ValueError("Endpoint URL is empty")
    parsed = urlsplit(value)
    if parsed.scheme.lower() not in ("http", "https"):
        raise ValueError(f"Unsupported endpoint scheme: {parsed.scheme!r}")
    if parsed.username or parsed.password:
        raise ValueError("Endpoint URL must not contain embedded credentials")
    if parsed.query or parsed.fragment:
        raise ValueError("Endpoint URL must not contain query or fragment components")
    hostname = (parsed.hostname or "").strip().lower().rstrip(".")
    if not hostname:
        raise ValueError("Endpoint URL is missing hostname")
    if hostname in _BLOCKED_HOSTNAMES:
        raise ValueError(f"Blocked metadata hostname: {hostname}")

    try:
        ip = ipaddress.ip_address(hostname)
    except ValueError:
        ip = None

    if ip is not None:
        if isinstance(ip, ipaddress.IPv6Address) and ip.ipv4_mapped is not None:
            ip = ip.ipv4_mapped
        if ip.is_link_local or (isinstance(ip, ipaddress.IPv4Address) and ip in _METADATA_NET):
            raise ValueError(f"Blocked link-local or metadata address: {hostname}")
        if ip.is_unspecified or ip.is_multicast:
            raise ValueError(f"Blocked non-unicast address: {hostname}")

    port = parsed.port
    if port is not None and not (1 <= port <= 65535):
        raise ValueError(f"Invalid endpoint port: {port}")

    return value


def _coerce_host_entry(host_id: str, raw: Any) -> RemoteHostEntry | None:
    if isinstance(raw, RemoteHostEntry):
        return raw
    if isinstance(raw, str):
        return RemoteHostEntry(host_id=host_id, endpoint=raw)
    if isinstance(raw, dict):
        endpoint = str(raw.get("endpoint") or raw.get("url") or "").strip()
        if not endpoint:
            return None
        caps_raw = raw.get("capabilities")
        caps = tuple(str(c) for c in caps_raw if str(c).strip()) if isinstance(caps_raw, (list, tuple)) else ()
        return RemoteHostEntry(
            host_id=host_id,
            endpoint=endpoint,
            hostname=str(raw.get("hostname") or raw.get("name") or host_id),
            platform=str(raw.get("platform") or "windows"),
            version=str(raw.get("version") or ""),
            capabilities=caps,
            online=bool(raw.get("online", True)),
        )
    return None


def _collect_registered_hosts(state: Any) -> dict[str, RemoteHostEntry]:
    """Gather registered Windows Desktop hosts from runtime state and options."""
    hosts: dict[str, RemoteHostEntry] = {}

    options = getattr(state, "options", None)
    if isinstance(options, dict):
        raw_cfg = options.get("windows_remote_hosts")
        if isinstance(raw_cfg, dict):
            for hid, val in raw_cfg.items():
                clean_id = str(hid).strip()
                if _HOST_ID_RE.match(clean_id):
                    entry = _coerce_host_entry(clean_id, val)
                    if entry is not None:
                        hosts[clean_id] = entry
        elif isinstance(raw_cfg, list):
            for item in raw_cfg:
                if isinstance(item, dict):
                    clean_id = str(item.get("host_id") or item.get("agent_id") or "").strip()
                    if _HOST_ID_RE.match(clean_id):
                        entry = _coerce_host_entry(clean_id, item)
                        if entry is not None:
                            hosts[clean_id] = entry

    agents = getattr(state, "switchcraft_agents", None)
    list_online = getattr(agents, "list_online", None)
    if callable(list_online):
        for rec in list_online():
            rec_id = str(getattr(rec, "agent_id", "") or "").strip()
            rec_endpoint = str(getattr(rec, "endpoint", "") or "").strip()
            if rec_id and rec_endpoint and _HOST_ID_RE.match(rec_id):
                caps = tuple(str(c) for c in (getattr(rec, "capabilities", None) or ()) if str(c).strip())
                hosts[rec_id] = RemoteHostEntry(
                    host_id=rec_id,
                    endpoint=rec_endpoint,
                    hostname=str(getattr(rec, "hostname", "") or rec_id),
                    platform=str(getattr(rec, "platform", "") or "windows"),
                    version=str(getattr(rec, "version", "") or ""),
                    capabilities=caps,
                    online=True,
                )

    explicit = getattr(state, "windows_remote_hosts", None)
    if isinstance(explicit, dict):
        for hid, val in explicit.items():
            clean_id = str(hid).strip()
            if _HOST_ID_RE.match(clean_id):
                entry = _coerce_host_entry(clean_id, val)
                if entry is not None:
                    hosts[clean_id] = entry

    return hosts


def _resolve_validated_host(state: Any, host_id: str) -> tuple[RemoteHostEntry, str]:
    clean_id = (host_id or "").strip()
    if not _HOST_ID_RE.match(clean_id):
        raise HTTPException(status_code=400, detail="Invalid Windows host identifier")
    hosts = _collect_registered_hosts(state)
    entry = hosts.get(clean_id)
    if entry is None:
        raise HTTPException(
            status_code=404,
            detail={"ok": False, "error": "host_not_registered", "host_id": clean_id},
        )
    try:
        endpoint = validate_remote_endpoint(entry.endpoint)
    except ValueError as exc:
        _LOGGER.warning("Blocked unsafe remote endpoint for host %s: %s", clean_id, exc)
        raise HTTPException(
            status_code=403,
            detail={"ok": False, "error": "blocked_ssrf_endpoint", "message": str(exc)},
        ) from exc
    return entry, endpoint


def _forward_headers(request: Request) -> dict[str, str]:
    headers: dict[str, str] = {}
    auth = request.headers.get("Authorization")
    if auth:
        headers["Authorization"] = auth
    content_type = request.headers.get("Content-Type")
    if content_type:
        headers["Content-Type"] = content_type
    accept = request.headers.get("Accept")
    if accept:
        headers["Accept"] = accept
    tg_flag = request.headers.get("X-Telegram-Approved")
    if tg_flag:
        headers["X-Telegram-Approved"] = tg_flag
    return headers


def _default_get_user(state: Any) -> Callable[[Request], AuthPrincipal]:
    def _dep(request: Request) -> AuthPrincipal:
        auth = getattr(state, "auth", None)
        if auth is None:
            raise HTTPException(status_code=401, detail="Authentication required")
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        return require_principal(auth.resolve_request(request, supervisor_token=sup_tok))

    return _dep


def build_windows_remote_router(
    state: Any,
    get_user: Callable[[Request], AuthPrincipal] | None = None,
) -> APIRouter:
    """Build authenticated proxy router under ``/api/v1/remote/windows/{host_id}/...``."""
    router = APIRouter(tags=["windows-remote"])
    auth_dep = get_user if get_user is not None else _default_get_user(state)
    user_auth = [Depends(auth_dep)]

    async def _proxy(
        state_obj: Any,
        request: Request,
        host_id: str,
        method: str,
        upstream_path: str,
        *,
        forward_query: bool = True,
    ) -> Response:
        _entry, base_url = _resolve_validated_host(state_obj, host_id)
        url = f"{base_url}{upstream_path}"
        params = dict(request.query_params) if forward_query and request.query_params else None
        body: bytes | None = None
        if method in ("POST", "PUT", "PATCH", "DELETE"):
            raw = await request.body()
            if len(raw) > _MAX_PROXY_BODY_BYTES:
                raise HTTPException(status_code=413, detail="Request payload too large")
            body = raw if raw else None

        headers = _forward_headers(request)
        injected_client: httpx.AsyncClient | None = getattr(state_obj, "windows_remote_http_client", None)
        owns_client = injected_client is None
        client = (
            injected_client
            if injected_client is not None
            else httpx.AsyncClient(timeout=_DEFAULT_TIMEOUT_S, follow_redirects=False)
        )
        try:
            resp = await client.request(
                method,
                url,
                headers=headers,
                params=params,
                content=body,
                follow_redirects=False,
            )
        except httpx.TimeoutException as exc:
            _LOGGER.warning("Timeout proxying %s %s: %s", method, host_id, exc)
            raise HTTPException(
                status_code=504,
                detail={"ok": False, "error": "remote_host_timeout", "host_id": host_id},
            ) from exc
        except httpx.RequestError as exc:
            _LOGGER.warning("Upstream error proxying %s %s: %s", method, host_id, exc)
            raise HTTPException(
                status_code=502,
                detail={"ok": False, "error": "remote_host_unavailable", "host_id": host_id},
            ) from exc
        finally:
            if owns_client:
                await client.aclose()

        media_type = resp.headers.get("content-type", "application/json")
        return Response(content=resp.content, status_code=resp.status_code, media_type=media_type)

    @router.get("/api/v1/remote/windows/hosts", dependencies=user_auth)
    async def list_windows_hosts() -> dict[str, Any]:
        hosts = _collect_registered_hosts(state)
        items = [entry.to_public_dict() for entry in hosts.values()]
        return {"ok": True, "hosts": items}

    @router.get("/api/v1/remote/windows/{host_id}/status", dependencies=user_auth)
    async def windows_status(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "GET", "/api/v1/info")

    @router.get("/api/v1/remote/windows/{host_id}/vitals", dependencies=user_auth)
    async def windows_vitals(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "GET", "/api/v1/vitals")

    @router.get("/api/v1/remote/windows/{host_id}/screenshot", dependencies=user_auth)
    async def windows_screenshot(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "GET", "/api/v1/remote/frame")

    @router.post("/api/v1/remote/windows/{host_id}/input", dependencies=user_auth)
    async def windows_input(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "POST", "/api/v1/remote/input")

    @router.get("/api/v1/remote/windows/{host_id}/windows", dependencies=user_auth)
    async def windows_list_get(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "GET", "/api/v1/remote/windows")

    @router.post("/api/v1/remote/windows/{host_id}/windows", dependencies=user_auth)
    async def windows_list_post(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "POST", "/api/v1/remote/windows")

    @router.get("/api/v1/remote/windows/{host_id}/processes", dependencies=user_auth)
    async def windows_processes_get(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "GET", "/api/v1/remote/processes")

    @router.post("/api/v1/remote/windows/{host_id}/processes", dependencies=user_auth)
    async def windows_processes_post(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "POST", "/api/v1/remote/processes")

    @router.get("/api/v1/remote/windows/{host_id}/files", dependencies=user_auth)
    async def windows_files_get(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "GET", "/api/v1/remote/files")

    @router.post("/api/v1/remote/windows/{host_id}/files", dependencies=user_auth)
    async def windows_files_post(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "POST", "/api/v1/remote/files")

    @router.post("/api/v1/remote/windows/{host_id}/shell", dependencies=user_auth)
    async def windows_shell(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "POST", "/api/v1/remote/shell")

    @router.get("/api/v1/remote/windows/{host_id}/clipboard", dependencies=user_auth)
    async def windows_clipboard_get(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "GET", "/api/v1/remote/clipboard")

    @router.post("/api/v1/remote/windows/{host_id}/clipboard", dependencies=user_auth)
    async def windows_clipboard_post(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "POST", "/api/v1/remote/clipboard")

    @router.post("/api/v1/remote/windows/{host_id}/notify", dependencies=user_auth)
    async def windows_notify(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "POST", "/api/v1/remote/notify")

    @router.post("/api/v1/remote/windows/{host_id}/system/{action}", dependencies=user_auth)
    async def windows_system_action(host_id: str, action: str, request: Request) -> Response:
        clean_action = (action or "").strip().lower()
        if not _ACTION_RE.match(clean_action):
            raise HTTPException(status_code=400, detail="Invalid system action")
        return await _proxy(state, request, host_id, "POST", f"/api/v1/system/{clean_action}")

    @router.get("/api/v1/remote/windows/{host_id}/policy", dependencies=user_auth)
    async def windows_policy_get(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "GET", "/api/v1/remote/policy")

    @router.post("/api/v1/remote/windows/{host_id}/policy", dependencies=user_auth)
    async def windows_policy_post(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "POST", "/api/v1/remote/policy")

    @router.get("/api/v1/remote/windows/{host_id}/audit", dependencies=user_auth)
    async def windows_audit(host_id: str, request: Request) -> Response:
        return await _proxy(state, request, host_id, "GET", "/api/v1/remote/audit")

    return router
