# SPDX-License-Identifier: GPL-3.0-only
"""Replay Year-in-Review stats summary, Ask Music AI chat/playlist, and AI DJ TTS commentary."""

from __future__ import annotations

import base64
import json
import logging
import os
from collections import Counter
from datetime import datetime, timezone
from typing import Any

import httpx

_LOGGER = logging.getLogger("media_hub.music_ai_pro")


def build_replay_summary(events: list[dict[str, Any]], *, year: int | None = None) -> dict[str, Any]:
    """Compute Apple/Spotify-style Replay / Year-in-Review statistics from listening events."""
    target_year = int(year) if year else datetime.now(tz=timezone.utc).year
    filtered: list[dict[str, Any]] = []
    for ev in events:
        if not isinstance(ev, dict):
            continue
        ts = float(ev.get("played_at") or 0.0)
        if ts <= 0:
            continue
        dt = datetime.fromtimestamp(ts, tz=timezone.utc)
        if dt.year == target_year:
            filtered.append({**ev, "_dt": dt})

    track_counts: Counter[str] = Counter()
    artist_counts: Counter[str] = Counter()
    album_counts: Counter[str] = Counter()
    month_counts: Counter[int] = Counter()
    hour_counts: Counter[int] = Counter()
    active_days: set[str] = set()
    track_meta: dict[str, dict[str, Any]] = {}
    total_sec = 0.0

    for ev in filtered:
        tid = str(ev.get("track_id") or f"{ev.get('artist', '')}:{ev.get('title', '')}")
        artist = str(ev.get("artist") or "Unknown")
        album = str(ev.get("album") or "")
        dt: datetime = ev["_dt"]
        track_counts[tid] += 1
        artist_counts[artist] += 1
        if album:
            album_counts[album] += 1
        month_counts[dt.month] += 1
        hour_counts[dt.hour] += 1
        active_days.add(dt.strftime("%Y-%m-%d"))
        total_sec += max(0.0, float(ev.get("listened_sec") or 0.0))
        track_meta.setdefault(
            tid,
            {
                "id": tid,
                "title": str(ev.get("title") or ""),
                "artist": artist,
                "album": album,
                "artwork": str(ev.get("artwork") or ""),
            },
        )

    peak_hour = hour_counts.most_common(1)[0][0] if hour_counts else 20
    sorted_days = sorted(active_days)
    longest_streak = 0
    cur_streak = 0
    prev_ord: int | None = None
    for day_str in sorted_days:
        cur_ord = datetime.strptime(day_str, "%Y-%m-%d").toordinal()
        if prev_ord is not None and cur_ord == prev_ord + 1:
            cur_streak += 1
        else:
            cur_streak = 1
        longest_streak = max(longest_streak, cur_streak)
        prev_ord = cur_ord

    top_tracks = [{**track_meta[tid], "plays": c} for tid, c in track_counts.most_common(10)]
    top_artists = [{"artist": a, "plays": c} for a, c in artist_counts.most_common(10)]
    top_albums = [{"album": alb, "plays": c} for alb, c in album_counts.most_common(10)]
    monthly = [{"month": m, "plays": int(month_counts.get(m, 0))} for m in range(1, 13)]

    return {
        "year": target_year,
        "play_count": len(filtered),
        "total_seconds": round(total_sec, 1),
        "total_minutes": round(total_sec / 60.0, 1),
        "total_hours": round(total_sec / 3600.0, 2),
        "unique_tracks": len(track_counts),
        "unique_artists": len(artist_counts),
        "active_days": len(active_days),
        "longest_streak_days": longest_streak,
        "peak_hour_utc": peak_hour,
        "top_tracks": top_tracks,
        "top_artists": top_artists,
        "top_albums": top_albums,
        "monthly_plays": monthly,
        "highlights": [
            f"Listened to {round(total_sec / 60.0, 1)} minutes across {len(track_counts)} unique tracks in {target_year}.",
            f"Top artist: {top_artists[0]['artist']} ({top_artists[0]['plays']} plays)." if top_artists else "Start playing tracks to build your Replay.",
        ],
    }


