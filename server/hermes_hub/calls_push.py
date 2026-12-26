"""Speech text cleanup, VAPID key management, and Web Push subscription helpers for calls."""

from __future__ import annotations

import base64
import json
import logging
import os
import re

from .config import DATA_DIR

log = logging.getLogger("hub.calls")

VAPID_FILE = os.path.join(DATA_DIR, "vapid.json")
SUBS_FILE = os.path.join(DATA_DIR, "push_subs.json")
VAPID_CLAIMS = {"sub": "mailto:admin@example.com"}

_vapid_cache: dict[str, str] = {}

HALLUCINATION_RE = re.compile(
    r"^[\s.,!?…\"'()-]*(?:"
    r"vielen\s+dank(?:\s+f[üu]r(?:s)?\s+(?:zuschauen|zuh[öo]ren|ihre\s+aufmerksamkeit))?|"
    r"danke(?:\s+sch[öo]n|\s+f[üu]r(?:s)?\s+(?:zuschauen|zuh[öo]ren))?|"
    r"thank\s+you(?:\s+for\s+watching|\s+very\s+much)?|"
    r"untertitel(?:\s+von\s+.*|\s+im\s+auftrag\s+des\s+zdf.*)?|"
    r"subtitles\s+by.*|amara\.org.*|swr\s*\d*|zdf|wdr|ard|"
    r"bis\s+zum\s+n[äa]chsten\s+mal|tsch[üu]ss|auf\s+wiedersehen|"
    r"musik|applaus|lachen|stille|rauschen|\[.*?\]|\(.*?\)"
    r")[\s.,!?…\"'()-]*$",
    re.IGNORECASE,
)


def filter_stt_hallucination(text: str) -> str:
    """Reject classic Whisper v3 silence/noise hallucinations (e.g. 'Vielen Dank.', 'Untertitel...')."""
    cleaned = (text or "").strip()
    if len(cleaned) < 2:
        return ""
    if HALLUCINATION_RE.match(cleaned):
        log.info("Filtered Whisper noise hallucination: %r", cleaned)
        return ""
    words = [re.sub(r"[^\wÄÖÜäöüß]", "", w).lower() for w in cleaned.split() if w]
    if not words:
        return ""
    if len(words) >= 3 and len(set(words)) == 1:
        log.info("Filtered repetitive STT hallucination: %r", cleaned)
        return ""
    return cleaned


def strip_markdown_for_speech(text: str) -> str:
    """Clean Markdown formatting and reasoning blocks so TTS reads natural fluent prose."""
    cleaned = re.sub(r"(?i)<think>[\s\S]*?</think>", "", text)
    cleaned = re.sub(r"(?i)<thought>[\s\S]*?</thought>", "", cleaned)
    cleaned = re.sub(r"```[\s\S]*?```", " Code-Block im Chat. ", cleaned)
    cleaned = re.sub(r"`([^`]+)`", r"\1", cleaned)
    cleaned = re.sub(r"\[([^\]]+)\]\([^\)]+\)", r"\1", cleaned)
    cleaned = re.sub(r"[*_~#>|-]+", " ", cleaned)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    return cleaned[:900] if cleaned else "Erledigt."


def get_vapid_keys() -> dict[str, str]:
    """Load or generate persistent VAPID keys for Web Push."""
    if _vapid_cache:
        return _vapid_cache
    os.makedirs(DATA_DIR, exist_ok=True)
    if os.path.isfile(VAPID_FILE):
        try:
            with open(VAPID_FILE, encoding="utf-8") as f:
                data = json.load(f)
                if data.get("private_pem") and data.get("public_key"):
                    _vapid_cache.update(data)
                    return _vapid_cache
        except (OSError, json.JSONDecodeError) as exc:
            log.warning("vapid load failed: %s", exc)

    from cryptography.hazmat.primitives import serialization
    from py_vapid import Vapid

    vapid = Vapid()
    vapid.generate_keys()
    priv_pem = vapid.private_pem().decode("utf-8")
    pub_raw = vapid.public_key.public_bytes(serialization.Encoding.X962, serialization.PublicFormat.UncompressedPoint)
    pub_b64 = base64.urlsafe_b64encode(pub_raw).decode("utf-8").rstrip("=")
    _vapid_cache.update({"private_pem": priv_pem, "public_key": pub_b64})
    try:
        with open(VAPID_FILE, "w", encoding="utf-8") as f:
            json.dump(_vapid_cache, f)
    except OSError as exc:
        log.warning("vapid save failed: %s", exc)
    return _vapid_cache


def load_subscriptions() -> list[dict]:
    if not os.path.isfile(SUBS_FILE):
        return []
    try:
        with open(SUBS_FILE, encoding="utf-8") as f:
            data = json.load(f)
            return data if isinstance(data, list) else []
    except (OSError, json.JSONDecodeError):
        return []


def add_subscription(sub: dict) -> int:
    os.makedirs(DATA_DIR, exist_ok=True)
    subs = [s for s in load_subscriptions() if s.get("endpoint") != sub.get("endpoint")]
    subs.append(sub)
    try:
        with open(SUBS_FILE, "w", encoding="utf-8") as f:
            json.dump(subs[-25:], f)
    except OSError as exc:
        log.warning("sub save failed: %s", exc)
    return len(subs)


def _send_web_push_sync(payload_json: str) -> int:
    from pywebpush import WebPushException, webpush

    keys = get_vapid_keys()
    subs = load_subscriptions()
    alive = []
    sent = 0
    for sub in subs:
        try:
            webpush(
                subscription_info=sub,
                data=payload_json,
                vapid_private_key=keys["private_pem"],
                vapid_claims=dict(VAPID_CLAIMS),
                ttl=120,
            )
            alive.append(sub)
            sent += 1
        except WebPushException as exc:
            status = getattr(exc.response, "status_code", 0)
            if status not in (404, 410):
                alive.append(sub)
            log.warning("webpush failed (%s): %s", status, exc)
        except Exception as exc:
            alive.append(sub)
            log.warning("webpush error: %s", exc)
    if len(alive) != len(subs):
        try:
            with open(SUBS_FILE, "w", encoding="utf-8") as f:
                json.dump(alive, f)
        except OSError as exc:
            log.warning("sub cleanup failed: %s", exc)
    return sent
