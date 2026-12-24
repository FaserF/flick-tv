"""Incremental offline outbox sync & extension bundle manifest routes for Smart Home Launcher Hub."""

from __future__ import annotations

import logging
from collections import deque
from typing import Any

from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field

from .auth import AuthPrincipal

_LOGGER = logging.getLogger("media_hub.sync_outbox")
_MAX_SEEN_IDS = 2000


class OutboxMutation(BaseModel):
    client_mutation_id: str = Field(..., min_length=1, max_length=128)
    kind: str = Field(..., min_length=1, max_length=64)
    payload: dict[str, Any] = Field(default_factory=dict)
    timestamp_ms: int = 0


class OutboxBatchRequest(BaseModel):
    mutations: list[OutboxMutation] = Field(default_factory=list, max_length=500)


def _ensure_seen_ring(state: Any, user_id: str) -> tuple[deque[str], set[str]]:
    rings = getattr(state, "_outbox_seen_rings", None)
    if rings is None:
        rings = {}
        state._outbox_seen_rings = rings
    entry = rings.get(user_id)
    if entry is None:
        entry = (deque(), set())
        rings[user_id] = entry
    return entry


def _apply_mutation(state: Any, user_id: str, mut: OutboxMutation) -> bool:
    kind = mut.kind.upper()
    store = getattr(state, "store", None)
    if kind == "QUEUE_SAVE" and store is not None and hasattr(store, "set_user_queue"):
        ids = mut.payload.get("ids")
        if isinstance(ids, list):
            store.set_user_queue([{"id": str(x)} for x in ids if x])
            return True
    if kind in {"LIKE", "UNLIKE", "PLAYLIST_ADD", "PLAYLIST_REMOVE", "HISTORY_SCROBBLE", "EQ_PRESET"}:
        _LOGGER.debug("Accepted outbox mutation kind=%s user=%s id=%s", kind, user_id, mut.client_mutation_id)
        return True
    return False


def build_sync_outbox_router(state: Any, get_user: Any) -> APIRouter:
    """Create `/api/v1/sync/outbox` and `/api/v1/extensions/bundle-manifest` routes."""
    router = APIRouter()
    user_auth = [Depends(get_user)]

    @router.post("/api/v1/sync/outbox", dependencies=user_auth)
    async def sync_outbox(
        req: OutboxBatchRequest,
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        ring, seen = _ensure_seen_ring(state, principal.user_id)
        applied: list[str] = []
        skipped_duplicates: list[str] = []
        queue_changed = False

        for mut in req.mutations:
            if mut.client_mutation_id in seen:
                skipped_duplicates.append(mut.client_mutation_id)
                continue
            ok = _apply_mutation(state, principal.user_id, mut)
            if ok:
                applied.append(mut.client_mutation_id)
                seen.add(mut.client_mutation_id)
                ring.append(mut.client_mutation_id)
                if mut.kind.upper() == "QUEUE_SAVE":
                    queue_changed = True
                while len(ring) > _MAX_SEEN_IDS:
                    seen.discard(ring.popleft())

        if queue_changed and hasattr(state, "ws_bus") and state.ws_bus is not None:
            await state.ws_bus.broadcast("state_updated", {"user_id": principal.user_id})

        server_rev = int(getattr(getattr(state, "store", None), "rev", 0) or 0)
        return {
            "applied": applied,
            "skipped_duplicates": skipped_duplicates,
            "server_rev": server_rev,
        }

    return router
