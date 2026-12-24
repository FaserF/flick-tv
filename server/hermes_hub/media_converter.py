"""Media compatibility scanner, Arr import webhook & Dell auto-conversion dispatcher."""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import json
import logging
import os
import time
from typing import Any

import aiohttp
from aiohttp import web

from .audio_upgrade import schedule_ja_only_check
from .auth import request_user
from .config import HA_INTERNAL_URL, JELLYFIN_INTERNAL_URL
from .smart_home import call_ha_mcp_service
from .telegram_notify import send_telegram

log = logging.getLogger("hub.media_converter")
media_converter_routes = web.RouteTableDef()

TOPIC_MEDIA = 305747
JELLYFIN_API_KEY = os.environ.get("JELLYFIN_API_KEY", "").strip()
MCPHUB_URL = os.environ.get("MCPHUB_INTERNAL_URL", os.environ.get("MCPHUB_URL", "http://mcphub:3000")).rstrip("/")
DELL_HOST = os.environ.get("DELL_WORKER_HOST", "127.0.0.1")
DELL_MAC = os.environ.get("DELL_WORKER_MAC", "").strip()
DELL_WOL_TARGET = os.environ.get("DELL_WOL_TARGET", "").strip()
WEBHOOK_HMAC_SECRET = os.environ.get("WEBHOOK_HMAC_SECRET", "").strip()
QUEUE_FILE = os.path.join(os.environ.get("HUB_DATA_DIR", "/data"), "media_convert", "queue.json")

INCOMPATIBLE_VIDEO_CODECS = {"av1", "vc1", "mpeg2video", "wmv3", "msmpeg4"}
_QUEUE_LOCK = asyncio.Lock()
_DISPATCH_TASK: asyncio.Task[Any] | None = None
_STATE: dict[str, Any] = {
    "queued": [],
    "in_progress": [],
    "completed": [],
    "failed": [],
    "last_scan_at": 0.0,
    "last_dispatch_at": 0.0,
    "last_error": "",
}


def _is_incompatible_stream(video_stream: dict[str, Any]) -> tuple[bool, str]:
    codec = str(video_stream.get("Codec") or "").strip().lower()
    bit_depth = int(video_stream.get("BitDepth") or 0)
    if codec in INCOMPATIBLE_VIDEO_CODECS:
        return True, f"codec={codec}"
    if codec in ("h264", "avc", "x264") and bit_depth >= 10:
        return True, f"codec={codec}-hi10p({bit_depth}bit)"
    return False, ""


def _load_queue_locked() -> None:
    if not os.path.exists(QUEUE_FILE):
        return
    try:
        with open(QUEUE_FILE, encoding="utf-8") as fh:
            data = json.load(fh)
        if isinstance(data, dict):
            for k in ("queued", "in_progress", "completed", "failed"):
                if isinstance(data.get(k), list):
                    _STATE[k] = data[k]
            _STATE["last_scan_at"] = float(data.get("last_scan_at") or 0.0)
            _STATE["last_dispatch_at"] = float(data.get("last_dispatch_at") or 0.0)
    except Exception as exc:
        log.warning("Failed loading media convert queue %s: %s", QUEUE_FILE, exc)


def _save_queue_locked() -> None:
    try:
        os.makedirs(os.path.dirname(QUEUE_FILE), exist_ok=True)
        tmp = f"{QUEUE_FILE}.tmp"
        with open(tmp, "w", encoding="utf-8") as fh:
            json.dump(_STATE, fh, indent=2)
        os.replace(tmp, QUEUE_FILE)
    except Exception as exc:
        log.warning("Failed saving media convert queue %s: %s", QUEUE_FILE, exc)


