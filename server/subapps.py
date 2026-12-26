# SPDX-License-Identifier: GPL-3.0-only
"""Subdomain-aware PWA Sub-App resolver, dynamic manifest/icon/SW generator, and SSO cookie helper.

Loads the canonical catalog from ``server/subapps_catalog.json`` (synced from
``FaserF/repo-template/contracts/virtual-subapps.v1.json``).
"""

from __future__ import annotations

import html
import json
import os
import re
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

CATALOG_PATH = Path(__file__).resolve().parent / "subapps_catalog.json"
_PORT_SUFFIX_RE = re.compile(r":\d+$")
_COOKIE_DOMAIN_RE = re.compile(r";\s*domain=[^;]*", re.IGNORECASE)
_HEX_COLOR_RE = re.compile(r"^#[0-9a-fA-F]{6}$")


@dataclass(frozen=True)
class SubAppSpec:
    id: str
    virtual_package: str
    title: str
    short_title: str
    subtitle: str
    category: str
    icon_key: str
    accent_color_hex: str
    background_color_hex: str
    pwa_subdomain_slug: str
    web_route: str
    web_tab: str | None
    has_system_alias: bool
    supports_phone: bool
    supports_tv: bool
    supports_offline: bool
    channel_id: str
    group_id: str
    importance: str
    supports_live_updates: bool
    supports_bubbles: bool
    supports_badge: bool
    shortcuts: list[dict[str, str]] = field(default_factory=list)
    share_mime_types: list[str] = field(default_factory=list)

    def to_public_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "virtualPackage": self.virtual_package,
            "title": self.title,
            "shortTitle": self.short_title,
            "subtitle": self.subtitle,
            "category": self.category,
            "iconKey": self.icon_key,
            "accentColorHex": self.accent_color_hex,
            "backgroundColorHex": self.background_color_hex,
            "pwaSubdomainSlug": self.pwa_subdomain_slug,
            "webRoute": self.web_route,
            "webTab": self.web_tab,
            "hasSystemAlias": self.has_system_alias,
            "notificationChannelId": self.channel_id,
            "supportsLiveUpdates": self.supports_live_updates,
            "supportsBubbles": self.supports_bubbles,
            "supportsBadge": self.supports_badge,
            "shortcuts": self.shortcuts,
            "shareTargetMimeTypes": self.share_mime_types,
        }


@dataclass(frozen=True)
class SubAppConfig:
    base_domain: str = ""
    domains: dict[str, str] = field(default_factory=dict)
    sso_cookie_domain: str = ""
    launcher_origin: str = ""


def _parse_entry(raw: dict[str, Any]) -> SubAppSpec:
    nc = raw.get("notificationChannel") or {}
    return SubAppSpec(
        id=str(raw["id"]),
        virtual_package=str(raw.get("virtualPackage", "")),
        title=str(raw.get("title", raw["id"])),
        short_title=str(raw.get("shortTitle", raw.get("title", raw["id"]))),
        subtitle=str(raw.get("subtitle", "")),
        category=str(raw.get("category", "CORE")),
        icon_key=str(raw.get("iconKey", raw["id"])),
        accent_color_hex=str(raw.get("accentColorHex", "#0F172A")),
        background_color_hex=str(raw.get("backgroundColorHex", "#0A0F1A")),
        pwa_subdomain_slug=str(raw.get("pwaSubdomainSlug", raw["id"])).lower(),
        web_route=str(raw.get("webRoute", "home")),
        web_tab=str(raw["webTab"]) if raw.get("webTab") else None,
        has_system_alias=bool(raw.get("hasSystemAlias", False)),
        supports_phone=bool(raw.get("supportsPhone", True)),
        supports_tv=bool(raw.get("supportsTv", True)),
        supports_offline=bool(raw.get("supportsOffline", False)),
        channel_id=str(nc.get("channelId", f"vapp_{raw['id']}")),
        group_id=str(nc.get("groupId", "group_vapp_core")),
        importance=str(nc.get("importance", "default")),
        supports_live_updates=bool(nc.get("supportsLiveUpdates", False)),
        supports_bubbles=bool(nc.get("supportsBubbles", False)),
        supports_badge=bool(nc.get("supportsBadge", True)),
        shortcuts=list(raw.get("shortcuts") or []),
        share_mime_types=list(raw.get("shareTargetMimeTypes") or []),
    )


