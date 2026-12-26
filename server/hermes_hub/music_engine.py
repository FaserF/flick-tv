"""Hermes & OmniRoute AI Music Engine (`hermes-music`) HTTP & MCP Server routes."""

from __future__ import annotations

import asyncio
import json
import logging
from pathlib import Path
from typing import Any

from aiohttp import web

from .music_client import (
    SPOTUBE_CONFIG_DIR,
    fetch_ha_music_context,
    get_spotify_credentials,
    omniroute_curate_tracks,
    spotify_api,
    spotube_ws_command,
)
from .upstream import upstream

log = logging.getLogger("hub.music_engine")
music_routes = web.RouteTableDef()

MCP_TOOLS_SCHEMA: list[dict[str, Any]] = [
    {
        "name": "spotify_get_current_track",
        "description": "Returns currently playing track, artist, album, audio features, and live Spotube Connect player state.",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "spotify_create_smart_shuffle",
        "description": "Re-sorts a Spotify playlist (or recent/liked tracks), seeds new tracks via OmniRoute AI based on Home Assistant context, and updates 'Hermes Smart Shuffle'.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "playlist_id": {"type": "string", "description": "Source Spotify playlist ID (or 'liked' / 'recent' if omitted)"},
                "exploration_ratio": {"type": "number", "default": 0.3, "description": "Ratio of new AI-discovered tracks (0.0 to 1.0, default 0.3)"},
            },
        },
    },
    {
        "name": "spotify_generate_vibe_mix",
        "description": "Creates or updates the 'Hermes AI Mix' playlist in Spotify & Spotube using OmniRoute (fast-cascade / Gemini 4 Hydrogen) and live Home Assistant state.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "prompt": {"type": "string", "description": "Vibe, mood, activity, or genre prompt"},
                "track_count": {"type": "integer", "default": 25, "description": "Number of tracks to curate (5-50, default 25)"},
            },
            "required": ["prompt"],
        },
    },
    {
        "name": "spotify_sync_liked_to_spotube",
        "description": "Synchronizes Spotify liked tracks, playlists, and sp_dc authentication state with the Spotube container and local cache.",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "spotube_remote_control",
        "description": "Direct WebSocket RPC control of the Spotube player (play, pause, togglePlayPause, skipNext, skipPrevious, setVolume, setShuffle, setLoopMode).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "action": {"type": "string", "enum": ["status", "play", "pause", "togglePlayPause", "skipNext", "skipPrevious", "setVolume", "setShuffle", "setLoopMode"]},
                "volume": {"type": "number", "description": "Volume level (0.0 to 1.0) for setVolume"},
                "shuffle": {"type": "boolean", "description": "Shuffle flag for setShuffle"},
                "loop_mode": {"type": "string", "enum": ["none", "track", "playlist"]},
            },
            "required": ["action"],
        },
    },
]


async def _resolve_spotify_uris(session: Any, suggested_tracks: list[dict[str, str]]) -> list[dict[str, str]]:
    """Resolve AI-suggested {title, artist} pairs to exact spotify:track:<id> URIs."""
    resolved: list[dict[str, str]] = []
    seen_uris: set[str] = set()
    for item in suggested_tracks:
        title, artist = str(item.get("title", "")).strip(), str(item.get("artist", "")).strip()
        if not title:
            continue
        query = f"track:{title} artist:{artist}" if artist else title
        try:
            res = await spotify_api(session, "GET", "/search", params={"q": query, "type": "track", "limit": 3})
            items = res.get("tracks", {}).get("items", [])
            if not items and artist:
                res = await spotify_api(session, "GET", "/search", params={"q": f"{title} {artist}", "type": "track", "limit": 3})
                items = res.get("tracks", {}).get("items", [])
            if items and (uri := items[0].get("uri", "")) and uri not in seen_uris:
                top = items[0]
                seen_uris.add(uri)
                resolved.append({"uri": uri, "id": top.get("id", ""), "title": top.get("name", title), "artist": ", ".join(a.get("name", "") for a in top.get("artists", [])), "album": top.get("album", {}).get("name", ""), "reason": item.get("reason", "")})
        except Exception as exc:
            log.debug("Track search skip (%s - %s): %s", title, artist, exc)
    return resolved


async def _ensure_playlist(session: Any, name: str, description: str) -> tuple[str, str]:
    """Find or create a named Spotify playlist for the current user; returns (playlist_id, external_url)."""
    me = await spotify_api(session, "GET", "/me")
    playlists = await spotify_api(session, "GET", "/me/playlists", params={"limit": 50})
    for pl in playlists.get("items", []):
        if pl and str(pl.get("name", "")).strip().lower() == name.lower():
            return str(pl["id"]), str(pl.get("external_urls", {}).get("spotify", ""))
    created = await spotify_api(session, "POST", f"/users/{me.get('id', '')}/playlists", json_body={"name": name, "description": description, "public": False})
    return str(created["id"]), str(created.get("external_urls", {}).get("spotify", ""))


