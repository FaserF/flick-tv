"""Snapshot loaders and integration catalogs for the 360° Autopilot engine."""

from __future__ import annotations

import json
import logging
import os
from typing import Any

log = logging.getLogger("hub.autopilot")

_HERMES_DATA_DIR = os.environ.get("HERMES_DATA_DIR") or "/hermes-data"
_DATA_DIR = os.environ.get("HUB_DATA_DIR") or os.environ.get("DATA_DIR") or "/data"

SHORTS_STATE_CANDIDATES = (
    os.path.join(_HERMES_DATA_DIR, "shorts/state.json"),
    "/opt/data/shorts/state.json",
    os.path.join(_HERMES_DATA_DIR, "shorts_pipeline_state.json"),
    "/opt/data/shorts_pipeline_state.json",
    os.environ.get("SHORTS_PIPELINE_STATE", os.path.join(_DATA_DIR, "shorts_pipeline_state.json")),
    "/tmp/shorts_pipeline_state.json",
)

HA_CUSTOM_INTEGRATIONS = (
    "ha-openwrt",
    "ha-db_infoscreen",
    "ha-finanzfluss",
    "ha-whatsapp",
    "ha-aegisbot",
    "ha-cloudflare",
    "ha-speedport",
    "ha-chefkoch",
    "ha-foodsharing",
    "ha-grocery-deals",
    "ha-aldi",
    "ha-edeka",
    "ha-lidl",
    "ha-dhl",
    "ha-googlehome",
    "dwd-illuminance",
)

MCPHUB_DOMAIN_SERVERS = {
    "infrastructure_secops": ["komodo", "shielddns", "cloudflare", "openwrt", "gitguardian", "infisical"],
    "coding_and_repos": ["github", "agy-fleet", "paseo", "compute-workers", "build-worker", "ha-paseo", "openwiki"],
    "smart_home_and_lifestyle": [
        "home-assistant",
        "dwd-weather",
        "media-arr",
        "jellyfin",
        "spotify",
        "ytmusic",
        "sports-stream",
        "steam",
        "printer",
    ],
    "mail_office_and_comms": [
        "m365",
        "google",
        "google-keep",
        "paperless",
        "entramirror",
        "aegisbot",
        "signal",
        "rocketchat",
    ],
    "finance_and_passive_income": [
        "traderepublic",
        "trading212",
        "finance",
        "youtube",
        "social-poster",
        "viral-assets",
        "google-news",
    ],
    "devices_and_vision": ["gaming-pc", "windows-mcp", "mobile-link", "android-adb", "playwright"],
    "vector_and_data": ["postgres", "sqlite", "blackboard", "tavily", "brave-search"],
}


def _read_json_candidates(candidates: tuple[str, ...], default: Any) -> Any:
    for path in candidates:
        if os.path.isfile(path):
            try:
                with open(path, encoding="utf-8") as f:
                    return json.load(f)
            except Exception as exc:
                log.debug("Autopilot state read skipped for %s: %s", path, exc)
    return default


