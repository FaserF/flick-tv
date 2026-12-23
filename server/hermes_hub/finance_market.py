"""Finance market data, benchmark comparison, asset detail & CSV export (PG18 cached)."""

from __future__ import annotations

import csv
import io
import json
import logging
import time
from typing import Any
from urllib.parse import quote

import aiohttp
from aiohttp import web

from .pg_state import get_pg_pool
from .upstream import upstream

log = logging.getLogger("hub.finance.market")
finance_market_routes = web.RouteTableDef()

BENCHMARK_SYMBOLS: dict[str, tuple[str, str]] = {
    "msci_world": ("IWDA.AS", "MSCI World (IWDA)"),
    "sp500": ("^GSPC", "S&P 500"),
    "dax": ("^GDAXI", "DAX 40"),
    "btc": ("BTC-EUR", "Bitcoin (EUR)"),
}

RANGE_MAP = {
    "1w": ("5d", "1h"),
    "1m": ("1mo", "1d"),
    "3m": ("3mo", "1d"),
    "6m": ("6mo", "1d"),
    "1y": ("1y", "1d"),
    "5y": ("5y", "1wk"),
    "max": ("max", "1mo"),
}

CHART_TTL_SEC = 6 * 3600
META_TTL_SEC = 7 * 86400
_YAHOO_HEADERS = {"User-Agent": "Mozilla/5.0 (compatible; JarvisHub/1.0)"}


async def init_finance_market_db() -> bool:
    """Create `finance_market_cache` table in PostgreSQL 18."""
    pool = get_pg_pool()
    if pool is None:
        return False
    try:
        async with pool.acquire() as conn:
            await conn.execute(
                """
                CREATE TABLE IF NOT EXISTS finance_market_cache (
                    cache_key TEXT PRIMARY KEY,
                    payload JSONB NOT NULL,
                    fetched_at BIGINT NOT NULL
                );
                """
            )
        return True
    except Exception as exc:
        log.warning("Failed initializing finance_market_cache: %s", exc)
        return False


async def _get_cached(key: str, ttl_sec: int) -> dict[str, Any] | None:
    pool = get_pg_pool()
    if pool is None:
        return None
    try:
        async with pool.acquire() as conn:
            row = await conn.fetchrow(
                "SELECT payload, fetched_at FROM finance_market_cache WHERE cache_key = $1",
                key,
            )
            if row and (int(time.time()) - int(row["fetched_at"])) < ttl_sec:
                raw = row["payload"]
                return json.loads(raw) if isinstance(raw, str) else dict(raw)
    except Exception as exc:
        log.debug("Market cache read note (%s): %s", key, exc)
    return None


async def _set_cached(key: str, payload: dict[str, Any]) -> None:
    pool = get_pg_pool()
    if pool is None:
        return
    try:
        async with pool.acquire() as conn:
            await conn.execute(
                """
                INSERT INTO finance_market_cache (cache_key, payload, fetched_at)
                VALUES ($1, $2::jsonb, $3)
                ON CONFLICT (cache_key) DO UPDATE SET
                    payload = EXCLUDED.payload,
                    fetched_at = EXCLUDED.fetched_at
                """,
                key,
                json.dumps(payload),
                int(time.time()),
            )
    except Exception as exc:
        log.debug("Market cache write note (%s): %s", key, exc)


