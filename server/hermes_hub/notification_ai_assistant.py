"""3-tier hybrid notification AI assistant with substantive-only draft replies.

Cascade order:
  - Tier 0: PG18 `halfvec(384)` semantic dedup + learned reflex playbooks (<10ms)
  - Tier 1: Pixel 10 Pro AICore pre-computed triage/draft fields
  - Tier 2: Hub OmniRoute (`auto/fast` -> `auto/smart`) via `server.shared_omniroute`

Safety rule: Draft replies are NEVER auto-sent; `ai_draft_reply` is populated ONLY when
context length >= 25 chars and draft has > 3 words without trivial filler content.
"""

from __future__ import annotations

import hashlib
import logging
import re
from typing import Any

from server.shared_omniroute import omniroute_chat_json

from . import notification_vector_learner as learner
from .config import OMNIROUTE_KEY, OMNIROUTE_URL

log = logging.getLogger("hub.notification_ai_assistant")

MIN_CONTEXT_CHARS = 25
MIN_DRAFT_WORDS = 4  # strictly > 3 words
SEMANTIC_TRIAGE_SKIP_THRESHOLD = 0.94
MAX_FINGERPRINT_CACHE = 2000
_TRIAGED_FINGERPRINTS: dict[str, dict[str, Any]] = {}


def compute_content_fingerprint(
    source_plugin_id: str,
    dedup_key: str,
    title: str,
    message: str,
) -> str:
    """Compute deterministic SHA-256 fingerprint for single-pass triage deduplication."""
    raw = "\x1f".join(
        [
            (source_plugin_id or "").strip().lower(),
            (dedup_key or "").strip().lower(),
            (title or "").strip().lower(),
            (message or "").strip().lower(),
        ]
    )
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


def reset_triage_cache() -> None:
    """Clear the triaged content-fingerprint cache (intended for unit tests)."""
    _TRIAGED_FINGERPRINTS.clear()


def _remember_fingerprint(fp: str, result: dict[str, Any]) -> dict[str, Any]:
    if fp:
        if len(_TRIAGED_FINGERPRINTS) >= MAX_FINGERPRINT_CACHE:
            _TRIAGED_FINGERPRINTS.pop(next(iter(_TRIAGED_FINGERPRINTS)), None)
        _TRIAGED_FINGERPRINTS[fp] = dict(result)
    return result

_TRIVIAL_FILLER_EXACT = frozenset(
    {
        "ok",
        "okay",
        "k",
        "kk",
        "thanks",
        "thank you",
        "thx",
        "ty",
        "danke",
        "vielen dank",
        "super",
        "cool",
        "nice",
        "great",
        "gut",
        "alles klar",
        "passt",
        "ja",
        "nein",
        "jo",
        "sure",
        "got it",
        "sounds good",
        "noted",
        "will do",
        "no problem",
    }
)
_WORD_RE = re.compile(r"[^\W_]+", re.UNICODE)
_FILLER_START_RE = re.compile(
    r"^(?:ok|okay|thanks|thank you|thx|danke|super|cool|nice|gut|alles klar|passt|got it|sounds good)\b",
    re.IGNORECASE,
)


def _extract_words(text: str) -> list[str]:
    return _WORD_RE.findall(text or "")


def filter_substantive_draft(context_text: str, draft: str | None) -> str | None:
    """Return draft reply only if context >= 25 chars and draft is substantive (>3 words)."""
    ctx = (context_text or "").strip()
    if len(ctx) < MIN_CONTEXT_CHARS:
        return None
    clean_draft = (draft or "").strip()
    if not clean_draft:
        return None
    normalized = re.sub(r"[^\w\s]+", "", clean_draft.lower()).strip()
    if normalized in _TRIVIAL_FILLER_EXACT:
        return None
    words = _extract_words(clean_draft)
    if len(words) < MIN_DRAFT_WORDS:
        return None
    # Reject short filler-only phrases padded with trivial words (e.g., "ok thanks so much")
    non_filler = [w for w in words if w.lower() not in {"ok", "okay", "thanks", "thank", "you", "danke", "super", "cool", "gut", "so", "much", "ja", "alles", "klar"}]
    if len(non_filler) < 2 and _FILLER_START_RE.match(clean_draft):
        return None
    return clean_draft[:400]


