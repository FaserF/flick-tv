"""Shared Bot API 9.x notification state: tag map, semantic coalescing, HTML, PG19 log, and TV-HUD MQTT."""

from __future__ import annotations

import asyncio
import html
import json
import logging
import os
import re
import sqlite3
import time
from typing import Any

log = logging.getLogger("hub.telegram_notify_state")

_COALESCER_INSTANCE: Any = None
_DEFAULT_FEEDBACK_ROWS = [
    [
        {"text": "👍 Hilfreich", "callback_data": "fb:up"},
        {"text": "⏰ 2h Snooze", "callback_data": "fb:snooze_2h"},
        {"text": "🔇 Weniger", "callback_data": "fb:less"},
    ]
]


def _state_db_path() -> str:
    base = os.getenv("HUB_DATA_DIR") or os.getenv("DATA_DIR") or "/tmp/hermes_hub_data"
    os.makedirs(base, exist_ok=True)
    return os.path.join(base, "telegram_notify_tags.db")


def _ensure_tag_db(db_path: str | None = None) -> str:
    path = db_path or _state_db_path()
    with sqlite3.connect(path, timeout=10.0) as conn:
        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS telegram_notify_tags (
                tag TEXT PRIMARY KEY,
                chat_id TEXT NOT NULL,
                topic_id INTEGER NOT NULL DEFAULT 0,
                message_id INTEGER NOT NULL,
                last_text TEXT NOT NULL DEFAULT '',
                occurrence_count INTEGER NOT NULL DEFAULT 1,
                updated_at REAL NOT NULL
            )
            """
        )
    return path


def lookup_tag(tag: str, *, db_path: str | None = None) -> dict[str, Any] | None:
    """Look up persisted message_id and occurrence count for a notification tag."""
    if not tag.strip():
        return None
    path = _ensure_tag_db(db_path)
    with sqlite3.connect(path, timeout=10.0) as conn:
        row = conn.execute(
            "SELECT tag, chat_id, topic_id, message_id, last_text, occurrence_count, updated_at "
            "FROM telegram_notify_tags WHERE tag = ?",
            (tag.strip(),),
        ).fetchone()
    if not row:
        return None
    return {
        "tag": row[0],
        "chat_id": row[1],
        "topic_id": int(row[2]),
        "message_id": int(row[3]),
        "last_text": row[4],
        "occurrence_count": int(row[5]),
        "updated_at": float(row[6]),
    }


def upsert_tag(
    tag: str,
    *,
    chat_id: str,
    topic_id: int,
    message_id: int,
    text: str,
    occurrence_count: int = 1,
    db_path: str | None = None,
) -> None:
    """Persist tag -> Telegram message_id mapping for in-place editMessageText updates."""
    if not tag.strip() or message_id <= 0:
        return
    path = _ensure_tag_db(db_path)
    with sqlite3.connect(path, timeout=10.0) as conn:
        conn.execute(
            """
            INSERT INTO telegram_notify_tags (tag, chat_id, topic_id, message_id, last_text, occurrence_count, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(tag) DO UPDATE SET
                chat_id = excluded.chat_id,
                topic_id = excluded.topic_id,
                message_id = excluded.message_id,
                last_text = excluded.last_text,
                occurrence_count = excluded.occurrence_count,
                updated_at = excluded.updated_at
            """,
            (tag.strip(), str(chat_id), int(topic_id), int(message_id), text[:3500], max(1, occurrence_count), time.time()),
        )


_HTML_TAG_STRIP_RE = re.compile(r"<[^<>]+>")
_HTML_DETECT_RE = re.compile(r"</?(?:b|i|u|s|code|pre|a|blockquote)(?:>|\s[^<>]*>)", re.IGNORECASE)
_HTML_DETAIL_DETECT_RE = re.compile(r"</?(?:b|i|code|pre|a)(?:>|\s[^<>]*>)", re.IGNORECASE)


def strip_html_tags(text: str) -> str:
    """Strip HTML tags in linear time without polynomial regex backtracking."""
    return _HTML_TAG_STRIP_RE.sub("", text or "")


def normalize_du_and_html(text: str, expandable_details: str | None = None) -> str:
    """Apply informal Du-Form normalization and Telegram HTML conversion preserving expandable blockquotes."""
    raw = (text or "").replace("für Sie", "für dich").replace("an Sie", "an dich")
    has_html = bool(_HTML_DETECT_RE.search(raw))
    try:
        from faserf_ai_core.telegram.html_renderer import (
            enforce_du_form,
            markdown_to_telegram_html,
        )

        du_text = enforce_du_form(raw)
        rendered = du_text if has_html else markdown_to_telegram_html(du_text)
        if expandable_details:
            det_du = enforce_du_form(
                expandable_details.replace("für Sie", "für dich").replace("für Ihnen", "für dich")
            )
            det = det_du if _HTML_DETAIL_DETECT_RE.search(det_du) else markdown_to_telegram_html(det_du)
            if "<blockquote expandable>" not in rendered:
                rendered = f"{rendered}\n<blockquote expandable>{det}</blockquote>"
        return rendered
    except ImportError:
        out = raw
        for formal, informal in (
            ("Können Sie", "Kannst du"),
            ("Möchten Sie", "Möchtest du"),
            ("Bitte prüfen Sie", "Bitte prüfe"),
            ("für Sie", "für dich"),
            ("Ihnen", "dir"),
            ("Ihre ", "deine "),
            ("Ihren ", "deinen "),
            ("Ihr ", "dein "),
        ):
            out = out.replace(formal, informal)
        if not has_html:
            out = html.escape(out)
            out = re.sub(r"\*\*([^\n*]+?)\*\*", r"<b>\1</b>", out)
        if expandable_details:
            det = expandable_details.replace("für Ihnen", "für dich")
            for formal, informal in (
                ("Können Sie", "Kannst du"),
                ("Möchten Sie", "Möchtest du"),
                ("Bitte prüfen Sie", "Bitte prüfe"),
                ("für Sie", "für dich"),
                ("Ihnen", "dir"),
                ("Ihre ", "deine "),
                ("Ihren ", "deinen "),
                ("Ihr ", "dein "),
            ):
                det = det.replace(formal, informal)
            out = f"{out}\n<blockquote expandable>{html.escape(det)}</blockquote>"
        return out


def build_bot_api9_markup(
    base_markup: dict[str, Any] | None = None,
    *,
    triage_tier: str = "normal",
    copy_buttons: list[dict[str, str]] | None = None,
    include_feedback: bool | None = None,
) -> dict[str, Any] | None:
    """Attach optional CopyTextButton row and default feedback keyboard for normal alerts."""
    rows: list[list[dict[str, Any]]] = []
    if base_markup and isinstance(base_markup.get("inline_keyboard"), list):
        rows.extend([list(r) for r in base_markup["inline_keyboard"] if isinstance(r, list)])
    if copy_buttons:
        copy_row: list[dict[str, Any]] = []
        for cb in copy_buttons[:4]:
            label = str(cb.get("label") or cb.get("text") or "Kopieren")
            val = str(cb.get("copy_text") or cb.get("text_to_copy") or cb.get("value") or "")
            if val:
                copy_row.append({"text": label, "copy_text": {"text": val[:256]}})
        if copy_row:
            rows.append(copy_row)
    should_fb = (triage_tier == "normal") if include_feedback is None else bool(include_feedback)
    if should_fb:
        try:
            from faserf_ai_core.telegram.bot_api9 import build_inline_keyboard

            fb_kb = build_inline_keyboard([], include_default_feedback=True, feedback_prefix="fb")
            if isinstance(fb_kb, dict) and fb_kb.get("inline_keyboard"):
                rows.extend(fb_kb["inline_keyboard"])
        except ImportError:
            rows.extend([list(r) for r in _DEFAULT_FEEDBACK_ROWS])
    return {"inline_keyboard": rows} if rows else None


def get_semantic_coalescer() -> Any:
    """Return process-wide SemanticCoalescer(cos_sim >= 0.86) if faserf_ai_core is installed."""
    global _COALESCER_INSTANCE
    if _COALESCER_INSTANCE is not None:
        return _COALESCER_INSTANCE
    try:
        from faserf_ai_core.vector.coalescer import SemanticCoalescer
        from faserf_ai_core.vector.embedder import TieredOnnxEmbedder

        embedder = TieredOnnxEmbedder(http_url=os.getenv("ONNX_EMBED_URL") or None)
        _COALESCER_INSTANCE = SemanticCoalescer(embedder=embedder, similarity_threshold=0.86)
        return _COALESCER_INSTANCE
    except ImportError:
        return None


async def evaluate_semantic_coalesce(
    *,
    scope_key: str,
    text: str,
    tag: str | None = None,
    replace_tag: str | None = None,
    triage_tier: str = "normal",
) -> dict[str, Any]:
    """Evaluate whether an outgoing alert should edit an existing message via SemanticCoalescer."""
    coalescer = get_semantic_coalescer()
    if coalescer is None:
        return {"should_edit": False, "target_message_id": None, "occurrence_count": 1, "delta_html": ""}
    try:
        dec = await coalescer.evaluate(
            scope_key=scope_key,
            text=text,
            tag=tag,
            replace_tag=replace_tag,
            triage_tier=triage_tier,
        )
        return {
            "should_edit": bool(getattr(dec, "should_edit", False)),
            "target_message_id": getattr(dec, "target_message_id", None),
            "occurrence_count": int(getattr(dec, "occurrence_count", 1) or 1),
            "delta_html": str(getattr(dec, "delta_html", "") or ""),
        }
    except Exception as exc:
        log.debug("SemanticCoalescer fallback: %s", exc)
        return {"should_edit": False, "target_message_id": None, "occurrence_count": 1, "delta_html": ""}


async def record_semantic_sent(
    *,
    scope_key: str,
    message_id: int | str,
    text: str,
    tag: str | None = None,
) -> None:
    """Record sent alert vector in SemanticCoalescer for future coalescing."""
    coalescer = get_semantic_coalescer()
    if coalescer is None:
        return
    try:
        emb = await coalescer.embedder.embed_text(text)
        coalescer.record_sent(
            scope_key=scope_key,
            message_id=message_id,
            text=text,
            vector=emb.vector,
            tag=tag,
        )
    except Exception as exc:
        log.debug("SemanticCoalescer record_sent skipped: %s", exc)


def record_sent_notification(
    *,
    notice_id: str,
    title: str,
    body: str,
    topic_id: int = 0,
    tag: str = "",
    triage_tier: str = "normal",
) -> None:
    """Persist outgoing notification in device_notifications (PG19/PG18 when available, SQLite fallback)."""
    try:
        from .notification_store import save_notification

        save_notification(
            "hermes_hub",
            {
                "id": notice_id,
                "app": "Hermes",
                "package": "de.faserf.hermes",
                "title": title[:160],
                "text": strip_html_tags(body)[:1200],
                "raw_ts": time.time(),
                "topic_id": topic_id,
                "tag": tag,
                "triage_tier": triage_tier,
            },
        )
    except Exception as exc:
        log.debug("device_notifications write skipped: %s", exc)


async def maybe_publish_tv_hud_mqtt(
    *,
    notice_id: str,
    title: str,
    message: str,
    badge: str = "Hermes",
    triage_tier: str = "normal",
    occurrence_count: int = 1,
    expandable_details: str = "",
    actions: list[dict[str, str]] | None = None,
    presence_home: bool | None = None,
    tv_active: bool | None = None,
    quiet_mode: bool | None = None,
) -> bool:
    """Publish smart floating TV-HUD payload over MQTT when home & TV active outside quiet mode."""
    is_home = presence_home if presence_home is not None else os.getenv("HUB_PRESENCE_HOME", "false").lower() == "true"
    is_tv = tv_active if tv_active is not None else os.getenv("HUB_TV_ACTIVE", "false").lower() == "true"
    is_quiet = quiet_mode if quiet_mode is not None else os.getenv("HUB_QUIET_MODE", "false").lower() == "true"
    if not (is_home and is_tv) or (is_quiet and triage_tier != "urgent"):
        return False
    broker = os.getenv("MQTT_HOST", "").strip()
    if not broker:
        return False
    topic = os.getenv("HUB_TV_HUD_MQTT_TOPIC", "faserf/broadcast/notify/command").strip()
    payload = {
        "id": notice_id,
        "title": title[:120],
        "message": strip_html_tags(message)[:360],
        "badge": badge,
        "triage_tier": triage_tier,
        "occurrence_count": occurrence_count,
        "expandable_details": strip_html_tags(expandable_details)[:600],
        "duration_s": 12 if triage_tier == "urgent" else 8,
        "actions": actions or [{"id": "fb:up", "label": "👍 OK"}, {"id": "fb:snooze_2h", "label": "⏰ 2h"}],
    }

    def _pub() -> bool:
        try:
            from paho.mqtt import publish

            publish.single(
                topic,
                payload=json.dumps(payload, ensure_ascii=False),
                hostname=broker,
                port=int(os.getenv("MQTT_PORT", "1883")),
            )
            return True
        except Exception as exc:
            log.debug("TV-HUD MQTT publish skipped: %s", exc)
            return False

    return await asyncio.to_thread(_pub)
