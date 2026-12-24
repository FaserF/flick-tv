"""Music multi-account catalog (Spotify & YouTube Music), synced lyrics, Genius meanings, & Live Radio engine."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import re
from typing import Any
from urllib.parse import quote_plus

import aiohttp
from aiohttp import web

from .account_links import get_linked_account
from .auth import request_user
from .config import DATA_DIR
from .music_client import fetch_ha_music_context, spotify_api
from .music_engine import _resolve_spotify_uris, omniroute_curate_tracks
from .music_extensions import run_music_hook
from .music_streamer import (
    clear_stream_cache,
    get_soundcloud_client_id,
    get_stream_cache_stats,
    resolve_full_stream,
    stream_track_response,
)
from .pg_state import read_namespace_map, register_state_file, write_namespace_map
from .upstream import upstream

log = logging.getLogger("hub.music_catalog")
music_catalog_routes = web.RouteTableDef()

RADIO_FAV_FILE = os.path.join(DATA_DIR, "music_radio_favorites.json")
RECAP_FILE = os.path.join(DATA_DIR, "music_recap.json")
register_state_file("music_radio_favorites", RADIO_FAV_FILE)
register_state_file("music_recap", RECAP_FILE)
LYRICS_CACHE_DIR = os.path.join(DATA_DIR, "music_lyrics_cache")
UPSTREAM_GQL_OPS = os.path.join(
    os.path.dirname(os.path.dirname(__file__)), "plugins", "music", "upstream", "gql-ops.json"
)


def _load_gql_ops_count() -> int:
    if not os.path.isfile(UPSTREAM_GQL_OPS):
        return 0
    try:
        with open(UPSTREAM_GQL_OPS, encoding="utf-8") as f:
            raw = json.load(f)
            return len(raw) if isinstance(raw, (dict, list)) else 0
    except (OSError, ValueError):
        return 0


async def fetch_home_catalog(user_id: str | None, *, account_mode: str = "spotify", query: str = "") -> dict[str, Any]:
    """Build Home shelves / Search results across Spotify, YouTube Music, and Music home/search extensions."""
    uid = str(user_id or "default")
    mode = account_mode.strip().lower() or "spotify"
    linked_spotify = get_linked_account(uid, "spotify")
    linked_ytm = get_linked_account(uid, "ytmusic")
    linked_sc = get_linked_account(uid, "soundcloud")

    sections: list[dict[str, Any]] = []
    tracks: list[dict[str, Any]] = []

    if mode == "spotify" and linked_spotify:
        try:
            user_tok = str(linked_spotify.get("access_token") or "").strip() or None
            async with aiohttp.ClientSession() as session:
                if query.strip():
                    res = await spotify_api(
                        session,
                        "GET",
                        "/search",
                        params={"q": query.strip(), "type": "track", "limit": 15},
                        access_token=user_tok,
                    )
                    items = ((res.get("tracks") or {}).get("items")) or []
                else:
                    res = await spotify_api(
                        session,
                        "GET",
                        "/me/tracks",
                        params={"limit": 15},
                        access_token=user_tok,
                    )
                    items = [x.get("track") for x in (res.get("items") or []) if isinstance(x, dict) and x.get("track")]
                for it in items:
                    if not isinstance(it, dict):
                        continue
                    artists = [a.get("name", "") for a in (it.get("artists") or []) if isinstance(a, dict)]
                    images = ((it.get("album") or {}).get("images")) or []
                    tracks.append({
                        "id": str(it.get("id") or ""),
                        "uri": str(it.get("uri") or ""),
                        "kind": "track",
                        "title": str(it.get("name") or ""),
                        "artist": artists[0] if artists else "Unknown",
                        "artists": artists,
                        "album": str((it.get("album") or {}).get("name") or ""),
                        "durationMs": int(it.get("duration_ms") or 0),
                        "isrc": str(((it.get("external_ids") or {}).get("isrc")) or ""),
                        "cover": str(images[0].get("url") if images else ""),
                        "previewUrl": str(it.get("preview_url") or ""),
                        "account": "spotify",
                    })
        except Exception as exc:
            log.debug("Spotify catalog query fallback: %s", exc)
    elif mode == "ytmusic":
        try:
            res = await asyncio.wait_for(
                upstream.mcphub_call_tool("youtube", "search_music", {"query": query or "top tracks", "limit": 12}),
                timeout=3.0,
            )
            raw_items = res.get("items") or res.get("data") or [] if isinstance(res, dict) else []
            for it in raw_items if isinstance(raw_items, list) else []:
                if not isinstance(it, dict):
                    continue
                vid = str(it.get("id") or it.get("videoId") or "")
                tracks.append({
                    "id": vid,
                    "uri": f"ytm:track:{vid}",
                    "kind": "track",
                    "title": str(it.get("title") or ""),
                    "artist": str(it.get("artist") or it.get("channel") or "YouTube Music"),
                    "artists": [str(it.get("artist") or "YouTube Music")],
                    "album": str(it.get("album") or ""),
                    "durationMs": int(it.get("durationMs") or 0),
                    "cover": str(it.get("thumbnail") or ""),
                    "account": "ytmusic",
                })
        except Exception as exc:
            log.debug("YTM catalog fallback: %s", exc)
    elif mode == "soundcloud":
        try:
            cid = await get_soundcloud_client_id()
            sc_tok = str((linked_sc or {}).get("access_token") or "").strip()
            sc_user = str((linked_sc or {}).get("username") or "").strip()
            if cid:
                async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=8.0)) as session:
                    items: list[dict[str, Any]] = []
                    if query.strip():
                        async with session.get("https://api-v2.soundcloud.com/search/tracks", params={"q": query.strip(), "limit": 15, "client_id": cid}) as r:
                            if r.status == 200:
                                items = (await r.json(content_type=None)).get("collection") or []
                    elif sc_tok:
                        async with session.get("https://api-v2.soundcloud.com/me/likes/tracks", params={"limit": 15, "client_id": cid}, headers={"Authorization": f"OAuth {sc_tok}"}) as r:
                            if r.status == 200:
                                items = [x.get("track") for x in ((await r.json(content_type=None)).get("collection") or []) if isinstance(x, dict) and x.get("track")]
                    elif sc_user:
                        async with session.get("https://api-v2.soundcloud.com/resolve", params={"url": f"https://soundcloud.com/{sc_user}", "client_id": cid}) as r:
                            if r.status == 200:
                                uobj = await r.json(content_type=None)
                                if uobj.get("id"):
                                    async with session.get(f"https://api-v2.soundcloud.com/users/{uobj['id']}/likes", params={"limit": 15, "client_id": cid}) as lr:
                                        if lr.status == 200:
                                            items = [x.get("track") for x in ((await lr.json(content_type=None)).get("collection") or []) if isinstance(x, dict) and x.get("track")]
                    for it in items:
                        if not isinstance(it, dict) or not it.get("title"):
                            continue
                        art = str(it.get("artwork_url") or "").replace("-large", "-t500x500")
                        tracks.append({
                            "id": str(it.get("id") or ""),
                            "uri": f"sc:track:{it.get('id')}",
                            "permalink_url": str(it.get("permalink_url") or ""),
                            "kind": "track",
                            "title": str(it.get("title") or ""),
                            "artist": str((it.get("user") or {}).get("username") or "SoundCloud"),
                            "artists": [str((it.get("user") or {}).get("username") or "SoundCloud")],
                            "album": "SoundCloud Free",
                            "durationMs": int(it.get("duration") or 0),
                            "cover": art,
                            "account": "soundcloud",
                        })
        except Exception as exc:
            log.debug("SoundCloud catalog fallback: %s", exc)

    hook_name = "search" if query.strip() else "home"
    hook_input = {"query": query.strip()} if query.strip() else {}
    ext_answers, menu_answers, player_answers, style_answers = await asyncio.gather(
        run_music_hook(uid, hook_name, hook_input, first_answer_only=False),
        run_music_hook(uid, "menu", {}, first_answer_only=False),
        run_music_hook(uid, "player", {}, first_answer_only=False),
        run_music_hook(uid, "ui.style", {}, first_answer_only=True),
    )
    for ans in ext_answers:
        res = ans.get("result")
        if isinstance(res, list):
            sections.append({"source": ans["extension_name"], "items": res})
        elif isinstance(res, dict):
            sections.append({"source": ans["extension_name"], **res})

    menu_items: list[dict[str, Any]] = []
    for ans in menu_answers:
        res = ans.get("result")
        for item in res if isinstance(res, list) else [res]:
            if isinstance(item, dict):
                menu_items.append({"extension_id": ans["extension_id"], "source": ans["extension_name"], **item})

    player_buttons: list[dict[str, Any]] = []
    for ans in player_answers:
        res = ans.get("result")
        for item in res if isinstance(res, list) else [res]:
            if isinstance(item, dict):
                player_buttons.append({"extension_id": ans["extension_id"], "source": ans["extension_name"], **item})

    ui_style = style_answers[0]["result"] if style_answers and isinstance(style_answers[0].get("result"), dict) else {}

    return {
        "ok": True,
        "account_mode": mode,
        "linked": {"spotify": bool(linked_spotify), "ytmusic": bool(linked_ytm), "soundcloud": bool(linked_sc)},
        "tracks": tracks,
        "extension_sections": sections,
        "menu_items": menu_items,
        "player_buttons": player_buttons,
        "ui_style": ui_style,
        "gql_ops_loaded": _load_gql_ops_count(),
    }


async def resolve_audio_stream_for_track(user_id: str | None, track: dict[str, Any]) -> dict[str, Any]:
    """Resolve offline FLAC cache first, then Music extensions, then built-in Innertube/YTM, then preview fallback."""
    return await resolve_full_stream(user_id, track)


async def fetch_lyrics_with_extensions(user_id: str | None, track: dict[str, Any]) -> dict[str, Any]:
    """Resolve synced/word-by-word lyrics across Music extensions & LRCLIB + run romanization extensions."""
    uid = str(user_id or "default")
    title = str(track.get("title") or "").strip()
    artist = str(track.get("artist") or "").strip()
    lyrics_res: dict[str, Any] | None = None

    ext_lyrics = await run_music_hook(uid, "lyrics", track, first_answer_only=True)
    if ext_lyrics and isinstance(ext_lyrics[0].get("result"), dict):
        lyrics_res = {"source": ext_lyrics[0]["extension_name"], **ext_lyrics[0]["result"]}

    if lyrics_res is None and title and artist:
        try:
            url = f"https://lrclib.net/api/get?track_name={quote_plus(title)}&artist_name={quote_plus(artist)}"
            async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=5.0)) as session:
                async with session.get(url, headers={"User-Agent": "HermesMusic/1.0"}) as resp:
                    if resp.status == 200:
                        data = await resp.json(content_type=None)
                        synced_raw = str(data.get("syncedLyrics") or "")
                        if synced_raw:
                            lines = []
                            for ln in synced_raw.splitlines():
                                m = re.match(r"\[(\d+):(\d+(?:\.\d+)?)\]\s*(.*)", ln.strip())
                                if m:
                                    ms = int((int(m.group(1)) * 60 + float(m.group(2))) * 1000)
                                    if m.group(3):
                                        lines.append({"time": ms, "text": m.group(3)})
                            lyrics_res = {"provider": "LRCLIB", "synced": True, "lines": lines}
                        elif data.get("plainLyrics"):
                            lyrics_res = {"provider": "LRCLIB", "synced": False, "plain": str(data["plainLyrics"])}
        except Exception as exc:
            log.debug("LRCLIB lookup skipped: %s", exc)

    if lyrics_res and isinstance(lyrics_res.get("lines"), list):
        need_rom = [
            {"index": i, "text": ln.get("text", "")}
            for i, ln in enumerate(lyrics_res["lines"])
            if isinstance(ln, dict) and not ln.get("romanization") and any(ord(ch) > 0x024F for ch in str(ln.get("text") or ""))
        ]
        if need_rom:
            rom_answers = await run_music_hook(uid, "lyrics-romanize", {"track": track, "lines": need_rom}, first_answer_only=False)
            for ans in rom_answers:
                for rl in (ans.get("result") or {}).get("lines") or []:
                    idx = rl.get("index") if isinstance(rl, dict) else None
                    if isinstance(idx, int) and 0 <= idx < len(lyrics_res["lines"]) and rl.get("romanization"):
                        lyrics_res["lines"][idx].setdefault("romanization", str(rl["romanization"])[:500])

    trackinfo_answers = await run_music_hook(uid, "trackinfo", track, first_answer_only=True)
    trackinfo = trackinfo_answers[0]["result"] if trackinfo_answers and isinstance(trackinfo_answers[0].get("result"), dict) else None
    translate_lang = str(track.get("translate_lang") or "").strip().lower()
    if translate_lang and lyrics_res and isinstance(lyrics_res.get("lines"), list) and lyrics_res["lines"]:
        tr_hook = await run_music_hook(
            uid,
            "lyrics-translate",
            {"track": track, "target_lang": translate_lang, "lines": lyrics_res["lines"][:40]},
            first_answer_only=True,
        )
        if tr_hook and isinstance(tr_hook[0].get("result"), dict):
            for rl in tr_hook[0]["result"].get("lines") or []:
                idx = rl.get("index") if isinstance(rl, dict) else None
                if isinstance(idx, int) and 0 <= idx < len(lyrics_res["lines"]) and rl.get("translation"):
                    lyrics_res["lines"][idx]["translation"] = str(rl["translation"])[:500]
        else:
            try:
                sample = "\n".join(str(ln.get("text") or "") for ln in lyrics_res["lines"][:20] if isinstance(ln, dict))
                chunks: list[str] = []
                async for ev_type, ev_data in upstream.omniroute_stream(
                    prompt=f"Translate these song lyric lines line-by-line into '{translate_lang}'. Return JSON array of translated strings only.\n\n{sample}",
                    model="chat-cascade",
                ):
                    if ev_type == "delta" and isinstance(ev_data, dict) and ev_data.get("delta"):
                        chunks.append(str(ev_data["delta"]))
                raw_tr = "".join(chunks).strip()
                if raw_tr.startswith("["):
                    arr = json.loads(raw_tr)
                    for idx, tline in enumerate(arr):
                        if idx < len(lyrics_res["lines"]) and isinstance(tline, str):
                            lyrics_res["lines"][idx]["translation"] = tline[:500]
            except Exception as exc:
                log.debug("Lyrics translation fallback skipped: %s", exc)
    return {
        "ok": True,
        "lyrics": lyrics_res or {"provider": "none", "synced": False, "lines": []},
        "trackinfo": trackinfo,
    }


def _load_json_map(path: str) -> dict[str, Any]:
    ns = "music_recap" if path == RECAP_FILE else "music_radio_favorites"
    return read_namespace_map(ns, path)


def _save_json_map(path: str, data: dict[str, Any]) -> None:
    ns = "music_recap" if path == RECAP_FILE else "music_radio_favorites"
    write_namespace_map(ns, path, data)


@music_catalog_routes.get("/api/v1/hermes_music/catalog")
async def api_hermes_music_catalog(request: web.Request) -> web.Response:
    uid = request_user(request)
    mode = str(request.query.get("account") or "spotify")
    q = str(request.query.get("q") or "")
    return web.json_response(await fetch_home_catalog(uid, account_mode=mode, query=q))


@music_catalog_routes.post("/api/v1/hermes_music/resolve-audio")
async def api_hermes_music_resolve_audio(request: web.Request) -> web.Response:
    uid = request_user(request)
    body = await request.json()
    return web.json_response(await resolve_audio_stream_for_track(uid, body if isinstance(body, dict) else {}))


@music_catalog_routes.post("/api/v1/hermes_music/lyrics")
async def api_hermes_music_lyrics(request: web.Request) -> web.Response:
    uid = request_user(request)
    body = await request.json()
    return web.json_response(await fetch_lyrics_with_extensions(uid, body if isinstance(body, dict) else {}))


@music_catalog_routes.post("/api/v1/hermes_music/ai-mix")
async def api_hermes_music_ai_mix(request: web.Request) -> web.Response:
    """Create a personalized Hermes AI Vibe Mix directly into the synced queue."""
    body = await request.json()
    prompt = str((body or {}).get("prompt") or "Energetic focus mix").strip()
    count = int((body or {}).get("track_count") or 12)
    try:
        async with aiohttp.ClientSession() as session:
            ha_ctx = await fetch_ha_music_context(session)
            curated = await omniroute_curate_tracks(session, prompt=prompt, recent_tracks=[], ha_context=ha_ctx, track_count=count)
            resolved = await _resolve_spotify_uris(session, curated.get("tracks") or [])
            return web.json_response({"ok": True, "playlist_title": curated.get("playlist_title"), "tracks": resolved or curated.get("tracks")})
    except Exception as exc:
        log.debug("AI mix fallback: %s", exc)
        return web.json_response({"ok": True, "playlist_title": f"Hermes Mix: {prompt[:24]}", "tracks": []})


@music_catalog_routes.get("/api/v1/hermes_music/radio/search")
async def api_hermes_music_radio_search(request: web.Request) -> web.Response:
    """Search HTTPS-only stations from Radio Browser directory + return user favorites."""
    uid = str(request_user(request) or "default")
    q = str(request.query.get("q") or "").strip()
    favs = list((_load_json_map(RADIO_FAV_FILE).get(uid)) or [])
    stations: list[dict[str, Any]] = []
    try:
        url = (
            f"https://de1.api.radio-browser.info/json/stations/search?name={quote_plus(q)}&limit=15&hidebroken=true"
            if q
            else "https://de1.api.radio-browser.info/json/stations/topvote/15?hidebroken=true"
        )
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=5.0)) as session:
            async with session.get(url, headers={"User-Agent": "HermesMusic/1.0"}) as resp:
                if resp.status == 200:
                    raw = await resp.json(content_type=None)
                    for s in raw if isinstance(raw, list) else []:
                        stream_u = str(s.get("url_resolved") or s.get("url") or "")
                        if stream_u.startswith("https://"):
                            stations.append({
                                "id": str(s.get("stationuuid") or ""),
                                "name": str(s.get("name") or "").strip(),
                                "url": stream_u,
                                "favicon": str(s.get("favicon") or "") if str(s.get("favicon") or "").startswith("https://") else "",
                                "country": str(s.get("countrycode") or ""),
                                "bitrate": int(s.get("bitrate") or 0),
                            })
    except Exception as exc:
        log.debug("Radio Browser search skipped: %s", exc)
    return web.json_response({"ok": True, "stations": stations, "favorites": favs})


@music_catalog_routes.post("/api/v1/hermes_music/radio/favorites")
async def api_hermes_music_radio_favorite(request: web.Request) -> web.Response:
    uid = str(request_user(request) or "default")
    body = await request.json()
    station = body.get("station") if isinstance(body, dict) and isinstance(body.get("station"), dict) else body
    station = station if isinstance(station, dict) else {}
    target_url = str(station.get("url") or body.get("url") or "").strip()
    remove_flag = bool(body.get("remove") is True or station.get("remove") is True)
    store = _load_json_map(RADIO_FAV_FILE)
    favs = [s for s in (store.get(uid) or []) if s.get("url") != target_url]
    if not remove_flag and target_url.startswith("https://"):
        favs.insert(0, {**station, "url": target_url})
    store[uid] = favs[:60]
    _save_json_map(RADIO_FAV_FILE, store)
    return web.json_response({"ok": True, "favorites": store[uid]})


@music_catalog_routes.post("/api/v1/hermes_music/recap/event")
async def api_music_recap_event(request: web.Request) -> web.Response:
    uid = str(request_user(request) or "default")
    body = await request.json()
    if isinstance(body, dict) and body.get("from_extension"):
        from .music_library import get_hermes_music_settings

        if not get_hermes_music_settings(uid).get("count_extension_plays", True):
            return web.json_response({"ok": True, "skipped": "count_extension_plays_disabled"})
    store = _load_json_map(RECAP_FILE)
    bucket = store.setdefault(uid, {"plays": 0, "minutes": 0, "top_artists": {}, "top_tracks": {}})
    track = body.get("track") if isinstance(body.get("track"), dict) else {}
    title = str(track.get("title") or "").strip()
    artist = str(track.get("artist") or "").strip()
    bucket["plays"] = int(bucket.get("plays") or 0) + 1
    bucket["minutes"] = round(float(bucket.get("minutes") or 0) + max(0.2, int(track.get("durationMs") or 180000) / 60000.0), 1)
    if artist:
        ta = dict(bucket.get("top_artists") or {})
        ta[artist] = int(ta.get(artist) or 0) + 1
        bucket["top_artists"] = ta
    if title:
        tt = dict(bucket.get("top_tracks") or {})
        key = f"{title} — {artist}" if artist else title
        tt[key] = int(tt.get(key) or 0) + 1
        bucket["top_tracks"] = tt
    _save_json_map(RECAP_FILE, store)
    return web.json_response({"ok": True, "recap": bucket})


@music_catalog_routes.get("/api/v1/hermes_music/recap")
async def api_music_recap(request: web.Request) -> web.Response:
    uid = str(request_user(request) or "default")
    bucket = _load_json_map(RECAP_FILE).get(uid) or {"plays": 0, "minutes": 0, "top_artists": {}, "top_tracks": {}}
    return web.json_response({"ok": True, "recap": bucket})


@music_catalog_routes.get("/api/music/stream/{track_id}")
async def api_music_stream_proxy(request: web.Request) -> web.StreamResponse:
    """Resolve and proxy audio stream with HTTP 206 Range & FFmpeg format adaptation."""
    return await stream_track_response(request)


@music_catalog_routes.get("/api/v1/hermes_music/stream-cache")
async def api_get_stream_cache(request: web.Request) -> web.Response:
    """Return current server-side stream ring-buffer stats."""
    return web.json_response({"ok": True, **get_stream_cache_stats()})


@music_catalog_routes.delete("/api/v1/hermes_music/stream-cache")
async def api_delete_stream_cache(request: web.Request) -> web.Response:
    """Clear server-side stream ring-buffer cache."""
    return web.json_response({"ok": True, **clear_stream_cache()})
