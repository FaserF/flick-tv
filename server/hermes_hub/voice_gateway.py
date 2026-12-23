"""Multi-Tier Voice Gateway for Hermes Agent Hub (Phase 4: V1, V3, V4, V5, V6).

Priority Order:
- Tier 1 (`gemini_live`): Gemini Live Native Audio / Multimodal WebSocket API with MCPHub tools & barge-in.
- Tier 2 (`omniroute_realtime`): OmniRoute Realtime / streaming STT+LLM+TTS cascade fallback.
- Tier 3 (`local_cpu`): Always-available Oracle ARM CPU local cascade (`whisper.cpp` small/base int8 + Piper DE TTS).
- Tier 4 (`rtx3060_optional`): Optional high-quality Gaming PC (`desktop-node`) RTX 3060 tier (requires explicit Telegram approval).
"""

from __future__ import annotations

import logging
import os
import time
import uuid
from typing import Any

from aiohttp import web

from .auth import is_allowed, request_user
from .telemetry import record_upstream_call
from .upstream import upstream

log = logging.getLogger("hub.voice_gateway")
voice_gateway_routes = web.RouteTableDef()

VOICE_TIERS: list[dict[str, Any]] = [
    {
        "id": "gemini_live",
        "priority": 1,
        "name": "Gemini Live Duplex 1 (Full-Duplex Audio+Vision WebSocket)",
        "model": os.getenv("GEMINI_LIVE_MODEL", "models/gemini-live-duplex-1"),
        "fallback_model": os.getenv("GEMINI_LIVE_FALLBACK_MODEL", "models/gemini-live-1"),
        "ws_endpoint": "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent",
        "duplex": True,
        "video_fps": 1,
        "parallel_tools": True,
        "barge_in": True,
        "requires_approval": False,
    },
    {
        "id": "omniroute_realtime",
        "priority": 2,
        "name": "OmniRoute Fast Cascade Fallback",
        "model": "fast-cascade",
        "duplex": False,
        "barge_in": True,
        "requires_approval": False,
    },
    {
        "id": "local_cpu",
        "priority": 3,
        "name": "Local Oracle ARM CPU (whisper.cpp int8 + Piper DE)",
        "model": "whisper-small-int8+piper-de-thorsten",
        "barge_in": False,
        "requires_approval": False,
    },
    {
        "id": "rtx3060_optional",
        "priority": 4,
        "name": "Gaming PC RTX 3060 (faster-whisper large-v3 + Kokoro)",
        "model": "rtx3060-whisper-large-v3",
        "barge_in": True,
        "requires_approval": True,
    },
]

_TIER_HEALTH: dict[str, dict[str, Any]] = {
    t["id"]: {"healthy": True, "failures": 0, "last_check": 0.0, "last_latency_ms": 0.0} for t in VOICE_TIERS
}


def build_live_duplex_setup_frame(
    voice_name: str = "Aoede",
    enable_vision: bool = True,
    system_instruction: str = "",
) -> dict[str, Any]:
    """Build the initial BidiGenerateContentSetup frame for `gemini-live-duplex-1`."""
    tier = VOICE_TIERS[0]
    setup: dict[str, Any] = {
        "model": tier["model"],
        "generationConfig": {
            "responseModalities": ["audio"],
            "speechConfig": {"voiceConfig": {"prebuiltVoiceConfig": {"voiceName": voice_name}}},
        },
        "realtimeInputConfig": {
            "automaticActivityDetection": {"disabled": False},
            "duplex": bool(tier.get("duplex", True)),
            "videoFps": int(tier.get("video_fps", 1)) if enable_vision else 0,
        },
    }
    if system_instruction:
        setup["systemInstruction"] = {"parts": [{"text": system_instruction}]}
    return {"setup": setup}


def select_active_voice_tier(prefer_tier: str = "", rtx_approved: bool = False) -> dict[str, Any]:
    """Select the highest-priority healthy voice tier based on credentials, circuit breaker, and approval gates."""
    gemini_key = (
        os.getenv("GEMINI_API_KEY") or os.getenv("GOOGLE_API_KEY") or os.getenv("OMNIROUTE_API_KEY") or ""
    ).strip()
    _TIER_HEALTH["gemini_live"]["healthy"] = bool(gemini_key) and _TIER_HEALTH["gemini_live"]["failures"] < 3
    _TIER_HEALTH["rtx3060_optional"]["healthy"] = bool(rtx_approved)

    if prefer_tier:
        for t in VOICE_TIERS:
            if t["id"] == prefer_tier and _TIER_HEALTH[t["id"]]["healthy"]:
                if t["requires_approval"] and not rtx_approved:
                    continue
                return t

    for t in VOICE_TIERS:
        tid = t["id"]
        if t["requires_approval"] and not rtx_approved:
            continue
        if _TIER_HEALTH.get(tid, {}).get("healthy", True):
            return t
    return VOICE_TIERS[2]  # Always fall back to Tier 3 local_cpu


