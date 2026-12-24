# SPDX-License-Identifier: GPL-3.0-only
"""Unified Pydantic v2 models for Hybrid Multi-Protocol Handoff & Continuity."""

from __future__ import annotations

import time
from enum import StrEnum
from typing import Any

from pydantic import BaseModel, Field


class HandoffContentKind(StrEnum):
    """Supported content and session transfer types across protocols."""

    MUSIC_AUDIO = "music_audio"
    VIDEO_YOUTUBE = "video_youtube"
    CINEMA_VIDEO = "cinema_video"
    LIVE_TV = "live_tv"
    CAMERA_STREAM = "camera_stream"
    VIRTUAL_APP = "virtual_app"
    WEB_URL = "web_url"
    CLIPBOARD_TEXT = "clipboard_text"
    SHARED_FILE = "shared_file"
    SCREEN_MIRROR = "screen_mirror"
    VOICE_CALL = "voice_call"
    CONTINUITY_CAMERA = "continuity_camera"

    @property
    def requires_video(self) -> bool:
        return self in {
            HandoffContentKind.VIDEO_YOUTUBE,
            HandoffContentKind.CINEMA_VIDEO,
            HandoffContentKind.LIVE_TV,
            HandoffContentKind.CAMERA_STREAM,
            HandoffContentKind.SCREEN_MIRROR,
            HandoffContentKind.CONTINUITY_CAMERA,
        }

    @property
    def is_media(self) -> bool:
        return self in {
            HandoffContentKind.MUSIC_AUDIO,
            HandoffContentKind.VIDEO_YOUTUBE,
            HandoffContentKind.CINEMA_VIDEO,
            HandoffContentKind.LIVE_TV,
            HandoffContentKind.CAMERA_STREAM,
        }


class HandoffProtocol(StrEnum):
    """Transport protocols ordered by capability and native fidelity."""

    FASERF_PEER = "faserf_peer"
    SERVER_RELAY = "server_relay"
    GOOGLE_CAST = "google_cast"
    MATTER_CASTING = "matter_casting"
    AIRPLAY_2 = "airplay_2"
    DLNA_UPNP = "dlna_upnp"
    HOME_ASSISTANT = "home_assistant"


PROTOCOL_PRIORITY: dict[HandoffProtocol, int] = {
    HandoffProtocol.FASERF_PEER: 0,
    HandoffProtocol.SERVER_RELAY: 1,
    HandoffProtocol.GOOGLE_CAST: 2,
    HandoffProtocol.MATTER_CASTING: 3,
    HandoffProtocol.AIRPLAY_2: 4,
    HandoffProtocol.DLNA_UPNP: 5,
    HandoffProtocol.HOME_ASSISTANT: 6,
}


class TrustZone(StrEnum):
    """Network trust classification for receiver approval enforcement."""

    HOME_LAN = "home_lan"
    REMOTE_WAN = "remote_wan"


class TogetherMediaKind(StrEnum):
    """Media categories supported by Together Mode synchronized rooms."""

    MUSIC = "music"
    CINEMA = "cinema"
    YOUTUBE = "youtube"
    LIVE_TV = "live_tv"


class UniversalHandoffPayload(BaseModel):
    """Unified payload for handing off media, apps, files, calls, or web sessions."""

    kind: HandoffContentKind = HandoffContentKind.MUSIC_AUDIO
    title: str = Field(default="", max_length=256)
    artist: str = Field(default="", max_length=256)
    artwork_url: str = Field(default="", max_length=1024)
    item_id: str = Field(default="", max_length=256)
    video_id: str = Field(default="", max_length=128)
    stream_url: str = Field(default="", max_length=2048)
    mime_type: str = Field(default="", max_length=128)
    position_ms: int = Field(default=0, ge=0)
    duration_ms: int = Field(default=0, ge=0)
    is_playing: bool = True
    is_live: bool = False
    audio_stream_index: int | None = None
    subtitle_stream_index: int | None = None
    virtual_app_id: str = Field(default="", max_length=128)
    virtual_app_route: str = Field(default="", max_length=512)
    virtual_app_state_json: str = Field(default="", max_length=16384)
    web_url: str = Field(default="", max_length=2048)
    clipboard_text: str = Field(default="", max_length=16384)
    file_name: str = Field(default="", max_length=256)
    file_mime_type: str = Field(default="", max_length=128)
    file_transfer_url: str = Field(default="", max_length=2048)
    call_id: str = Field(default="", max_length=128)
    continuity_mode: str = Field(default="", max_length=64)
    together_room_id: str = Field(default="", max_length=32)
    pause_source_on_success: bool = True
    metadata: dict[str, Any] = Field(default_factory=dict)


class HandoffTargetRoute(BaseModel):
    """Single protocol endpoint belonging to a physical device."""

    target_id: str
    protocol: HandoffProtocol
    host: str = ""
    port: int | None = None
    entity_id: str = ""
    supports_video: bool = True
    supports_audio: bool = True
    supports_virtual_app: bool = False
    supports_multi_room: bool = False
    online: bool = True
    requires_pairing: bool = False
    extra: dict[str, Any] = Field(default_factory=dict)


