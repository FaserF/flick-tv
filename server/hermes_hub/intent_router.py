"""
Intelligent Query Intent Classification, Routing & Dispatch Engine for Hermes.

Uses an ultra-fast Mini-AI (OmniRoute / fast-cascade / gemini-flash) and semantic
context analysis to intelligently understand user requests and route them dynamically
to the optimal subsystem WITHOUT crude hardcoded keyword filter lists.

Subsystems:
1. WEB_SEARCH: Live queries requiring real-time web search / news / research
   -> Direct search via MCPHub / OmniRoute search APIs with instant synthesis.
2. SMART_HOME: Home Assistant device control, state checks, entity adjustments
   -> Home Assistant MCP / instant entity execution.
3. CODING: Programming, software engineering, Git, scripts, bugfixing
   -> Enqueued and dispatched to Paseo / SmartQueue background worker + Telegram live stream updates.
4. DEVICE_CONTROL: Native device actions (volume, alarms, timers, app launch, media control)
   -> Direct device RPC to linked Android / Windows clients.
5. MCP_ACTION: Specific specialized MCP server invocations (ShieldDNS, EntraMirror, Jellyfin, Paperless)
   -> Direct MCPHub tool routing.
6. CONVERSATIONAL_RAG: Personal memory, notes, knowledge, general conversation
   -> PostgreSQL 18 pgvector HNSW hybrid memory & LLM dialogue.
"""

from __future__ import annotations

import asyncio
import json
import logging
import re
from typing import Any

from .decisions_client import evaluate_decisions
from .intent_router_rules import (  # noqa: F401
    HW_DELL,
    HW_GAMING_PC,
    HW_LENOVO,
    HW_LOCAL_ORACLE,
    INTENT_CODING,
    INTENT_CONVERSATIONAL_RAG,
    INTENT_DEVICE_CONTROL,
    INTENT_MCP_ACTION,
    INTENT_MINI_APP,
    INTENT_SMART_HOME,
    INTENT_TIMER,
    INTENT_WEB_SEARCH,
    ROUTING_PROMPT,
    TASK_CODE_REFACTORING,
    TASK_FINANCIAL_ANALYSIS,
    TASK_GENERAL_RAG,
    TASK_MEDIA_STREAMING,
    TASK_SMART_HOME_CONTROL,
    TASK_SRE_DIAGNOSTICS,
    _determine_target_node,
    _determine_task_category,
    _fallback_semantic_intent,
    classify_data_sensitivity,
)
from .upstream import upstream

log = logging.getLogger("hermes.intent_router")


