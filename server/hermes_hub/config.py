"""Environment configuration for Hermes Agent Hub."""

import os
import secrets

from .config_overlay import env_or_overlay

BOT_TOKEN = os.getenv("TELEGRAM_BOT_TOKEN", "")
BOT_USERNAME = str(env_or_overlay("TELEGRAM_BOT_USERNAME", "bot_username", ""))
_RUNTIME_BOT_USERNAME = ""


def set_bot_username(username: str) -> None:
    global _RUNTIME_BOT_USERNAME
    _RUNTIME_BOT_USERNAME = username.strip().lstrip("@")


def get_bot_username() -> str:
    return _RUNTIME_BOT_USERNAME or BOT_USERNAME.strip().lstrip("@")


ALLOWED_USER_ID = os.getenv("TELEGRAM_ALLOWED_USER_ID", "").strip()
PUBLIC_URL = str(env_or_overlay("HUB_PUBLIC_URL", "public_url", "http://localhost:8090")).rstrip("/")
PORT = int(os.getenv("HUB_PORT", "8090"))
DATA_DIR = os.getenv("HUB_DATA_DIR", "/data")

# Optional OpenID Connect (OIDC) SSO configuration
OIDC_ENABLED = os.getenv("OIDC_ENABLED", "false").strip().lower() in ("1", "true", "yes", "on")
OIDC_FORCE_SSO = os.getenv("OIDC_FORCE_SSO", "false").strip().lower() in ("1", "true", "yes", "on")
OIDC_SEAMLESS_SSO = os.getenv("OIDC_SEAMLESS_SSO", "false").strip().lower() in ("1", "true", "yes", "on")
OIDC_ISSUER_URL = os.getenv("OIDC_ISSUER_URL", "").strip().rstrip("/")
OIDC_CLIENT_ID = os.getenv("OIDC_CLIENT_ID", "").strip()
OIDC_CLIENT_SECRET = os.getenv("OIDC_CLIENT_SECRET", "").strip()
OIDC_PROVIDER_NAME = os.getenv("OIDC_PROVIDER_NAME", "Home Assistant SSO").strip() or "Home Assistant SSO"
OIDC_SCOPES = os.getenv("OIDC_SCOPES", "openid profile email").strip() or "openid profile email"
OIDC_ALLOWED_EMAILS = {e.strip().lower() for e in os.getenv("OIDC_ALLOWED_EMAILS", "").split(",") if e.strip()}
OIDC_ALLOWED_SUBS = {s.strip() for s in os.getenv("OIDC_ALLOWED_SUBS", "").split(",") if s.strip()}

# Native Telegram OIDC (https://oauth.telegram.org) & auth feature flags
AUTH_TELEGRAM_LEGACY_WIDGET_ENABLED = os.getenv("AUTH_TELEGRAM_LEGACY_WIDGET_ENABLED", "false").strip().lower() in (
    "1",
    "true",
    "yes",
    "on",
)
AUTH_TELEGRAM_OIDC_ENABLED = os.getenv("AUTH_TELEGRAM_OIDC_ENABLED", "false").strip().lower() in (
    "1",
    "true",
    "yes",
    "on",
)
AUTH_TELEGRAM_AUTO_SSO = os.getenv("AUTH_TELEGRAM_AUTO_SSO", "true").strip().lower() in ("1", "true", "yes", "on")
TELEGRAM_OIDC_ISSUER_URL = os.getenv("TELEGRAM_OIDC_ISSUER_URL", "https://oauth.telegram.org").strip().rstrip("/")
TELEGRAM_OIDC_CLIENT_ID = os.getenv("TELEGRAM_OIDC_CLIENT_ID", "").strip()
TELEGRAM_OIDC_CLIENT_SECRET = os.getenv("TELEGRAM_OIDC_CLIENT_SECRET", "").strip()
TELEGRAM_OIDC_SCOPES = os.getenv("TELEGRAM_OIDC_SCOPES", "openid profile").strip() or "openid profile"
TELEGRAM_OIDC_PROVIDER_NAME = os.getenv("TELEGRAM_OIDC_PROVIDER_NAME", "Telegram SSO").strip() or "Telegram SSO"

