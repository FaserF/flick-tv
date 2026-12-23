"""Pure intent classification constants, prompts, and heuristic fallback rules."""

from __future__ import annotations

import re

# Intent enum string constants
INTENT_WEB_SEARCH = "WEB_SEARCH"
INTENT_SMART_HOME = "SMART_HOME"
INTENT_CODING = "CODING"
INTENT_DEVICE_CONTROL = "DEVICE_CONTROL"
INTENT_MCP_ACTION = "MCP_ACTION"
INTENT_TIMER = "TIMER"
INTENT_MINI_APP = "MINI_APP"
INTENT_CONVERSATIONAL_RAG = "CONVERSATIONAL_RAG"

# Prompt 1 Dimensions & Hardware Targets
HW_DELL = "build-worker"
HW_GAMING_PC = "gaming-pc"
HW_LENOVO = "lenovo-laptop"
HW_JULES = "build-worker"  # Google Jules sunset -> routed to Dell Precision Worker
HW_LOCAL_ORACLE = "primary-node"

TASK_CODE_REFACTORING = "code_refactoring"
TASK_SRE_DIAGNOSTICS = "sre_diagnostics"
TASK_SMART_HOME_CONTROL = "smart_home_control"
TASK_MEDIA_STREAMING = "media_streaming"
TASK_FINANCIAL_ANALYSIS = "financial_analysis"
TASK_GENERAL_RAG = "general_rag"

ROUTING_PROMPT = """You are Hermes' ultra-fast intent classification Mini-AI.
Analyze the user's input and classify across:
1. Category: WEB_SEARCH, SMART_HOME, TIMER, MINI_APP, CODING, DEVICE_CONTROL, MCP_ACTION, CONVERSATIONAL_RAG
   - TIMER: timers, alarms, reminders, listing/cancelling/stopping timers.
   - MINI_APP: user asks to open, show, or navigate to a Hermes Mini App (smart_home_media, finance, hermes_music, coding_fleet, briefings_news, knowledge_memory, game_seerr, shop_studio, automations, control_center, remote_devices, team_agora, omnidesk, central_settings).
2. Task Category: code_refactoring, sre_diagnostics, smart_home_control, media_streaming, financial_analysis, general_rag
3. Urgency: sync (interactive response <=10s) or async_dag (heavy background execution)
4. Hardware Placement: build-worker (heavy Docker/pytest/DinD), gaming-pc (GPU training/Win32/UIA), lenovo-laptop (portable ThinkPad work notebook), google-jules (cross-repo refactoring/PRs), primary-node (fast state/RAG/control)
5. Mini-App Routing: target_app_id (empty unless MINI_APP or clearly linked) and auto_navigate (true ONLY when user explicitly asks to open/show/switch to an app).

Respond with a strictly valid JSON object in this exact format:
{"intent": "CATEGORY_NAME", "task_category": "code_refactoring|sre_diagnostics|smart_home_control|media_streaming|financial_analysis|general_rag", "confidence": 0.95, "urgency": "sync|async_dag", "target_node": "primary-node|build-worker|gaming-pc|lenovo-laptop|google-jules", "target_app_id": "", "auto_navigate": false, "room_hint": "", "extracted_target": "summary of core subject"}"""


def classify_data_sensitivity(query: str) -> str:
    """Classify query data sensitivity ('strict_private', 'personal', 'public') for routing (C3)."""
    q_low = (query or "").lower()
    if any(
        k in q_low
        for k in (
            "passwort",
            "password",
            "iban",
            "steuer",
            "tax",
            "gehalt",
            "pin",
            "tan",
            "gesundheit",
            "arzt",
            "medical",
            "seed phrase",
            "private key",
        )
    ):
        return "strict_private"
    if any(k in q_low for k in ("depot", "konto", "mail", "kalender", "adresse", "vertrag", "rechnung")):
        return "personal"
    return "public"


