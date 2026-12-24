# SPDX-License-Identifier: GPL-3.0-only
"""Mock HA OIDC Server (ganhammar/hass-oidc-server compatible) with real RS256 JWKS."""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import secrets
import time
from typing import Any
from urllib.parse import urlencode

from aiohttp import web
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import padding, rsa


def _b64u(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).decode("ascii").rstrip("=")


def _int_b64u(val: int) -> str:
    length = (val.bit_length() + 7) // 8 or 1
    return _b64u(val.to_bytes(length, "big"))


class HaOidcFixture:
    """In-memory HA OIDC Provider + minimal HA Core API fixture."""

    def __init__(self, base_url: str, *, test_user: str = "e2e_user") -> None:
        self.base_url = base_url.rstrip("/")
        self.issuer = f"{self.base_url}/oidc"
        self.test_user = test_user
        self._key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        self._kid = "e2e-ha-oidc-key-1"
        self._codes: dict[str, dict[str, Any]] = {}

    def jwks(self) -> dict[str, Any]:
        pub = self._key.public_key().public_numbers()
        return {
            "keys": [
                {
                    "kty": "RSA",
                    "use": "sig",
                    "alg": "RS256",
                    "kid": self._kid,
                    "n": _int_b64u(pub.n),
                    "e": _int_b64u(pub.e),
                }
            ]
        }

    def sign_id_token(self, *, client_id: str, nonce: str = "") -> str:
        now = int(time.time())
        header = {"alg": "RS256", "typ": "JWT", "kid": self._kid}
        payload: dict[str, Any] = {
            "iss": self.issuer,
            "sub": f"ha-{self.test_user}",
            "aud": client_id,
            "iat": now,
            "exp": now + 3600,
            "preferred_username": self.test_user,
            "name": "E2E Test User",
            "email": f"{self.test_user}@example.test",
            "groups": ["admin", "user"],
        }
        if nonce:
            payload["nonce"] = nonce
        h_b64 = _b64u(json.dumps(header, separators=(",", ":")).encode("utf-8"))
        p_b64 = _b64u(json.dumps(payload, separators=(",", ":")).encode("utf-8"))
        signing_input = f"{h_b64}.{p_b64}".encode("ascii")
        sig = self._key.sign(signing_input, padding.PKCS1v15(), hashes.SHA256())
        return f"{h_b64}.{p_b64}.{_b64u(sig)}"

    def build_app(self) -> web.Application:
        app = web.Application()

        async def discovery(_req: web.Request) -> web.Response:
            return web.json_response(
                {
                    "issuer": self.issuer,
                    "authorization_endpoint": f"{self.issuer}/authorize",
                    "token_endpoint": f"{self.issuer}/token",
                    "userinfo_endpoint": f"{self.issuer}/userinfo",
                    "jwks_uri": f"{self.issuer}/jwks",
                    "response_types_supported": ["code"],
                    "code_challenge_methods_supported": ["S256"],
                    "scopes_supported": ["openid", "profile", "email", "groups"],
                    "id_token_signing_alg_values_supported": ["RS256"],
                }
            )

        async def jwks_handler(_req: web.Request) -> web.Response:
            return web.json_response(self.jwks())

        async def authorize(req: web.Request) -> web.StreamResponse:
            redirect_uri = req.query.get("redirect_uri", "")
            state = req.query.get("state", "")
            client_id = req.query.get("client_id", "smarthome-launcher-e2e")
            nonce = req.query.get("nonce", "")
            challenge = req.query.get("code_challenge", "")
            code = secrets.token_urlsafe(16)
            self._codes[code] = {
                "client_id": client_id,
                "nonce": nonce,
                "code_challenge": challenge,
                "redirect_uri": redirect_uri,
            }
            if redirect_uri:
                sep = "&" if "?" in redirect_uri else "?"
                qs = urlencode({"code": code, "state": state, "iss": self.issuer})
                raise web.HTTPFound(f"{redirect_uri}{sep}{qs}")
            return web.json_response({"code": code, "state": state, "iss": self.issuer})

        async def token(req: web.Request) -> web.Response:
            data = await req.post()
            code = str(data.get("code") or "")
            verifier = str(data.get("code_verifier") or "")
            entry = self._codes.pop(code, None)
            if not entry:
                return web.json_response({"error": "invalid_grant"}, status=400)
            if entry["code_challenge"] and verifier:
                calc = _b64u(hashlib.sha256(verifier.encode("ascii")).digest())
                if calc != entry["code_challenge"]:
                    return web.json_response({"error": "invalid_grant"}, status=400)
            id_tok = self.sign_id_token(client_id=entry["client_id"], nonce=entry["nonce"])
            return web.json_response(
                {
                    "token_type": "Bearer",
                    "access_token": f"ha-e2e-access-{secrets.token_hex(8)}",
                    "id_token": id_tok,
                    "expires_in": 3600,
                }
            )

        async def userinfo(_req: web.Request) -> web.Response:
            return web.json_response(
                {
                    "sub": f"ha-{self.test_user}",
                    "preferred_username": self.test_user,
                    "name": "E2E Test User",
                    "email": f"{self.test_user}@example.test",
                    "groups": ["admin", "user"],
                }
            )

        async def ha_api_root(_req: web.Request) -> web.Response:
            return web.json_response({"message": "API running."})

        async def ha_states(_req: web.Request) -> web.Response:
            return web.json_response(
                [
                    {"entity_id": "light.living_room", "state": "on", "attributes": {"friendly_name": "Living Room"}},
                    {"entity_id": "media_player.tv", "state": "idle", "attributes": {"friendly_name": "Living Room TV"}},
                ]
            )

        app.router.add_get("/oidc/.well-known/openid-configuration", discovery)
        app.router.add_get("/.well-known/oauth-authorization-server/oidc", discovery)
        app.router.add_get("/oidc/jwks", jwks_handler)
        app.router.add_get("/oidc/authorize", authorize)
        app.router.add_post("/oidc/token", token)
        app.router.add_get("/oidc/userinfo", userinfo)
        app.router.add_get("/api/", ha_api_root)
        app.router.add_get("/api/states", ha_states)
        return app


def main() -> None:
    parser = argparse.ArgumentParser(description="Run HA OIDC E2E mock server")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=18123)
    args = parser.parse_args()
    fixture = HaOidcFixture(f"http://{args.host}:{args.port}")
    web.run_app(fixture.build_app(), host=args.host, port=args.port, print=None)


if __name__ == "__main__":
    main()