async def enqueue_incompatible_path(
    path: str,
    item_id: str = "",
    reason: str = "",
    title: str = "",
) -> bool:
    """Queue a media path for Dell worker H.264 8-bit conversion without duplicates."""
    clean_path = (path or "").strip()
    if not clean_path:
        return False
    async with _QUEUE_LOCK:
        _load_queue_locked()
        existing_paths = {x.get("path") for x in _STATE["queued"] + _STATE["in_progress"]}
        if clean_path in existing_paths:
            return False
        _STATE["queued"].append(
            {
                "path": clean_path,
                "item_id": item_id,
                "title": title or os.path.basename(clean_path),
                "reason": reason or "incompatible_codec",
                "queued_at": time.time(),
            }
        )
        _save_queue_locked()
    _schedule_dispatch()
    return True


def _schedule_dispatch() -> None:
    global _DISPATCH_TASK
    try:
        loop = asyncio.get_running_loop()
    except RuntimeError:
        return
    if _DISPATCH_TASK is None or _DISPATCH_TASK.done():
        _DISPATCH_TASK = loop.create_task(_ensure_dell_awake_and_notify())


async def _is_dell_online() -> bool:
    try:
        _, writer = await asyncio.wait_for(asyncio.open_connection(DELL_HOST, 22), timeout=2.5)
        writer.close()
        await writer.wait_closed()
        return True
    except Exception:
        return False


TDARR_INTERNAL_URL = os.environ.get("TDARR_INTERNAL_URL", "http://tdarr:8265").rstrip("/")


async def _trigger_tdarr_scan() -> None:
    """Trigger Tdarr library scan so DellPrecisionNode picks up new incompatible files."""
    timeout = aiohttp.ClientTimeout(total=5.0)
    try:
        async with aiohttp.ClientSession(timeout=timeout) as session:
            for lib_id in ("tv_library", "movies_library"):
                await session.post(
                    f"{TDARR_INTERNAL_URL}/api/v2/scan-files",
                    json={"data": {"scanConfig": {"dbID": lib_id, "arrayOrPath": "", "mode": "scanFolderWatcher"}}},
                )
    except Exception as exc:
        log.debug("Tdarr scan trigger failed: %s", exc)


async def _ensure_dell_awake_and_notify() -> None:
    """Wake Dell via Home Assistant openwrt.wake_on_lan whenever queued jobs wait."""
    async with _QUEUE_LOCK:
        _load_queue_locked()
        if not _STATE["queued"]:
            return
        _STATE["last_dispatch_at"] = time.time()
        _save_queue_locked()

    await _trigger_tdarr_scan()
    if await _is_dell_online():
        return
    try:
        await call_ha_mcp_service(
            "openwrt",
            "wake_on_lan",
            "",
            {"target": DELL_WOL_TARGET, "mac": DELL_MAC, "interface": "br-lan"},
        )
        log.info("Sent OpenWrt WoL packet to Dell worker %s for media conversion queue", DELL_MAC)
    except Exception as exc:
        log.warning("Failed sending WoL to Dell via HA (%s): %s", HA_INTERNAL_URL, exc)


