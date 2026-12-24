"""Spotify Web API OAuth client, Spotube Connect WebSocket RPC & Home Assistant context engine."""

from __future__ import annotations

import asyncio
import base64
import json
import logging
import os
import time
import uuid
from datetime import datetime
from pathlib import Path
from typing import Any

import aiohttp

from .config import OMNIROUTE_KEY, OMNIROUTE_URL
from .smart_home import HA_MCP_URL

log = logging.getLogger("hub.music")

SPOTIFY_API_BASE = "https://api.spotify.com/v1"
SPOTIFY_TOKEN_URL = "https://accounts.spotify.com/api/token"
TOKEN_CACHE_PATH = Path(os.getenv("SPOTIFY_TOKEN_PATH", "/data/spotify_token.json"))
SPOTUBE_WS_URL = os.getenv("SPOTUBE_WS_URL", "http://spotube:14769/control")
SPOTUBE_CONFIG_DIR = Path(os.getenv("SPOTUBE_CONFIG_DIR", "/opt/docker/data/spotube-config"))

_MEM_TOKEN: dict[str, Any] = {"access_token": "", "expires_at": 0.0, "refresh_token": ""}
_TOKEN_LOCK = asyncio.Lock()


def get_spotify_credentials() -> dict[str, str]:
    """Read Spotify credentials from environment or local .env files synced by Infisical (/spotify)."""
    creds = {
        "client_id": os.getenv("SPOTIFY_CLIENT_ID", "").strip(),
        "client_secret": os.getenv("SPOTIFY_CLIENT_SECRET", "").strip(),
        "refresh_token": os.getenv("SPOTIFY_REFRESH_TOKEN", "").strip(),
        "sp_dc": os.getenv("SPOTIFY_SP_DC", "").strip(),
    }
    if all(creds.values()):
        return creds
    key_map = {"SPOTIFY_CLIENT_ID": "client_id", "SPOTIFY_CLIENT_SECRET": "client_secret", "SPOTIFY_REFRESH_TOKEN": "refresh_token", "SPOTIFY_SP_DC": "sp_dc"}
    for env_path in (Path("/opt/docker/stacks/spotube/.env"), Path("/opt/docker/stacks/jarvis/.env"), Path("/host/opt/docker/stacks/spotube/.env"), Path("/host/opt/docker/stacks/jarvis/.env")):
        if env_path.is_file():
            try:
                for line in env_path.read_text(encoding="utf-8").splitlines():
                    s = line.strip()
                    if s and not s.startswith("#") and "=" in s:
                        k, _, v = s.partition("=")
                        if (field := key_map.get(k.strip())) and not creds[field]:
                            creds[field] = v.strip().strip("\"'")
            except OSError as exc:
                log.debug("Env read skip %s: %s", env_path, exc)
    return creds


async def get_spotify_access_token(session: aiohttp.ClientSession) -> str:
    """Return a valid Spotify OAuth access token, refreshing headless via SPOTIFY_REFRESH_TOKEN."""
    async with _TOKEN_LOCK:
        now = time.time()
        if _MEM_TOKEN["access_token"] and now < float(_MEM_TOKEN["expires_at"]) - 60:
            return str(_MEM_TOKEN["access_token"])

        if TOKEN_CACHE_PATH.is_file():
            try:
                cached = json.loads(TOKEN_CACHE_PATH.read_text(encoding="utf-8"))
                exp = float(cached.get("expires_at", 0))
                if exp > 1e11:
                    exp /= 1000.0
                if cached.get("access_token") and now < exp - 60:
                    _MEM_TOKEN.update(access_token=cached["access_token"], expires_at=exp, refresh_token=cached.get("refresh_token", ""))
                    return str(_MEM_TOKEN["access_token"])
                if cached.get("refresh_token"):
                    _MEM_TOKEN["refresh_token"] = cached["refresh_token"]
            except (OSError, ValueError, json.JSONDecodeError) as exc:
                log.debug("Spotify token cache load note: %s", exc)

        creds = get_spotify_credentials()
        cid, csec, rtok = creds["client_id"], creds["client_secret"], creds["refresh_token"] or str(_MEM_TOKEN.get("refresh_token", ""))
        if not (cid and csec and rtok):
            raise RuntimeError("Spotify credentials missing in Infisical (/spotify: SPOTIFY_CLIENT_ID, SPOTIFY_CLIENT_SECRET, SPOTIFY_REFRESH_TOKEN).")

        basic = base64.b64encode(f"{cid}:{csec}".encode()).decode()
        headers = {"Authorization": f"Basic {basic}", "Content-Type": "application/x-www-form-urlencoded"}
        async with session.post(SPOTIFY_TOKEN_URL, headers=headers, data={"grant_type": "refresh_token", "refresh_token": rtok}, timeout=15) as resp:
            if resp.status >= 400:
                raise RuntimeError(f"Spotify token refresh HTTP {resp.status}: {(await resp.text())[:240]}")
            data = await resp.json()

        access_token, new_refresh, expires_at = str(data["access_token"]), str(data.get("refresh_token") or rtok), now + float(data.get("expires_in", 3600))
        _MEM_TOKEN.update(access_token=access_token, expires_at=expires_at, refresh_token=new_refresh)
        try:
            TOKEN_CACHE_PATH.parent.mkdir(parents=True, exist_ok=True)
            TOKEN_CACHE_PATH.write_text(json.dumps({"access_token": access_token, "refresh_token": new_refresh, "expires_at": int(expires_at * 1000)}, indent=2), encoding="utf-8")
        except OSError as exc:
            log.debug("Spotify token cache write skipped: %s", exc)
        return access_token


