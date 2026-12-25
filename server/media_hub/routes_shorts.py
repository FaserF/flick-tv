# SPDX-License-Identifier: GPL-3.0-only
"""HA/Oracle Server Add-on companion resolver routes for Shorts (YouTube, Instagram Reels, TikTok).

Uses async `yt-dlp` when available to extract direct media stream URLs and metadata.
Never attempts CAPTCHA or anti-bot bypasses: when upstream demands login/challenge,
cleanly returns `playback_mode = "auth_required"`.
"""

from __future__ import annotations

import asyncio
import ipaddress
import json
import logging
import re
from typing import Any
from urllib.parse import urlparse

from fastapi import APIRouter, Depends, HTTPException, Query, Request
from fastapi.responses import Response

from .video_proxy_helpers import proxy_video_stream
from .video_ytdlp_resolver import is_ytdlp_available

_LOGGER = logging.getLogger("media_hub.routes_shorts")
_ALLOWED_SHORT_HOSTS = (
    "youtube.com",
    "m.youtube.com",
    "youtu.be",
    "instagram.com",
    "m.instagram.com",
    "tiktok.com",
    "m.tiktok.com",
    "vm.tiktok.com",
    "vt.tiktok.com",
)
_ALLOWED_MEDIA_CDN_SUFFIXES = (
    ".googlevideo.com",
    ".cdninstagram.com",
    ".fbcdn.net",
    ".tiktokcdn.com",
    ".tiktokcdn-eu.com",
    ".tiktokcdn-us.com",
    ".tiktokv.com",
    ".byteoversea.com",
)
_AUTH_HINT_RE = re.compile(r"(login|sign in|cookies|captcha|challenge|private|age-restricted)", re.IGNORECASE)
_HASHTAG_RE = re.compile(r"#([\w\d_äöüÄÖÜß]{2,40})")


def _is_supported_short_url(raw_url: str) -> bool:
    try:
        parsed = urlparse(raw_url.strip())
    except ValueError:
        return False
    if parsed.scheme.lower() not in ("http", "https"):
        return False
    host = (parsed.hostname or "").strip().lower().removeprefix("www.")
    return host in _ALLOWED_SHORT_HOSTS


def _is_allowed_short_cdn_url(raw_url: str) -> bool:
    try:
        parsed = urlparse(raw_url.strip())
    except ValueError:
        return False
    if parsed.scheme.lower() != "https" or not parsed.netloc or parsed.username or parsed.password:
        return False
    host = (parsed.hostname or "").strip().lower().rstrip(".")
    if not host or host == "localhost" or host.endswith(".local"):
        return False
    try:
        ipaddress.ip_address(host)
        return False
    except ValueError:
        pass
    return any(host.endswith(suffix) for suffix in _ALLOWED_MEDIA_CDN_SUFFIXES)


def _extract_hashtags(info: dict[str, Any]) -> list[str]:
    tags: list[str] = []
    for raw in info.get("tags") or []:
        clean = str(raw).strip().lstrip("#").lower()
        if len(clean) >= 2 and clean not in tags:
            tags.append(clean)
    desc = f"{info.get('title') or ''} {info.get('description') or ''}"
    for m in _HASHTAG_RE.findall(desc):
        clean = m.lower()
        if clean not in tags:
            tags.append(clean)
    return tags[:16]


def _pick_best_mp4(info: dict[str, Any]) -> tuple[str, dict[str, str]]:
    headers = {str(k): str(v) for k, v in (info.get("http_headers") or {}).items() if k and v}
    direct = str(info.get("url") or "").strip()
    if direct.startswith("https://"):
        return direct, headers
    formats = info.get("formats") if isinstance(info.get("formats"), list) else []
    muxed = [
        f for f in formats
        if isinstance(f, dict)
        and str(f.get("url") or "").startswith("https://")
        and str(f.get("vcodec") or "none") != "none"
        and str(f.get("acodec") or "none") != "none"
    ]
    if muxed:
        best = max(muxed, key=lambda f: (str(f.get("ext")) == "mp4", int(f.get("height") or 0), float(f.get("tbr") or 0.0)))
        fmt_headers = {str(k): str(v) for k, v in (best.get("http_headers") or {}).items() if k and v}
        return str(best["url"]), {**headers, **fmt_headers}
    return "", headers


