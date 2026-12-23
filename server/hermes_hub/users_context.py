"""Telegram staff topic classification and dynamic user context builder."""

from __future__ import annotations

import logging
import re
from datetime import datetime
from zoneinfo import ZoneInfo

log = logging.getLogger("hub.users")

TELEGRAM_STAFF_TOPICS: dict[int, dict[str, str]] = {
    305744: {"name": "Infra & Ops", "persona": "Lucas Vance (Hermes) · Infra & Ops", "badge": "🛡️ Infra"},
    305746: {
        "name": "Code & Architecture",
        "persona": "Elena Rostova & Kira Vance (Hermes) · Code & RAG",
        "badge": "💻 Code",
    },
    305748: {
        "name": "Smart Home & Media",
        "persona": "Marcus Thorne (Hermes) · Smart Home & Media",
        "badge": "🏠 Smart Home & Media",
    },
    305750: {
        "name": "Comms & Office",
        "persona": "Sarah Jenkins (Hermes) · Comms & Office",
        "badge": "📬 Office & Comms",
    },
    305752: {"name": "QA & Inspection", "persona": "David Chen (Hermes) · QA & Inspection", "badge": "🔍 QA"},
    307357: {"name": "Finance & Contracts", "persona": "Alexander Wolf (Hermes) · Finance", "badge": "💶 Finance"},
    307359: {
        "name": "Health & Mobility",
        "persona": "Marcus Thorne (Hermes) · Health & Commute",
        "badge": "🚆 Health & Mobility",
    },
    307361: {"name": "Devices & Gaming PC", "persona": "Viktor Steele (Hermes) · Devices", "badge": "🎮 Gaming PC"},
    307363: {"name": "Janitor & SRE", "persona": "Felix SRE (Hermes) · Janitor", "badge": "🧹 Janitor SRE"},
    311642: {
        "name": "Assistenz & Diverses",
        "persona": "Clara Oswald (Hermes) · Executive Assistenz",
        "badge": "✨ Assistenz",
    },
}


def detect_topic_id(text: str) -> int:
    """Classify natural language text into Telegram topic thread IDs for the specialized staff personas."""
    t = (text or "").lower()
    if re.search(
        r"\b(server|docker|komodo|host|vm|ubuntu|shielddns|tailscale|ip|cpu|ram|disk|speicher|reboot|port)\b", t
    ):
        return 305744  # TOPIC_INFRA_OPS
    if re.search(
        r"\b(code|git|pull|pr|branch|merge|python|typescript|dockerfile|bug|issue|repo|commit|ci|action|vector|rag|pgvector|embedding)\b",
        t,
    ):
        return 305746  # TOPIC_CODE
    if re.search(
        r"\b(sbahn|s-bahn|zorneding|starnberg|pendeln|commute|bahn|zug|abfahrt|fit|schlaf|schritte|gesundheit|wetter|dwd|regen)\b",
        t,
    ):
        return 307359  # TOPIC_HEALTH_MOBILITY
    if re.search(
        r"\b(film|movie|serie|jellyfin|sonarr|radarr|media|music|spotify|track|album|download|tv|licht|lampe|smart|home|ha|klima|heizung|steckdose)\b",
        t,
    ):
        return 305748  # TOPIC_SMARTHOME_MEDIA
    if re.search(r"\b(briefing|mail|termin|kalender|event|office|nachricht|whatsapp|telegram)\b", t):
        return 305750  # TOPIC_COMMS_OFFICE
    if re.search(r"\b(qa|test|pytest|check|lint|inspect|fehler|warnung|log|audit)\b", t):
        return 305752  # TOPIC_QA
    if re.search(
        r"\b(finance|geld|rechnung|vertrag|aktie|trade|republic|trading212|alpaca|portfolio|dividende|sparplan|passive|income|shorts|bank|revolut|allianz|shopping|mydealz|pepper)\b",
        t,
    ):
        return 307357  # TOPIC_FINANCE
    if re.search(r"\b(device|phone|pixel|handy|gaming|pc|rtx|3060|desktop-node|dell|adb)\b", t):
        return 307361  # TOPIC_DEVICES
    if re.search(r"\b(janitor|sre|cleanup|bereinigung|temp|cache|heal|recovery|self-healing)\b", t):
        return 307363  # TOPIC_JANITOR
    return 311642  # TOPIC_ASSISTANT_GENERAL default for uncategorized / fallback


