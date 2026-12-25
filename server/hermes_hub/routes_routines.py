# SPDX-License-Identifier: GPL-3.0-only
"""Routine Fleet Sync (per-user encrypted envelopes + revision conflict), AI AutomationRule generator & trigger."""

from __future__ import annotations

import hashlib
import json
import logging
import os
import re
import time
import uuid
from pathlib import Path
from typing import Any

import aiohttp
from aiohttp import web

from .auth import request_user
from .config import ALLOWED_USER_ID, DATA_DIR
from .routines_routes import load_all_routines, save_routine

log = logging.getLogger("hub.routes_routines")
routine_studio_routes = web.RouteTableDef()

_SAFE_USER_RE = re.compile(r"[^a-zA-Z0-9._-]+")
_TIME_RE = re.compile(r"\b(\d{1,2}:\d{2})\b")
_HA_SERVICE_RE = re.compile(r"^[a-z0-9_]+\.[a-z0-9_]+$")

KEY_ROUTINES_DATA_DIR = web.AppKey("routines_data_dir", str)
KEY_ALLOW_HEADER_UID = web.AppKey("routines_allow_header_uid", bool)


def _sanitize_user_id(raw_uid: str) -> str:
    cleaned = _SAFE_USER_RE.sub("_", (raw_uid or "").strip())[:64].strip("._")
    return cleaned or "default"


def _resolve_uid(request: web.Request) -> str:
    uid = str(request_user(request) or request.get("user_id") or "").strip()
    if not uid:
        hdr_uid = str(request.headers.get("X-User-Id") or "").strip()
        if hdr_uid and request.app.get(KEY_ALLOW_HEADER_UID, False):
            uid = hdr_uid
    if not uid:
        uid = str(ALLOWED_USER_ID or "").strip()
    return uid


def _sync_base_dir(app: web.Application | None = None) -> Path:
    override = app.get(KEY_ROUTINES_DATA_DIR) if app is not None else None
    base = Path(override) if override else Path(DATA_DIR)
    target = base / "launcher_routines_sync"
    target.mkdir(parents=True, exist_ok=True)
    return target


def _user_envelope_path(uid: str, app: web.Application | None = None) -> Path:
    return _sync_base_dir(app) / f"{_sanitize_user_id(uid)}.json"


def load_user_routine_envelope(uid: str, app: web.Application | None = None) -> dict[str, Any]:
    """Load a user's isolated encrypted fleet routine envelope."""
    path = _user_envelope_path(uid, app)
    if path.is_file():
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return data
        except (OSError, ValueError) as exc:
            log.warning("Failed reading routine sync envelope for %s: %s", uid, exc)
    return {
        "schema_version": 2,
        "user_id": uid,
        "revision": 0,
        "updated_at": 0.0,
        "updated_by": "system",
        "device_id": "",
        "encryption": {"alg": "AES-256-GCM", "kdf": "HKDF-SHA256", "key_id": ""},
        "envelope_ciphertext": "",
        "envelope_iv": "",
        "envelope_sha256": "",
        "rule_count": 0,
        "routines": [],
    }


def save_user_routine_envelope(uid: str, state: dict[str, Any], app: web.Application | None = None) -> dict[str, Any]:
    path = _user_envelope_path(uid, app)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(state, indent=2, ensure_ascii=False), encoding="utf-8")
    os.replace(tmp, path)
    return state