async def spotify_api(
    session: aiohttp.ClientSession,
    method: str,
    endpoint: str,
    *,
    params: dict[str, Any] | None = None,
    json_body: dict[str, Any] | None = None,
    access_token: str | None = None,
) -> dict[str, Any]:
    """Execute an authenticated Spotify Web API v1 call."""
    token = access_token or await get_spotify_access_token(session)
    url = f"{SPOTIFY_API_BASE}{endpoint}" if endpoint.startswith("/") else endpoint
    headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
    async with session.request(method, url, headers=headers, params=params, json=json_body, timeout=20) as resp:
        if resp.status == 204:
            return {"status": "no_content"}
        raw = await resp.text()
        if resp.status >= 400:
            raise RuntimeError(f"Spotify API {method} {endpoint} -> HTTP {resp.status}: {raw[:260]}")
        return json.loads(raw) if raw.strip() else {"status": "ok"}


async def spotube_ws_command(
    session: aiohttp.ClientSession,
    command: dict[str, Any] | None = None,
    *,
    ws_url: str = SPOTUBE_WS_URL,
) -> dict[str, Any]:
    """Connect to Spotube Connect WebSocket (:14769/control), read live playerState/queue, and optionally dispatch a command."""
    headers = {"X-Device-Id": "hermes-mcp", "X-Device-Name": "Hermes AI Music Engine"}
    state: dict[str, Any] = {"connected": False, "playerState": None, "queue": [], "currentIndex": -1, "ack": None}
    try:
        async with session.ws_connect(ws_url, headers=headers, timeout=4.0) as ws:
            for _ in range(3):
                try:
                    msg = await ws.receive(timeout=1.5)
                    if msg.type == aiohttp.WSMsgType.TEXT:
                        payload = json.loads(msg.data)
                        if (mtype := payload.get("type")) == "connected":
                            state["connected"] = True
                        elif mtype == "playerState":
                            state["playerState"] = payload
                        elif mtype == "queueUpdated":
                            state["queue"] = payload.get("entries", [])
                            state["currentIndex"] = payload.get("currentIndex", -1)
                except TimeoutError:
                    break
            if command is not None:
                await ws.send_str(json.dumps({"commandId": str(uuid.uuid4())[:8], "command": command}))
                for _ in range(3):
                    try:
                        msg = await ws.receive(timeout=2.0)
                        if msg.type == aiohttp.WSMsgType.TEXT:
                            payload = json.loads(msg.data)
                            if (mtype := payload.get("type")) == "ack":
                                state["ack"] = payload.get("commandId")
                            elif mtype == "playerState":
                                state["playerState"] = payload
                            elif mtype == "queueUpdated":
                                state["queue"] = payload.get("entries", [])
                    except TimeoutError:
                        break
    except Exception as exc:
        state["error"] = f"Spotube Connect WS ({ws_url}) unreachable: {exc}"
    return state