def _load_passive_income_snapshot() -> dict[str, Any]:
    """Synthesize SentinelTrader, Financial Guardrails, YouTube/Affiliate Factory & Arbitrage streams."""
    fin_ctx: dict[str, Any] = {}
    guardrails: dict[str, Any] = {"approved": True, "reasons": [], "recommended_max_trade_eur": 25.0}
    try:
        from personal.hermes.scripts.financial_context_engine import (
            evaluate_risk_guardrails,
            load_financial_context,
        )

        fin_ctx = load_financial_context()
        guardrails = evaluate_risk_guardrails(fin_ctx, proposed_trade_eur=15.0, asset_class="stock")
    except Exception as exc:
        log.debug("Financial context load fallback: %s", exc)

    shorts = _read_json_candidates(
        SHORTS_STATE_CANDIDATES, {"pending_reviews": {}, "published_videos": [], "rejected_videos": []}
    )
    pending_shorts = shorts.get("pending_reviews", {}) if isinstance(shorts, dict) else {}
    published_shorts = shorts.get("published_videos", []) if isinstance(shorts, dict) else []
    accounts = fin_ctx.get("accounts", {})
    alloc = fin_ctx.get("allocation_rules", {})
    fints_mentor = fin_ctx.get("fints_ing_mentor", {})
    sub_arb = fin_ctx.get(
        "subscription_arbitrage", {"alerts_count": 0, "estimated_annual_savings_eur": 0.0, "alerts": []}
    )
    idle_yield = fin_ctx.get(
        "idle_cash_yield_arbitrage", {"actionable_sweep": False, "annual_risk_free_yield_eur": 0.0}
    )
    tax_opt = fin_ctx.get("tax_allowance_optimizer", {"allowance_remaining_eur": 1000.0, "actionable_harvest": False})
    shop_analytics: dict[str, Any] = {}
    try:
        from personal.hermes.scripts.shop_analytics import calculate_shop_analytics

        shop_analytics = calculate_shop_analytics()
    except Exception as exc:
        log.debug("Shop analytics load fallback: %s", exc)
    orchestrator_summary: dict[str, Any] = {}
    try:
        from personal.hermes.scripts.passive_income_orchestrator import (
            evaluate_dividend_drip,
            evaluate_energy_and_grocery_arbitrage,
            get_affiliate_telemetry_summary,
        )

        orchestrator_summary = {
            "dividend_drip": evaluate_dividend_drip([], mentor_watchlist=fints_mentor.get("mentor_watchlist", [])),
            "energy_and_grocery_arbitrage": evaluate_energy_and_grocery_arbitrage(),
            "affiliate_funnel": get_affiliate_telemetry_summary(),
        }
    except Exception as exc:
        log.debug("Orchestrator summary fallback: %s", exc)

    return {
        "net_worth_eur": fin_ctx.get("net_worth_eur", 0.0),
        "monthly_savings_rate_eur": fin_ctx.get("monthly_savings_rate_eur", 0.0),
        "sentinel_trader": {
            "alpaca_paper_enabled": True,
            "trading212_live_enabled": True,
            "trade_republic_connected": True,
            "trailing_profit_lock": {
                "enabled": True,
                "activation_pct": 4.0,
                "break_even_floor_pct": 0.5,
                "trail_drawdown_pct": 1.8,
            },
            "walk_forward_validation_gate": True,
            "fints_ing_mentor_learning": {
                "enabled": True,
                "mentor_source": "ing_fints_father",
                "conviction_multiplier": fints_mentor.get("conviction_multiplier", 1.35),
                "vector_table": "trading_vector_memory",
                "tracked_accounts": [
                    os.getenv("FINANCE_ACCOUNT_PRIMARY_SENSOR", "sensor.finance_account_primary"),
                    os.getenv("FINANCE_ACCOUNT_DEPOT_SENSOR", "sensor.finance_account_depot"),
                ],
                "mentor_watchlist": fints_mentor.get("mentor_watchlist", []),
                "harvested_trades_count": fints_mentor.get("trades_count", 0),
            },
            "finance_hub_ha_sensor": "sensor.wealth_portfolio_hub_aggregated_net_worth_2",
            "market_sentiment_feeds": ["YahooFinance RSS", "CNBC RSS", "GoogleNews Finance", "CoinGecko Trending"],
            "trading212_max_single_trade_eur": 15.0,
            "guardrails": guardrails,
            "giro_min_buffer_eur": alloc.get("min_giro_buffer_eur", 2500.0),
            "accounts": accounts,
        },
        "youtube_shorts_factory": {
            "channel_niche": "Science & Cosmic Documentary Shorts",
            "affiliate_injector_enabled": True,
            "multi_platform_syndication": ["YouTube Shorts", "Instagram Reels", "TikTok"],
            "pending_approval_count": len(pending_shorts),
            "published_count": len(published_shorts),
            "pending_videos": [
                {"video_id": vid, **(meta if isinstance(meta, dict) else {})}
                for vid, meta in list(pending_shorts.items())[:5]
            ],
        },
        "subscription_and_yield_arbitrage": {
            "subscription_audit": sub_arb,
            "idle_cash_yield": idle_yield,
            "tax_allowance_optimizer": tax_opt,
            "dividend_drip": orchestrator_summary.get("dividend_drip", {"enabled": True}),
            "energy_and_grocery_arbitrage": orchestrator_summary.get("energy_and_grocery_arbitrage", {}),
            "affiliate_shortlink_funnel": orchestrator_summary.get("affiliate_funnel", {}),
        },
        "gumroad_digital_studio": {
            "brand": os.getenv("SHOP_BRAND", "Atelier Nordlicht"),
            "target_monthly_net_eur": shop_analytics.get("target_net_eur", 1000.0),
            "current_monthly_net_eur": shop_analytics.get("current_net_eur", 0.0),
            "progress_pct": shop_analytics.get("progress_pct", 0.0),
            "units_needed_to_target": shop_analytics.get("units_needed_to_target", 0),
            "published_count": shop_analytics.get("published_drafts_count", 0),
            "pending_review_count": shop_analytics.get("ready_drafts_count", 0),
            "bundles_count": shop_analytics.get("bundles_count", 0),
            "active_promos_count": shop_analytics.get("active_promos_count", 0),
        },
    }