def generate_automation_rule_fallback(prompt: str, *, domain_hint: str = "") -> dict[str, Any]:
    """Deterministically compile a natural-language prompt into an automation-core v2 AutomationRule."""
    text = prompt.strip()
    low = text.lower()
    time_m = _TIME_RE.search(text)

    triggers: list[dict[str, Any]] = []
    if any(k in low for k in ("alarm", "wecker", "wake")):
        triggers.append({"t": "alarm", "ev": "RINGING", "pkg": "com.google.android.deskclock*", "lbl": ""})
    elif time_m:
        triggers.append({"t": "cron", "expr": time_m.group(1)})
    elif any(k in low for k in ("shake", "schüttel")):
        triggers.append({"t": "sensor", "k": "SHAKE", "th": 12.0})
    elif any(k in low for k in ("arrive", "home", "zuhause", "wifi", "wlan")):
        triggers.append({"t": "wifi", "ssid": "HOME_WIFI", "inv": False})
    elif any(k in low for k in ("leave", "away", "verlass", "weg")):
        triggers.append({"t": "wifi", "ssid": "HOME_WIFI", "inv": True})
    elif any(k in low for k in ("bedtime", "sleep", "schlaf", "night", "nacht")):
        triggers.append({"t": "cron", "expr": "23:00"})
    else:
        triggers.append({"t": "tile", "slot": 1})

    actions: list[dict[str, Any]] = []
    tags: list[str] = ["ai-generated"]
    inferred_domain = domain_hint.strip().upper() if domain_hint.strip() else "DEVICE"

    if any(k in low for k in ("light", "licht", "lamp", "lampe", "cinema", "kino", "movie")):
        inferred_domain = "HOME_ASSISTANT"
        tags.append("household")
        turn_off = any(k in low for k in ("off", "aus", "sleep", "night", "nacht", "away", "leave"))
        actions.append(
            {
                "t": "ha",
                "d": "light",
                "s": "turn_off" if turn_off else "turn_on",
                "dev": "area.living_room",
                "data": {} if turn_off else {"brightness_pct": 20 if "cinema" in low or "kino" in low else 70},
                "tg": False,
            }
        )
    if any(k in low for k in ("climate", "heating", "heizung", "eco")):
        inferred_domain = "HOME_ASSISTANT"
        actions.append({"t": "ha", "d": "climate", "s": "set_preset_mode", "dev": "all", "data": {"preset_mode": "eco"}, "tg": False})
    if any(k in low for k in ("dnd", "nicht stören", "focus", "work")):
        actions.append({"t": "audio", "c": "ENABLE_DND"})
    if any(k in low for k in ("airplane", "flugmodus")):
        actions.append({"t": "dev", "k": "AIRPLANE_MODE", "v": "off" if "off" in low or "aus" in low else "on"})
    if any(k in low for k in ("silent", "lautlos", "mute")):
        actions.append({"t": "dev", "k": "RING_MODE", "v": "silent"})
    if any(k in low for k in ("doorbell", "klingel")):
        actions.append({"t": "sound", "preset": "doorbell_chime", "uri": "", "bypass": True, "vol": 90, "rep": 1})
    if any(k in low for k in ("torch", "flashlight", "taschenlampe")):
        actions.append({"t": "torch", "on": not ("off" in low or "aus" in low)})
    if "dns" in low:
        actions.append({"t": "dns", "mode": "opportunistic", "host": ""})
    if any(k in low for k in ("music", "musik", "play", "spotify", "radio", "morning", "morgen")):
        actions.append({"t": "play_media", "uri": "preset:morning_mix", "mode": "audio", "dev": "default"})
    if not actions:
        actions.append({"t": "notice", "m": text[:160], "tv": False})

    slug = re.sub(r"[^a-z0-9]+", "_", text.lower()).strip("_")[:28] or "rule"
    rid = f"ai_{slug}_{uuid.uuid4().hex[:6]}"
    if inferred_domain not in ("HOME_ASSISTANT", "DEVICE", "LAUNCHER", "HERMES"):
        inferred_domain = "DEVICE"

    return {
        "v": 2,
        "id": rid,
        "name": text[:48] or "AI Routine",
        "description": text[:240],
        "domain": inferred_domain,
        "enabled": True,
        "is_preset": False,
        "cooldown_s": 0,
        "tags": sorted(set(tags)),
        "triggers": triggers,
        "conditions": [],
        "actions": actions,
        "exit_actions": [],
        "confirm": False,
        "confirm_prompt": "",
        "confirm_to": 45,
    }


