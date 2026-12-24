# SPDX-License-Identifier: GPL-3.0-only
"""Unified Hybrid Multi-Protocol Handoff & Continuity API routes (/api/v1/handoff/*)."""

from __future__ import annotations

import logging
import re
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

from fastapi import (
    APIRouter,
    Depends,
    File,
    Form,
    HTTPException,
    Request,
    Response,
    UploadFile,
)
from fastapi.responses import StreamingResponse

from .auth import AuthPrincipal
from .cast import DLNA_STREAM_HEADERS
from .clipboard_drop import ClipboardBuffer, FileDropVault
from .handoff_hub import HandoffHub
from .handoff_models import (
    AirPlayPairRequest,
    HandoffApprovalDecision,
    HandoffContentKind,
    HandoffControlRequest,
    HandoffDispatchRequest,
    LiveActivityRecord,
    MatterPairRequest,
    ProximityEvent,
    PullRequest,
    RoomAutoHandoffRule,
    TogetherCreateRequest,
    TogetherReactRequest,
    TogetherSyncRequest,
)
from .playback_ws import PlaybackRealtimeHub
from .proximity_handoff import ProximityHandoffEngine
from .routes_auth_helpers import request_base_url

_LOGGER = logging.getLogger("media_hub.handoff")
_RANGE_RE = re.compile(r"bytes=(\d*)-(\d*)")


def _ensure_playback_hub(state: Any) -> PlaybackRealtimeHub:
    hub = getattr(state, "playback_hub", None)
    if hub is None:
        hub = PlaybackRealtimeHub(state)
        state.playback_hub = hub
    return hub


def _ensure_handoff_hub(state: Any) -> HandoffHub:
    hh = getattr(state, "handoff_hub", None)
    if hh is None:
        hh = HandoffHub(state)
        state.handoff_hub = hh
    return hh


def _ensure_proximity(state: Any) -> ProximityHandoffEngine:
    eng = getattr(state, "proximity_engine", None)
    if eng is None:
        eng = ProximityHandoffEngine()
        state.proximity_engine = eng
    return eng


def _ensure_clipboard(state: Any) -> ClipboardBuffer:
    buf = getattr(state, "clipboard_buffer", None)
    if buf is None:
        buf = ClipboardBuffer()
        state.clipboard_buffer = buf
    return buf


def _ensure_drop_vault(state: Any) -> FileDropVault:
    vault = getattr(state, "drop_vault", None)
    if vault is None:
        vault = FileDropVault()
        state.drop_vault = vault
    return vault


def _client_ip(request: Request) -> str:
    fwd = request.headers.get("x-forwarded-for", "").split(",")[0].strip()
    if fwd:
        return fwd
    return request.client.host if request.client else ""


def _routable_base(state: Any, request: Request) -> str:
    raw = request_base_url(state, request)
    resolver = getattr(getattr(state, "cast", None), "resolve_external_base_url", None)
    return str(resolver(raw)) if callable(resolver) else raw


def _resolve_pass_host(state: Any, request: Request) -> str | None:
    host = (urlparse(_routable_base(state, request)).hostname or "").strip()
    if not host or host.startswith(("127.", "172.30.")) or host == "localhost":
        return None
    return host


def _iter_file_range(path: Path, start: int, end: int, chunk_size: int = 65536) -> Any:
    remaining = end - start + 1
    with path.open("rb") as fh:
        fh.seek(start)
        while remaining > 0:
            data = fh.read(min(chunk_size, remaining))
            if not data:
                break
            remaining -= len(data)
            yield data


