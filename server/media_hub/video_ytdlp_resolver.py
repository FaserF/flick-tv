# SPDX-License-Identifier: GPL-3.0-only
"""Async yt-dlp sidecar resolver for adaptive video streams, curated feeds, subscriptions, and search."""

from __future__ import annotations

import asyncio
import importlib.util
import json
import logging
import os
import re
import shutil
from typing import Any
from urllib.parse import quote

from .video_proxy_helpers import (
    build_synthetic_dash_mpd,
    fetch_subscriptions_feed,
    is_allowed_video_proxy_url,
    parse_youtube_atom_feed,
)

__all__ = [
    "build_synthetic_dash_mpd",
    "fetch_comments_ytdlp",
    "fetch_feed_ytdlp",
    "fetch_subscriptions_feed",
    "get_pot_base_url",
    "is_allowed_video_proxy_url",
    "is_ytdlp_available",
    "normalize_ytdlp_info",
    "parse_youtube_atom_feed",
    "resolve_video_ytdlp",
    "search_ytdlp",
]

_LOGGER = logging.getLogger("media_hub.video_ytdlp")
_DEFAULT_TIMEOUT_S = 20.0
_WATCH_BASE = "https://www.youtube.com/watch?v="
_POPULAR_PLAYLIST_URL = "https://www.youtube.com/playlist?list=PLrEnWoR732-BHrPp_Pm8_VleD68f9s14-"
_CURATED_FEED_KINDS = frozenset({"for_you", "recommended", "home", "trending", "popular"})


def is_ytdlp_available() -> bool:
    """Return True when either the yt_dlp Python package or yt-dlp CLI binary is available."""
    return bool(importlib.util.find_spec("yt_dlp") or shutil.which("yt-dlp"))


def get_pot_base_url(pot_base_url: str = "") -> str:
    """Return the configured bgutil PO-token provider base URL, if any."""
    return str(pot_base_url or os.getenv("BGUTIL_POT_BASE_URL") or "").strip().rstrip("/")


def _guess_mime(fmt: dict[str, Any], *, audio_only: bool = False) -> str:
    proto = str(fmt.get("protocol") or "").lower()
    if "m3u8" in proto:
        return "application/x-mpegURL"
    if "dash" in proto:
        return "application/dash+xml"
    ext = str(fmt.get("ext") or "").lower()
    if audio_only:
        return {"m4a": "audio/mp4", "mp4": "audio/mp4", "webm": "audio/webm", "opus": "audio/webm", "ogg": "audio/ogg", "mp3": "audio/mpeg"}.get(ext, "audio/mp4")
    return {"mp4": "video/mp4", "webm": "video/webm", "mkv": "video/x-matroska", "m3u8": "application/x-mpegURL"}.get(ext, "video/mp4")


def _extract_formats_and_audio(raw_formats: list[Any]) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    formats: list[dict[str, Any]] = []
    audio_tracks: list[dict[str, Any]] = []
    seen_audio: set[str] = set()

    for raw in raw_formats:
        if not isinstance(raw, dict):
            continue
        url = str(raw.get("url") or "").strip()
        if not url.startswith(("http://", "https://")):
            continue
        vcodec, acodec = str(raw.get("vcodec") or "none"), str(raw.get("acodec") or "none")
        has_v, has_a = vcodec != "none", acodec != "none"
        is_audio, is_muxed = has_a and not has_v, has_v and has_a
        lang, note = str(raw.get("language") or "").strip(), str(raw.get("format_note") or "").strip()
        mime = _guess_mime(raw, audio_only=is_audio)
        entry = {
            "format_id": str(raw.get("format_id") or ""),
            "url": url,
            "mime_type": mime,
            "ext": str(raw.get("ext") or ""),
            "height": int(raw.get("height") or 0),
            "width": int(raw.get("width") or 0),
            "fps": float(raw.get("fps") or 0.0),
            "tbr": float(raw.get("tbr") or raw.get("abr") or 0.0),
            "vcodec": vcodec,
            "acodec": acodec,
            "is_muxed": is_muxed,
            "is_audio_only": is_audio,
            "language": lang,
            "protocol": str(raw.get("protocol") or ""),
        }
        formats.append(entry)
        if not is_audio:
            continue
        lang_pref = int(raw.get("language_preference") or 0)
        is_orig = bool(raw.get("is_original") or "original" in note.lower() or lang_pref >= 10)
        dedup_key = f"{lang or 'und'}:{int(is_orig)}:{entry['ext']}"
        if dedup_key in seen_audio:
            continue
        seen_audio.add(dedup_key)
        label = note or (f"{lang} (original)" if is_orig and lang else lang or "Default")
        audio_tracks.append({
            "format_id": entry["format_id"],
            "url": url,
            "language": lang or "und",
            "label": label,
            "mime_type": mime,
            "bitrate_kbps": round(float(raw.get("abr") or raw.get("tbr") or 0.0)),
            "is_original": is_orig,
            "is_default": is_orig or lang_pref > 0,
        })

    audio_tracks.sort(key=lambda t: (not t["is_original"], not t["is_default"], -t["bitrate_kbps"]))
    return formats, audio_tracks


