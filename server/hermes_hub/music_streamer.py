"""Hermes Music full-stream orchestrator, preloader, and HTTP byte-range proxy."""

from __future__ import annotations

import asyncio
import contextlib
import logging
import os
import shutil
import time
from typing import Any

import aiohttp
from aiohttp import web

from .music_extensions import run_music_hook
from .music_streamer_resolve import (  # noqa: F401
    _CACHE_TTL_S,
    _RESOLVED_CACHE,
    _STREAM_REGISTRY,
    _TRANSCODE_DIR,
    _register_stream,
    _resolve_via_innertube_or_piped,
    _resolve_via_soundcloud,
    _safe_track_id,
    get_registered_stream,
    get_soundcloud_client_id,
    make_stream_token,
    verify_stream_token,
)
from .security import is_safe_url

log = logging.getLogger("hub.music_streamer")

async def resolve_full_stream(user_id: str | None, track: dict[str, Any]) -> dict[str, Any]:
    """Resolve full-length audio via Offline Cache -> Extensions -> Built-in YTM/Innertube -> Preview."""
    uid = str(user_id or "default")
    safe_id = _safe_track_id(track)
    cache_key = f"{safe_id}:{str(track.get('title') or '').lower()}:{str(track.get('artist') or '').lower()}"

    from . import music_library
    from .pg_state import read_namespace_map

    cached_list = read_namespace_map("hermes_music_offline_library", music_library.OFFLINE_LIBRARY_FILE).get(uid) or []
    rec = next((x for x in cached_list if isinstance(x, dict) and x.get("id") == safe_id and x.get("local_cached")), None)
    if rec:
        return {
            "ok": True,
            "provider": f"Offline Cache ({rec.get('format') or 'FLAC'})",
            "url": f"/api/v1/hermes_music/downloads/{safe_id}/file",
            "codec": str(rec.get("format") or "FLAC").lower(),
            "source": "offline_cache",
            "durationMs": track.get("durationMs"),
        }

    cached = _RESOLVED_CACHE.get(cache_key)
    if cached and cached[0] > time.time():
        resolved = dict(cached[1])
        st = make_stream_token(uid, safe_id)
        resolved["url"] = f"/api/music/stream/{safe_id}?st={st}"
        return resolved

    answers = await run_music_hook(uid, "audio-source", track, first_answer_only=True)
    if not answers:
        answers = await run_music_hook(uid, "download-source", track, first_answer_only=True)
    if answers:
        ans = answers[0]
        raw_res = ans.get("result")
        res = raw_res[0] if isinstance(raw_res, list) and raw_res and isinstance(raw_res[0], dict) else (raw_res or {})
        if isinstance(res, dict) and (res.get("url") or res.get("manifest")):
            url = str(res.get("url") or "")
            if url:
                ok, reason = is_safe_url(url, allow_tailnet=True)
                if not ok:
                    return {"ok": False, "error": f"Extension returned unsafe URL: {reason}"}
                _register_stream(safe_id, {"url": url, "mime_type": res.get("mimeType") or "audio/mpeg", "codec": res.get("codec") or ""})
                st = make_stream_token(uid, safe_id)
                out = {
                    "ok": True,
                    "provider": ans["extension_name"],
                    "extension_id": ans["extension_id"],
                    "url": f"/api/music/stream/{safe_id}?st={st}",
                    "direct_url": url,
                    "manifest": res.get("manifest"),
                    "codec": res.get("codec") or "",
                    "bitDepth": res.get("bitDepth"),
                    "sampleRate": res.get("sampleRate"),
                    "source": res.get("source") or ans["extension_name"],
                    "durationMs": res.get("durationMs") or track.get("durationMs"),
                    "expiresInMs": res.get("expiresInMs") or 600000,
                    "recordingId": res.get("recordingId"),
                }
                _RESOLVED_CACHE[cache_key] = (time.time() + _CACHE_TTL_S, dict(out))
                return out

    if str(track.get("account") or "").lower() == "soundcloud" or str(track.get("uri") or "").startswith("sc:"):
        sc_res = await _resolve_via_soundcloud(track)
        if sc_res and sc_res.get("url"):
            _register_stream(safe_id, sc_res)
            st = make_stream_token(uid, safe_id)
            out = {
                "ok": True,
                "provider": sc_res["provider"],
                "url": f"/api/music/stream/{safe_id}?st={st}",
                "direct_url": sc_res["url"],
                "codec": sc_res.get("codec") or "mp3",
                "source": "soundcloud_free",
                "durationMs": sc_res.get("durationMs") or track.get("durationMs"),
            }
            _RESOLVED_CACHE[cache_key] = (time.time() + _CACHE_TTL_S, dict(out))
            return out

    ytm = await _resolve_via_innertube_or_piped(track)
    if not ytm or not ytm.get("url"):
        ytm = await _resolve_via_soundcloud(track)
    if ytm and ytm.get("url"):
        _register_stream(safe_id, ytm)
        st = make_stream_token(uid, safe_id)
        out = {
            "ok": True,
            "provider": ytm["provider"],
            "url": f"/api/music/stream/{safe_id}?st={st}",
            "direct_url": ytm["url"],
            "codec": ytm.get("codec") or "m4a",
            "source": ytm.get("source") or "innertube",
            "durationMs": ytm.get("durationMs") or track.get("durationMs"),
        }
        _RESOLVED_CACHE[cache_key] = (time.time() + _CACHE_TTL_S, dict(out))
        return out

    preview = str(track.get("previewUrl") or track.get("streamUrl") or track.get("url") or "").strip()
    if preview.startswith("https://") and is_safe_url(preview, allow_tailnet=True)[0]:
        _register_stream(safe_id, {"url": preview, "mime_type": "audio/mpeg", "codec": "mp3"})
        st = make_stream_token(uid, safe_id)
        return {
            "ok": True,
            "provider": "Spotify Preview" if preview.startswith("https://p.scdn.co") else "Direct Stream",
            "url": f"/api/music/stream/{safe_id}?st={st}",
            "direct_url": preview,
            "codec": "mp3",
            "source": "direct_or_preview",
            "durationMs": track.get("durationMs"),
        }
    if preview.startswith("/api/"):
        return {"ok": True, "provider": "Hub Stream", "url": preview, "codec": "mp3", "source": "hub", "durationMs": track.get("durationMs")}
    return {"ok": True, "provider": "spotify_or_spotube", "url": "", "fallback": True}