async def execute_music_tool(name: str, args: dict[str, Any]) -> dict[str, Any]:
    """Execute one of the Hermes Music Engine tools."""
    assert upstream.http is not None
    session = upstream.http

    if name == "spotify_get_current_track":
        spotube_state = await spotube_ws_command(session)
        try:
            pb = await spotify_api(session, "GET", "/me/player/currently-playing")
            item = pb.get("item") if isinstance(pb, dict) else None
            if isinstance(item, dict) and (tid := str(item.get("id", ""))):
                features: dict[str, Any] = {}
                try:
                    features = await spotify_api(session, "GET", f"/audio-features/{tid}")
                except Exception as exc:
                    log.debug("Audio features note: %s", exc)
                spotify_state: dict[str, Any] = {"is_playing": bool(pb.get("is_playing")), "progress_ms": pb.get("progress_ms", 0), "track_id": tid, "uri": item.get("uri"), "title": item.get("name"), "artists": [a.get("name") for a in item.get("artists", [])], "album": item.get("album", {}).get("name"), "duration_ms": item.get("duration_ms"), "audio_features": features}
            else:
                spotify_state = {"is_playing": False, "status": "idle"}
        except Exception as exc:
            spotify_state = {"is_playing": False, "note": str(exc)}
        return {"ok": True, "spotube_player": spotube_state, "spotify_player": spotify_state}

    if name == "spotube_remote_control":
        action = str(args.get("action", "status"))
        if action == "status":
            return await spotube_ws_command(session)
        cmd: dict[str, Any] = {"type": action}
        if action == "setVolume":
            cmd["volume"] = max(0.0, min(1.0, float(args.get("volume", 0.8))))
        elif action == "setShuffle":
            cmd["enabled"] = bool(args.get("shuffle", True))
        elif action == "setLoopMode":
            cmd["mode"] = str(args.get("loop_mode", "none"))
        return await spotube_ws_command(session, command=cmd)

    if name in ("spotify_generate_vibe_mix", "spotify_create_smart_shuffle"):
        ha_ctx = await fetch_ha_music_context(session)
        recent_samples, existing_uris = [], []
        playlist_id = str(args.get("playlist_id", "")).strip()
        try:
            ep = f"/playlists/{playlist_id}/tracks" if (name == "spotify_create_smart_shuffle" and playlist_id and playlist_id not in ("liked", "recent")) else "/me/player/recently-played"
            src_data = await spotify_api(session, "GET", ep, params={"limit": 30})
            for entry in src_data.get("items", []):
                tr = (entry or {}).get("track") or {}
                if tr.get("uri"):
                    existing_uris.append(str(tr["uri"]))
                    recent_samples.append({"title": str(tr.get("name", "")), "artist": ", ".join(a.get("name", "") for a in tr.get("artists", []))})
        except Exception as exc:
            log.debug("Sample fetch fallback: %s", exc)

        if name == "spotify_create_smart_shuffle":
            ratio = max(0.05, min(1.0, float(args.get("exploration_ratio", 0.3))))
            seed_count = max(5, min(15, round(25 * ratio)))
            prompt = f"Smart Shuffle exploration (ratio={ratio}): seed {seed_count} fresh tracks matching sonic flow."
            target_pl_name = "Hermes Smart Shuffle"
        else:
            ratio, seed_count = 0.5, max(5, min(50, int(args.get("track_count", 25))))
            prompt = str(args.get("prompt") or "Dynamic mood mix for current Home Assistant activity")
            target_pl_name = "Hermes AI Mix"

        curation = await omniroute_curate_tracks(session, prompt=prompt, recent_tracks=recent_samples, ha_context=ha_ctx, track_count=seed_count, exploration_ratio=ratio)
        spotify_synced, pl_url, resolved_tracks = False, "", []
        try:
            resolved_tracks = await _resolve_spotify_uris(session, curation.get("tracks", []))
            final_uris = [t["uri"] for t in resolved_tracks if t.get("uri")]
            if name == "spotify_create_smart_shuffle" and existing_uris:
                final_uris += [u for u in existing_uris if u not in final_uris][: max(0, 25 - len(final_uris))]
            if final_uris:
                pl_id, pl_url = await _ensure_playlist(session, target_pl_name, f"Curated by Hermes AI Music Engine ({ha_ctx['time_of_day']} / {ha_ctx['current_activity']})")
                await spotify_api(session, "PUT", f"/playlists/{pl_id}/tracks", json_body={"uris": final_uris[:50]})
                spotify_synced = True
        except Exception as exc:
            log.info("Spotify playlist sync deferred (%s); returning AI curation & Spotube state.", exc)

        return {"ok": True, "mode": name, "playlist_name": target_pl_name, "playlist_url": pl_url, "spotify_synced": spotify_synced, "home_assistant_context": ha_ctx, "model_used": curation.get("model_used"), "vibe_analysis": curation.get("vibe_analysis", {}), "curated_tracks": resolved_tracks or curation.get("tracks", [])}

    if name == "spotify_sync_liked_to_spotube":
        creds = get_spotify_credentials()
        spotube_state = await spotube_ws_command(session)
        liked_tracks: list[dict[str, str]] = []
        try:
            saved = await spotify_api(session, "GET", "/me/tracks", params={"limit": 50})
            for item in saved.get("items", []):
                tr = (item or {}).get("track") or {}
                if tr.get("id"):
                    liked_tracks.append({"id": str(tr["id"]), "uri": str(tr.get("uri", "")), "title": str(tr.get("name", "")), "artist": ", ".join(a.get("name", "") for a in tr.get("artists", []))})
        except Exception as exc:
            log.debug("Liked tracks fetch note: %s", exc)
        manifest = {"sp_dc_configured": bool(creds.get("sp_dc")), "oauth_configured": bool(creds.get("client_id") and creds.get("refresh_token")), "liked_count": len(liked_tracks), "liked_tracks": liked_tracks}
        def _write_sync_manifests() -> None:
            payload = json.dumps(manifest, indent=2)
            for target_dir in (SPOTUBE_CONFIG_DIR, Path("/data")):
                if target_dir.is_dir():
                    try:
                        (target_dir / "hermes_spotify_sync.json").write_text(payload, encoding="utf-8")
                    except OSError as exc:
                        log.debug("Spotify sync manifest write skipped for %s: %s", target_dir, exc)

        await asyncio.to_thread(_write_sync_manifests)
        return {"ok": True, "sp_dc_configured": manifest["sp_dc_configured"], "oauth_configured": manifest["oauth_configured"], "synced_liked_tracks": len(liked_tracks), "spotube_connect": spotube_state}

    raise ValueError(f"Unknown music tool: {name}")


