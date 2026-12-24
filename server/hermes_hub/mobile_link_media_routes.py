"""REST endpoints for Phone Link notifications, SMS, calls, photos, files, and clipboard."""

from __future__ import annotations

import base64
import binascii
import logging
from typing import Any

from aiohttp import web

from .devices import normalize_device_id
from .mobile_link import (
    _CALL_LOGS,
    _NOTIFICATIONS,
    _SMS_MESSAGES,
    dispatch_mobile_command,
)
from .mobile_link_helpers import check_mobile_auth, is_verified_owner_request

log = logging.getLogger("hub.mobile_link.media")
mobile_media_routes = web.RouteTableDef()


def _owner_params(request: web.Request, extra: dict[str, Any] | None = None) -> dict[str, Any]:
    params: dict[str, Any] = {k: v for k, v in (extra or {}).items() if k != "_owner_authenticated"}
    if is_verified_owner_request(request):
        params["_owner_authenticated"] = True
    return params


def _dev_id(request: web.Request, body: dict[str, Any] | None = None) -> str | None:
    raw = (body or {}).get("device_id") or request.query.get("device_id") or request.headers.get("X-Device-Id")
    clean = str(raw or "").strip()
    return normalize_device_id(clean) if clean else None


async def _parse_json(request: web.Request) -> dict[str, Any] | None:
    try:
        data = await request.json()
        return data if isinstance(data, dict) else None
    except (ValueError, TypeError):
        return None


def _rpc_status(res: dict[str, Any]) -> int:
    if res.get("blocked"):
        return 403
    return 200 if res.get("ok") else 502


