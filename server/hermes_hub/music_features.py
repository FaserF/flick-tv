"""Advanced Hermes Music features: Smart Cache, DSP presets, DJ mode, Extension Debug Journal & Backup."""

from __future__ import annotations

import base64
import json
import shutil
import time
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import DATA_DIR

music_features_routes = web.RouteTableDef()

_USER_PREFS: dict[str, dict[str, Any]] = {}
_EXT_JOURNAL: dict[str, list[dict[str, Any]]] = {}
_SKIP_COUNTERS: dict[str, dict[str, int]] = {}

DSP_SCENES: list[str] = [
    "flat", "bass_boost", "vocal_clarity", "studio_warm", "club", "concert_hall",
    "acoustic", "electronic", "hiphop", "rock", "jazz", "classical",
    "late_night", "podcast", "car_audio", "headphone_reference", "stereo_wide",
    "crossfeed", "8d_panning", "vocal_remover", "reverb_room", "compressor_punch",
    "loudness_maximizer", "tape_saturation",
]


def _uid(request: web.Request) -> str:
    return str(request_user(request) or "default")


def compute_smart_cache_budget_mb(free_disk_gb: float | None = None) -> int:
    """Scale Smart Cache dynamically (up to 5 GB when free, <= 2 GB when space is tight)."""
    if free_disk_gb is None:
        try:
            usage = shutil.disk_usage(DATA_DIR)
            free_disk_gb = usage.free / (1024 ** 3)
        except OSError:
            free_disk_gb = 10.0
    if free_disk_gb >= 20.0:
        return 5120
    if free_disk_gb >= 8.0:
        return 2048
    return max(512, int(free_disk_gb * 128))


def verify_track_duration(stream_ms: int, catalog_ms: int, tolerance_ms: int = 8000) -> dict[str, Any]:
    """Verify stream duration against catalog metadata to catch wrong recordings."""
    if catalog_ms <= 0 or stream_ms <= 0:
        return {"valid": True, "delta_ms": 0}
    delta = abs(stream_ms - catalog_ms)
    return {"valid": delta <= tolerance_ms, "delta_ms": delta, "tolerance_ms": tolerance_ms}


def smart_shuffle_tracks(tracks: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Reorder tracks with artist spacing so identical artists do not cluster."""
    buckets: dict[str, list[dict[str, Any]]] = {}
    for t in tracks:
        artist = str(t.get("artist") or "unknown").lower()
        buckets.setdefault(artist, []).append(t)
    ordered: list[dict[str, Any]] = []
    while any(buckets.values()):
        for artist in list(buckets.keys()):
            if buckets[artist]:
                ordered.append(buckets[artist].pop(0))
            if not buckets[artist]:
                del buckets[artist]
    return ordered


@music_features_routes.get("/api/music/cache/plan")
async def get_smart_cache_plan(request: web.Request) -> web.Response:
    """Return Smart Cache budget and predictive prefetch targets."""
    return web.json_response({
        "max_cache_mb": compute_smart_cache_budget_mb(),
        "prefetch_targets": ["next_track", "active_queue", "visible_home_rows", "top_played"],
        "offline_first": True,
    })


@music_features_routes.post("/api/music/track/check")
async def check_track_stream(request: web.Request) -> web.Response:
    """Validate stream duration against catalog duration and record skip heuristics."""
    body = await request.json() if request.can_read_body else {}
    uid = _uid(request)
    track_id = str(body.get("track_id") or "")
    res = verify_track_duration(int(body.get("stream_ms") or 0), int(body.get("catalog_ms") or 0))
    if body.get("skipped") and track_id:
        counts = _SKIP_COUNTERS.setdefault(uid, {})
        counts[track_id] = counts.get(track_id, 0) + 1
        res["auto_skip_recommended"] = counts[track_id] >= 3
    return web.json_response(res)


@music_features_routes.get("/api/music/dsp/scenes")
async def list_dsp_scenes(request: web.Request) -> web.Response:
    """Return available DSP effect scenes, EQ bands, and optional DJ voice pack metadata."""
    return web.json_response({
        "eq_bands_hz": [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000],
        "scenes": DSP_SCENES,
        "loudness_targets": ["quiet", "normal", "loud"],
        "dj_voice_pack": {
            "id": "kittentts-2-pico",
            "optional_download": True,
            "fallback": "android_tts_or_hub_tts",
        },
    })


@music_features_routes.post("/api/music/dj/session")
async def configure_dj_session(request: web.Request) -> web.Response:
    """Configure AI Playlist & DJ mode (vibe, energy, mood, and TTS voice mode)."""
    body = await request.json() if request.can_read_body else {}
    uid = _uid(request)
    prefs = _USER_PREFS.setdefault(uid, {})
    dj = {
        "vibe": str(body.get("vibe") or "chill"),
        "energy": float(body.get("energy") or 0.6),
        "mood": str(body.get("mood") or "focus"),
        "voice_mode": str(body.get("voice_mode") or "hub_tts"),
        "updated_at": time.time(),
    }
    prefs["dj"] = dj
    return web.json_response({"ok": True, "dj": dj})


@music_features_routes.post("/api/music/extensions/journal")
async def append_extension_journal(request: web.Request) -> web.Response:
    """Record an extension request/timing entry for the per-extension debug console."""
    body = await request.json() if request.can_read_body else {}
    uid = _uid(request)
    entry = {
        "extension_id": str(body.get("extension_id") or "unknown"),
        "op": str(body.get("op") or "resolve"),
        "ok": bool(body.get("ok", True)),
        "latency_ms": int(body.get("latency_ms") or 0),
        "tier": str(body.get("tier") or "high"),
        "ts": time.time(),
    }
    journal = _EXT_JOURNAL.setdefault(uid, [])
    journal.append(entry)
    if len(journal) > 200:
        del journal[:-200]
    return web.json_response({"ok": True, "count": len(journal)})


@music_features_routes.get("/api/music/extensions/journal")
async def get_extension_journal(request: web.Request) -> web.Response:
    """Return per-extension debug console entries and priority settings."""
    uid = _uid(request)
    return web.json_response({
        "entries": _EXT_JOURNAL.get(uid, []),
        "parallel_fallback_delay_ms": 1200,
    })


@music_features_routes.post("/api/music/backup/export")
async def export_backup_code(request: web.Request) -> web.Response:
    """Export user music settings, looks, DSP presets, and profiles as JSON + shareable code."""
    body = await request.json() if request.can_read_body else {}
    uid = _uid(request)
    payload = _USER_PREFS.setdefault(uid, {})
    if isinstance(body, dict) and body:
        payload.update(body)
    raw = json.dumps(payload, separators=(",", ":"), sort_keys=True).encode("utf-8")
    code = base64.urlsafe_b64encode(raw).decode("ascii")
    return web.json_response({"backup": payload, "code": code})


@music_features_routes.post("/api/music/backup/import")
async def import_backup_code(request: web.Request) -> web.Response:
    """Restore music settings, looks, DSP presets, and profiles from a backup code."""
    body = await request.json() if request.can_read_body else {}
    uid = _uid(request)
    code = str(body.get("code") or "").strip()
    try:
        decoded = json.loads(base64.urlsafe_b64decode(code.encode("ascii")).decode("utf-8"))
        if not isinstance(decoded, dict):
            raise TypeError("Backup payload must be a JSON object")
    except (ValueError, TypeError, json.JSONDecodeError) as exc:
        return web.json_response({"error": f"invalid_backup_code: {exc}"}, status=400)
    _USER_PREFS[uid] = decoded
    return web.json_response({"ok": True, "restored_keys": list(decoded.keys())})
