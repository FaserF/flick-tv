"""PostgreSQL 18 schema, sync, and movement audit log for Jarvis Finance Engine."""

from __future__ import annotations

import json
import logging
import time
from datetime import UTC, datetime
from typing import Any

from .pg_state import get_pg_pool

log = logging.getLogger("hub.finance.pg")


def to_float(val: Any, default: float = 0.0) -> float:
    try:
        return float(val)
    except (TypeError, ValueError):
        return default


async def init_finance_db() -> bool:
    """Create normalized finance tables and movement audit log in PostgreSQL 18."""
    pool = get_pg_pool()
    if pool is None:
        return False
    try:
        async with pool.acquire() as conn:
            await conn.execute(
                """
                CREATE TABLE IF NOT EXISTS finance_snapshots (
                    snapshot_date TEXT PRIMARY KEY,
                    net_worth DOUBLE PRECISION NOT NULL DEFAULT 0,
                    total_cash DOUBLE PRECISION NOT NULL DEFAULT 0,
                    total_depot DOUBLE PRECISION NOT NULL DEFAULT 0,
                    etfs_total DOUBLE PRECISION NOT NULL DEFAULT 0,
                    stocks_total DOUBLE PRECISION NOT NULL DEFAULT 0,
                    crypto_total DOUBLE PRECISION NOT NULL DEFAULT 0,
                    expected_annual_interest DOUBLE PRECISION NOT NULL DEFAULT 0,
                    updated_at BIGINT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS finance_positions (
                    position_id TEXT PRIMARY KEY,
                    isin TEXT NOT NULL DEFAULT '',
                    ticker TEXT NOT NULL DEFAULT '',
                    name TEXT NOT NULL,
                    broker TEXT NOT NULL DEFAULT '',
                    asset_class TEXT NOT NULL DEFAULT 'stock',
                    quantity DOUBLE PRECISION NOT NULL DEFAULT 0,
                    current_price DOUBLE PRECISION NOT NULL DEFAULT 0,
                    market_value DOUBLE PRECISION NOT NULL DEFAULT 0,
                    invested DOUBLE PRECISION NOT NULL DEFAULT 0,
                    profit_loss DOUBLE PRECISION NOT NULL DEFAULT 0,
                    profit_loss_percent DOUBLE PRECISION NOT NULL DEFAULT 0,
                    updated_at BIGINT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS finance_transactions (
                    tx_id TEXT PRIMARY KEY,
                    account_id TEXT NOT NULL DEFAULT '',
                    tx_date TEXT NOT NULL DEFAULT '',
                    amount DOUBLE PRECISION NOT NULL DEFAULT 0,
                    currency TEXT NOT NULL DEFAULT 'EUR',
                    purpose TEXT NOT NULL DEFAULT '',
                    applicant_name TEXT NOT NULL DEFAULT '',
                    category TEXT NOT NULL DEFAULT 'Other',
                    is_internal BOOLEAN NOT NULL DEFAULT FALSE,
                    updated_at BIGINT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS finance_accounts (
                    account_id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    balance DOUBLE PRECISION NOT NULL DEFAULT 0,
                    account_type TEXT NOT NULL DEFAULT 'girokonto',
                    interest_rate DOUBLE PRECISION NOT NULL DEFAULT 0,
                    currency TEXT NOT NULL DEFAULT 'EUR',
                    iban TEXT NOT NULL DEFAULT '',
                    broker TEXT NOT NULL DEFAULT '',
                    updated_at BIGINT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS finance_budgets (
                    category TEXT PRIMARY KEY,
                    monthly_limit DOUBLE PRECISION NOT NULL DEFAULT 0,
                    updated_at BIGINT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS finance_category_rules (
                    pattern TEXT PRIMARY KEY,
                    category TEXT NOT NULL,
                    updated_at BIGINT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS finance_movements (
                    id BIGSERIAL PRIMARY KEY,
                    event_type TEXT NOT NULL,
                    entity_id TEXT NOT NULL,
                    delta DOUBLE PRECISION NOT NULL DEFAULT 0,
                    old_value JSONB,
                    new_value JSONB,
                    recorded_at BIGINT NOT NULL
                );
                CREATE INDEX IF NOT EXISTS idx_finance_movements_recorded ON finance_movements (recorded_at DESC);
                """
            )
        return True
    except Exception as exc:
        log.warning("Failed initializing finance_* PostgreSQL tables: %s", exc)
        return False


