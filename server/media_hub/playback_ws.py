# SPDX-License-Identifier: GPL-3.0-only
"""Real-time playback & continuity WebSocket hub (/api/ws/playback)."""

from __future__ import annotations

import asyncio
import logging
import os
import secrets
import time
from typing import Any

from fastapi import APIRouter, WebSocket, WebSocketDisconnect

from .auth import SESSION_COOKIE_NAME, AuthPrincipal

_LOGGER = logging.getLogger("media_hub.playback_ws")
HANDOFF_TTL_MS = 120_000
MAX_PENDING_HANDOFFS = 50
MAX_LIVE_ACTIVITIES = 30


class PlaybackRealtimeHub:
    """Tracks WS clients, devices, handoffs, approvals, live activities, and continuity events."""

    def __init__(self, state: Any) -> None:
        self.state = state
        self._clients: set[WebSocket] = set()
        self._devices: dict[str, dict[str, Any]] = {}
        self._handoffs: dict[str, dict[str, Any]] = {}
        self._live_activities: dict[str, dict[str, Any]] = {}
        self._rev: int = 0

    def next_rev(self) -> int:
        self._rev += 1
        return self._rev

    def _prune_handoffs(self, now_ms: int | None = None) -> None:
        ts = now_ms if now_ms is not None else int(time.time() * 1000)
        expired = [hid for hid, h in self._handoffs.items() if ts - int(h.get("ts_ms") or 0) > HANDOFF_TTL_MS]
        for hid in expired:
            self._handoffs.pop(hid, None)

    def record_handoff(
        self,
        *,
        target_device: str,
        source_device: str,
        user_id: str,
        track: dict[str, Any] | None,
        position_ms: int,
        is_playing: bool,
        room_id: str = "",
        pass_invite_uri: str = "",
        payload: dict[str, Any] | None = None,
        target_ids: list[str] | None = None,
        trust_zone: str = "home_lan",
        approval_status: str = "approved",
    ) -> dict[str, Any]:
        now_ms = int(time.time() * 1000)
        self._prune_handoffs(now_ms)
        if len(self._handoffs) >= MAX_PENDING_HANDOFFS:
            oldest_id = min(self._handoffs, key=lambda k: int(self._handoffs[k].get("ts_ms") or 0))
            self._handoffs.pop(oldest_id, None)
        handoff_id = secrets.token_urlsafe(9)
        rev = self.next_rev()
        entry: dict[str, Any] = {
            "handoff_id": handoff_id,
            "rev": rev,
            "target_device": target_device,
            "target_ids": list(target_ids or [target_device]),
            "source_device": source_device,
            "user_id": user_id,
            "track": track,
            "position_ms": max(0, int(position_ms)),
            "is_playing": bool(is_playing),
            "room_id": room_id,
            "trust_zone": trust_zone,
            "approval_status": approval_status,
            "ts_ms": now_ms,
        }
        if payload:
            entry["payload"] = payload
        if pass_invite_uri:
            entry["pass_invite_uri"] = pass_invite_uri
        self._handoffs[handoff_id] = entry
        return dict(entry)

    def get_handoff(self, handoff_id: str) -> dict[str, Any] | None:
        self._prune_handoffs()
        rec = self._handoffs.get(handoff_id.strip())
        return dict(rec) if rec else None

    def update_handoff_approval(self, handoff_id: str, status: str, *, reason: str = "") -> dict[str, Any] | None:
        self._prune_handoffs()
        rec = self._handoffs.get(handoff_id.strip())
        if rec is None:
            return None
        rec["approval_status"] = status
        if reason:
            rec["approval_reason"] = reason
        rec["rev"] = self.next_rev()
        return dict(rec)

    def list_handoffs(self, target_device: str = "") -> list[dict[str, Any]]:
        self._prune_handoffs()
        norm_target = target_device.strip().lower()
        items = [
            dict(h)
            for h in self._handoffs.values()
            if not norm_target
            or str(h.get("target_device") or "").lower() == norm_target
            or norm_target in [str(t).lower() for t in (h.get("target_ids") or [])]
        ]
        items.sort(key=lambda h: int(h.get("ts_ms") or 0), reverse=True)
        return items

    def claim_handoff(self, handoff_id: str) -> dict[str, Any] | None:
        self._prune_handoffs()
        return self._handoffs.pop(handoff_id.strip(), None)

    def upsert_live_activity(self, record: dict[str, Any]) -> dict[str, Any]:
        aid = str(record.get("activity_id") or "").strip()
        if not aid:
            aid = secrets.token_urlsafe(6)
        now_ms = int(time.time() * 1000)
        entry = {**record, "activity_id": aid, "updated_ts_ms": now_ms}
        if len(self._live_activities) >= MAX_LIVE_ACTIVITIES and aid not in self._live_activities:
            oldest = min(self._live_activities, key=lambda k: int(self._live_activities[k].get("updated_ts_ms") or 0))
            self._live_activities.pop(oldest, None)
        self._live_activities[aid] = entry
        return dict(entry)

    def delete_live_activity(self, activity_id: str) -> bool:
        return self._live_activities.pop(activity_id.strip(), None) is not None

    def list_live_activities(self) -> list[dict[str, Any]]:
        items = [dict(v) for v in self._live_activities.values()]
        items.sort(key=lambda x: int(x.get("updated_ts_ms") or 0), reverse=True)
        return items

    async def broadcast_event(self, event_type: str, data: dict[str, Any]) -> int:
        rev = self.next_rev()
        payload = {"type": event_type, "rev": rev, **data}
        dead: list[WebSocket] = []
        sent = 0
        for ws in list(self._clients):
            try:
                await ws.send_json(payload)
                sent += 1
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Playback WS %s send failed: %s", event_type, exc)
                dead.append(ws)
        for ws in dead:
            self._clients.discard(ws)
        return sent

    async def broadcast_handoff(self, handoff: dict[str, Any]) -> int:
        payload = {"type": "handoff", "rev": int(handoff.get("rev") or self._rev), "handoff": handoff}
        dead: list[WebSocket] = []
        sent = 0
        for ws in list(self._clients):
            try:
                await ws.send_json(payload)
                sent += 1
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Playback WS handoff send failed: %s", exc)
                dead.append(ws)
        for ws in dead:
            self._clients.discard(ws)
        return sent

    def snapshot(self) -> dict[str, Any]:
        pb_fn = getattr(self.state, "playback_state", None)
        base = dict(pb_fn()) if callable(pb_fn) else {}
        now_ms = int(time.time() * 1000)
        stale = [k for k, v in self._devices.items() if now_ms - int(v.get("last_seen_ms") or 0) > 300_000]
        for k in stale:
            self._devices.pop(k, None)
        base["devices"] = list(self._devices.values())
        active = max(self._devices.values(), key=lambda d: int(d.get("last_seen_ms") or 0), default=None)
        base["active_device_id"] = active["device_id"] if active else None
        base["live_activities"] = self.list_live_activities()
        base["rev"] = self._rev
        return base

    def record_device_report(self, msg: dict[str, Any]) -> dict[str, Any] | None:
        device_id = str(msg.get("device_id") or "").strip()
        if not device_id:
            return None
        prev = self._devices.get(device_id, {})
        caps = msg.get("capabilities")
        entry = {
            "device_id": device_id,
            "device_name": str(msg.get("device_name") or prev.get("device_name") or device_id),
            "device_type": str(msg.get("device_type") or prev.get("device_type") or "peer"),
            "room": str(msg.get("room") or prev.get("room") or ""),
            "capabilities": list(caps) if isinstance(caps, list) else list(prev.get("capabilities") or []),
            "active_app": str(msg.get("active_app") or prev.get("active_app") or ""),
            "active_state": str(
                msg.get("active_state") or ("playing" if msg.get("is_playing") else prev.get("active_state") or "idle")
            ),
            "host": str(msg.get("host") or prev.get("host") or ""),
            "position_ms": int(msg.get("position_ms") or 0),
            "is_playing": bool(msg.get("is_playing", False)),
            "track": msg.get("track") if isinstance(msg.get("track"), dict) else None,
            "last_seen_ms": int(time.time() * 1000),
        }
        self._devices[device_id] = entry
        return entry

    async def broadcast_state(self, state_override: dict[str, Any] | None = None) -> None:
        rev = self.next_rev()
        payload = {
            "type": "state",
            "rev": rev,
            "state": state_override if state_override is not None else self.snapshot(),
        }
        payload["state"]["rev"] = rev
        dead: list[WebSocket] = []
        for ws in list(self._clients):
            try:
                await ws.send_json(payload)
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Playback WS state send failed: %s", exc)
                dead.append(ws)
        for ws in dead:
            self._clients.discard(ws)

    def resolve_ws_principal(self, websocket: WebSocket) -> AuthPrincipal | None:
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        auth_hdr = websocket.headers.get("authorization", "")
        query_tok = websocket.query_params.get("token", "")
        cookie_tok = websocket.cookies.get(SESSION_COOKIE_NAME, "")
        client_host = websocket.client.host if websocket.client else ""

        if websocket.headers.get("x-ingress-path") and client_host in ("127.0.0.1", "::1", "172." + "30.32.2"):
            return AuthPrincipal(user_id="owner", role="owner", display_name="Home Assistant", via_ingress=True)
        if sup_tok and auth_hdr == f"Bearer {sup_tok}":
            return AuthPrincipal(user_id="owner", role="owner", display_name="Supervisor", via_ingress=True)

        token = ""
        if auth_hdr.startswith("Bearer "):
            token = auth_hdr[7:].strip()
        elif query_tok:
            token = query_tok.strip()
        elif cookie_tok:
            token = cookie_tok.strip()

        if token:
            data = self.state.auth.verify_token(token)
            if data:
                return AuthPrincipal(
                    user_id=str(data.get("user_id") or "user"),
                    role=str(data.get("role") or "user"),
                    provider=str(data.get("provider") or ""),
                    account_handle=str(data.get("account_handle") or ""),
                    display_name=str(data.get("display_name") or ""),
                )

        if (
            not websocket.headers.get("x-forwarded-host")
            and not websocket.headers.get("cf-ray")
            and client_host in ("127.0.0.1", "::1", "testclient")
        ):
            return AuthPrincipal(user_id="owner", role="owner", display_name="Local Owner", via_ingress=True)
        return None


