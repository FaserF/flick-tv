# SPDX-License-Identifier: GPL-3.0-only
"""Unified scrobbling engine for Last.fm (with offline retry queue), ListenBrainz, Maloja & HA."""

from __future__ import annotations

import hashlib
import json
import logging
import os
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import httpx

_LOGGER = logging.getLogger("media_hub.scrobbler")

SCROBBLE_TARGETS = ("lastfm", "listenbrainz", "maloja", "home_assistant")
LASTFM_API_URL = "https://ws.audioscrobbler.com/2.0/"
LISTENBRAINZ_SUBMIT_URL = "https://api.listenbrainz.org/1/submit-listens"
LISTENBRAINZ_SUBMIT_URL = "https://api.listenbrainz.org/1/submit-listens"


@dataclass(slots=True)
class ScrobbleTrack:
    title: str
    artist: str
    album: str = ""
    duration_sec: int = 0
    started_at: int = 0


def should_scrobble(listened_sec: float, duration_sec: float) -> bool:
    """Standard scrobble threshold: >= 30s track played for >= 50% or >= 4 minutes."""
    if duration_sec < 30:
        return False
    return listened_sec >= min(240.0, duration_sec * 0.5)


def sign_lastfm_params(params: dict[str, str], api_secret: str) -> str:
    """Compute Last.fm MD5 api_sig over sorted key/value pairs concatenated with api_secret."""
    payload = "".join(f"{k}{params[k]}" for k in sorted(params) if k not in ("format", "callback"))
    return hashlib.md5((payload + api_secret).encode("utf-8"), usedforsecurity=False).hexdigest()


def build_listenbrainz_payload(track: ScrobbleTrack) -> dict[str, Any]:
    ts = track.started_at or int(time.time())
    return {
        "listen_type": "single",
        "payload": [
            {
                "listened_at": ts,
                "track_metadata": {
                    "artist_name": track.artist,
                    "track_name": track.title,
                    "release_name": track.album,
                    "additional_info": {"duration": track.duration_sec} if track.duration_sec > 0 else {},
                },
            }
        ],
    }


def build_maloja_payload(track: ScrobbleTrack, api_key: str) -> dict[str, Any]:
    return {
        "key": api_key,
        "artist": track.artist,
        "title": track.title,
        "album": track.album,
        "time": track.started_at or int(time.time()),
        "duration": track.duration_sec,
    }