async def _run_ytdlp_json(args: list[str], timeout_s: float = 18.0) -> tuple[dict[str, Any] | None, str]:
    if not is_ytdlp_available():
        return None, "yt-dlp not installed"
    proc = await asyncio.create_subprocess_exec(
        "yt-dlp",
        "--no-warnings",
        "--dump-single-json",
        "--no-playlist",
        *args,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
    )
    try:
        stdout, stderr = await asyncio.wait_for(proc.communicate(), timeout=timeout_s)
    except TimeoutError:
        proc.kill()
        await proc.wait()
        return None, "extractor timeout"
    if proc.returncode != 0:
        err = stderr.decode("utf-8", errors="ignore").strip()
        return None, err[:300] or f"exit {proc.returncode}"
    try:
        parsed = json.loads(stdout.decode("utf-8", errors="ignore"))
        return (parsed if isinstance(parsed, dict) else None), ""
    except ValueError:
        return None, "invalid extractor json"


async def resolve_short_url(url: str, cookie_header: str = "") -> dict[str, Any]:
    """Resolve a Shorts/Reels/TikTok URL into a Media3-ready stream or honest auth_required status."""
    args = ["-f", "best[ext=mp4]/best", "--socket-timeout", "10"]
    if cookie_header.strip():
        args.extend(["--add-header", f"Cookie:{cookie_header.strip()}"])
    args.append(url.strip())

    info, err = await _run_ytdlp_json(args)
    if info is None:
        mode = "auth_required" if _AUTH_HINT_RE.search(err) else "embedded_webview"
        return {
            "ok": False,
            "playback_mode": mode,
            "stream_url": "",
            "headers": {},
            "reason": "Platform requested login or challenge" if mode == "auth_required" else (err or "unavailable"),
        }
    stream_url, headers = _pick_best_mp4(info)
    if not stream_url:
        return {
            "ok": False,
            "playback_mode": "embedded_webview",
            "stream_url": "",
            "headers": {},
            "title": str(info.get("title") or ""),
            "reason": "No direct stream URL returned",
        }
    return {
        "ok": True,
        "playback_mode": "native_media3",
        "stream_url": stream_url,
        "headers": headers,
        "title": str(info.get("title") or "")[:200],
        "creator_name": str(info.get("uploader") or info.get("channel") or "")[:100],
        "creator_id": str(info.get("uploader_id") or info.get("channel_id") or "")[:100],
        "thumbnail_url": str(info.get("thumbnail") or ""),
        "duration_sec": max(0, int(info.get("duration") or 0)),
        "audio_track_title": str(info.get("track") or "")[:120],
        "hashtags": _extract_hashtags(info),
        "reason": "",
    }


def build_shorts_router(state: Any, get_user: Any) -> APIRouter:
    """Create `/api/v1/shorts/*` companion routes for Media Hub / HA add-on."""
    router = APIRouter(prefix="/api/v1/shorts")
    user_auth = [Depends(get_user)]

    @router.post("/resolve", dependencies=user_auth)
    async def post_resolve_short(request: Request) -> dict[str, Any]:
        body = await request.json()
        url = str(body.get("url") or "").strip()
        if not _is_supported_short_url(url):
            raise HTTPException(status_code=400, detail="Unsupported short video URL")
        cookie_header = str(body.get("cookie_header") or "")
        return await resolve_short_url(url, cookie_header=cookie_header)

    @router.get("/search", dependencies=user_auth)
    async def get_shorts_search(
        q: str = Query(min_length=1, max_length=120),
        limit: int = Query(default=12, ge=1, le=25),
    ) -> dict[str, Any]:
        info, err = await _run_ytdlp_json(["--flat-playlist", f"ytsearch{limit}:{q.strip()} #shorts"])
        if info is None:
            return {"ok": False, "items": [], "reason": err}
        entries = info.get("entries") if isinstance(info.get("entries"), list) else []
        items = [
            {
                "id": str(e.get("id") or ""),
                "provider": "youtube",
                "title": str(e.get("title") or "")[:180],
                "creator_name": str(e.get("channel") or e.get("uploader") or ""),
                "creator_id": str(e.get("channel_id") or e.get("uploader_id") or ""),
                "duration_sec": max(0, int(e.get("duration") or 0)),
                "canonical_url": f"https://www.youtube.com/shorts/{e.get('id')}",
                "thumbnail_url": f"https://i.ytimg.com/vi/{e.get('id')}/hqdefault.jpg",
            }
            for e in entries
            if isinstance(e, dict) and e.get("id")
        ]
        return {"ok": True, "items": items}

    @router.get("/proxy", dependencies=user_auth)
    async def proxy_short_media(request: Request, url: str = Query(min_length=8)) -> Response:
        if not _is_allowed_short_cdn_url(url):
            raise HTTPException(status_code=403, detail="Disallowed short CDN host")
        return await proxy_video_stream(url, request)

    return router
