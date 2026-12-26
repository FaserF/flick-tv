# SPDX-License-Identifier: GPL-3.0-only
"""Music 1:1 parity REST endpoints: samples feed, dynamic radio tuner, video counterpart, related/credits."""

from __future__ import annotations

import logging
from typing import Any

from fastapi import APIRouter, Depends, Query

_LOGGER = logging.getLogger("media_hub.music_parity")

_VARIETY_PROFILES = {
    "familiar": (0.85, 0.15),
    "blend": (0.55, 0.45),
    "discover": (0.25, 0.75),
    "deep_cuts": (0.20, 0.80),
    "popular": (0.65, 0.35),
}


def _track_artist(track: dict[str, Any]) -> str:
    artist = track.get("artist") or track.get("artists") or ""
    if isinstance(artist, list):
        return ", ".join(str(a.get("name") if isinstance(a, dict) else a) for a in artist if a)
    return str(artist)


def _track_key(track: dict[str, Any]) -> str:
    return str(track.get("id") or track.get("track_id") or f"{_track_artist(track)}:{track.get('title', '')}").lower()


def _dedupe_tracks(tracks: list[dict[str, Any]]) -> list[dict[str, Any]]:
    seen: set[str] = set()
    out: list[dict[str, Any]] = []
    for t in tracks:
        if not isinstance(t, dict) or not str(t.get("title") or "").strip():
            continue
        k = _track_key(t)
        if k in seen:
            continue
        seen.add(k)
        out.append(t)
    return out


async def _gather_catalog_pool(state: Any) -> list[dict[str, Any]]:
    pool: list[dict[str, Any]] = []
    try:
        cached = await state.cache.get_liked_and_frequent()
        if isinstance(cached, dict):
            pool.extend(cached.get("liked") or [])
            pool.extend(cached.get("frequent") or [])
    except (AttributeError, KeyError, TypeError, ValueError) as exc:
        _LOGGER.debug("Cache pool read skipped: %s", exc)
    try:
        stats = state.listening_stats.summary("30d")
        if isinstance(stats, dict):
            pool.extend(stats.get("top_tracks") or [])
    except (AttributeError, KeyError, TypeError, ValueError) as exc:
        _LOGGER.debug("Stats pool read skipped: %s", exc)
    return _dedupe_tracks(pool)


def _rank_radio_tracks(
    candidates: list[dict[str, Any]],
    seeds: list[str],
    variety: str,
    mood: str,
    limit: int,
) -> list[dict[str, Any]]:
    seed_l = [s.lower() for s in seeds if s.strip()]
    mood_l = mood.strip().lower()
    mode = variety.strip().lower()
    if mode not in _VARIETY_PROFILES:
        mode = "blend"

    scored: list[tuple[float, dict[str, Any]]] = []
    for idx, t in enumerate(candidates):
        artist_l = _track_artist(t).lower()
        title_l = str(t.get("title") or "").lower()
        tags_raw = str(t.get("tags") or t.get("genre") or "").lower()
        is_seed = any(s in artist_l for s in seed_l) if seed_l else False
        pop = float(t.get("popularity") or t.get("play_count") or 0.5)
        if pop > 1.0:
            pop = min(1.0, pop / 100.0)

        if mode == "familiar":
            score = 1.0 if is_seed else 0.25
        elif mode == "discover":
            score = 0.25 if is_seed else 0.9
        elif mode == "deep_cuts":
            score = (1.0 - pop) * 0.85 + (0.25 if is_seed else 0.1)
        elif mode == "popular":
            score = pop * 0.85 + (0.25 if is_seed else 0.1)
        else:
            score = 0.7 if is_seed else 0.5

        if mood_l and mood_l != "any" and (mood_l in tags_raw or mood_l in title_l):
            score += 0.35
        score += ((idx * 17) % 13) * 0.003
        scored.append((score, t))

    scored.sort(key=lambda pair: pair[0], reverse=True)
    return [pair[1] for pair in scored[: max(1, min(limit, 100))]]


async def _search_provider(state: Any, query: str, limit: int = 12) -> list[dict[str, Any]]:
    search_fn = getattr(getattr(state, "catalog", None), "search", None) or getattr(state, "search_tracks", None)
    if callable(search_fn):
        try:
            res = await search_fn(query)
            if isinstance(res, list):
                return [x for x in res if isinstance(x, dict)][:limit]
            if isinstance(res, dict):
                items = res.get("tracks") or res.get("results") or res.get("items") or []
                return [x for x in items if isinstance(x, dict)][:limit]
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Provider search fallback for '%s': %s", query, exc)
    return []


