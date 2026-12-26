# SPDX-License-Identifier: GPL-3.0-only
"""FastAPI router mounting NexScore Hub endpoints at ``/api/v1/nexscore/*``."""

from __future__ import annotations

import hmac
import logging
import os
import re
import time
from typing import Any

from fastapi import APIRouter, Depends, Request, WebSocket, WebSocketDisconnect
from fastapi.responses import JSONResponse, Response

from .core import (
    DECK_IDS,
    get_nexscore_data_dir,
    get_nexscore_options,
    is_nexscore_enabled,
    is_nexscore_gamification_enabled,
    list_decks,
    load_deck,
)
from .gamification import NexScoreGamificationService
from .rooms import NexScoreRoomManager
from .sync_store import SYNC_COLLECTIONS, NexScoreSyncStore
from .volleyball_pdf import VALID_RULESETS, generate_volleyball_pdf

_LOGGER = logging.getLogger("nexscore.routes")
_SAFE_FILENAME_RE = re.compile(r"[^A-Za-z0-9._-]+")
_LOCAL_INGRESS_HOSTS = frozenset({"127.0.0.1", "::1", "172." + "30.32.2"})


def _disabled() -> JSONResponse:
    return JSONResponse(
        status_code=503,
        content={
            "error": "nexscore_disabled",
            "message": "NexScore Hub is disabled. Enable the NexScore plugin or set NEXSCORE_ENABLED=true.",
        },
    )


def _noop_auth() -> None:
    return None


def _is_ws_authorized(websocket: WebSocket, state: Any) -> bool:
    """Validate Hub WS auth via Bearer header, ``?token=``, or ``hub_session``/``mediahub_session`` cookie."""
    auth_hdr = websocket.headers.get("Authorization", "")
    bearer_tok = auth_hdr[7:].strip() if auth_hdr.startswith("Bearer ") else ""
    query_tok = (websocket.query_params.get("token") or "").strip()
    cookie_tok = (
        websocket.cookies.get("hub_session", "") or websocket.cookies.get("mediahub_session", "")
    ).strip()
    candidate = bearer_tok or query_tok or cookie_tok

    env_tokens = [
        tok
        for tok in (
            os.getenv("SUPERVISOR_TOKEN", "").strip(),
            os.getenv("ADDON_API_TOKEN", "").strip(),
            os.getenv("HUB_AUTH_TOKEN", "").strip(),
        )
        if tok
    ]
    auth_mgr = getattr(state, "auth", None)
    verifier = getattr(auth_mgr, "verify_token", None) if auth_mgr is not None else None
    is_proxied = bool(websocket.headers.get("x-forwarded-host") or websocket.headers.get("cf-ray"))
    auth_configured = bool(callable(verifier) or env_tokens or getattr(state, "auth_enabled", False) or is_proxied)

    if candidate:
        for secret_tok in env_tokens:
            if hmac.compare_digest(candidate, secret_tok):
                return True
        if callable(verifier):
            return bool(verifier(candidate))
        return False

    client_host = websocket.client.host if websocket.client else ""
    if websocket.headers.get("X-Ingress-Path") and client_host in _LOCAL_INGRESS_HOSTS:
        return True
    return not auth_configured


