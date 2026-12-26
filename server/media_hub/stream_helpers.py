# SPDX-License-Identifier: GPL-3.0-only
"""Stream SSRF guard, Range/HLS proxy helpers, header cache, and bitrate parsing."""

from __future__ import annotations

import asyncio
import contextlib
import ipaddress
import os
import socket
import time
from collections import OrderedDict
from typing import Any
from urllib.parse import urljoin, urlparse

import httpx
from fastapi import HTTPException, Request
from fastapi.responses import StreamingResponse

_HEADER_CACHE_MAX = 200
_HEADER_CACHE_TTL_S = 1800.0
_MAX_REDIRECTS = 5
_MAX_PROXY_BYTES = int(os.getenv("STREAM_PROXY_MAX_BYTES", str(512 * 1024 * 1024)))
_STREAM_HEADER_CACHE: OrderedDict[str, tuple[float, dict[str, str]]] = OrderedDict()


def is_hls_url(raw_url: str) -> bool:
    parsed = urlparse(raw_url.strip())
    low_path = parsed.path.lower()
    low_q = parsed.query.lower()
    return ".m3u8" in low_path or "playlist.m3u8" in low_path or "format=hls" in low_q or "m3u8" in low_q


def cache_stream_headers(url: str, headers: dict[str, Any] | None) -> None:
    if not url or not headers or not isinstance(headers, dict):
        return
    clean = {str(k): str(v) for k, v in headers.items() if k and v is not None}
    if not clean:
        return
    _STREAM_HEADER_CACHE[url] = (time.monotonic(), clean)
    _STREAM_HEADER_CACHE.move_to_end(url)
    while len(_STREAM_HEADER_CACHE) > _HEADER_CACHE_MAX:
        _STREAM_HEADER_CACHE.popitem(last=False)


def get_cached_stream_headers(url: str) -> dict[str, str]:
    entry = _STREAM_HEADER_CACHE.get(url)
    if not entry:
        return {}
    ts, hdrs = entry
    if time.monotonic() - ts > _HEADER_CACHE_TTL_S:
        _STREAM_HEADER_CACHE.pop(url, None)
        return {}
    return dict(hdrs)


def _is_blocked_ip(ip: ipaddress.IPv4Address | ipaddress.IPv6Address) -> bool:
    if isinstance(ip, ipaddress.IPv6Address) and ip.ipv4_mapped is not None:
        ip = ip.ipv4_mapped
    return (
        ip.is_private
        or ip.is_loopback
        or ip.is_link_local
        or ip.is_reserved
        or ip.is_multicast
        or ip.is_unspecified
    )


def _check_resolved_host(host: str) -> bool:
    try:
        ip = ipaddress.ip_address(host.strip("[]"))
        return not _is_blocked_ip(ip)
    except ValueError:
        pass
    try:
        infos = socket.getaddrinfo(host, None, type=socket.SOCK_STREAM)
    except OSError:
        return False
    if not infos:
        return False
    for info in infos:
        raw_ip = str(info[4][0]).split("%")[0]
        try:
            ip = ipaddress.ip_address(raw_ip)
        except ValueError:
            return False
        if _is_blocked_ip(ip):
            return False
    return True


def is_safe_public_url(raw_url: str, *, resolve_dns: bool = False) -> bool:
    parsed = urlparse(raw_url.strip())
    host = (parsed.hostname or "").lower().rstrip(".")
    if parsed.scheme not in ("http", "https") or not host:
        return False
    if parsed.username or parsed.password:
        return False
    if host in ("localhost", "localhost.localdomain") or host.endswith((".local", ".internal")):
        return False
    try:
        ip = ipaddress.ip_address(host.strip("[]"))
        return not _is_blocked_ip(ip)
    except ValueError:
        if resolve_dns:
            return _check_resolved_host(host)
        return True


async def assert_safe_public_url(raw_url: str) -> bool:
    return await asyncio.to_thread(is_safe_public_url, raw_url, resolve_dns=True)


def parse_bitrate_choice(bitrate: str = "", quality: str = "", quality_kbps: int = 0) -> tuple[bool, str]:
    raw = (bitrate or quality or (str(quality_kbps) if quality_kbps else "")).strip().lower()
    if not raw or raw in ("auto", "flac", "lossless", "hi-res", "hires"):
        return True, "320"
    digits = "".join(ch for ch in raw if ch.isdigit())
    kbps = int(digits) if digits else 320
    if kbps >= 1000:
        return True, "320"
    if kbps <= 128:
        return False, "96"
    if kbps <= 192:
        return False, "160"
    return False, "320"


