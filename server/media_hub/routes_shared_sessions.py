# SPDX-License-Identifier: GPL-3.0-only
"""REST & WebSocket routes for zero-account shared sessions and capability links."""

from __future__ import annotations

import asyncio
from typing import Any

from fastapi import (
    APIRouter,
    Depends,
    Header,
    HTTPException,
    Query,
    WebSocket,
    WebSocketDisconnect,
)
from pydantic import BaseModel, Field

from .search_normalizer import normalize_search_entries
from .shared_sessions import (
    GuestParticipant,
    SessionError,
    SharedSession,
    SharedSessionManager,
)


class CreateSharedSessionBody(BaseModel):
    title: str = "Shared Session"
    password: str | None = None
    config: dict[str, Any] = Field(default_factory=dict)


class UpdateConfigBody(BaseModel):
    config: dict[str, Any] = Field(default_factory=dict)
    password: str | None = None


class GuestPermissionsBody(BaseModel):
    permissions: dict[str, bool] = Field(default_factory=dict)


class JoinSessionBody(BaseModel):
    display_name: str = "Guest"
    password: str | None = None


class QueueAddBody(BaseModel):
    title: str
    artist: str = ""
    uri: str = ""
    artwork: str = ""
    provider: str = ""
    duration_s: float = 0.0


class QueueReorderBody(BaseModel):
    from_index: int
    to_index: int


class GuestPlaybackBody(BaseModel):
    action: str
    position_ms: int | None = None
    volume: float | None = None


class ReactBody(BaseModel):
    emoji: str


def _get_manager(state: Any) -> SharedSessionManager:
    mgr = getattr(state, "shared_sessions", None)
    if mgr is None:
        mgr = SharedSessionManager()
        state.shared_sessions = mgr
    return mgr


def _principal_meta(principal: Any) -> tuple[str, str]:
    if isinstance(principal, dict):
        uid = str(principal.get("user_id") or principal.get("user") or "host")
        return uid, str(principal.get("display_name") or principal.get("name") or uid)
    uid = str(getattr(principal, "user_id", None) or "host")
    return uid, str(getattr(principal, "display_name", None) or uid)


def _raise_http(exc: SessionError) -> None:
    raise HTTPException(status_code=exc.status_code, detail=exc.detail) from exc


def _auth_guest(mgr: SharedSessionManager, share_token: str, token: str | None) -> tuple[SharedSession, GuestParticipant]:
    sess = mgr.get_by_token(share_token)
    return sess, mgr.authenticate_guest(sess, token)


async def _scoped_guest_search(state: Any, query: str, limit: int) -> list[dict[str, Any]]:
    clean_q = query.strip()
    if not clean_q:
        return []
    audio_search = getattr(getattr(state, "audio", None), "search", None)
    if callable(audio_search):
        try:
            res = audio_search(clean_q, limit=limit)
            raw = await res if asyncio.iscoroutine(res) else res
            if isinstance(raw, list):
                return raw[:limit]
            if isinstance(raw, dict) and isinstance(raw.get("items"), list):
                return list(raw["items"])[:limit]
        except Exception:  # noqa: BLE001
            return []
    call_additive = getattr(getattr(state, "extensions", None), "call_additive", None)
    if callable(call_additive):
        try:
            hits = await asyncio.to_thread(call_additive, "search", {"query": clean_q, "limit": limit})
            if isinstance(hits, list):
                return normalize_search_entries(hits)[:limit]
        except Exception:  # noqa: BLE001
            return []
    return []