def _extract_aicore_fields(payload: dict[str, Any]) -> dict[str, Any] | None:
    nested = payload.get("aicore") if isinstance(payload.get("aicore"), dict) else {}
    summary = str(nested.get("summary") or payload.get("aicore_summary") or "").strip()
    category = str(nested.get("category") or payload.get("aicore_category") or "").strip().lower()
    draft = nested.get("draft_reply") if "draft_reply" in nested else payload.get("aicore_draft_reply")
    soft_dismiss = nested.get("soft_dismiss") if "soft_dismiss" in nested else payload.get("aicore_soft_dismiss")
    priority_raw = nested.get("priority") if "priority" in nested else payload.get("aicore_priority")
    if not any(v not in (None, "") for v in (summary, category, draft, soft_dismiss, priority_raw)):
        return None
    priority = int(priority_raw) if priority_raw not in (None, "") else 3
    return {
        "summary": summary,
        "category": category or "general",
        "priority": max(1, min(5, priority)),
        "draft_reply": str(draft or "").strip(),
        "soft_dismiss": bool(soft_dismiss) if soft_dismiss is not None else False,
    }


async def _call_omniroute_triage(
    package_name: str,
    title: str,
    body: str,
    *,
    model: str,
) -> dict[str, Any] | None:
    if not OMNIROUTE_URL:
        return None
    prompt = (
        "Classify this notification and optionally propose a concise substantive reply draft "
        "(only if the message clearly warrants a real reply). Respond ONLY as JSON with keys: "
        '{"category": "general|chat|work|security|promo|system", "priority": 1-5, '
        '"summary": "short", "soft_dismiss": bool, "draft_reply": string|null}.\n'
        f"App: {package_name}\nTitle: {title}\nBody: {body[:600]}"
    )
    try:
        res = await omniroute_chat_json(
            OMNIROUTE_URL,
            [{"role": "user", "content": prompt}],
            api_key=OMNIROUTE_KEY,
            model=model,
            temperature=0.1,
            max_tokens=220,
            timeout_s=4.5,
            max_retries=0,
            default=None,
        )
        return res if isinstance(res, dict) else None
    except (RuntimeError, OSError, TimeoutError, ValueError) as exc:
        log.debug("OmniRoute triage (%s) skipped: %s", model, exc)
        return None