async def _ensure_mp3_transcode(
    safe_id: str,
    source_url: str,
    *,
    bitrate: str = "192k",
    max_mb: int = 512,
    max_files: int = 25,
    ttl_hours: int = 24,
) -> str | None:
    """Transcode upstream audio to a bounded LRU-cached local MP3 file for legacy Windows MCI / HLS."""
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        return None
    os.makedirs(_TRANSCODE_DIR, exist_ok=True)
    out_path = os.path.join(_TRANSCODE_DIR, f"{safe_id}_{bitrate}.mp3")
    if os.path.isfile(out_path) and os.path.getsize(out_path) > 4096:
        os.utime(out_path, None)
        return out_path
    tmp_path = f"{out_path}.tmp"
    proc = await asyncio.create_subprocess_exec(
        ffmpeg, "-y", "-loglevel", "error", "-i", source_url, "-vn", "-acodec", "libmp3lame", "-ab", bitrate, tmp_path,
        stdout=asyncio.subprocess.DEVNULL, stderr=asyncio.subprocess.PIPE,
    )
    try:
        _, err = await asyncio.wait_for(proc.communicate(), timeout=45.0)
    except TimeoutError:
        with contextlib.suppress(ProcessLookupError):
            proc.kill()
        await proc.wait()
        if os.path.isfile(tmp_path):
            os.remove(tmp_path)
        return None
    if proc.returncode == 0 and os.path.isfile(tmp_path):
        os.replace(tmp_path, out_path)
        evict_lru_cache(max_mb=max_mb, max_files=max_files, ttl_hours=ttl_hours)
        return out_path
    log.debug("FFmpeg mp3 transcode failed (%s): %s", safe_id, (err or b"").decode(errors="ignore")[:180])
    if os.path.isfile(tmp_path):
        os.remove(tmp_path)
    return None


def evict_lru_cache(*, max_mb: int = 512, max_files: int = 25, ttl_hours: int = 24) -> int:
    """Evict expired or least-recently-used stream cache files to keep server storage bounded."""
    if not os.path.isdir(_TRANSCODE_DIR):
        return 0
    now = time.time()
    ttl_s = max(1, ttl_hours) * 3600
    max_bytes = max(32, max_mb) * 1024 * 1024
    max_cnt = max(2, max_files)
    entries: list[tuple[float, int, str]] = []
    removed = 0
    for name in os.listdir(_TRANSCODE_DIR):
        fp = os.path.join(_TRANSCODE_DIR, name)
        if not os.path.isfile(fp) or name.endswith(".tmp"):
            continue
        try:
            st = os.stat(fp)
            if (now - st.st_mtime) > ttl_s:
                os.remove(fp)
                removed += 1
            else:
                entries.append((st.st_atime or st.st_mtime, st.st_size, fp))
        except OSError:
            continue
    entries.sort(key=lambda x: x[0])  # oldest atime first
    total_bytes = sum(x[1] for x in entries)
    while entries and (len(entries) > max_cnt or total_bytes > max_bytes):
        _, sz, fp = entries.pop(0)
        try:
            os.remove(fp)
            total_bytes -= sz
            removed += 1
        except OSError:
            continue
    return removed