async def scan_jellyfin_incompatible() -> list[dict[str, str]]:
    """Query Jellyfin local DB API in pages for AV1/Hi10P/legacy codecs (zero Drive scan)."""
    if not JELLYFIN_API_KEY:
        raise RuntimeError("JELLYFIN_API_KEY is not configured")
    headers = {
        "Authorization": (
            f'MediaBrowser Client="JarvisConverter", Device="JarvisConverter", '
            f'DeviceId="converter", Version="1.0", Token="{JELLYFIN_API_KEY}"'
        )
    }
    found: list[dict[str, str]] = []
    page_size = 200
    timeout = aiohttp.ClientTimeout(total=240, sock_read=35)
    sem = asyncio.Semaphore(3)

    async def _fetch_page(session: aiohttp.ClientSession, start: int) -> dict[str, Any]:
        url = (
            f"{JELLYFIN_INTERNAL_URL}/Items"
            f"?Recursive=true&IncludeItemTypes=Episode,Movie"
            f"&Fields=Path,MediaSources,SeriesName&StartIndex={start}&Limit={page_size}"
        )
        async with sem:
            async with session.get(url, headers=headers) as resp:
                if resp.status != 200:
                    raise RuntimeError(f"Jellyfin returned HTTP {resp.status}")
                return await resp.json()

    async with aiohttp.ClientSession(timeout=timeout) as session:
        first = await _fetch_page(session, 0)
        total = int(first.get("TotalRecordCount") or 0)
        batches = [first]
        if total > page_size:
            starts = list(range(page_size, total, page_size))
            batches.extend(await asyncio.gather(*[_fetch_page(session, s) for s in starts]))

        for payload in batches:
            for item in payload.get("Items", []):
                path = str(item.get("Path") or "").strip()
                if not path:
                    continue
                for src in item.get("MediaSources") or []:
                    v_streams = [st for st in (src.get("MediaStreams") or []) if st.get("Type") == "Video"]
                    if not v_streams:
                        continue
                    bad, reason = _is_incompatible_stream(v_streams[0])
                    if bad:
                        found.append(
                            {
                                "item_id": str(item.get("Id") or ""),
                                "path": path,
                                "title": f"{item.get('SeriesName') or item.get('Name') or ''} ({reason})".strip(),
                                "reason": reason,
                            }
                        )
                    break
    return found


def _verify_webhook_hmac(raw_body: bytes, request: web.Request) -> bool:
    secret = os.environ.get("WEBHOOK_HMAC_SECRET", WEBHOOK_HMAC_SECRET).strip()
    if not secret:
        return False
    sig = (
        request.headers.get("X-Webhook-Signature")
        or request.headers.get("X-Hub-Signature-256")
        or ""
    ).strip()
    if sig.lower().startswith("sha256="):
        sig = sig[7:].strip()
    if not sig:
        return False
    expected = hmac.new(secret.encode("utf-8"), raw_body, hashlib.sha256).hexdigest()
    return hmac.compare_digest(expected, sig.lower())


def _is_authorized_caller(request: web.Request) -> bool:
    return bool(request_user(request))


def _sanitize_queue_items(items: list[dict[str, Any]]) -> list[dict[str, Any]]:
    sanitized: list[dict[str, Any]] = []
    for entry in items:
        if not isinstance(entry, dict):
            continue
        clean = {k: v for k, v in entry.items() if k != "path"}
        if "title" not in clean and entry.get("path"):
            clean["title"] = os.path.basename(str(entry["path"]))
        sanitized.append(clean)
    return sanitized


