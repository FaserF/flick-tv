"""Failover POST /api/ha/notify endpoint on Jarvis Hub (:8090) with SQLite retry outbox."""

from __future__ import annotations

import asyncio
import hmac
import json
import logging
import os
import re
import sqlite3
import time
from typing import Any

import aiohttp
from aiohttp import web

from .config import ALLOWED_USER_ID, DATA_DIR, HERMES_KEY

log = logging.getLogger("hub.ha_notify_failover")
ha_notify_failover_routes = web.RouteTableDef()
DEFAULT_SMARTHOME_THREAD_ID = 305748
_HTML_TAG_RE = re.compile(r"</?(?:b|i|u|s|code|pre|a)(?:\s+[^>]*)?>", re.IGNORECASE)
_CODE_SPAN_RE = re.compile(r"(`+[^`]*`+)")
_DEDUP_CACHE: dict[str, float] = {}
_DRAIN_LOCK = asyncio.Lock()


def _outbox_db_path() -> str:
    base = os.getenv("HUB_DATA_DIR") or DATA_DIR or "/data"
    os.makedirs(base, exist_ok=True)
    return os.path.join(base, "ha_telegram_outbox.db")


def _ensure_outbox_db(db_path: str) -> None:
    with sqlite3.connect(db_path, timeout=10.0) as conn:
        conn.execute(
            "CREATE TABLE IF NOT EXISTS ha_telegram_outbox (id INTEGER PRIMARY KEY AUTOINCREMENT, method TEXT NOT NULL, payload_json TEXT NOT NULL, attempts INTEGER NOT NULL DEFAULT 0, next_retry_at REAL NOT NULL, last_error TEXT NOT NULL DEFAULT '', created_at REAL NOT NULL)"
        )


def enqueue_outbox(
    method: str, payload: dict[str, Any], error: str = "", delay_sec: float = 5.0, db_path: str | None = None
) -> int:
    path, now = db_path or _outbox_db_path(), time.time()
    _ensure_outbox_db(path)
    with sqlite3.connect(path, timeout=10.0) as conn:
        cur = conn.execute(
            "INSERT INTO ha_telegram_outbox (method, payload_json, attempts, next_retry_at, last_error, created_at) VALUES (?, ?, 1, ?, ?, ?)",
            (method, json.dumps(payload, ensure_ascii=False), now + max(1.0, delay_sec), error[:300], now),
        )
        return int(cur.lastrowid or 0)


def list_outbox_entries(db_path: str | None = None) -> list[dict[str, Any]]:
    path = db_path or _outbox_db_path()
    if not os.path.isfile(path):
        return []
    _ensure_outbox_db(path)
    with sqlite3.connect(path, timeout=10.0) as conn:
        rows = conn.execute(
            "SELECT id, method, payload_json, attempts, next_retry_at, last_error FROM ha_telegram_outbox ORDER BY id ASC"
        ).fetchall()
    return [
        {
            "id": r[0],
            "method": r[1],
            "payload": json.loads(r[2]),
            "attempts": r[3],
            "next_retry_at": r[4],
            "last_error": r[5],
        }
        for r in rows
    ]


def _is_authorized(request: web.Request) -> bool:
    auth_hdr = request.headers.get("Authorization", "")
    token = auth_hdr[7:].strip() if auth_hdr.startswith("Bearer ") else ""
    expected = os.getenv("HERMES_API_KEY") or os.getenv("API_SERVER_KEY") or HERMES_KEY or ""
    return bool(expected and token and hmac.compare_digest(token.encode("utf-8"), expected.encode("utf-8")))


