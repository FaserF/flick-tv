# SPDX-License-Identifier: GPL-3.0-only
"""SSRF-guarded video streaming proxy, synthetic DASH MPD generator, and preview metadata helpers."""

from __future__ import annotations

import asyncio
import ipaddress
import os
import socket
import time
from collections import OrderedDict
from collections.abc import Iterable
from typing import Any
from urllib.parse import quote, urljoin, urlparse
from xml.sax.saxutils import quoteattr

import httpx
from fastapi import HTTPException, Request
from fastapi.responses import StreamingResponse

_MAX_REDIRECTS = 5
_MAX_VIDEO_PROXY_BYTES = int(os.getenv("VIDEO_PROXY_MAX_BYTES", str(2 * 1024 * 1024 * 1024)))

DEFAULT_VIDEO_PROXY_ALLOWED_SUFFIXES: tuple[str, ...] = (
    "googlevideo.com",
    "ggpht.com",
    "ytimg.com",
    "youtube.com",
    "youtu.be",
    "youtube-nocookie.com",
    "gvt1.com",
)

_SIGNED_URLS_MAX = 512
_SIGNED_URLS_TTL_S = 21600.0
_SIGNED_URL_ALLOWLIST: OrderedDict[str, tuple[float, dict[str, str]]] = OrderedDict()


def register_resolved_video_url(url: str, headers: dict[str, str] | None = None) -> None:
    """Register a server-resolved stream URL and optional upstream headers in a bounded allowlist."""
    clean_url = url.strip()
    if not clean_url.startswith(("http://", "https://")):
        return
    clean_hdrs = {str(k): str(v) for k, v in (headers or {}).items() if k and v is not None}
    _SIGNED_URL_ALLOWLIST[clean_url] = (time.monotonic() + _SIGNED_URLS_TTL_S, clean_hdrs)
    _SIGNED_URL_ALLOWLIST.move_to_end(clean_url)
    while len(_SIGNED_URL_ALLOWLIST) > _SIGNED_URLS_MAX:
        _SIGNED_URL_ALLOWLIST.popitem(last=False)


def get_registered_video_headers(url: str) -> dict[str, str]:
    """Return cached upstream headers if ``url`` is registered and unexpired."""
    entry = _SIGNED_URL_ALLOWLIST.get(url.strip())
    if not entry:
        return {}
    exp, hdrs = entry
    if time.monotonic() >= exp:
        _SIGNED_URL_ALLOWLIST.pop(url.strip(), None)
        return {}
    return dict(hdrs)


def _is_registered_url(url: str) -> bool:
    entry = _SIGNED_URL_ALLOWLIST.get(url.strip())
    if not entry:
        return False
    exp, _ = entry
    if time.monotonic() >= exp:
        _SIGNED_URL_ALLOWLIST.pop(url.strip(), None)
        return False
    return True


def _extra_allowed_hosts(extra_hosts: Iterable[str] | None = None) -> set[str]:
    hosts: set[str] = set()
    env_raw = os.getenv("VIDEO_PROXY_ALLOWED_HOSTS", "")
    for item in env_raw.split(","):
        cleaned = item.strip().lower().rstrip(".")
        if cleaned:
            hosts.add(cleaned)
    if extra_hosts:
        for item in extra_hosts:
            cleaned = str(item or "").strip().lower().rstrip(".")
            if cleaned:
                hosts.add(cleaned)
    return hosts


def is_allowed_video_proxy_url(raw_url: str, *, extra_hosts: Iterable[str] | None = None) -> bool:
    """Return True only when ``raw_url`` targets an allowed media CDN or registered stream URL."""
    clean = raw_url.strip()
    if not clean:
        return False
    parsed = urlparse(clean)
    host = (parsed.hostname or "").lower().rstrip(".")
    if parsed.scheme not in ("http", "https") or not host:
        return False
    if parsed.username or parsed.password:
        return False
    if host in ("localhost", "localhost.localdomain") or host.endswith((".local", ".internal")):
        return False
    try:
        ip = ipaddress.ip_address(host.strip("[]"))
        # Never allow literal private, loopback, link-local, multicast, or reserved IPs.
        if ip.is_private or ip.is_loopback or ip.is_link_local or ip.is_reserved or ip.is_multicast:
            return False
        # Require explicit registration or allowlist entry for any literal IP.
        return _is_registered_url(clean) or host in _extra_allowed_hosts(extra_hosts)
    except ValueError:
        pass

    if _is_registered_url(clean):
        return True
    allowed = list(DEFAULT_VIDEO_PROXY_ALLOWED_SUFFIXES) + list(_extra_allowed_hosts(extra_hosts))
    return any(host == suffix or host.endswith(f".{suffix}") for suffix in allowed if suffix)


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


def _resolves_to_public_ip(host: str) -> bool:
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