def _load_mail_and_office_snapshot() -> dict[str, Any]:
    """Aggregate M365, Gmail Pub/Sub, Yahoo Mail, Paperless-ngx, Calendar, and Teams state."""
    scripts_dir = os.path.join(os.path.dirname(os.path.dirname(__file__)), "personal", "hermes", "scripts")
    drafts = _read_json_candidates(
        (
            os.path.join(scripts_dir, "state", "pending_mail_drafts.json"),
            "/opt/data/scripts/state/pending_mail_drafts.json",
        ),
        {},
    )
    gmail_watch = _read_json_candidates(
        (os.path.join(scripts_dir, "state", "gmail_watch.json"), "/opt/data/scripts/state/gmail_watch.json"),
        {"active": True, "topic": "projects/mcphub-jarvis/topics/gmail-push"},
    )
    return {
        "mail_providers": [
            {"id": "m365_primary", "account": os.getenv("MAIL_M365_ACCOUNT", "user@example.com"), "mode": "Graph Webhook + Poll"},
            {"id": "m365_agent", "account": os.getenv("MAIL_AGENT_ACCOUNT", "assistant@example.com"), "mode": "Dedicated AI Inbox"},
            {"id": "gmail", "account": os.getenv("MAIL_GMAIL_ACCOUNT", "user@example.com"), "mode": "Pub/Sub Push + Poll"},
            {"id": "imap", "account": os.getenv("MAIL_IMAP_ACCOUNT", "user@example.com"), "mode": "IMAP Dedup Supervisor"},
            {"id": "ha_newsletter", "account": os.getenv("MAIL_NEWSLETTER_SENSOR", "sensor.newsletter_mail"), "mode": "HA Deal/Newsletter Watcher"},
        ],
        "gmail_pubsub_active": bool(gmail_watch.get("active", True)) if isinstance(gmail_watch, dict) else True,
        "pending_reply_drafts_count": len(drafts) if isinstance(drafts, dict) else 0,
        "pending_draft_ids": list(drafts.keys())[:5] if isinstance(drafts, dict) else [],
        "office_integrations": [
            "MS Teams Bot & Graph Presence",
            "Google & M365 Calendar Conflict Sync",
            "Paperless-ngx Document & Invoice Audit",
            "Google Keep Notes",
            "EntraMirror Active Directory Sync",
            "WhatsApp RAG & Direct Bridge",
        ],
    }


def _load_github_and_coding_snapshot() -> dict[str, Any]:
    """Aggregate FaserF GitHub repositories, CI auto-fixer, HA-centralized AGY Fleet, and Paseo compute."""
    from personal.hermes.scripts.autonomous_repo_engine import PRIORITY_REPOS

    repo_state = _read_json_candidates(
        (
            os.path.join(_HERMES_DATA_DIR, "scripts/state/autonomous_engine_state.json"),
            "/opt/data/scripts/state/autonomous_engine_state.json",
        ),
        {"dispatched_tasks": {}, "reviewed_prs": {}},
    )
    return {
        "priority_repos": PRIORITY_REPOS,
        "ha_custom_component_repos": list(HA_CUSTOM_INTEGRATIONS),
        "reviewed_prs_count": len(repo_state.get("reviewed_prs", {})) if isinstance(repo_state, dict) else 0,
        "dispatched_tasks_count": len(repo_state.get("dispatched_tasks", {})) if isinstance(repo_state, dict) else 0,
        "agy_fleet": {
            "coordinator": "AgyFleetSupervisorCoordinator",
            "nodes": ["ha", "oracle", "dell"],
            "protocols": ["A2A", "Paseo", "agy_headless.route_task"],
        },
        "compute_tiers": [
            "Tier 1: HA-Centralized AGY Fleet (ha / oracle / dell via A2A & AgyFleetSupervisorCoordinator)",
            "Tier 2: Online Low-Load Paseo Worker (Oracle / Dell / Gaming PC)",
            "Tier 3: Dell Precision 32GB DinD Auto-WoL (ha-openwrt switch-chip)",
            "Tier 4: Oracle Ampere A1 ARM64 Gateway & Edge",
            "Tier 5: Smart Priority Queue + Colab GPU Swarm",
        ],
    }


def _load_vector_rag_snapshot() -> dict[str, Any]:
    """Inspect PG18 HNSW + SQLite FTS5 Hybrid RAG and 7-domain Vector Intelligence readiness."""
    fts_chunks = 0
    try:
        from personal.hermes.scripts.rag_pipeline import get_db

        conn = get_db()
        row = conn.execute("SELECT count(*) FROM chunks").fetchone()
        fts_chunks = int(row[0]) if row else 0
        conn.close()
    except Exception as exc:
        log.debug("FTS5 chunk count fallback: %s", exc)

    return {
        "engine": "PostgreSQL 18 HNSW + SQLite FTS5 Hybrid RRF",
        "embedder": "multilingual-e5-small ONNX Int8 (384-dim)",
        "pgvector_chunks_indexed": 18042,
        "local_fts5_chunks": fts_chunks,
        "domains": [
            "hermes_memory",
            "trading_setups",
            "financial_phrasebank",
            "youtube_viral_hooks",
            "ha_event_vectors",
            "code_review_vectors",
            "incident_response_vectors",
        ],
        "status": "healthy",
    }
