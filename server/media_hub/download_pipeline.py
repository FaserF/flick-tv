# SPDX-License-Identifier: GPL-3.0-only
"""Lossless download remux (DASH/ALAC -> FLAC) and embedded metadata/lyrics tag pipeline."""

from __future__ import annotations

import asyncio
import logging
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

_LOGGER = logging.getLogger("media_hub.download_pipeline")


def detect_stream_packaging(stream_url: str, codec: str = "", mime_type: str = "") -> dict[str, Any]:
    """Inspect stream URL, codec, and MIME type for DASH/ALAC packaging and remux eligibility."""
    parsed = urlparse((stream_url or "").strip())
    low_path = parsed.path.lower()
    low_q = parsed.query.lower()
    low_codec = (codec or "").strip().lower()
    low_mime = (mime_type or "").strip().lower()

    is_dash = (
        low_path.endswith(".mpd")
        or "format=dash" in low_q
        or "dash+xml" in low_mime
        or low_codec == "dash"
    )
    is_alac = (
        low_codec == "alac"
        or "alac" in low_path
        or "alac" in low_q
        or (low_path.endswith(".m4a") and "lossless" in low_q)
    )
    is_flac = low_codec == "flac" or low_path.endswith(".flac") or "audio/flac" in low_mime

    if is_dash:
        mode = "dash_to_flac"
    elif is_alac:
        mode = "alac_to_flac"
    elif is_flac:
        mode = "passthrough_flac"
    else:
        mode = "passthrough"

    return {
        "is_dash": is_dash,
        "is_alac": is_alac,
        "is_flac": is_flac,
        "remux_mode": mode,
        "needs_remux": is_dash or is_alac,
    }


def build_ffmpeg_remux_args(
    source_url: str,
    output_path: str,
    *,
    remux_mode: str = "dash_to_flac",
    headers: dict[str, str] | None = None,
    metadata: dict[str, str] | None = None,
) -> list[str]:
    """Build deterministic ffmpeg arguments for DASH-to-FLAC or ALAC-to-FLAC remuxing."""
    cmd = ["ffmpeg", "-hide_banner", "-loglevel", "error", "-y"]
    if headers:
        hdr_blob = "".join(f"{k}: {v}\r\n" for k, v in headers.items() if k and v is not None)
        if hdr_blob:
            cmd.extend(["-headers", hdr_blob])
    cmd.extend(["-i", source_url, "-vn"])
    if remux_mode in ("dash_to_flac", "alac_to_flac"):
        cmd.extend(["-c:a", "flac", "-compression_level", "5"])
    else:
        cmd.extend(["-c:a", "copy"])
    for key, val in (metadata or {}).items():
        if key and val:
            cmd.extend(["-metadata", f"{key}={val}"])
    cmd.append(output_path)
    return cmd


def _format_synced_lrc(lines: list[dict[str, Any]]) -> str:
    rows: list[str] = []
    for ln in lines:
        txt = str(ln.get("original") or ln.get("text") or "").strip()
        if not txt:
            continue
        ts = max(0, int(ln.get("start_ms") or 0))
        mins = ts // 60_000
        secs = (ts % 60_000) // 1_000
        cs = (ts % 1_000) // 10
        rows.append(f"[{mins:02d}:{secs:02d}.{cs:02d}]{txt}")
    return "\n".join(rows)


def build_tag_pipeline_metadata(
    track: dict[str, Any],
    *,
    container: str = "flac",
    lyrics_plain: str = "",
    lyrics_lines: list[dict[str, Any]] | None = None,
    artwork_url: str = "",
) -> dict[str, Any]:
    """Build cross-container embedded metadata & lyrics tag descriptors (ID3/Vorbis/MP4)."""
    title = str(track.get("title") or "").strip()
    artist = str(track.get("artist") or "").strip()
    album = str(track.get("album") or "").strip()
    isrc = str(track.get("isrc") or "").strip()
    year = str(track.get("year") or "").strip()
    track_number = int(track.get("track_number") or 0)
    art = (artwork_url or str(track.get("artwork_url") or track.get("artwork") or "")).strip()

    synced_lines = [ln for ln in (lyrics_lines or []) if isinstance(ln, dict)]
    synced_lrc = _format_synced_lrc(synced_lines)
    unsynced = (lyrics_plain or "\n".join(str(ln.get("original") or "") for ln in synced_lines)).strip()
    sylt_frames = [
        {"timestamp_ms": max(0, int(ln.get("start_ms") or 0)), "text": str(ln.get("original") or "").strip()}
        for ln in synced_lines
        if str(ln.get("original") or "").strip()
    ]

    low_container = (container or "flac").strip().lower()
    if low_container in ("mp3", "id3"):
        active_format = "id3v2.4"
    elif low_container in ("m4a", "mp4", "alac", "aac"):
        active_format = "mp4"
    else:
        active_format = "vorbis"

    return {
        "active_format": active_format,
        "container": low_container,
        "id3": {
            "TIT2": title,
            "TPE1": artist,
            "TALB": album,
            "TSRC": isrc,
            "TDRC": year,
            "TRCK": str(track_number) if track_number > 0 else "",
            "USLT": unsynced,
            "SYLT": sylt_frames,
            "APIC": {"url": art, "mime": "image/jpeg", "type": 3} if art else None,
        },
        "vorbis": {
            "TITLE": title,
            "ARTIST": artist,
            "ALBUM": album,
            "ISRC": isrc,
            "DATE": year,
            "TRACKNUMBER": str(track_number) if track_number > 0 else "",
            "LYRICS": synced_lrc or unsynced,
            "UNSYNCEDLYRICS": unsynced,
            "PICTURE": {"url": art, "block_type": "METADATA_BLOCK_PICTURE"} if art else None,
        },
        "mp4": {
            "\u00a9nam": title,
            "\u00a9ART": artist,
            "\u00a9alb": album,
            "\u00a9day": year,
            "\u00a9lyr": synced_lrc or unsynced,
            "covr": {"url": art} if art else None,
        },
    }


async def remux_to_flac_file(
    source_url: str,
    output_path: Path,
    *,
    remux_mode: str = "dash_to_flac",
    headers: dict[str, str] | None = None,
    metadata: dict[str, str] | None = None,
    timeout_s: float = 120.0,
) -> bool:
    """Execute server-side ffmpeg DASH/ALAC -> FLAC remux to ``output_path``."""
    output_path.parent.mkdir(parents=True, exist_ok=True)
    cmd = build_ffmpeg_remux_args(
        source_url,
        str(output_path),
        remux_mode=remux_mode,
        headers=headers,
        metadata=metadata,
    )
    try:
        proc = await asyncio.create_subprocess_exec(
            *cmd,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
        )
        await asyncio.wait_for(proc.communicate(), timeout=timeout_s)
        return proc.returncode == 0 and output_path.is_file()
    except (OSError, TimeoutError) as exc:
        _LOGGER.warning("FLAC remux failed (%s): %s", remux_mode, exc)
        return False
