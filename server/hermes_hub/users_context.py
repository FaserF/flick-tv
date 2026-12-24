"""Canonical Hermes topic classification and dynamic Du-Form user context builder."""

from __future__ import annotations

import logging
import re
from datetime import datetime
from typing import Any
from zoneinfo import ZoneInfo

try:
    from faserf_ai_core.topics import CANONICAL_TOPICS as _CORE_TOPICS
    from faserf_ai_core.topics import load_topic_thread_map
except ImportError:  # pragma: no cover - fallback before editable install
    import json
    import os
    from pathlib import Path

    _CORE_TOPICS = {
        "infra": ("Infra & Ops", "🛡️ Infra", "infra-ops"),
        "code": ("Code & Architecture", "💻 Code", "code-architect"),
        "smarthome": ("Smart Home & Media", "🏠 Smart Home", "smarthome-media"),
        "comms": ("Comms & Office", "📬 Comms & Office", "comms-office"),
        "qa": ("QA & Inspection", "🔍 QA", "qa-inspector"),
        "finance": ("Finance, Contracts & Shopping", "💶 Finance", "finance-legal"),
        "devices": ("Devices & Gaming PC", "🎮 Devices", "devices-worker"),
        "commute": ("Health, Commute & Weather", "🚆 Mobility & Wetter", "health-mobility"),
        "janitor": ("Janitor & Self-Healing", "🧹 Janitor", "janitor-sre"),
        "assistant": ("Assistenz & Diverses", "✨ Assistenz", "assistant-general"),
    }

    def load_topic_thread_map() -> dict[str, int]:
        raw = os.getenv("HERMES_TOPIC_IDS_JSON", "").strip()
        if raw:
            try:
                parsed = json.loads(raw)
                if isinstance(parsed, dict):
                    return {str(k): int(v) for k, v in parsed.items() if str(v).isdigit()}
            except (ValueError, TypeError) as exc:
                logging.getLogger("hub.users").debug("Invalid HERMES_TOPIC_IDS_JSON fallback: %s", exc)
        cfg_path = Path(os.getenv("HERMES_CONFIG_YAML", "/hermes-data/config.yaml"))
        if cfg_path.is_file():
            try:
                import yaml

                data = yaml.safe_load(cfg_path.read_text(encoding="utf-8")) or {}
                topics = data.get("telegram_topics") or data.get("topics") or {}
                if isinstance(topics, dict):
                    return {str(k): int(v) for k, v in topics.items() if str(v).isdigit()}
            except (OSError, ValueError, TypeError) as exc:
                logging.getLogger("hub.users").debug("YAML topic config fallback skipped: %s", exc)
        return {}


log = logging.getLogger("hub.users")

CANONICAL_TOPIC_SLUGS: tuple[str, ...] = (
    "infra",
    "code",
    "smarthome",
    "comms",
    "qa",
    "finance",
    "devices",
    "commute",
    "janitor",
    "assistant",
)

TOPIC_ICONS: dict[str, str] = {
    "infra": "Server",
    "code": "Code2",
    "smarthome": "Home",
    "comms": "Mail",
    "qa": "ShieldCheck",
    "finance": "DollarSign",
    "devices": "Monitor",
    "commute": "Activity",
    "janitor": "Wrench",
    "assistant": "Sparkles",
}


def _unpack_topic(spec: Any) -> tuple[str, str, str]:
    if isinstance(spec, dict):
        return (
            str(spec.get("title") or spec.get("name") or ""),
            str(spec.get("badge") or ""),
            str(spec.get("agent_key") or spec.get("slug") or ""),
        )
    if isinstance(spec, (tuple, list)) and len(spec) >= 3:
        return str(spec[0]), str(spec[1]), str(spec[2])
    title = str(getattr(spec, "title", "") or getattr(spec, "name", ""))
    badge = str(getattr(spec, "badge", ""))
    agent_key = str(getattr(spec, "agent_key", ""))
    return title, badge, agent_key


def get_canonical_topics() -> list[dict[str, Any]]:
    """Return the 10 canonical Hermes topics enriched with env/YAML-bound Telegram thread IDs."""
    thread_map = load_topic_thread_map()
    result: list[dict[str, Any]] = []
    for slug in CANONICAL_TOPIC_SLUGS:
        spec = _CORE_TOPICS.get(slug) if isinstance(_CORE_TOPICS, dict) else None
        title, badge, agent_key = _unpack_topic(spec) if spec is not None else (slug.title(), slug, f"{slug}-agent")
        tid = int(thread_map.get(slug, 0) or 0)
        result.append(
            {
                "slug": slug,
                "name": title,
                "title": title,
                "department": title,
                "persona": f"Hermes · {title}",
                "persona_name": f"Hermes · {title}",
                "badge": badge,
                "agent_key": agent_key,
                "icon": TOPIC_ICONS.get(slug, "Sparkles"),
                "telegram_topic_id": tid,
                "thread_id": tid or slug,
            }
        )
    return result


