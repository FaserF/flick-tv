"""Wealth & Portfolio Finance Engine: Home Assistant data source + PostgreSQL 18 persistence."""

from __future__ import annotations

import logging
import time
from typing import Any

import aiohttp
from aiohttp import web

from .config import HA_INTERNAL_URL
from .finance_pg import init_finance_db, read_pg_collections, sync_ha_to_pg, to_float
from .pg_state import get_pg_pool
from .smart_home import HA_DIRECT_TOKEN, HA_DIRECT_URL
from .upstream import upstream

log = logging.getLogger("hub.finance")
finance_routes = web.RouteTableDef()

HUB_ENTITY_MAP: dict[str, dict[str, Any]] = {
    "aggregated_net_worth": {
        "id": "sensor.wealth_portfolio_hub_aggregated_net_worth",
        "label": "Aggregated Net Worth",
        "required": True,
    },
    "total_cash": {
        "id": "sensor.wealth_portfolio_hub_total_cash_savings",
        "label": "Total Cash & Savings",
        "required": True,
    },
    "aggregated_depot": {
        "id": "sensor.wealth_portfolio_hub_aggregated_depot_value",
        "label": "Aggregated Depot Value",
        "required": True,
    },
    "etfs_total": {"id": "sensor.wealth_portfolio_hub_etfs_total_value", "label": "ETFs Total Value", "required": True},
    "stocks_total": {
        "id": "sensor.wealth_portfolio_hub_stocks_total_value",
        "label": "Stocks Total Value",
        "required": True,
    },
    "crypto_total": {
        "id": "sensor.wealth_portfolio_hub_crypto_total_value",
        "label": "Crypto Total Value",
        "required": True,
    },
    "income_30d": {"id": "sensor.wealth_portfolio_hub_income_30d", "label": "Income (30d)", "required": True},
    "expenses_30d": {"id": "sensor.wealth_portfolio_hub_expenses_30d", "label": "Expenses (30d)", "required": True},
    "net_cashflow_30d": {
        "id": "sensor.wealth_portfolio_hub_net_cashflow_30d",
        "label": "Net Cashflow (30d)",
        "required": True,
    },
    "savings_rate_30d": {
        "id": "sensor.wealth_portfolio_hub_savings_rate_30d",
        "label": "Savings Rate (30d)",
        "required": True,
    },
    "top_stock": {"id": "sensor.wealth_portfolio_hub_top_stock", "label": "Top Stock", "required": True},
    "flop_stock": {"id": "sensor.wealth_portfolio_hub_flop_stock", "label": "Flop Stock", "required": True},
    "inflation_adjusted": {
        "id": "sensor.wealth_portfolio_hub_inflation_adjusted_net_worth",
        "label": "Inflation-Adjusted Net Worth",
        "required": False,
    },
    "expected_interest": {
        "id": "sensor.wealth_portfolio_hub_projected_annual_interest",
        "label": "Projected Annual Interest",
        "required": False,
    },
    "budget_remaining": {
        "id": "sensor.wealth_portfolio_hub_budget_remaining",
        "label": "Budget Remaining",
        "required": False,
    },
    "subscriptions_cost": {
        "id": "sensor.wealth_portfolio_hub_subscriptions_monthly_cost",
        "label": "Subscriptions Monthly Cost",
        "required": False,
    },
    "tx_count": {
        "id": "sensor.wealth_portfolio_hub_tracked_transactions_count",
        "label": "Tracked Transactions Count",
        "required": False,
    },
    "portfolio_xray": {
        "id": "sensor.wealth_portfolio_hub_portfolio_xray",
        "label": "Portfolio X-Ray",
        "required": False,
    },
    "portfolio_performance_risk": {
        "id": "sensor.wealth_portfolio_hub_portfolio_performance_risk",
        "label": "Portfolio Performance & Risk",
        "required": False,
    },
}

_to_float = to_float
__all__ = ["HUB_ENTITY_MAP", "_to_float", "finance_routes", "init_finance_db"]


def _ha_base_url() -> str:
    return (HA_DIRECT_URL or HA_INTERNAL_URL or "http://127.0.0.1:8123").rstrip("/")