def build_shared_sessions_router(state: Any, get_user: Any) -> APIRouter:
    """Create host-authenticated and capability-token guest routes for shared sessions."""
    router = APIRouter()
    mgr = _get_manager(state)

    # --- Static guest routes registered BEFORE /{session_id} ---

    @router.get("/api/v1/sessions/join/{share_token}")
    async def preview_shared_session(share_token: str) -> dict[str, Any]:
        try:
            return mgr.get_by_token(share_token).preview_dict()
        except SessionError as exc:
            _raise_http(exc)

    @router.post("/api/v1/sessions/join/{share_token}")
    async def join_shared_session(share_token: str, body: JoinSessionBody) -> dict[str, Any]:
        try:
            sess, guest, raw_token = mgr.join_guest(share_token, display_name=body.display_name, password=body.password)
        except SessionError as exc:
            _raise_http(exc)
        await mgr.broadcast_state(sess, event="participant_joined")
        snap = sess.guest_state_dict(viewer=guest) if guest.status == "active" else sess.preview_dict()
        return {"guestToken": raw_token, "guestId": guest.guest_id, "status": guest.status, "session": snap}

    @router.get("/api/v1/sessions/live/{share_token}")
    async def get_live_shared_session(
        share_token: str, x_session_guest_token: str | None = Header(default=None)
    ) -> dict[str, Any]:
        try:
            sess = mgr.get_by_token(share_token)
            viewer = mgr.authenticate_guest(sess, x_session_guest_token) if x_session_guest_token else None
            return sess.guest_state_dict(viewer=viewer)
        except SessionError as exc:
            _raise_http(exc)

    @router.get("/api/v1/sessions/live/{share_token}/search")
    async def guest_search_shared_session(
        share_token: str,
        q: str = Query(default=""),
        limit: int = Query(default=12, ge=1, le=30),
        x_session_guest_token: str | None = Header(default=None),
    ) -> dict[str, Any]:
        try:
            sess, guest = _auth_guest(mgr, share_token, x_session_guest_token)
            mgr.require_permission(sess, guest, "queue_add")
        except SessionError as exc:
            _raise_http(exc)
        return {"query": q, "items": await _scoped_guest_search(state, q, limit)}

    @router.post("/api/v1/sessions/live/{share_token}/queue/add")
    async def guest_add_queue(
        share_token: str, body: QueueAddBody, x_session_guest_token: str | None = Header(default=None)
    ) -> dict[str, Any]:
        try:
            sess, guest = _auth_guest(mgr, share_token, x_session_guest_token)
            item, index = mgr.add_queue_item(sess, guest, body.model_dump())
        except SessionError as exc:
            _raise_http(exc)
        await mgr.broadcast_state(sess, event="queue_updated")
        return {"ok": True, "item": item.to_dict(), "index": index, "session": sess.guest_state_dict(viewer=guest)}

    @router.delete("/api/v1/sessions/live/{share_token}/queue/{index}")
    async def guest_remove_queue(
        share_token: str, index: int, x_session_guest_token: str | None = Header(default=None)
    ) -> dict[str, Any]:
        try:
            sess, guest = _auth_guest(mgr, share_token, x_session_guest_token)
            removed = mgr.remove_queue_item(sess, guest, index)
        except SessionError as exc:
            _raise_http(exc)
        await mgr.broadcast_state(sess, event="queue_updated")
        return {"ok": True, "removed": removed.to_dict(), "session": sess.guest_state_dict(viewer=guest)}

    @router.post("/api/v1/sessions/live/{share_token}/queue/reorder")
    async def guest_reorder_queue(
        share_token: str, body: QueueReorderBody, x_session_guest_token: str | None = Header(default=None)
    ) -> dict[str, Any]:
        try:
            sess, guest = _auth_guest(mgr, share_token, x_session_guest_token)
            mgr.reorder_queue(sess, guest, body.from_index, body.to_index)
        except SessionError as exc:
            _raise_http(exc)
        await mgr.broadcast_state(sess, event="queue_updated")
        return {"ok": True, "session": sess.guest_state_dict(viewer=guest)}

    @router.post("/api/v1/sessions/live/{share_token}/playback")
    async def guest_playback(
        share_token: str, body: GuestPlaybackBody, x_session_guest_token: str | None = Header(default=None)
    ) -> dict[str, Any]:
        try:
            sess, guest = _auth_guest(mgr, share_token, x_session_guest_token)
            mgr.apply_playback(sess, guest, action=body.action, position_ms=body.position_ms, volume=body.volume)
        except SessionError as exc:
            _raise_http(exc)
        await mgr.broadcast_state(sess, event="playback_updated")
        return {"ok": True, "session": sess.guest_state_dict(viewer=guest)}

    @router.post("/api/v1/sessions/live/{share_token}/vote-skip")
    async def guest_vote_skip(
        share_token: str, x_session_guest_token: str | None = Header(default=None)
    ) -> dict[str, Any]:
        try:
            sess, guest = _auth_guest(mgr, share_token, x_session_guest_token)
            result = mgr.vote_to_skip(sess, guest)
        except SessionError as exc:
            _raise_http(exc)
        await mgr.broadcast_state(sess, event="skip_voted")
        return {"ok": True, **result, "session": sess.guest_state_dict(viewer=guest)}

    @router.post("/api/v1/sessions/live/{share_token}/react")
    async def guest_react(
        share_token: str, body: ReactBody, x_session_guest_token: str | None = Header(default=None)
    ) -> dict[str, Any]:
        try:
            sess, guest = _auth_guest(mgr, share_token, x_session_guest_token)
            entry = mgr.add_reaction(sess, guest, body.emoji)
        except SessionError as exc:
            _raise_http(exc)
        await mgr.broadcast_state(sess, event="reaction")
        return {"ok": True, "reaction": entry}

    @router.websocket("/api/ws/sessions/{share_token}")
    async def ws_shared_session(websocket: WebSocket, share_token: str) -> None:
        try:
            sess = mgr.get_by_token(share_token)
        except SessionError:
            await websocket.close(code=4404)
            return
        await websocket.accept()
        mgr.attach_ws(sess.session_id, websocket)
        try:
            await websocket.send_json({"type": "state", "session": sess.guest_state_dict()})
            while True:
                await websocket.receive_text()
        except WebSocketDisconnect:
            pass
        finally:
            mgr.detach_ws(sess.session_id, websocket)

    # --- Host-authenticated endpoints ---

    @router.post("/api/v1/sessions")
    async def create_shared_session(body: CreateSharedSessionBody, principal: Any = Depends(get_user)) -> dict[str, Any]:
        uid, name = _principal_meta(principal)
        try:
            return mgr.create_session(
                host_user_id=uid, host_display_name=name, title=body.title, config=body.config, password=body.password
            ).host_dict()
        except SessionError as exc:
            _raise_http(exc)

    @router.get("/api/v1/sessions")
    async def list_shared_sessions(principal: Any = Depends(get_user)) -> dict[str, Any]:
        uid, _ = _principal_meta(principal)
        return {"sessions": [s.host_dict() for s in mgr.list_sessions(host_user_id=uid)]}

    @router.get("/api/v1/sessions/{session_id}")
    async def get_shared_session(session_id: str, principal: Any = Depends(get_user)) -> dict[str, Any]:
        uid, _ = _principal_meta(principal)
        try:
            return mgr.get_by_id(session_id, host_user_id=uid).host_dict()
        except SessionError as exc:
            _raise_http(exc)

    @router.patch("/api/v1/sessions/{session_id}/config")
    async def update_shared_session_config(
        session_id: str, body: UpdateConfigBody, principal: Any = Depends(get_user)
    ) -> dict[str, Any]:
        uid, _ = _principal_meta(principal)
        try:
            mgr.get_by_id(session_id, host_user_id=uid)
            sess = mgr.update_config(session_id, body.config, password=body.password)
        except SessionError as exc:
            _raise_http(exc)
        await mgr.broadcast_state(sess, event="config_updated")
        return sess.host_dict()

    @router.post("/api/v1/sessions/{session_id}/rotate-link")
    async def rotate_shared_session_link(session_id: str, principal: Any = Depends(get_user)) -> dict[str, Any]:
        uid, _ = _principal_meta(principal)
        try:
            mgr.get_by_id(session_id, host_user_id=uid)
            sess = mgr.rotate_link(session_id)
            return {"ok": True, "sessionId": sess.session_id, "shareToken": sess.share_token}
        except SessionError as exc:
            _raise_http(exc)

    @router.post("/api/v1/sessions/{session_id}/guests/{guest_id}/approve")
    async def approve_shared_session_guest(
        session_id: str, guest_id: str, principal: Any = Depends(get_user)
    ) -> dict[str, Any]:
        uid, _ = _principal_meta(principal)
        try:
            sess = mgr.get_by_id(session_id, host_user_id=uid)
            guest = mgr.approve_guest(session_id, guest_id)
        except SessionError as exc:
            _raise_http(exc)
        await mgr.broadcast_state(sess, event="participant_approved")
        return {"ok": True, "guest": guest.host_dict(sess.config.permissions)}

    @router.post("/api/v1/sessions/{session_id}/guests/{guest_id}/kick")
    async def kick_shared_session_guest(
        session_id: str, guest_id: str, principal: Any = Depends(get_user)
    ) -> dict[str, Any]:
        uid, _ = _principal_meta(principal)
        try:
            sess = mgr.get_by_id(session_id, host_user_id=uid)
            guest = mgr.kick_guest(session_id, guest_id)
        except SessionError as exc:
            _raise_http(exc)
        await mgr.broadcast_state(sess, event="participant_kicked")
        return {"ok": True, "guest": guest.public_dict()}

    @router.patch("/api/v1/sessions/{session_id}/guests/{guest_id}/permissions")
    async def update_shared_session_guest_permissions(
        session_id: str, guest_id: str, body: GuestPermissionsBody, principal: Any = Depends(get_user)
    ) -> dict[str, Any]:
        uid, _ = _principal_meta(principal)
        try:
            sess = mgr.get_by_id(session_id, host_user_id=uid)
            guest = mgr.update_guest_permissions(session_id, guest_id, body.permissions)
        except SessionError as exc:
            _raise_http(exc)
        await mgr.broadcast_state(sess, event="permissions_updated")
        return {"ok": True, "guest": guest.host_dict(sess.config.permissions)}

    @router.delete("/api/v1/sessions/{session_id}")
    async def delete_shared_session(session_id: str, principal: Any = Depends(get_user)) -> dict[str, Any]:
        uid, _ = _principal_meta(principal)
        try:
            mgr.get_by_id(session_id, host_user_id=uid)
            mgr.end_session(session_id)
            return {"ok": True, "sessionId": session_id}
        except SessionError as exc:
            _raise_http(exc)

    return router
