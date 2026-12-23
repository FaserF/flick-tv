"""Trading Webhooks (Trade Republic, Alpaca, Trading 212) for Hermes Agent Hub."""

from __future__ import annotations

import hashlib
import hmac
import html
import json
import logging
import os

from aiohttp import web

import app.webhooks as _webhooks_mod
from app.security import webhook_rate_limiter
from app.webhooks import TOPIC_FINANCE, TOPIC_OFFICE  # noqa: F401


def _send_telegram(text: str, thread_id: int) -> None:
    _webhooks_mod._send_telegram(text, thread_id)


log = logging.getLogger("hub.webhooks.trading")
trading_routes = web.RouteTableDef()
MAX_WEBHOOK_PAYLOAD_SIZE = 2 * 1024 * 1024  # 2MB


def _verify_webhook_signature(
    request: web.Request,
    secret_env_var: str,
    header_names: tuple[str, ...],
    raw_body: bytes = b"",
) -> bool:
    """Verify HMAC-SHA256 signature or shared secret header in constant time."""
    secret = os.getenv(secret_env_var, "") or os.getenv("HUB_SHARED_SECRET", "")
    if not secret:
        # If no secret configured, allow (default open for dev/test when unset)
        return True

    # 1. Direct Bearer or Token match
    auth_header = request.headers.get("Authorization", "").replace("Bearer ", "").strip()
    if auth_header and hmac.compare_digest(auth_header, secret):
        return True

    # 2. Cryptographic HMAC-SHA256 signature verification over raw payload
    if raw_body:
        calc_sig = hmac.new(secret.encode(), raw_body, hashlib.sha256).hexdigest()
        for hdr in header_names:
            sig_val = request.headers.get(hdr, "").strip()
            if not sig_val:
                continue
            if sig_val.startswith("sha256="):
                sig_val = sig_val[7:]
            if hmac.compare_digest(sig_val.lower(), calc_sig.lower()):
                return True

    # 3. Direct signature header token match (for services sending token as header)
    for hdr in header_names:
        sig_val = request.headers.get(hdr, "").strip()
        if not sig_val:
            continue
        if sig_val.startswith("sha256="):
            sig_val = sig_val[7:]
        if hmac.compare_digest(sig_val, secret):
            return True

    # 4. Query param token fallback
    query_token = request.query.get("token", "").strip()
    if query_token and hmac.compare_digest(query_token, secret):
        return True

    return False


def _check_rate_limit(request: web.Request, source: str) -> web.Response | None:
    client_ip = request.remote or "unknown"
    key = f"{source}:{client_ip}"
    allowed, retry_after = webhook_rate_limiter.is_allowed(key)
    if not allowed:
        log.warning("Rate limit exceeded for %s from IP %s", source, client_ip)
        return web.json_response(
            {"error": "Too Many Requests", "retry_after": retry_after},
            status=429,
            headers={"Retry-After": str(int(retry_after))},
        )
    return None


@trading_routes.post("/api/webhook/traderepublic")
async def traderepublic_webhook(request: web.Request) -> web.Response:
    """Handle Trade Republic events (order executions, dividends, price triggers)."""
    if rate_resp := _check_rate_limit(request, "traderepublic"):
        return rate_resp

    try:
        raw_body = await request.read()
    except Exception:
        return web.Response(text="Cannot read request body", status=400)

    if len(raw_body) > MAX_WEBHOOK_PAYLOAD_SIZE:
        return web.json_response({"error": "Payload Too Large"}, status=413)

    if not _verify_webhook_signature(
        request,
        "TRADEREPUBLIC_WEBHOOK_SECRET",
        ("X-TradeRepublic-Signature", "X-Webhook-Signature", "X-Signature-SHA256", "X-Hub-Signature-256"),
        raw_body=raw_body,
    ):
        return web.json_response({"error": "unauthorized"}, status=401)

    try:
        data = json.loads(raw_body.decode("utf-8")) if raw_body else {}
        if not isinstance(data, dict):
            return web.Response(text="Invalid JSON", status=400)
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    event = data.get("event", "timeline_event")
    item = data.get("item") or data.get("data") or {}
    title = str(item.get("title") or item.get("name") or "Trade Republic Event")
    subtitle = str(item.get("subtitle") or item.get("body") or "")
    amount, isin, price, change_pct = (
        item.get("amount"),
        item.get("isin", ""),
        item.get("price"),
        item.get("change_pct"),
    )
    amt_str = f"{amount:+.2f} €" if isinstance(amount, (int, float)) else f"{amount} €" if amount else ""
    if event == "dividend_payout" or "dividende" in title.lower() or "ausschüttung" in title.lower():
        text = (
            f"💰 <b>Trade Republic Dividende / Ertrag</b>\n\n<b>{html.escape(title)}</b>\n{html.escape(subtitle)}\n"
            + (f"Betrag: <b>{html.escape(amt_str)}</b>\n" if amt_str else "")
        )
    elif (
        event == "order_executed"
        or "order ausgeführt" in subtitle.lower()
        or "kauf" in title.lower()
        or "verkauf" in title.lower()
    ):
        if "test" in title.lower() or "test" in subtitle.lower() or isin.lower() == "test":
            log.info("Suppressed test trade alert: %s (%s)", title, subtitle)
            return web.json_response({"ok": True, "suppressed": True})
        text = (
            f"📈 <b>Trade Republic Order ausgeführt</b>\n\n<b>{html.escape(title)}</b>\n{html.escape(subtitle)}\n"
            + (f"Volumen: <b>{html.escape(amt_str.lstrip('+'))}</b>\n" if amt_str else "")
        )
    elif event == "price_threshold":
        price_str = f"{price:.2f} €" if isinstance(price, (int, float)) else str(price)
        pct_str = f" ({change_pct:+.2f}%)" if isinstance(change_pct, (int, float)) else ""
        text = (
            f"🎯 <b>Trade Republic Kursalarm</b>\n\n<b>{html.escape(title)}</b>"
            + (f" (<code>{html.escape(isin)}</code>)" if isin else "")
            + f"\nKurs: <b>{html.escape(price_str)}</b>{html.escape(pct_str)}\n{html.escape(subtitle)}"
        )
    elif event == "savings_plan_executed" or "sparplan" in subtitle.lower():
        text = (
            f"📅 <b>Trade Republic Sparplan ausgeführt</b>\n\n<b>{html.escape(title)}</b>\n{html.escape(subtitle)}\n"
            + (f"Betrag: <b>{html.escape(amt_str.lstrip('+'))}</b>\n" if amt_str else "")
        )
    else:
        text = f"💼 <b>Trade Republic Update</b>\n\n<b>{html.escape(title)}</b>\n{html.escape(subtitle)}"

    _send_telegram(text.strip(), thread_id=TOPIC_FINANCE)
    return web.json_response({"ok": True})