async def proxy_video_stream(
    url: str,
    request: Request,
    *,
    extra_hosts: Iterable[str] | None = None,
) -> StreamingResponse:
    """Range-aware streaming proxy for allowlisted media CDN URLs with DNS SSRF & redirect checks."""
    if not is_allowed_video_proxy_url(url, extra_hosts=extra_hosts):
        raise HTTPException(status_code=403, detail="Video proxy target URL is not in the allowed CDN list")
    initial_host = (urlparse(url.strip()).hostname or "").lower().rstrip(".")
    if not await asyncio.to_thread(_resolves_to_public_ip, initial_host):
        raise HTTPException(status_code=403, detail="Blocked video proxy target resolving to non-public IP")

    fwd_headers: dict[str, str] = {"User-Agent": "SmartHomeLauncher-MediaHub/1.0"}
    fwd_headers.update(get_registered_video_headers(url))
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
                if not is_allowed_video_proxy_url(next_url, extra_hosts=extra_hosts):
                    await client.aclose()
                    raise HTTPException(status_code=403, detail="Blocked redirect outside allowed CDN list")
                next_host = (urlparse(next_url).hostname or "").lower().rstrip(".")
                if not await asyncio.to_thread(_resolves_to_public_ip, next_host):
                    await client.aclose()
                    raise HTTPException(status_code=403, detail="Blocked redirect resolving to non-public IP")
                current_url = next_url
                continue
            break
        if upstream is None:
            await client.aclose()
            raise HTTPException(status_code=502, detail="Too many upstream video redirects")
    except httpx.HTTPError as exc:
        if upstream is not None:
            await upstream.aclose()
        await client.aclose()
        raise HTTPException(status_code=502, detail=f"Upstream video stream error: {exc}") from exc

    resp_headers: dict[str, str] = {}
    for hdr in ("content-type", "content-length", "content-range", "accept-ranges", "cache-control"):
        val = upstream.headers.get(hdr)
        if val:
            resp_headers[hdr] = val
    resp_headers.setdefault("accept-ranges", "bytes")
    resp_headers["access-control-expose-headers"] = "Content-Range, Accept-Ranges, Content-Length"

    async def _iter_chunks():
        total = 0
        try:
            async for chunk in upstream.aiter_bytes(chunk_size=65536):
                total += len(chunk)
                if total > _MAX_VIDEO_PROXY_BYTES:
                    break
                yield chunk
        finally:
            await upstream.aclose()
            await client.aclose()

    return StreamingResponse(
        _iter_chunks(),
        status_code=upstream.status_code,
        headers=resp_headers,
        media_type=upstream.headers.get("content-type") or "application/octet-stream",
    )