def build_music_parity_router(state: Any, get_user: Any) -> APIRouter:
    router = APIRouter(prefix="/api/v1/music", tags=["music_parity"])
    user_auth = [Depends(get_user)]

    @router.get("/samples", dependencies=user_auth)
    async def get_music_samples(
        limit: int = Query(default=15, ge=1, le=50),
        mood: str = "",
    ) -> dict[str, Any]:
        pool = await _gather_catalog_pool(state)
        if mood.strip():
            m = mood.strip().lower()
            filtered = [t for t in pool if m in str(t.get("tags") or t.get("genre") or "").lower() or m in str(t.get("title") or "").lower()]
            if filtered:
                pool = filtered
        samples = []
        for t in pool[:limit]:
            dur = int(float(t.get("duration_s") or t.get("duration") or 180))
            start_s = max(0, min(int(dur * 0.28), max(0, dur - 25)))
            samples.append(
                {
                    **t,
                    "sample_start_s": start_s,
                    "sample_duration_s": min(25, max(10, dur - start_s)),
                }
            )
        return {"samples": samples, "count": len(samples)}

    @router.get("/radio-tuner", dependencies=user_auth)
    async def get_radio_tuner(
        seeds: str = "",
        variety: str = "blend",
        mood: str = "any",
        limit: int = Query(default=25, ge=5, le=100),
    ) -> dict[str, Any]:
        seed_list = [s.strip() for s in seeds.split(",") if s.strip()][:5]
        pool = await _gather_catalog_pool(state)
        for seed in seed_list[:3]:
            pool.extend(await _search_provider(state, seed, limit=12))
        if mood.strip() and mood.strip().lower() != "any":
            pool.extend(await _search_provider(state, f"{mood.strip()} music", limit=10))
        deduped = _dedupe_tracks(pool)
        ranked = _rank_radio_tracks(deduped, seed_list, variety, mood, limit)
        filter_obj = getattr(state, "content_filter", None)
        if filter_obj and hasattr(filter_obj, "filter_tracks"):
            ranked = filter_obj.filter_tracks(ranked)
        return {
            "seeds": seed_list,
            "variety": variety.lower() if variety.lower() in _VARIETY_PROFILES else "blend",
            "mood": mood.lower() or "any",
            "tracks": ranked,
            "count": len(ranked),
        }

    @router.get("/video-counterpart", dependencies=user_auth)
    async def get_video_counterpart(
        title: str = "",
        artist: str = "",
        duration_s: float = 0.0,
        track_id: str = "",
    ) -> dict[str, Any]:
        q = f"{artist} {title} official video".strip()
        candidates = await _search_provider(state, q, limit=5) if q else []
        match = None
        title_l = title.strip().lower()
        artist_l = artist.strip().lower()
        for c in candidates:
            ct = str(c.get("title") or "").lower()
            ca = _track_artist(c).lower()
            if (title_l and title_l in ct) or (artist_l and artist_l in ca):
                match = c
                break
        if match is None and candidates:
            match = candidates[0]
        if match is None:
            return {
                "found": False,
                "track_id": track_id,
                "video_id": "",
                "stream_url": "",
                "offset_ms": 0,
                "title": title,
                "artist": artist,
            }
        v_dur = float(match.get("duration_s") or match.get("duration") or duration_s or 0.0)
        offset_ms = int(round((v_dur - duration_s) * 1000)) if (duration_s > 0 and v_dur > 0 and abs(v_dur - duration_s) < 60) else 0
        return {
            "found": True,
            "track_id": track_id,
            "video_id": str(match.get("video_id") or match.get("id") or ""),
            "stream_url": str(match.get("stream_url") or match.get("video_url") or ""),
            "artwork_url": str(match.get("artwork") or match.get("artwork_url") or ""),
            "title": str(match.get("title") or title),
            "artist": _track_artist(match) or artist,
            "duration_s": v_dur,
            "offset_ms": offset_ms,
        }

    @router.get("/related", dependencies=user_auth)
    async def get_related_tracks(
        title: str = "",
        artist: str = "",
        album: str = "",
        track_id: str = "",
        limit: int = Query(default=15, ge=1, le=50),
    ) -> dict[str, Any]:
        pool = await _gather_catalog_pool(state)
        if artist.strip():
            pool.extend(await _search_provider(state, artist.strip(), limit=10))
        deduped = _dedupe_tracks(pool)
        artist_l = artist.strip().lower()
        title_l = title.strip().lower()
        similar = [
            t
            for t in deduped
            if str(t.get("id") or "") != track_id
            and str(t.get("title") or "").strip().lower() != title_l
        ]
        # Prioritize same-artist tracks first, then broader pool
        similar.sort(key=lambda t: 0 if (artist_l and artist_l in _track_artist(t).lower()) else 1)
        credits = {
            "title": title,
            "primary_artist": artist,
            "album": album,
            "track_id": track_id,
            "contributors": [a.strip() for a in artist.split(",") if a.strip()],
        }
        return {
            "track_id": track_id,
            "similar_tracks": similar[:limit],
            "albums": [
                {"title": album, "artist": artist}
            ] if album.strip() else [],
            "credits": credits,
            "comments": [],
        }

    return router