def _normalize_llm_rule(parsed: dict[str, Any], prompt: str) -> dict[str, Any] | None:
    if not isinstance(parsed, dict) or not str(parsed.get("name") or "").strip():
        return None
    rid = str(parsed.get("id") or f"ai_{uuid.uuid4().hex[:8]}")
    domain = str(parsed.get("domain") or "DEVICE").upper()
    if domain not in ("HOME_ASSISTANT", "DEVICE", "LAUNCHER", "HERMES"):
        domain = "DEVICE"
    triggers = parsed.get("triggers") if isinstance(parsed.get("triggers"), list) and parsed.get("triggers") else [{"t": "tile", "slot": 1}]
    actions = parsed.get("actions") if isinstance(parsed.get("actions"), list) and parsed.get("actions") else [{"t": "notice", "m": prompt[:160], "tv": False}]
    return {
        "v": 2,
        "id": rid,
        "name": str(parsed.get("name"))[:120],
        "description": str(parsed.get("description") or prompt)[:240],
        "domain": domain,
        "enabled": bool(parsed.get("enabled", True)),
        "is_preset": bool(parsed.get("is_preset", False)),
        "cooldown_s": int(parsed.get("cooldown_s") or 0),
        "tags": [str(t) for t in (parsed.get("tags") or ["ai-generated"]) if str(t).strip()],
        "triggers": triggers,
        "conditions": list(parsed.get("conditions") or []),
        "actions": actions,
        "exit_actions": list(parsed.get("exit_actions") or []),
        "confirm": bool(parsed.get("confirm", False)),
        "confirm_prompt": str(parsed.get("confirm_prompt") or ""),
        "confirm_to": int(parsed.get("confirm_to") or 45),
    }


async def _try_llm_generate_rule(prompt: str, *, domain_hint: str = "") -> dict[str, Any] | None:
    base_url = os.getenv("OMNIROUTE_URL", "").strip().rstrip("/")
    api_key = os.getenv("OMNIROUTE_API_KEY", "").strip()
    if not base_url:
        return None
    endpoint = base_url if base_url.endswith("/chat/completions") else f"{base_url}/chat/completions"
    headers = {"Content-Type": "application/json"}
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"
    system_prompt = (
        "Convert the request into a single automation-core v2 AutomationRule JSON object with keys: "
        "v (2), id, name, description, domain (HOME_ASSISTANT|DEVICE|LAUNCHER|HERMES), enabled, tags, "
        "triggers (objects with 't' in cron|alarm|sensor|wifi|ha|tile|voice), conditions, "
        "actions (objects with 't' in ha|audio|dev|sound|torch|dns|notice|play_media), exit_actions. JSON only."
    )
    user_msg = f"Domain hint: {domain_hint or 'auto'}\nRequest: {prompt}"
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=10.0)) as session:
            async with session.post(
                endpoint,
                headers=headers,
                json={
                    "model": os.getenv("OMNIROUTE_MODEL", "auto/fast"),
                    "temperature": 0.2,
                    "messages": [
                        {"role": "system", "content": system_prompt},
                        {"role": "user", "content": user_msg},
                    ],
                },
            ) as resp:
                if resp.status >= 400:
                    return None
                data = await resp.json()
        raw = str((((data or {}).get("choices") or [{}])[0].get("message") or {}).get("content") or "").strip()
        if raw.startswith("```"):
            raw = raw.strip("`").lstrip("json").strip()
        return _normalize_llm_rule(json.loads(raw), prompt)
    except (aiohttp.ClientError, TimeoutError, ValueError, KeyError, TypeError) as exc:
        log.debug("LLM AutomationRule generation fallback: %s", exc)
        return None


async def _dispatch_ha_service(
    domain: str,
    service: str,
    payload: dict[str, Any],
    *,
    dry_run: bool = False,
) -> dict[str, Any]:
    full = f"{domain.strip().lower()}.{service.strip().lower()}"
    if not _HA_SERVICE_RE.match(full):
        return {"service": full, "dispatched": False, "error": "invalid_service_name"}
    ha_url = (os.getenv("HA_URL") or os.getenv("HOME_ASSISTANT_URL") or "").strip().rstrip("/")
    ha_token = (os.getenv("HA_TOKEN") or os.getenv("SUPERVISOR_TOKEN") or "").strip()
    if dry_run or not ha_url or not ha_token:
        return {
            "service": full,
            "dispatched": False,
            "status": "dry_run" if dry_run else "ha_unconfigured",
            "payload": payload,
        }
    endpoint = f"{ha_url}/api/services/{domain.strip().lower()}/{service.strip().lower()}"
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=8.0)) as session:
            async with session.post(
                endpoint,
                headers={"Authorization": f"Bearer {ha_token}", "Content-Type": "application/json"},
                json=payload,
            ) as resp:
                ok = 200 <= resp.status < 300
                return {"service": full, "dispatched": ok, "status_code": resp.status}
    except (aiohttp.ClientError, TimeoutError) as exc:
        log.debug("HA bridge dispatch failed for %s: %s", full, exc)
        return {"service": full, "dispatched": False, "error": str(exc)}


