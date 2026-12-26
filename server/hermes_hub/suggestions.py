"""Intelligent Contextual Suggestion & Dynamic Action Engine.

Synthesizes real-time Home Assistant states, vector-memory topics, Paseo coding jobs,
and system telemetry to produce live, context-aware suggestions with interactive
Telegram-style inline selection options.
"""

from __future__ import annotations

import json
import logging
import os
import time
from typing import Any

from .smart_home import render_ha_template

log = logging.getLogger("hub.suggestions")

_HA_CACHE: dict[str, Any] = {"ts": 0.0, "data": {}}
_HA_CACHE_TTL = 15.0  # seconds


def load_active_open_loops() -> list[dict[str, Any]]:
    """Load unresolved open loops from Hermes World-State Ledger state files."""
    for path in (
        os.getenv("OPEN_LOOPS_STATE_PATH", ""),
        os.path.join(os.getenv("HERMES_DATA_DIR", "/hermes-data"), "scripts/state/open_loops_ledger.json"),
        "/opt/data/scripts/state/open_loops_ledger.json",
        os.path.join(
            os.path.dirname(os.path.abspath(__file__)),
            "..",
            "personal",
            "hermes",
            "scripts",
            "state",
            "open_loops_ledger.json",
        ),
    ):
        if path and os.path.isfile(path):
            try:
                with open(path, encoding="utf-8") as fh:
                    data = json.load(fh)
                items = [v for v in (data.get("loops") or {}).values() if v.get("status") == "open"]
                items.sort(key=lambda x: str(x.get("updated_at", "")), reverse=True)
                return items[:4]
            except Exception:
                continue
    return []


async def query_live_ha_context() -> dict[str, Any]:
    """Query real-time status of lights, active media, and PC power from Home Assistant."""
    now = time.time()
    if _HA_CACHE["data"] and (now - _HA_CACHE["ts"] < _HA_CACHE_TTL):
        return _HA_CACHE["data"]

    import os

    pc_entity = os.getenv("DESKTOP_POWER_ENTITY", "input_boolean.desktop_power")
    template = (
        "{% set on_lights_all = states.light | selectattr('state','eq','on')"
        " | rejectattr('entity_id','search','_segment_')"
        " | list %}"
        "{% set on_lights_vis = on_lights_all | rejectattr('entity_id','is_hidden_entity') | list %}"
        "{% set on_lights = on_lights_vis | map(attribute='name') | list %}"
        "{% set on_light_ids = on_lights_vis | map(attribute='entity_id') | list %}"
        f"{{% set pc = states('{pc_entity}') %}}"
        "{% set media = states.media_player | selectattr('state','in',['playing','paused']) | map(attribute='name') | list %}"
        "{% set media_ids = states.media_player | selectattr('state','in',['playing','paused']) | map(attribute='entity_id') | list %}"
        "lights={{ on_lights | join(';;;') }}|||light_ids={{ on_light_ids | join(';;;') }}|||pc={{ pc }}|||media={{ media | join(';;;') }}|||media_ids={{ media_ids | join(';;;') }}"
    )

    try:
        res_str = await render_ha_template(template, timeout_sec=3.5)
        if res_str:
            parts = dict(part.split("=", 1) for part in res_str.split("|||") if "=" in part)
            from .ha_alert_enricher import is_noisy_light_entity

            raw_lights = [x for x in parts.get("lights", "").split(";;;") if x]
            raw_light_ids = [x for x in parts.get("light_ids", "").split(";;;") if x]
            clean_lights: list[str] = []
            clean_light_ids: list[str] = []
            for idx, lname in enumerate(raw_lights):
                lid = raw_light_ids[idx] if idx < len(raw_light_ids) else ""
                if is_noisy_light_entity(lid, lname):
                    continue
                clean_lights.append(lname)
                if lid:
                    clean_light_ids.append(lid)
            parsed = {
                "lights": clean_lights,
                "light_ids": clean_light_ids,
                "pc_power": parts.get("pc", "off") == "on",
                "media": [x for x in parts.get("media", "").split(";;;") if x],
                "media_ids": [x for x in parts.get("media_ids", "").split(";;;") if x],
            }
            _HA_CACHE.update(ts=now, data=parsed)
            return parsed
    except Exception as exc:
        log.debug("Live HA context evaluation skipped: %s", exc)

    return _HA_CACHE.get("data") or {
        "lights": [],
        "light_ids": [],
        "pc_power": False,
        "media": [],
        "media_ids": [],
    }


