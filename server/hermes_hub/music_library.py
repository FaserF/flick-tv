"""Music offline download manager, duration validator, synced playlists & Music Settings parity store."""

from __future__ import annotations

import asyncio
import hashlib
import logging
import os
import time
from typing import Any

import aiohttp
from aiohttp import web
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from .auth import request_user
from .config import DATA_DIR, SESSION_SECRET
from .music_extensions import run_music_hook
from .pg_state import read_namespace_map, register_state_file, write_namespace_map
from .security import is_safe_url

log = logging.getLogger("hub.music_library")
music_library_routes = web.RouteTableDef()

OFFLINE_LIBRARY_FILE = os.path.join(DATA_DIR, "hermes_music_offline_library.json")
HERMES_MUSIC_SETTINGS_FILE = os.path.join(DATA_DIR, "hermes_music_settings.json")
register_state_file("hermes_music_offline_library", OFFLINE_LIBRARY_FILE)
register_state_file("hermes_music_settings", HERMES_MUSIC_SETTINGS_FILE)
OFFLINE_CACHE_DIR = os.path.join(DATA_DIR, "hermes_music_downloads")

DEFAULT_HERMES_MUSIC_SETTINGS: dict[str, Any] = {
    "look": "immersive",
    "immersive_cover_scale": 0.45,
    "immersive_fullscreen_cover": False,
    "amoled_black": False,
    "accent_color": "#1DB954",
    "header_font": "system",
    "wallpaper_theme": "dynamic_blur",
    "account_mode": "spotify",
    "autoplay": True,
    "continue_after_playlist": False,
    "continue_after_closing": True,
    "data_saver": False,
    "battery_saver": False,
    "crossfade_ms": 2000,
    "gapless": True,
    "sponsorblock_enabled": True,
    "live_radio_enabled": False,
    "ytm_audio_source": "web_or_extension",
    "local_files_enabled": True,
    "hidden_song_uris": [],
    "podcast_speed": 1.0,
    "lyrics_auto_romanize": True,
    "lyrics_translation_lang": "",
    "lossless_wifi_only": True,
    "download_format": "FLAC",
    "download_wifi_only": True,
    "encrypt_offline": True,
    "wifi_only_lyrics_badge": True,
    "extension_startup_check": True,
    "extension_repos": [],
    "preload_lookahead": 2,
    "stream_cache_max_mb": 512,
    "stream_cache_max_files": 25,
    "stream_cache_ttl_hours": 24,
    "stream_format_mode": "auto",
    "stream_quality": "high",
    "mdns_connect_enabled": True,
    "count_extension_plays": True,
}


def _read_json(path: str) -> dict[str, Any]:
    ns = "hermes_music_offline_library" if path == OFFLINE_LIBRARY_FILE else "hermes_music_settings"
    return read_namespace_map(ns, path)


def _write_json(path: str, data: dict[str, Any]) -> None:
    ns = "hermes_music_offline_library" if path == OFFLINE_LIBRARY_FILE else "hermes_music_settings"
    write_namespace_map(ns, path, data)


def get_hermes_music_settings(user_id: str | None) -> dict[str, Any]:
    uid = str(user_id or "default")
    saved = _read_json(HERMES_MUSIC_SETTINGS_FILE).get(uid)
    return {**DEFAULT_HERMES_MUSIC_SETTINGS, **(saved if isinstance(saved, dict) else {})}


def update_hermes_music_settings(user_id: str | None, patch: dict[str, Any]) -> dict[str, Any]:
    uid = str(user_id or "default")
    store = _read_json(HERMES_MUSIC_SETTINGS_FILE)
    cur = get_hermes_music_settings(uid)
    for k, v in patch.items():
        if k in DEFAULT_HERMES_MUSIC_SETTINGS:
            if k == "immersive_cover_scale":
                cur[k] = max(0.0, min(0.45, float(v)))
            else:
                cur[k] = v
    store[uid] = cur
    _write_json(HERMES_MUSIC_SETTINGS_FILE, store)
    return cur


def _user_offline_key(uid: str) -> bytes:
    salt = os.getenv("HERMES_MUSIC_OFFLINE_KEY", "").strip().encode() or SESSION_SECRET
    return hashlib.sha256(salt + b":hermes_music-offline:" + uid.encode("utf-8")).digest()


def _encrypt_offline_bytes(uid: str, item_id: str, plaintext: bytes) -> bytes:
    nonce = os.urandom(12)
    ct = AESGCM(_user_offline_key(uid)).encrypt(nonce, plaintext, item_id.encode("utf-8"))
    return b"HERMESE1" + nonce + ct


