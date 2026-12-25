"""Async PWA WebManifest, Favicon, and Live Version Auto-Inspector."""

from __future__ import annotations

import hashlib
import html as html_lib
import json
import logging
import re
import time
from typing import Any
from urllib.parse import urljoin, urlparse

import aiohttp

from .security import is_safe_url
from .upstream import upstream

log = logging.getLogger("hub.pwa_inspector")

_LINK_MANIFEST_RE = re.compile(
    r'<link[^>]+rel=["\'][^"\']*\bmanifest\b[^"\']*["\'][^>]*>',
    re.IGNORECASE,
)
_LINK_ICON_RE = re.compile(
    r'<link[^>]+rel=["\'][^"\']*\b(?:icon|apple-touch-icon)\b[^"\']*["\'][^>]*>',
    re.IGNORECASE,
)
_HREF_RE = re.compile(r'href=["\']([^"\']+)["\']', re.IGNORECASE)
_TITLE_RE = re.compile(r"<title[^>]*>(.*?)</title>", re.IGNORECASE | re.DOTALL)
_META_VER_RE = re.compile(
    r'<meta[^>]+name=["\'](?:version|app-version|application-version)["\'][^>]+content=["\']([^"\']+)["\']',
    re.IGNORECASE,
)


def _slugify_host(url: str) -> str:
    host = (urlparse(url).hostname or "pwa").lower()
    clean = re.sub(r"[^a-z0-9]+", "_", host).strip("_")
    return f"pwa_{clean[:36]}"


def _pick_best_icon(base_url: str, icons: list[dict[str, Any]], fallback_href: str | None) -> str:
    best_url = ""
    best_score = -1
    for icon in icons:
        if not isinstance(icon, dict) or not icon.get("src"):
            continue
        sizes = str(icon.get("sizes") or "")
        score = 0
        for part in sizes.split():
            if "x" in part:
                try:
                    score = max(score, int(part.split("x", 1)[0]))
                except ValueError:
                    pass
        if "any" in str(icon.get("purpose") or "any"):
            score += 50
        if score >= best_score:
            best_score = score
            best_url = urljoin(base_url, str(icon["src"]))
    if best_url:
        return best_url
    if fallback_href:
        return urljoin(base_url, fallback_href)
    return urljoin(base_url, "/favicon.ico")


async def _probe_json(session: aiohttp.ClientSession, url: str) -> tuple[dict[str, Any] | None, str]:
    try:
        async with session.get(
            url,
            headers={"Accept": "application/json", "User-Agent": "Hermes-Super-App-PWA/1.0"},
            timeout=aiohttp.ClientTimeout(total=4),
        ) as resp:
            if resp.status < 400:
                data = await resp.json(content_type=None)
                if isinstance(data, dict):
                    return data, str(resp.headers.get("ETag") or "")
    except Exception as exc:
        log.debug("PWA JSON probe failed for %s: %s", url, exc)
    return None, ""


async def _detect_live_version(
    session: aiohttp.ClientSession,
    origin: str,
    manifest: dict[str, Any],
    html_text: str,
    etag: str,
) -> tuple[str, str, bool]:
    """Resolve live version using standard endpoints, manifest fields, HTML meta, or live revision hash."""
    for key in ("version", "version_name"):
        if manifest.get(key):
            return str(manifest[key]).strip(), "manifest", True

    online = False
    for path in ("/api/v1/status", "/api/version", "/System/Info/Public", "/api/health"):
        data, _ = await _probe_json(session, f"{origin}{path}")
        if not data:
            continue
        online = True
        for vkey in ("version", "Version", "appVersion", "commitTag"):
            val = str(data.get(vkey) or "").strip()
            if val and not (vkey == "commitTag" and len(val) > 16):
                return val, f"endpoint:{path}", True

    meta_m = _META_VER_RE.search(html_text)
    if meta_m:
        return meta_m.group(1).strip(), "html_meta", True

    if etag:
        clean_tag = re.sub(r"[^a-zA-Z0-9._-]", "", etag)[:14]
        if clean_tag:
            return f"rev-{clean_tag}", "etag", True

    if manifest or html_text:
        digest = hashlib.sha256((json.dumps(manifest, sort_keys=True) + html_text[:2000]).encode()).hexdigest()[:8]
        return f"live-{digest}", "live_hash", True

    return "unknown", "unreachable", online