class ScrobbleQueue:
    """Persistent offline retry queue for failed Last.fm / ListenBrainz scrobbles."""

    def __init__(self, data_dir: Path | None = None, *, max_entries: int = 500) -> None:
        base = data_dir or Path(os.getenv("DATA_DIR", "/data"))
        self.path = base / "scrobble_queue.json"
        self.max_entries = max_entries
        self._items: list[dict[str, Any]] = self._load()

    def _load(self) -> list[dict[str, Any]]:
        if not self.path.is_file():
            return []
        try:
            raw = json.loads(self.path.read_text(encoding="utf-8"))
            if isinstance(raw, list):
                return [x for x in raw if isinstance(x, dict)][-self.max_entries :]
        except (OSError, ValueError) as exc:
            _LOGGER.warning("Could not load scrobble_queue.json: %s", exc)
        return []

    def _save(self) -> None:
        try:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            tmp = self.path.with_suffix(".tmp")
            tmp.write_text(json.dumps(self._items, ensure_ascii=False), encoding="utf-8")
            os.replace(tmp, self.path)
        except OSError as exc:
            _LOGGER.warning("Could not save scrobble_queue.json: %s", exc)

    def enqueue(self, track: ScrobbleTrack, *, target: str = "lastfm") -> None:
        self._items.append(
            {
                "target": target if target in SCROBBLE_TARGETS else "lastfm",
                "title": track.title,
                "artist": track.artist,
                "album": track.album,
                "duration_sec": track.duration_sec,
                "started_at": track.started_at or int(time.time()),
            }
        )
        if len(self._items) > self.max_entries:
            del self._items[: -self.max_entries]
        self._save()

    @property
    def pending_count(self) -> int:
        return len(self._items)

    def pending_count_for(self, target: str) -> int:
        return sum(1 for it in self._items if str(it.get("target") or "lastfm") == target)

    def pending(self, target: str | None = None) -> list[dict[str, Any]]:
        if not target:
            return list(self._items)
        return [it for it in self._items if str(it.get("target") or "lastfm") == target]

    def clear_all(self) -> None:
        self._items.clear()
        self._save()

    async def flush_lastfm(
        self,
        *,
        api_key: str,
        api_secret: str,
        session_key: str,
        client: httpx.AsyncClient | None = None,
    ) -> int:
        if not self._items or not api_key or not api_secret or not session_key:
            return 0
        flushed = 0
        remaining: list[dict[str, Any]] = []
        owns = client is None
        http = client or httpx.AsyncClient(timeout=8.0)
        try:
            for item in self._items:
                if str(item.get("target") or "lastfm") != "lastfm":
                    remaining.append(item)
                    continue
                ok = await submit_lastfm_scrobble(
                    ScrobbleTrack(
                        title=str(item.get("title") or ""),
                        artist=str(item.get("artist") or ""),
                        album=str(item.get("album") or ""),
                        duration_sec=int(item.get("duration_sec") or 0),
                        started_at=int(item.get("started_at") or int(time.time())),
                    ),
                    api_key=api_key,
                    api_secret=api_secret,
                    session_key=session_key,
                    client=http,
                )
                if ok:
                    flushed += 1
                else:
                    remaining.append(item)
        finally:
            if owns:
                await http.aclose()
        self._items = remaining
        self._save()
        return flushed

    async def flush_listenbrainz(
        self,
        *,
        token: str,
        api_url: str = LISTENBRAINZ_SUBMIT_URL,
        client: httpx.AsyncClient | None = None,
    ) -> int:
        """Flush all offline-queued ListenBrainz listens using batch import with per-item fallback."""
        if not self._items or not token.strip():
            return 0
        lb_items = [it for it in self._items if str(it.get("target") or "lastfm") == "listenbrainz"]
        other_items = [it for it in self._items if str(it.get("target") or "lastfm") != "listenbrainz"]
        if not lb_items:
            return 0
        tracks = [
            ScrobbleTrack(
                title=str(it.get("title") or ""),
                artist=str(it.get("artist") or ""),
                album=str(it.get("album") or ""),
                duration_sec=int(it.get("duration_sec") or 0),
                started_at=int(it.get("started_at") or int(time.time())),
            )
            for it in lb_items
        ]
        owns = client is None
        http = client or httpx.AsyncClient(timeout=8.0)
        flushed = 0
        remaining_lb: list[dict[str, Any]] = []
        try:
            if await submit_listenbrainz_batch(tracks, token=token, api_url=api_url, client=http):
                flushed = len(lb_items)
            else:
                for item, tr in zip(lb_items, tracks, strict=True):
                    if await submit_listenbrainz_listen(tr, token=token, api_url=api_url, client=http):
                        flushed += 1
                    else:
                        remaining_lb.append(item)
        finally:
            if owns:
                await http.aclose()
        self._items = [*other_items, *remaining_lb]
        self._save()
        return flushed


async def submit_lastfm_now_playing(
    track: ScrobbleTrack,
    *,
    api_key: str,
    api_secret: str,
    session_key: str,
    client: httpx.AsyncClient | None = None,
) -> bool:
    if not api_key or not api_secret or not session_key:
        return False
    params = {
        "method": "track.updateNowPlaying",
        "api_key": api_key,
        "sk": session_key,
        "artist": track.artist,
        "track": track.title,
    }
    if track.album:
        params["album"] = track.album
    if track.duration_sec > 0:
        params["duration"] = str(track.duration_sec)
    params["api_sig"] = sign_lastfm_params(params, api_secret)
    params["format"] = "json"
    return await _post_lastfm(params, client=client)