def load_subapp_catalog(path: Path = CATALOG_PATH) -> tuple[SubAppSpec, ...]:
    if not path.is_file():
        return ()
    data = json.loads(path.read_text(encoding="utf-8"))
    items = list(data.get("apps") or []) + list(data.get("pluginSubApps") or [])
    return tuple(_parse_entry(item) for item in items if isinstance(item, dict) and item.get("id"))


SUBAPP_CATALOG: tuple[SubAppSpec, ...] = load_subapp_catalog()
_BY_ID: dict[str, SubAppSpec] = {s.id.lower(): s for s in SUBAPP_CATALOG}
_BY_SLUG: dict[str, SubAppSpec] = {s.pwa_subdomain_slug.lower(): s for s in SUBAPP_CATALOG}


def find_subapp(id_or_slug: str | None) -> SubAppSpec | None:
    if not id_or_slug:
        return None
    key = id_or_slug.strip().lower()
    return _BY_ID.get(key) or _BY_SLUG.get(key)


def _normalize_host(raw: str | None) -> str:
    if not raw:
        return ""
    host = raw.split(",")[0].strip().lower()
    return _PORT_SUFFIX_RE.sub("", host)


def load_subapp_config(yaml_subapps: dict[str, Any] | None = None) -> SubAppConfig:
    block = yaml_subapps if isinstance(yaml_subapps, dict) else {}
    base_domain = _normalize_host(os.environ.get("SUBAPP_BASE_DOMAIN") or str(block.get("base_domain") or ""))
    domains: dict[str, str] = {}
    raw_yaml_domains = block.get("domains")
    if isinstance(raw_yaml_domains, dict):
        for k, v in raw_yaml_domains.items():
            if k and v:
                domains[str(k).strip().lower()] = _normalize_host(str(v))
    raw_env_domains = os.environ.get("SUBAPP_DOMAINS_JSON", "").strip()
    if raw_env_domains:
        try:
            parsed = json.loads(raw_env_domains)
            if isinstance(parsed, dict):
                for k, v in parsed.items():
                    if k and v:
                        domains[str(k).strip().lower()] = _normalize_host(str(v))
        except json.JSONDecodeError:
            pass
    sso_raw = (os.environ.get("SUBAPP_SSO_COOKIE_DOMAIN") or str(block.get("sso_cookie_domain") or "")).strip().lower()
    if sso_raw and not sso_raw.startswith("."):
        sso_raw = f".{sso_raw}"
    launcher_origin = (
        os.environ.get("SUBAPP_LAUNCHER_ORIGIN")
        or str(block.get("launcher_origin") or "")
        or (f"https://{base_domain}" if base_domain else "")
    ).strip().rstrip("/")
    return SubAppConfig(
        base_domain=base_domain,
        domains=domains,
        sso_cookie_domain=sso_raw,
        launcher_origin=launcher_origin,
    )


def resolve_subapp_from_host(host: str | None, config: SubAppConfig) -> SubAppSpec | None:
    hostname = _normalize_host(host)
    if not hostname:
        return None
    for app_id, domain in config.domains.items():
        if domain == hostname:
            return find_subapp(app_id)
    if config.base_domain and hostname.endswith(f".{config.base_domain}"):
        slug = hostname[: -(len(config.base_domain) + 1)]
        if slug and "." not in slug:
            return find_subapp(slug)
    if hostname.endswith(".localhost"):
        slug = hostname[: -len(".localhost")]
        if slug and "." not in slug:
            return find_subapp(slug)
    return None