@routine_studio_routes.get("/api/v1/launcher/routines/sync")
async def api_get_routines_sync(request: web.Request) -> web.Response:
    uid = _resolve_uid(request)
    if not uid:
        return web.json_response({"error": "Unauthorized"}, status=401)
    env = load_user_routine_envelope(uid, request.app)
    return web.json_response({"ok": True, **env, "version": int(env.get("revision") or 0)})


@routine_studio_routes.put("/api/v1/launcher/routines/sync")
async def api_put_routines_sync(request: web.Request) -> web.Response:
    uid = _resolve_uid(request)
    if not uid:
        return web.json_response({"error": "Unauthorized"}, status=401)
    try:
        body = await request.json()
        if not isinstance(body, dict):
            raise ValueError("JSON object required")
    except (ValueError, TypeError) as exc:
        return web.json_response({"error": f"Invalid routines sync payload: {exc}"}, status=400)

    has_envelope = bool(str(body.get("envelope_ciphertext") or "").strip())
    has_routines = isinstance(body.get("routines"), list)
    if not has_envelope and not has_routines:
        return web.json_response(
            {"error": "Payload must include 'envelope_ciphertext' or a 'routines' list"},
            status=400,
        )

    current = load_user_routine_envelope(uid, request.app)
    cur_rev = int(current.get("revision") or 0)
    raw_base = body.get("base_revision", body.get("expected_revision"))
    force = bool(body.get("force", False))
    if raw_base is not None and not force:
        try:
            base_rev = int(raw_base)
        except (ValueError, TypeError):
            return web.json_response({"error": "base_revision must be an integer"}, status=400)
        if base_rev != cur_rev:
            return web.json_response(
                {
                    "ok": False,
                    "conflict": True,
                    "server_revision": cur_rev,
                    "client_base_revision": base_rev,
                    "server_envelope": current,
                },
                status=409,
            )

    ciphertext = str(body.get("envelope_ciphertext") or current.get("envelope_ciphertext") or "")
    iv = str(body.get("envelope_iv") or body.get("nonce") or current.get("envelope_iv") or "")
    enc_meta = body.get("encryption") if isinstance(body.get("encryption"), dict) else current.get("encryption", {})
    clean_routines = [r for r in body["routines"] if isinstance(r, dict)] if has_routines else list(current.get("routines") or [])
    digest_source = ciphertext.encode("utf-8") if ciphertext else json.dumps(clean_routines, sort_keys=True).encode("utf-8")
    next_rev = cur_rev + 1
    next_state: dict[str, Any] = {
        "schema_version": int(body.get("schema_version") or 2),
        "user_id": uid,
        "revision": next_rev,
        "updated_at": time.time(),
        "updated_by": str(body.get("device_id") or uid)[:80],
        "device_id": str(body.get("device_id") or "")[:80],
        "encryption": enc_meta,
        "envelope_ciphertext": ciphertext,
        "envelope_iv": iv,
        "envelope_sha256": hashlib.sha256(digest_source).hexdigest(),
        "rule_count": int(body.get("rule_count") if body.get("rule_count") is not None else len(clean_routines)),
        "routines": clean_routines,
    }
    save_user_routine_envelope(uid, next_state, request.app)
    return web.json_response({"ok": True, **next_state, "version": next_rev, "count": next_state["rule_count"]})


