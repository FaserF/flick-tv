# SPDX-License-Identifier: GPL-3.0-only
"""Async Home Assistant REST helper & Auto-SSO user/person binding."""

from __future__ import annotations

import logging
import os
import re
from typing import Any

import aiohttp
from aiohttp import web

from .auth import request_user
from .config import HA_INTERNAL_URL
from .users import get_user_profile

log = logging.getLogger("hub.ha_notification_client")

_SLUG_RE = re.compile(r"[^a-z0-9]+")


def slugify_identifier(raw: str) -> str:
    """Normalize a username, display name, or email prefix to a lowercase slug."""
    return _SLUG_RE.sub("_", (raw or "").strip().lower()).strip("_")


def get_ha_connection() -> tuple[str, str]:
    """Resolve current Home Assistant base URL and bearer token dynamically."""
    url = (
        os.getenv("HA_DIRECT_URL")
        or os.getenv("HA_INTERNAL_URL")
        or os.getenv("HASS_URL")
        or HA_INTERNAL_URL
    ).rstrip("/")
    token = (
        os.getenv("HASS_TOKEN")
        or os.getenv("HA_TOKEN")
        or os.getenv("HOME_ASSISTANT_TOKEN")
        or ""
    ).strip()
    return url, token


def _ha_headers(token: str) -> dict[str, str]:
    return {
        "Authorization": f"Bearer {token}",
        "Content-Type": "application/json",
    }


async def ha_get_json(path: str, *, timeout_s: float = 5.0) -> Any | None:
    """Perform an authenticated GET request against Home Assistant REST API."""
    base_url, token = get_ha_connection()
    if not base_url or not token:
        return None
    url = f"{base_url}{path if path.startswith('/') else '/' + path}"
    try:
        timeout = aiohttp.ClientTimeout(total=timeout_s)
        async with (
            aiohttp.ClientSession(timeout=timeout) as session,
            session.get(url, headers=_ha_headers(token)) as resp,
        ):
            if resp.status != 200:
                log.debug("HA GET %s returned HTTP %s", path, resp.status)
                return None
            return await resp.json(content_type=None)
    except (aiohttp.ClientError, OSError, TimeoutError, ValueError) as exc:
        log.debug("HA GET %s failed: %s", path, exc)
        return None


async def ha_post_json(
    path: str,
    payload: dict[str, Any] | None = None,
    *,
    timeout_s: float = 6.0,
) -> dict[str, Any]:
    """Perform an authenticated POST request against Home Assistant REST API."""
    base_url, token = get_ha_connection()
    if not base_url or not token:
        return {"ok": False, "error": "ha_not_configured"}
    url = f"{base_url}{path if path.startswith('/') else '/' + path}"
    try:
        timeout = aiohttp.ClientTimeout(total=timeout_s)
        async with (
            aiohttp.ClientSession(timeout=timeout) as session,
            session.post(url, headers=_ha_headers(token), json=payload or {}) as resp,
        ):
            raw: Any = None
            try:
                raw = await resp.json(content_type=None)
            except (ValueError, aiohttp.ContentTypeError):
                raw = None
            if 200 <= resp.status < 300:
                return {"ok": True, "status": resp.status, "data": raw}
            return {"ok": False, "status": resp.status, "error": f"ha_http_{resp.status}", "data": raw}
    except (aiohttp.ClientError, OSError, TimeoutError, ValueError) as exc:
        log.debug("HA POST %s failed: %s", path, exc)
        return {"ok": False, "error": str(exc)}


async def ha_get_states() -> list[dict[str, Any]]:
    """Fetch all Home Assistant entity states."""
    data = await ha_get_json("/api/states")
    return [item for item in data if isinstance(item, dict)] if isinstance(data, list) else []


async def ha_get_config() -> dict[str, Any]:
    """Fetch Home Assistant `/api/config` metadata."""
    data = await ha_get_json("/api/config")
    return data if isinstance(data, dict) else {}


async def ha_get_services() -> list[dict[str, Any]]:
    """Fetch Home Assistant `/api/services` domain registry."""
    data = await ha_get_json("/api/services")
    return [item for item in data if isinstance(item, dict)] if isinstance(data, list) else []


async def ha_call_service(
    domain: str,
    service: str,
    data: dict[str, Any] | None = None,
    *,
    return_response: bool = False,
) -> dict[str, Any]:
    """Invoke a Home Assistant service call."""
    suffix = "?return_response" if return_response else ""
    return await ha_post_json(f"/api/services/{domain}/{service}{suffix}", data or {})


def match_person_entity(
    states: list[dict[str, Any]],
    *,
    slug: str = "",
    username: str = "",
    first_name: str = "",
    email: str = "",
    oidc_sub: str = "",
) -> dict[str, Any] | None:
    """Find the best matching `person.<slug>` entity for an authenticated hub user."""
    candidates = {
        slugify_identifier(slug),
        slugify_identifier(username),
        slugify_identifier(first_name),
        slugify_identifier(email.split("@", 1)[0] if email else ""),
    }
    candidates.discard("")
    persons = [s for s in states if str(s.get("entity_id") or "").startswith("person.")]
    if not persons:
        return None
    for person in persons:
        attrs = person.get("attributes") or {}
        if oidc_sub and str(attrs.get("user_id") or "") == oidc_sub:
            return person
    for person in persons:
        eid = str(person.get("entity_id") or "")
        p_slug = slugify_identifier(eid.split(".", 1)[1])
        friendly = slugify_identifier(str((person.get("attributes") or {}).get("friendly_name") or ""))
        if p_slug in candidates or (friendly and friendly in candidates):
            return person
    return persons[0] if len(persons) == 1 else None


async def resolve_ha_user_context(
    user_id: str = "",
    *,
    request: web.Request | None = None,
    oidc_claims: dict[str, Any] | None = None,
    states: list[dict[str, Any]] | None = None,
    ha_config: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Bind the active Hub/OIDC user to their Home Assistant `person.<slug>` and config context."""
    uid = (user_id or (request_user(request) if request is not None else "") or "").strip()
    profile = get_user_profile(uid) if uid else {}
    claims = oidc_claims or {}
    username = str(claims.get("preferred_username") or profile.get("username") or "").strip()
    first_name = str(claims.get("given_name") or claims.get("name") or profile.get("first_name") or "").strip()
    email = str(claims.get("email") or "").strip().lower()
    oidc_sub = str(claims.get("sub") or "").strip()
    slug = (
        slugify_identifier(username)
        or slugify_identifier(first_name)
        or slugify_identifier(email.split("@", 1)[0] if email else "")
        or slugify_identifier(uid)
    )

    cfg = ha_config if ha_config is not None else await ha_get_config()
    entity_states = states if states is not None else await ha_get_states()
    person = match_person_entity(
        entity_states,
        slug=slug,
        username=username,
        first_name=first_name,
        email=email,
        oidc_sub=oidc_sub,
    )
    person_eid = str(person.get("entity_id") or "") if person else ""
    person_slug = person_eid.split(".", 1)[1] if "." in person_eid else slug
    ha_user_id = str(((person or {}).get("attributes") or {}).get("user_id") or oidc_sub)

    return {
        "user_id": uid,
        "slug": person_slug or slug,
        "username": username,
        "first_name": first_name,
        "email": email,
        "oidc_sub": oidc_sub,
        "person_entity": person_eid,
        "ha_user_id": ha_user_id,
        "ha_location_name": str(cfg.get("location_name") or ""),
        "ha_version": str(cfg.get("version") or ""),
    }
