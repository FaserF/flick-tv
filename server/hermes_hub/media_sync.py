"""Cross-device Hermes Media Connect, millisecond playback state sync & multi-target audio control."""

from __future__ import annotations

import asyncio
import logging
import os
import time
from typing import Any

import aiohttp
from aiohttp import web

from .auth import request_user
from .config import DATA_DIR
from .live_sync import get_sync_deltas, publish_sync_event
from .music_client import spotube_ws_command
from .pg_state import read_namespace_map, register_state_file, write_namespace_map

log = logging.getLogger("hub.media_sync")
media_sync_routes = web.RouteTableDef()

MEDIA_STATE_FILE = os.path.join(DATA_DIR, "media_player_state.json")
register_state_file("media_player_state", MEDIA_STATE_FILE)


def _default_state() -> dict[str, Any]:
    return {
        "track": None,
        "queue": [],
        "current_index": 0,
        "is_playing": False,
        "position_ms": 0,
        "duration_ms": 0,
        "shuffle": False,
        "repeat_mode": "none",
        "crossfade_ms": 0,
        "volume": 0.85,
        "active_target": "this_device",
        "account_mode": "spotify",
        "updated_at_ms": int(time.time() * 1000),
        "origin_device_id": "",
    }


def _read_all_states() -> dict[str, dict[str, Any]]:
    return read_namespace_map("media_player_state", MEDIA_STATE_FILE)


def _write_all_states(data: dict[str, dict[str, Any]]) -> None:
    write_namespace_map("media_player_state", MEDIA_STATE_FILE, data)


def get_media_state(user_id: str | None) -> dict[str, Any]:
    """Return current player state with elapsed ms extrapolation when actively playing."""
    uid = str(user_id or "default")
    st = dict(_default_state())
    stored = _read_all_states().get(uid)
    if isinstance(stored, dict):
        st.update(stored)
    now_ms = int(time.time() * 1000)
    if st.get("is_playing") and st.get("updated_at_ms"):
        elapsed = max(0, now_ms - int(st["updated_at_ms"]))
        dur = int(st.get("duration_ms") or 0)
        pos = int(st.get("position_ms") or 0) + elapsed
        st["live_position_ms"] = min(pos, dur) if dur > 0 else pos
    else:
        st["live_position_ms"] = int(st.get("position_ms") or 0)
    return st