def get_telegram_staff_topics() -> dict[int, dict[str, str]]:
    """Build dynamic thread_id -> topic metadata map strictly from env/YAML config."""
    out: dict[int, dict[str, str]] = {}
    for entry in get_canonical_topics():
        tid = int(entry["telegram_topic_id"] or 0)
        if tid > 0:
            out[tid] = {
                "slug": str(entry["slug"]),
                "name": str(entry["title"]),
                "persona": str(entry["persona"]),
                "badge": str(entry["badge"]),
                "agent_key": str(entry["agent_key"]),
            }
    return out


TELEGRAM_STAFF_TOPICS: dict[int, dict[str, str]] = get_telegram_staff_topics()


def detect_topic_slug(text: str) -> str:
    """Classify natural-language text into one of the 10 canonical Hermes topic slugs."""
    t = (text or "").lower()
    if re.search(
        r"\b(server|docker|komodo|host|vm|ubuntu|shielddns|tailscale|ip|cpu|ram|disk|speicher|reboot|port)\b", t
    ):
        return "infra"
    if re.search(
        r"\b(code|git|pull|pr|branch|merge|python|typescript|dockerfile|bug|issue|repo|commit|ci|action|vector|rag|pgvector|embedding)\b",
        t,
    ):
        return "code"
    if re.search(
        r"\b(sbahn|s-bahn|zorneding|starnberg|pendeln|commute|bahn|zug|abfahrt|fit|schlaf|schritte|gesundheit|wetter|dwd|regen)\b",
        t,
    ):
        return "commute"
    if re.search(
        r"\b(film|movie|serie|jellyfin|sonarr|radarr|media|music|spotify|track|album|download|tv|licht|lampe|smart|home|ha|klima|heizung|steckdose)\b",
        t,
    ):
        return "smarthome"
    if re.search(r"\b(briefing|mail|termin|kalender|event|office|nachricht|whatsapp|telegram)\b", t):
        return "comms"
    if re.search(r"\b(qa|test|pytest|check|lint|inspect|fehler|warnung|log|audit)\b", t):
        return "qa"
    if re.search(
        r"\b(finance|geld|rechnung|vertrag|aktie|trade|republic|trading212|alpaca|portfolio|dividende|sparplan|passive|income|shorts|bank|revolut|allianz|shopping|mydealz|pepper)\b",
        t,
    ):
        return "finance"
    if re.search(r"\b(device|phone|pixel|handy|gaming|pc|rtx|3060|desktop-node|dell|adb)\b", t):
        return "devices"
    if re.search(r"\b(janitor|sre|cleanup|bereinigung|temp|cache|heal|recovery|self-healing)\b", t):
        return "janitor"
    return "assistant"


def detect_topic_id(text: str) -> int:
    """Resolve natural-language text to the configured numeric Telegram topic ID (0 if unbound)."""
    slug = detect_topic_slug(text)
    return int(load_topic_thread_map().get(slug, 0) or 0)