async def record_movement(
    conn: Any,
    event_type: str,
    entity_id: str,
    delta: float,
    old_val: dict[str, Any] | None,
    new_val: dict[str, Any] | None,
    ts: int,
) -> None:
    """Append an immutable balance/position/transaction movement to finance_movements."""
    await conn.execute(
        """
        INSERT INTO finance_movements (event_type, entity_id, delta, old_value, new_value, recorded_at)
        VALUES ($1, $2, $3, $4::jsonb, $5::jsonb, $6)
        """,
        event_type,
        entity_id,
        delta,
        json.dumps(old_val) if old_val is not None else None,
        json.dumps(new_val) if new_val is not None else None,
        ts,
    )


async def sync_ha_to_pg(
    entities: dict[str, dict[str, Any]],
    fints_tx_accounts: list[dict[str, Any]] | None = None,
) -> None:
    """Persist HA Wealth Hub states, positions, accounts, and transactions into PostgreSQL 18."""
    pool = get_pg_pool()
    if pool is None:
        return
    now_ts = int(time.time())
    nw = entities.get("aggregated_net_worth", {})
    cash = entities.get("total_cash", {})
    depot = entities.get("aggregated_depot", {})
    interest = entities.get("expected_interest", {})
    nw_attrs = nw.get("attributes") or {}
    cash_attrs = cash.get("attributes") or {}

    try:
        async with pool.acquire() as conn:
            today = datetime.now(UTC).strftime("%Y-%m-%d")
            if nw.get("enabled"):
                await conn.execute(
                    """
                    INSERT INTO finance_snapshots
                        (snapshot_date, net_worth, total_cash, total_depot, etfs_total, stocks_total, crypto_total, expected_annual_interest, updated_at)
                    VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
                    ON CONFLICT (snapshot_date) DO UPDATE SET
                        net_worth = EXCLUDED.net_worth, total_cash = EXCLUDED.total_cash,
                        total_depot = EXCLUDED.total_depot, etfs_total = EXCLUDED.etfs_total,
                        stocks_total = EXCLUDED.stocks_total, crypto_total = EXCLUDED.crypto_total,
                        expected_annual_interest = EXCLUDED.expected_annual_interest, updated_at = EXCLUDED.updated_at
                    """,
                    today,
                    to_float(nw.get("state")),
                    to_float(cash.get("state")),
                    to_float(depot.get("state")),
                    to_float(nw_attrs.get("etfs_total")),
                    to_float(nw_attrs.get("stocks_total")),
                    to_float(nw_attrs.get("crypto_total")),
                    to_float(
                        interest.get("state") if interest.get("enabled") else cash_attrs.get("expected_annual_interest")
                    ),
                    now_ts,
                )

            for snap in nw_attrs.get("daily_history_30d") or []:
                sdate = str(snap.get("date") or "")
                if sdate:
                    await conn.execute(
                        """
                        INSERT INTO finance_snapshots
                            (snapshot_date, net_worth, total_cash, total_depot, etfs_total, stocks_total, crypto_total, expected_annual_interest, updated_at)
                        VALUES ($1, $2, $3, $4, $5, $6, $7, 0, $8)
                        ON CONFLICT (snapshot_date) DO NOTHING
                        """,
                        sdate,
                        to_float(snap.get("net_worth")),
                        to_float(snap.get("total_cash")),
                        to_float(snap.get("total_depot")),
                        to_float(snap.get("etfs_total")),
                        to_float(snap.get("stocks_total")),
                        to_float(snap.get("crypto_total")),
                        now_ts,
                    )

            for acc in cash_attrs.get("cash_accounts") or []:
                name = str(acc.get("name") or "")
                broker = str(acc.get("broker") or "")
                acc_id = f"{broker}:{name}".lower().replace(" ", "_")
                if not name:
                    continue
                new_bal = to_float(acc.get("balance"))
                prev = await conn.fetchrow("SELECT balance FROM finance_accounts WHERE account_id = $1", acc_id)
                if prev is None or abs(to_float(prev["balance"]) - new_bal) > 0.009:
                    old_b = to_float(prev["balance"]) if prev else 0.0
                    await record_movement(
                        conn,
                        "account_balance",
                        acc_id,
                        round(new_bal - old_b, 2),
                        {"balance": old_b} if prev else None,
                        {"balance": new_bal},
                        now_ts,
                    )
                await conn.execute(
                    """
                    INSERT INTO finance_accounts
                        (account_id, name, balance, account_type, interest_rate, currency, iban, broker, updated_at)
                    VALUES ($1, $2, $3, $4, $5, $6, '', $7, $8)
                    ON CONFLICT (account_id) DO UPDATE SET
                        balance = EXCLUDED.balance, account_type = EXCLUDED.account_type,
                        interest_rate = EXCLUDED.interest_rate, updated_at = EXCLUDED.updated_at
                    """,
                    acc_id,
                    name,
                    new_bal,
                    str(acc.get("account_category") or "girokonto"),
                    to_float(acc.get("interest_rate")),
                    str(acc.get("currency") or "EUR"),
                    broker,
                    now_ts,
                )

            all_pos: list[dict[str, Any]] = []
            for cls_key in ("etfs_total", "stocks_total", "crypto_total"):
                cls_attrs = (entities.get(cls_key) or {}).get("attributes") or {}
                all_pos.extend(cls_attrs.get("positions") or [])
            if not all_pos:
                top_attrs = (entities.get("top_stock") or {}).get("attributes") or {}
                flop_attrs = (entities.get("flop_stock") or {}).get("attributes") or {}
                all_pos = list(top_attrs.get("top_5") or []) + list(flop_attrs.get("flop_5") or [])

            for pos in all_pos:
                pid = str(pos.get("id") or pos.get("isin") or pos.get("name") or "")
                if not pid:
                    continue
                new_mv = to_float(pos.get("market_value"))
                new_qty = to_float(pos.get("quantity"))
                prev_p = await conn.fetchrow(
                    "SELECT quantity, market_value FROM finance_positions WHERE position_id = $1", pid
                )
                if prev_p is None or abs(to_float(prev_p["quantity"]) - new_qty) > 1e-6:
                    old_mv = to_float(prev_p["market_value"]) if prev_p else 0.0
                    await record_movement(
                        conn,
                        "position_change",
                        pid,
                        round(new_mv - old_mv, 2),
                        {"quantity": to_float(prev_p["quantity"]), "market_value": old_mv} if prev_p else None,
                        {"quantity": new_qty, "market_value": new_mv},
                        now_ts,
                    )
                await conn.execute(
                    """
                    INSERT INTO finance_positions
                        (position_id, isin, ticker, name, broker, asset_class, quantity, current_price, market_value, invested, profit_loss, profit_loss_percent, updated_at)
                    VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13)
                    ON CONFLICT (position_id) DO UPDATE SET
                        current_price = EXCLUDED.current_price, market_value = EXCLUDED.market_value,
                        quantity = EXCLUDED.quantity, invested = EXCLUDED.invested,
                        profit_loss = EXCLUDED.profit_loss, profit_loss_percent = EXCLUDED.profit_loss_percent, updated_at = EXCLUDED.updated_at
                    """,
                    pid,
                    str(pos.get("isin") or ""),
                    str(pos.get("ticker") or ""),
                    str(pos.get("name") or pid),
                    str(pos.get("broker") or ""),
                    str(pos.get("asset_class") or "stock"),
                    new_qty,
                    to_float(pos.get("current_price")),
                    new_mv,
                    to_float(pos.get("invested")),
                    to_float(pos.get("profit_loss")),
                    to_float(pos.get("profit_loss_percent")),
                    now_ts,
                )

            for tx in fints_tx_accounts or []:
                tx_id = str(
                    tx.get("tx_id")
                    or f"{tx.get('account_id', '')}:{tx.get('date', '')}:{tx.get('amount', 0)}:{str(tx.get('purpose', ''))[:40]}"
                )
                res_tx = await conn.execute(
                    """
                    INSERT INTO finance_transactions
                        (tx_id, account_id, tx_date, amount, currency, purpose, applicant_name, category, is_internal, updated_at)
                    VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10)
                    ON CONFLICT (tx_id) DO NOTHING
                    """,
                    tx_id,
                    str(tx.get("account_id") or ""),
                    str(tx.get("date") or ""),
                    to_float(tx.get("amount")),
                    str(tx.get("currency") or "EUR"),
                    str(tx.get("purpose") or ""),
                    str(tx.get("applicant_name") or ""),
                    str(tx.get("category") or "Other"),
                    bool(tx.get("is_internal", False)),
                    now_ts,
                )
                if res_tx == "INSERT 0 1":
                    await record_movement(
                        conn,
                        "transaction",
                        tx_id,
                        to_float(tx.get("amount")),
                        None,
                        {
                            "date": str(tx.get("date") or ""),
                            "applicant": str(tx.get("applicant_name") or ""),
                            "amount": to_float(tx.get("amount")),
                        },
                        now_ts,
                    )

            budget_attrs = (entities.get("budget_remaining") or {}).get("attributes") or {}
            for b in budget_attrs.get("budgets") or []:
                cat = str(b.get("category") or "")
                if cat:
                    await conn.execute(
                        "INSERT INTO finance_budgets (category, monthly_limit, updated_at) VALUES ($1, $2, $3) ON CONFLICT (category) DO UPDATE SET monthly_limit = EXCLUDED.monthly_limit, updated_at = EXCLUDED.updated_at",
                        cat,
                        to_float(b.get("limit") or b.get("monthly_limit")),
                        now_ts,
                    )
    except Exception as exc:
        log.warning("PostgreSQL finance sync error: %s", exc)