def _decrypt_offline_bytes(uid: str, item_id: str, blob: bytes) -> bytes:
    if not blob.startswith(b"HERMESE1") or len(blob) <= 20:
        return blob
    nonce = blob[8:20]
    ct = blob[20:]
    return AESGCM(_user_offline_key(uid)).decrypt(nonce, ct, item_id.encode("utf-8"))


async def _fetch_offline_bytes(url: str) -> bytes | None:
    async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=20.0)) as session:
        async with session.get(url, allow_redirects=False) as resp:
            if resp.status < 400:
                return await resp.read()
    return None


async def queue_offline_download(user_id: str | None, track: dict[str, Any], quality: str = "FLAC") -> dict[str, Any]:
    """Resolve download-source extensions, validate duration/URL match, and register offline record."""
    uid = str(user_id or "default")
    answers = await run_music_hook(uid, "download-source", {"track": track, "quality": quality}, first_answer_only=True)
    if not answers:
        return {"ok": False, "error": "No active download-source extension returned files"}

    ans = answers[0]
    res = ans.get("result")
    files = res if isinstance(res, list) else (res.get("files") if isinstance(res, dict) else [])
    if not isinstance(files, list) or not files:
        return {"ok": False, "error": "Download extension returned empty file list"}

    best = files[0] if isinstance(files[0], dict) else {}
    url = str(best.get("url") or "").strip()
    ok, reason = is_safe_url(url, allow_tailnet=True)
    if not ok:
        return {"ok": False, "error": f"Blocked unsafe download host: {reason}"}

    expected_ms = int(track.get("durationMs") or 0)
    actual_ms = int(best.get("durationMs") or expected_ms)
    if expected_ms > 0 and actual_ms > 0 and abs(expected_ms - actual_ms) > 15000:
        return {"ok": False, "error": "Rejected download: file duration does not match song length"}

    track_id = str(track.get("id") or track.get("uri") or int(time.time()))
    safe_id = "".join(c if c.isalnum() or c in "-_" else "_" for c in track_id)[:64]
    out_dir = os.path.join(OFFLINE_CACHE_DIR, uid)
    os.makedirs(out_dir, exist_ok=True)
    ext_fmt = str(best.get("format") or quality or "flac").lower()[:8]
    local_path = os.path.join(out_dir, f"{safe_id}.{ext_fmt}")
    enc_path = f"{local_path}.enc"
    encrypt_enabled = bool(get_hermes_music_settings(uid).get("encrypt_offline", True))

    bytes_written = 0
    encrypted_written = False
    try:
        data = await _fetch_offline_bytes(url)
        if data is not None:
            def _write_offline() -> bool:
                if encrypt_enabled:
                    blob = _encrypt_offline_bytes(uid, safe_id, data)
                    with open(enc_path, "wb") as f:
                        f.write(blob)
                    if os.path.isfile(local_path):
                        os.remove(local_path)
                    return True
                with open(local_path, "wb") as f:
                    f.write(data)
                if os.path.isfile(enc_path):
                    os.remove(enc_path)
                return False

            encrypted_written = await asyncio.to_thread(_write_offline)
            bytes_written = len(data)
    except Exception as exc:
        log.debug("Offline file download note for %s: %s", safe_id, exc)

    lib = _read_json(OFFLINE_LIBRARY_FILE)
    items: list[dict[str, Any]] = [x for x in (lib.get(uid) or []) if x.get("id") != safe_id]
    entry = {
        "id": safe_id,
        "title": str(track.get("title") or "Track"),
        "artist": str(track.get("artist") or ""),
        "album": str(track.get("album") or ""),
        "uri": str(track.get("uri") or ""),
        "cover": str(track.get("cover") or ""),
        "format": ext_fmt.upper(),
        "provider": ans["extension_name"],
        "bytes": bytes_written,
        "encrypted": encrypted_written,
        "local_cached": bytes_written > 0,
        "downloaded_at": int(time.time()),
    }
    lib[uid] = [entry, *items]
    _write_json(OFFLINE_LIBRARY_FILE, lib)
    return {"ok": True, "item": entry}


@music_library_routes.get("/api/v1/hermes_music/settings")
async def api_get_hermes_music_settings(request: web.Request) -> web.Response:
    return web.json_response({"ok": True, "settings": get_hermes_music_settings(request_user(request))})


@music_library_routes.patch("/api/v1/hermes_music/settings")
async def api_patch_hermes_music_settings(request: web.Request) -> web.Response:
    body = await request.json()
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)
    updated = update_hermes_music_settings(request_user(request), body)
    return web.json_response({"ok": True, "settings": updated})