async def run_ask_music(
    prompt: str,
    *,
    current_track: dict[str, Any] | None = None,
    lyrics_lines: list[str] | None = None,
    top_tracks: list[dict[str, Any]] | None = None,
    create_playlist: bool = False,
    omniroute_url: str = "",
    api_key: str = "",
    model: str = "auto/fast",
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any]:
    """Answer lyric/music questions or curate an Ask Music playlist via OmniRoute with offline fallback."""
    clean_prompt = prompt.strip()
    track = current_track if isinstance(current_track, dict) else {}
    seeds = [t for t in (top_tracks or []) if isinstance(t, dict)][:12]
    base_url = (omniroute_url or os.getenv("OMNIROUTE_URL", "")).strip().rstrip("/")
    eff_key = (api_key or os.getenv("OMNIROUTE_API_KEY", "")).strip()

    if base_url and clean_prompt:
        endpoint = base_url if base_url.endswith("/chat/completions") else f"{base_url}/chat/completions"
        headers = {"Content-Type": "application/json"}
        if eff_key:
            headers["Authorization"] = f"Bearer {eff_key}"
        sys_msg = (
            "You are Ask Music, a concise music & lyrics assistant. Return JSON with keys: "
            "answer (string), playlist_title (string), suggested_tracks (list of {title, artist, reason})."
        )
        user_ctx = json.dumps(
            {
                "prompt": clean_prompt,
                "current_track": track,
                "lyrics_sample": (lyrics_lines or [])[:12],
                "top_tracks": seeds[:6],
                "create_playlist": create_playlist,
            },
            ensure_ascii=False,
        )
        owns = client is None
        http = client or httpx.AsyncClient(timeout=12.0)
        try:
            resp = await http.post(
                endpoint,
                headers=headers,
                json={
                    "model": model or os.getenv("OMNIROUTE_MODEL", "auto/fast"),
                    "temperature": 0.4,
                    "messages": [
                        {"role": "system", "content": sys_msg},
                        {"role": "user", "content": user_ctx},
                    ],
                },
            )
            resp.raise_for_status()
            data = resp.json()
            raw = str((((data or {}).get("choices") or [{}])[0].get("message") or {}).get("content") or "").strip()
            if raw.startswith("```"):
                raw = raw.strip("`").lstrip("json").strip()
            parsed = json.loads(raw)
            if isinstance(parsed, dict) and parsed.get("answer"):
                return {
                    "ok": True,
                    "provider": "omniroute",
                    "fallback": False,
                    "answer": str(parsed["answer"]),
                    "playlist_title": str(parsed.get("playlist_title") or ""),
                    "suggested_tracks": list(parsed.get("suggested_tracks") or []),
                }
        except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError) as exc:
            _LOGGER.debug("Ask Music falling back offline: %s", exc)
        finally:
            if owns:
                await http.aclose()

    t_title = str(track.get("title") or "").strip()
    t_artist = str(track.get("artist") or "").strip()
    if t_title and ("lyric" in clean_prompt.lower() or "mean" in clean_prompt.lower() or lyrics_lines):
        snippet = " / ".join((lyrics_lines or [])[:2])
        answer = (
            f"'{t_title}' by {t_artist or 'this artist'} centers around themes reflected in: {snippet}."
            if snippet
            else f"'{t_title}' by {t_artist or 'this artist'} is queued in Ask Music; connect OmniRoute for deep lyric analysis."
        )
    else:
        answer = f"Built an Ask Music mix tailored to '{clean_prompt}' using your recent favorites."
    suggested = [
        {"title": str(s.get("title") or ""), "artist": str(s.get("artist") or ""), "reason": "Matched from your library"}
        for s in seeds[:6]
        if s.get("title")
    ]
    return {
        "ok": True,
        "provider": "offline_fallback",
        "fallback": True,
        "answer": answer,
        "playlist_title": f"Ask Music: {clean_prompt[:40]}" if (create_playlist or suggested) else "",
        "suggested_tracks": suggested,
    }