async def read_pg_collections() -> dict[str, list[dict[str, Any]]]:
    """Read snapshots, positions, transactions, accounts, budgets, rules, and movements from PG18."""
    pool = get_pg_pool()
    result: dict[str, list[dict[str, Any]]] = {
        "snapshots": [],
        "positions": [],
        "transactions": [],
        "accounts": [],
        "budgets": [],
        "rules": [],
        "movements": [],
    }
    if pool is None:
        return result
    try:
        async with pool.acquire() as conn:
            result["snapshots"] = [
                dict(r)
                for r in await conn.fetch(
                    "SELECT snapshot_date, net_worth, total_cash, total_depot, etfs_total, stocks_total, crypto_total, expected_annual_interest FROM finance_snapshots ORDER BY snapshot_date ASC LIMIT 365"
                )
            ]
            result["positions"] = [
                dict(r) for r in await conn.fetch("SELECT * FROM finance_positions ORDER BY market_value DESC")
            ]
            result["transactions"] = [
                dict(r) for r in await conn.fetch("SELECT * FROM finance_transactions ORDER BY tx_date DESC LIMIT 500")
            ]
            result["accounts"] = [
                dict(r) for r in await conn.fetch("SELECT * FROM finance_accounts ORDER BY balance DESC")
            ]
            result["budgets"] = [
                dict(r)
                for r in await conn.fetch("SELECT category, monthly_limit FROM finance_budgets ORDER BY category ASC")
            ]
            result["rules"] = [
                dict(r)
                for r in await conn.fetch("SELECT pattern, category FROM finance_category_rules ORDER BY pattern ASC")
            ]
            result["movements"] = [
                dict(r)
                for r in await conn.fetch(
                    "SELECT id, event_type, entity_id, delta, recorded_at FROM finance_movements ORDER BY recorded_at DESC, id DESC LIMIT 100"
                )
            ]
    except Exception as exc:
        log.warning("PostgreSQL finance read error: %s", exc)
    return result