def _apply_queue_command(st: dict[str, Any], action: str, payload: dict[str, Any]) -> None:
    queue: list[dict[str, Any]] = list(st.get("queue") or [])
    idx = int(st.get("current_index") or 0)

    if action == "play_track":
        track = payload.get("track")
        new_queue = payload.get("queue")
        if isinstance(new_queue, list) and new_queue:
            queue = [t for t in new_queue if isinstance(t, dict)]
            raw_index = payload.get("index")
            if raw_index is not None:
                idx = max(0, min(int(raw_index), len(queue) - 1))
                st["track"] = queue[idx]
            elif isinstance(track, dict):
                t_uri = str(track.get("uri") or "").strip()
                t_id = str(track.get("id") or "").strip()
                matched = next(
                    (
                        i
                        for i, q in enumerate(queue)
                        if (t_uri and str(q.get("uri") or "").strip() == t_uri)
                        or (t_id and str(q.get("id") or "").strip() == t_id)
                    ),
                    -1,
                )
                if matched >= 0:
                    idx = matched
                    st["track"] = queue[idx]
                else:
                    queue = [track, *queue[:49]]
                    idx = 0
                    st["track"] = track
            else:
                idx = 0
                st["track"] = queue[0]
        elif isinstance(track, dict):
            queue = [track, *queue[:49]]
            idx = 0
            st["track"] = track
        st["current_index"] = idx
        st["position_ms"] = int(payload.get("position_ms") or 0)
        st["duration_ms"] = int((st.get("track") or {}).get("durationMs") or (st.get("track") or {}).get("duration_ms") or 0)
        st["is_playing"] = True
    elif action == "play":
        st["is_playing"] = True
    elif action == "pause":
        st["position_ms"] = st.get("live_position_ms", st.get("position_ms", 0))
        st["is_playing"] = False
    elif action == "toggle":
        if st.get("is_playing"):
            st["position_ms"] = st.get("live_position_ms", st.get("position_ms", 0))
            st["is_playing"] = False
        else:
            st["is_playing"] = True
    elif action == "seek":
        st["position_ms"] = max(0, int(payload.get("position_ms") or 0))
    elif action == "next" and queue:
        idx = (idx + 1) % len(queue) if st.get("repeat_mode") in ("playlist", "all") else min(idx + 1, len(queue) - 1)
        st["current_index"] = idx
        st["track"] = queue[idx]
        st["position_ms"] = 0
        st["duration_ms"] = int((queue[idx] or {}).get("durationMs") or (queue[idx] or {}).get("duration_ms") or 0)
        st["is_playing"] = True
    elif action == "previous" and queue:
        if int(st.get("live_position_ms") or 0) > 3500:
            st["position_ms"] = 0
        else:
            idx = max(0, idx - 1)
            st["current_index"] = idx
            st["track"] = queue[idx]
            st["position_ms"] = 0
            st["duration_ms"] = int((queue[idx] or {}).get("durationMs") or (queue[idx] or {}).get("duration_ms") or 0)
    elif action == "set_queue" and isinstance(payload.get("queue"), list):
        queue = [t for t in payload["queue"] if isinstance(t, dict)]
        idx = max(0, min(int(payload.get("index") or 0), max(0, len(queue) - 1)))
        if queue:
            st["track"] = queue[idx]
    elif action == "queue_add" and isinstance(payload.get("track"), dict):
        if payload.get("play_next"):
            queue.insert(min(idx + 1, len(queue)), payload["track"])
        else:
            queue.append(payload["track"])
    elif action in ("set_target", "transfer") and payload.get("target"):
        st["active_target"] = str(payload["target"])[:64]
        if st.get("is_playing"):
            st["position_ms"] = int(st.get("live_position_ms") or st.get("position_ms") or 0)
    elif action == "volume":
        raw_vol = payload.get("volume")
        if raw_vol is not None:
            st["volume"] = max(0.0, min(1.0, float(raw_vol)))
    elif action == "shuffle":
        st["shuffle"] = bool(payload["shuffle"]) if "shuffle" in payload else not bool(st.get("shuffle"))
    elif action == "repeat":
        explicit = payload.get("repeat_mode") or payload.get("mode")
        if explicit in ("off", "all", "one", "playlist"):
            st["repeat_mode"] = "all" if explicit == "playlist" else str(explicit)
        else:
            cur = str(st.get("repeat_mode") or "off").lower()
            st["repeat_mode"] = {"off": "all", "all": "one", "playlist": "one", "one": "off"}.get(cur, "off")
    elif action == "set_options":
        for key in ("shuffle", "repeat_mode", "crossfade_ms", "volume", "account_mode"):
            if key in payload:
                st[key] = payload[key]

    st["queue"] = queue[:200]
    st["current_index"] = idx


async def _forward_to_spotube(action: str, payload: dict[str, Any]) -> None:
    cmd_map = {
        "play": {"type": "play"},
        "pause": {"type": "pause"},
        "toggle": {"type": "togglePlayPause"},
        "next": {"type": "skipNext"},
        "previous": {"type": "skipPrevious"},
    }
    cmd = cmd_map.get(action)
    if cmd is None:
        return
    try:
        async with aiohttp.ClientSession() as session:
            await asyncio.wait_for(spotube_ws_command(session, cmd), timeout=2.5)
    except Exception as exc:
        log.debug("Spotube sync forward skipped: %s", exc)