async def classify_intent_with_ai(query: str) -> dict[str, Any]:
    """
    Intelligently classify user query using the ultra-fast Mini-AI.
    Falls back gracefully to semantic matching only if upstream is temporarily unreachable.
    """
    q = (query or "").strip()
    if not q:
        return {
            "intent": INTENT_CONVERSATIONAL_RAG,
            "task_category": TASK_GENERAL_RAG,
            "confidence": 1.0,
            "urgency": "sync",
            "target_node": HW_LOCAL_ORACLE,
            "extracted_target": "",
            "temporal_followup": None,
        }

    temporal_followup = check_and_enforce_temporal_promise(q)
    complexity = evaluate_task_complexity(q)

    # Tier 1: Zero-output-token snap classification via Gemini Decision 2 (~150ms)
    dec_res = await evaluate_decisions(
        q,
        {
            "intent": {
                "type": "choice",
                "instructions": "Classify the primary user intent category.",
                "options": [
                    INTENT_WEB_SEARCH,
                    INTENT_SMART_HOME,
                    INTENT_TIMER,
                    INTENT_MINI_APP,
                    INTENT_CODING,
                    INTENT_DEVICE_CONTROL,
                    INTENT_MCP_ACTION,
                    INTENT_CONVERSATIONAL_RAG,
                ],
            },
            "task_category": {
                "type": "choice",
                "instructions": "Classify the domain task category.",
                "options": [
                    TASK_CODE_REFACTORING,
                    TASK_SRE_DIAGNOSTICS,
                    TASK_SMART_HOME_CONTROL,
                    TASK_MEDIA_STREAMING,
                    TASK_FINANCIAL_ANALYSIS,
                    TASK_GENERAL_RAG,
                ],
            },
            "urgency": {
                "type": "choice",
                "instructions": "Is this an interactive <=10s sync turn or heavy background async_dag?",
                "options": ["sync", "async_dag"],
            },
            "target_node": {
                "type": "choice",
                "instructions": "Select the optimal compute node.",
                "options": [HW_LOCAL_ORACLE, HW_DELL, HW_GAMING_PC, HW_LENOVO],
            },
            "auto_navigate": {
                "type": "noul",
                "instructions": "Did the user explicitly ask to open, show, or switch to a Mini App?",
            },
        },
        timeout_s=2.0,
    )
    if dec_res:
        ans = dec_res.get("answers") or {}
        intent_ans = ans.get("intent") or {}
        conf = float(intent_ans.get("confidence", 0.0) or 0.0)
        intent_val = str(intent_ans.get("choice", "")).upper()
        if conf >= 0.55 and intent_val:
            urgency = str(
                (ans.get("urgency") or {}).get("choice") or ("async_dag" if intent_val == INTENT_CODING else "sync")
            )
            if complexity.get("is_mega_task"):
                urgency = "async_dag"
            return {
                "intent": intent_val,
                "task_category": str(
                    (ans.get("task_category") or {}).get("choice") or _determine_task_category(q, intent_val)
                ),
                "confidence": conf,
                "urgency": urgency,
                "target_node": str(
                    (ans.get("target_node") or {}).get("choice") or _determine_target_node(q, intent_val)
                ),
                "target_app_id": "",
                "auto_navigate": float((ans.get("auto_navigate") or {}).get("noul", 0.0) or 0.0) >= 0.7,
                "room_hint": "",
                "extracted_target": q[:160],
                "temporal_followup": temporal_followup,
                "is_mega_task": complexity.get("is_mega_task", False),
                "complexity": complexity,
                "decision_source": "gemini-decision-2",
            }

    # Tier 2: Mini-AI classification via OmniRoute auto/system1-router
    try:
        raw_res = await upstream.llm(
            model="auto/system1-router",
            system=ROUTING_PROMPT,
            user=f"User Query: {q}",
            max_tokens=110,
        )
        cleaned_json = raw_res.strip()
        if "{" in cleaned_json and "}" in cleaned_json:
            json_str = cleaned_json[cleaned_json.find("{") : cleaned_json.rfind("}") + 1]
            parsed = json.loads(json_str)
            intent = str(parsed.get("intent", "")).upper()
            if intent in (
                INTENT_WEB_SEARCH,
                INTENT_SMART_HOME,
                INTENT_TIMER,
                INTENT_MINI_APP,
                INTENT_CODING,
                INTENT_DEVICE_CONTROL,
                INTENT_MCP_ACTION,
                INTENT_CONVERSATIONAL_RAG,
            ):
                target_node = parsed.get("target_node") or _determine_target_node(q, intent)
                urgency = parsed.get("urgency") or ("async_dag" if intent == INTENT_CODING else "sync")
                if complexity.get("is_mega_task"):
                    urgency = "async_dag"
                task_cat = parsed.get("task_category") or _determine_task_category(q, intent)
                return {
                    "intent": intent,
                    "task_category": task_cat,
                    "confidence": float(parsed.get("confidence", 0.9)),
                    "urgency": urgency,
                    "target_node": target_node,
                    "target_app_id": str(parsed.get("target_app_id") or "").strip(),
                    "auto_navigate": bool(parsed.get("auto_navigate", False)),
                    "room_hint": str(parsed.get("room_hint") or "").strip(),
                    "extracted_target": str(parsed.get("extracted_target", "")),
                    "temporal_followup": temporal_followup,
                    "is_mega_task": complexity.get("is_mega_task", False),
                    "complexity": complexity,
                }
    except Exception as exc:
        log.debug("Mini-AI routing call failed (%s), using semantic fallback", exc)

    fb_intent = _fallback_semantic_intent(q)
    urgency = "async_dag" if (fb_intent == INTENT_CODING or complexity.get("is_mega_task")) else "sync"
    return {
        "intent": fb_intent,
        "task_category": _determine_task_category(q, fb_intent),
        "confidence": 0.5,
        "urgency": urgency,
        "target_node": _determine_target_node(q, fb_intent),
        "extracted_target": q,
        "temporal_followup": temporal_followup,
        "is_mega_task": complexity.get("is_mega_task", False),
        "complexity": complexity,
    }


