# SPDX-License-Identifier: GPL-3.0-only
"""FastAPI router mounting NexScore Hub endpoints at ``/api/v1/nexscore/*``."""

from __future__ import annotations

import logging
import re
import time
from typing import Any

from fastapi import APIRouter, Depends, Request, WebSocket, WebSocketDisconnect
from fastapi.responses import JSONResponse, Response

from .core import (
    DECK_IDS,
    get_nexscore_data_dir,
    is_nexscore_enabled,
    list_decks,
    load_deck,
)
from .rooms import NexScoreRoomManager
from .sync_store import SYNC_COLLECTIONS, NexScoreSyncStore
from .volleyball_pdf import VALID_RULESETS, generate_volleyball_pdf

_LOGGER = logging.getLogger("nexscore.routes")
_SAFE_FILENAME_RE = re.compile(r"[^A-Za-z0-9._-]+")


def _disabled() -> JSONResponse:
    return JSONResponse(
        status_code=503,
        content={
            "error": "nexscore_disabled",
            "message": "NexScore Hub is disabled. Set NEXSCORE_ENABLED=true to enable.",
        },
    )


def _noop_auth() -> None:
    return None


def build_nexscore_router(state: Any = None, get_user: Any | None = None) -> APIRouter:
    """Build the FastAPI APIRouter for ``/api/v1/nexscore/*``."""
    router = APIRouter(prefix="/api/v1/nexscore", tags=["nexscore"])
    auth_deps = [Depends(get_user)] if get_user is not None else [Depends(_noop_auth)]
    rooms: NexScoreRoomManager = getattr(state, "nexscore_rooms", None) or NexScoreRoomManager()
    sync_store: NexScoreSyncStore = getattr(state, "nexscore_sync_store", None) or NexScoreSyncStore(
        get_nexscore_data_dir(state) if getattr(state, "data_dir", None) is not None else None
    )

    def _gate() -> JSONResponse | None:
        return None if is_nexscore_enabled(state) else _disabled()

    @router.get("/status", dependencies=auth_deps)
    async def nexscore_status() -> dict[str, Any]:
        enabled = is_nexscore_enabled(state)
        return {
            "enabled": enabled,
            "decks": list(DECK_IDS),
            "sync_collections": list(SYNC_COLLECTIONS),
            "volleyball_rulesets": list(VALID_RULESETS),
            "pdf_engine": "pure_python_pdf14",
            "active_rooms": rooms.active_room_count if enabled else 0,
        }

    @router.get("/decks", dependencies=auth_deps)
    async def get_decks() -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        summaries = list_decks()
        total_cards = sum(int(d["cardCount"]) for d in summaries)
        return {"ok": True, "decks": summaries, "totalCards": total_cards}

    @router.get("/decks/{deck_id}", dependencies=auth_deps)
    async def get_deck(deck_id: str, include_adult: bool = True) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        try:
            deck = load_deck(deck_id, include_adult=include_adult)
        except KeyError:
            return JSONResponse({"error": "deck_not_found", "deck_id": deck_id}, status_code=404)
        except FileNotFoundError as exc:
            _LOGGER.warning("NexScore deck file missing: %s", exc)
            return JSONResponse({"error": "deck_unavailable", "deck_id": deck_id}, status_code=503)
        return {"ok": True, **deck}

    @router.post("/rooms", dependencies=auth_deps)
    async def create_room(request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        if not isinstance(body, dict):
            return JSONResponse({"error": "invalid_payload"}, status_code=400)
        try:
            room = rooms.create_room(
                game_type=str(body.get("game_type") or body.get("gameType") or "generic"),
                host_name=str(body.get("host_name") or body.get("hostName") or "Host"),
                host_id=body.get("host_id") or body.get("hostId"),
                initial_state=body.get("initial_state") or body.get("state"),
            )
        except RuntimeError as exc:
            return JSONResponse({"error": "room_capacity_error", "message": str(exc)}, status_code=503)
        return JSONResponse({"ok": True, "room": room}, status_code=201)

    @router.get("/rooms/{code}", dependencies=auth_deps)
    async def get_room(code: str) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        room = rooms.get_room(code)
        if room is None:
            return JSONResponse({"error": "room_not_found", "code": code}, status_code=404)
        return {"ok": True, "room": room}

    @router.post("/rooms/{code}/join", dependencies=auth_deps)
    async def join_room(code: str, request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        if not isinstance(body, dict):
            return JSONResponse({"error": "invalid_payload"}, status_code=400)
        try:
            result = rooms.join_room(
                code,
                player_name=str(body.get("player_name") or body.get("playerName") or "Player"),
                player_id=body.get("player_id") or body.get("playerId"),
            )
        except ValueError as exc:
            return JSONResponse({"error": "room_full", "message": str(exc)}, status_code=409)
        if result is None:
            return JSONResponse({"error": "room_not_found", "code": code}, status_code=404)
        room_dict, player_dict = result
        await rooms.broadcast(code, {"type": "player_joined", "code": room_dict["code"], "player": player_dict})
        return {"ok": True, "room": room_dict, "player": player_dict}

    @router.post("/rooms/{code}/state", dependencies=auth_deps)
    async def patch_room_state(code: str, request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        if not isinstance(body, dict) or not isinstance(body.get("state"), dict):
            return JSONResponse({"error": "invalid_payload"}, status_code=400)
        envelope = rooms.update_state(
            code,
            body["state"],
            replace=bool(body.get("replace", False)),
            sender_id=str(body.get("sender_id") or ""),
        )
        if envelope is None:
            return JSONResponse({"error": "room_not_found", "code": code}, status_code=404)
        await rooms.broadcast(code, envelope)
        return {"ok": True, **envelope}

    @router.websocket("/rooms/{code}/ws")
    async def room_websocket(websocket: WebSocket, code: str) -> None:
        if not is_nexscore_enabled(state):
            await websocket.close(code=4403, reason="nexscore_disabled")
            return
        player_name = websocket.query_params.get("player_name") or websocket.query_params.get("name") or "Player"
        player_id = websocket.query_params.get("player_id") or websocket.query_params.get("id")
        try:
            registered = rooms.register_ws(code, websocket, player_id=player_id, player_name=player_name)
        except ValueError:
            await websocket.close(code=4409, reason="room_full")
            return
        if registered is None:
            await websocket.close(code=4404, reason="room_not_found")
            return

        room_dict, player_dict = registered
        await websocket.accept()
        await websocket.send_json({"type": "room_snapshot", "room": room_dict, "you": player_dict})
        await rooms.broadcast(
            code,
            {"type": "player_joined", "code": room_dict["code"], "player": player_dict},
            exclude=websocket,
        )
        try:
            while True:
                msg = await websocket.receive_json()
                if not isinstance(msg, dict):
                    continue
                msg_type = str(msg.get("type") or "").strip().lower()
                if msg_type == "ping":
                    await websocket.send_json({"type": "pong", "ts_ms": int(time.time() * 1000)})
                elif msg_type == "state_update" and isinstance(msg.get("state"), dict):
                    envelope = rooms.update_state(
                        code,
                        msg["state"],
                        replace=bool(msg.get("replace", False)),
                        sender_id=player_dict["id"],
                    )
                    if envelope is not None:
                        await rooms.broadcast(code, envelope)
                elif msg_type == "event":
                    envelope = rooms.record_event(
                        code,
                        str(msg.get("event") or "custom"),
                        msg.get("payload") if isinstance(msg.get("payload"), dict) else {},
                        sender_id=player_dict["id"],
                    )
                    if envelope is not None:
                        await rooms.broadcast(code, envelope)
        except WebSocketDisconnect:
            _LOGGER.debug("NexScore WS disconnected cleanly from room %s", code)
        finally:
            left_player = rooms.unregister_ws(code, websocket)
            if left_player is not None:
                await rooms.broadcast(
                    code,
                    {"type": "player_left", "code": room_dict["code"], "player": left_player},
                )

    @router.get("/sync", dependencies=auth_deps)
    async def get_sync_snapshot(since_ms: int = 0) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        return {"ok": True, **sync_store.get_snapshot(since_ms=since_ms)}

    @router.post("/sync", dependencies=auth_deps)
    async def post_sync_snapshot(request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        try:
            return sync_store.merge_snapshot(body)
        except ValueError as exc:
            return JSONResponse({"error": "invalid_sync_payload", "message": str(exc)}, status_code=400)

    @router.post("/volleyball/pdf", dependencies=auth_deps)
    async def export_volleyball_pdf(request: Request) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        try:
            pdf_bytes = generate_volleyball_pdf(body)
        except (ValueError, TypeError) as exc:
            return JSONResponse({"error": "invalid_report_payload", "message": str(exc)}, status_code=400)
        raw_match_id = str(body.get("match_id") or "report") if isinstance(body, dict) else "report"
        safe_id = _SAFE_FILENAME_RE.sub("-", raw_match_id).strip("-")[:48] or "report"
        return Response(
            content=pdf_bytes,
            media_type="application/pdf",
            headers={"Content-Disposition": f'attachment; filename="volleyball-{safe_id}.pdf"'},
        )

    return router