async def apply_media_command(user_id: str | None, payload: dict[str, Any]) -> dict[str, Any]:
    """Mutate centralized media state, optionally control Spotube/HA, and broadcast LiveSync delta."""
    uid = str(user_id or "default")
    st = get_media_state(uid)
    action = str(payload.get("action") or "").strip().lower()
    origin = str(payload.get("device_id") or "")[:64]
    _apply_queue_command(st, action, payload)
    st["updated_at_ms"] = int(time.time() * 1000)
    st["origin_device_id"] = origin
    st.pop("live_position_ms", None)

    all_states = _read_all_states()
    all_states[uid] = st
    _write_all_states(all_states)

    if str(st.get("active_target") or "").startswith(("spotube", "all_devices")):
        await _forward_to_spotube(action, payload)

    fresh = get_media_state(uid)
    await publish_sync_event(uid, "media.state", fresh, origin_device_id=origin)
    from .music_extensions import run_music_hook

    if action in ("play_track", "next", "previous"):
        asyncio.create_task(run_music_hook(uid, "event:playback.trackChanged", {"track": fresh.get("track"), "state": fresh}, first_answer_only=False))
    elif action in ("play", "pause", "toggle", "seek"):
        asyncio.create_task(run_music_hook(uid, "event:playback.stateChanged", {"action": action, "state": fresh}, first_answer_only=False))
    if action in ("play_track", "next", "previous", "set_queue", "queue_add"):
        from .music_streamer import preload_upcoming_tracks

        asyncio.create_task(
            preload_upcoming_tracks(uid, list(fresh.get("queue") or []), int(fresh.get("current_index") or 0))
        )
    return fresh


@media_sync_routes.get("/api/v1/media/state")
async def api_get_media_state(request: web.Request) -> web.Response:
    """Return authoritative synchronized media playback state for this user."""
    uid = request_user(request)
    return web.json_response({"ok": True, "state": get_media_state(uid)})


@media_sync_routes.post("/api/v1/media/command")
async def api_post_media_command(request: web.Request) -> web.Response:
    """Apply a playback, queue, seek, or transfer command synced across all devices."""
    uid = request_user(request)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)
    fresh = await apply_media_command(uid, body)
    return web.json_response({"ok": True, "state": fresh})


@media_sync_routes.get("/api/v1/media/devices")
async def api_get_media_devices(request: web.Request) -> web.Response:
    """List playback targets (this device, synchronized Hub devices, paired TVs, Spotube)."""
    uid = str(request_user(request) or "default")
    deltas = get_sync_deltas(uid)
    presence = list(deltas.get("presence") or [])
    targets: list[dict[str, Any]] = [
        {"id": "this_device", "name": "This Device (Local Engine)", "kind": "local", "online": True, "audio_sink": True},
        {"id": "all_devices", "name": "Hermes Multi-Device Sync", "kind": "sync_group", "online": True, "audio_sink": True},
        {"id": "spotube", "name": "Spotube Hub Player", "kind": "spotube", "online": True, "audio_sink": True},
    ]
    seen_ids = {"this_device", "all_devices", "spotube"}
    for p in presence:
        did = str(p.get("device_id") or "").strip()
        if did and f"device:{did}" not in seen_ids:
            seen_ids.add(f"device:{did}")
            label = str(p.get("device_name") or p.get("name") or f"{p.get('platform', 'Device')} ({did[:8]})")
            targets.append({
                "id": f"device:{did}",
                "device_id": did,
                "name": label,
                "kind": str(p.get("platform") or "device"),
                "online": bool(p.get("foreground", True)),
                "audio_sink": True,
            })
    try:
        from .music_tv_sync import list_paired_devices

        for dev in list_paired_devices(uid):
            did = str(dev.get("device_id") or "").strip()
            if did and f"device:{did}" not in seen_ids:
                seen_ids.add(f"device:{did}")
                targets.append({
                    "id": f"device:{did}",
                    "device_id": did,
                    "name": str(dev.get("name") or dev.get("platform") or did[:8]),
                    "kind": str(dev.get("platform") or "tv"),
                    "online": True,
                    "audio_sink": True,
                })
    except Exception as exc:
        log.debug("Paired devices merge skipped: %s", exc)
    return web.json_response({"ok": True, "devices": targets})
