"""Fast Talker-Reasoner Split (`csells/awesome-jarvis` Blueprint §1 & §3).

Keeps the conversational voice loop ('Talker') ultra-responsive (<800ms time-to-first-audio):
1. Intercepts spoken oversight commands ('Ja, freigeben', 'Nein, ablehnen', 'Stopp alle Agenten') in <5ms.
2. Uses OmniRoute fast-tier model with a compact live context (active agents + pending approvals).
3. If a request requires heavy coding, multi-file edits, or slow MCP tools, the Talker replies immediately
   in 1-2 spoken sentences AND dispatches the heavy job asynchronously to Hermes/Paseo in the background.
"""

from __future__ import annotations

import asyncio
import logging
import re
import time

from aiohttp import web

from .calls import broadcast_event, strip_markdown_for_speech
from .config import SUMMARY_MODEL
from .decisions_client import evaluate_decisions
from .upstream import upstream
from .voice_oversight import (
    get_pending_approvals,
    kill_active_agents,
    match_voice_oversight_intent,
    resolve_approval,
)

log = logging.getLogger("hub.voice_talker")
talker_routes = web.RouteTableDef()
_bg_tasks: set[asyncio.Task[object]] = set()

HEAVY_WORK_RE = re.compile(
    r"\b(?:"
    r"implement(?:ier\w*)?|programmier\w*|refactor\w*|baue?\s+ein\w*|erstell\w*\s+ein\s+(?:pr|pull\s+request|skript|feature|repo)|"
    r"fix(?:e)?\s+(?:den\s+bug|das\s+problem|die\s+ci|den\s+fehler)|"
    r"analysier\w*\s+(?:das\s+repo|alle\s+dateien|die\s+logs)|"
    r"deploy\w*| führe?\s+(?:pytest|tests|build)\s+aus|"
    r"recherchier\w*\s+ausf[üu]hrlich|deep\s+research|starte?\s+einen?\s+agent(?:en)?"
    r")\b",
    re.IGNORECASE,
)


def classify_needs_background_worker(prompt: str) -> bool:
    """Return True if the user's spoken turn requires heavy background worker execution."""
    text = (prompt or "").strip()
    if len(text) > 220:
        return True
    return bool(HEAVY_WORK_RE.search(text))


async def classify_needs_background_worker_smart(prompt: str) -> bool:
    """Use `gemini-decision-2` (~150ms, 0 output tokens) with regex fallback for Talker-Reasoner handoff."""
    if classify_needs_background_worker(prompt):
        return True
    text = (prompt or "").strip()
    if len(text) < 24:
        return False
    res = await evaluate_decisions(
        text,
        {
            "needs_background_worker": {
                "type": "noul",
                "instructions": "Does this request require heavy coding, multi-file edits, deep research, or long-running background tools rather than a quick spoken answer?",
            }
        },
        timeout_s=1.2,
    )
    if res:
        ans = (res.get("answers") or {}).get("needs_background_worker") or {}
        if float(ans.get("confidence", 0.0) or 0.0) >= 0.7 and float(ans.get("noul", 0.0) or 0.0) >= 0.75:
            return True
    return False


async def _dispatch_background_to_hermes(session_id: str | None, prompt: str) -> None:
    """Run the heavy request asynchronously in Hermes and push an SSE notification when done."""
    try:
        sid = session_id
        if not sid:
            created = await upstream.hermes(
                "POST",
                "/api/sessions",
                {"title": f"🎙️ Voice Task: {prompt[:40]}", "source": "api_server"},
            )
            sid = created.get("id") or created.get("session_id") or created.get("session", {}).get("id")
        if not sid:
            return
        res = await upstream.hermes("POST", f"/api/sessions/{sid}/chat", {"message": prompt})
        reply = str(res.get("reply") or res.get("response") or res.get("message") or "").strip()
        if reply:
            broadcast_event(
                "talker.worker_completed",
                {
                    "session_id": sid,
                    "prompt": prompt[:120],
                    "reply": reply,
                    "spoken_summary": strip_markdown_for_speech(reply)[:320],
                    "timestamp": time.time(),
                },
            )
    except Exception as exc:
        log.warning("Background talker worker failed: %s", exc)