async def submit_lastfm_scrobble(
    track: ScrobbleTrack,
    *,
    api_key: str,
    api_secret: str,
    session_key: str,
    client: httpx.AsyncClient | None = None,
) -> bool:
    if not api_key or not api_secret or not session_key:
        return False
    params = {
        "method": "track.scrobble",
        "api_key": api_key,
        "sk": session_key,
        "artist": track.artist,
        "track": track.title,
        "timestamp": str(track.started_at or int(time.time())),
    }
    if track.album:
        params["album"] = track.album
    if track.duration_sec > 0:
        params["duration"] = str(track.duration_sec)
    params["api_sig"] = sign_lastfm_params(params, api_secret)
    params["format"] = "json"
    return await _post_lastfm(params, client=client)


async def _post_lastfm(params: dict[str, str], *, client: httpx.AsyncClient | None = None) -> bool:
    owns = client is None
    http = client or httpx.AsyncClient(timeout=8.0)
    try:
        resp = await http.post(LASTFM_API_URL, data=params)
        resp.raise_for_status()
        body = resp.json()
        if isinstance(body, dict) and body.get("error"):
            _LOGGER.warning("Last.fm API error %s: %s", body.get("error"), body.get("message"))
            return False
        return True
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("Last.fm request failed: %s", exc)
        return False
    finally:
        if owns:
            await http.aclose()


async def submit_listenbrainz_now_playing(
    track: ScrobbleTrack,
    *,
    token: str,
    api_url: str = LISTENBRAINZ_SUBMIT_URL,
    client: httpx.AsyncClient | None = None,
) -> bool:
    """Submit a ``playing_now`` notification to ListenBrainz."""
    if not token.strip():
        return False
    payload = {
        "listen_type": "playing_now",
        "payload": [
            {
                "track_metadata": {
                    "artist_name": track.artist,
                    "track_name": track.title,
                    "release_name": track.album,
                    "additional_info": {"duration": track.duration_sec} if track.duration_sec > 0 else {},
                }
            }
        ],
    }
    return await _post_listenbrainz(payload, token=token, api_url=api_url, client=client)


async def submit_listenbrainz_listen(
    track: ScrobbleTrack,
    *,
    token: str,
    api_url: str = LISTENBRAINZ_SUBMIT_URL,
    client: httpx.AsyncClient | None = None,
) -> bool:
    """Submit a completed listen scrobble to ListenBrainz."""
    if not token.strip():
        return False
    payload = build_listenbrainz_payload(track)
    return await _post_listenbrainz(payload, token=token, api_url=api_url, client=client)


submit_listenbrainz_scrobble = submit_listenbrainz_listen


async def submit_listenbrainz_batch(
    tracks: list[ScrobbleTrack],
    *,
    token: str,
    api_url: str = LISTENBRAINZ_SUBMIT_URL,
    client: httpx.AsyncClient | None = None,
) -> bool:
    """Submit a batch of offline-queued listens to ListenBrainz using listen_type='import'."""
    if not token.strip() or not tracks:
        return False
    payload = {
        "listen_type": "import",
        "payload": [build_listenbrainz_payload(tr)["payload"][0] for tr in tracks],
    }
    return await _post_listenbrainz(payload, token=token, api_url=api_url, client=client)


async def _post_listenbrainz(
    payload: dict[str, Any],
    *,
    token: str,
    api_url: str = LISTENBRAINZ_SUBMIT_URL,
    client: httpx.AsyncClient | None = None,
) -> bool:
    owns = client is None
    http = client or httpx.AsyncClient(timeout=8.0)
    try:
        resp = await http.post(
            api_url,
            headers={"Authorization": f"Token {token.strip()}", "Content-Type": "application/json"},
            json=payload,
        )
        resp.raise_for_status()
        return True
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("ListenBrainz request failed: %s", exc)
        return False
    finally:
        if owns:
            await http.aclose()