def build_playback_ws_router(state: Any) -> APIRouter:
    router = APIRouter()
    if not hasattr(state, "playback_hub"):
        state.playback_hub = PlaybackRealtimeHub(state)
    hub: PlaybackRealtimeHub = state.playback_hub

    @router.websocket("/api/ws/playback")
    async def playback_ws(websocket: WebSocket) -> None:
        principal = hub.resolve_ws_principal(websocket)
        if principal is None:
            await websocket.close(code=4401)
            return
        await websocket.accept()
        hub._clients.add(websocket)
        snap = hub.snapshot()
        await websocket.send_json({"type": "snapshot", "rev": snap["rev"], "state": snap})
        await websocket.send_json({"type": "activity_snapshot", "rev": snap["rev"], "devices": snap["devices"]})

        async def _heartbeat() -> None:
            try:
                while True:
                    await asyncio.sleep(20)
                    await websocket.send_json({"type": "ping"})
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Playback WS heartbeat stopped: %s", exc)
                return

        hb_task = asyncio.create_task(_heartbeat())
        try:
            while True:
                msg = await websocket.receive_json()
                if not isinstance(msg, dict):
                    continue
                mtype = str(msg.get("type") or "")
                if mtype == "pong":
                    continue
                if mtype in ("report", "register"):
                    hub.record_device_report(msg)
                    await hub.broadcast_state()
                    await hub.broadcast_event("activity_snapshot", {"devices": hub.snapshot()["devices"]})
                elif mtype == "handoff_ack":
                    await hub.broadcast_event("handoff_ack", {"ack": msg})
                elif mtype == "pull_request":
                    await hub.broadcast_event("pull_request", {"request": msg})
                elif mtype == "live_activity":
                    hub.upsert_live_activity(msg)
                    await hub.broadcast_event("live_activities", {"activities": hub.list_live_activities()})
                elif mtype == "clipboard_sync":
                    await hub.broadcast_event("clipboard_sync", {"entry": msg.get("entry") or {}})
                elif mtype == "together_sync":
                    await hub.broadcast_event("together_sync", {"room": msg.get("room") or msg})
                elif mtype == "command":
                    req_id = str(msg.get("request_id") or "")
                    cmd = {k: v for k, v in msg.items() if k not in ("type", "request_id")}
                    try:
                        if principal.role == "guest":
                            await websocket.send_json(
                                {
                                    "type": "ack",
                                    "request_id": req_id,
                                    "ok": False,
                                    "error": "Guest accounts cannot control shared playback",
                                }
                            )
                            continue
                        await state.dispatch_playback_command(cmd)
                        await websocket.send_json({"type": "ack", "request_id": req_id, "ok": True})
                    except Exception as exc:  # noqa: BLE001
                        _LOGGER.warning("WS playback command error: %s", exc)
                        await websocket.send_json({"type": "ack", "request_id": req_id, "ok": False, "error": str(exc)})
        except (WebSocketDisconnect, RuntimeError):
            _LOGGER.debug("Playback WS disconnected")
        finally:
            hb_task.cancel()
            hub._clients.discard(websocket)

    return router