async def _fetch_yahoo_chart(symbol: str, range_key: str) -> dict[str, Any]:
    y_range, y_interval = RANGE_MAP.get(range_key.lower(), ("1y", "1d"))
    cache_key = f"chart:{symbol}:{y_range}:{y_interval}"
    cached = await _get_cached(cache_key, CHART_TTL_SEC)
    if cached is not None:
        return cached

    url = f"https://query1.finance.yahoo.com/v8/finance/chart/{quote(symbol)}?range={y_range}&interval={y_interval}"
    try:
        async with upstream.http.get(url, headers=_YAHOO_HEADERS, timeout=aiohttp.ClientTimeout(total=10)) as resp:
            if resp.status != 200:
                return {"ok": False, "error": f"Yahoo HTTP {resp.status}"}
            raw = await resp.json(content_type=None)
        res = (raw.get("chart") or {}).get("result") or []
        if not res:
            return {"ok": False, "error": "empty_chart"}
        node = res[0]
        timestamps = node.get("timestamp") or []
        closes = ((node.get("indicators") or {}).get("quote") or [{}])[0].get("close") or []
        points: list[dict[str, Any]] = []
        base_price: float | None = None
        for ts, price in zip(timestamps, closes, strict=False):
            if price is None:
                continue
            p = float(price)
            if base_price is None and p > 0:
                base_price = p
            pct = ((p - base_price) / base_price * 100.0) if base_price else 0.0
            points.append({"ts": int(ts), "price": round(p, 4), "pct": round(pct, 2)})
        meta = node.get("meta") or {}
        out = {
            "ok": True,
            "symbol": symbol,
            "currency": meta.get("currency", "EUR"),
            "regularMarketPrice": meta.get("regularMarketPrice"),
            "fiftyTwoWeekHigh": meta.get("fiftyTwoWeekHigh"),
            "fiftyTwoWeekLow": meta.get("fiftyTwoWeekLow"),
            "points": points,
        }
        await _set_cached(cache_key, out)
        return out
    except Exception as exc:
        return {"ok": False, "error": str(exc)}


async def _resolve_yahoo_symbol(query_str: str) -> dict[str, Any]:
    cache_key = f"sym:{query_str.lower()}"
    cached = await _get_cached(cache_key, META_TTL_SEC)
    if cached is not None:
        return cached
    url = f"https://query1.finance.yahoo.com/v1/finance/search?q={quote(query_str)}&quotesCount=3&newsCount=0"
    try:
        async with upstream.http.get(url, headers=_YAHOO_HEADERS, timeout=aiohttp.ClientTimeout(total=8)) as resp:
            if resp.status == 200:
                raw = await resp.json(content_type=None)
                quotes = raw.get("quotes") or []
                if quotes:
                    q0 = quotes[0]
                    out = {
                        "symbol": str(q0.get("symbol") or ""),
                        "shortname": str(q0.get("shortname") or q0.get("longname") or ""),
                        "quoteType": str(q0.get("quoteType") or ""),
                        "exchange": str(q0.get("exchDisp") or q0.get("exchange") or ""),
                        "sector": str(q0.get("sectorDisp") or q0.get("sector") or ""),
                        "industry": str(q0.get("industryDisp") or q0.get("industry") or ""),
                    }
                    await _set_cached(cache_key, out)
                    return out
    except Exception as exc:
        log.debug("Yahoo symbol search note (%s): %s", query_str, exc)
    return {}


def build_finanzfluss_url(isin: str, asset_class: str, name: str = "") -> str:
    """Build a direct Finanzfluss deep-link for an ETF, stock, or search query."""
    clean_isin = isin.strip().upper()
    if clean_isin and asset_class.lower() == "etf":
        return f"https://www.finanzfluss.de/informer/etf/{clean_isin.lower()}/"
    q = clean_isin or name.strip()
    return f"https://www.finanzfluss.de/suche/?q={quote(q)}"


@finance_market_routes.get("/api/finance/benchmarks")
async def get_finance_benchmarks(request: web.Request) -> web.Response:
    """Return normalized % benchmark series (MSCI World, S&P 500, DAX, BTC)."""
    range_key = request.query.get("range", "1y").lower()
    series: dict[str, Any] = {}
    for key, (symbol, label) in BENCHMARK_SYMBOLS.items():
        chart = await _fetch_yahoo_chart(symbol, range_key)
        if chart.get("ok"):
            series[key] = {
                "label": label,
                "symbol": symbol,
                "points": chart.get("points", []),
            }
    return web.json_response({"ok": True, "range": range_key, "benchmarks": series})


