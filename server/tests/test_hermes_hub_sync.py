"""Unit tests for canonical topics, Du-Form HTML notifications, tag edits, and action sync."""

from __future__ import annotations

import json
import os
from pathlib import Path

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

from server.hermes_hub.telegram_notify_state import (
    build_bot_api9_markup,
    lookup_tag,
    normalize_du_and_html,
    upsert_tag,
)
from server.hermes_hub.telegram_sync_actions import (
    make_confirm_token,
    verify_confirm_token,
)
from server.hermes_hub.users_context import (
    CANONICAL_TOPIC_SLUGS,
    detect_topic_slug,
    get_canonical_topics,
    get_telegram_staff_topics,
)


def test_canonical_topics_env_driven_and_no_dead_ids(monkeypatch) -> None:
    monkeypatch.setenv("HERMES_TOPIC_IDS_JSON", json.dumps({"infra": 1001, "code": 1002}))
    assert CANONICAL_TOPIC_SLUGS == (
        "infra",
        "code",
        "smarthome",
        "comms",
        "qa",
        "finance",
        "devices",
        "commute",
        "janitor",
        "assistant",
    )
    topics = get_canonical_topics()
    assert len(topics) == 10
    assert all(t["persona"].startswith("Hermes · ") for t in topics)
    staff = get_telegram_staff_topics()
    assert staff[1001]["slug"] == "infra"
    assert staff[1002]["slug"] == "code"
    assert detect_topic_slug("docker container restart") == "infra"
    assert detect_topic_slug("pytest bug branch merge") == "code"
    assert detect_topic_slug("random hello world") == "assistant"


def test_du_form_html_and_expandable_block() -> None:
    rendered = normalize_du_and_html(
        "**Status** für Sie: Bitte prüfen Sie Ihren Server.",
        expandable_details="Details für Ihnen",
    )
    assert "<b>Status</b>" in rendered
    assert "für dich" in rendered
    assert "Bitte prüfe deinen Server." in rendered
    assert "Ihnen" not in rendered
    assert "<blockquote expandable>" in rendered


def test_bot_api9_copy_and_feedback_keyboard() -> None:
    markup = build_bot_api9_markup(
        triage_tier="normal",
        copy_buttons=[{"label": "Copy ID", "copy_text": "abc-123"}],
    )
    assert markup is not None
    rows = markup["inline_keyboard"]
    assert rows[0][0]["copy_text"]["text"] == "abc-123"
    assert len(rows[-1]) == 3


def test_persistent_tag_map_roundtrip(tmp_path: Path) -> None:
    db = str(tmp_path / "tags.db")
    upsert_tag("ci:repo/main", chat_id="42", topic_id=1002, message_id=99, text="Failed", occurrence_count=1, db_path=db)
    rec = lookup_tag("ci:repo/main", db_path=db)
    assert rec is not None
    assert rec["message_id"] == 99
    assert rec["occurrence_count"] == 1
    upsert_tag("ci:repo/main", chat_id="42", topic_id=1002, message_id=99, text="Recovered", occurrence_count=2, db_path=db)
    rec2 = lookup_tag("ci:repo/main", db_path=db)
    assert rec2 is not None and rec2["occurrence_count"] == 2


def test_destructive_confirm_token_roundtrip() -> None:
    tok = make_confirm_token("t1", "m1", "delete:cache", "u1")
    assert verify_confirm_token(tok, "t1", "m1", "delete:cache", "u1") is True
    assert verify_confirm_token("bad-token", "t1", "m1", "delete:cache", "u1") is False
    assert verify_confirm_token(tok, "t1", "m1", "delete:other", "u1") is False
