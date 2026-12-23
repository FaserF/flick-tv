"""Affiliate & Shortlink Redirect Funnel for Hermes Agent Hub & hub.example.com/go/*."""

from __future__ import annotations

import json
import logging
import os
from datetime import UTC, datetime
from typing import Any

log = logging.getLogger("shortlinks")

AFFILIATE_SHORTLINKS: dict[str, dict[str, str]] = {
    "tr": {
        "name": "Trade Republic (3.25% Zinsen & Gratis ETF-Sparpläne)",
        "env_key": "AFFILIATE_TRADEREPUBLIC_URL",
        "default_url": "https://refnocode.trade.re/bcnklq6w",
        "category": "finance_investing",
    },
    "finanzfluss": {
        "name": "Finanzfluss Copilot Portfolio Tracker",
        "env_key": "AFFILIATE_FINANZFLUSS_URL",
        "default_url": "https://www.finanzfluss.de/copilot/",
        "category": "finance_investing",
    },
    "ledger": {
        "name": "Ledger Hardware Security Wallet",
        "env_key": "AFFILIATE_LEDGER_URL",
        "default_url": "https://shop.ledger.com",
        "category": "finance_investing",
    },
    "audible": {
        "name": "Audible Wissenschafts- & KI-Hörbücher (Gratis-Probemonat)",
        "env_key": "AFFILIATE_AUDIBLE_URL",
        "default_url": "https://www.amazon.de/hz/audible/mlp",
        "category": "science_space",
    },
    "sponsor": {
        "name": "FaserF Open-Source & Smart Home Sponsoring",
        "env_key": "AFFILIATE_GITHUB_SPONSORS_URL",
        "default_url": "https://github.com/sponsors/FaserF",
        "category": "ai_technology",
    },
    "ha-hardware": {
        "name": "Home Assistant Green & Yellow Smart Home Hardware",
        "env_key": "AFFILIATE_HA_HARDWARE_URL",
        "default_url": "https://www.home-assistant.io/green/",
        "category": "smarthome_hacs",
    },
    "ha-router": {
        "name": "OpenWrt Wi-Fi 6/7 Router & Gateways (Home Assistant)",
        "env_key": "AFFILIATE_HA_ROUTER_URL",
        "default_url": "https://www.home-assistant.io/integrations/openwrt/",
        "category": "smarthome_hacs",
    },
    "ha-shelly": {
        "name": "Shelly Pro 3EM & Smart Energy Relais",
        "env_key": "AFFILIATE_HA_SHELLY_URL",
        "default_url": "https://www.home-assistant.io/integrations/shelly/",
        "category": "smarthome_hacs",
    },
    "ha-tasmota": {
        "name": "Tasmota Smart Plugs & Sensoren",
        "env_key": "AFFILIATE_HA_TASMOTA_URL",
        "default_url": "https://www.home-assistant.io/integrations/tasmota/",
        "category": "smarthome_hacs",
    },
    "ha-zigbee": {
        "name": "Home Assistant Connect ZBT-1 (Zigbee / Thread)",
        "env_key": "AFFILIATE_HA_ZIGBEE_URL",
        "default_url": "https://www.home-assistant.io/connectzbt1/",
        "category": "smarthome_hacs",
    },
    "ha-plugs": {
        "name": "Home Assistant Smart Energy & Messsteckdosen",
        "env_key": "AFFILIATE_HA_PLUGS_URL",
        "default_url": "https://www.home-assistant.io/integrations/#energy",
        "category": "smarthome_hacs",
    },
    "ha-vacuum": {
        "name": "Valetudo-kompatible Saugroboter (Home Assistant)",
        "env_key": "AFFILIATE_HA_VACUUM_URL",
        "default_url": "https://www.home-assistant.io/integrations/#vacuum",
        "category": "smarthome_hacs",
    },
}

TELEMETRY_PATH = os.getenv("AFFILIATE_TELEMETRY_PATH", "/data/affiliate_clicks_telemetry.json")


def resolve_affiliate_shortlink(slug: str, record_click: bool = True) -> dict[str, Any] | None:
    """Resolve `/go/{slug}` to target URL and record click metrics."""
    clean = (slug or "").strip().lower()
    spec = AFFILIATE_SHORTLINKS.get(clean)
    if not spec:
        return None
    target_url = os.getenv(spec["env_key"], "").strip() or spec["default_url"]
    if "EXAMPLE" in target_url:
        target_url = spec["default_url"]

    if record_click:
        try:
            telemetry: dict[str, Any] = {"total_clicks": 0, "by_slug": {}, "last_click_at": None}
            if os.path.isfile(TELEMETRY_PATH):
                with open(TELEMETRY_PATH, encoding="utf-8") as f:
                    telemetry = json.load(f)
            telemetry["total_clicks"] = int(telemetry.get("total_clicks", 0)) + 1
            by_slug = telemetry.setdefault("by_slug", {})
            entry = by_slug.get(clean, {"clicks": 0, "name": spec["name"], "category": spec["category"]})
            entry["clicks"] = int(entry.get("clicks", 0)) + 1
            entry["target_url"] = target_url
            entry["last_clicked_at"] = datetime.now(UTC).isoformat()
            by_slug[clean] = entry
            telemetry["last_click_at"] = entry["last_clicked_at"]
            os.makedirs(os.path.dirname(TELEMETRY_PATH), exist_ok=True)
            with open(f"{TELEMETRY_PATH}.tmp", "w", encoding="utf-8") as f:
                json.dump(telemetry, f, indent=2, ensure_ascii=False)
            os.replace(f"{TELEMETRY_PATH}.tmp", TELEMETRY_PATH)
        except Exception as exc:
            log.debug("Telemetry record skipped: %s", exc)

    return {"slug": clean, "target_url": target_url, "name": spec["name"]}