def _determine_task_category(q: str, intent: str) -> str:
    """Classify into granular domain task categories for Prompt 1 multi-factor routing."""
    lower = q.lower()
    if any(
        k in lower
        for k in (
            "aktie",
            "portfolio",
            "depot",
            "trading212",
            "alpaca",
            "traderepublic",
            "finanz",
            "dividende",
            "etf",
            "sparer",
        )
    ):
        return TASK_FINANCIAL_ANALYSIS
    if any(
        k in lower for k in ("jellyfin", "stream", "sonarr", "radarr", "serie", "film", "anime", "musik", "ytmusic")
    ):
        return TASK_MEDIA_STREAMING
    if any(
        k in lower
        for k in (
            "sre",
            "docker",
            "container",
            "komodo",
            "logs",
            "cpu",
            "ram",
            "disk",
            "nvme",
            "systemstatus",
            "health",
            "load",
            "server",
        )
    ):
        return TASK_SRE_DIAGNOSTICS
    if intent == INTENT_SMART_HOME or any(
        k in lower for k in ("licht", "lampe", "rollo", "heizung", "temperatur", "schlafzimmer", "wohnzimmer")
    ):
        return TASK_SMART_HOME_CONTROL
    if intent == INTENT_CODING or any(
        k in lower for k in ("code", "refactor", "pytest", "git", "bugfix", "pr", "pull request", "jules")
    ):
        return TASK_CODE_REFACTORING
    return TASK_GENERAL_RAG


def _determine_target_node(q: str, intent: str) -> str:
    """Hardware placement based on system capabilities & workload requirements."""
    lower = q.lower()
    if any(k in lower for k in ("docker build", "pytest", "dind", "test suite", "multi-arch", "compile", "heavy test")):
        return HW_DELL
    if any(
        k in lower
        for k in ("rtx", "3060", "qlora", "vram", "win32", "uia", "desktop automation", "gaming pc", "desktop-node")
    ):
        return HW_GAMING_PC
    if any(
        k in lower
        for k in ("lenovo", "thinkpad", "latitude", "laptop-worker", "notebook-worker", "lenovo-laptop", "notebook")
    ):
        return HW_LENOVO
    if any(k in lower for k in ("jules", "refactor across", "github repo", "pull request", "open pr")):
        return HW_JULES
    if intent == INTENT_CODING and any(k in lower for k in ("docker", "test", "benchmark")):
        return HW_DELL
    return HW_LOCAL_ORACLE


def _fallback_semantic_intent(q: str) -> str:
    """Semantic fallback solely used if Mini-AI upstream connection fails."""
    lower = q.lower()
    if any(k in lower for k in ("such", "google", "recherche", "aktie", "nachrichten", "wetter")):
        return INTENT_WEB_SEARCH
    if any(
        k in lower
        for k in (
            "code",
            "script",
            "programm",
            "git",
            "commit",
            "bugfix",
            "refactor",
            "pytest",
            "jules",
            "pull request",
        )
    ):
        return INTENT_CODING
    if any(
        k in lower
        for k in (
            "licht",
            "lampe",
            "rollo",
            "rollladen",
            "steckdose",
            "heizung",
            "schalte",
            "shisha",
            "kohleanzuender",
            "waschmaschine",
            "airfryer",
            "reiskocher",
            "chefkoch",
            "rezept",
            "squash",
            "phoenix",
        )
    ):
        return INTENT_SMART_HOME
    if any(k in lower for k in ("timer", "wecker", "erinnere mich")):
        return INTENT_TIMER
    if any(k in lower for k in ("lautst", "stumm", "mute", "handy suchen")):
        return INTENT_DEVICE_CONTROL
    if re.search(r"\b(öffne|zeig|starte|open|show)\b", lower) and any(
        k in lower
        for k in (
            "finanz",
            "depot",
            "musik",
            "news",
            "smart home",
            "einstellungen",
            "settings",
            "wiki",
            "coding",
            "remote",
            "agora",
        )
    ):
        return INTENT_MINI_APP
    if any(
        k in lower
        for k in (
            "shielddns",
            "entramirror",
            "paperless",
            "jellyfin",
            "mail",
            "m365",
            "gmail",
            "yahoo",
            "teams",
            "kalender",
            "keep",
            "trading212",
            "alpaca",
            "traderepublic",
            "foodsharing",
            "dhl",
            "openwrt",
        )
    ):
        return INTENT_MCP_ACTION
    return INTENT_CONVERSATIONAL_RAG
