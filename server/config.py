# SPDX-License-Identifier: GPL-3.0-only
"""Centralized identity, ports, feature flags, and runtime config SSoT.

Renaming the project later requires updating ``app-identity.json`` at the
repository root (or setting ``APP_*`` environment overrides).
"""

from __future__ import annotations

import json
import os
from dataclasses import dataclass
from pathlib import Path
from typing import Any

ROOT_DIR = Path(__file__).resolve().parent.parent
IDENTITY_FILE = ROOT_DIR / "app-identity.json"

_FALLBACK_IDENTITY: dict[str, Any] = {
    "displayName": "Smart Home Launcher Hub",
    "shortName": "Launcher Hub",
    "subtitle": "Unified Smart Home, Media & AI Hub",
    "description": "Unified Super-App Hub for Media, Live Radio, Smart Home, TV Remote, and AI.",
    "slug": "smarthome-hub",
    "serviceId": "smarthome-launcher-hub",
    "imageRepo": "ghcr.io/faserf/smarthome-launcher-hub",
    "repoSlug": "FaserF/smarthome-launcher",
    "packageId": "de.fabiseitz.launcher",
    "mdnsService": "_mediahub-hub._tcp.local.",
    "defaultHost": "0.0.0.0",
    "defaultPort": 8198,
    "mediaInternalPort": 8199,
    "hermesInternalPort": 8091,
}

FEATURE_FLAG_KEYS: tuple[str, ...] = (
    "HUB_ENABLE_MEDIA",
    "HUB_ENABLE_HERMES",
    "HUB_ENABLE_WEBHOOKS",
    "HUB_ENABLE_CALLS",
    "HUB_ENABLE_FINANCE",
    "HUB_ENABLE_OCR",
    "HUB_ENABLE_SHOP",
    "SWITCHCRAFT_ENABLED",
    "MORPHE_ENABLED",
    "NEXSCORE_ENABLED",
)


def _load_identity(path: Path = IDENTITY_FILE) -> dict[str, Any]:
    data = dict(_FALLBACK_IDENTITY)
    if path.is_file():
        loaded = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(loaded, dict):
            data.update(loaded)
    return data


IDENTITY: dict[str, Any] = _load_identity()


@dataclass(frozen=True)
class AppIdentity:
    display_name: str
    short_name: str
    subtitle: str
    description: str
    slug: str
    service_id: str
    image_repo: str
    repo_slug: str
    package_id: str
    mdns_service: str


def get_app_identity() -> AppIdentity:
    """Return active project identity with optional ``APP_*`` env overrides."""
    return AppIdentity(
        display_name=os.environ.get("APP_DISPLAY_NAME") or str(IDENTITY["displayName"]),
        short_name=os.environ.get("APP_SHORT_NAME") or str(IDENTITY["shortName"]),
        subtitle=os.environ.get("APP_SUBTITLE") or str(IDENTITY["subtitle"]),
        description=os.environ.get("APP_DESCRIPTION") or str(IDENTITY["description"]),
        slug=os.environ.get("APP_SLUG") or str(IDENTITY["slug"]),
        service_id=os.environ.get("APP_SERVICE_ID") or str(IDENTITY["serviceId"]),
        image_repo=os.environ.get("APP_IMAGE_REPO") or str(IDENTITY["imageRepo"]),
        repo_slug=os.environ.get("APP_REPO_SLUG") or str(IDENTITY["repoSlug"]),
        package_id=os.environ.get("APP_PACKAGE_ID") or str(IDENTITY["packageId"]),
        mdns_service=os.environ.get("APP_MDNS_SERVICE") or str(IDENTITY["mdnsService"]),
    )


def env_bool(name: str, default: bool) -> bool:
    """Parse boolean environment variable with a safe fallback."""
    raw = os.environ.get(name)
    if raw is None or raw.strip() == "":
        return default
    return raw.strip().lower() in ("1", "true", "yes", "on")


def get_feature_flags() -> dict[str, bool]:
    """Return active feature flags (core 4 enabled by default, extras opt-in)."""
    return {
        "media": env_bool("HUB_ENABLE_MEDIA", True),
        "hermes": env_bool("HUB_ENABLE_HERMES", True),
        "webhooks": env_bool("HUB_ENABLE_WEBHOOKS", True),
        "calls": env_bool("HUB_ENABLE_CALLS", True),
        "finance": env_bool("HUB_ENABLE_FINANCE", False),
        "ocr": env_bool("HUB_ENABLE_OCR", False),
        "shop": env_bool("HUB_ENABLE_SHOP", False),
        "switchcraft": env_bool("SWITCHCRAFT_ENABLED", False),
        "morphe": env_bool("MORPHE_ENABLED", False),
        "nexscore": env_bool("NEXSCORE_ENABLED", False),
    }


def get_upstream_hub_url() -> str:
    """Return central upstream hub URL when running in thin-proxy mode."""
    return os.environ.get("HUB_UPSTREAM_URL", "").strip().rstrip("/")


def get_subapp_yaml_config() -> dict[str, Any]:
    """Read optional ``subapps:`` mapping from ``SERVER_CONFIG_PATH`` if PyYAML is available."""
    cfg_path_raw = os.environ.get("SERVER_CONFIG_PATH", "").strip()
    if not cfg_path_raw:
        return {}
    cfg_path = Path(cfg_path_raw)
    if not cfg_path.is_file():
        return {}
    try:
        import yaml  # type: ignore[import-untyped]

        loaded = yaml.safe_load(cfg_path.read_text(encoding="utf-8"))
        if isinstance(loaded, dict) and isinstance(loaded.get("subapps"), dict):
            return dict(loaded["subapps"])
    except (OSError, ValueError, ImportError):
        return {}
    return {}


def get_stream_gateway_url() -> str:
    """Return optional external stream gateway URL (e.g. nginx stream_gateway :8097)."""
    return os.environ.get("STREAM_GATEWAY_URL", "").strip().rstrip("/")


DEFAULT_HOST: str = str(IDENTITY["defaultHost"])
DEFAULT_PORT: int = int(IDENTITY["defaultPort"])
DEFAULT_MEDIA_INTERNAL_PORT: int = int(IDENTITY["mediaInternalPort"])
DEFAULT_HERMES_INTERNAL_PORT: int = int(IDENTITY["hermesInternalPort"])

APP_DISPLAY_NAME: str = get_app_identity().display_name
APP_SHORT_NAME: str = get_app_identity().short_name
APP_SLUG: str = get_app_identity().slug
APP_SERVICE_ID: str = get_app_identity().service_id
APP_IMAGE_REPO: str = get_app_identity().image_repo
APP_REPO_SLUG: str = get_app_identity().repo_slug