def _extract_subtitles(info: dict[str, Any]) -> list[dict[str, Any]]:
    out: list[dict[str, Any]] = []
    for bucket, is_auto in (("subtitles", False), ("automatic_captions", True)):
        raw_map = info.get(bucket)
        if not isinstance(raw_map, dict):
            continue
        for lang, tracks in raw_map.items():
            if not isinstance(tracks, list) or not tracks:
                continue
            chosen = next(
                (t for t in tracks if isinstance(t, dict) and str(t.get("ext") or "") in ("vtt", "srv3", "ttml")),
                tracks[0] if isinstance(tracks[0], dict) else None,
            )
            sub_url = str(chosen.get("url") or "").strip() if chosen else ""
            if not chosen or not sub_url.startswith(("http://", "https://")):
                continue
            out.append({
                "lang": str(lang),
                "label": str(chosen.get("name") or lang),
                "url": sub_url,
                "ext": str(chosen.get("ext") or "vtt"),
                "is_auto": is_auto,
            })
            if len(out) >= 40:
                return out
    return out


def _extract_chapters(info: dict[str, Any]) -> list[dict[str, Any]]:
    raw = info.get("chapters")
    if not isinstance(raw, list):
        return []
    return [
        {"title": str(c.get("title") or "").strip(), "start_sec": float(c.get("start_time") or 0.0), "end_sec": float(c.get("end_time") or 0.0)}
        for c in raw
        if isinstance(c, dict) and str(c.get("title") or "").strip()
    ]


def _select_primary_stream(
    info: dict[str, Any],
    formats: list[dict[str, Any]],
    audio_tracks: list[dict[str, Any]],
    *,
    audio_only: bool,
    max_height: int,
) -> tuple[str, str]:
    if audio_only:
        return (str(audio_tracks[0]["url"]), str(audio_tracks[0]["mime_type"])) if audio_tracks else ("", "")
    direct = str(info.get("url") or "").strip()
    if direct.startswith(("http://", "https://")) and not info.get("requested_formats"):
        return direct, _guess_mime(info)
    for pred, fixed_mime in (
        (lambda f: f["mime_type"] == "application/x-mpegURL" and f["height"] <= max_height, "application/x-mpegURL"),
        (lambda f: f["is_muxed"] and (f["height"] == 0 or f["height"] <= max_height), None),
        (lambda f: f["mime_type"] == "application/dash+xml", "application/dash+xml"),
        (lambda f: not f["is_audio_only"] and (f["height"] == 0 or f["height"] <= max_height), None),
    ):
        cands = [f for f in formats if pred(f)]
        if cands:
            cands.sort(key=lambda f: (f["height"], f["tbr"]), reverse=True)
            return str(cands[0]["url"]), fixed_mime or str(cands[0]["mime_type"])
    return "", ""