async def _ha_request(method: str, path: str, body: dict[str, Any] | None = None) -> dict[str, Any]:
    token = HA_DIRECT_TOKEN.strip()
    if not token:
        return {"ok": False, "error": "missing_ha_token", "data": None}
    url = f"{_ha_base_url()}/api{path}"
    headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
    try:
        async with upstream.http.request(
            method, url, headers=headers, json=body, timeout=aiohttp.ClientTimeout(total=12)
        ) as resp:
            raw = await resp.json(content_type=None)
            if resp.status >= 400:
                return {"ok": False, "status": resp.status, "error": f"HTTP {resp.status}", "data": raw}
            return {"ok": True, "status": resp.status, "data": raw}
    except Exception as exc:
        return {"ok": False, "error": str(exc), "data": None}


def _resolve_ha_entity(by_id: dict[str, dict[str, Any]], base_eid: str) -> tuple[str, dict[str, Any] | None]:
    """Resolve active finance_hub or legacy _2 suffixed entity state from HA."""
    hub_alt = base_eid.replace("sensor.wealth_portfolio_hub_", "sensor.finance_hub_")
    candidates = [f"{base_eid}_2", base_eid, f"{hub_alt}_2", hub_alt]
    fallback: tuple[str, dict[str, Any] | None] = (base_eid, None)
    for cand in candidates:
        st = by_id.get(cand)
        if st is None:
            continue
        if st.get("state") not in ("unavailable", "unknown", None):
            return cand, st
        if fallback[1] is None:
            fallback = (cand, st)
    return fallback


@finance_routes.get("/api/finance/overview")
async def get_finance_overview(_request: web.Request) -> web.Response:
    """Return aggregated Wealth & Portfolio data from Home Assistant + PostgreSQL 18."""
    states_resp = await _ha_request("GET", "/states")
    by_id: dict[str, dict[str, Any]] = {}
    fints_connections: list[dict[str, Any]] = []
    if states_resp["ok"] and isinstance(states_resp["data"], list):
        for st in states_resp["data"]:
            eid = st.get("entity_id")
            if not eid:
                continue
            by_id[eid] = st
            if eid.startswith("binary_sensor.") and "bank_connection" in eid:
                fints_connections.append(
                    {
                        "entity_id": eid,
                        "state": st.get("state"),
                        "attributes": st.get("attributes") or {},
                    }
                )

    entities: dict[str, dict[str, Any]] = {}
    for key, meta in HUB_ENTITY_MAP.items():
        eid, st = _resolve_ha_entity(by_id, meta["id"])
        val = st.get("state") if st else None
        enabled = st is not None and val not in ("unavailable", "unknown", None)
        entities[key] = {
            "entity_id": eid,
            "label": meta["label"],
            "required": meta["required"],
            "state": val,
            "attributes": (st or {}).get("attributes") or {},
            "enabled": enabled,
        }

    if states_resp["ok"]:
        fints_txs: list[dict[str, Any]] = []
        for eid, st in by_id.items():
            if eid.startswith("sensor.") and not eid.startswith("sensor.wealth_portfolio_hub_"):
                attrs = st.get("attributes") or {}
                raw_txs = attrs.get("transactions")
                if not isinstance(raw_txs, list) or not raw_txs:
                    continue
                acc_key = str(attrs.get("iban") or attrs.get("account") or eid)
                for tx in raw_txs:
                    if isinstance(tx, dict):
                        fints_txs.append({**tx, "account_id": acc_key})
        await sync_ha_to_pg(entities, fints_txs)

    pg_data = await read_pg_collections()
    return web.json_response(
        {
            "ok": True,
            "ha_connected": states_resp["ok"],
            "ha_error": states_resp.get("error"),
            "pg_connected": get_pg_pool() is not None,
            "entities": entities,
            "fints_connections": fints_connections,
            **pg_data,
        }
    )


@finance_routes.post("/api/finance/sync")
async def post_finance_sync(request: web.Request) -> web.Response:
    """Trigger finance_hub sync in Home Assistant and refresh PostgreSQL."""
    resp = await _ha_request("POST", "/services/finance_hub/sync", {})
    if not resp["ok"]:
        return web.json_response({"ok": False, "error": resp.get("error")}, status=502)
    return await get_finance_overview(request)


async def _forward_ha_service(request: web.Request, service: str) -> tuple[dict[str, Any], dict[str, Any] | None]:
    try:
        body = await request.json()
    except Exception:
        body = {}
    resp = await _ha_request("POST", f"/services/finance_hub/{service}", body)
    return resp, body if isinstance(body, dict) else None