@trading_routes.post("/api/webhook/alpaca")
async def alpaca_webhook(request: web.Request) -> web.Response:
    """Handle Alpaca Paper & Live trade notifications and order fills."""
    if rate_resp := _check_rate_limit(request, "alpaca"):
        return rate_resp

    try:
        raw_body = await request.read()
    except Exception:
        return web.Response(text="Cannot read request body", status=400)
    if len(raw_body) > MAX_WEBHOOK_PAYLOAD_SIZE:
        return web.json_response({"error": "Payload Too Large"}, status=413)

    if not _verify_webhook_signature(
        request,
        "ALPACA_WEBHOOK_SECRET",
        ("X-Alpaca-Signature", "X-Webhook-Signature", "X-Signature-SHA256", "X-Hub-Signature-256"),
        raw_body=raw_body,
    ):
        return web.json_response({"error": "unauthorized"}, status=401)

    try:
        data = json.loads(raw_body.decode("utf-8")) if raw_body else {}
        if not isinstance(data, dict):
            return web.Response(text="Invalid JSON", status=400)
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    event_type = data.get("event", "trade_update")
    order = data.get("order", {})
    symbol = order.get("symbol", data.get("symbol", "N/A"))
    side = (order.get("side") or data.get("side", "")).upper()
    qty = order.get("filled_qty") or order.get("qty", "0")
    price = order.get("filled_avg_price") or order.get("limit_price", "0.0")

    text = (
        f"🦙 <b>Alpaca Paper Trading Update</b>\n\n"
        f"Event: <code>{html.escape(str(event_type))}</code>\n"
        f"Order: <b>{html.escape(side)} {html.escape(str(qty))}x {html.escape(symbol)}</b> @ ${float(price or 0):.2f}\n"
        f"Status: <code>{html.escape(str(order.get('status', 'unknown')))}</code>"
    )
    _send_telegram(text.strip(), thread_id=TOPIC_FINANCE)
    return web.json_response({"ok": True})


@trading_routes.post("/api/webhook/trading212")
async def trading212_webhook(request: web.Request) -> web.Response:
    """Handle Trading 212 Invest order executions and account alerts."""
    if rate_resp := _check_rate_limit(request, "trading212"):
        return rate_resp

    try:
        raw_body = await request.read()
    except Exception:
        return web.Response(text="Cannot read request body", status=400)
    if len(raw_body) > MAX_WEBHOOK_PAYLOAD_SIZE:
        return web.json_response({"error": "Payload Too Large"}, status=413)

    if not _verify_webhook_signature(
        request,
        "TRADING212_WEBHOOK_SECRET",
        ("X-Trading212-Signature", "X-Webhook-Signature", "X-Signature-SHA256", "X-Hub-Signature-256"),
        raw_body=raw_body,
    ):
        return web.json_response({"error": "unauthorized"}, status=401)

    try:
        data = json.loads(raw_body.decode("utf-8")) if raw_body else {}
        if not isinstance(data, dict):
            return web.Response(text="Invalid JSON", status=400)
    except Exception:
        return web.Response(text="Invalid JSON", status=400)

    action = data.get("action", "ORDER_UPDATE")
    ticker = data.get("ticker", "N/A")
    fill_price = data.get("fillPrice", 0.0)
    qty = data.get("filledQuantity", 0.0)

    text = (
        f"📊 <b>Trading 212 Invest Event</b>\n\n"
        f"Aktion: <b>{html.escape(str(action))}</b>\n"
        f"Ticker: <code>{html.escape(str(ticker))}</code>\n"
        f"Ausführung: {float(qty):.4f} Stk @ {float(fill_price):.2f} €"
    )
    _send_telegram(text.strip(), thread_id=TOPIC_FINANCE)
    return web.json_response({"ok": True})