@finance_market_routes.get("/api/finance/asset/{asset_id}")
async def get_finance_asset_detail(request: web.Request) -> web.Response:
    """Return enriched stock/ETF metadata, price history chart, and Finanzfluss link."""
    asset_id = request.match_info["asset_id"].strip()
    range_key = request.query.get("range", "1y").lower()
    isin = request.query.get("isin", "").strip()
    name = request.query.get("name", "").strip()
    asset_class = request.query.get("asset_class", "stock").strip()

    pos_row: dict[str, Any] | None = None
    pool = get_pg_pool()
    if pool is not None:
        try:
            async with pool.acquire() as conn:
                row = await conn.fetchrow(
                    "SELECT * FROM finance_positions WHERE position_id = $1 OR isin = $1 LIMIT 1",
                    asset_id,
                )
                if row:
                    pos_row = dict(row)
                    isin = isin or str(pos_row.get("isin") or "")
                    name = name or str(pos_row.get("name") or "")
                    asset_class = str(pos_row.get("asset_class") or asset_class)
        except Exception as exc:
            log.debug("Asset DB lookup note: %s", exc)

    lookup_query = isin or (pos_row or {}).get("ticker") or name or asset_id
    meta = await _resolve_yahoo_symbol(str(lookup_query))
    symbol = str(meta.get("symbol") or (pos_row or {}).get("ticker") or "")
    chart = await _fetch_yahoo_chart(symbol, range_key) if symbol else {"ok": False, "points": []}

    return web.json_response(
        {
            "ok": True,
            "asset_id": asset_id,
            "position": pos_row,
            "market_meta": meta,
            "chart": chart,
            "finanzfluss_url": build_finanzfluss_url(isin, asset_class, name),
        }
    )


@finance_market_routes.get("/api/finance/export.csv")
async def get_finance_export_csv(request: web.Request) -> web.Response:
    """Export portfolio positions or transactions as CSV."""
    kind = request.query.get("kind", "positions").lower()
    pool = get_pg_pool()
    buf = io.StringIO()
    writer = csv.writer(buf)

    if pool is not None:
        async with pool.acquire() as conn:
            if kind == "transactions":
                rows = await conn.fetch(
                    "SELECT tx_date, account_id, applicant_name, purpose, category, amount, currency FROM finance_transactions ORDER BY tx_date DESC LIMIT 1000"
                )
                writer.writerow(["date", "account_id", "applicant", "purpose", "category", "amount", "currency"])
                for r in rows:
                    writer.writerow(
                        [
                            r["tx_date"],
                            r["account_id"],
                            r["applicant_name"],
                            r["purpose"],
                            r["category"],
                            r["amount"],
                            r["currency"],
                        ]
                    )
            else:
                rows = await conn.fetch(
                    "SELECT name, isin, ticker, broker, asset_class, quantity, current_price, market_value, invested, profit_loss, profit_loss_percent FROM finance_positions ORDER BY market_value DESC"
                )
                writer.writerow(
                    [
                        "name",
                        "isin",
                        "ticker",
                        "broker",
                        "asset_class",
                        "quantity",
                        "current_price",
                        "market_value",
                        "invested",
                        "profit_loss",
                        "profit_loss_percent",
                    ]
                )
                for r in rows:
                    writer.writerow(
                        [
                            r["name"],
                            r["isin"],
                            r["ticker"],
                            r["broker"],
                            r["asset_class"],
                            r["quantity"],
                            r["current_price"],
                            r["market_value"],
                            r["invested"],
                            r["profit_loss"],
                            r["profit_loss_percent"],
                        ]
                    )

    return web.Response(
        text=buf.getvalue(),
        content_type="text/csv",
        headers={"Content-Disposition": f'attachment; filename="hermes_finance_{kind}.csv"'},
    )
