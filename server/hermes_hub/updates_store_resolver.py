"""Optional cached multi-store release metadata resolver for Android Launchers.

Strictly queries sanctioned public endpoints (APKMirror Atom/RSS, F-Droid API,
Uptodown/APKPure public links). NEVER attempts CAPTCHA or anti-bot bypasses;
when blocked, returns `challenge_required=True` and a `manual_url` fallback.
"""

from __future__ import annotations

import logging
import re
import time
from typing import Any

import aiohttp

log = logging.getLogger("hub.updates.store")

_STORE_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}
STORE_CACHE_TTL_SEC = 1800.0
_ITEM_RE = re.compile(r"<item>([\s\S]*?)</item>", re.IGNORECASE)
_TITLE_RE = re.compile(r"<title>(?:<!\[CDATA\[)?([\s\S]*?)(?:\]\]>)?</title>", re.IGNORECASE)
_LINK_RE = re.compile(r"<link>(?:<!\[CDATA\[)?([\s\S]*?)(?:\]\]>)?</link>", re.IGNORECASE)
_VER_RE = re.compile(r"([0-9]+(?:\.[0-9]+)+(?:\.[0-9A-Za-z-]+)?)")


def normalize_apkmirror_slug(raw: str) -> str:
    clean = (raw or "").strip().strip("/")
    if "apkmirror.com/apk/" in clean:
        part = clean.split("apkmirror.com/apk/", 1)[1].removesuffix("/feed").strip("/")
        return "/".join(part.split("/")[:2])
    if "/" in clean and "://" not in clean:
        return "/".join(clean.split("/")[:2])
    return ""


def parse_apkmirror_rss(xml: str, fallback_url: str) -> dict[str, Any]:
    for match in _ITEM_RE.finditer(xml or ""):
        block = match.group(1)
        title_m = _TITLE_RE.search(block)
        title = (title_m.group(1) if title_m else "").strip()
        if "alpha" in title.lower() or "beta" in title.lower():
            continue
        link_m = _LINK_RE.search(block)
        link = (link_m.group(1) if link_m else "").strip() or fallback_url
        ver_m = _VER_RE.search(title)
        if ver_m:
            return {
                "ok": True,
                "source": "apkmirror",
                "latest_version": ver_m.group(1),
                "version_code": 0,
                "download_url": "",
                "is_split_bundle": ("bundle" in title.lower()) or ("apkm" in title.lower()),
                "sha256": "",
                "manual_url": link,
                "challenge_required": True,
            }
    return {
        "ok": True,
        "source": "apkmirror",
        "latest_version": "",
        "version_code": 0,
        "download_url": "",
        "is_split_bundle": False,
        "sha256": "",
        "manual_url": fallback_url,
        "challenge_required": False,
    }


async def resolve_store_update(
    session: aiohttp.ClientSession,
    *,
    package_name: str,
    source_hint: str = "apkmirror",
    slug: str = "",
    arch: str = "arm64-v8a",
) -> dict[str, Any]:
    hint = (source_hint or "apkmirror").strip().lower()
    pkg = (package_name or "").strip()
    cache_key = f"{hint}:{pkg}:{slug}:{arch}"
    now = time.time()
    cached = _STORE_CACHE.get(cache_key)
    if cached and (now - cached[0]) < STORE_CACHE_TTL_SEC:
        return dict(cached[1])

    timeout = aiohttp.ClientTimeout(total=10)
    headers = {"User-Agent": "Jarvis-Update-Resolver/1.0"}

    if hint == "fdroid" and pkg:
        manual_url = f"https://f-droid.org/packages/{pkg}/"
        try:
            async with session.get(
                f"https://f-droid.org/api/v1/packages/{pkg}",
                headers=headers,
                timeout=timeout,
            ) as resp:
                if resp.status == 200:
                    data = await resp.json(content_type=None)
                    suggested = int(data.get("suggestedVersionCode") or 0)
                    pkgs = data.get("packages") or []
                    chosen = next(
                        (p for p in pkgs if int(p.get("versionCode") or 0) == suggested),
                        pkgs[0] if pkgs else {},
                    )
                    vcode = int(chosen.get("versionCode") or suggested)
                    result = {
                        "ok": True,
                        "source": "fdroid",
                        "latest_version": str(chosen.get("versionName") or ""),
                        "version_code": vcode,
                        "download_url": f"https://f-droid.org/repo/{pkg}_{vcode}.apk" if vcode > 0 else "",
                        "is_split_bundle": False,
                        "sha256": "",
                        "manual_url": manual_url,
                        "challenge_required": False,
                    }
                    _STORE_CACHE[cache_key] = (now, result)
                    return result
        except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
            log.debug("F-Droid lookup failed for %s: %s", pkg, exc)
        return {
            "ok": True,
            "source": "fdroid",
            "latest_version": "",
            "version_code": 0,
            "download_url": "",
            "is_split_bundle": False,
            "sha256": "",
            "manual_url": manual_url,
            "challenge_required": False,
        }

    if hint == "apkmirror":
        norm_slug = normalize_apkmirror_slug(slug)
        manual_url = (
            slug
            if slug.startswith("http")
            else (
                f"https://www.apkmirror.com/apk/{norm_slug}/"
                if norm_slug
                else f"https://www.apkmirror.com/?post_type=app_release&searchtype=apk&s={pkg}"
            )
        )
        if not norm_slug:
            return {
                "ok": True,
                "source": "apkmirror",
                "latest_version": "",
                "version_code": 0,
                "download_url": "",
                "is_split_bundle": False,
                "sha256": "",
                "manual_url": manual_url,
                "challenge_required": False,
            }
        try:
            async with session.get(
                f"https://www.apkmirror.com/apk/{norm_slug}/feed/",
                headers={**headers, "Accept": "application/rss+xml, application/xml"},
                timeout=timeout,
            ) as resp:
                if resp.status in (403, 429):
                    result = {
                        "ok": True,
                        "source": "apkmirror",
                        "latest_version": "",
                        "version_code": 0,
                        "download_url": "",
                        "is_split_bundle": False,
                        "sha256": "",
                        "manual_url": manual_url,
                        "challenge_required": True,
                    }
                    _STORE_CACHE[cache_key] = (now, result)
                    return result
                if resp.status == 200:
                    xml = await resp.text()
                    result = parse_apkmirror_rss(xml, manual_url)
                    _STORE_CACHE[cache_key] = (now, result)
                    return result
        except (aiohttp.ClientError, TimeoutError) as exc:
            log.debug("APKMirror RSS lookup failed for %s: %s", norm_slug, exc)
        return {
            "ok": True,
            "source": "apkmirror",
            "latest_version": "",
            "version_code": 0,
            "download_url": "",
            "is_split_bundle": False,
            "sha256": "",
            "manual_url": manual_url,
            "challenge_required": True,
        }

    manual_url = (
        slug
        if slug.startswith("http")
        else (
            f"https://{slug.strip()}.en.uptodown.com/android"
            if hint == "uptodown" and slug
            else f"https://apkpure.com/search?q={pkg or slug}"
        )
    )
    return {
        "ok": True,
        "source": hint,
        "latest_version": "",
        "version_code": 0,
        "download_url": "",
        "is_split_bundle": hint == "apkpure",
        "sha256": "",
        "manual_url": manual_url,
        "challenge_required": True,
    }
