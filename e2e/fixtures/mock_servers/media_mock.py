# SPDX-License-Identifier: GPL-3.0-only
"""Mock Media Hub, Seerr, Music API, Central Account Sync, and recorded YouTube server."""

from __future__ import annotations

import secrets
import time
from typing import Any

from aiohttp import web


def build_media_mock_app(*, oidc_issuer: str = "http://127.0.0.1:18123/oidc") -> web.Application:
    app = web.Application()
    state: dict[str, Any] = {
        "accounts": {},
        "revision": 0,
        "handoff_codes": {},
        "playback": {
            "state": "idle",
            "track": None,
            "position_ms": 0,
            "duration_ms": 0,
            "volume": 0.8,
        },
        "requests": [],
    }

    async def health(_req: web.Request) -> web.Response:
        return web.json_response({"ok": True, "service": "media-hub-mock"})

    async def oidc_config(_req: web.Request) -> web.Response:
        return web.json_response(
            {
                "enabled": True,
                "auth_method": "ha_oidc",
                "force_sso": False,
                "seamless_sso": True,
                "provider_name": "Home Assistant Mock OIDC",
                "issuer_url": oidc_issuer,
                "scopes": "openid profile email groups",
                "authorize_endpoint": "/api/v1/auth/oidc/login",
                "callback_endpoint": "/api/v1/auth/oidc/callback",
                "native_handoff_endpoint": "/api/v1/auth/native-handoff",
                "native_claim_endpoint": "/api/v1/auth/native-claim",
                "accounts_sync_endpoint": "/api/v1/accounts/sync",
            }
        )

    async def oidc_login(_req: web.Request) -> web.Response:
        code = secrets.token_urlsafe(12)
        state["handoff_codes"][code] = {"user_id": "oidc:ha-e2e_user", "display_name": "E2E Test User"}
        return web.json_response({"url": f"{oidc_issuer}/authorize?state={code}", "mock_code": code})

    async def native_claim(req: web.Request) -> web.Response:
        code = req.query.get("code", "")
        user = state["handoff_codes"].pop(code, None)
        if not user and code != "e2e-valid-code":
            return web.json_response({"ok": False, "error": "handoff_expired"}, status=401)
        return web.json_response(
            {
                "ok": True,
                "access_token": "e2e-hub-bearer-token",
                "token": "e2e-hub-bearer-token",
                "next": "/",
                "user": {
                    "user_id": "oidc:ha-e2e_user",
                    "role": "owner",
                    "provider": "oidc",
                    "account_handle": "ha-e2e_user",
                    "display_name": "E2E Test User",
                },
            }
        )

    def _check_auth(req: web.Request) -> bool:
        auth = req.headers.get("Authorization", "")
        return auth == "Bearer e2e-hub-bearer-token" or req.query.get("mock_auth") == "1"

    async def pull_accounts(req: web.Request) -> web.Response:
        if not _check_auth(req):
            return web.json_response({"detail": "Authentication required"}, status=401)
        return web.json_response(
            {
                "user_id": "oidc:ha-e2e_user",
                "revision": state["revision"],
                "synced_at": time.time(),
                "accounts": state["accounts"],
            }
        )

    async def push_accounts(req: web.Request) -> web.Response:
        if not _check_auth(req):
            return web.json_response({"detail": "Authentication required"}, status=401)
        body = await req.json()
        for prov, entry in (body.get("accounts") or {}).items():
            state["revision"] += 1
            state["accounts"][prov] = {
                "provider": prov,
                **entry,
                "revision": state["revision"],
                "updated_at": time.time(),
            }
        return web.json_response(
            {
                "user_id": "oidc:ha-e2e_user",
                "revision": state["revision"],
                "synced_at": time.time(),
                "accounts": state["accounts"],
            }
        )

    async def music_search(req: web.Request) -> web.Response:
        q = req.query.get("q", "test")
        return web.json_response(
            {
                "query": q,
                "items": [
                    {
                        "id": "ytm-track-1",
                        "title": f"{q} - Recorded YT Music Track",
                        "artist": "E2E Artist",
                        "source": "youtube_music",
                        "duration_ms": 180000,
                    },
                    {
                        "id": "jf-track-1",
                        "title": "Test Track",
                        "artist": "Test Artist",
                        "source": "jellyfin",
                        "duration_ms": 120000,
                    },
                ],
            }
        )

    async def radio_stations(_req: web.Request) -> web.Response:
        return web.json_response(
            {
                "stations": [
                    {"id": "radio-1", "name": "E2E Ambient FM", "country": "DE", "stream_url": "http://127.0.0.1/stream"}
                ]
            }
        )

    async def youtube_search(req: web.Request) -> web.Response:
        q = req.query.get("q", "demo")
        return web.json_response(
            {
                "query": q,
                "items": [
                    {
                        "video_id": "e2eVid00001",
                        "title": f"Recorded YouTube Demo ({q})",
                        "channel": "E2E Channel",
                        "duration_s": 120,
                    }
                ],
            }
        )

    async def seerr_request(req: web.Request) -> web.Response:
        body = await req.json()
        item = {"id": len(state["requests"]) + 1, "status": "approved", **body}
        state["requests"].append(item)
        return web.json_response(item, status=201)

    app.router.add_get("/api/health", health)
    app.router.add_get("/api/v1/auth/oidc/config", oidc_config)
    app.router.add_get("/api/v1/auth/oidc/login", oidc_login)
    app.router.add_get("/api/v1/auth/native-claim", native_claim)
    app.router.add_get("/api/v1/accounts/sync", pull_accounts)
    app.router.add_put("/api/v1/accounts/sync", push_accounts)
    app.router.add_post("/api/v1/accounts/sync", push_accounts)
    app.router.add_get("/api/v1/search", music_search)
    app.router.add_get("/api/v1/radio/stations", radio_stations)
    app.router.add_get("/youtube/search", youtube_search)
    app.router.add_post("/api/v1/request", seerr_request)
    return app