class HandoffTargetInfo(BaseModel):
    """Flat representation of a discovered handoff target prior to deduplication."""

    target_id: str
    name: str
    protocol: HandoffProtocol
    device_type: str = "speaker"
    model: str = ""
    room: str = ""
    host: str = ""
    port: int | None = None
    entity_id: str = ""
    supports_video: bool = True
    supports_audio: bool = True
    supports_virtual_app: bool = False
    supports_multi_room: bool = False
    online: bool = True
    requires_pairing: bool = False
    active_app: str = ""
    active_state: str = "idle"
    capabilities: list[str] = Field(default_factory=list)
    extra: dict[str, Any] = Field(default_factory=dict)


class HandoffDeviceGroup(BaseModel):
    """Deduplicated physical device bundling all available protocol routes."""

    device_key: str
    name: str
    device_type: str = "speaker"
    model: str = ""
    room: str = ""
    host: str = ""
    online: bool = True
    active_app: str = ""
    active_state: str = "idle"
    preferred_protocol: HandoffProtocol
    preferred_target_id: str
    supports_video: bool = True
    supports_audio: bool = True
    supports_virtual_app: bool = False
    supports_multi_room: bool = False
    routes: list[HandoffTargetRoute] = Field(default_factory=list)


class HandoffDispatchRequest(BaseModel):
    """Single-target or multi-room handoff dispatch request."""

    target_id: str = Field(default="", max_length=128)
    target_device: str = Field(default="", max_length=128)
    target_ids: list[str] = Field(default_factory=list)
    source_device: str = Field(default="", max_length=128)
    forced_protocol: HandoffProtocol | None = None
    payload: UniversalHandoffPayload | None = None
    room_id: str = Field(default="", max_length=64)
    create_pass_qr: bool = False
    client_ip: str = Field(default="", max_length=64)
    kids_mode: bool = False
    # Legacy flat convenience fields accepted from older clients / HA services
    kind: HandoffContentKind | None = None
    title: str = Field(default="", max_length=256)
    artist: str = Field(default="", max_length=256)
    artwork_url: str = Field(default="", max_length=1024)
    track: dict[str, Any] | None = None
    track_id: str = Field(default="", max_length=256)
    item_id: str = Field(default="", max_length=256)
    video_id: str = Field(default="", max_length=128)
    stream_url: str = Field(default="", max_length=2048)
    duration_ms: int | None = None
    position_ms: int | None = None
    is_playing: bool | None = None
    audio_stream_index: int | None = None
    subtitle_stream_index: int | None = None
    virtual_app_id: str = Field(default="", max_length=128)
    virtual_app_route: str = Field(default="", max_length=512)
    virtual_app_state_json: str = Field(default="", max_length=16384)
    web_url: str = Field(default="", max_length=2048)
    clipboard_text: str = Field(default="", max_length=16384)
    together_room_id: str = Field(default="", max_length=32)
    pause_source_on_success: bool = True

    def resolved_targets(self) -> list[str]:
        out: list[str] = []
        for candidate in [*self.target_ids, self.target_id, self.target_device]:
            cleaned = candidate.strip()
            if cleaned and cleaned not in out:
                out.append(cleaned)
        return out

    def resolved_payload(self, snapshot: dict[str, Any] | None = None) -> UniversalHandoffPayload:
        if self.payload is not None:
            return self.payload
        snap = snapshot or {}
        track = self.track if isinstance(self.track, dict) else (snap.get("track") if isinstance(snap.get("track"), dict) else {})
        item_id = (self.item_id or self.track_id or str(track.get("id") or "")).strip()
        title = (self.title or str(track.get("title") or "")).strip()
        artist = (self.artist or str(track.get("artist") or "")).strip()
        artwork = (self.artwork_url or str(track.get("artwork_url") or "")).strip()
        duration = self.duration_ms if self.duration_ms is not None else int(track.get("duration_ms") or 0)
        position = self.position_ms if self.position_ms is not None else int(snap.get("position_ms") or 0)
        is_playing = self.is_playing if self.is_playing is not None else (snap.get("state") == "playing")
        kind = self.kind
        if kind is None:
            if self.video_id:
                kind = HandoffContentKind.VIDEO_YOUTUBE
            elif self.virtual_app_id:
                kind = HandoffContentKind.VIRTUAL_APP
            elif self.clipboard_text:
                kind = HandoffContentKind.CLIPBOARD_TEXT
            elif self.web_url:
                kind = HandoffContentKind.WEB_URL
            else:
                kind = HandoffContentKind.MUSIC_AUDIO
        return UniversalHandoffPayload(
            kind=kind,
            title=title,
            artist=artist,
            artwork_url=artwork,
            item_id=item_id,
            video_id=self.video_id.strip(),
            stream_url=self.stream_url.strip(),
            position_ms=max(0, int(position)),
            duration_ms=max(0, int(duration)),
            is_playing=bool(is_playing),
            audio_stream_index=self.audio_stream_index,
            subtitle_stream_index=self.subtitle_stream_index,
            virtual_app_id=self.virtual_app_id.strip(),
            virtual_app_route=self.virtual_app_route.strip(),
            virtual_app_state_json=self.virtual_app_state_json,
            web_url=self.web_url.strip(),
            clipboard_text=self.clipboard_text,
            together_room_id=self.together_room_id.strip().upper(),
            pause_source_on_success=self.pause_source_on_success,
        )