def build_handoff_router(state: Any, get_user: Any) -> APIRouter:
    """Create `/api/v1/handoff` routes for multi-protocol handoff & continuity."""
    router = APIRouter(prefix="/api/v1/handoff", tags=["handoff"])
    user_auth = [Depends(get_user)]

    @router.get("/targets", dependencies=user_auth)
    async def list_handoff_targets(
        refresh: bool = False,
        include_virtual: bool = False,
        kind: HandoffContentKind | None = None,
    ) -> dict[str, Any]:
        hh = _ensure_handoff_hub(state)
        groups = await hh.list_targets(refresh=refresh, include_virtual=include_virtual, kind=kind)
        return {"targets": groups, "diagnostics": hh.diagnostics()}

    @router.post("", dependencies=user_auth)
    async def create_handoff(
        req: HandoffDispatchRequest,
        request: Request,
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        _ensure_playback_hub(state)
        hh = _ensure_handoff_hub(state)
        if not req.resolved_targets():
            raise HTTPException(status_code=400, detail="target_id or target_device must not be empty")

        pass_invite_uri = ""
        qr_png_base64 = ""
        pass_receiver = getattr(state, "pass_receiver", None)
        if req.create_pass_qr and pass_receiver is not None:
            try:
                sess = pass_receiver.create_session(host_override=_resolve_pass_host(state, request))
                pass_invite_uri = sess.invite_uri()
                qr_png_base64 = sess.qr_png_base64()
            except Exception as exc:  # noqa: BLE001
                _LOGGER.warning("Could not create Pass QR for handoff: %s", exc)

        res = await hh.dispatch(
            req,
            user_id=principal.user_id,
            base_url=_routable_base(state, request),
            client_ip=req.client_ip or _client_ip(request),
            pass_invite_uri=pass_invite_uri,
        )
        if res.get("status") == "blocked_privacy":
            raise HTTPException(status_code=422, detail=str(res.get("error") or "Blocked by privacy filter"))
        if qr_png_base64:
            res["qr_png_base64"] = qr_png_base64
        return res

    @router.get("", dependencies=user_auth)
    async def list_handoffs(target_device: str = "") -> dict[str, Any]:
        hub = _ensure_playback_hub(state)
        pass_receiver = getattr(state, "pass_receiver", None)
        snap = hub.snapshot()
        return {
            "handoffs": hub.list_handoffs(target_device=target_device),
            "active_device_id": snap.get("active_device_id"),
            "last_pass_transfer": getattr(pass_receiver, "last_transfer", None),
        }

    @router.post("/{handoff_id}/claim", dependencies=user_auth)
    async def claim_handoff(handoff_id: str) -> dict[str, Any]:
        hub = _ensure_playback_hub(state)
        entry = hub.claim_handoff(handoff_id)
        if entry is None:
            raise HTTPException(status_code=404, detail="Handoff session not found or expired")
        await hub.broadcast_event("handoff_ack", {"handoff_id": handoff_id, "status": "claimed"})
        return {"ok": True, "handoff": entry}

    @router.post("/{handoff_id}/approve", dependencies=user_auth)
    async def approve_handoff(handoff_id: str, body: HandoffApprovalDecision | None = None) -> dict[str, Any]:
        hub = _ensure_playback_hub(state)
        hh = _ensure_handoff_hub(state)
        entry = hub.update_handoff_approval(handoff_id, "approved", reason=(body.reason if body else ""))
        if entry is None:
            raise HTTPException(status_code=404, detail="Handoff session not found or expired")
        if body and body.remember_device:
            for tid in entry.get("target_ids") or [entry.get("target_device")]:
                hh.trust_device(str(tid))
        sent = await hub.broadcast_handoff(entry)
        return {"ok": True, "handoff": entry, "ws_broadcast_clients": sent}

    @router.post("/{handoff_id}/reject", dependencies=user_auth)
    async def reject_handoff(handoff_id: str, body: HandoffApprovalDecision | None = None) -> dict[str, Any]:
        hub = _ensure_playback_hub(state)
        entry = hub.update_handoff_approval(handoff_id, "rejected", reason=(body.reason if body else ""))
        if entry is None:
            raise HTTPException(status_code=404, detail="Handoff session not found or expired")
        await hub.broadcast_event("handoff_ack", {"handoff_id": handoff_id, "status": "rejected"})
        return {"ok": True, "handoff": entry}

    @router.post("/pull", dependencies=user_auth)
    async def pull_handoff(req: PullRequest) -> dict[str, Any]:
        hub = _ensure_playback_hub(state)
        payload = req.model_dump()
        sent = await hub.broadcast_event("pull_request", {"request": payload})
        return {"ok": True, "request": payload, "ws_broadcast_clients": sent}

    @router.post("/control", dependencies=user_auth)
    async def control_handoff(req: HandoffControlRequest) -> dict[str, Any]:
        return await _ensure_handoff_hub(state).control(req)

    @router.post("/file", dependencies=user_auth)
    async def upload_drop_file(
        request: Request,
        file: UploadFile = File(...),
        source_device_id: str = Form(default=""),
        target_ids: str = Form(default=""),
    ) -> dict[str, Any]:
        vault = _ensure_drop_vault(state)
        data = await file.read()
        targets = [t.strip() for t in target_ids.split(",") if t.strip()]
        try:
            meta = vault.store_bytes(
                data,
                file_name=file.filename or "shared.bin",
                mime_type=file.content_type or "",
                source_device_id=source_device_id,
                target_ids=targets,
            )
        except ValueError as exc:
            raise HTTPException(status_code=413 if "cap" in str(exc) else 400, detail=str(exc)) from exc
        root = _routable_base(state, request)
        download_url = (
            f"{root}/api/v1/handoff/file/{meta['token']}" if root else f"/api/v1/handoff/file/{meta['token']}"
        )
        return {"ok": True, **meta, "download_url": download_url}

    @router.get("/file/{token}")
    async def download_drop_file(token: str, request: Request) -> Response:
        meta = _ensure_drop_vault(state).get_entry(token)
        if meta is None:
            raise HTTPException(status_code=404, detail="Dropped file not found or expired")
        fp = Path(str(meta["path"]))
        total = int(meta["size_bytes"])
        start, end, status_code = 0, total - 1, 200
        headers = {**DLNA_STREAM_HEADERS, "Content-Disposition": f'inline; filename="{meta["file_name"]}"'}
        range_hdr = request.headers.get("range", "")
        if range_hdr:
            m = _RANGE_RE.match(range_hdr.strip())
            if m:
                start = int(m.group(1)) if m.group(1) else 0
                end = int(m.group(2)) if m.group(2) else total - 1
                if start >= total or end < start:
                    return Response(status_code=416, headers={"Content-Range": f"bytes */{total}"})
                end = min(end, total - 1)
                status_code = 206
                headers["Content-Range"] = f"bytes {start}-{end}/{total}"
        headers["Content-Length"] = str(end - start + 1)
        return StreamingResponse(
            _iter_file_range(fp, start, end),
            status_code=status_code,
            media_type=str(meta["mime_type"]),
            headers=headers,
        )

    @router.post("/receiver-session", dependencies=user_auth)
    async def mint_receiver_session(payload: dict[str, Any], principal: AuthPrincipal = Depends(get_user)) -> dict[str, Any]:
        return {"ok": True, **state.cast.create_receiver_session_token(payload, user_id=principal.user_id)}

    @router.get("/receiver-session/{token}")
    async def exchange_receiver_session(token: str) -> dict[str, Any]:
        rec = state.cast.consume_receiver_session_token(token)
        if rec is None:
            raise HTTPException(status_code=404, detail="Receiver session token invalid, expired, or already used")
        return {"ok": True, **rec}

    @router.get("/proximity", dependencies=user_auth)
    async def get_proximity_status() -> dict[str, Any]:
        return _ensure_proximity(state).status()

    @router.post("/proximity", dependencies=user_auth)
    async def post_proximity_event(event: ProximityEvent, request: Request) -> dict[str, Any]:
        return await _ensure_proximity(state).process_event(
            event,
            playback_hub=_ensure_playback_hub(state),
            handoff_hub=_ensure_handoff_hub(state),
            client_ip=_client_ip(request),
        )

    @router.get("/proximity/rules", dependencies=user_auth)
    async def list_proximity_rules() -> dict[str, Any]:
        return {"rules": _ensure_proximity(state).list_rules()}

    @router.post("/proximity/rules", dependencies=user_auth)
    async def upsert_proximity_rule(rule: RoomAutoHandoffRule) -> dict[str, Any]:
        return {"ok": True, "rule": _ensure_proximity(state).set_rule(rule)}

    @router.delete("/proximity/rules/{room}", dependencies=user_auth)
    async def delete_proximity_rule(room: str) -> dict[str, Any]:
        return {"ok": _ensure_proximity(state).delete_rule(room)}

    @router.get("/clipboard", dependencies=user_auth)
    async def list_clipboard() -> dict[str, Any]:
        return {"entries": _ensure_clipboard(state).list_entries()}

    @router.post("/clipboard", dependencies=user_auth)
    async def push_clipboard(body: dict[str, Any]) -> dict[str, Any]:
        entry, reason = _ensure_clipboard(state).push(
            content=str(body.get("content") or body.get("text") or ""),
            source_device_id=str(body.get("source_device_id") or ""),
            kind=str(body.get("kind") or ""),
            mime_type=str(body.get("mime_type") or "text/plain"),
            is_sensitive=bool(body.get("is_sensitive", False)),
            kids_mode=bool(body.get("kids_mode", False)),
            metadata=body.get("metadata") if isinstance(body.get("metadata"), dict) else {},
        )
        if entry is None:
            raise HTTPException(status_code=422, detail=reason)
        data = entry.model_dump()
        await _ensure_playback_hub(state).broadcast_event("clipboard_sync", {"entry": data})
        return {"ok": True, "entry": data}

    @router.delete("/clipboard/{entry_id}", dependencies=user_auth)
    async def delete_clipboard_item(entry_id: str) -> dict[str, Any]:
        buf = _ensure_clipboard(state)
        if entry_id == "all":
            return {"ok": True, "cleared": buf.clear()}
        if not buf.delete_entry(entry_id):
            raise HTTPException(status_code=404, detail="Clipboard entry not found")
        return {"ok": True, "entry_id": entry_id}

    @router.get("/live-activities", dependencies=user_auth)
    async def list_live_activities() -> dict[str, Any]:
        return {"activities": _ensure_playback_hub(state).list_live_activities()}

    @router.post("/live-activities", dependencies=user_auth)
    async def upsert_live_activity(record: LiveActivityRecord) -> dict[str, Any]:
        hub = _ensure_playback_hub(state)
        saved = hub.upsert_live_activity(record.model_dump())
        await hub.broadcast_event("live_activities", {"activities": hub.list_live_activities()})
        return {"ok": True, "activity": saved}

    @router.delete("/live-activities/{activity_id}", dependencies=user_auth)
    async def delete_live_activity(activity_id: str) -> dict[str, Any]:
        hub = _ensure_playback_hub(state)
        if not hub.delete_live_activity(activity_id):
            raise HTTPException(status_code=404, detail="Live activity not found")
        await hub.broadcast_event("live_activities", {"activities": hub.list_live_activities()})
        return {"ok": True, "activity_id": activity_id}

    @router.post("/pair/airplay", dependencies=user_auth)
    async def pair_airplay(req: AirPlayPairRequest) -> dict[str, Any]:
        ap = _ensure_handoff_hub(state).airplay
        if req.pin:
            return await ap.finish_pairing(req.device_id, req.pin)
        return await ap.begin_pairing(req.device_id, protocol=req.protocol)

    @router.post("/pair/matter", dependencies=user_auth)
    async def pair_matter(req: MatterPairRequest) -> dict[str, Any]:
        return await _ensure_handoff_hub(state).matter.start_udc_commissioning(
            req.device_id, setup_code=req.setup_code, account_id=req.account_id
        )

    @router.post("/together", dependencies=user_auth)
    async def create_together_room(
        req: TogetherCreateRequest,
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        room = state.together_rooms.create_room(
            host_user_id=principal.user_id,
            name=req.name,
            queue_mode=req.queue_mode,
            media_kind=req.media_kind.value,
            item_id=req.item_id,
        )
        data = room.to_dict()
        await _ensure_playback_hub(state).broadcast_event("together_sync", {"room": data})
        return {"ok": True, "room": data}

    @router.post("/together/{room_id}/join", dependencies=user_auth)
    async def join_together_room(room_id: str, principal: AuthPrincipal = Depends(get_user)) -> dict[str, Any]:
        room = state.together_rooms.join_room(room_id, principal.user_id)
        if room is None:
            raise HTTPException(status_code=404, detail="Together room not found")
        data = room.to_dict()
        await _ensure_playback_hub(state).broadcast_event("together_sync", {"room": data})
        return {"ok": True, "room": data}

    @router.post("/together/sync", dependencies=user_auth)
    async def sync_together_room(req: TogetherSyncRequest) -> dict[str, Any]:
        data = state.together_rooms.sync_state(
            req.room_id,
            track_id=req.track_id,
            position_sec=req.position_sec,
            playing=req.playing,
            media_kind=req.media_kind.value if req.media_kind else None,
            client_ts_ms=req.client_ts_ms,
        )
        if data is None:
            raise HTTPException(status_code=404, detail="Together room not found")
        await _ensure_playback_hub(state).broadcast_event("together_sync", {"room": data})
        return {"ok": True, "room": data}

    @router.post("/together/react", dependencies=user_auth)
    async def react_together_room(
        req: TogetherReactRequest,
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        ev = state.together_rooms.add_reaction(req.room_id, principal.user_id, req.emoji)
        if ev is None:
            raise HTTPException(status_code=404, detail="Together room not found")
        await _ensure_playback_hub(state).broadcast_event("together_sync", {"room_id": req.room_id.upper(), "reaction": ev})
        return {"ok": True, "reaction": ev}

    return router