def _resolve_session_secret() -> bytes:
    env_secret = os.getenv("HUB_SESSION_SECRET", "").strip()
    if env_secret:
        return env_secret.encode("utf-8")
    secret_path = os.path.join(DATA_DIR, ".session_secret")
    try:
        if os.path.isfile(secret_path):
            existing = open(secret_path, encoding="utf-8").read().strip()
            if existing:
                return existing.encode("utf-8")
    except OSError:
        pass
    generated = secrets.token_hex(32)
    try:
        os.makedirs(DATA_DIR, exist_ok=True)
        fd = os.open(secret_path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            fh.write(generated)
    except OSError:
        pass
    return generated.encode("utf-8")


SESSION_SECRET = _resolve_session_secret()
SESSION_TTL = int(os.getenv("HUB_SESSION_TTL", str(30 * 86400)))

HERMES_INTERNAL_URL = str(
    os.getenv("HERMES_INTERNAL_URL") or os.getenv("HERMES_API_URL") or "http://hermes:8642"
).rstrip("/")
HERMES_EXTERNAL_URL = str(env_or_overlay("HERMES_EXTERNAL_URL", "hermes_external_url", "http://localhost:8642")).rstrip(
    "/"
)
HERMES_URL = HERMES_INTERNAL_URL
HERMES_KEY = os.getenv("HERMES_API_KEY", "")
HERMES_TEAMS_URL = os.getenv("HERMES_TEAMS_URL", "http://hermes:8645").rstrip("/")
TEAMS_BOT_ID = os.getenv("TEAMS_BOT_ID", "")
TEAMS_CLIENT_ID = os.getenv("TEAMS_CLIENT_ID", "") or TEAMS_BOT_ID
TEAMS_CLIENT_SECRET = os.getenv("TEAMS_CLIENT_SECRET", "")
TEAMS_TENANT_ID = os.getenv("TEAMS_TENANT_ID", "")
TEAMS_ALLOWED_USERS = os.getenv("TEAMS_ALLOWED_USERS", "")
TEAMS_APP_ID = os.getenv("TEAMS_APP_ID", "")

PASEO_INTERNAL_URL = str(
    os.getenv("PASEO_INTERNAL_URL") or os.getenv("PASEO_SERVER_URL") or "http://paseo:6767"
).rstrip("/")
PASEO_EXTERNAL_URL = str(
    env_or_overlay("PASEO_EXTERNAL_URL", "paseo_external_url", os.getenv("PASEO_WEB_URL", "http://localhost:6767"))
).rstrip("/")
PASEO_URL = PASEO_INTERNAL_URL
PASEO_KEY = os.getenv("PASEO_API_KEY", "")
PASEO_WEB_URL = PASEO_EXTERNAL_URL
PASEO_DEFAULT_PROVIDER = os.getenv("PASEO_DEFAULT_PROVIDER", "opencode/omniroute/coding")

OMNIROUTE_INTERNAL_URL = str(
    os.getenv("OMNIROUTE_INTERNAL_URL") or os.getenv("OMNIROUTE_URL") or "http://omniroute:20128/v1"
).rstrip("/")
OMNIROUTE_EXTERNAL_URL = str(
    env_or_overlay("OMNIROUTE_EXTERNAL_URL", "omniroute_external_url", "http://localhost:20128/v1")
).rstrip("/")
OMNIROUTE_URL = OMNIROUTE_INTERNAL_URL
OMNIROUTE_KEY = (
    os.getenv("OMNIROUTE_API_KEY")
    or os.getenv("OMNIROUTE_JARVIS_API_KEY")
    or os.getenv("OPENAI_API_KEY")
    or os.getenv("OMNIROUTE_ADMIN_KEY")
    or os.getenv("PASEO_API_KEY")
    or ""
)
OMNIROUTE_ADMIN_KEY = os.getenv("OMNIROUTE_ADMIN_KEY") or os.getenv("PASEO_API_KEY") or OMNIROUTE_KEY
SUMMARY_MODEL = os.getenv("HUB_SUMMARY_MODEL", "fast")
SUMMARY_TTL = int(os.getenv("HUB_SUMMARY_TTL", "300"))
STT_MODEL = os.getenv("HUB_STT_MODEL", "stt-latest")
TTS_MODEL = os.getenv("HUB_TTS_MODEL", "tts-latest")
TTS_VOICE = os.getenv("HUB_TTS_VOICE", "Charon")

KOMODO_INTERNAL_URL = (
    os.getenv("KOMODO_INTERNAL_URL")
    or str(env_or_overlay("KOMODO_API_URL", "komodo_internal_url", "http://127.0.0.1:9120"))
).rstrip("/")
KOMODO_EXTERNAL_URL = str(env_or_overlay("KOMODO_EXTERNAL_URL", "komodo_external_url", "http://localhost:9120")).rstrip(
    "/"
)
KOMODO_URL = KOMODO_INTERNAL_URL
KOMODO_KEY = os.getenv("KOMODO_API_KEY", "")
KOMODO_SECRET = os.getenv("KOMODO_API_SECRET", "")

MCPHUB_INTERNAL_URL = str(os.getenv("MCPHUB_INTERNAL_URL") or os.getenv("MCPHUB_URL") or "http://mcphub:3000").rstrip(
    "/"
)
MCPHUB_EXTERNAL_URL = str(env_or_overlay("MCPHUB_EXTERNAL_URL", "mcphub_external_url", "http://localhost:3000")).rstrip(
    "/"
)
MCPHUB_URL = MCPHUB_INTERNAL_URL
MCPHUB_TOKEN = os.getenv("MCPHUB_TOKEN", "")

HA_INTERNAL_URL = (
    os.getenv("HA_INTERNAL_URL")
    or str(env_or_overlay("HASS_URL", "ha_internal_url", "http://homeassistant.local:8123"))
).rstrip("/")
HA_EXTERNAL_URL = str(env_or_overlay("HA_EXTERNAL_URL", "ha_external_url", HA_INTERNAL_URL)).rstrip("/")
HASS_URL = HA_INTERNAL_URL

JELLYFIN_INTERNAL_URL = str(env_or_overlay("JELLYFIN_INTERNAL_URL", "jellyfin_internal_url", "")).rstrip("/")
JELLYFIN_EXTERNAL_URL = str(env_or_overlay("JELLYFIN_EXTERNAL_URL", "jellyfin_external_url", "")).rstrip("/")

JELLYSEERR_INTERNAL_URL = str(env_or_overlay("JELLYSEERR_INTERNAL_URL", "jellyseerr_internal_url", "")).rstrip("/")
JELLYSEERR_EXTERNAL_URL = str(env_or_overlay("JELLYSEERR_EXTERNAL_URL", "jellyseerr_external_url", "")).rstrip("/")

DNS_INTERNAL_URL = str(env_or_overlay("DNS_INTERNAL_URL", "dns_internal_url", "")).rstrip("/")
DNS_EXTERNAL_URL = str(env_or_overlay("DNS_EXTERNAL_URL", "dns_external_url", "")).rstrip("/")

VPN_INTERNAL_URL = str(env_or_overlay("VPN_INTERNAL_URL", "vpn_internal_url", "")).rstrip("/")
VPN_EXTERNAL_URL = str(env_or_overlay("VPN_EXTERNAL_URL", "vpn_external_url", "")).rstrip("/")

SIGNAL_INTERNAL_URL = str(env_or_overlay("SIGNAL_INTERNAL_URL", "signal_internal_url", "")).rstrip("/")
SIGNAL_EXTERNAL_URL = str(env_or_overlay("SIGNAL_EXTERNAL_URL", "signal_external_url", "")).rstrip("/")

HUB_INTERNAL_URL = str(env_or_overlay("HUB_INTERNAL_URL", "hub_internal_url", "http://127.0.0.1:8090")).rstrip("/")
HUB_EXTERNAL_URL = str(env_or_overlay("HUB_EXTERNAL_URL", "hub_external_url", PUBLIC_URL)).rstrip("/")

HERMES_DASHBOARD_URL = str(env_or_overlay("HERMES_DASHBOARD_URL", "hermes_dashboard_url", HERMES_EXTERNAL_URL))
WHATSAPP_ALLOWED_NUMBERS = {
    n.replace("+", "").strip() for n in os.getenv("WHATSAPP_ALLOWED_NUMBERS", "").split(",") if n.strip()
}

CLOUDFLARE_ACCOUNT_ID = os.getenv("CLOUDFLARE_ACCOUNT_ID", "")
CLOUDFLARE_API_TOKEN = os.getenv("CLOUDFLARE_API_TOKEN", "")
CLOUDFLARE_D1_DATABASE_ID = os.getenv("CLOUDFLARE_D1_DATABASE_ID", "")
CLOUDFLARE_VECTORIZE_INDEX = os.getenv("CLOUDFLARE_VECTORIZE_INDEX", "smarthome-agent-memory")
_pg_host = os.getenv("POSTGRES_HOST", "").strip()
_pg_user = os.getenv("POSTGRES_USER", "mcphub").strip()
_pg_pass = (os.getenv("POSTGRES_PASSWORD") or os.getenv("MCPHUB_POSTGRES_PASSWORD") or "").strip()
_pg_db = os.getenv("POSTGRES_DB", "hermes_memory").strip()
_pg_port = os.getenv("POSTGRES_PORT", "5432").strip()
_assembled_pg = f"postgresql://{_pg_user}:{_pg_pass}@{_pg_host}:{_pg_port}/{_pg_db}" if (_pg_host and _pg_pass) else ""
POSTGRES_URL = (
    os.getenv("POSTGRES_URL") or os.getenv("HERMES_PG_DSN") or os.getenv("DATABASE_URL") or _assembled_pg
).strip()