def _load_chat_map() -> dict[str, str]:
    merged: dict[str, str] = {}
    base = os.getenv("HUB_DATA_DIR") or DATA_DIR or "/data"
    for path in (
        os.getenv("HA_CHAT_MAP_FILE", ""),
        "/hermes-data/state/ha_chat_map.json",
        "/opt/data/state/ha_chat_map.json",
        os.path.join(base, "ha_chat_map.json"),
    ):
        if path and os.path.isfile(path):
            try:
                with open(path, encoding="utf-8") as fh:
                    obj = json.load(fh)
                if isinstance(obj, dict):
                    merged.update({str(k).strip().lower(): str(v).strip() for k, v in obj.items() if str(v).strip()})
            except (OSError, ValueError) as exc:
                log.debug("Chat map file %s skipped: %s", path, exc)
    if raw_env := os.getenv("HA_TELEGRAM_CHAT_MAP", "").strip():
        try:
            obj = json.loads(raw_env)
            if isinstance(obj, dict):
                merged.update({str(k).strip().lower(): str(v).strip() for k, v in obj.items() if str(v).strip()})
        except ValueError as exc:
            log.warning("Invalid HA_TELEGRAM_CHAT_MAP JSON: %s", exc)
    return merged


def resolve_failover_chat_target(chat_id_raw: str | int | None) -> tuple[str, bool, bool]:
    owner_id = (os.getenv("TELEGRAM_ALLOWED_USER_ID") or ALLOWED_USER_ID or "649657901").split(",")[0].strip()
    if chat_id_raw is None:
        return owner_id, True, True
    raw_str = str(chat_id_raw).strip()
    if not raw_str or raw_str.lower() in ("fabian", "dm", "owner", "default") or raw_str == owner_id:
        return owner_id, True, True
    if mapped := _load_chat_map().get(raw_str.lower()):
        return mapped, mapped == owner_id, True
    if raw_str.lstrip("-").isdigit() or raw_str.startswith("@"):
        return raw_str, raw_str == owner_id, True
    return raw_str, False, False


def sanitize_markdown_text(text: str) -> str:
    return "".join(
        p if i % 2 == 1 else re.sub(r"(?<!\\)(?<=\w)_(?=\w)", r"\_", p) for i, p in enumerate(_CODE_SPAN_RE.split(text))
    )


def detect_effective_parse_mode(text: str, requested_mode: str | None) -> tuple[str, str | None]:
    if _HTML_TAG_RE.search(text):
        return text, "HTML"
    mode = (requested_mode if requested_mode is not None else "Markdown").strip()
    if not mode or mode.lower() in ("none", "plain", "text"):
        return text, None
    return (sanitize_markdown_text(text), "Markdown") if mode == "Markdown" else (text, mode)


def build_inline_keyboard_dict(spec: Any) -> dict[str, Any] | None:
    if not spec:
        return None
    if isinstance(spec, dict) and isinstance(spec.get("inline_keyboard"), list):
        return spec
    if not isinstance(spec, list):
        return None
    rows: list[list[dict[str, str]]] = []
    for row in spec:
        btns: list[dict[str, str]] = []
        items = (
            [x.strip() for x in row.split(",") if x.strip()]
            if isinstance(row, str)
            else (row if isinstance(row, list) else [row])
        )
        for item in items:
            if isinstance(item, str):
                sep = (
                    ":"
                    if ":" in item and not item.startswith(("http://", "https://"))
                    else ("|" if "|" in item else "")
                )
                lbl, act = [s.strip() for s in (item.split(sep, 1) if sep else (item, item))]
                btns.append(
                    {"text": lbl, "url": act}
                    if act.startswith(("http://", "https://"))
                    else {"text": lbl, "callback_data": act}
                )
            elif isinstance(item, dict) and item.get("text"):
                key = (
                    "url"
                    if item.get("url")
                    else ("callback_data" if (item.get("callback_data") or item.get("data")) else "")
                )
                if key:
                    btns.append(
                        {
                            "text": str(item["text"]),
                            key: str(item.get("url") or item.get("callback_data") or item.get("data")),
                        }
                    )
        if btns:
            rows.append(btns)
    return {"inline_keyboard": rows} if rows else None


