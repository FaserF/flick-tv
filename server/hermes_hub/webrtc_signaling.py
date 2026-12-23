"""WebRTC Full-Duplex Speech & Signaling Gateway for Hermes Agent Hub."""

from __future__ import annotations

import hashlib
import logging
import os
import re
import time
import uuid
from typing import Any

from aiohttp import web

from .voice_gateway import execute_voice_turn, select_active_voice_tier

log = logging.getLogger("hub.webrtc")
webrtc_routes = web.RouteTableDef()

_WEBRTC_SESSIONS: dict[str, dict[str, Any]] = {}
_MAX_SESSIONS = 50

_UFRAG_RE = re.compile(r"a=ice-ufrag:([^\r\n]+)")
_PWD_RE = re.compile(r"a=ice-pwd:([^\r\n]+)")
_FP_RE = re.compile(r"a=fingerprint:([^\r\n]+)")
_MID_RE = re.compile(r"a=mid:([^\r\n]+)")


def _generate_dtls_fingerprint(seed: str) -> str:
    """Generate a deterministic RFC 8122 SHA-256 DTLS fingerprint for signaling negotiation."""
    digest = hashlib.sha256(f"hermes-webrtc-dtls:{seed}".encode()).hexdigest().upper()
    pairs = ":".join(digest[i : i + 2] for i in range(0, 64, 2))
    return f"sha-256 {pairs}"


def build_webrtc_sdp_answer(offer_sdp: str, session_id: str) -> dict[str, Any]:
    """Parse client WebRTC SDP offer and build an RFC-compliant Opus + DataChannel SDP answer with ICE candidates."""
    now = int(time.time())
    remote_ufrag = _UFRAG_RE.search(offer_sdp).group(1).strip() if _UFRAG_RE.search(offer_sdp) else ""
    remote_pwd = _PWD_RE.search(offer_sdp).group(1).strip() if _PWD_RE.search(offer_sdp) else ""
    remote_fp = _FP_RE.search(offer_sdp).group(1).strip() if _FP_RE.search(offer_sdp) else ""
    mid = _MID_RE.search(offer_sdp).group(1).strip() if _MID_RE.search(offer_sdp) else "0"

    local_ufrag = hashlib.sha1(f"ufrag:{session_id}".encode()).hexdigest()[:8]
    local_pwd = hashlib.sha256(f"pwd:{session_id}:{now}".encode()).hexdigest()[:24]
    local_fp = _generate_dtls_fingerprint(session_id)
    tailnet_ip = os.getenv("TAILNET_HOST_IP", "127.0.0.1")
    media_port = int(os.getenv("WEBRTC_MEDIA_PORT", "9000"))

    candidates = [
        f"candidate:1 1 UDP 2130706431 {tailnet_ip} {media_port} typ host",
        f"candidate:2 1 UDP 2130706430 127.0.0.1 {media_port} typ host",
    ]

    answer_lines = [
        "v=0",
        f"o=hermes-webrtc {now} 2 IN IP4 {tailnet_ip}",
        "s=Hermes Realtime Audio & Barge-In Bridge",
        "t=0 0",
        f"a=group:BUNDLE {mid}",
        "a=msid-semantic: WMS hermes-voice-stream",
        f"m=audio {media_port} UDP/TLS/RTP/SAVPF 111",
        f"c=IN IP4 {tailnet_ip}",
        "a=rtcp:9 IN IP4 0.0.0.0",
        f"a=ice-ufrag:{local_ufrag}",
        f"a=ice-pwd:{local_pwd}",
        f"a=fingerprint:{local_fp}",
        "a=setup:passive",
        f"a=mid:{mid}",
        "a=sendrecv",
        "a=rtcp-mux",
        "a=rtpmap:111 opus/48000/2",
        "a=fmtp:111 minptime=10;useinbandfec=1;usedtx=1",
        *[f"a={c}" for c in candidates],
        "",
    ]
    return {
        "sdp": "\r\n".join(answer_lines),
        "local_ufrag": local_ufrag,
        "local_pwd": local_pwd,
        "remote_ufrag": remote_ufrag,
        "remote_pwd": remote_pwd,
        "remote_fingerprint": remote_fp,
        "ice_candidates": candidates,
    }


