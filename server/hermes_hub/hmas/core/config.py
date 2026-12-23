"""HMAS Core configuration loader."""

from __future__ import annotations

import os

# OmniRoute
_omni_url = (
    os.getenv("OMNIROUTE_BASE_URL")
    or os.getenv("OMNIROUTE_INTERNAL_URL")
    or os.getenv("OMNIROUTE_URL")
    or "http://omniroute:20128/v1"
)
OMNIROUTE_BASE_URL = _omni_url.rstrip("/")
OMNIROUTE_API_KEY = (
    os.getenv("OMNIROUTE_API_KEY")
    or os.getenv("OMNIROUTE_JARVIS_API_KEY")
    or os.getenv("OPENAI_API_KEY")
    or os.getenv("OMNIROUTE_ADMIN_KEY")
    or ""
)
OMNIROUTE_TIMEOUT = int(os.getenv("OMNIROUTE_TIMEOUT_SECONDS", "60"))

# MCPHub
_mcphub_url = os.getenv("MCPHUB_URL") or os.getenv("MCPHUB_INTERNAL_URL") or "http://mcphub:3000"
MCPHUB_URL = _mcphub_url.rstrip("/")
MCPHUB_TOKEN = os.getenv("MCPHUB_TOKEN", "")
MCPHUB_TIMEOUT = int(os.getenv("MCPHUB_TIMEOUT_SECONDS", "30"))

# Telegram
TELEGRAM_BOT_TOKEN = os.getenv("TELEGRAM_BOT_TOKEN", "")
TELEGRAM_ALLOWED_USER_ID = os.getenv("TELEGRAM_ALLOWED_USER_ID", "").strip()
TELEGRAM_ADMIN_CHAT_ID = os.getenv("TELEGRAM_ADMIN_CHAT_ID", TELEGRAM_ALLOWED_USER_ID).strip()

# Coding sub-agents
_paseo_url = os.getenv("PASEO_SERVER_URL") or os.getenv("PASEO_INTERNAL_URL") or "http://paseo:6767"
PASEO_SERVER_URL = _paseo_url.rstrip("/")
PASEO_API_KEY = os.getenv("PASEO_API_KEY", "")

JULES_API_KEY = os.getenv("JULES_API_KEY", "")
JULES_DEFAULT_AUTO_APPROVE = os.getenv("JULES_DEFAULT_AUTO_APPROVE", "false").lower() == "true"

# Watchdog limits
WATCHDOG_HOURLY_TOKEN_BUDGET = int(os.getenv("WATCHDOG_HOURLY_TOKEN_BUDGET", "500000"))
WATCHDOG_DAILY_COST_BUDGET = float(os.getenv("WATCHDOG_DAILY_COST_BUDGET", "25.0"))
WATCHDOG_MAX_TASK_LOOPS = int(os.getenv("WATCHDOG_MAX_TASK_LOOPS", "5"))
WATCHDOG_STRICT_HITL = os.getenv("WATCHDOG_STRICT_HITL", "true").lower() == "true"

# Storage
HMAS_DATA_DIR = os.getenv("HMAS_DATA_DIR", "/data/hmas")
HMAS_SQLITE_PATH = os.getenv("HMAS_SQLITE_PATH", os.path.join(HMAS_DATA_DIR, "hmas_state.db"))