async def route_intent(query: str) -> str:
    """Classify user query into target subsystem using Mini-AI."""
    res = await classify_intent_with_ai(query)
    return res["intent"]


async def get_predictive_context(query: str) -> dict[str, Any]:
    """Pre-enrich prompts before model execution with live environmental data fetched via MCPHub."""
    context: dict[str, Any] = {
        "smart_home": {},
        "telemetry": {},
        "vector_rag": [],
    }

    async def _fetch_smart_home() -> dict[str, Any]:
        from server.bootstrap_config import get_configured_smarthome_entities

        ent = get_configured_smarthome_entities()
        commute_eid = ent.get("commute_sensor", "").strip()
        weather_eid = ent.get("weather", "weather.home").strip()
        commute_state: Any = {}
        if commute_eid:
            commute_task = upstream.mcphub_call_tool(
                "home-assistant",
                "ha_get_state",
                {"entity_id": commute_eid},
            )
            weather_task = upstream.mcphub_call_tool(
                "home-assistant",
                "ha_get_state",
                {"entity_id": weather_eid},
            )
            commute_state, weather_state = await asyncio.gather(commute_task, weather_task, return_exceptions=True)
        else:
            weather_state = await upstream.mcphub_call_tool(
                "home-assistant",
                "ha_get_state",
                {"entity_id": weather_eid},
            )
        return {
            "commute": {} if isinstance(commute_state, Exception) else commute_state,
            "weather": {} if isinstance(weather_state, Exception) else weather_state,
        }

    async def _fetch_telemetry() -> dict[str, Any]:
        from .telemetry import get_telemetry_snapshot

        snap = await get_telemetry_snapshot()
        return {
            "disk": snap.get("disk", {}),
            "memory": snap.get("memory", {}),
        }

    async def _fetch_vector_rag() -> list[Any]:
        rag_hits = await upstream.search_memory(query, limit=2)
        if not rag_hits:
            from personal.hermes.scripts.rag_pipeline import get_db, hybrid_search

            def _sync_rag() -> list[Any]:
                conn = get_db()
                try:
                    return hybrid_search(conn, query, limit=2)
                finally:
                    conn.close()

            rag_hits = await asyncio.to_thread(_sync_rag)
        return rag_hits or []

    sh_res, tel_res, rag_res = await asyncio.gather(
        _fetch_smart_home(),
        _fetch_telemetry(),
        _fetch_vector_rag(),
        return_exceptions=True,
    )
    if isinstance(sh_res, dict) and (sh_res.get("commute") or sh_res.get("weather")):
        context["smart_home"] = sh_res
    if isinstance(tel_res, dict):
        context["telemetry"] = tel_res
    if isinstance(rag_res, list) and rag_res:
        context["vector_rag"] = rag_res

    try:
        from .autopilot import (
            HA_CUSTOM_INTEGRATIONS,
            _load_github_and_coding_snapshot,
            _load_mail_and_office_snapshot,
            _load_passive_income_snapshot,
        )

        context["interfaces"] = {
            "mail_and_office": _load_mail_and_office_snapshot(),
            "github_and_coding": _load_github_and_coding_snapshot(),
            "passive_income": _load_passive_income_snapshot(),
            "ha_custom_integrations": list(HA_CUSTOM_INTEGRATIONS),
        }
    except Exception as exc:
        log.debug("Interface predictive context fetch skipped: %s", exc)

    return context


