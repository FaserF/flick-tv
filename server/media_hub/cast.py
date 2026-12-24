# SPDX-License-Identifier: GPL-3.0-only
"""Hybrid LAN (Chromecast/DLNA/AirPlay/HA) and On-the-Go signed stream / CAF v3 controller."""

from __future__ import annotations

import logging
import secrets
import socket
import time
from typing import Any
from urllib.parse import urlparse

from .auth import AuthManager

logger = logging.getLogger("media_hub.cast")

DLNA_STREAM_HEADERS: dict[str, str] = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers": "Range, Content-Type, Authorization",
    "Access-Control-Expose-Headers": "Content-Range, Content-Length, Accept-Ranges, Content-Features.dlna.org",
    "Content-Features.dlna.org": "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000",
    "transferMode.dlna.org": "Streaming",
    "Accept-Ranges": "bytes",
}

_NON_ROUTABLE_PREFIXES = ("127.", "172.30.", "0.", "169.254.")


def is_routable_lan_or_public_host(host: str) -> bool:
    """Reject loopback and internal HA Supervisor Docker hosts (127.*, 172.30.*)."""
    h = (host or "").strip().lower().strip("[]")
    if not h or h in ("localhost", "localhost.localdomain", "::1"):
        return False
    return not h.startswith(_NON_ROUTABLE_PREFIXES)


def detect_lan_ipv4() -> str:
    """Determine the primary routable LAN IPv4 address without sending packets."""
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        sock.connect(("192.0.2.1", 80))
        ip = str(sock.getsockname()[0])
        if is_routable_lan_or_public_host(ip):
            return ip
    except OSError as exc:
        logger.debug("LAN IPv4 probe failed: %s", exc)
    finally:
        sock.close()
    return ""


class HybridCastManager:
    """Mints HMAC-signed stream URLs and single-use CAF v3 receiver session tokens."""

    def __init__(self, auth: AuthManager, public_url: str = "", port: int = 8198) -> None:
        self.auth = auth
        self.public_url = public_url.rstrip("/")
        self.port = port
        self._receiver_sessions: dict[str, dict[str, Any]] = {}

    def resolve_external_base_url(self, base_url: str = "") -> str:
        """Resolve a routable LAN IPv4 or configured public HTTPS base URL for remote devices."""
        if self.public_url:
            parsed = urlparse(self.public_url)
            if parsed.scheme in ("http", "https") and is_routable_lan_or_public_host(parsed.hostname or ""):
                return self.public_url
        candidate = base_url.strip().rstrip("/")
        if candidate:
            parsed = urlparse(candidate)
            if parsed.scheme in ("http", "https") and is_routable_lan_or_public_host(parsed.hostname or ""):
                return candidate
        lan_ip = detect_lan_ipv4()
        if lan_ip:
            return f"http://{lan_ip}:{self.port}"
        return ""

    def create_signed_stream_url(
        self,
        *,
        user_id: str,
        track_url: str,
        base_url: str = "",
        ttl_seconds: int = 14400,
        mime_type: str = "",
        source_kind: str = "generic",
    ) -> dict[str, Any]:
        """Create a short-lived HMAC-signed stream URL guaranteed free of 127.0.0.1 / 172.30.*."""
        token = self.auth.sign_payload(
            {
                "kind": "cast_stream",
                "user_id": user_id,
                "url": track_url,
                "mime_type": mime_type,
                "source_kind": source_kind,
            },
            ttl_seconds=ttl_seconds,
        )
        root = self.resolve_external_base_url(base_url)
        stream_url = f"{root}/api/v1/cast/stream/{token}" if root else f"/api/v1/cast/stream/{token}"
        return {
            "token": token,
            "stream_url": stream_url,
            "expires_in_seconds": ttl_seconds,
            "airplay_compatible": True,
            "dlna_compatible": True,
            "cast_web_sdk_compatible": True,
        }

    def verify_stream_token(self, token: str) -> dict[str, Any] | None:
        data = self.auth.verify_token(token)
        if not data or data.get("kind") != "cast_stream":
            return None
        return data

    def create_receiver_session_token(
        self,
        payload: dict[str, Any],
        *,
        user_id: str,
        ttl_seconds: int = 120,
    ) -> dict[str, Any]:
        """Mint a single-use short-lived token for the custom CAF v3 Web Receiver."""
        now = time.time()
        self._prune_receiver_sessions(now)
        jti = secrets.token_urlsafe(12)
        token = self.auth.sign_payload(
            {"kind": "caf_receiver_session", "jti": jti, "user_id": user_id},
            ttl_seconds=ttl_seconds,
        )
        self._receiver_sessions[jti] = {
            "payload": dict(payload),
            "user_id": user_id,
            "expires_at": now + ttl_seconds,
        }
        return {"token": token, "expires_in_seconds": ttl_seconds, "jti": jti}

    def consume_receiver_session_token(self, token: str) -> dict[str, Any] | None:
        """Verify and consume a single-use CAF v3 receiver session token."""
        self._prune_receiver_sessions()
        claims = self.auth.verify_token(token)
        if not claims or claims.get("kind") != "caf_receiver_session":
            return None
        jti = str(claims.get("jti") or "")
        if not jti:
            return None
        rec = self._receiver_sessions.pop(jti, None)
        if rec is None or time.time() >= float(rec.get("expires_at") or 0):
            return None
        return {"user_id": rec["user_id"], "payload": rec["payload"]}

    def _prune_receiver_sessions(self, now: float | None = None) -> None:
        ts = now if now is not None else time.time()
        expired = [k for k, v in self._receiver_sessions.items() if ts >= float(v.get("expires_at") or 0)]
        for k in expired:
            self._receiver_sessions.pop(k, None)