@routine_studio_routes.post("/api/v1/launcher/routines/generate")
async def api_generate_routine(request: web.Request) -> web.Response:
    uid = _resolve_uid(request)
    if not uid:
        return web.json_response({"error": "Unauthorized"}, status=401)
    try:
        body = await request.json()
        if not isinstance(body, dict):
            raise ValueError("JSON object required")
    except (ValueError, TypeError) as exc:
        return web.json_response({"error": f"Invalid generate payload: {exc}"}, status=400)
    prompt = str(body.get("prompt") or "").strip()
    if not prompt:
        return web.json_response({"error": "prompt is required"}, status=400)
    domain_hint = str(body.get("domain") or "")

    llm_rule = await _try_llm_generate_rule(prompt, domain_hint=domain_hint)
    if llm_rule is not None:
        return web.json_response({"ok": True, "source": "omniroute", "fallback": False, "rule": llm_rule, "routine": llm_rule})
    rule = generate_automation_rule_fallback(prompt, domain_hint=domain_hint)
    return web.json_response({"ok": True, "source": "template_fallback", "fallback": True, "rule": rule, "routine": rule})


@routine_studio_routes.post("/api/v1/launcher/routines/trigger")
async def api_trigger_routine(request: web.Request) -> web.Response:
    uid = _resolve_uid(request)
    if not uid:
        return web.json_response({"error": "Unauthorized"}, status=401)
    try:
        body = await request.json()
        if not isinstance(body, dict):
            raise ValueError("JSON object required")
    except (ValueError, TypeError) as exc:
        return web.json_response({"error": f"Invalid trigger payload: {exc}"}, status=400)

    rid = str(body.get("routine_id") or body.get("playbook_id") or body.get("rule_id") or "").strip()
    inline_rule = body.get("rule") if isinstance(body.get("rule"), dict) else None
    inline_actions = body.get("actions") if isinstance(body.get("actions"), list) else None
    dry_run = bool(body.get("dry_run", False))

    target: dict[str, Any] | None = inline_rule
    if target is None and rid:
        user_env = load_user_routine_envelope(uid, request.app)
        candidates = list(user_env.get("routines") or []) + load_all_routines()
        target = next(
            (r for r in candidates if str(r.get("id") or r.get("routine_id") or r.get("playbook_id") or "") == rid),
            None,
        )
    if target is None and not inline_actions:
        if not rid:
            return web.json_response({"error": "routine_id or rule/actions is required"}, status=400)
        return web.json_response({"error": f"Routine '{rid}' not found"}, status=404)

    actions = list(inline_actions) if inline_actions is not None else list((target or {}).get("actions") or [])
    ha_results: list[dict[str, Any]] = []
    for act in actions:
        if not isinstance(act, dict):
            continue
        if act.get("t") == "ha" and act.get("d") and act.get("s"):
            data = dict(act.get("data") or {})
            if act.get("dev"):
                data.setdefault("entity_id", str(act["dev"]))
            ha_results.append(await _dispatch_ha_service(str(act["d"]), str(act["s"]), data, dry_run=dry_run))
        elif isinstance(act.get("service"), str) and "." in act["service"]:
            dom, svc = act["service"].split(".", 1)
            params = dict(act.get("params") or {})
            if act.get("target"):
                params.setdefault("entity_id", str(act["target"]))
            ha_results.append(await _dispatch_ha_service(dom, svc, params, dry_run=dry_run))

    triggered_at = time.time()
    eff_id = rid or str((target or {}).get("id") or "inline")
    if target is not None and not dry_run and (target.get("playbook_id") or target.get("routine_id")):
        target["hits"] = int(target.get("hits") or 0) + 1
        target["last_triggered_at"] = triggered_at
        save_routine(target)

    return web.json_response(
        {
            "ok": True,
            "routine_id": eff_id,
            "name": str((target or {}).get("name") or eff_id),
            "status": "dry_run" if dry_run else "triggered",
            "ha_dispatches": ha_results,
            "action_count": len(actions),
            "executed_stage1": (target or {}).get("stage1_action", "direct_dispatch"),
            "queued_steps": list((target or {}).get("stage2_continuation") or []),
            "triggered_at": triggered_at,
        }
    )


def register_routine_routes(
    app: web.Application,
    *,
    data_dir: Path | str | None = None,
    allow_header_uid: bool = False,
) -> None:
    """Register routine fleet sync, AI rule generation, and HA trigger routes on an aiohttp app."""
    if data_dir is not None:
        app[KEY_ROUTINES_DATA_DIR] = str(data_dir)
    if allow_header_uid:
        app[KEY_ALLOW_HEADER_UID] = True
    app.router.add_routes(routine_studio_routes)
