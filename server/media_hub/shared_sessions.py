# SPDX-License-Identifier: GPL-3.0-only
"""Zero-account shared session orchestrator with capability links, permissions, and smart queue."""

from __future__ import annotations

import hmac
import secrets
import time
import uuid
from collections import deque
from typing import Any

from fastapi import WebSocket

from .shared_session_models import (
    MAX_ENDED_TOKENS,
    MAX_QUEUE_ITEMS,
    PERMISSION_KEYS,
    GuestParticipant,
    SessionConfig,
    SessionError,
    SessionPermissions,
    SharedQueueItem,
    SharedSession,
    hash_password,
    hash_token,
    now_ms,
    round_robin_insert,
    verify_password,
)

__all__ = [
    "PERMISSION_KEYS",
    "GuestParticipant",
    "SessionConfig",
    "SessionError",
    "SessionPermissions",
    "SharedQueueItem",
    "SharedSession",
    "SharedSessionManager",
]


class SharedSessionManager:
    """In-memory orchestrator for zero-account shared media/app sessions."""

    def __init__(self) -> None:
        self._sessions: dict[str, SharedSession] = {}
        self._token_index: dict[str, str] = {}
        self._ended_tokens: deque[str] = deque(maxlen=MAX_ENDED_TOKENS)
        self._ended_token_set: set[str] = set()
        self._ws_subscribers: dict[str, set[WebSocket]] = {}

    def _mark_token_invalid(self, token: str) -> None:
        self._token_index.pop(token, None)
        if token in self._ended_token_set:
            return
        if len(self._ended_tokens) >= MAX_ENDED_TOKENS:
            self._ended_token_set.discard(self._ended_tokens.popleft())
        self._ended_tokens.append(token)
        self._ended_token_set.add(token)

    def cleanup_expired(self) -> int:
        now = time.time()
        expired = [sid for sid, s in self._sessions.items() if (not s.active) or s.is_expired(now)]
        for sid in expired:
            if (sess := self._sessions.pop(sid, None)) is not None:
                sess.active = False
                self._mark_token_invalid(sess.share_token)
                self._ws_subscribers.pop(sid, None)
        return len(expired)

    def create_session(
        self,
        *,
        host_user_id: str,
        host_display_name: str,
        title: str,
        config: dict[str, Any] | None = None,
        password: str | None = None,
    ) -> SharedSession:
        self.cleanup_expired()
        cfg_data = dict(config or {})
        cfg = SessionConfig(permissions=SessionPermissions.from_partial(cfg_data.pop("permissions", None)))
        cfg.apply_partial(cfg_data)
        salt, pw_hash = hash_password(password.strip()) if (password and password.strip()) else ("", "")
        sess = SharedSession(
            session_id=uuid.uuid4().hex[:16],
            share_token=secrets.token_urlsafe(24),
            host_user_id=host_user_id,
            host_display_name=host_display_name or "Host",
            title=(title.strip() or "Shared Session")[:120],
            config=cfg,
            password_salt=salt,
            password_hash=pw_hash,
        )
        self._sessions[sess.session_id] = sess
        self._token_index[sess.share_token] = sess.session_id
        return sess

    def list_sessions(self, *, host_user_id: str | None = None) -> list[SharedSession]:
        self.cleanup_expired()
        items = [s for s in self._sessions.values() if host_user_id is None or s.host_user_id == host_user_id]
        return sorted(items, key=lambda s: s.created_at, reverse=True)

    def get_by_id(self, session_id: str, *, host_user_id: str | None = None) -> SharedSession:
        self.cleanup_expired()
        sess = self._sessions.get(session_id)
        if sess is None or not sess.active:
            raise SessionError(404, "Session not found or expired")
        if host_user_id is not None and sess.host_user_id != host_user_id:
            raise SessionError(403, "Forbidden")
        return sess

    def get_by_token(self, share_token: str) -> SharedSession:
        self.cleanup_expired()
        if share_token in self._ended_token_set:
            raise SessionError(410, "Session link has expired or been revoked")
        sid = self._token_index.get(share_token)
        if sid is None:
            raise SessionError(404, "Session not found")
        sess = self._sessions.get(sid)
        if sess is None or not sess.active:
            self._mark_token_invalid(share_token)
            raise SessionError(410, "Session link has expired or been revoked")
        return sess

    def update_config(self, session_id: str, patch: dict[str, Any], *, password: str | None = None) -> SharedSession:
        sess = self.get_by_id(session_id)
        sess.config.apply_partial(patch)
        if password is not None:
            sess.password_salt, sess.password_hash = hash_password(password.strip()) if password.strip() else ("", "")
        sess.touch()
        return sess

    def rotate_link(self, session_id: str) -> SharedSession:
        sess = self.get_by_id(session_id)
        self._mark_token_invalid(sess.share_token)
        sess.share_token = secrets.token_urlsafe(24)
        self._token_index[sess.share_token] = sess.session_id
        sess.touch()
        return sess

    def end_session(self, session_id: str) -> str:
        sess = self.get_by_id(session_id)
        sess.active = False
        self._sessions.pop(session_id, None)
        self._mark_token_invalid(sess.share_token)
        self._ws_subscribers.pop(session_id, None)
        return session_id

    def join_guest(
        self, share_token: str, *, display_name: str, password: str | None = None
    ) -> tuple[SharedSession, GuestParticipant, str]:
        sess = self.get_by_token(share_token)
        if sess.password_required() and (
            not password or not verify_password(password, sess.password_salt, sess.password_hash)
        ):
            raise SessionError(403, "Invalid session password")
        occupied = len(sess.active_guests()) + (len(sess.pending_guests()) if sess.config.knock_to_join else 0)
        if occupied >= sess.config.max_participants:
            raise SessionError(403, "Session is full")
        raw_token = secrets.token_urlsafe(24)
        guest = GuestParticipant(
            guest_id=uuid.uuid4().hex[:12],
            display_name=(display_name.strip() or "Guest")[:48],
            token_hash=hash_token(raw_token),
            status="pending" if sess.config.knock_to_join else "active",
        )
        sess.guests[guest.guest_id] = guest
        sess.touch()
        return sess, guest, raw_token

    def authenticate_guest(self, sess: SharedSession, guest_token: str | None) -> GuestParticipant:
        if not guest_token:
            raise SessionError(401, "Missing X-Session-Guest-Token header")
        cand = hash_token(guest_token)
        for guest in sess.guests.values():
            if hmac.compare_digest(guest.token_hash, cand):
                if guest.status == "kicked":
                    raise SessionError(401, "Guest access has been revoked")
                if guest.status != "active":
                    raise SessionError(403, "Waiting for host approval")
                return guest
        raise SessionError(401, "Invalid guest token")

    def approve_guest(self, session_id: str, guest_id: str) -> GuestParticipant:
        sess = self.get_by_id(session_id)
        guest = sess.guests.get(guest_id)
        if guest is None or guest.status == "kicked":
            raise SessionError(404, "Guest not found")
        if guest.status == "pending":
            if len(sess.active_guests()) >= sess.config.max_participants:
                raise SessionError(403, "Session is full")
            guest.status = "active"
            sess.touch()
        return guest

    def reject_guest(self, session_id: str, guest_id: str) -> GuestParticipant:
        return self.kick_guest(session_id, guest_id)

    def kick_guest(self, session_id: str, guest_id: str) -> GuestParticipant:
        sess = self.get_by_id(session_id)
        guest = sess.guests.get(guest_id)
        if guest is None:
            raise SessionError(404, "Guest not found")
        guest.status, guest.token_hash = "kicked", ""
        sess.skip_votes.discard(guest_id)
        sess.touch()
        return guest

    def update_guest_permissions(
        self, session_id: str, guest_id: str, overrides: dict[str, Any]
    ) -> GuestParticipant:
        sess = self.get_by_id(session_id)
        guest = sess.guests.get(guest_id)
        if guest is None or guest.status == "kicked":
            raise SessionError(404, "Guest not found")
        for k, v in overrides.items():
            if k in PERMISSION_KEYS and v is not None:
                guest.permission_overrides[k] = bool(v)
        sess.touch()
        return guest

    def check_permission(self, sess: SharedSession, guest: GuestParticipant, permission: str) -> bool:
        eff = sess.config.permissions.merged_with(guest.permission_overrides)
        return guest.status == "active" and bool(getattr(eff, permission, False))

    def require_permission(self, sess: SharedSession, guest: GuestParticipant, permission: str) -> None:
        if not self.check_permission(sess, guest, permission):
            raise SessionError(403, f"Missing permission: {permission}")

    def check_rate_limit(self, sess: SharedSession, guest: GuestParticipant) -> None:
        now = time.monotonic()
        while guest.rate_timestamps and guest.rate_timestamps[0] <= now - 60.0:
            guest.rate_timestamps.popleft()
        if len(guest.rate_timestamps) >= sess.config.guest_rate_limit_per_min:
            raise SessionError(429, "Rate limit exceeded; please wait a moment")
        guest.rate_timestamps.append(now)

    def add_queue_item(
        self, sess: SharedSession, guest: GuestParticipant, track: dict[str, Any]
    ) -> tuple[SharedQueueItem, int]:
        self.require_permission(sess, guest, "queue_add")
        self.check_rate_limit(sess, guest)
        if len(sess.queue) >= MAX_QUEUE_ITEMS:
            raise SessionError(429, "Queue is full")
        title = str(track.get("title") or "").strip()
        if not title:
            raise SessionError(400, "Track title is required")
        item = SharedQueueItem(
            item_id=uuid.uuid4().hex[:12],
            title=title[:180],
            artist=str(track.get("artist") or "")[:120],
            uri=str(track.get("uri") or "")[:512],
            artwork=str(track.get("artwork") or "")[:512],
            provider=str(track.get("provider") or "")[:64],
            duration_s=max(0.0, float(track.get("duration_s") or track.get("durationS") or 0.0)),
            added_by_guest_id=guest.guest_id,
            added_by_name=guest.display_name,
        )
        if sess.config.queue_mode == "round_robin":
            idx = round_robin_insert(sess.queue, item)
        else:
            sess.queue.append(item)
            idx = len(sess.queue) - 1
        sess.touch()
        return item, idx

    def remove_queue_item(self, sess: SharedSession, guest: GuestParticipant, index: int) -> SharedQueueItem:
        if not (0 <= index < len(sess.queue)):
            raise SessionError(404, "Queue item not found")
        is_owner = sess.queue[index].added_by_guest_id == guest.guest_id
        if self.check_permission(sess, guest, "queue_remove_any") or (
            is_owner and self.check_permission(sess, guest, "queue_remove_own")
        ):
            removed = sess.queue.pop(index)
            sess.touch()
            return removed
        raise SessionError(403, "Missing permission to remove this queue item")

    def reorder_queue(self, sess: SharedSession, guest: GuestParticipant, from_index: int, to_index: int) -> None:
        self.require_permission(sess, guest, "queue_reorder")
        n = len(sess.queue)
        if not (0 <= from_index < n and 0 <= to_index < n):
            raise SessionError(400, "Queue reorder indices out of range")
        sess.queue.insert(to_index, sess.queue.pop(from_index))
        sess.touch()

    def advance_queue(self, sess: SharedSession) -> SharedQueueItem | None:
        sess.now_playing = sess.queue.pop(0) if sess.queue else None
        sess.position_ms = 0
        sess.skip_votes.clear()
        sess.touch()
        return sess.now_playing

    def apply_playback(
        self,
        sess: SharedSession,
        guest: GuestParticipant,
        *,
        action: str,
        position_ms: int | None = None,
        volume: float | None = None,
    ) -> None:
        act = action.strip().lower()
        if act in {"play", "pause", "toggle"}:
            self.require_permission(sess, guest, "playback_play_pause")
            sess.is_playing = (not sess.is_playing) if act == "toggle" else (act == "play")
        elif act == "skip":
            self.require_permission(sess, guest, "playback_skip")
            self.advance_queue(sess)
            return
        elif act == "seek":
            self.require_permission(sess, guest, "playback_seek")
            if position_ms is None:
                raise SessionError(400, "position_ms is required for seek")
            sess.position_ms = max(0, int(position_ms))
        elif act == "volume":
            self.require_permission(sess, guest, "volume_control")
            if volume is None:
                raise SessionError(400, "volume is required")
            sess.volume = max(0.0, min(1.0, float(volume)))
        else:
            raise SessionError(400, f"Unsupported playback action: {act}")
        sess.touch()

    def vote_to_skip(self, sess: SharedSession, guest: GuestParticipant) -> dict[str, Any]:
        sess.skip_votes.add(guest.guest_id)
        active_count = max(1, len(sess.active_guests()))
        skipped = (len(sess.skip_votes) / active_count) >= sess.config.vote_to_skip_threshold
        self.advance_queue(sess) if skipped else sess.touch()
        return {
            "skipped": skipped,
            "votes": len(sess.skip_votes),
            "activeParticipants": active_count,
            "threshold": sess.config.vote_to_skip_threshold,
        }

    def add_reaction(self, sess: SharedSession, guest: GuestParticipant, emoji: str) -> dict[str, Any]:
        self.check_rate_limit(sess, guest)
        clean = emoji.strip()[:12]
        if not clean:
            raise SessionError(400, "Emoji is required")
        entry = {
            "guestId": guest.guest_id,
            "displayName": guest.display_name,
            "emoji": clean,
            "timestampMs": now_ms(),
        }
        sess.reactions.append(entry)
        sess.touch()
        return entry

    def attach_ws(self, session_id: str, ws: WebSocket) -> None:
        self._ws_subscribers.setdefault(session_id, set()).add(ws)

    def detach_ws(self, session_id: str, ws: WebSocket) -> None:
        subs = self._ws_subscribers.get(session_id)
        if subs is not None:
            subs.discard(ws)
            if not subs:
                self._ws_subscribers.pop(session_id, None)

    async def broadcast_state(self, sess: SharedSession, event: str = "state") -> None:
        subs = list(self._ws_subscribers.get(sess.session_id, ()))
        if not subs:
            return
        payload = {"type": event, "session": sess.guest_state_dict()}
        for ws in subs:
            try:
                await ws.send_json(payload)
            except Exception:  # noqa: BLE001
                self.detach_ws(sess.session_id, ws)