@finance_routes.post("/api/finance/manual-account")
async def post_manual_account(request: web.Request) -> web.Response:
    """Upsert a manual/external account in HA and PostgreSQL."""
    resp, body = await _forward_ha_service(request, "upsert_manual_account")
    if not resp["ok"]:
        return web.json_response({"ok": False, "error": resp.get("error")}, status=502)
    pool = get_pg_pool()
    if pool is not None and body and body.get("account_id"):
        try:
            async with pool.acquire() as conn:
                await conn.execute(
                    """
                    INSERT INTO finance_accounts
                        (account_id, name, balance, account_type, interest_rate, currency, iban, broker, updated_at)
                    VALUES ($1, $2, $3, $4, $5, $6, $7, 'Manual', $8)
                    ON CONFLICT (account_id) DO UPDATE SET
                        name = EXCLUDED.name, balance = EXCLUDED.balance,
                        account_type = EXCLUDED.account_type, interest_rate = EXCLUDED.interest_rate,
                        iban = EXCLUDED.iban, updated_at = EXCLUDED.updated_at
                    """,
                    str(body["account_id"]),
                    str(body.get("name") or body["account_id"]),
                    to_float(body.get("balance")),
                    str(body.get("account_type") or "girokonto"),
                    to_float(body.get("interest_rate")),
                    str(body.get("currency") or "EUR"),
                    str(body.get("iban") or ""),
                    int(time.time()),
                )
        except Exception as exc:
            log.warning("PG manual account upsert note: %s", exc)
    return web.json_response({"ok": True})


@finance_routes.post("/api/finance/budget")
async def post_budget(request: web.Request) -> web.Response:
    """Set monthly category budget in HA and PostgreSQL."""
    resp, body = await _forward_ha_service(request, "set_budget")
    if not resp["ok"]:
        return web.json_response({"ok": False, "error": resp.get("error")}, status=502)
    pool = get_pg_pool()
    if pool is not None and body and body.get("category"):
        try:
            async with pool.acquire() as conn:
                await conn.execute(
                    "INSERT INTO finance_budgets (category, monthly_limit, updated_at) VALUES ($1, $2, $3) ON CONFLICT (category) DO UPDATE SET monthly_limit = EXCLUDED.monthly_limit, updated_at = EXCLUDED.updated_at",
                    str(body["category"]),
                    to_float(body.get("monthly_limit")),
                    int(time.time()),
                )
        except Exception as exc:
            log.warning("PG budget upsert note: %s", exc)
    return web.json_response({"ok": True})


@finance_routes.post("/api/finance/category-rule")
async def post_category_rule(request: web.Request) -> web.Response:
    """Save a transaction category rule in HA and PostgreSQL."""
    resp, body = await _forward_ha_service(request, "set_category_rule")
    if not resp["ok"]:
        return web.json_response({"ok": False, "error": resp.get("error")}, status=502)
    pool = get_pg_pool()
    if pool is not None and body and body.get("pattern"):
        try:
            async with pool.acquire() as conn:
                await conn.execute(
                    "INSERT INTO finance_category_rules (pattern, category, updated_at) VALUES ($1, $2, $3) ON CONFLICT (pattern) DO UPDATE SET category = EXCLUDED.category, updated_at = EXCLUDED.updated_at",
                    str(body["pattern"]),
                    str(body.get("category") or "Other"),
                    int(time.time()),
                )
        except Exception as exc:
            log.warning("PG rule upsert note: %s", exc)
    return web.json_response({"ok": True})


@finance_routes.post("/api/finance/asset-override")
async def post_asset_override(request: web.Request) -> web.Response:
    """Save an asset class override in HA."""
    resp, _ = await _forward_ha_service(request, "set_asset_override")
    return web.json_response({"ok": resp["ok"], "error": resp.get("error")}, status=200 if resp["ok"] else 502)


@finance_routes.post("/api/finance/import-transactions")
async def post_import_transactions(request: web.Request) -> web.Response:
    """Import CSV/JSON transactions via HA fints.import_transactions."""
    resp, _ = await _forward_ha_service(request, "import_transactions")
    return web.json_response({"ok": resp["ok"], "error": resp.get("error")}, status=200 if resp["ok"] else 502)