def build_smart_suggestions(
    user_perms: dict[str, bool],
    hour: int,
    down_containers: list[str],
    failing_jobs: list[dict[str, Any]],
    running_agents: list[dict[str, Any]],
    last_topic: str = "",
    ha_status: dict[str, Any] | None = None,
) -> list[dict[str, Any]]:
    """Synthesize dynamic vector and live status aware suggestions with inline option choices."""
    suggestions: list[dict[str, Any]] = []
    ha = ha_status or {}
    active_lights = ha.get("lights", [])
    active_media = ha.get("media", [])
    pc_on = ha.get("pc_power", False)

    # 0. Open Loops & Pre-Work Decisions (Highest Cognitive Priority)
    for lp in load_active_open_loops()[:2]:
        title = str(lp.get("title", "Open Task"))[:28]
        summary = str(lp.get("summary", ""))[:160]
        lid = str(lp.get("loop_id", "open_loop"))
        suggestions.append(
            {
                "icon": "⚡",
                "label": f"Loop: {title}",
                "prompt": f"Execute prepared solution for open loop '{lp.get('title')}' ({lid}): {summary}",
                "tone": "emerald",
                "action_id": f"open_loop_{lid}",
                "options": [
                    {"text": "🚀 Run Now", "prompt": f"Execute open loop {lid} ('{lp.get('title')}') now"},
                    {"text": "✅ Mark Done", "prompt": f"Mark open loop {lid} as resolved"},
                ],
            }
        )

    # 1. Critical Docker / Incident Recovery
    if down_containers and user_perms.get("view_telemetry", False):
        suggestions.append(
            {
                "icon": "🚨",
                "label": f"Heal {down_containers[0]}",
                "prompt": f"Inspect logs for {down_containers[0]} and recover service via Komodo.",
                "tone": "danger",
                "action_id": "heal_container",
                "options": [
                    {"text": "🔄 Restart Container", "prompt": f"Restart {down_containers[0]} via Komodo API"},
                    {"text": "📜 View Logs", "prompt": f"Show last 40 log lines for {down_containers[0]}"},
                    {"text": "🔍 Diagnose All", "prompt": "Check status of all inactive containers in stack"},
                ],
            }
        )

    # 2. Failing Cron Jobs
    if failing_jobs and user_perms.get("manage_cron", False):
        jname = failing_jobs[0].get("name", "cron")
        suggestions.append(
            {
                "icon": "⚠️",
                "label": f"Fix Cron: {jname}",
                "prompt": f"Diagnose failure in cron job '{jname}' and suggest remediation.",
                "tone": "warning",
                "action_id": "fix_cron",
                "options": [
                    {"text": "⚡ Re-run Now", "prompt": f"Trigger immediate execution of {jname}"},
                    {"text": "📊 Trace Error", "prompt": f"Analyze last error for {jname}"},
                ],
            }
        )

    # 3. Active Coding Agents / Paseo
    if running_agents and user_perms.get("manage_paseo", False):
        suggestions.append(
            {
                "icon": "💻",
                "label": f"Status of {len(running_agents)} Paseo Agent(s)",
                "prompt": "What is the current progress and status of active Paseo coding agents?",
                "tone": "cyan",
                "action_id": "paseo_status",
                "options": [
                    {"text": "📋 Summary", "prompt": "Give me a summary of all active coding tasks"},
                    {"text": "🛑 Pause All", "prompt": "Pause all active Paseo workers"},
                ],
            }
        )

    # 4. Live Home Assistant Entity Controls
    if active_lights:
        suggestions.append(
            {
                "icon": "💡",
                "label": f"{len(active_lights)} Light(s) On",
                "prompt": "Which lights are currently on and turn off unnecessary ones.",
                "tone": "emerald",
                "action_id": "lights_control",
                "options": [
                    {"text": "🌑 All Lights Off", "prompt": "Turn off all lights in the house via Home Assistant"},
                    {"text": "🛋️ Dim Living Room", "prompt": "Dim living room lights to 25%"},
                    {"text": "✨ Cozy Mood", "prompt": "Set living room to cozy evening ambient lighting"},
                ],
            }
        )
    else:
        # Time-appropriate lighting suggestion
        if 17 <= hour or hour < 5:
            suggestions.append(
                {
                    "icon": "💡",
                    "label": "Turn On Evening Lights",
                    "prompt": "Turn on living room lights and LED ambient strips to warm light.",
                    "tone": "cyan",
                    "action_id": "lights_evening",
                    "options": [
                        {"text": "🛋️ Living Room On", "prompt": "Turn on living room light"},
                        {"text": "🌈 Warm White LEDs", "prompt": "Activate LED ambient strips in living room"},
                    ],
                }
            )

    # 5. Live Media Control
    if active_media:
        mname = active_media[0]
        suggestions.append(
            {
                "icon": "📺",
                "label": f"Playing: {mname[:20]}",
                "prompt": f"Pause or control playback on {mname}.",
                "tone": "cyan",
                "action_id": "media_control",
                "options": [
                    {"text": "⏯️ Pause / Play", "prompt": f"Toggle pause/play on {mname}"},
                    {"text": "🔉 Volume Down", "prompt": f"Lower volume on {mname}"},
                    {"text": "⏹️ Stop", "prompt": f"Stop playback on {mname}"},
                ],
            }
        )

    # 6. Gaming PC Worker Status (desktop-node)
    if pc_on:
        suggestions.append(
            {
                "icon": "🎮",
                "label": "Gaming PC Online",
                "prompt": "What is the current GPU/CPU load on desktop-node (RTX 3060)?",
                "tone": "emerald",
                "action_id": "gaming_pc_status",
                "options": [
                    {"text": "📊 GPU & VRAM", "prompt": "Show detailed GPU utilization and VRAM for RTX 3060"},
                    {"text": "💤 Sleep Mode", "prompt": "Shut down desktop-node or turn off desk power"},
                ],
            }
        )
    else:
        suggestions.append(
            {
                "icon": "🎮",
                "label": "Start Gaming PC",
                "prompt": "Would you like to boot desktop-node (RTX 3060 Worker) via WoL and Desk Power?",
                "tone": "default",
                "action_id": "gaming_pc_start",
                "options": [
                    {"text": "⚡ WoL Boot", "prompt": "Wake desktop-node via Wake-on-LAN and enable desk power"},
                    {"text": "🔌 Power Only", "prompt": "Turn on the configured desktop power switch"},
                ],
            }
        )

    # 7. Passive Income, Wealth & Commute Autopilot
    if 6 <= hour <= 9 or 15 <= hour <= 18:
        suggestions.append(
            {
                "icon": "🚆",
                "label": "Commute & Weather Check",
                "prompt": "How are upcoming local transit departures and the weather forecast?",
                "tone": "cyan",
                "action_id": "commute_check",
                "options": [
                    {
                        "text": "🚆 Departures",
                        "prompt": "Show upcoming transit departures for the configured commute route",
                    },
                    {
                        "text": "🌦️ Weather Forecast",
                        "prompt": "What is the weather forecast today for my configured location?",
                    },
                ],
            }
        )
    suggestions.append(
        {
            "icon": "📈",
            "label": "Passive Income & Portfolio",
            "prompt": "Give me the current status of SentinelTrader (Trading 212, Alpaca, Trade Republic) and the YouTube Shorts pipeline.",
            "tone": "emerald",
            "action_id": "passive_income_status",
            "options": [
                {
                    "text": "💶 Trading & Portfolio",
                    "prompt": "Show performance & signals for Trading 212, Alpaca & Trade Republic",
                },
                {"text": "🎬 YouTube Shorts", "prompt": "Show status of the Faceless Documentary Shorts pipeline"},
                {
                    "text": "🧠 Vector Setups",
                    "prompt": "Which trading setups currently have the highest vector confidence?",
                },
            ],
        }
    )
    suggestions.append(
        {
            "icon": "📬",
            "label": "Mail, Calendar & Fleet",
            "prompt": "Check inboxes (M365, Gmail, Yahoo), calendar appointments, Paperless documents, and GitHub PRs.",
            "tone": "cyan",
            "action_id": "mail_and_lifestyle_check",
            "options": [
                {
                    "text": "✉️ Mail & Drafts",
                    "prompt": "Check M365, Gmail, and Yahoo for urgent emails and pending reply drafts",
                },
                {"text": "🍲 Recipes & Deals", "prompt": "Suggest a recipe and check local grocery store deals"},
                {
                    "text": "🐙 GitHub & Fleet",
                    "prompt": "Check FaserF GitHub repos, open PRs, and AGY Fleet / Paseo status",
                },
            ],
        }
    )

    # 8. Resume Discussion / Vector memory continuation
    if last_topic:
        clean = last_topic.replace("\n", " ").strip()
        suggestions.append(
            {
                "icon": "🔄",
                "label": f"Resume: {clean[:22]}…",
                "prompt": f"Let's continue from our previous discussion: {clean}",
                "tone": "cyan",
                "action_id": "resume_topic",
                "options": [
                    {"text": "▶️ Continue", "prompt": f"Let's proceed with: {clean}"},
                    {"text": "📝 Summarize", "prompt": f"Briefly summarize the current state of '{clean}'"},
                ],
            }
        )

    # 8. SRE Proactive Diagnostic
    if user_perms.get("view_telemetry", False):
        suggestions.append(
            {
                "icon": "🛡️",
                "label": "System & Mesh Check",
                "prompt": "Check the health of all Docker containers, cron jobs, ShieldDNS, and worker nodes.",
                "tone": "default",
                "action_id": "system_check",
                "options": [
                    {"text": "🌐 Mesh Health", "prompt": "Run full health check across all 17 nodes"},
                    {"text": "🔒 ShieldDNS Check", "prompt": "Show blocked domains and DNS latency"},
                ],
            }
        )

    # Deduplicate by label and cap at 6
    seen: set[str] = set()
    result: list[dict[str, Any]] = []
    for s in suggestions:
        lbl = s.get("label", "")
        if lbl not in seen:
            seen.add(lbl)
            result.append(s)

    return result[:6]