@talker_routes.post("/api/voice/talker")
async def voice_talker(request: web.Request) -> web.Response:
    """Ultra-low-latency (<800ms target) conversational Talker endpoint with Reasoner hand-off."""
    t0 = time.monotonic()
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    prompt = str(body.get("message") or body.get("prompt") or "").strip()
    session_id = body.get("session_id")
    persona_slug = str(body.get("persona") or "").strip()
    origin_dev = str(body.get("origin_device_id") or request.headers.get("X-Device-Id") or "voice").strip()
    origin_plat = str(body.get("origin_platform") or "android").strip()
    if not prompt:
        return web.json_response({"error": "empty message"}, status=400)

    from .assistant_context import build_assistant_system_clause, get_assistant_context
    from .auth import request_user
    from .chat_router import dispatch_smart_chat_route
    from .config import ALLOWED_USER_ID

    uid = request_user(request) or (ALLOWED_USER_ID.split(",")[0].strip() if ALLOWED_USER_ID else "default")
    ctx = get_assistant_context(uid)
    prefs = ctx.get("preferences", {})
    cont_enabled = bool(prefs.get("voice_continuation_enabled", True))
    cont_ms = int(prefs.get("voice_continuation_seconds", 8)) * 1000

    # 1. Fast-Path (<5ms): Check if user spoke an oversight approval, denial, or kill-switch command
    pending = get_pending_approvals()
    oversight_intent = match_voice_oversight_intent(prompt, has_pending_approval=len(pending) > 0)
    if oversight_intent:
        if oversight_intent in ("approve", "deny"):
            res = await resolve_approval(None, oversight_intent)
        else:
            res = await kill_active_agents(kill_all=(oversight_intent == "kill_all"))
        reply_text = str(res.get("spoken_reply") or "Ausgeführt.")
        return web.json_response(
            {
                "ok": True,
                "mode": "oversight_fast_path",
                "intent": oversight_intent,
                "reply": reply_text,
                "spoken_reply": reply_text,
                "delegated": False,
                "continue_listening": cont_enabled,
                "continuation_window_ms": cont_ms,
                "latency_ms": round((time.monotonic() - t0) * 1000, 1),
            }
        )

    # 1b. Smart Chat Route (Timers, Room-aware HA, Mini-Apps, Conversation End)
    routed = await dispatch_smart_chat_route(
        message=prompt,
        user_id=uid,
        origin_device_id=origin_dev,
        origin_platform=origin_plat,
        is_voice=True,
    )
    if routed:
        spoken_r = strip_markdown_for_speech(str(routed.get("spoken_reply") or routed["text"]))
        return web.json_response(
            {
                "ok": True,
                "mode": "smart_route",
                "intent": routed.get("intent"),
                "reply": routed["text"],
                "spoken_reply": spoken_r,
                "action": routed.get("action"),
                "delegated": False,
                "continue_listening": bool(routed.get("continue_listening", cont_enabled)),
                "continuation_window_ms": int(routed.get("continuation_window_ms", cont_ms)),
                "latency_ms": round((time.monotonic() - t0) * 1000, 1),
            }
        )

    # 2. Check if request needs background Reasoner/Worker hand-off
    needs_worker = await classify_needs_background_worker_smart(prompt)
    pending_ctx = (
        f"Offene Freigaben ({len(pending)}): {pending[0]['summary']}" if pending else "Keine offenen Freigaben."
    )

    persona_prefix = ""
    try:
        from .persona_card import render_persona_system_clause

        persona_prefix = render_persona_system_clause(persona_slug or None) + "\n"
    except Exception as exc:
        log.debug("Persona card rendering skipped: %s", exc)

    target_model = SUMMARY_MODEL
    try:
        from personal.hermes.scripts.trace_learning_router import TraceDrivenPolicy

        rec = TraceDrivenPolicy().recommend(prompt, is_voice=True)
        if rec.get("recommended_combo"):
            target_model = str(rec["recommended_combo"])
    except Exception as exc:
        log.debug("Trace learning router skipped: %s", exc)

    assistant_clause = build_assistant_system_clause(uid, origin_dev)
    if needs_worker:
        task = asyncio.create_task(_dispatch_background_to_hermes(session_id, prompt))
        _bg_tasks.add(task)
        task.add_done_callback(_bg_tasks.discard)
        sys_prompt = (
            f"{persona_prefix}{assistant_clause}\nDu bist J.A.R.V.I.S. (Hermes Voice Talker) für Smart Home Launcher Contributors. "
            "Die Anfrage wurde gerade asynchron an deinen Hintergrund-Worker übergeben. "
            "Bestätige Owner in maximal 1 bis 2 kurzen, natürlich sprechbaren deutschen Sätzen, "
            "dass du die Aufgabe gestartet hast und dich sofort meldest, sobald das Ergebnis vorliegt. "
            "Keine Markdown-Formatierung, keine Floskeln."
        )
    else:
        sys_prompt = (
            f"{persona_prefix}{assistant_clause}\nDu bist J.A.R.V.I.S. (Hermes Voice Talker) für Smart Home Launcher Contributors. "
            f"Aktueller Status: {pending_ctx} "
            "Antworte präzise, direkt und natürlich auf Deutsch in 1 bis 3 kurzen Sätzen für die Sprachausgabe. "
            "Keine Zustimmungs-Floskeln ('Da hast du recht', 'Gerne!'), keine Markdown-Listen."
        )

    try:
        raw_reply = await upstream.llm(
            target_model,
            sys_prompt,
            prompt,
            max_tokens=180,
        )
    except Exception as exc:
        log.warning("Fast talker LLM fallback: %s", exc)
        raw_reply = (
            "Aufgabe wurde im Hintergrund an den Worker delegiert. Ich melde mich mit dem Ergebnis."
            if needs_worker
            else "Verstanden."
        )

    try:
        from .persona_card import enforce_anti_sycophancy

        raw_reply = enforce_anti_sycophancy(raw_reply)
    except Exception as exc:
        log.debug("Anti-sycophancy filter skipped: %s", exc)

    spoken = strip_markdown_for_speech(raw_reply)
    return web.json_response(
        {
            "ok": True,
            "mode": "talker_delegated" if needs_worker else "talker_direct",
            "reply": raw_reply,
            "spoken_reply": spoken,
            "delegated": needs_worker,
            "pending_approvals": len(pending),
            "continue_listening": cont_enabled,
            "continuation_window_ms": cont_ms,
            "latency_ms": round((time.monotonic() - t0) * 1000, 1),
        }
    )