def build_dynamic_context(
    user_id: str,
    stats: dict[str, Any],
    sessions: list[dict[str, Any]],
    jobs: list[dict[str, Any]],
    agents: list[dict[str, Any]],
    containers: list[dict[str, Any]],
    ha_status: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Compute time-of-day, incident state, priority cards, and smart actions in informal Du-Form."""
    from .users import filter_sessions_for_user, get_user_profile

    profile = get_user_profile(user_id)
    perms = profile["permissions"]
    fname = profile["first_name"]
    try:
        now = datetime.now(ZoneInfo("Europe/Berlin"))
    except Exception:
        now = datetime.now()
    hour = now.hour
    day_de = {
        "Monday": "Montag",
        "Tuesday": "Dienstag",
        "Wednesday": "Mittwoch",
        "Thursday": "Donnerstag",
        "Friday": "Freitag",
        "Saturday": "Samstag",
        "Sunday": "Sonntag",
    }.get(now.strftime("%A"), now.strftime("%A"))

    if 5 <= hour < 11:
        phase, greet, sub = "morning", f"Guten Morgen, {fname}", f"{day_de}-Briefing · Systemcheck & Tagesplanung"
    elif 11 <= hour < 14:
        phase, greet, sub = "midday", f"Hallo {fname}", f"{day_de} Mittag · Aktive Workflows & Fortschritt"
    elif 14 <= hour < 18:
        phase, greet, sub = "afternoon", f"Hi {fname}", f"{day_de} Nachmittag · Fokus & Infrastruktur-Ops"
    elif 18 <= hour < 23:
        phase, greet, sub = "evening", f"Guten Abend, {fname}", f"{day_de} Abend · Rückblick, Smart Home & Digest"
    else:
        phase, greet, sub = "night", f"Nachtschicht, {fname}", f"{day_de} Nachtmodus · Watchdog & Hintergrundjobs aktiv"

    down_containers = [c.get("name", "?") for c in containers if str(c.get("state", "")).lower() != "running"]
    failing_jobs = [j for j in jobs if j.get("last_error") and j.get("enabled", True)]
    attention_agents = [a for a in agents if a.get("requiresAttention") or a.get("status") == "error"]
    running_agents = [a for a in agents if a.get("status") in ("running", "initializing")]

    user_sessions = filter_sessions_for_user(sessions, user_id)
    last_session = user_sessions[0] if user_sessions else None
    last_topic = (last_session.get("title") or last_session.get("preview") or "")[:65] if last_session else ""

    if (down_containers or failing_jobs) and perms["view_telemetry"]:
        mode = "incident"
        sub = f"⚠️ FOKUS STÖRUNG · {len(down_containers)} Container down, {len(failing_jobs)} Cron-Fehler"
    elif (attention_agents or running_agents) and perms["manage_paseo"]:
        mode = "coding"
        sub = f"⚡ DEV-FOKUS · {len(running_agents)} aktive Agenten ({len(attention_agents)} warten auf dich)"
    else:
        mode = phase

    priorities: list[dict[str, Any]] = []
    if perms["view_telemetry"] and down_containers:
        names = ", ".join(down_containers[:4])
        priorities.append(
            {
                "id": "containers-down",
                "severity": "critical",
                "title": f"{len(down_containers)} Docker-Container inaktiv",
                "detail": names,
                "action_label": "Auto-Heal starten",
                "action_prompt": f"Prüfe, warum diese Container down sind, und starte sie über Komodo neu: {names}",
            }
        )
    if perms["view_telemetry"] and failing_jobs:
        jnames = ", ".join(str(j.get("name", "?")) for j in failing_jobs[:3])
        priorities.append(
            {
                "id": "cron-failing",
                "severity": "warning",
                "title": f"{len(failing_jobs)} Cron-Job(s) fehlgeschlagen",
                "detail": f"{jnames}: {str(failing_jobs[0].get('last_error', ''))[:80]}",
                "action_label": "Fehler analysieren",
                "action_prompt": f"Analysiere die fehlgeschlagenen Cron-Jobs ({jnames}) und behebe die Ursache.",
            }
        )
    if perms["manage_paseo"] and attention_agents:
        a0 = attention_agents[0]
        priorities.append(
            {
                "id": "paseo-attention",
                "severity": "warning",
                "title": f"{len(attention_agents)} Agent(en) warten auf deine Prüfung",
                "detail": f"{a0.get('title') or a0.get('id')}: {a0.get('attentionReason') or 'Wartet auf Freigabe'}",
                "action_label": "Prüfen",
                "action_prompt": f"Prüfe den Agenten '{a0.get('title')}' und kläre die offene Frage.",
                "agent_id": a0.get("id"),
            }
        )
    if last_session and last_topic:
        priorities.append(
            {
                "id": "continue-session",
                "severity": "info",
                "title": "Letzte Unterhaltung fortsetzen",
                "detail": f"Zuletzt besprochen: '{last_topic}'",
                "action_label": "Fortsetzen",
                "session_id": last_session.get("id"),
                "action_prompt": f"Lass uns an unsere letzte Unterhaltung anknüpfen: {last_topic}",
            }
        )

    try:
        from .suggestions import build_smart_suggestions

        suggestions = build_smart_suggestions(
            user_perms=perms,
            hour=hour,
            down_containers=down_containers,
            failing_jobs=failing_jobs,
            running_agents=running_agents,
            last_topic=last_topic,
            ha_status=ha_status,
        )
    except Exception as exc:
        log.warning("Dynamic suggestions builder fallback: %s", exc)
        suggestions = []

    seen: set[str] = set()
    unique_suggestions = []
    for s_item in suggestions:
        key = s_item.get("label", "")
        if key not in seen:
            seen.add(key)
            unique_suggestions.append(s_item)

    return {
        "user": profile,
        "mode": mode,
        "phase": phase,
        "weekday": day_de,
        "greeting": greet,
        "subtitle": sub,
        "priorities": priorities[:4],
        "suggestions": unique_suggestions[:5],
        "last_session_id": last_session.get("id") if last_session else None,
        "last_session_title": last_topic or None,
        "topics": get_canonical_topics(),
    }