async def proxy_signed_cast_stream(state: Any, token: str, request: Any) -> Any:
    """Serve Range-capable, CORS/DLNA-headered proxy stream for HMAC-signed cast tokens."""
    import httpx
    from fastapi import HTTPException, Response
    from fastapi.responses import StreamingResponse

    if request.method == "OPTIONS":
        return Response(status_code=204, headers=DLNA_STREAM_HEADERS)
    claims = state.cast.verify_stream_token(token)
    if not claims:
        raise HTTPException(status_code=403, detail="Invalid or expired cast stream token")
    target_url = str(claims.get("url") or "")
    if not target_url:
        raise HTTPException(status_code=404, detail="Stream URL missing")
    upstream_headers: dict[str, str] = {}
    range_hdr = request.headers.get("range")
    if range_hdr:
        upstream_headers["Range"] = range_hdr
    if str(claims.get("source_kind") or "generic") in ("jellyfin", "emby"):
        jf_key = str((getattr(state, "options", {}) or {}).get("jellyfin_api_key") or "").strip()
        if jf_key:
            upstream_headers["X-Emby-Token"] = jf_key

    default_mime = str(claims.get("mime_type") or "audio/mpeg")
    if request.method == "HEAD":
        try:
            async with httpx.AsyncClient(timeout=15.0, follow_redirects=True) as client:
                probe = await client.head(target_url, headers=upstream_headers)
            hdrs = dict(DLNA_STREAM_HEADERS)
            for hk in ("content-length", "content-range", "etag", "last-modified"):
                if hk in probe.headers:
                    hdrs[hk] = probe.headers[hk]
            return Response(status_code=probe.status_code, media_type=probe.headers.get("content-type", default_mime), headers=hdrs)
        except httpx.HTTPError as exc:
            raise HTTPException(status_code=502, detail=f"Stream upstream error: {exc}") from exc

    client = httpx.AsyncClient(timeout=60.0, follow_redirects=True)
    try:
        req_up = client.build_request("GET", target_url, headers=upstream_headers)
        resp_up = await client.send(req_up, stream=True)
    except httpx.HTTPError as exc:
        await client.aclose()
        raise HTTPException(status_code=502, detail=f"Stream upstream error: {exc}") from exc

    hdrs = dict(DLNA_STREAM_HEADERS)
    for hk in ("content-length", "content-range", "etag", "last-modified"):
        if hk in resp_up.headers:
            hdrs[hk] = resp_up.headers[hk]
    media_type = resp_up.headers.get("content-type") or default_mime
    if resp_up.status_code not in (200, 206):
        await resp_up.aclose()
        await client.aclose()
        raise HTTPException(status_code=502, detail=f"Upstream returned HTTP {resp_up.status_code}")

    async def _body() -> Any:
        try:
            async for chunk in resp_up.aiter_bytes(chunk_size=65536):
                yield chunk
        finally:
            await resp_up.aclose()
            await client.aclose()

    return StreamingResponse(_body(), status_code=resp_up.status_code, media_type=media_type, headers=hdrs)