async def _post_telegram_api(
    method: str, payload: dict[str, Any], bot_token: str, session: aiohttp.ClientSession | None = None
) -> tuple[bool, bool, dict[str, Any]]:
    url = f"https://api.telegram.org/bot{bot_token}/{method}"
    client = session or aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=12.0))
    try:
        async with client.post(url, json=payload) as resp:
            data = await resp.json(content_type=None)
            if resp.status == 200 and isinstance(data, dict) and data.get("ok"):
                return (
                    True,
                    False,
                    {
                        "success": True,
                        "message_id": (data.get("result") or {}).get("message_id")
                        if isinstance(data.get("result"), dict)
                        else None,
                    },
                )
            desc = str((data or {}).get("description") or f"HTTP {resp.status}")
            if (
                resp.status == 400
                and payload.get("parse_mode")
                and any(k in desc.lower() for k in ("parse", "entity", "can't find end"))
            ):
                plain = {k: v for k, v in payload.items() if k != "parse_mode"}
                if isinstance(plain.get("text"), str):
                    plain["text"] = re.sub(r"<[^>]+>", "", plain["text"])
                async with client.post(url, json=plain) as fb:
                    fb_data = await fb.json(content_type=None)
                    if fb.status == 200 and isinstance(fb_data, dict) and fb_data.get("ok"):
                        return (
                            True,
                            False,
                            {
                                "success": True,
                                "message_id": (fb_data.get("result") or {}).get("message_id")
                                if isinstance(fb_data.get("result"), dict)
                                else None,
                                "fallback": True,
                            },
                        )
            if resp.status == 429 or resp.status >= 500:
                return (
                    False,
                    True,
                    {
                        "success": False,
                        "error": desc,
                        "retry_after": float(((data or {}).get("parameters") or {}).get("retry_after") or 5.0),
                    },
                )
            if "chat not found" in desc.lower() or "bot was kicked" in desc.lower():
                return False, False, {"success": False, "skipped": "unmapped_or_inaccessible_chat", "error": desc}
            return False, False, {"success": False, "error": desc}
    except (aiohttp.ClientError, TimeoutError, OSError) as exc:
        return False, True, {"success": False, "error": str(exc), "retry_after": 5.0}
    finally:
        if session is None:
            await client.close()


async def drain_outbox_once(db_path: str | None = None, session: aiohttp.ClientSession | None = None) -> int:
    bot_token, path = os.getenv("TELEGRAM_BOT_TOKEN", "").strip(), db_path or _outbox_db_path()
    if not bot_token or not os.path.isfile(path):
        return 0
    delivered = 0
    async with _DRAIN_LOCK:
        _ensure_outbox_db(path)
        with sqlite3.connect(path, timeout=10.0) as conn:
            rows = conn.execute(
                "SELECT id, method, payload_json, attempts FROM ha_telegram_outbox WHERE next_retry_at <= ? ORDER BY id ASC LIMIT 25",
                (time.time(),),
            ).fetchall()
        for row_id, method, payload_raw, attempts in rows:
            ok, retryable, res = await _post_telegram_api(method, json.loads(payload_raw), bot_token, session=session)
            with sqlite3.connect(path, timeout=10.0) as conn:
                if ok or not retryable or int(attempts) >= 8:
                    conn.execute("DELETE FROM ha_telegram_outbox WHERE id = ?", (row_id,))
                    delivered += int(ok)
                else:
                    delay = min(300.0, float(res.get("retry_after") or (5.0 * (2 ** min(int(attempts), 5)))))
                    conn.execute(
                        "UPDATE ha_telegram_outbox SET attempts = attempts + 1, next_retry_at = ?, last_error = ? WHERE id = ?",
                        (time.time() + delay, str(res.get("error") or "")[:300], row_id),
                    )
    return delivered


