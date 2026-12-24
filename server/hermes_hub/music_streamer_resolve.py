"""Headless multi-source music streaming server, signed stream tokens, HTTP Range proxy & FFmpeg adapter."""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import logging
import os
import re
import tempfile
import time
from typing import Any
from urllib.parse import quote

import aiohttp

from .config import SESSION_SECRET
from .music_features import verify_track_duration
from .security import is_safe_url
from .upstream import upstream

log = logging.getLogger("hub.music_streamer")

_RESOLVED_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}
_STREAM_REGISTRY: dict[str, tuple[float, dict[str, Any]]] = {}
_CACHE_TTL_S = 900.0
_TRANSCODE_DIR = os.path.join(tempfile.gettempdir(), "hermes_music_stream_cache")

_PIPED_INSTANCES = (
    "https://pipedapi.kavin.rocks",
    "https://pipedapi.adminforge.de",
)
_SC_CLIENT_CACHE: dict[str, Any] = {"cid": "", "exp": 0.0}


async def get_soundcloud_client_id() -> str:
    """Fetch and cache SoundCloud's public web client_id (no Go+/Premium required)."""
    now = time.time()
    if _SC_CLIENT_CACHE["cid"] and float(_SC_CLIENT_CACHE["exp"]) > now:
        return str(_SC_CLIENT_CACHE["cid"])
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=8.0)) as session:
            async with session.get("https://soundcloud.com/", headers={"User-Agent": "Mozilla/5.0"}) as r:
                if r.status != 200:
                    return ""
                html_text = await r.text()
            for js_url in re.findall(r"https://a-v2\.sndcdn\.com/assets/[0-9A-Za-z\-]+\.js", html_text)[:10]:
                async with session.get(js_url, headers={"User-Agent": "Mozilla/5.0"}) as jr:
                    if jr.status != 200:
                        continue
                    js_txt = await jr.text()
                m = re.search(r'client_id["\']?\s*[:=]\s*["\']([A-Za-z0-9]{32})["\']', js_txt)
                if m:
                    _SC_CLIENT_CACHE.update(cid=m.group(1), exp=now + 21600)
                    return m.group(1)
    except Exception as exc:
        log.debug("SoundCloud client_id fetch skipped: %s", exc)
    return ""


async def _resolve_via_soundcloud(track: dict[str, Any]) -> dict[str, Any] | None:
    """Resolve full-length SoundCloud Free track streams (skips Go+ SNIP 30s previews)."""
    cid = await get_soundcloud_client_id()
    if not cid:
        return None
    title = str(track.get("title") or "").strip()
    artist = str(track.get("artist") or "").strip()
    target_ms = int(track.get("durationMs") or 0)
    sc_url = str(track.get("permalink_url") or track.get("uri") or "").strip()
    query = f"{artist} {title}".strip()
    if not query and not sc_url.startswith("https://soundcloud.com/"):
        return None

    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=8.0)) as session:
            tracks_cand: list[dict[str, Any]] = []
            if sc_url.startswith("https://soundcloud.com/"):
                async with session.get("https://api-v2.soundcloud.com/resolve", params={"url": sc_url, "client_id": cid}) as r:
                    if r.status == 200:
                        obj = await r.json(content_type=None)
                        if isinstance(obj, dict):
                            tracks_cand.append(obj)
            if not tracks_cand and query:
                async with session.get("https://api-v2.soundcloud.com/search/tracks", params={"q": query, "limit": 5, "client_id": cid}) as r:
                    if r.status == 200:
                        data = await r.json(content_type=None)
                        tracks_cand = [x for x in (data.get("collection") or []) if isinstance(x, dict)]
            for cand in tracks_cand:
                if str(cand.get("policy") or "").upper() == "SNIP":
                    continue
                cand_ms = int(cand.get("duration") or 0)
                if target_ms > 0 and cand_ms > 0 and not verify_track_duration(target_ms, cand_ms):
                    continue
                transcodings = [
                    tc for tc in ((cand.get("media") or {}).get("transcodings") or [])
                    if isinstance(tc, dict) and "/preview/" not in str(tc.get("url") or "")
                ]
                transcodings.sort(key=lambda t: 0 if (t.get("format") or {}).get("protocol") == "progressive" else 1)
                for tc in transcodings[:2]:
                    tc_url = str(tc.get("url") or "").strip()
                    if not tc_url:
                        continue
                    params = {"client_id": cid}
                    if cand.get("track_authorization"):
                        params["track_authorization"] = str(cand["track_authorization"])
                    async with session.get(tc_url, params=params) as tr:
                        if tr.status != 200:
                            continue
                        tdata = await tr.json(content_type=None)
                    final_url = str(tdata.get("url") or "").strip()
                    if final_url.startswith("https://") and is_safe_url(final_url, allow_tailnet=True)[0]:
                        proto = str((tc.get("format") or {}).get("protocol") or "progressive")
                        return {
                            "provider": "SoundCloud Free",
                            "url": final_url,
                            "codec": "hls" if proto == "hls" else "mp3",
                            "mime_type": "audio/mpeg",
                            "durationMs": cand_ms or target_ms,
                            "source": "soundcloud_free",
                        }
    except Exception as exc:
        log.debug("SoundCloud resolve skipped: %s", exc)
    return None


def _safe_track_id(track: dict[str, Any] | str) -> str:
    raw = track if isinstance(track, str) else str(track.get("id") or track.get("uri") or track.get("title") or "track")
    cleaned = "".join(c if c.isalnum() or c in "-_" else "_" for c in raw)[:64]
    return cleaned or "track"