def build_dynamic_context(
    user_id: str,
    stats: dict,
    sessions: list[dict],
    jobs: list[dict],
    agents: list[dict],
    containers: list[dict],
    ha_status: dict | None = None,
) -> dict:
    """Compute time-of-day, incident state, priority cards, and smart contextual actions for the user."""
    from .users import filter_sessions_for_user, get_user_profile

    profile = get_user_profile(user_id)
    perms = profile["permissions"]
    fname = profile["first_name"]

    try:
        now = datetime.now(ZoneInfo("Europe/Berlin"))
    except Exception:
        now = datetime.now()
    hour = now.hour
    weekday = now.strftime("%A")
    day_de = {
        "Monday": "Montag",
        "Tuesday": "Dienstag",
        "Wednesday": "Mittwoch",
        "Thursday": "Donnerstag",
        "Friday": "Freitag",
        "Saturday": "Samstag",
        "Sunday": "Sonntag",
    }.get(weekday, weekday)

    if 5 <= hour < 11:
        phase, greet = "morning", f"Good morning, {fname}"
        sub = f"{weekday} Briefing · System boot & daily planning"
    elif 11 <= hour < 14:
        phase, greet = "midday", f"Good day, {fname}"
        sub = f"{weekday} Midday · Active workflows & agent progress"
    elif 14 <= hour < 18:
        phase, greet = "afternoon", f"Good afternoon, {fname}"
        sub = f"{weekday} Afternoon · Deep work & infrastructure ops"
    elif 18 <= hour < 23:
        phase, greet = "evening", f"Good evening, {fname}"
        sub = f"{weekday} Evening · Wrap-up, smart home & reviews"
    else:
        phase, greet = "night", f"Night Shift, {fname}"
        sub = f"{weekday} Night Mode · Watchdog & background processes active"

    down_containers = [c.get("name", "?") for c in containers if str(c.get("state", "")).lower() != "running"]
    failing_jobs = [j for j in jobs if j.get("last_error") and j.get("enabled", True)]
    attention_agents = [a for a in agents if a.get("requiresAttention") or a.get("status") == "error"]
    running_agents = [a for a in agents if a.get("status") in ("running", "initializing")]

    user_sessions = filter_sessions_for_user(sessions, user_id)
    last_session = user_sessions[0] if user_sessions else None
    last_topic = (last_session.get("title") or last_session.get("preview") or "")[:65] if last_session else ""

    if (down_containers or failing_jobs) and perms["view_telemetry"]:
        mode = "incident"
        sub = f"⚠️ INCIDENT FOCUS · {len(down_containers)} container(s) down, {len(failing_jobs)} cron error(s)"
    elif (attention_agents or running_agents) and perms["manage_paseo"]:
        mode = "coding"
        sub = f"⚡ DEV FOCUS · {len(running_agents)} active Paseo agent(s) ({len(attention_agents)} awaiting input)"
    else:
        mode = phase

    priorities: list[dict] = []
    if perms["view_telemetry"] and down_containers:
        priorities.append(
            {
                "id": "containers-down",
                "severity": "critical",
                "title": f"{len(down_containers)} Docker container(s) inactive",
                "detail": ", ".join(down_containers[:4]),
                "action_label": "Auto-Heal",
                "action_prompt": f"Inspect why the following containers are down and recover them via Komodo: {', '.join(down_containers[:4])}",
            }
        )
    if perms["view_telemetry"] and failing_jobs:
        jnames = ", ".join(str(j.get("name", "?")) for j in failing_jobs[:3])
        priorities.append(
            {
                "id": "cron-failing",
                "severity": "warning",
                "title": f"{len(failing_jobs)} Cron job(s) failing",
                "detail": f"{jnames}: {str(failing_jobs[0].get('last_error', ''))[:80]}",
                "action_label": "Analyze Failure",
                "action_prompt": f"Analyze failing cron jobs ({jnames}) and resolve the root cause.",
            }
        )
    if perms["manage_paseo"] and attention_agents:
        a0 = attention_agents[0]
        priorities.append(
            {
                "id": "paseo-attention",
                "severity": "warning",
                "title": f"{len(attention_agents)} Paseo agent(s) require review",
                "detail": f"{a0.get('title') or a0.get('id')}: {a0.get('attentionReason') or 'Awaiting user decision'}",
                "action_label": "Review Agent",
                "action_prompt": f"Review Paseo agent '{a0.get('title')}' and clarify the open question.",
                "agent_id": a0.get("id"),
            }
        )
    if last_session and last_topic:
        priorities.append(
            {
                "id": "continue-session",
                "severity": "info",
                "title": "Resume previous session seamlessly",
                "detail": f"Recently discussed: '{last_topic}'",
                "action_label": "Continue",
                "session_id": last_session.get("id"),
                "action_prompt": f"Let's continue from our previous session: {last_topic}",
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

    seen = set()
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
    }