def build_subapp_manifest(spec: SubAppSpec) -> dict[str, Any]:
    shortcuts: list[dict[str, str]] = []
    for item in spec.shortcuts:
        dl = str(item.get("deepLinkUri", ""))
        query = dl.split("?", 1)[1] if "?" in dl else ""
        shortcuts.append({"name": str(item.get("label", spec.title)), "url": f"/?{query}" if query else "/"})
    manifest: dict[str, Any] = {
        "id": f"faserf-subapp-{spec.id}",
        "name": spec.title,
        "short_name": spec.short_title,
        "description": spec.subtitle,
        "start_url": "/",
        "scope": "/",
        "display": "standalone",
        "display_override": ["window-controls-overlay", "standalone"],
        "launch_handler": {"client_mode": "focus-existing"},
        "theme_color": spec.accent_color_hex,
        "background_color": spec.background_color_hex,
        "orientation": "any",
        "icons": [
            {"src": f"/subapp-icon/{spec.id}.svg", "sizes": "any", "type": "image/svg+xml", "purpose": "any"},
            {"src": "/pwa-192.png", "sizes": "192x192", "type": "image/png"},
            {"src": "/pwa-512.png", "sizes": "512x512", "type": "image/png"},
            {"src": "/maskable-icon.png", "sizes": "512x512", "type": "image/png", "purpose": "maskable"},
        ],
        "shortcuts": shortcuts,
        "protocol_handlers": [{"protocol": "web+smarthome", "url": f"/#subapp={spec.id}&link=%s"}],
    }
    if spec.share_mime_types:
        manifest["share_target"] = {
            "action": "/",
            "method": "GET",
            "params": {"title": "share_title", "text": "share_text", "url": "share_url"},
        }
    return manifest


def render_subapp_icon_svg(spec: SubAppSpec) -> str:
    accent = spec.accent_color_hex if _HEX_COLOR_RE.match(spec.accent_color_hex) else "#0F172A"
    bg = spec.background_color_hex if _HEX_COLOR_RE.match(spec.background_color_hex) else "#0A0F1A"
    initials = html.escape("".join(p[0] for p in spec.short_title.split()[:2]).upper() or spec.id[:2].upper())
    title = html.escape(spec.title)
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512" role="img" aria-label="{title}">'
        f'<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1">'
        f'<stop offset="0%" stop-color="{accent}"/><stop offset="100%" stop-color="{bg}"/>'
        f"</linearGradient></defs>"
        f'<rect width="512" height="512" rx="116" fill="url(#g)"/>'
        f'<rect x="28" y="28" width="456" height="456" rx="94" fill="none" stroke="rgba(255,255,255,0.22)" stroke-width="6"/>'
        f'<text x="256" y="308" text-anchor="middle" font-family="system-ui,-apple-system,sans-serif" '
        f'font-size="188" font-weight="700" fill="#FFFFFF">{initials}</text>'
        f"</svg>"
    )


def inject_subapp_head(index_html: str, spec: SubAppSpec, config: SubAppConfig) -> str:
    payload = json.dumps(
        {
            "id": spec.id,
            "launcherOrigin": config.launcher_origin or None,
            "baseDomain": config.base_domain or None,
            "domains": config.domains,
        }
    ).replace("</", "<\\/")
    title_esc = html.escape(spec.title)
    accent_esc = html.escape(spec.accent_color_hex)
    snippet = (
        f'<meta name="theme-color" content="{accent_esc}" />'
        f'<link rel="icon" type="image/svg+xml" href="/subapp-icon/{spec.id}.svg" />'
        f'<link rel="manifest" href="/manifest.webmanifest" />'
        f"<script>window.__FASERF_SUBAPP__={payload};</script>"
    )
    updated = re.sub(r"<title>.*?</title>", f"<title>{title_esc}</title>", index_html, count=1, flags=re.DOTALL | re.IGNORECASE)
    if "</head>" in updated:
        return updated.replace("</head>", f"{snippet}\n</head>", 1)
    return f"{snippet}\n{updated}"