async def enforce_and_register_temporal_job(query: str, chat_id: str | int = "") -> dict[str, Any] | None:
    """Enforce temporal promise and actively register the cron job in Hermes (`cronjob_manage`)."""
    job_spec = check_and_enforce_temporal_promise(query, chat_id=chat_id)
    if not job_spec:
        return None
    try:
        res = await upstream.hermes(
            "POST",
            "/api/jobs",
            {
                "id": job_spec["job_id"],
                "action": "create",
                "schedule": job_spec["schedule"],
                "prompt": job_spec["prompt"],
                "deliver": job_spec["deliver"],
            },
        )
        if isinstance(res, dict) and res.get("id"):
            job_spec["job_id"] = str(res["id"])
        job_spec["registered"] = True
    except Exception as exc:
        log.debug("Hermes temporal job registration deferred to local spec: %s", exc)
        job_spec["registered"] = False
    return job_spec


def check_and_enforce_temporal_promise(query: str, chat_id: str | int = "") -> dict[str, Any] | None:
    """
    Enforce follow-up & temporal job creation:
    Whenever an intent contains a future promise or time constraint,
    enforce immediate invocation/registration of a scheduled job.
    Never output a conversational promise without a registered job ID.
    """
    lower = query.lower()
    time_pattern = re.search(r"\b(?:in\s+(\d+)\s*(m|min|minuten|h|std|stunden)|morgen\s+früh|heute\s+abend)\b", lower)
    if not time_pattern and not any(k in lower for k in ("erinnere mich", "prüfe morgen", "melde dich")):
        return None

    schedule = "2h"
    if time_pattern:
        val, unit = time_pattern.group(1), time_pattern.group(2)
        if val and unit:
            schedule = f"{val}{'m' if 'm' in unit else 'h'}"

    import uuid

    job_id = f"job-{uuid.uuid4().hex[:8]}"
    return {
        "job_id": job_id,
        "action": "create",
        "schedule": schedule,
        "prompt": f"Temporal Follow-up: {query}",
        "deliver": f"telegram:{chat_id}",
        "enforced": True,
    }


async def execute_web_search(query: str) -> str | None:
    """Execute live web search via MCPHub or OmniRoute search tools with instant answer synthesis."""
    clean_q = re.sub(
        r"^(suche nach|suche|recherchiere|search for|google|finde infos über)\s+",
        "",
        query,
        flags=re.I,
    ).strip()
    try:
        res = await upstream.mcphub_call_tool("brave-search", "brave_web_search", {"query": clean_q, "count": 3})
        if res:
            text_items = []
            if isinstance(res, dict):
                results = res.get("web", {}).get("results", []) or res.get("results", [])
                for r in results[:3]:
                    text_items.append(
                        f"• **{r.get('title', 'Ergebnis')}**: {r.get('description', '')}\n  Link: {r.get('url', '')}"
                    )
            if text_items:
                return f"🔍 **Live-Recherche-Ergebnisse für:** *{clean_q}*\n\n" + "\n\n".join(text_items)
    except Exception as exc:
        log.debug("MCPHub brave-search unavailable (%s), trying fallback search", exc)

    try:
        res = await upstream.mcphub_call_tool("tavily", "tavily_search", {"query": clean_q, "max_results": 3})
        if res and isinstance(res, dict):
            items = []
            for r in res.get("results", [])[:3]:
                items.append(f"• **{r.get('title', '')}**: {r.get('content', '')[:200]}...\n  {r.get('url', '')}")
            if items:
                return "🔍 **Recherche-Ergebnisse:**\n\n" + "\n\n".join(items)
    except Exception as exc:
        log.debug("MCPHub tavily search unavailable: %s", exc)

    return None


from .intent_delegation import (  # noqa: E402, F401
    _spawn_paseo_worker,
    delegate_coding_task,
    parse_subtasks,
)
from .prompt_optimizer import evaluate_task_complexity  # noqa: E402, F401