@ha_notify_failover_routes.post("/api/ha/notify")
async def handle_ha_notify_failover(request: web.Request) -> web.Response:
    if not _is_authorized(request):
        return web.json_response({"error": "Unauthorized", "code": "invalid_api_key"}, status=401)
    try:
        data = await request.json()
    except Exception:
        return web.json_response({"error": "Invalid JSON body"}, status=400)
    if not isinstance(data, dict):
        return web.json_response({"error": "JSON object expected"}, status=400)
    extra = data.get("data") if isinstance(data.get("data"), dict) else {}
    resolved_chat_id, is_fabian_dm, resolvable = resolve_failover_chat_target(data.get("chat_id"))
    if not resolvable:
        return web.json_response({"success": False, "skipped": "unmapped_or_inaccessible_chat"}, status=200)
    thread_id = (
        (data.get("thread_id") or DEFAULT_SMARTHOME_THREAD_ID)
        if is_fabian_dm
        else (extra.get("group_thread_id") or None)
    )
    chat_val: int | str = int(resolved_chat_id) if resolved_chat_id.lstrip("-").isdigit() else resolved_chat_id
    bot_token = os.getenv("TELEGRAM_BOT_TOKEN", "").strip()
    if del_id := extra.get("delete_message_id"):
        method, tg_payload = "deleteMessage", {"chat_id": chat_val, "message_id": int(del_id)}
    elif (
        isinstance(poll := (extra.get("poll") or data.get("poll")), dict)
        and poll.get("question")
        and poll.get("options")
    ):
        opts = [{"text": str(o).strip()[:100]} for o in poll["options"] if str(o).strip()][:10]
        if len(opts) < 2:
            return web.json_response({"success": False, "error": "Poll requires at least 2 options"}, status=400)
        method, tg_payload = (
            "sendPoll",
            {
                "chat_id": chat_val,
                "question": str(poll["question"]).strip()[:300],
                "options": opts,
                "is_anonymous": bool(poll.get("is_anonymous", False)),
                "allows_multiple_answers": bool(poll.get("allows_multiple_answers", False)),
                "disable_notification": bool(data.get("disable_notification", False)),
            },
        )
        if thread_id and str(thread_id).isdigit():
            tg_payload["message_thread_id"] = int(thread_id)
    else:
        message, title = str(data.get("message") or "").strip(), str(data.get("title") or "").strip()
        if not message:
            return web.json_response({"error": "Missing 'message' parameter"}, status=400)
        dedup_key, cooldown = (
            str(extra.get("dedup_key") or data.get("dedup_key") or "").strip(),
            float(extra.get("cooldown_minutes") or data.get("cooldown_minutes") or 0.0),
        )
        if dedup_key and cooldown > 0 and not bool(extra.get("urgent") or data.get("urgent")):
            now_m = time.monotonic()
            if (last_m := _DEDUP_CACHE.get(dedup_key)) is not None and (now_m - last_m) < cooldown * 60.0:
                return web.json_response({"success": True, "suppressed": True, "dedup_key": dedup_key}, status=200)
            _DEDUP_CACHE[dedup_key] = now_m
        prefix = (
            ""
            if (title and (ord(title[0]) >= 0x1F000 or 0x2600 <= ord(title[0]) <= 0x27BF or title[0] in "⏱⏰ℹ"))
            else "🏠 "
        )
        raw_text = (
            f"{prefix}<b>{title}</b>\n\n{message}"
            if (title and _HTML_TAG_RE.search(message))
            else (f"{prefix}*{title}*\n\n{message}" if title else message)
        )
        formatted_text, eff_mode = detect_effective_parse_mode(raw_text, extra.get("parse_mode"))
        edit_id, markup = extra.get("edit_message_id"), build_inline_keyboard_dict(data.get("inline_keyboard"))
        method, tg_payload = (
            ("editMessageText" if edit_id else "sendMessage"),
            {"chat_id": chat_val, "text": formatted_text},
        )
        if edit_id:
            tg_payload["message_id"] = int(edit_id)
        else:
            tg_payload["disable_notification"] = bool(data.get("disable_notification", False))
            if thread_id and str(thread_id).isdigit():
                tg_payload["message_thread_id"] = int(thread_id)
        if eff_mode:
            tg_payload["parse_mode"] = eff_mode
        if markup:
            tg_payload["reply_markup"] = markup
    if not bot_token:
        return web.json_response(
            {
                "success": True,
                "queued": True,
                "outbox_id": enqueue_outbox(method, tg_payload, error="missing_bot_token"),
            },
            status=202,
        )
    ok, retryable, res = await _post_telegram_api(method, tg_payload, bot_token)
    if ok:
        asyncio.create_task(drain_outbox_once())
        return web.json_response(res, status=200)
    if retryable:
        return web.json_response(
            {
                "success": True,
                "queued": True,
                "outbox_id": enqueue_outbox(
                    method,
                    tg_payload,
                    error=str(res.get("error") or "transient_error"),
                    delay_sec=float(res.get("retry_after") or 5.0),
                ),
            },
            status=202,
        )
    return web.json_response(res, status=200 if res.get("skipped") else 502)