def render_subapp_sw(spec: SubAppSpec) -> str:
    sub_id = json.dumps(spec.id)
    icon_url = json.dumps(f"/subapp-icon/{spec.id}.svg")
    return f"""const SUBAPP_ID = {sub_id};
const SUBAPP_ICON = {icon_url};
const CACHE = 'faserf-subapp-' + SUBAPP_ID + '-v1';
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (e) => e.waitUntil(
  caches.keys().then((ks) => Promise.all(ks.filter((k) => k.startsWith('faserf-subapp-' + SUBAPP_ID) && k !== CACHE).map((k) => caches.delete(k)))).then(() => self.clients.claim())
));
self.addEventListener('push', (e) => {{
  let data = {{}};
  try {{ data = e.data ? e.data.json() : {{}}; }} catch {{ data = {{ body: e.data ? e.data.text() : '' }}; }}
  if (data.subAppId && data.subAppId !== SUBAPP_ID) return;
  const tag = 'vapp:' + SUBAPP_ID + ':' + (data.tag || data.id || 'default');
  e.waitUntil((async () => {{
    if (typeof data.badgeCount === 'number' && self.navigator && self.navigator.setAppBadge) {{
      if (data.badgeCount > 0) await self.navigator.setAppBadge(data.badgeCount);
      else if (self.navigator.clearAppBadge) await self.navigator.clearAppBadge();
    }}
    await self.registration.showNotification(data.title || SUBAPP_ID, {{
      body: data.body || data.message || '',
      tag,
      icon: data.icon || SUBAPP_ICON,
      data: {{ url: data.url || '/', subAppId: SUBAPP_ID }},
    }});
  }})());
}});
self.addEventListener('notificationclick', (e) => {{
  e.notification.close();
  const target = (e.notification.data && e.notification.data.url) || '/';
  e.waitUntil((async () => {{
    const list = await self.clients.matchAll({{ type: 'window', includeUncontrolled: true }});
    for (const c of list) {{
      if (c.focus) {{ await c.focus(); if (c.navigate) await c.navigate(target).catch(() => null); return; }}
    }}
    if (self.clients.openWindow) await self.clients.openWindow(target);
  }})());
}});
"""


def build_public_subapp_config(config: SubAppConfig) -> dict[str, Any]:
    links: dict[str, str] = {}
    for spec in SUBAPP_CATALOG:
        override = config.domains.get(spec.id) or config.domains.get(spec.pwa_subdomain_slug)
        if override:
            links[spec.id] = override if override.startswith(("http://", "https://")) else f"https://{override}"
        elif config.base_domain:
            links[spec.id] = f"https://{spec.pwa_subdomain_slug}.{config.base_domain}"
    return {
        "baseDomain": config.base_domain or None,
        "launcherOrigin": config.launcher_origin or None,
        "ssoEnabled": bool(config.sso_cookie_domain),
        "domains": config.domains,
        "links": links,
        "apps": [s.to_public_dict() for s in SUBAPP_CATALOG],
    }


def rewrite_sso_set_cookie(header_value: str, cookie_domain: str) -> str:
    """Append/replace ``Domain=<cookie_domain>`` on ``hub_session`` cookies for cross-subdomain SSO."""
    if not cookie_domain or not header_value.lstrip().lower().startswith("hub_session="):
        return header_value
    domain = cookie_domain if cookie_domain.startswith(".") else f".{cookie_domain}"
    cleaned = _COOKIE_DOMAIN_RE.sub("", header_value).rstrip(" ;")
    parts = [cleaned, f"Domain={domain}"]
    lower = cleaned.lower()
    if "samesite=" not in lower:
        parts.append("SameSite=Lax")
    if "httponly" not in lower:
        parts.append("HttpOnly")
    if "path=" not in lower:
        parts.append("Path=/")
    return "; ".join(parts)
