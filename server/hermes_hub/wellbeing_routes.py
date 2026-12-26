"""Unified cross-device Wellbeing & Reminder API with 4-tier escalation and HA hooks.

Reminders: `stand_up`, `eye_care_20_20_20`, `hydration_stretch`, `shorts_limit`.
Merges active screen minutes across TV, Phone, Windows, and PWA, supports HA
presence/cinema/meeting suppression, 4-tier escalation (`ambient` -> `standard` ->
`nagging` -> `critical_overlay`), presets, SSE sync, and optional HA light/desk/TTS hooks.
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
from typing import Any

import aiohttp
from aiohttp import web

from .auth import request_user
from .config import DATA_DIR, HA_INTERNAL_URL
from .live_sync import publish_sync_event
from .mobile_link import _check_mobile_auth

log = logging.getLogger("hub.wellbeing")
wellbeing_routes = web.RouteTableDef()

WELLBEING_FILE = os.path.join(DATA_DIR, "wellbeing_state.json")
REMINDER_TYPES = ("stand_up", "eye_care_20_20_20", "hydration_stretch", "shorts_limit")
ESCALATION_TIERS = ("ambient", "standard", "nagging", "critical_overlay")
PLATFORMS = ("tv", "phone", "windows", "pwa")

PRESETS: dict[str, dict[str, Any]] = {
    "gentle": {
        "thresholds_min": {
            "stand_up": 60,
            "eye_care_20_20_20": 30,
            "hydration_stretch": 90,
            "shorts_limit": 45,
        },
        "max_tier": "standard",
        "escalation_step_min": 15,
    },
    "balanced": {
        "thresholds_min": {
            "stand_up": 45,
            "eye_care_20_20_20": 20,
            "hydration_stretch": 60,
            "shorts_limit": 30,
        },
        "max_tier": "nagging",
        "escalation_step_min": 10,
    },
    "strict": {
        "thresholds_min": {
            "stand_up": 30,
            "eye_care_20_20_20": 20,
            "hydration_stretch": 45,
            "shorts_limit": 20,
        },
        "max_tier": "critical_overlay",
        "escalation_step_min": 5,
    },
}

_STATE_CACHE: dict[str, dict[str, Any]] = {}
_SSE_SUBSCRIBERS: dict[str, list[asyncio.Queue[dict[str, Any]]]] = {}


def reset_wellbeing_state() -> None:
    """Clear in-memory wellbeing state (for unit tests)."""
    _STATE_CACHE.clear()
    _SSE_SUBSCRIBERS.clear()


def _default_user_state() -> dict[str, Any]:
    preset = PRESETS["balanced"]
    return {
        "config": {
            "preset": "balanced",
            "enabled": True,
            "thresholds_min": dict(preset["thresholds_min"]),
            "max_tier": preset["max_tier"],
            "escalation_step_min": preset["escalation_step_min"],
            "suppress_in_cinema": True,
            "suppress_in_meeting": True,
            "suppress_when_away": True,
            "ha_entities": {
                "presence": "",
                "cinema": "",
                "meeting": "",
            },
            "ha_hooks": {
                "light_entity": "",
                "desk_entity": "",
                "tts_entity": "",
                "enabled": False,
            },
        },
        "screen_minutes_by_device": {},
        "shorts_minutes": 0.0,
        "last_ack_at": dict.fromkeys(REMINDER_TYPES, 0.0),
        "snoozed_until": dict.fromkeys(REMINDER_TYPES, 0.0),
        "suppression_context": {
            "presence_home": True,
            "cinema_mode": False,
            "in_meeting": False,
        },
        "updated_at": time.time(),
    }


def _load_store() -> None:
    if _STATE_CACHE or not os.path.isfile(WELLBEING_FILE):
        return
    try:
        with open(WELLBEING_FILE, encoding="utf-8") as fh:
            raw = json.load(fh)
        if isinstance(raw, dict):
            _STATE_CACHE.update({str(k): v for k, v in raw.items() if isinstance(v, dict)})
    except (OSError, ValueError) as exc:
        log.warning("Failed reading wellbeing state: %s", exc)


def _save_store() -> None:
    try:
        os.makedirs(os.path.dirname(WELLBEING_FILE), exist_ok=True)
        tmp = f"{WELLBEING_FILE}.tmp"
        with open(tmp, "w", encoding="utf-8") as fh:
            json.dump(_STATE_CACHE, fh, indent=2, ensure_ascii=False)
        os.replace(tmp, WELLBEING_FILE)
    except OSError as exc:
        log.debug("Failed saving wellbeing state: %s", exc)


def _get_user_record(user_id: str) -> dict[str, Any]:
    _load_store()
    uid = str(user_id or "default")
    if uid not in _STATE_CACHE:
        _STATE_CACHE[uid] = _default_user_state()
    return _STATE_CACHE[uid]


def compute_escalation_tier(
    active_minutes: float,
    threshold_minutes: float,
    *,
    step_minutes: float = 10.0,
    max_tier: str = "critical_overlay",
) -> str | None:
    """Return 4-tier escalation level once active_minutes crosses threshold, else None."""
    if threshold_minutes <= 0 or active_minutes < threshold_minutes:
        return None
    over = active_minutes - threshold_minutes
    step = max(1.0, float(step_minutes))
    idx = min(len(ESCALATION_TIERS) - 1, int(over // step))
    max_idx = ESCALATION_TIERS.index(max_tier) if max_tier in ESCALATION_TIERS else len(ESCALATION_TIERS) - 1
    return ESCALATION_TIERS[min(idx, max_idx)]


def evaluate_suppression(config: dict[str, Any], ctx: dict[str, Any]) -> tuple[bool, list[str]]:
    """Evaluate HA presence/cinema/meeting suppression flags."""
    reasons: list[str] = []
    if config.get("suppress_when_away", True) and ctx.get("presence_home") is False:
        reasons.append("away")
    if config.get("suppress_in_cinema", True) and ctx.get("cinema_mode") is True:
        reasons.append("cinema")
    if config.get("suppress_in_meeting", True) and ctx.get("in_meeting") is True:
        reasons.append("meeting")
    return bool(reasons), reasons


def build_wellbeing_snapshot(user_id: str, *, now: float | None = None) -> dict[str, Any]:
    """Compute merged cross-device screen minutes and active reminder escalations."""
    rec = _get_user_record(user_id)
    ts = time.time() if now is None else float(now)
    cfg = rec["config"]
    by_dev = rec.get("screen_minutes_by_device") or {}

    by_platform: dict[str, float] = dict.fromkeys(PLATFORMS, 0.0)
    total_screen_min = 0.0
    for entry in by_dev.values():
        plat = str(entry.get("platform") or "phone").lower()
        mins = max(0.0, float(entry.get("minutes") or 0.0))
        by_platform[plat] = round(by_platform.get(plat, 0.0) + mins, 2)
        total_screen_min += mins
    total_screen_min = round(total_screen_min, 2)
    shorts_min = round(max(0.0, float(rec.get("shorts_minutes") or 0.0)), 2)

    suppressed, suppression_reasons = evaluate_suppression(cfg, rec.get("suppression_context") or {})
    reminders: dict[str, dict[str, Any]] = {}
    for rtype in REMINDER_TYPES:
        thresh = float(cfg["thresholds_min"].get(rtype, 30))
        snooze_until = float((rec.get("snoozed_until") or {}).get(rtype, 0.0))
        is_snoozed = snooze_until > ts
        current_min = shorts_min if rtype == "shorts_limit" else total_screen_min
        tier = (
            None
            if (not cfg.get("enabled", True) or suppressed or is_snoozed)
            else compute_escalation_tier(
                current_min,
                thresh,
                step_minutes=float(cfg.get("escalation_step_min") or 10.0),
                max_tier=str(cfg.get("max_tier") or "nagging"),
            )
        )
        reminders[rtype] = {
            "active_minutes": current_min,
            "threshold_minutes": thresh,
            "tier": tier,
            "due": tier is not None,
            "snoozed": is_snoozed,
            "snoozed_until": snooze_until if is_snoozed else 0.0,
            "last_ack_at": float((rec.get("last_ack_at") or {}).get(rtype, 0.0)),
        }

    return {
        "ok": True,
        "user_id": str(user_id),
        "total_screen_minutes": total_screen_min,
        "shorts_minutes": shorts_min,
        "by_platform": by_platform,
        "suppressed": suppressed,
        "suppression_reasons": suppression_reasons,
        "config": cfg,
        "reminders": reminders,
        "updated_at": ts,
    }


async def _trigger_ha_hooks(config: dict[str, Any], reminder_type: str, tier: str) -> list[str]:
    """Best-effort optional HA light/desk/TTS hook triggers when configured."""
    hooks = config.get("ha_hooks") or {}
    token = os.getenv("HASS_TOKEN") or os.getenv("HA_TOKEN") or os.getenv("HOME_ASSISTANT_TOKEN") or ""
    if not hooks.get("enabled") or not token or not HA_INTERNAL_URL:
        return []
    triggered: list[str] = []
    headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
    calls: list[tuple[str, str, dict[str, Any]]] = []
    if hooks.get("light_entity") and tier in ("nagging", "critical_overlay"):
        calls.append(("light", "turn_on", {"entity_id": hooks["light_entity"], "flash": "short"}))
    if hooks.get("desk_entity") and reminder_type == "stand_up" and tier in ("standard", "nagging", "critical_overlay"):
        calls.append(("cover", "open_cover", {"entity_id": hooks["desk_entity"]}))
    if hooks.get("tts_entity") and tier == "critical_overlay":
        calls.append(("tts", "speak", {"entity_id": hooks["tts_entity"], "message": f"Wellbeing reminder: {reminder_type}"}))
    if not calls:
        return []
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=3.0)) as session:
            for domain, svc, payload in calls:
                async with session.post(
                    f"{HA_INTERNAL_URL}/api/services/{domain}/{svc}",
                    headers=headers,
                    json=payload,
                ) as resp:
                    if 200 <= resp.status < 300:
                        triggered.append(f"{domain}.{svc}")
    except (aiohttp.ClientError, OSError, TimeoutError) as exc:
        log.debug("HA wellbeing hook skipped: %s", exc)
    return triggered


async def _broadcast_wellbeing(user_id: str, event_type: str, snapshot: dict[str, Any]) -> None:
    await publish_sync_event(user_id, event_type, snapshot)
    for q in list(_SSE_SUBSCRIBERS.get(user_id, [])):
        try:
            q.put_nowait({"event": event_type, "data": snapshot})
        except asyncio.QueueFull:
            log.debug("Wellbeing SSE queue full for %s", user_id)


def _auth_uid(request: web.Request) -> str | None:
    uid = request_user(request)
    if uid:
        return uid
    if _check_mobile_auth(request):
        return str(request.headers.get("X-Device-Id") or "mobile")
    return None


@wellbeing_routes.get("/api/v1/wellbeing/state")
async def api_wellbeing_state(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    return web.json_response(build_wellbeing_snapshot(uid))


@wellbeing_routes.post("/api/v1/wellbeing/heartbeat")
async def api_wellbeing_heartbeat(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    rec = _get_user_record(uid)
    dev_id = str(body.get("device_id") or "default")[:80]
    platform = str(body.get("platform") or "phone").lower()[:24]
    delta_min = max(0.0, min(120.0, float(body.get("active_minutes_delta") or 0.0)))
    shorts_delta = max(0.0, min(120.0, float(body.get("shorts_minutes_delta") or 0.0)))
    by_dev = rec.setdefault("screen_minutes_by_device", {})
    cur = by_dev.get(dev_id) or {"platform": platform, "minutes": 0.0}
    cur["platform"] = platform
    cur["minutes"] = round(float(cur.get("minutes") or 0.0) + delta_min, 2)
    cur["last_seen"] = time.time()
    by_dev[dev_id] = cur
    rec["shorts_minutes"] = round(float(rec.get("shorts_minutes") or 0.0) + shorts_delta, 2)
    if isinstance(body.get("suppression_context"), dict):
        rec.setdefault("suppression_context", {}).update(body["suppression_context"])
    rec["updated_at"] = time.time()
    _save_store()
    snap = build_wellbeing_snapshot(uid)
    hooks_fired: list[str] = []
    for rtype, rinfo in snap["reminders"].items():
        if rinfo.get("due") and rinfo.get("tier"):
            hooks_fired.extend(await _trigger_ha_hooks(rec["config"], rtype, str(rinfo["tier"])))
    snap["ha_hooks_triggered"] = hooks_fired
    await _broadcast_wellbeing(uid, "wellbeing.heartbeat", snap)
    return web.json_response(snap)


@wellbeing_routes.post("/api/v1/wellbeing/ack")
async def api_wellbeing_ack(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json() if request.can_read_body else {}
    except (ValueError, TypeError):
        body = {}
    rec = _get_user_record(uid)
    rtype = str((body or {}).get("reminder_type") or "all").strip().lower()
    now = time.time()
    targets = list(REMINDER_TYPES) if rtype == "all" else [rtype]
    for target in targets:
        if target in REMINDER_TYPES:
            rec.setdefault("last_ack_at", {})[target] = now
            rec.setdefault("snoozed_until", {})[target] = 0.0
    if rtype in ("all", "stand_up", "eye_care_20_20_20", "hydration_stretch"):
        for entry in (rec.get("screen_minutes_by_device") or {}).values():
            entry["minutes"] = 0.0
    if rtype in ("all", "shorts_limit"):
        rec["shorts_minutes"] = 0.0
    rec["updated_at"] = now
    _save_store()
    snap = build_wellbeing_snapshot(uid, now=now)
    await _broadcast_wellbeing(uid, "wellbeing.ack", snap)
    return web.json_response(snap)


@wellbeing_routes.post("/api/v1/wellbeing/snooze")
async def api_wellbeing_snooze(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json() if request.can_read_body else {}
    except (ValueError, TypeError):
        body = {}
    rec = _get_user_record(uid)
    rtype = str((body or {}).get("reminder_type") or "stand_up").strip().lower()
    minutes = max(1, min(1440, int((body or {}).get("minutes") or 15)))
    until = time.time() + (minutes * 60.0)
    targets = list(REMINDER_TYPES) if rtype == "all" else [rtype]
    for target in targets:
        if target in REMINDER_TYPES:
            rec.setdefault("snoozed_until", {})[target] = until
    rec["updated_at"] = time.time()
    _save_store()
    snap = build_wellbeing_snapshot(uid)
    await _broadcast_wellbeing(uid, "wellbeing.snooze", snap)
    return web.json_response(snap)


@wellbeing_routes.get("/api/v1/wellbeing/config")
async def api_wellbeing_get_config(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    rec = _get_user_record(uid)
    return web.json_response({"ok": True, "config": rec["config"], "presets": list(PRESETS.keys())})


@wellbeing_routes.patch("/api/v1/wellbeing/config")
@wellbeing_routes.post("/api/v1/wellbeing/config")
async def api_wellbeing_patch_config(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    rec = _get_user_record(uid)
    cfg = rec["config"]
    preset_name = str(body.get("preset") or "").strip().lower()
    if preset_name in PRESETS:
        p = PRESETS[preset_name]
        cfg["preset"] = preset_name
        cfg["thresholds_min"] = dict(p["thresholds_min"])
        cfg["max_tier"] = p["max_tier"]
        cfg["escalation_step_min"] = p["escalation_step_min"]
    for key in ("enabled", "suppress_in_cinema", "suppress_in_meeting", "suppress_when_away", "max_tier", "escalation_step_min"):
        if key in body:
            cfg[key] = body[key]
    if isinstance(body.get("thresholds_min"), dict):
        for rtype, val in body["thresholds_min"].items():
            if rtype in REMINDER_TYPES:
                cfg["thresholds_min"][rtype] = max(1, min(480, float(val)))
    if isinstance(body.get("ha_hooks"), dict):
        cfg["ha_hooks"].update(body["ha_hooks"])
    if isinstance(body.get("ha_entities"), dict):
        cfg["ha_entities"].update(body["ha_entities"])
    rec["updated_at"] = time.time()
    _save_store()
    snap = build_wellbeing_snapshot(uid)
    await _broadcast_wellbeing(uid, "wellbeing.config_updated", snap)
    return web.json_response(snap)


@wellbeing_routes.get("/api/v1/wellbeing/stream")
async def api_wellbeing_stream(request: web.Request) -> web.StreamResponse:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    resp = web.StreamResponse(
        status=200,
        headers={"Content-Type": "text/event-stream", "Cache-Control": "no-cache", "Connection": "keep-alive"},
    )
    await resp.prepare(request)
    queue: asyncio.Queue[dict[str, Any]] = asyncio.Queue(maxsize=32)
    _SSE_SUBSCRIBERS.setdefault(uid, []).append(queue)
    try:
        init_payload = json.dumps(build_wellbeing_snapshot(uid), ensure_ascii=False)
        await resp.write(f"event: wellbeing.snapshot\ndata: {init_payload}\n\n".encode())
        while True:
            try:
                msg = await asyncio.wait_for(queue.get(), timeout=25.0)
                await resp.write(f"event: {msg['event']}\ndata: {json.dumps(msg['data'], ensure_ascii=False)}\n\n".encode())
            except TimeoutError:
                await resp.write(b": keepalive\n\n")
    except (ConnectionResetError, asyncio.CancelledError, RuntimeError):
        pass
    finally:
        subs = _SSE_SUBSCRIBERS.get(uid) or []
        if queue in subs:
            subs.remove(queue)
    return resp