def build_nexscore_router(state: Any = None, get_user: Any | None = None) -> APIRouter:
    """Build the FastAPI APIRouter for ``/api/v1/nexscore/*``."""
    router = APIRouter(prefix="/api/v1/nexscore", tags=["nexscore"])
    auth_deps = [Depends(get_user)] if get_user is not None else [Depends(_noop_auth)]
    rooms: NexScoreRoomManager = getattr(state, "nexscore_rooms", None) or NexScoreRoomManager()
    sync_store: NexScoreSyncStore = getattr(state, "nexscore_sync_store", None) or NexScoreSyncStore(
        get_nexscore_data_dir(state) if getattr(state, "data_dir", None) is not None else None
    )
    gamification: NexScoreGamificationService = (
        getattr(state, "nexscore_gamification", None) or NexScoreGamificationService(sync_store)
    )

    def _gate() -> JSONResponse | None:
        return None if is_nexscore_enabled(state) else _disabled()

    def _gamification_gate() -> JSONResponse | None:
        blocked = _gate()
        if blocked is not None:
            return blocked
        if not is_nexscore_gamification_enabled(state):
            return JSONResponse(
                status_code=503,
                content={"error": "gamification_disabled", "message": "NexScore gamification is disabled."},
            )
        return None

    @router.get("/status", dependencies=auth_deps)
    async def nexscore_status() -> dict[str, Any]:
        enabled = is_nexscore_enabled(state)
        options = get_nexscore_options(state)
        return {
            "enabled": enabled,
            "options": options,
            "gamification_enabled": bool(options["gamification_enabled"]),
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
    async def get_deck(deck_id: str, include_adult: bool = True, lang: str | None = None) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        try:
            deck = load_deck(deck_id, include_adult=include_adult, lang=lang)
        except KeyError:
            return JSONResponse({"error": "deck_not_found", "deck_id": deck_id}, status_code=404)
        except FileNotFoundError as exc:
            _LOGGER.warning("NexScore deck file missing: %s", exc)
            return JSONResponse({"error": "deck_unavailable", "deck_id": deck_id}, status_code=503)
        return {"ok": True, **deck}

    @router.get("/rooms", dependencies=auth_deps)
    async def list_rooms() -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        return {"ok": True, "rooms": rooms.list_rooms()}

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
                game_type=str(body.get("game_type") or body.get("game_id") or body.get("gameType") or "generic"),
                host_name=str(body.get("host_name") or body.get("hostName") or "Host"),
                host_id=body.get("host_id") or body.get("hostId"),
                initial_state=body.get("initial_state") or body.get("state"),
                locked_clients=body.get("locked_clients") if isinstance(body.get("locked_clients"), list) else None,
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

    @router.delete("/rooms/{code}", dependencies=auth_deps)
    async def delete_room(code: str) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        if not rooms.close_room(code):
            return JSONResponse({"error": "room_not_found", "code": code}, status_code=404)
        return {"ok": True, "code": code, "closed": True}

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
            game_id=body.get("game_id"),
            version=body.get("version"),
            locked_clients=body.get("locked_clients") if isinstance(body.get("locked_clients"), list) else None,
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
        if not _is_ws_authorized(websocket, state):
            await websocket.close(code=4401, reason="unauthorized")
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
                        game_id=msg.get("game_id"),
                        version=msg.get("version"),
                        locked_clients=msg.get("locked_clients") if isinstance(msg.get("locked_clients"), list) else None,
                    )
                    if envelope is not None:
                        await rooms.broadcast(code, envelope)
                elif msg_type == "sudoku_cell_claim":
                    claim_env = rooms.claim_sudoku_cell(
                        code,
                        cell=msg.get("cell"),
                        row=msg.get("row"),
                        col=msg.get("col"),
                        value=msg.get("value"),
                        player_id=player_dict["id"],
                        release=bool(msg.get("release", False)),
                    )
                    if claim_env is not None:
                        await rooms.broadcast(code, claim_env)
                elif msg_type == "event":
                    event_name = str(msg.get("event") or "custom").strip()
                    payload = msg.get("payload") if isinstance(msg.get("payload"), dict) else {}
                    envelope = rooms.record_event(code, event_name, payload, sender_id=player_dict["id"])
                    if envelope is not None:
                        await rooms.broadcast(code, envelope)
                    if event_name == "session_ended" and is_nexscore_gamification_enabled(state):
                        try:
                            award_res = gamification.evaluate_session(payload)
                            await rooms.broadcast(
                                code,
                                {
                                    "type": "gamification_awards",
                                    "code": room_dict["code"],
                                    "session_id": award_res.get("session_id", ""),
                                    "awards_by_player": award_res.get("awards_by_player", {}),
                                },
                            )
                        except (ValueError, TypeError) as exc:
                            _LOGGER.debug("Skipping WS session_ended gamification eval: %s", exc)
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
    async def get_sync_snapshot(since_ms: int = 0, include_deleted: bool = True) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        return {"ok": True, **sync_store.get_snapshot(since_ms=since_ms, include_deleted=include_deleted)}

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
        except (ValueError, TypeError) as exc:
            return JSONResponse({"error": "invalid_sync_payload", "message": str(exc)}, status_code=400)

    @router.delete("/sync/{collection}/{item_id}", dependencies=auth_deps)
    async def delete_sync_record(collection: str, item_id: str, updated_at_ms: int | None = None) -> Any:
        blocked = _gate()
        if blocked is not None:
            return blocked
        try:
            return sync_store.delete_record(collection, item_id, updated_at_ms=updated_at_ms)
        except KeyError:
            return JSONResponse({"error": "unknown_collection", "collection": collection}, status_code=404)
        except ValueError as exc:
            return JSONResponse({"error": "invalid_item_id", "message": str(exc)}, status_code=400)

    @router.get("/gamification/profile/{player_id}", dependencies=auth_deps)
    async def get_gamification_profile(player_id: str) -> Any:
        blocked = _gamification_gate()
        if blocked is not None:
            return blocked
        return {"ok": True, **gamification.get_profile(player_id)}

    @router.post("/gamification/session-complete", dependencies=auth_deps)
    async def complete_gamification_session(request: Request) -> Any:
        blocked = _gamification_gate()
        if blocked is not None:
            return blocked
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        try:
            return gamification.evaluate_session(body)
        except (ValueError, TypeError) as exc:
            return JSONResponse({"error": "invalid_session_payload", "message": str(exc)}, status_code=400)

    @router.get("/gamification/leaderboard", dependencies=auth_deps)
    async def get_gamification_leaderboard(
        mode: str = "alltime",
        game_id: str | None = None,
        requester_id: str | None = None,
    ) -> Any:
        blocked = _gamification_gate()
        if blocked is not None:
            return blocked
        try:
            return {"ok": True, **gamification.get_leaderboard(mode=mode, game_id=game_id, requester_id=requester_id)}
        except ValueError as exc:
            return JSONResponse({"error": "invalid_leaderboard_query", "message": str(exc)}, status_code=400)

    @router.patch("/gamification/preferences/{player_id}", dependencies=auth_deps)
    async def patch_gamification_preferences(player_id: str, request: Request) -> Any:
        blocked = _gamification_gate()
        if blocked is not None:
            return blocked
        try:
            body = await request.json()
        except ValueError:
            return JSONResponse({"error": "invalid_json"}, status_code=400)
        try:
            return gamification.update_preferences(player_id, body)
        except (ValueError, TypeError) as exc:
            return JSONResponse({"error": "invalid_preferences", "message": str(exc)}, status_code=400)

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