def make_stream_token(user_id: str, track_id: str, ttl_s: int = 3600) -> str:
    """Issue a short-lived HMAC-SHA256 token authorizing streaming for a single track."""
    exp = int(time.time()) + max(60, ttl_s)
    uid = str(user_id or "default")
    tid = _safe_track_id(track_id)
    payload = f"ms.{uid}.{tid}.{exp}"
    sig = hmac.new(SESSION_SECRET, payload.encode(), hashlib.sha256).hexdigest()[:32]
    return f"{uid}.{exp}.{sig}"


def verify_stream_token(token: str, track_id: str) -> str | None:
    """Validate a signed stream token for the given track_id and return user_id if valid."""
    if not token or "." not in token:
        return None
    try:
        uid, exp_raw, sig = token.rsplit(".", 2)
        exp = int(exp_raw)
    except ValueError:
        return None
    if exp < int(time.time()):
        return None
    tid = _safe_track_id(track_id)
    payload = f"ms.{uid}.{tid}.{exp}"
    expected = hmac.new(SESSION_SECRET, payload.encode(), hashlib.sha256).hexdigest()[:32]
    if not hmac.compare_digest(sig, expected):
        return None
    return uid


def _register_stream(track_id: str, info: dict[str, Any]) -> None:
    _STREAM_REGISTRY[_safe_track_id(track_id)] = (time.time() + _CACHE_TTL_S, dict(info))


def get_registered_stream(track_id: str) -> dict[str, Any] | None:
    entry = _STREAM_REGISTRY.get(_safe_track_id(track_id))
    if not entry:
        return None
    exp, info = entry
    if exp < time.time():
        _STREAM_REGISTRY.pop(_safe_track_id(track_id), None)
        return None
    return info


async def _resolve_via_innertube_or_piped(track: dict[str, Any]) -> dict[str, Any] | None:
    """Resolve a full-length audio stream via MCPHub YouTube or public Piped API without Spotify Premium."""
    title = str(track.get("title") or "").strip()
    artist = str(track.get("artist") or "").strip()
    target_ms = int(track.get("durationMs") or 0)
    if not title:
        return None
    query = f"{artist} - {title}".strip(" -")

    try:
        yt_res = await asyncio.wait_for(
            upstream.mcphub_call_tool("youtube", "search_music", {"query": query, "limit": 5}),
            timeout=3.5,
        )
        items = (yt_res.get("items") or yt_res.get("data") or []) if isinstance(yt_res, dict) else []
        for it in items if isinstance(items, list) else []:
            if not isinstance(it, dict):
                continue
            vid = str(it.get("id") or it.get("videoId") or "").strip()
            if not vid:
                continue
            cand_ms = int(it.get("durationMs") or (int(it.get("duration") or 0) * 1000))
            if target_ms > 0 and cand_ms > 0 and not verify_track_duration(target_ms, cand_ms):
                continue
            stream_res = await asyncio.wait_for(
                upstream.mcphub_call_tool("youtube", "get_stream_url", {"videoId": vid}),
                timeout=4.0,
            )
            s_url = str((stream_res or {}).get("url") or (stream_res or {}).get("audioUrl") or "").strip()
            if s_url.startswith("https://") and is_safe_url(s_url, allow_tailnet=True)[0]:
                return {
                    "provider": "YouTube Music (Hub)",
                    "url": s_url,
                    "codec": str((stream_res or {}).get("codec") or "m4a"),
                    "mime_type": str((stream_res or {}).get("mimeType") or "audio/mp4"),
                    "durationMs": cand_ms or target_ms,
                    "source": "ytm_mcp",
                }
    except Exception as exc:
        log.debug("MCPHub YTM stream lookup skipped: %s", exc)

    async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=6.0)) as session:
        for base in _PIPED_INSTANCES:
            try:
                async with session.get(f"{base}/search", params={"q": query, "filter": "music_songs"}) as r:
                    if r.status != 200:
                        continue
                    data = await r.json(content_type=None)
                items = (data.get("items") or []) if isinstance(data, dict) else []
                for it in items[:4]:
                    if not isinstance(it, dict):
                        continue
                    raw_url = str(it.get("url") or "")
                    vid = raw_url.split("v=")[-1].split("&")[0] if "v=" in raw_url else raw_url.lstrip("/watch?v=")
                    if not vid:
                        continue
                    cand_ms = int(it.get("duration") or 0) * 1000
                    if target_ms > 0 and cand_ms > 0 and not verify_track_duration(target_ms, cand_ms):
                        continue
                    async with session.get(f"{base}/streams/{quote(vid, safe='')}") as sr:
                        if sr.status != 200:
                            continue
                        sdata = await sr.json(content_type=None)
                    audio_streams = [a for a in (sdata.get("audioStreams") or []) if isinstance(a, dict) and str(a.get("url") or "").startswith("https://")]
                    if not audio_streams:
                        continue
                    audio_streams.sort(key=lambda a: (0 if "mp4" in str(a.get("mimeType") or "") else 1, -int(a.get("bitrate") or 0)))
                    best = audio_streams[0]
                    best_url = str(best["url"])
                    if is_safe_url(best_url, allow_tailnet=True)[0]:
                        return {
                            "provider": "Innertube Stream",
                            "url": best_url,
                            "codec": "m4a" if "mp4" in str(best.get("mimeType") or "") else "opus",
                            "mime_type": str(best.get("mimeType") or "audio/mp4").split(";")[0],
                            "durationMs": cand_ms or target_ms,
                            "source": "piped_innertube",
                        }
            except Exception as exc:
                log.debug("Piped fallback (%s) skipped: %s", base, exc)
    return None


