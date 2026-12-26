"""Real-time Home Assistant WebSocket push bridge (/api/ws/ha-bridge) (WS5)."""

from __future__ import annotations

import asyncio
import hashlib
import json
import os
import time
from typing import Any

from fastapi import APIRouter, WebSocket, WebSocketDisconnect


def _snapshot_digest(snapshot: dict[str, Any]) -> str:
    payload = {k: v for k, v in snapshot.items() if k != "ts"}
    encoded = json.dumps(payload, sort_keys=True, separators=(",", ":"), default=str).encode("utf-8")
    return hashlib.sha256(encoded).hexdigest()


def build_ha_bridge_snapshot(state: Any) -> dict[str, Any]:
    """Serialize live Media Hub state for zero-latency Home Assistant push updates."""
    playback = getattr(state, "playback", None)
    pb_data = playback.status() if hasattr(playback, "status") else (playback if isinstance(playback, dict) else {})
    rooms = []
    if hasattr(state, "together_rooms"):
        rooms = state.together_rooms.list_rooms()
    cache_stats = state.cache.stats() if hasattr(state, "cache") and hasattr(state.cache, "stats") else {}
    return {
        "type": "state_snapshot",
        "ts": int(time.time()),
        "playback": pb_data,
        "palette_hex": getattr(state, "active_palette_hex", "#3b82f6"),
        "rgb_color": list(getattr(state, "active_rgb_color", (59, 130, 246))),
        "automix_mode": getattr(state, "automix_mode", "album_gapless_aware"),
        "dsp_preset": getattr(state, "dsp_preset", "flat"),
        "crossfade_duration": float(getattr(state, "crossfade_duration", 6.0)),
        "prefer_lossless": bool(getattr(state, "prefer_lossless", True)),
        "sponsorblock_enabled": bool(getattr(state, "sponsorblock_enabled", True)),
        "allow_guest_mode": bool(getattr(state, "allow_guest_mode", True)),
        "tv_oled_blackout": bool(getattr(state, "tv_oled_blackout", False)),
        "signal_path": getattr(state, "signal_path", {"verdict": "unknown", "label": "Idle"}),
        "together_rooms": rooms,
        "active_listeners": sum(int(r.get("participant_count") or 0) for r in rooms),
        "cache_hit_ratio": float(cache_stats.get("hit_ratio") or 0.0),
    }


def build_ha_bridge_router(state: Any) -> APIRouter:
    router = APIRouter(tags=["ha-bridge"])

    @router.websocket("/api/ws/ha-bridge")
    async def ha_bridge_ws(websocket: WebSocket) -> None:
        auth = getattr(state, "auth", None)
        principal = None
        if auth is not None:
            sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
            principal = auth.resolve_request(websocket, supervisor_token=sup_tok)
            if principal is None:
                tok = (websocket.query_params.get("token") or "").strip()
                if tok and auth.verify_token(tok):
                    principal = True
        if principal is None:
            await websocket.close(code=1008)
            return
        await websocket.accept()
        last_digest: str | None = None
        try:
            while True:
                snapshot = build_ha_bridge_snapshot(state)
                digest = _snapshot_digest(snapshot)
                if digest != last_digest:
                    await websocket.send_json(snapshot)
                    last_digest = digest
                await asyncio.sleep(2.0)
        except WebSocketDisconnect:
            return
        except RuntimeError:
            return

    return router