@music_routes.post("/api/mcp/music")
async def handle_music_mcp(request: web.Request) -> web.Response:
    """Streamable HTTP JSON-RPC 2.0 MCP endpoint for MCPHub (`spotube` / `hermes-music`)."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"jsonrpc": "2.0", "id": None, "error": {"code": -32700, "message": "Parse error"}})
    req_id, method, params = body.get("id"), body.get("method", ""), body.get("params") or {}
    if method == "initialize":
        return web.json_response({"jsonrpc": "2.0", "id": req_id, "result": {"protocolVersion": "2024-11-05", "capabilities": {"tools": {}}, "serverInfo": {"name": "spotube", "version": "1.0.0"}}})
    if method == "notifications/initialized":
        return web.Response(status=202)
    if method == "tools/list":
        return web.json_response({"jsonrpc": "2.0", "id": req_id, "result": {"tools": MCP_TOOLS_SCHEMA}})
    if method == "tools/call":
        try:
            res = await execute_music_tool(str(params.get("name", "")), params.get("arguments") or {})
            return web.json_response({"jsonrpc": "2.0", "id": req_id, "result": {"content": [{"type": "text", "text": json.dumps(res, indent=2, ensure_ascii=False)}]}})
        except Exception as exc:
            return web.json_response({"jsonrpc": "2.0", "id": req_id, "result": {"isError": True, "content": [{"type": "text", "text": f"Hermes Music Engine Error: {exc}"}]}})
    return web.json_response({"jsonrpc": "2.0", "id": req_id, "result": {}})


@music_routes.get("/api/music/status")
async def api_music_status(_request: web.Request) -> web.Response:
    return web.json_response(await execute_music_tool("spotify_get_current_track", {}))


@music_routes.post("/api/music/shuffle")
async def api_music_shuffle(request: web.Request) -> web.Response:
    body = await request.json() if request.can_read_body else {}
    return web.json_response(await execute_music_tool("spotify_create_smart_shuffle", body if isinstance(body, dict) else {}))


@music_routes.post("/api/music/vibe")
async def api_music_vibe(request: web.Request) -> web.Response:
    body = await request.json() if request.can_read_body else {}
    return web.json_response(await execute_music_tool("spotify_generate_vibe_mix", body if isinstance(body, dict) else {}))