class HandoffApprovalDecision(BaseModel):
    """Explicit receiver approval or rejection for remote/untrusted handoffs."""

    device_id: str = Field(default="", max_length=128)
    reason: str = Field(default="", max_length=256)
    remember_device: bool = False


class PullRequest(BaseModel):
    """Pull-to-Here request asking the active source device to transfer out."""

    requester_device_id: str = Field(min_length=1, max_length=128)
    requester_device_name: str = Field(default="", max_length=128)
    source_device_id: str = Field(default="", max_length=128)
    room: str = Field(default="", max_length=64)


class HandoffControlRequest(BaseModel):
    """Uniform playback control routed to the active protocol adapter."""

    target_id: str = Field(min_length=1, max_length=128)
    action: str = Field(min_length=1, max_length=32)  # play|pause|seek|stop|volume|status
    protocol: HandoffProtocol | None = None
    position_ms: int | None = Field(default=None, ge=0)
    volume: float | None = Field(default=None, ge=0.0, le=1.0)


class ProximityEvent(BaseModel):
    """Room presence transition reported by Home Assistant, BLE, or Wi-Fi trackers."""

    user_id: str = Field(default="owner", max_length=128)
    room: str = Field(min_length=1, max_length=128)
    source: str = Field(default="home_assistant", max_length=64)
    confidence: float = Field(default=1.0, ge=0.0, le=1.0)
    tracker_entity: str = Field(default="", max_length=128)
    ts_ms: int = Field(default_factory=lambda: int(time.time() * 1000))


class RoomAutoHandoffRule(BaseModel):
    """Per-room proximity handoff rule controlling suggestion vs auto-switch."""

    room: str = Field(min_length=1, max_length=128)
    primary_target_id: str = Field(min_length=1, max_length=128)
    auto_switch: bool = False
    enabled: bool = True
    min_confidence: float = Field(default=0.7, ge=0.0, le=1.0)
    cooldown_seconds: int = Field(default=60, ge=5, le=3600)


class LiveActivityRecord(BaseModel):
    """Cross-device live activity banner (media, timer, delivery, call, charging)."""

    activity_id: str = Field(min_length=1, max_length=128)
    kind: str = Field(default="media", max_length=64)
    title: str = Field(default="", max_length=256)
    subtitle: str = Field(default="", max_length=256)
    source_device_id: str = Field(default="", max_length=128)
    progress: float | None = Field(default=None, ge=0.0, le=1.0)
    eta_seconds: int | None = Field(default=None, ge=0)
    state: str = Field(default="active", max_length=32)
    action_route: str = Field(default="", max_length=512)
    metadata: dict[str, Any] = Field(default_factory=dict)
    updated_ts_ms: int = Field(default_factory=lambda: int(time.time() * 1000))


class ClipboardEntry(BaseModel):
    """Universal Clipboard 2.0 entry stored in the bounded ring buffer."""

    entry_id: str
    kind: str = "text"  # text|url|snippet|image_meta
    content: str = ""
    preview: str = ""
    source_device_id: str = ""
    mime_type: str = "text/plain"
    is_sensitive: bool = False
    metadata: dict[str, Any] = Field(default_factory=dict)
    created_ts_ms: int = Field(default_factory=lambda: int(time.time() * 1000))


class TogetherCreateRequest(BaseModel):
    """Create a synchronized Together Mode room."""

    name: str = Field(default="Listening Room", max_length=128)
    queue_mode: str = Field(default="open_guest", max_length=32)
    media_kind: TogetherMediaKind = TogetherMediaKind.MUSIC
    item_id: str = Field(default="", max_length=256)


class TogetherSyncRequest(BaseModel):
    """Clock-drift-aware playback synchronization payload for Together Mode."""

    room_id: str = Field(min_length=1, max_length=32)
    track_id: str = Field(default="", max_length=256)
    position_sec: float = Field(default=0.0, ge=0.0)
    playing: bool = False
    media_kind: TogetherMediaKind | None = None
    client_ts_ms: int | None = None


class TogetherReactRequest(BaseModel):
    """Lightweight emoji reaction inside a Together Mode room."""

    room_id: str = Field(min_length=1, max_length=32)
    emoji: str = Field(min_length=1, max_length=16)


class AirPlayPairRequest(BaseModel):
    """AirPlay/RAOP HAP pairing trigger or PIN submission."""

    device_id: str = Field(min_length=1, max_length=128)
    pin: str = Field(default="", max_length=16)
    protocol: str = Field(default="airplay", max_length=32)


class MatterPairRequest(BaseModel):
    """Matter Casting UDC commissioning trigger."""

    device_id: str = Field(min_length=1, max_length=128)
    setup_code: str = Field(default="", max_length=64)
    account_id: str = Field(default="", max_length=128)