def _format_iso_duration(duration_ms: int) -> str:
    total_s = max(1.0, duration_ms / 1000.0) if duration_ms > 0 else 60.0
    hours = int(total_s // 3600)
    minutes = int((total_s % 3600) // 60)
    seconds = total_s % 60
    return f"PT{hours}H{minutes}M{seconds:.3f}S"


def _normalize_codec(raw_codec: str, *, is_audio: bool) -> str:
    c = raw_codec.strip()
    if c and c != "none":
        return c
    return "opus" if is_audio else "avc1.42E01E"


def _proxy_ref(raw_url: str, headers: dict[str, str] | None = None) -> str:
    register_resolved_video_url(raw_url, headers)
    return f"/api/v1/video/proxy?url={quote(raw_url, safe='')}"


def build_synthetic_dash_mpd(
    video_id: str,
    *,
    formats: list[dict[str, Any]],
    audio_tracks: list[dict[str, Any]],
    duration_ms: int = 0,
    headers: dict[str, str] | None = None,
    use_proxy: bool = True,
) -> str:
    """Build a synthetic MPEG-DASH MPD XML manifest referencing proxied adaptive video/audio streams."""
    iso_dur = _format_iso_duration(duration_ms)
    video_reps: list[str] = []
    audio_reps: list[str] = []
    seen_ids: set[str] = set()

    for idx, fmt in enumerate(formats):
        if not isinstance(fmt, dict):
            continue
        url = str(fmt.get("url") or "").strip()
        if not url.startswith(("http://", "https://")):
            continue
        is_audio = bool(fmt.get("is_audio_only", False))
        if is_audio:
            continue
        if fmt.get("is_muxed") and video_reps:
            continue
        rep_id = str(fmt.get("format_id") or f"v{idx}")
        if rep_id in seen_ids:
            rep_id = f"{rep_id}_{idx}"
        seen_ids.add(rep_id)
        width = max(0, int(fmt.get("width") or 0))
        height = max(0, int(fmt.get("height") or 0))
        tbr_bps = max(128_000, round(float(fmt.get("tbr") or 0.0) * 1000))
        mime = str(fmt.get("mime_type") or "video/mp4").split(";")[0]
        if mime.startswith("application/"):
            continue
        codecs = _normalize_codec(str(fmt.get("vcodec") or ""), is_audio=False)
        fps = float(fmt.get("fps") or 0.0)
        fps_attr = f' frameRate={quoteattr(str(round(fps)))}' if fps > 0 else ""
        dim_attrs = f' width={quoteattr(str(width))} height={quoteattr(str(height))}' if width and height else ""
        base_url = _proxy_ref(url, headers) if use_proxy else url
        video_reps.append(
            f'      <Representation id={quoteattr(rep_id)} mimeType={quoteattr(mime)} '
            f'codecs={quoteattr(codecs)} bandwidth={quoteattr(str(tbr_bps))}{dim_attrs}{fps_attr}>\n'
            f"        <BaseURL>{_xml_escape_text(base_url)}</BaseURL>\n"
            f"      </Representation>"
        )

    for idx, track in enumerate(audio_tracks):
        if not isinstance(track, dict):
            continue
        url = str(track.get("url") or "").strip()
        if not url.startswith(("http://", "https://")):
            continue
        rep_id = str(track.get("format_id") or f"a{idx}")
        if rep_id in seen_ids:
            rep_id = f"{rep_id}_{idx}"
        seen_ids.add(rep_id)
        mime = str(track.get("mime_type") or "audio/mp4").split(";")[0]
        kbps = max(64, int(track.get("bitrate_kbps") or 128))
        bps = kbps * 1000
        codecs = "opus" if "webm" in mime else "mp4a.40.2"
        base_url = _proxy_ref(url, headers) if use_proxy else url
        audio_reps.append(
            f'      <Representation id={quoteattr(rep_id)} mimeType={quoteattr(mime)} '
            f'codecs={quoteattr(codecs)} bandwidth={quoteattr(str(bps))}>\n'
            f"        <BaseURL>{_xml_escape_text(base_url)}</BaseURL>\n"
            f"      </Representation>"
        )

    adaptation_sets: list[str] = []
    if video_reps:
        adaptation_sets.append(
            '    <AdaptationSet id="0" contentType="video" segmentAlignment="true">\n'
            + "\n".join(video_reps)
            + "\n    </AdaptationSet>"
        )
    if audio_reps:
        adaptation_sets.append(
            '    <AdaptationSet id="1" contentType="audio" segmentAlignment="true">\n'
            + "\n".join(audio_reps)
            + "\n    </AdaptationSet>"
        )

    return (
        '<?xml version="1.0" encoding="UTF-8"?>\n'
        f'<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" '
        f'mediaPresentationDuration={quoteattr(iso_dur)} minBufferTime="PT2S" '
        f'profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" id={quoteattr(video_id)}>\n'
        f'  <Period id="0" duration={quoteattr(iso_dur)}>\n'
        + ("\n".join(adaptation_sets) if adaptation_sets else "")
        + "\n  </Period>\n</MPD>\n"
    )


def _xml_escape_text(value: str) -> str:
    return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


def build_preview_metadata(
    video_id: str,
    *,
    title: str = "",
    channel_name: str = "",
    duration_ms: int = 0,
    stream_url: str = "",
    formats: list[dict[str, Any]] | None = None,
    sponsor_segments: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    """Build storyboard & short-preview metadata for hover/tile previews."""
    storyboard_thumbnails = [
        f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg",
        f"https://i.ytimg.com/vi/{video_id}/hq1.jpg",
        f"https://i.ytimg.com/vi/{video_id}/hq2.jpg",
        f"https://i.ytimg.com/vi/{video_id}/hq3.jpg",
    ]
    preview_url = ""
    if formats:
        low_muxed = [
            f
            for f in formats
            if isinstance(f, dict)
            and f.get("is_muxed")
            and str(f.get("url") or "").startswith(("http://", "https://"))
        ]
        if low_muxed:
            low_muxed.sort(key=lambda f: int(f.get("height") or 9999))
            preview_url = _proxy_ref(str(low_muxed[0]["url"]))
    if not preview_url and stream_url.startswith(("http://", "https://")):
        preview_url = _proxy_ref(stream_url)
    return {
        "video_id": video_id,
        "title": title,
        "channel_name": channel_name,
        "duration_ms": max(0, duration_ms),
        "preview_available": bool(preview_url or storyboard_thumbnails),
        "preview_stream_url": preview_url,
        "manifest_url": f"/api/v1/video/manifest/{video_id}.mpd",
        "thumbnail_url": storyboard_thumbnails[0],
        "storyboard": {
            "interval_sec": max(5, round((duration_ms / 1000.0) / 4)) if duration_ms > 0 else 10,
            "frames": storyboard_thumbnails,
        },
        "sponsor_segments": list(sponsor_segments or []),
    }
