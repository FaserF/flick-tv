# SPDX-License-Identifier: GPL-3.0-only
"""Models, permissions, hashing, and smart-queue helpers for zero-account shared sessions."""

from __future__ import annotations

import hashlib
import hmac
import secrets
import time
from collections import deque
from dataclasses import dataclass, field
from typing import Any

VALID_APP_KINDS = frozenset(
    {"music_hub", "cinema", "video_youtube", "live_tv", "hermes_ai", "nexscore", "web_ambient"}
)
VALID_PLAYBACK_MODES = frozenset({"host_speaker", "synced"})
VALID_QUEUE_MODES = frozenset({"fifo", "round_robin"})
PERMISSION_KEYS = (
    "queue_view",
    "queue_add",
    "queue_remove_own",
    "queue_remove_any",
    "queue_reorder",
    "playback_play_pause",
    "playback_skip",
    "playback_seek",
    "volume_control",
)
MAX_ENDED_TOKENS = 500
MAX_REACTIONS = 30
MAX_QUEUE_ITEMS = 250


class SessionError(Exception):
    """Domain error carrying an HTTP status code."""

    def __init__(self, status_code: int, detail: str) -> None:
        super().__init__(detail)
        self.status_code = status_code
        self.detail = detail


def now_ms() -> int:
    return int(time.time() * 1000)


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def hash_password(password: str, salt: str | None = None) -> tuple[str, str]:
    use_salt = salt or secrets.token_hex(16)
    return use_salt, hashlib.sha256(f"{use_salt}:{password}".encode()).hexdigest()


def verify_password(password: str, salt: str, expected_digest: str) -> bool:
    if not salt or not expected_digest:
        return False
    _, actual = hash_password(password, salt=salt)
    return hmac.compare_digest(actual, expected_digest)


@dataclass
class SessionPermissions:
    queue_view: bool = True
    queue_add: bool = True
    queue_remove_own: bool = True
    queue_remove_any: bool = False
    queue_reorder: bool = False
    playback_play_pause: bool = False
    playback_skip: bool = False
    playback_seek: bool = False
    volume_control: bool = False

    def to_dict(self) -> dict[str, bool]:
        return {k: bool(getattr(self, k)) for k in PERMISSION_KEYS}

    @classmethod
    def from_partial(cls, data: dict[str, Any] | None) -> SessionPermissions:
        return cls().merged_with(data)

    def merged_with(self, patch: dict[str, Any] | None) -> SessionPermissions:
        values = self.to_dict()
        if isinstance(patch, dict):
            for k in PERMISSION_KEYS:
                if k in patch and patch[k] is not None:
                    values[k] = bool(patch[k])
        return SessionPermissions(**values)