async def transcode_hls_stream(url: str, headers: dict[str, str]) -> StreamingResponse:
    """Transcode HLS (.m3u8) audio streams via ffmpeg into universal MP3 for WebView/TV/Chromecast."""
    cmd = ["ffmpeg", "-hide_banner", "-loglevel", "error"]
    if headers:
        header_blob = "".join(f"{k}: {v}\r\n" for k, v in headers.items())
        cmd.extend(["-headers", header_blob])
    cmd.extend(
        [
            "-protocol_whitelist",
            "file,http,https,tcp,tls,crypto",
            "-reconnect",
            "1",
            "-reconnect_streamed",
            "1",
            "-reconnect_delay_max",
            "5",
            "-i",
            url,
            "-vn",
            "-c:a",
            "libmp3lame",
            "-b:a",
            "192k",
            "-f",
            "mp3",
            "pipe:1",
        ]
    )
    try:
        proc = await asyncio.create_subprocess_exec(
            *cmd,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.DEVNULL,
        )
    except OSError as exc:
        raise HTTPException(status_code=503, detail=f"ffmpeg unavailable for HLS transcoding: {exc}") from exc

    async def _iter_mp3():
        assert proc.stdout is not None
        total = 0
        try:
            while True:
                chunk = await proc.stdout.read(65536)
                if not chunk:
                    break
                total += len(chunk)
                if total > _MAX_PROXY_BYTES:
                    break
                yield chunk
        finally:
            if proc.returncode is None:
                with contextlib.suppress(ProcessLookupError):
                    proc.terminate()
                try:
                    await asyncio.wait_for(proc.wait(), timeout=2.0)
                except TimeoutError:
                    with contextlib.suppress(ProcessLookupError):
                        proc.kill()
                    await proc.wait()

    return StreamingResponse(
        _iter_mp3(),
        media_type="audio/mpeg",
        headers={"cache-control": "no-store", "accept-ranges": "none"},
    )


async def proxy_upstream_stream(url: str, request: Request) -> StreamingResponse:
    """Range-aware upstream audio proxy with DNS-resolving SSRF guard, safe redirects, and byte cap."""
    if not await assert_safe_public_url(url):
        raise HTTPException(status_code=400, detail="Forbidden or invalid stream URL")
    fwd_headers: dict[str, str] = {"User-Agent": "SmartHomeLauncher-MediaHub/1.0"}
    fwd_headers.update(get_cached_stream_headers(url))
    if is_hls_url(url):
        return await transcode_hls_stream(url, fwd_headers)
    range_hdr = request.headers.get("range")
    if range_hdr:
        fwd_headers["Range"] = range_hdr
    client = httpx.AsyncClient(timeout=30.0, follow_redirects=False)
    current_url = url
    upstream: httpx.Response | None = None
    try:
        for _ in range(_MAX_REDIRECTS + 1):
            req = client.build_request("GET", current_url, headers=fwd_headers)
            upstream = await client.send(req, stream=True)
            if upstream.status_code in (301, 302, 303, 307, 308):
                loc = upstream.headers.get("location", "").strip()
                await upstream.aclose()
                upstream = None
                if not loc:
                    await client.aclose()
                    raise HTTPException(status_code=502, detail="Upstream redirect missing Location header")
                next_url = urljoin(current_url, loc)
                if not await assert_safe_public_url(next_url):
                    await client.aclose()
                    raise HTTPException(status_code=403, detail="Blocked unsafe upstream redirect")
                current_url = next_url
                continue
            break
        if upstream is None:
            await client.aclose()
            raise HTTPException(status_code=502, detail="Too many upstream redirects")
    except httpx.HTTPError as exc:
        if upstream is not None:
            await upstream.aclose()
        await client.aclose()
        raise HTTPException(status_code=502, detail=f"Upstream stream error: {exc}") from exc
    ctype = upstream.headers.get("content-type", "")
    if "mpegurl" in ctype.lower():
        await upstream.aclose()
        await client.aclose()
        return await transcode_hls_stream(current_url, fwd_headers)
    resp_headers: dict[str, str] = {}
    for h in ("content-type", "content-length", "content-range", "accept-ranges", "cache-control"):
        val = upstream.headers.get(h)
        if val:
            resp_headers[h] = val
    resp_headers.setdefault("accept-ranges", "bytes")

    async def _iter_bytes():
        total = 0
        try:
            async for chunk in upstream.aiter_bytes(chunk_size=65536):
                total += len(chunk)
                if total > _MAX_PROXY_BYTES:
                    break
                yield chunk
        finally:
            await upstream.aclose()
            await client.aclose()

    return StreamingResponse(
        _iter_bytes(),
        status_code=upstream.status_code,
        headers=resp_headers,
        media_type=ctype or "audio/mpeg",
    )