def normalize_ytdlp_info(
    info: dict[str, Any],
    video_id: str,
    *,
    audio_only: bool = False,
    max_height: int = 2160,
) -> dict[str, Any]:
    """Normalize raw yt-dlp metadata dict into Media Hub's canonical stream payload."""
    raw_formats = info.get("formats") if isinstance(info.get("formats"), list) else []
    formats, audio_tracks = _extract_formats_and_audio(raw_formats)
    url, mime_type = _select_primary_stream(info, formats, audio_tracks, audio_only=audio_only, max_height=max_height)
    raw_hdrs = info.get("http_headers")
    headers = {str(k): str(v) for k, v in raw_hdrs.items() if k and v is not None} if isinstance(raw_hdrs, dict) else {}
    return {
        "video_id": video_id,
        "url": url,
        "mime_type": mime_type,
        "headers": headers,
        "formats": formats,
        "audio_tracks": audio_tracks,
        "subtitles": _extract_subtitles(info),
        "chapters": _extract_chapters(info),
        "title": str(info.get("title") or "").strip(),
        "channel_name": str(info.get("channel") or info.get("uploader") or "").strip(),
        "channel_id": str(info.get("channel_id") or "").strip(),
        "duration_ms": max(0, round(float(info.get("duration") or 0.0) * 1000)),
        "thumbnail_url": str(info.get("thumbnail") or f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg"),
        "is_live": bool(info.get("is_live", False)),
        "source": "ytdlp",
    }


def _normalize_entries(info: dict[str, Any] | None, kind: str, limit: int) -> list[dict[str, Any]]:
    entries = info.get("entries") if isinstance(info, dict) else None
    if not isinstance(entries, list):
        return []
    out: list[dict[str, Any]] = []
    for entry in entries:
        if not isinstance(entry, dict):
            continue
        vid, title = str(entry.get("id") or "").strip(), str(entry.get("title") or "").strip()
        if len(vid) != 11 or not title:
            continue
        out.append({
            "id": vid,
            "video_id": vid,
            "title": title,
            "channel_name": str(entry.get("channel") or entry.get("uploader") or "").strip(),
            "channel_id": str(entry.get("channel_id") or "").strip(),
            "thumbnail_url": str(entry.get("thumbnail") or f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg"),
            "duration_ms": max(0, round(float(entry.get("duration") or 0.0) * 1000)),
            "is_live": bool(entry.get("is_live", False)),
            "watch_url": f"{_WATCH_BASE}{vid}",
            "kind": kind,
            "source": "ytdlp",
        })
        if len(out) >= limit:
            break
    return out


def _extract_via_module(target: str, opts: dict[str, Any]) -> dict[str, Any] | None:
    import yt_dlp  # type: ignore[import-untyped]

    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(target, download=False)
        return info if isinstance(info, dict) else None


async def _extract_via_cli(target: str, *, pot_base_url: str = "", flat: bool = False, playlist_end: int | None = None) -> dict[str, Any] | None:
    binary = shutil.which("yt-dlp")
    if not binary:
        return None
    cmd = [binary, "--dump-single-json", "--no-warnings", "--skip-download"]
    if flat:
        cmd.append("--flat-playlist")
    if playlist_end is not None:
        cmd.extend(["--playlist-end", str(playlist_end)])
    pot_url = get_pot_base_url(pot_base_url)
    if pot_url:
        cmd.extend(["--extractor-args", f"youtubepot-bgutilhttp:base_url={pot_url}"])
    cmd.append(target)

    proc = await asyncio.create_subprocess_exec(*cmd, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
    try:
        stdout, stderr = await asyncio.wait_for(proc.communicate(), timeout=_DEFAULT_TIMEOUT_S)
    except TimeoutError:
        proc.kill()
        await proc.wait()
        _LOGGER.warning("yt-dlp CLI timed out for %s", target)
        return None
    if proc.returncode != 0:
        _LOGGER.debug("yt-dlp CLI exited %s for %s: %s", proc.returncode, target, stderr.decode("utf-8", "replace")[:200])
        return None
    data = json.loads(stdout.decode("utf-8", "replace"))
    return data if isinstance(data, dict) else None


async def _run_extract(
    target: str,
    *,
    pot_base_url: str = "",
    flat: bool = False,
    extra: dict[str, Any] | None = None,
    playlist_end: int | None = None,
) -> dict[str, Any] | None:
    if not is_ytdlp_available():
        return None
    try:
        if importlib.util.find_spec("yt_dlp"):
            opts: dict[str, Any] = {"quiet": True, "no_warnings": True, "skip_download": True, "noplaylist": True, "socket_timeout": 12}
            if flat:
                opts["extract_flat"] = "in_playlist"
            pot_url = get_pot_base_url(pot_base_url)
            if pot_url:
                opts["extractor_args"] = {"youtubepot-bgutilhttp": {"base_url": [pot_url]}}
            if extra:
                opts.update(extra)
            return await asyncio.wait_for(asyncio.to_thread(_extract_via_module, target, opts), timeout=_DEFAULT_TIMEOUT_S)
        return await _extract_via_cli(target, pot_base_url=pot_base_url, flat=flat, playlist_end=playlist_end)
    except Exception as exc:  # noqa: BLE001
        _LOGGER.debug("yt-dlp extraction failed for %s: %s", target, exc)
        return None


async def resolve_video_ytdlp(video_id: str, *, audio_only: bool = False, max_height: int = 2160, pot_base_url: str = "") -> dict[str, Any] | None:
    """Resolve adaptive/muxed stream metadata for a YouTube video via yt-dlp."""
    fmt = "bestaudio/best" if audio_only else f"bestvideo[height<={max_height}]+bestaudio/best[height<={max_height}]/best"
    info = await _run_extract(f"{_WATCH_BASE}{video_id}", pot_base_url=pot_base_url, extra={"format": fmt})
    if not info:
        return None
    normalized = normalize_ytdlp_info(info, video_id, audio_only=audio_only, max_height=max_height)
    return normalized if normalized.get("url") else None


async def fetch_feed_ytdlp(
    kind: str,
    region: str,
    limit: int,
    *,
    channel_ids: list[str] | None = None,
    oauth_token: str = "",
    jellyfin_url: str = "",
    jellyfin_api_key: str = "",
) -> list[dict[str, Any]]:
    """Fetch curated trending/home feeds or Atom RSS subscriptions without bogus ytsearch queries."""
    safe_limit = max(1, min(limit, 60))
    safe_kind = kind.strip().lower() or "trending"
    clean_region = re.sub(r"[^A-Za-z]", "", region)[:2].upper() or "DE"

    if safe_kind == "subscriptions":
        return await fetch_subscriptions_feed(
            channel_ids=channel_ids,
            oauth_token=oauth_token,
            jellyfin_url=jellyfin_url,
            jellyfin_api_key=jellyfin_api_key,
            limit=safe_limit,
        )

    if safe_kind in _CURATED_FEED_KINDS:
        for target in (
            f"https://www.youtube.com/feed/trending?gl={quote(clean_region)}",
            f"https://www.youtube.com/feed/explore?gl={quote(clean_region)}",
            _POPULAR_PLAYLIST_URL,
        ):
            info = await _run_extract(target, flat=True, extra={"playlistend": safe_limit}, playlist_end=safe_limit)
            items = _normalize_entries(info, safe_kind, safe_limit)
            if items:
                return items
        return []

    info = await _run_extract(f"ytsearch{safe_limit}:{safe_kind} {clean_region}", flat=True, extra={"playlistend": safe_limit}, playlist_end=safe_limit)
    return _normalize_entries(info, safe_kind, safe_limit)


async def search_ytdlp(query: str, limit: int) -> list[dict[str, Any]]:
    """Search YouTube videos via yt-dlp flat extraction with graceful empty fallback."""
    safe_limit = max(1, min(limit, 60))
    info = await _run_extract(f"ytsearch{safe_limit}:{query}", flat=True, extra={"playlistend": safe_limit}, playlist_end=safe_limit)
    return _normalize_entries(info, "search", safe_limit)


async def fetch_comments_ytdlp(video_id: str, limit: int = 25) -> list[dict[str, Any]]:
    """Best-effort comment extraction via yt-dlp when installed."""
    safe_limit = max(1, min(limit, 100))
    info = await _run_extract(f"{_WATCH_BASE}{video_id}", extra={"getcomments": True, "extractor_args": {"youtube": {"max_comments": [str(safe_limit)]}}})
    raw = info.get("comments") if isinstance(info, dict) else None
    if not isinstance(raw, list):
        return []
    return [
        {
            "id": str(c.get("id") or ""),
            "author": str(c.get("author") or ""),
            "text": str(c.get("text") or ""),
            "likes": int(c.get("like_count") or 0),
            "published_at": str(c.get("timestamp") or c.get("_time_text") or ""),
            "pinned": bool(c.get("is_pinned", False)),
            "parent": str(c.get("parent") or "root"),
        }
        for c in raw[:safe_limit]
        if isinstance(c, dict)
    ]