@dataclass
class SessionConfig:
    app_kind: str = "music_hub"
    playback_mode: str = "host_speaker"
    queue_mode: str = "round_robin"
    max_participants: int = 12
    knock_to_join: bool = False
    vote_to_skip_threshold: float = 0.5
    guest_rate_limit_per_min: int = 6
    idle_ttl_minutes: int = 120
    permissions: SessionPermissions = field(default_factory=SessionPermissions)

    def __post_init__(self) -> None:
        self.app_kind = self.app_kind if self.app_kind in VALID_APP_KINDS else "music_hub"
        self.playback_mode = self.playback_mode if self.playback_mode in VALID_PLAYBACK_MODES else "host_speaker"
        self.queue_mode = self.queue_mode if self.queue_mode in VALID_QUEUE_MODES else "round_robin"
        self.max_participants = max(2, min(50, int(self.max_participants)))
        self.knock_to_join = bool(self.knock_to_join)
        self.vote_to_skip_threshold = max(0.1, min(1.0, float(self.vote_to_skip_threshold)))
        self.guest_rate_limit_per_min = max(1, min(120, int(self.guest_rate_limit_per_min)))
        self.idle_ttl_minutes = max(1, min(1440, int(self.idle_ttl_minutes)))

    def to_dict(self) -> dict[str, Any]:
        return {
            "app_kind": self.app_kind,
            "playback_mode": self.playback_mode,
            "queue_mode": self.queue_mode,
            "max_participants": self.max_participants,
            "knock_to_join": self.knock_to_join,
            "vote_to_skip_threshold": self.vote_to_skip_threshold,
            "guest_rate_limit_per_min": self.guest_rate_limit_per_min,
            "idle_ttl_minutes": self.idle_ttl_minutes,
            "permissions": self.permissions.to_dict(),
        }

    def apply_partial(self, patch: dict[str, Any]) -> None:
        enum_rules = (
            ("app_kind", VALID_APP_KINDS),
            ("playback_mode", VALID_PLAYBACK_MODES),
            ("queue_mode", VALID_QUEUE_MODES),
        )
        for key, allowed in enum_rules:
            if patch.get(key) is not None:
                val = str(patch[key])
                if val not in allowed:
                    raise SessionError(400, f"Invalid {key}: {val}")
                setattr(self, key, val)
        if patch.get("max_participants") is not None:
            self.max_participants = max(2, min(50, int(patch["max_participants"])))
        if patch.get("knock_to_join") is not None:
            self.knock_to_join = bool(patch["knock_to_join"])
        if patch.get("vote_to_skip_threshold") is not None:
            self.vote_to_skip_threshold = max(0.1, min(1.0, float(patch["vote_to_skip_threshold"])))
        if patch.get("guest_rate_limit_per_min") is not None:
            self.guest_rate_limit_per_min = max(1, min(120, int(patch["guest_rate_limit_per_min"])))
        if patch.get("idle_ttl_minutes") is not None:
            self.idle_ttl_minutes = max(1, min(1440, int(patch["idle_ttl_minutes"])))
        if isinstance(patch.get("permissions"), dict):
            self.permissions = self.permissions.merged_with(patch["permissions"])


@dataclass
class GuestParticipant:
    guest_id: str
    display_name: str
    token_hash: str
    status: str = "active"  # active | pending | kicked
    permission_overrides: dict[str, bool] = field(default_factory=dict)
    joined_at: float = field(default_factory=time.time)
    rate_timestamps: deque[float] = field(default_factory=deque)

    def public_dict(self) -> dict[str, Any]:
        return {
            "guestId": self.guest_id,
            "displayName": self.display_name,
            "status": self.status,
            "joinedAt": self.joined_at,
        }

    def host_dict(self, base_perms: SessionPermissions) -> dict[str, Any]:
        return {
            **self.public_dict(),
            "permissionOverrides": dict(self.permission_overrides),
            "effectivePermissions": base_perms.merged_with(self.permission_overrides).to_dict(),
        }


@dataclass
class SharedQueueItem:
    item_id: str
    title: str
    artist: str = ""
    uri: str = ""
    artwork: str = ""
    provider: str = ""
    duration_s: float = 0.0
    added_by_guest_id: str = ""
    added_by_name: str = ""
    added_at: float = field(default_factory=time.time)

    def to_dict(self) -> dict[str, Any]:
        return {
            "itemId": self.item_id,
            "title": self.title,
            "artist": self.artist,
            "uri": self.uri,
            "artwork": self.artwork,
            "provider": self.provider,
            "durationS": self.duration_s,
            "addedByGuestId": self.added_by_guest_id,
            "addedByName": self.added_by_name,
            "addedAt": self.added_at,
        }