@music_library_routes.get("/api/v1/hermes_music/downloads")
async def api_get_hermes_music_downloads(request: web.Request) -> web.Response:
    uid = str(request_user(request) or "default")
    return web.json_response({"ok": True, "downloads": _read_json(OFFLINE_LIBRARY_FILE).get(uid) or []})


@music_library_routes.post("/api/v1/hermes_music/downloads")
async def api_post_hermes_music_download(request: web.Request) -> web.Response:
    body = await request.json()
    track = body.get("track") if isinstance(body, dict) and isinstance(body.get("track"), dict) else body
    if not isinstance(track, dict):
        return web.json_response({"error": "track object required"}, status=400)
    settings = get_hermes_music_settings(request_user(request))
    if settings.get("download_wifi_only") and isinstance(body, dict) and body.get("on_wifi") is False and not body.get("allow_cellular"):
        return web.json_response({"ok": False, "error": "Offline downloads paused: Wi-Fi required by settings"}, status=409)
    quality = str((body or {}).get("quality") or settings["download_format"])
    res = await queue_offline_download(request_user(request), track, quality=quality)
    return web.json_response(res, status=200 if res.get("ok") else 400)


@music_library_routes.get("/api/v1/hermes_music/downloads/{item_id}/file")
async def api_stream_hermes_music_download(request: web.Request) -> web.StreamResponse:
    """Stream locally cached offline audio file (decrypting AES-GCM blobs transparently)."""
    uid = str(request_user(request) or "default")
    iid = request.match_info["item_id"]
    safe_id = "".join(c if c.isalnum() or c in "-_" else "_" for c in iid)[:64]
    lib = _read_json(OFFLINE_LIBRARY_FILE).get(uid) or []
    rec = next((x for x in lib if isinstance(x, dict) and x.get("id") == safe_id), None)
    if rec is None:
        return web.json_response({"error": "offline track not found"}, status=404)
    ext_fmt = str(rec.get("format") or "flac").lower()[:8]
    user_dir = os.path.realpath(os.path.join(OFFLINE_CACHE_DIR, uid))
    fpath = os.path.realpath(os.path.join(user_dir, f"{safe_id}.{ext_fmt}"))
    enc_path = os.path.realpath(f"{fpath}.enc")
    if enc_path.startswith(user_dir + os.sep) and os.path.isfile(enc_path):
        def _read_enc() -> bytes:
            with open(enc_path, "rb") as f:
                return f.read()

        raw_blob = await asyncio.to_thread(_read_enc)
        plaintext = _decrypt_offline_bytes(uid, safe_id, raw_blob)
        mime = {"mp3": "audio/mpeg", "flac": "audio/flac", "ogg": "audio/ogg", "m4a": "audio/mp4"}.get(ext_fmt, "application/octet-stream")
        return web.Response(body=plaintext, content_type=mime)
    if not fpath.startswith(user_dir + os.sep) or not os.path.isfile(fpath):
        return web.json_response({"error": "cached audio file missing"}, status=404)
    return web.FileResponse(fpath)


@music_library_routes.delete("/api/v1/hermes_music/downloads/{item_id}")
async def api_delete_hermes_music_download(request: web.Request) -> web.Response:
    uid = str(request_user(request) or "default")
    iid = request.match_info["item_id"]
    safe_id = "".join(c if c.isalnum() or c in "-_" else "_" for c in iid)[:64]
    lib = _read_json(OFFLINE_LIBRARY_FILE)
    existing = lib.get(uid) or []
    removed = [x for x in existing if isinstance(x, dict) and x.get("id") in (iid, safe_id)]
    lib[uid] = [x for x in existing if not (isinstance(x, dict) and x.get("id") in (iid, safe_id))]
    _write_json(OFFLINE_LIBRARY_FILE, lib)
    user_dir = os.path.realpath(os.path.join(OFFLINE_CACHE_DIR, uid))
    for rec in removed:
        ext_fmt = str(rec.get("format") or "flac").lower()[:8]
        fpath = os.path.realpath(os.path.join(user_dir, f"{rec.get('id', safe_id)}.{ext_fmt}"))
        for candidate in (fpath, f"{fpath}.enc"):
            if candidate.startswith(user_dir + os.sep) and os.path.isfile(candidate):
                try:
                    os.remove(candidate)
                except OSError as exc:
                    log.debug("Failed deleting offline file %s: %s", candidate, exc)
    return web.json_response({"ok": True, "downloads": lib[uid]})