@mobile_media_routes.get("/api/v1/mobile/notifications")
async def mobile_notifications_list(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    device_id = _dev_id(request)
    if request.query.get("refresh") in ("1", "true"):
        res = await dispatch_mobile_command(
            "notification_list", _owner_params(request), device_id=device_id, timeout=8.0
        )
        if not res.get("ok") and res.get("blocked"):
            return web.json_response(res, status=403)
    items = _NOTIFICATIONS
    if device_id:
        items = [n for n in _NOTIFICATIONS if normalize_device_id(n.get("device_id")) == device_id]
    return web.json_response({"ok": True, "notifications": list(reversed(items[-60:]))})


@mobile_media_routes.post("/api/v1/mobile/notifications/reply")
async def mobile_notifications_reply(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    body = await _parse_json(request)
    if body is None:
        return web.json_response({"error": "invalid json"}, status=400)
    key = str(body.get("key") or "").strip()
    text = str(body.get("text") or body.get("reply") or "").strip()
    if not key or not text:
        return web.json_response({"error": "key and text required"}, status=400)
    params = _owner_params(request, {"key": key, "text": text, "caller": body.get("caller") or ""})
    res = await dispatch_mobile_command("notification_reply", params, device_id=_dev_id(request, body))
    return web.json_response(res, status=_rpc_status(res))


@mobile_media_routes.post("/api/v1/mobile/notifications/dismiss")
async def mobile_notifications_dismiss(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    body = await _parse_json(request)
    if body is None:
        return web.json_response({"error": "invalid json"}, status=400)
    key = str(body.get("key") or "").strip()
    if not key:
        return web.json_response({"error": "key required"}, status=400)
    _NOTIFICATIONS[:] = [n for n in _NOTIFICATIONS if str(n.get("key") or n.get("id") or "") != key]
    params = _owner_params(request, {"key": key})
    res = await dispatch_mobile_command("notification_dismiss", params, device_id=_dev_id(request, body))
    return web.json_response(res, status=_rpc_status(res))


@mobile_media_routes.get("/api/v1/mobile/sms")
async def mobile_sms_list(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    device_id = _dev_id(request)
    if request.query.get("refresh") in ("1", "true"):
        res = await dispatch_mobile_command("sms_list", _owner_params(request), device_id=device_id, timeout=10.0)
        if res.get("blocked"):
            return web.json_response(res, status=403)
    return web.json_response({"ok": True, "sms": _SMS_MESSAGES[-60:]})


@mobile_media_routes.post("/api/v1/mobile/sms/send")
async def mobile_sms_send(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    body = await _parse_json(request)
    if body is None:
        return web.json_response({"error": "invalid json"}, status=400)
    to = str(body.get("to") or body.get("number") or "").strip()
    text = str(body.get("body") or body.get("message") or "").strip()
    if not to or not text:
        return web.json_response({"error": "to and body required"}, status=400)
    params = _owner_params(request, {"to": to, "body": text, "message": text, "caller": body.get("caller") or ""})
    res = await dispatch_mobile_command("sms_send", params, device_id=_dev_id(request, body))
    return web.json_response(res, status=_rpc_status(res))


@mobile_media_routes.get("/api/v1/mobile/calls")
async def mobile_calls_list(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    device_id = _dev_id(request)
    if request.query.get("refresh") in ("1", "true"):
        res = await dispatch_mobile_command("call_log_list", _owner_params(request), device_id=device_id, timeout=10.0)
        if res.get("blocked"):
            return web.json_response(res, status=403)
    return web.json_response({"ok": True, "calls": _CALL_LOGS[-40:]})


@mobile_media_routes.post("/api/v1/mobile/calls/dial")
async def mobile_calls_dial(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    body = await _parse_json(request)
    if body is None:
        return web.json_response({"error": "invalid json"}, status=400)
    number = str(body.get("number") or body.get("to") or "").strip()
    if not number:
        return web.json_response({"error": "number required"}, status=400)
    params = _owner_params(request, {"number": number, "caller": body.get("caller") or ""})
    res = await dispatch_mobile_command("place_call", params, device_id=_dev_id(request, body))
    return web.json_response(res, status=_rpc_status(res))


@mobile_media_routes.get("/api/v1/mobile/photos")
async def mobile_photos_list(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    limit = max(1, min(int(request.query.get("limit", "30")), 100))
    offset = max(0, int(request.query.get("offset", "0")))
    params = _owner_params(request, {"limit": limit, "offset": offset})
    res = await dispatch_mobile_command("list_photos", params, device_id=_dev_id(request), timeout=15.0)
    return web.json_response(res, status=_rpc_status(res))


@mobile_media_routes.get("/api/v1/mobile/photos/{photo_id}")
async def mobile_photo_get(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    photo_id = request.match_info["photo_id"].strip()
    full = request.query.get("full") in ("1", "true")
    params = _owner_params(request, {"photo_id": photo_id, "full": full})
    res = await dispatch_mobile_command("photo_get", params, device_id=_dev_id(request), timeout=20.0)
    if not res.get("ok"):
        return web.json_response(res, status=_rpc_status(res))
    payload = res.get("result") if isinstance(res.get("result"), dict) else res
    if request.query.get("raw") in ("1", "true"):
        b64 = str(payload.get("data_b64") or "")
        if not b64:
            return web.json_response({"error": "empty photo data"}, status=404)
        mime = str(payload.get("mime") or "image/webp")
        try:
            raw = base64.b64decode(b64)
        except (binascii.Error, ValueError) as exc:
            log.warning("Invalid base64 photo data for %s: %s", photo_id, exc)
            return web.json_response({"error": "invalid image payload"}, status=502)
        return web.Response(body=raw, content_type=mime)
    return web.json_response(res)


@mobile_media_routes.get("/api/v1/mobile/files")
async def mobile_files_list(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    folder = str(request.query.get("folder") or "download").strip()
    params = _owner_params(request, {"folder": folder})
    res = await dispatch_mobile_command("file_list", params, device_id=_dev_id(request), timeout=12.0)
    return web.json_response(res, status=_rpc_status(res))


@mobile_media_routes.post("/api/v1/mobile/files/upload")
async def mobile_files_upload(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    body = await _parse_json(request)
    if body is None:
        return web.json_response({"error": "invalid json"}, status=400)
    filename = str(body.get("filename") or "").strip()
    content_b64 = str(body.get("content_b64") or "").strip()
    if not filename or not content_b64:
        return web.json_response({"error": "filename and content_b64 required"}, status=400)
    folder = str(body.get("folder") or "download").strip()
    params = _owner_params(
        request,
        {
            "folder": folder,
            "filename": filename,
            "content_b64": content_b64,
            "caller": body.get("caller") or "",
        },
    )
    res = await dispatch_mobile_command("file_write_b64", params, device_id=_dev_id(request, body), timeout=25.0)
    return web.json_response(res, status=_rpc_status(res))


@mobile_media_routes.get("/api/v1/mobile/files/download")
async def mobile_files_download(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    folder = str(request.query.get("folder") or "download").strip()
    filename = str(request.query.get("filename") or "").strip()
    if not filename:
        return web.json_response({"error": "filename required"}, status=400)
    params = _owner_params(request, {"folder": folder, "filename": filename})
    res = await dispatch_mobile_command("file_read_b64", params, device_id=_dev_id(request), timeout=25.0)
    if not res.get("ok"):
        return web.json_response(res, status=_rpc_status(res))
    payload = res.get("result") if isinstance(res.get("result"), dict) else res
    if request.query.get("raw") in ("1", "true"):
        b64 = str(payload.get("content_b64") or "")
        raw = base64.b64decode(b64) if b64 else b""
        mime = str(payload.get("mime") or "application/octet-stream")
        safe_name = filename.replace('"', "").replace("/", "_").replace("\\", "_")
        return web.Response(
            body=raw,
            content_type=mime,
            headers={"Content-Disposition": f'attachment; filename="{safe_name}"'},
        )
    return web.json_response(res)


@mobile_media_routes.delete("/api/v1/mobile/files")
async def mobile_files_delete(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    folder = str(request.query.get("folder") or "download").strip()
    filename = str(request.query.get("filename") or "").strip()
    if not filename:
        return web.json_response({"error": "filename required"}, status=400)
    params = _owner_params(request, {"folder": folder, "filename": filename})
    res = await dispatch_mobile_command("file_delete", params, device_id=_dev_id(request), timeout=12.0)
    return web.json_response(res, status=_rpc_status(res))


@mobile_media_routes.get("/api/v1/mobile/clipboard")
async def mobile_clipboard_get(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    res = await dispatch_mobile_command(
        "get_clipboard", _owner_params(request), device_id=_dev_id(request), timeout=8.0
    )
    return web.json_response(res, status=_rpc_status(res))


@mobile_media_routes.post("/api/v1/mobile/clipboard")
async def mobile_clipboard_set(request: web.Request) -> web.Response:
    if not check_mobile_auth(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    body = await _parse_json(request)
    if body is None:
        return web.json_response({"error": "invalid json"}, status=400)
    text = str(body.get("text") or "")
    params = _owner_params(request, {"text": text, "caller": body.get("caller") or ""})
    res = await dispatch_mobile_command("set_clipboard", params, device_id=_dev_id(request, body), timeout=8.0)
    return web.json_response(res, status=_rpc_status(res))