@dataclass
class SharedSession:
    session_id: str
    share_token: str
    host_user_id: str
    host_display_name: str
    title: str
    config: SessionConfig
    password_salt: str = ""
    password_hash: str = ""
    active: bool = True
    guests: dict[str, GuestParticipant] = field(default_factory=dict)
    queue: list[SharedQueueItem] = field(default_factory=list)
    now_playing: SharedQueueItem | None = None
    is_playing: bool = False
    position_ms: int = 0
    volume: float = 0.8
    server_timestamp_ms: int = field(default_factory=now_ms)
    skip_votes: set[str] = field(default_factory=set)
    reactions: deque[dict[str, Any]] = field(default_factory=lambda: deque(maxlen=MAX_REACTIONS))
    created_at: float = field(default_factory=time.time)
    last_activity_at: float = field(default_factory=time.time)

    def password_required(self) -> bool:
        return bool(self.password_hash)

    def active_guests(self) -> list[GuestParticipant]:
        return [g for g in self.guests.values() if g.status == "active"]

    def pending_guests(self) -> list[GuestParticipant]:
        return [g for g in self.guests.values() if g.status == "pending"]

    def touch(self) -> None:
        self.last_activity_at = time.time()
        self.server_timestamp_ms = now_ms()

    def is_expired(self, now: float | None = None) -> bool:
        return ((now or time.time()) - self.last_activity_at) > (self.config.idle_ttl_minutes * 60)

    def preview_dict(self) -> dict[str, Any]:
        expired = (not self.active) or self.is_expired()
        return {
            "title": self.title,
            "appKind": self.config.app_kind,
            "playbackMode": self.config.playback_mode,
            "passwordRequired": self.password_required(),
            "knockToJoin": self.config.knock_to_join,
            "participantCount": len(self.active_guests()),
            "maxParticipants": self.config.max_participants,
            "active": not expired,
            "expired": expired,
        }

    def guest_state_dict(self, viewer: GuestParticipant | None = None) -> dict[str, Any]:
        active_list = self.active_guests()
        perms = (
            self.config.permissions
            if viewer is None
            else self.config.permissions.merged_with(viewer.permission_overrides)
        )
        return {
            "title": self.title,
            "appKind": self.config.app_kind,
            "playbackMode": self.config.playback_mode,
            "queueMode": self.config.queue_mode,
            "active": self.active,
            "isPlaying": self.is_playing,
            "positionMs": self.position_ms,
            "volume": self.volume,
            "serverTimestampMs": self.server_timestamp_ms,
            "nowPlaying": self.now_playing.to_dict() if self.now_playing else None,
            "queue": [i.to_dict() for i in self.queue] if perms.queue_view else [],
            "participants": [g.public_dict() for g in active_list],
            "participantCount": len(active_list),
            "maxParticipants": self.config.max_participants,
            "skipVotes": len(self.skip_votes),
            "skipVoteThreshold": self.config.vote_to_skip_threshold,
            "reactions": list(self.reactions),
            "permissions": perms.to_dict(),
        }

    def host_dict(self) -> dict[str, Any]:
        base = self.guest_state_dict()
        base.update(
            {
                "sessionId": self.session_id,
                "shareToken": self.share_token,
                "hostDisplayName": self.host_display_name,
                "passwordRequired": self.password_required(),
                "config": self.config.to_dict(),
                "participants": [g.host_dict(self.config.permissions) for g in self.active_guests()],
                "pendingGuests": [g.host_dict(self.config.permissions) for g in self.pending_guests()],
                "createdAt": self.created_at,
                "lastActivityAt": self.last_activity_at,
            }
        )
        return base


def round_robin_insert(queue: list[SharedQueueItem], item: SharedQueueItem) -> int:
    """Insert item at the end of its guest's next fair round without disturbing prior order."""
    guest_id = item.added_by_guest_id or "__host__"
    target_round = sum(1 for q in queue if (q.added_by_guest_id or "__host__") == guest_id)
    seen: dict[str, int] = {}
    for idx, existing in enumerate(queue):
        gid = existing.added_by_guest_id or "__host__"
        r = seen.get(gid, 0)
        seen[gid] = r + 1
        if r > target_round:
            queue.insert(idx, item)
            return idx
    queue.append(item)
    return len(queue) - 1