async def generate_ai_dj_commentary(
    *,
    current_track: dict[str, Any] | None = None,
    next_track: dict[str, Any] | None = None,
    mood: str = "upbeat",
    persona: str = "warm_radio_host",
    voice: str = "alloy",
    include_tts: bool = True,
    omniroute_url: str = "",
    api_key: str = "",
    model: str = "auto/fast",
    tts_url: str = "",
    tts_api_key: str = "",
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any]:
    """Generate short AI DJ banter and optional TTS audio clip via configured OmniRoute/TTS env."""
    cur = current_track if isinstance(current_track, dict) else {}
    nxt = next_track if isinstance(next_track, dict) else {}
    cur_label = f"{cur.get('title', 'that last track')} by {cur.get('artist', 'the artist')}".strip()
    nxt_label = f"{nxt.get('title', 'our next pick')} by {nxt.get('artist', 'an artist you love')}".strip()

    script = f"Keeping the {mood} energy rolling after {cur_label} — coming up next is {nxt_label}."
    script_provider = "offline_template"

    base_url = (omniroute_url or os.getenv("OMNIROUTE_URL", "")).strip().rstrip("/")
    eff_key = (api_key or os.getenv("OMNIROUTE_API_KEY", "")).strip()
    owns = client is None
    http = client or httpx.AsyncClient(timeout=12.0)
    try:
        if base_url:
            endpoint = base_url if base_url.endswith("/chat/completions") else f"{base_url}/chat/completions"
            headers = {"Content-Type": "application/json"}
            if eff_key:
                headers["Authorization"] = f"Bearer {eff_key}"
            try:
                resp = await http.post(
                    endpoint,
                    headers=headers,
                    json={
                        "model": model or os.getenv("OMNIROUTE_MODEL", "auto/fast"),
                        "temperature": 0.7,
                        "messages": [
                            {
                                "role": "system",
                                "content": f"You are an AI radio DJ ({persona}). Write 1-2 punchy spoken sentences (<= 35 words) transitioning tracks.",
                            },
                            {
                                "role": "user",
                                "content": f"Mood: {mood}. Previous track: {cur_label}. Next track: {nxt_label}.",
                            },
                        ],
                    },
                )
                resp.raise_for_status()
                raw = str((((resp.json() or {}).get("choices") or [{}])[0].get("message") or {}).get("content") or "").strip()
                if raw:
                    script = raw[:300]
                    script_provider = "omniroute"
            except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError) as exc:
                _LOGGER.debug("AI DJ script LLM fallback: %s", exc)

        eff_tts_url = (tts_url or os.getenv("AI_DJ_TTS_URL") or os.getenv("TTS_ENDPOINT_URL") or "").strip()
        eff_tts_key = (tts_api_key or os.getenv("AI_DJ_TTS_API_KEY") or eff_key).strip()
        audio_b64 = ""
        audio_mime = ""
        tts_available = False
        if include_tts and eff_tts_url:
            t_headers = {"Content-Type": "application/json"}
            if eff_tts_key:
                t_headers["Authorization"] = f"Bearer {eff_tts_key}"
            try:
                t_resp = await http.post(
                    eff_tts_url,
                    headers=t_headers,
                    json={"model": os.getenv("AI_DJ_TTS_MODEL", "tts-1"), "voice": voice, "input": script},
                )
                t_resp.raise_for_status()
                if t_resp.content:
                    audio_b64 = base64.b64encode(t_resp.content).decode("ascii")
                    audio_mime = t_resp.headers.get("content-type", "audio/mpeg").split(";")[0].strip()
                    tts_available = True
            except (httpx.HTTPError, ValueError) as exc:
                _LOGGER.debug("AI DJ TTS synthesis unavailable: %s", exc)

        return {
            "ok": True,
            "script": script,
            "script_provider": script_provider,
            "mood": mood,
            "persona": persona,
            "voice": voice,
            "tts_available": tts_available,
            "audio_mime": audio_mime,
            "audio_base64": audio_b64,
        }
    finally:
        if owns:
            await http.aclose()