@media_converter_routes.get("/api/media/convert/status")
async def convert_status(request: web.Request) -> web.Response:
    """Return current auto-conversion queue status."""
    if not _is_authorized_caller(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    async with _QUEUE_LOCK:
        _load_queue_locked()
        public_state = {
            "queued": _sanitize_queue_items(_STATE["queued"]),
            "in_progress": _sanitize_queue_items(_STATE["in_progress"]),
            "completed": _sanitize_queue_items(_STATE["completed"]),
            "failed": _sanitize_queue_items(_STATE["failed"]),
            "last_scan_at": _STATE["last_scan_at"],
            "last_dispatch_at": _STATE["last_dispatch_at"],
            "last_error": _STATE["last_error"],
        }
        return web.json_response({"ok": True, **public_state})


@media_converter_routes.post("/api/media/convert/scan")
async def convert_scan(request: web.Request) -> web.Response:
    """Scan Jellyfin library metadata for incompatible files and enqueue them."""
    if not _is_authorized_caller(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        items = await scan_jellyfin_incompatible()
    except Exception as exc:
        log.warning("Jellyfin incompatible media scan failed: %s", exc)
        return web.json_response({"ok": False, "error": "scan_failed"}, status=500)

    added = 0
    for it in items:
        if await enqueue_incompatible_path(it["path"], it["item_id"], it["reason"], it["title"]):
            added += 1

    async with _QUEUE_LOCK:
        _load_queue_locked()
        _STATE["last_scan_at"] = time.time()
        _save_queue_locked()
        queued_total = len(_STATE["queued"])

    return web.json_response({"ok": True, "found": len(items), "added": added, "queued_total": queued_total})


@media_converter_routes.post("/api/media/convert/enqueue")
async def convert_enqueue(request: web.Request) -> web.Response:
    """Manually enqueue one or more paths for Dell H.264 8-bit conversion."""
    if not _is_authorized_caller(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON"}, status=400)
    paths = body.get("paths") or ([body["path"]] if body.get("path") else [])
    added = 0
    for p in paths:
        if await enqueue_incompatible_path(str(p), reason=str(body.get("reason") or "manual")):
            added += 1
    return web.json_response({"ok": True, "added": added})


@media_converter_routes.post("/api/webhook/arr_import")
async def arr_import_webhook(request: web.Request) -> web.Response:
    """Handle Sonarr/Radarr OnImport & OnDownload webhooks to auto-queue AV1/Hi10P."""
    raw_body = await request.read()
    if not (_is_authorized_caller(request) or _verify_webhook_hmac(raw_body, request)):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        payload = json.loads(raw_body.decode("utf-8"))
    except Exception:
        return web.json_response({"error": "Invalid JSON"}, status=400)

    event_type = str(payload.get("eventType") or "")
    if event_type == "Test":
        return web.json_response({"ok": True, "message": "arr_import webhook ready"})
    if event_type not in ("Download", "Grab", "Import", "EpisodeFileDelete", "Upgrade", "Rename", "SeriesAdd"):
        return web.json_response({"ok": True, "ignored": event_type})

    paths: list[str] = []
    if isinstance(payload.get("episodeFile"), dict) and payload["episodeFile"].get("path"):
        paths.append(str(payload["episodeFile"]["path"]))
    for ef in payload.get("episodeFiles") or []:
        if isinstance(ef, dict) and ef.get("path"):
            paths.append(str(ef["path"]))
    if isinstance(payload.get("movieFile"), dict) and payload["movieFile"].get("path"):
        paths.append(str(payload["movieFile"]["path"]))

    release_title = str((payload.get("release") or {}).get("releaseTitle") or "")
    media_info = (payload.get("episodeFile") or payload.get("movieFile") or {}).get("mediaInfo") or {}
    v_codec = str(media_info.get("videoCodec") or "").lower()
    v_depth = int(media_info.get("videoBitDepth") or 0)
    queued_now = 0
    for p in paths:
        suspect = (
            v_codec in INCOMPATIBLE_VIDEO_CODECS
            or ("av1" in f"{p} {release_title}".lower())
            or ("hi10" in f"{p} {release_title}".lower())
            or (v_codec in ("h264", "avc", "x264") and v_depth >= 10)
        )
        if suspect:
            if await enqueue_incompatible_path(
                p, reason=f"arr_import:{v_codec or 'filename'}", title=os.path.basename(p)
            ):
                queued_now += 1

    if queued_now > 0:
        try:
            send_telegram(
                f"🎬 <b>Auto-Konvertierung eingereiht</b>\n"
                f"<b>Dateien:</b> {queued_now} (AV1/Hi10P erkannt)\n"
                f"<i>Dell Worker konvertiert automatisch nach H.264 8-Bit + AAC.</i>",
                thread_id=TOPIC_MEDIA,
            )
        except Exception as exc:
            log.warning("Telegram convert alert failed: %s", exc)

    ja_upgrade_scheduled = schedule_ja_only_check(payload)

    return web.json_response(
        {
            "ok": True,
            "event": event_type,
            "checked": len(paths),
            "queued": queued_now,
            "ja_upgrade_scheduled": ja_upgrade_scheduled,
        }
    )