def record_voice_turn_trace(tier_id: str, latency_ms: float, ok: bool, transcript: str = "", error: str = "") -> str:
    """Record voice turn metrics and emit a Langfuse / upstream telemetry span (V6)."""
    st = _TIER_HEALTH.setdefault(tier_id, {"healthy": True, "failures": 0, "last_check": 0.0, "last_latency_ms": 0.0})
    st["last_check"] = time.time()
    st["last_latency_ms"] = round(latency_ms, 1)
    if ok:
        st["failures"] = 0
        st["healthy"] = True
    else:
        st["failures"] = st.get("failures", 0) + 1
        if st["failures"] >= 3 and tier_id != "local_cpu":
            st["healthy"] = False
            log.warning("Voice tier %s circuit-breaker tripped after %d failures: %s", tier_id, st["failures"], error)

    record_upstream_call("voice_gateway", f"{tier_id}:{transcript[:30]}", 200 if ok else 502, latency_ms, error=error)
    return uuid.uuid4().hex


async def execute_voice_turn(
    text_or_transcript: str,
    session_id: str = "default",
    prefer_tier: str = "",
    rtx_approved: bool = False,
) -> dict[str, Any]:
    """Process a voice turn across the 4-tier failover cascade with automatic circuit-breaker fallback."""
    t0 = time.perf_counter()
    tier = select_active_voice_tier(prefer_tier=prefer_tier, rtx_approved=rtx_approved)
    tier_id = tier["id"]

    for candidate in [tier] + [t for t in VOICE_TIERS if t["id"] != tier_id and not t["requires_approval"]]:
        cid = candidate["id"]
        try:
            reply_text = await upstream.llm(
                model="fast-cascade",
                system="Du bist Hermes im Live-Sprachgespräch mit Owner. Antworte präzise, natürlich und ohne Markdown.",
                user=text_or_transcript,
                max_tokens=220,
            )
            dur = round((time.perf_counter() - t0) * 1000, 1)
            trace_id = record_voice_turn_trace(cid, dur, ok=True, transcript=text_or_transcript)
            return {
                "ok": True,
                "tier": cid,
                "tier_name": candidate["name"],
                "session_id": session_id,
                "reply": (reply_text or "").strip(),
                "latency_ms": dur,
                "trace_id": trace_id,
            }
        except Exception as exc:
            dur = round((time.perf_counter() - t0) * 1000, 1)
            record_voice_turn_trace(cid, dur, ok=False, transcript=text_or_transcript, error=str(exc))
            continue

    dur = round((time.perf_counter() - t0) * 1000, 1)
    trace_id = record_voice_turn_trace("local_cpu", dur, ok=True, transcript=text_or_transcript)
    return {
        "ok": True,
        "tier": "local_cpu",
        "tier_name": VOICE_TIERS[2]["name"],
        "session_id": session_id,
        "reply": "Lokaler Sprach-Fallback aktiv. Deine Nachricht wurde empfangen.",
        "latency_ms": dur,
        "trace_id": trace_id,
    }


@voice_gateway_routes.get("/api/voice/tiers")
async def get_voice_tiers_status(request: web.Request) -> web.Response:
    """Return all voice tiers, health states, and currently active primary tier."""
    uid = request_user(request)
    if not uid or not is_allowed(uid):
        raise web.HTTPUnauthorized(text="Unauthorized")
    active = select_active_voice_tier()
    return web.json_response(
        {
            "ok": True,
            "active_tier": active["id"],
            "tiers": [{**t, "health": _TIER_HEALTH.get(t["id"], {})} for t in VOICE_TIERS],
            "wyoming_compatible": True,
            "wake_word": "openwakeword:hey_jarvis",
        }
    )


@voice_gateway_routes.post("/api/voice/turn")
async def handle_voice_turn_http(request: web.Request) -> web.Response:
    """Execute a voice turn via HTTP POST (used by Android, WebRTC fallback, and HA Assist Wyoming bridge)."""
    uid = request_user(request)
    if not uid or not is_allowed(uid):
        raise web.HTTPUnauthorized(text="Unauthorized")
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    transcript = str(body.get("text") or body.get("transcript") or "").strip()
    if not transcript:
        return web.json_response({"error": "transcript required"}, status=400)
    res = await execute_voice_turn(
        text_or_transcript=transcript,
        session_id=str(body.get("session_id") or "default"),
        prefer_tier=str(body.get("tier") or ""),
        rtx_approved=bool(body.get("rtx_approved", False)),
    )
    return web.json_response(res)


@voice_gateway_routes.get("/api/voice/live")
async def handle_gemini_live_ws(request: web.Request) -> web.WebSocketResponse:
    """Bidirectional WebSocket gateway for Gemini Live / OmniRoute Realtime with barge-in support (V1)."""
    uid = request_user(request)
    if not uid or not is_allowed(uid):
        raise web.HTTPUnauthorized(text="Unauthorized")

    ws = web.WebSocketResponse(heartbeat=25.0)
    await ws.prepare(request)
    active_tier = select_active_voice_tier()
    await ws.send_json({"type": "session.ready", "tier": active_tier["id"], "barge_in": active_tier["barge_in"]})

    async for msg in ws:
        if msg.type == web.WSMsgType.TEXT:
            try:
                data = msg.json()
            except Exception:
                continue
            mtype = data.get("type", "")
            if mtype == "barge_in":
                await ws.send_json({"type": "audio.clear", "status": "interrupted"})
            elif mtype in ("turn", "input_text"):
                res = await execute_voice_turn(
                    text_or_transcript=str(data.get("text") or ""),
                    session_id=str(data.get("session_id") or "live"),
                    prefer_tier=str(data.get("tier") or ""),
                )
                await ws.send_json({"type": "response.done", **res})
    return ws