async def inspect_pwa_url(raw_url: str, *, client_session: aiohttp.ClientSession | None = None) -> dict[str, Any]:
    """Inspect an arbitrary Tailnet/HTTPS URL for WebManifest, Icon, Start URL, and Live Version."""
    url = raw_url.strip()
    if not url.startswith(("http://", "https://")):
        url = f"https://{url}"

    safe, reason = is_safe_url(url, allow_tailnet=True)
    if not safe:
        raise ValueError(f"Blocked unsafe URL: {reason}")

    parsed = urlparse(url)
    origin = f"{parsed.scheme}://{parsed.netloc}"
    session = client_session or upstream.http
    html_text = ""
    etag = ""
    online = False

    try:
        async with session.get(
            url,
            headers={"Accept": "text/html,application/xhtml+xml", "User-Agent": "Hermes-Super-App-PWA/1.0"},
            timeout=aiohttp.ClientTimeout(total=5),
        ) as resp:
            online = resp.status < 500
            etag = str(resp.headers.get("ETag") or "")
            html_text = await resp.text(errors="ignore")
    except Exception as exc:
        log.debug("PWA HTML fetch failed for %s: %s", url, exc)
        html_text = ""

    manifest_candidates: list[str] = []
    if html_text:
        lm = _LINK_MANIFEST_RE.search(html_text)
        if lm:
            hm = _HREF_RE.search(lm.group(0))
            if hm:
                manifest_candidates.append(urljoin(url, hm.group(1)))
    for default_path in ("/manifest.webmanifest", "/site.webmanifest", "/manifest.json"):
        cand = f"{origin}{default_path}"
        if cand not in manifest_candidates:
            manifest_candidates.append(cand)

    manifest: dict[str, Any] = {}
    manifest_url = ""
    for cand in manifest_candidates:
        safe_cand, _ = is_safe_url(cand, allow_tailnet=True)
        if not safe_cand:
            continue
        data, m_etag = await _probe_json(session, cand)
        if data and ("name" in data or "short_name" in data or "icons" in data):
            manifest = data
            manifest_url = cand
            if not etag and m_etag:
                etag = m_etag
            online = True
            break

    icon_href = None
    if html_text:
        li = _LINK_ICON_RE.search(html_text)
        if li:
            hm = _HREF_RE.search(li.group(0))
            if hm:
                icon_href = hm.group(1)

    title_match = _TITLE_RE.search(html_text)
    raw_html_title = html_lib.unescape(title_match.group(1).strip()) if title_match else ""
    name = str(manifest.get("short_name") or manifest.get("name") or raw_html_title or parsed.hostname or "Web App")
    start_url = urljoin(manifest_url or url, str(manifest.get("start_url") or "./")) if manifest else url
    icons = manifest.get("icons") if isinstance(manifest.get("icons"), list) else []
    icon_url = _pick_best_icon(manifest_url or origin, icons, icon_href)
    theme_color = str(manifest.get("theme_color") or "")

    version, version_source, live_ok = await _detect_live_version(session, origin, manifest, html_text, etag)
    online = online or live_ok

    raw_shortcuts = manifest.get("shortcuts") if isinstance(manifest.get("shortcuts"), list) else []
    shortcuts = [
        {
            "name": str(s.get("name") or ""),
            "url": urljoin(manifest_url or origin, str(s.get("url") or "./")),
            "icon_url": _pick_best_icon(manifest_url or origin, s.get("icons") or [], None)
            if isinstance(s.get("icons"), list) and s.get("icons")
            else icon_url,
        }
        for s in raw_shortcuts
        if isinstance(s, dict) and s.get("name")
    ]

    return {
        "id": _slugify_host(url),
        "title": name[:48],
        "full_name": str(manifest.get("name") or name),
        "description": str(manifest.get("description") or raw_html_title or origin),
        "url": start_url,
        "base_url": origin,
        "manifest_url": manifest_url,
        "icon_url": icon_url,
        "theme_color": theme_color,
        "version": version,
        "version_source": version_source,
        "online": online,
        "shortcuts": shortcuts,
        "checked_at": time.time(),
    }