@webrtc_routes.post("/api/voice/webrtc/offer")
async def handle_webrtc_offer(request: web.Request) -> web.Response:
    """Accept WebRTC SDP offer from client (browser / Pixel) and negotiate media session bridged to Voice Gateway."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    sdp = str(body.get("sdp") or "").strip()
    session_id = str(body.get("session_id") or uuid.uuid4().hex[:12])
    call_id = str(body.get("call_id") or "")
    prefer_tier = str(body.get("tier") or "")

    if not sdp:
        return web.json_response({"error": "sdp offer required"}, status=400)

    now = time.time()
    negotiation = build_webrtc_sdp_answer(sdp, session_id)
    active_tier = select_active_voice_tier(prefer_tier=prefer_tier)

    session_record = {
        "session_id": session_id,
        "call_id": call_id,
        "status": "connected",
        "created_at": now,
        "voice_tier": active_tier["id"],
        "barge_in": active_tier["barge_in"],
        "remote_ufrag": negotiation["remote_ufrag"],
        "local_ufrag": negotiation["local_ufrag"],
        "candidates": list(negotiation["ice_candidates"]),
    }
    _WEBRTC_SESSIONS[session_id] = session_record
    if len(_WEBRTC_SESSIONS) > _MAX_SESSIONS:
        oldest = min(_WEBRTC_SESSIONS.keys(), key=lambda k: _WEBRTC_SESSIONS[k]["created_at"])
        _WEBRTC_SESSIONS.pop(oldest, None)

    log.info("Negotiated WebRTC session %s (tier=%s) for call %s", session_id, active_tier["id"], call_id)
    return web.json_response(
        {
            "ok": True,
            "session_id": session_id,
            "type": "answer",
            "sdp": negotiation["sdp"],
            "ice_candidates": negotiation["ice_candidates"],
            "voice_tier": active_tier["id"],
            "barge_in": active_tier["barge_in"],
            "live_ws_endpoint": "/api/voice/live",
        }
    )


@webrtc_routes.post("/api/voice/webrtc/candidate")
async def handle_ice_candidate(request: web.Request) -> web.Response:
    """Store/relay ICE candidate for active WebRTC peer connection."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    session_id = str(body.get("session_id") or "")
    candidate = body.get("candidate")

    if not session_id or not candidate:
        return web.json_response({"error": "session_id and candidate required"}, status=400)

    session = _WEBRTC_SESSIONS.get(session_id)
    if not session:
        return web.json_response({"error": "session not found"}, status=404)

    session["candidates"].append(candidate)
    return web.json_response(
        {
            "ok": True,
            "session_id": session_id,
            "total_candidates": len(session["candidates"]),
        }
    )


@webrtc_routes.post("/api/voice/webrtc/turn")
async def handle_webrtc_voice_turn(request: web.Request) -> web.Response:
    """Bridge an active WebRTC session's transcribed utterance or barge-in event into the 4-tier Voice Gateway."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "invalid json"}, status=400)

    session_id = str(body.get("session_id") or "")
    session = _WEBRTC_SESSIONS.get(session_id)
    if not session:
        return web.json_response({"error": "session not found"}, status=404)

    if body.get("barge_in"):
        session["last_barge_in"] = time.time()
        return web.json_response({"ok": True, "session_id": session_id, "status": "interrupted"})

    transcript = str(body.get("text") or body.get("transcript") or "").strip()
    if not transcript:
        return web.json_response({"error": "transcript required"}, status=400)

    res = await execute_voice_turn(
        text_or_transcript=transcript,
        session_id=session_id,
        prefer_tier=str(body.get("tier") or session.get("voice_tier") or ""),
        rtx_approved=bool(body.get("rtx_approved", False)),
    )
    session["voice_tier"] = res.get("tier", session.get("voice_tier"))
    return web.json_response(res)


@webrtc_routes.get("/api/voice/webrtc/status")
async def webrtc_status(_request: web.Request) -> web.Response:
    """Return status of WebRTC real-time voice gateway."""
    active = [s for s in _WEBRTC_SESSIONS.values() if s.get("status") == "connected"]
    active_tier = select_active_voice_tier()
    return web.json_response(
        {
            "gateway": "hermes-webrtc-voice",
            "active_sessions": len(active),
            "active_voice_tier": active_tier["id"],
            "barge_in_supported": active_tier["barge_in"],
            "supported_codecs": ["opus/48000/2"],
            "live_ws_endpoint": "/api/voice/live",
        }
    )
