"""Failover POST /api/ha/notify endpoint with tag edits, coalescing, Du-Form HTML, and retry outbox."""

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
from .telegram_notify_state import (
    build_bot_api9_markup,
    evaluate_semantic_coalesce,
    lookup_tag,
    maybe_publish_tv_hud_mqtt,
    normalize_du_and_html,
    record_semantic_sent,
    record_sent_notification,
    upsert_tag,
)
from .users_context import load_topic_thread_map

log = logging.getLogger("hub.ha_notify_failover")
ha_notify_failover_routes = web.RouteTableDef()
_DEDUP_CACHE: dict[str, float] = {}
_DRAIN_LOCK = asyncio.Lock()


def _default_smarthome_thread_id() -> int:
    return int(load_topic_thread_map().get("smarthome", 0) or 0)


def _outbox_db_path() -> str:
    base = os.getenv("HUB_DATA_DIR") or DATA_DIR or "/data"
    os.makedirs(base, exist_ok=True)
    return os.path.join(base, "ha_telegram_outbox.db")


def _ensure_outbox_db(db_path: str) -> None:
    with sqlite3.connect(db_path, timeout=10.0) as conn:
        conn.execute(
            "CREATE TABLE IF NOT EXISTS ha_telegram_outbox "
            "(id INTEGER PRIMARY KEY AUTOINCREMENT, method TEXT NOT NULL, payload_json TEXT NOT NULL, "
            "attempts INTEGER NOT NULL DEFAULT 0, next_retry_at REAL NOT NULL, last_error TEXT NOT NULL DEFAULT '', created_at REAL NOT NULL)"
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
        {"id": r[0], "method": r[1], "payload": json.loads(r[2]), "attempts": r[3], "next_retry_at": r[4], "last_error": r[5]}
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
    owner_id = (os.getenv("TELEGRAM_ALLOWED_USER_ID") or ALLOWED_USER_ID or "").split(",")[0].strip()
    if chat_id_raw is None:
        return owner_id, bool(owner_id), bool(owner_id)
    raw_str = str(chat_id_raw).strip()
    if not raw_str or raw_str.lower() in ("dm", "owner", "default") or (owner_id and raw_str == owner_id):
        return owner_id, bool(owner_id), bool(owner_id)
    if mapped := _load_chat_map().get(raw_str.lower()):
        return mapped, mapped == owner_id, True
    if raw_str.lstrip("-").isdigit() or raw_str.startswith("@"):
        return raw_str, bool(owner_id and raw_str == owner_id), True
    return raw_str, False, False


def build_inline_keyboard_dict(spec: Any) -> dict[str, Any] | None:
    if not spec:
        return None
    if isinstance(spec, dict) and isinstance(spec.get("inline_keyboard"), list):
        return spec
    if not isinstance(spec, list):
        return None
    rows: list[list[dict[str, Any]]] = []
    for row in spec:
        btns: list[dict[str, Any]] = []
        items = [x.strip() for x in row.split(",") if x.strip()] if isinstance(row, str) else (row if isinstance(row, list) else [row])
        for item in items:
            if isinstance(item, str):
                sep = ":" if ":" in item and not item.startswith(("http://", "https://")) else ("|" if "|" in item else "")
                lbl, act = [s.strip() for s in (item.split(sep, 1) if sep else (item, item))]
                btns.append({"text": lbl, "url": act} if act.startswith(("http://", "https://")) else {"text": lbl, "callback_data": act})
            elif isinstance(item, dict) and item.get("text"):
                if item.get("url"):
                    btns.append({"text": str(item["text"]), "url": str(item["url"])})
                elif item.get("copy_text"):
                    btns.append({"text": str(item["text"]), "copy_text": {"text": str(item["copy_text"])[:256]}})
                elif item.get("callback_data") or item.get("data"):
                    btns.append({"text": str(item["text"]), "callback_data": str(item.get("callback_data") or item.get("data"))})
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
                mid = (data.get("result") or {}).get("message_id") if isinstance(data.get("result"), dict) else None
                return True, False, {"success": True, "message_id": mid}
            desc = str((data or {}).get("description") or f"HTTP {resp.status}")
            if resp.status == 400 and payload.get("parse_mode"):
                plain = {k: v for k, v in payload.items() if k != "parse_mode"}
                if isinstance(plain.get("text"), str):
                    plain["text"] = re.sub(r"<[^>]+>", "", plain["text"])
                async with client.post(url, json=plain) as fb:
                    fb_data = await fb.json(content_type=None)
                    if fb.status == 200 and isinstance(fb_data, dict) and fb_data.get("ok"):
                        mid = (fb_data.get("result") or {}).get("message_id") if isinstance(fb_data.get("result"), dict) else None
                        return True, False, {"success": True, "message_id": mid, "fallback": True}
            if resp.status == 429 or resp.status >= 500:
                return False, True, {"success": False, "error": desc, "retry_after": float(((data or {}).get("parameters") or {}).get("retry_after") or 5.0)}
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
    resolved_chat_id, is_owner_dm, resolvable = resolve_failover_chat_target(data.get("chat_id"))
    if not resolvable:
        return web.json_response({"success": False, "skipped": "unmapped_or_inaccessible_chat"}, status=200)

    topic_map = load_topic_thread_map()
    topic_slug = str(extra.get("topic") or data.get("topic") or "").strip().lower()
    raw_tid = data.get("thread_id") or topic_map.get(topic_slug) or (_default_smarthome_thread_id() if is_owner_dm else extra.get("group_thread_id"))
    thread_id = int(raw_tid) if raw_tid and str(raw_tid).isdigit() and int(raw_tid) > 0 else 0
    chat_val: int | str = int(resolved_chat_id) if resolved_chat_id.lstrip("-").isdigit() else resolved_chat_id

    message = str(data.get("message") or "").strip()
    title = str(data.get("title") or "").strip()
    if not message:
        return web.json_response({"error": "Missing 'message' parameter"}, status=400)

    triage_tier = str(extra.get("triage_tier") or data.get("triage_tier") or ("urgent" if extra.get("urgent") or data.get("urgent") else "normal")).lower()
    tag = str(extra.get("tag") or data.get("tag") or "").strip()
    replace_tag = str(extra.get("replace_tag") or data.get("replace_tag") or "").strip()
    effective_tag = replace_tag or tag
    expandable = str(extra.get("expandable_details") or data.get("expandable_details") or "").strip() or None
    raw_text = f"**{title}**\n\n{message}" if title else message
    formatted_text = normalize_du_and_html(raw_text, expandable_details=expandable)

    edit_id: int | None = int(extra["edit_message_id"]) if extra.get("edit_message_id") else None
    occ_count = 1
    if not edit_id and effective_tag and (existing := lookup_tag(effective_tag)):
        edit_id = int(existing["message_id"])
        occ_count = int(existing["occurrence_count"]) + (0 if replace_tag else 1)
    elif not edit_id and not effective_tag:
        dec = await evaluate_semantic_coalesce(scope_key=f"ha:{chat_val}:{thread_id}", text=message, triage_tier=triage_tier)
        if dec.get("should_edit") and dec.get("target_message_id"):
            edit_id = int(dec["target_message_id"])
            occ_count = int(dec.get("occurrence_count") or 2)
    if occ_count > 1 and f"×{occ_count}" not in formatted_text:
        formatted_text = f"{formatted_text}\n<i>(Aktualisiert ×{occ_count})</i>"

    base_kb = build_inline_keyboard_dict(data.get("inline_keyboard"))
    markup = build_bot_api9_markup(
        base_kb,
        triage_tier=triage_tier,
        copy_buttons=extra.get("copy_buttons") or data.get("copy_buttons"),
        include_feedback=extra.get("feedback") if "feedback" in extra else None,
    )
    method = "editMessageText" if edit_id else "sendMessage"
    tg_payload: dict[str, Any] = {"chat_id": chat_val, "text": formatted_text[:4096], "parse_mode": "HTML"}
    if edit_id:
        tg_payload["message_id"] = edit_id
    else:
        tg_payload["disable_notification"] = bool(data.get("disable_notification", triage_tier == "digest"))
        if thread_id:
            tg_payload["message_thread_id"] = thread_id
    if markup:
        tg_payload["reply_markup"] = markup

    notice_id = effective_tag or f"ha_{int(time.time() * 1000)}"
    record_sent_notification(notice_id=notice_id, title=title or "Home Assistant", body=formatted_text, topic_id=thread_id, tag=effective_tag, triage_tier=triage_tier)
    await maybe_publish_tv_hud_mqtt(notice_id=notice_id, title=title or "Home Assistant", message=formatted_text, triage_tier=triage_tier, occurrence_count=occ_count, expandable_details=expandable or "")

    bot_token = os.getenv("TELEGRAM_BOT_TOKEN", "").strip()
    if not bot_token:
        return web.json_response({"success": True, "queued": True, "outbox_id": enqueue_outbox(method, tg_payload, error="missing_bot_token")}, status=202)
    ok, retryable, res = await _post_telegram_api(method, tg_payload, bot_token)
    if ok:
        mid = int(res.get("message_id") or edit_id or 0)
        if effective_tag and mid > 0:
            upsert_tag(effective_tag, chat_id=str(chat_val), topic_id=thread_id, message_id=mid, text=formatted_text, occurrence_count=occ_count)
        if mid > 0:
            await record_semantic_sent(scope_key=f"ha:{chat_val}:{thread_id}", message_id=mid, text=message, tag=effective_tag or None)
        asyncio.create_task(drain_outbox_once())
        return web.json_response({**res, "tag": effective_tag or None, "occurrence_count": occ_count}, status=200)
    if retryable:
        return web.json_response({"success": True, "queued": True, "outbox_id": enqueue_outbox(method, tg_payload, error=str(res.get("error") or "transient_error"), delay_sec=float(res.get("retry_after") or 5.0))}, status=202)
    return web.json_response(res, status=200 if res.get("skipped") else 502)