def get_stream_cache_stats() -> dict[str, Any]:
    """Return current server-side stream ring-buffer cache file count and byte size."""
    files = 0
    total_bytes = 0
    if os.path.isdir(_TRANSCODE_DIR):
        for name in os.listdir(_TRANSCODE_DIR):
            fp = os.path.join(_TRANSCODE_DIR, name)
            if os.path.isfile(fp) and not name.endswith(".tmp"):
                try:
                    total_bytes += os.path.getsize(fp)
                    files += 1
                except OSError:
                    continue
    return {
        "files": files,
        "bytes": total_bytes,
        "mb": round(total_bytes / (1024 * 1024), 2),
        "resolved_entries": len(_RESOLVED_CACHE),
    }


def clear_stream_cache() -> dict[str, Any]:
    """Clear all temporary stream cache files and in-memory resolved stream entries."""
    removed = 0
    if os.path.isdir(_TRANSCODE_DIR):
        for name in os.listdir(_TRANSCODE_DIR):
            fp = os.path.join(_TRANSCODE_DIR, name)
            if os.path.isfile(fp):
                try:
                    os.remove(fp)
                    removed += 1
                except OSError:
                    continue
    _RESOLVED_CACHE.clear()
    _STREAM_REGISTRY.clear()
    return {"removed_files": removed, **get_stream_cache_stats()}


async def preload_upcoming_tracks(
    user_id: str | None,
    queue: list[dict[str, Any]],
    current_index: int,
    *,
    lookahead: int | None = None,
) -> int:
    """Pre-resolve the next N upcoming tracks in background so transitions are near-instant."""
    if not queue:
        return 0
    from .music_library import get_hermes_music_settings

    cfg = get_hermes_music_settings(user_id)
    count = int(lookahead if lookahead is not None else cfg.get("preload_lookahead", 2))
    count = max(0, min(5, count))
    if count <= 0:
        return 0
    upcoming = [t for t in queue[current_index + 1 : current_index + 1 + count] if isinstance(t, dict)]
    warmed = 0
    for tr in upcoming:
        try:
            res = await resolve_full_stream(user_id, tr)
            if res.get("url"):
                warmed += 1
        except Exception as exc:
            log.debug("Preload skip: %s", exc)
    evict_lru_cache(
        max_mb=int(cfg.get("stream_cache_max_mb") or 512),
        max_files=int(cfg.get("stream_cache_max_files") or 25),
        ttl_hours=int(cfg.get("stream_cache_ttl_hours") or 24),
    )
    return warmed


async def stream_track_response(request: web.Request) -> web.StreamResponse:
    """Proxy or transcode audio with HTTP 206 Partial Content Range support and CORS headers."""
    safe_id = _safe_track_id(request.match_info["track_id"])
    reg = get_registered_stream(safe_id) or {}
    source_url = request.query.get("url", "").strip() or str(reg.get("url") or "").strip()
    if not source_url or not is_safe_url(source_url, allow_tailnet=True)[0]:
        return web.json_response({"error": "invalid_or_missing_stream_url", "track_id": safe_id}, status=404)

    req_format = request.query.get("format", "").strip().lower()
    if (req_format == "mp3" and reg.get("codec") not in ("mp3", "mpeg")) or reg.get("codec") == "hls":
        from .music_library import get_hermes_music_settings

        cfg = get_hermes_music_settings(request.get("user_id"))
        q_map = {"low": "96k", "normal": "160k", "high": "320k", "lossless": "320k"}
        abr = q_map.get(str(cfg.get("stream_quality") or "high").lower(), "192k")
        mp3_path = await _ensure_mp3_transcode(
            safe_id,
            source_url,
            bitrate=abr,
            max_mb=int(cfg.get("stream_cache_max_mb") or 512),
            max_files=int(cfg.get("stream_cache_max_files") or 25),
            ttl_hours=int(cfg.get("stream_cache_ttl_hours") or 24),
        )
        if mp3_path:
            resp = web.FileResponse(mp3_path, headers={"Content-Type": "audio/mpeg", "Access-Control-Allow-Origin": "*"})
            return resp

    req_headers: dict[str, str] = {"User-Agent": "HermesMusic/1.0"}
    if rng := request.headers.get("Range"):
        req_headers["Range"] = rng

    async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=180)) as sess:
        async with sess.get(source_url, headers=req_headers) as up:
            if up.status >= 400:
                return web.Response(status=up.status, text="upstream_stream_error")
            headers = {
                "Content-Type": up.headers.get("Content-Type") or str(reg.get("mime_type") or "audio/mpeg"),
                "Accept-Ranges": "bytes",
                "Access-Control-Allow-Origin": "*",
            }
            for h in ("Content-Length", "Content-Range"):
                if up.headers.get(h):
                    headers[h] = up.headers[h]
            resp = web.StreamResponse(status=206 if up.status == 206 else 200, headers=headers)
            await resp.prepare(request)
            async for chunk in up.content.iter_chunked(32768):
                await resp.write(chunk)
    await resp.write_eof()
    return resp