async def fetch_ha_music_context(session: aiohttp.ClientSession) -> dict[str, Any]:
    """Sample Home Assistant context (activity, time of day, room occupancy, weather)."""
    now = datetime.now()
    h = now.hour
    tod = "morning" if 5 <= h < 12 else "afternoon" if 12 <= h < 17 else "evening" if 17 <= h < 22 else "night"
    ctx: dict[str, Any] = {"timestamp": now.isoformat(), "time_of_day": tod, "current_activity": "idle", "occupancy": "home", "weather": "clear"}
    tpl = "activity={{ states('sensor.current_activity') }}|||person={{ states('person.fabian') }}|||pc={{ states('input_boolean.fabian_pc_strom') }}|||tv={{ states('media_player.wohnzimmer_tv') }}|||weather={{ states('weather.ebersberg_ebersberg') }}"
    payload = {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "ha_eval_template", "arguments": {"template": tpl}}}
    try:
        async with session.post(HA_MCP_URL, json=payload, headers={"Content-Type": "application/json", "Accept": "application/json, text/event-stream"}, timeout=3.5) as resp:
            if resp.status == 200:
                for line in (await resp.text()).splitlines():
                    if line.startswith("data:") and (chunk := line[5:].strip()) and chunk != "[DONE]":
                        txt = json.loads(chunk).get("result", {}).get("content", [{}])[0].get("text", "")
                        res_str = json.loads(txt).get("result", "") if txt.startswith("{") else txt
                        kv = dict(item.split("=", 1) for item in res_str.split("|||") if "=" in item)
                        act = kv.get("activity", "unknown")
                        ctx["current_activity"] = act if act not in ("unknown", "unavailable", "") else ("deep_work_or_gaming_pc" if kv.get("pc") == "on" else ("living_room_relaxing" if kv.get("tv") in ("playing", "on") else "idle"))
                        ctx["occupancy"], ctx["weather"] = kv.get("person", "home"), kv.get("weather", "clear")
    except Exception as exc:
        log.debug("HA context fallback: %s", exc)
    return ctx


async def omniroute_curate_tracks(
    session: aiohttp.ClientSession,
    *,
    prompt: str,
    recent_tracks: list[dict[str, str]],
    ha_context: dict[str, Any],
    track_count: int = 15,
    exploration_ratio: float = 0.3,
) -> dict[str, Any]:
    """Query OmniRoute (fast-cascade) to analyze tempo/key/genre/flow and suggest tracks."""
    system_prompt = (
        "You are the Hermes AI Music Curation Engine. Analyze the user's recent tracks, Home Assistant environmental context, "
        "and vibe/shuffle prompt. Evaluate tempo (BPM), key, genres, and aesthetic flow. Respond strictly with valid JSON: "
        '{"playlist_title": "string", "vibe_analysis": {"tempo_bpm_range": "string", "dominant_key": "string", "genres": ["string"], '
        '"aesthetic_flow": "string"}, "tracks": [{"title": "string", "artist": "string", "reason": "string"}]}'
    )
    user_payload = {"prompt": prompt, "target_track_count": max(5, min(track_count, 50)), "exploration_ratio": exploration_ratio, "home_assistant_context": ha_context, "sample_recent_tracks": recent_tracks[:20]}
    headers = {"Content-Type": "application/json", **({"Authorization": f"Bearer {OMNIROUTE_KEY}", "x-omniroute-key": OMNIROUTE_KEY} if OMNIROUTE_KEY else {})}
    last_err = ""
    # Use OmniRoute fast-cascade — LKGP handles provider selection & quota failover automatically.
    # Manual multi-model loops bypass LKGP learning and duplicate OmniRoute's internal failover.
    for model in ("fast-cascade",):
        req_body = {"model": model, "messages": [{"role": "system", "content": system_prompt}, {"role": "user", "content": json.dumps(user_payload, ensure_ascii=False)}], "temperature": 0.45, "response_format": {"type": "json_object"}}
        try:
            async with session.post(f"{OMNIROUTE_URL}/chat/completions", json=req_body, headers=headers, timeout=30) as resp:
                if resp.status < 400:
                    content = (await resp.json()).get("choices", [{}])[0].get("message", {}).get("content", "{}").strip()
                    cleaned = content.strip("`").removeprefix("json").strip() if content.startswith("```") else content
                    parsed = json.loads(cleaned)
                    if isinstance(parsed.get("tracks"), list) and parsed["tracks"]:
                        parsed["model_used"] = model
                        return parsed
                else:
                    last_err = f"{model} HTTP {resp.status}"
        except Exception as exc:
            last_err = f"{model}: {exc}"
    raise RuntimeError(f"OmniRoute AI music curation failed across cascades: {last_err}")