async def triage_notification(
    payload: dict[str, Any],
    *,
    allow_llm: bool = True,
) -> dict[str, Any]:
    """Run the 3-tier hybrid triage cascade without ever auto-sending replies."""
    pkg = str(payload.get("package_name") or payload.get("package") or "").strip().lower()
    title = str(payload.get("title") or "").strip()
    body = str(payload.get("body") or payload.get("text") or "").strip()
    context_text = f"{title} {body}".strip()
    can_reply = bool(payload.get("can_reply", False))
    src_plugin = str(payload.get("source_plugin_id") or payload.get("source") or pkg).strip().lower()
    dedup_key = str(payload.get("dedup_key") or payload.get("os_key") or payload.get("id") or "").strip()
    fp = str(payload.get("content_fingerprint") or compute_content_fingerprint(src_plugin, dedup_key, title, body))
    force_skip_llm = bool(payload.get("skip_llm", False)) or payload.get("llm_tokens") == 0

    # Tier 0a: Exact content-fingerprint cache (single-pass guarantee, 0 LLM tokens)
    cached = _TRIAGED_FINGERPRINTS.get(fp)
    if cached is not None:
        return {**cached, "tier": "tier0_fingerprint_cache", "content_fingerprint": fp, "skipped_llm": True, "llm_tokens": 0}

    # Tier 0b: Learned reflex playbook + PG18 halfvec dedup (cosine >= 0.94 -> 0 LLM tokens)
    reflex = await learner.match_reflex_playbook(pkg, context_text)
    if reflex is not None:
        act = str(reflex.get("action") or "allow").lower()
        return _remember_fingerprint(
            fp,
            {
                "tier": "tier0_reflex",
                "category": str(payload.get("category") or "general"),
                "priority": 4 if act == "allow" else 1,
                "summary": title or body[:120],
                "soft_dismiss": act in ("soft_dismiss", "dismiss", "mute"),
                "ai_draft_reply": None,
                "auto_send": False,
                "requires_user_confirm": True,
                "reflex_id": reflex.get("id"),
                "reflex_action": act,
                "content_fingerprint": fp,
                "skipped_llm": True,
                "llm_tokens": 0,
            },
        )

    dup = await learner.find_semantic_duplicate(
        pkg,
        title,
        body,
        threshold=SEMANTIC_TRIAGE_SKIP_THRESHOLD,
    )
    if dup is not None:
        return _remember_fingerprint(
            fp,
            {
                "tier": "tier0_dedup",
                "duplicate_of": dup.get("id"),
                "similarity": float(dup.get("score") or 1.0),
                "category": str(dup.get("category") or "general"),
                "priority": int(payload.get("priority") or 3),
                "summary": title or body[:120],
                "soft_dismiss": False,
                "ai_draft_reply": None,
                "auto_send": False,
                "requires_user_confirm": True,
                "content_fingerprint": fp,
                "skipped_llm": True,
                "llm_tokens": 0,
            },
        )

    weight_rec = await learner.get_preference_weight(pkg, str(payload.get("category") or "general"))
    weight_val = float(weight_rec.get("weight") or 0.0)
    suppress_ai_dismiss = weight_val <= -0.3

    # Tier 1: Pixel 10 Pro AICore pre-computed fields
    aicore = _extract_aicore_fields(payload)
    if aicore is not None:
        draft = filter_substantive_draft(context_text, aicore["draft_reply"]) if can_reply else None
        soft = False if suppress_ai_dismiss else aicore["soft_dismiss"]
        return _remember_fingerprint(
            fp,
            {
                "tier": "tier1_aicore",
                "category": aicore["category"],
                "priority": aicore["priority"],
                "summary": aicore["summary"] or title or body[:120],
                "soft_dismiss": soft,
                "ai_draft_reply": draft,
                "auto_send": False,
                "requires_user_confirm": True,
                "suppressed_by_feedback": suppress_ai_dismiss and aicore["soft_dismiss"],
                "content_fingerprint": fp,
                "llm_tokens": 0,
            },
        )

    # Tier 2: Hub OmniRoute (auto/fast -> auto/smart)
    if allow_llm and not force_skip_llm:
        for model in ("auto/fast", "auto/smart"):
            llm = await _call_omniroute_triage(pkg, title, body, model=model)
            if llm is None:
                continue
            raw_draft = llm.get("draft_reply")
            draft = filter_substantive_draft(context_text, str(raw_draft) if raw_draft else None) if can_reply else None
            soft_req = bool(llm.get("soft_dismiss", False))
            priority = max(1, min(5, int(llm.get("priority") or 3)))
            return _remember_fingerprint(
                fp,
                {
                    "tier": f"tier2_omniroute:{model}",
                    "category": str(llm.get("category") or "general").lower(),
                    "priority": priority,
                    "summary": str(llm.get("summary") or title or body[:120])[:180],
                    "soft_dismiss": False if suppress_ai_dismiss else soft_req,
                    "ai_draft_reply": draft,
                    "auto_send": False,
                    "requires_user_confirm": True,
                    "suppressed_by_feedback": suppress_ai_dismiss and soft_req,
                    "content_fingerprint": fp,
                },
            )

    return _remember_fingerprint(
        fp,
        {
            "tier": "tier0_deterministic" if force_skip_llm else "fallback_rule",
            "category": str(payload.get("category") or "general"),
            "priority": max(1, min(5, int(payload.get("priority") or 3))),
            "summary": title or body[:120],
            "soft_dismiss": False,
            "ai_draft_reply": None,
            "auto_send": False,
            "requires_user_confirm": True,
            "content_fingerprint": fp,
            "skipped_llm": force_skip_llm,
            "llm_tokens": 0,
        },
    )
