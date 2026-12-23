"""Personalized Google News fetcher for the Android TV Ambient Screensaver."""

from __future__ import annotations

import asyncio
import json
import logging
import re
import time
from typing import Any

import aiohttp

from .upstream import upstream

log = logging.getLogger("hub.tv_screensaver")
_NEWS_CACHE: dict[str, Any] = {"ts": 0.0, "data": []}
_NEWS_TTL = 180.0


def _parse_mcphub_news_payload(raw: Any) -> list[dict[str, str]]:
    """Extract story dicts from MCPHub google-news tool response."""
    if isinstance(raw, list):
        return [x for x in raw if isinstance(x, dict)]
    if isinstance(raw, dict):
        content = raw.get("content")
        if isinstance(content, list) and content:
            txt = str((content[0] or {}).get("text") or "").strip()
            if txt.startswith("["):
                try:
                    parsed = json.loads(txt)
                    if isinstance(parsed, list):
                        return [x for x in parsed if isinstance(x, dict)]
                except ValueError:
                    return []
        if isinstance(raw.get("data"), list):
            return [x for x in raw["data"] if isinstance(x, dict)]
    return []


async def fetch_personalized_google_news(session: aiohttp.ClientSession) -> list[dict[str, str]]:
    """Fetch personalized Google News streams via MCPHub (`google-news` MCP) with RSS fallback."""
    now = time.time()
    if _NEWS_CACHE["data"] and (now - _NEWS_CACHE["ts"] < _NEWS_TTL):
        return _NEWS_CACHE["data"]

    streams = [
        ("NEWS • TECH & KI", "📰", "google_news_topic", {"topic": "technology", "limit": 3}, "#3B82F6"),
        ("NEWS • FINANZEN", "📈", "google_news_topic", {"topic": "business", "limit": 2}, "#10B981"),
        (
            "NEWS • SMART HOME & KI",
            "⚡",
            "google_news_search",
            {"query": "OpenAI OR Home Assistant OR Android TV", "limit": 2},
            "#06B6D4",
        ),
        (
            "NEWS • MÜNCHEN & REGION",
            "📍",
            "google_news_search",
            {"query": "München OR Zorneding", "limit": 2},
            "#F59E0B",
        ),
    ]
    results = await asyncio.gather(
        *(upstream.mcphub_call_tool("google-news", tool, args) for _, _, tool, args, _ in streams),
        return_exceptions=True,
    )
    items: list[dict[str, str]] = []
    seen_titles: set[str] = set()
    for idx, res in enumerate(results):
        if isinstance(res, Exception):
            continue
        cat, icon, _, _, accent = streams[idx]
        for st in _parse_mcphub_news_payload(res):
            title = str(st.get("title") or "").strip()
            if not title or title.lower() in seen_titles:
                continue
            seen_titles.add(title.lower())
            src = str(st.get("source") or "Google News").strip()
            pub = str(st.get("published") or "").strip()[:16]
            link = str(st.get("url") or st.get("link") or "").strip()
            entry: dict[str, str] = {
                "category": cat,
                "icon": icon,
                "title": title[:95],
                "subtitle": f"{src} • {pub}".strip(" •") or "Google News Personalisiert",
                "accent": accent,
            }
            if link.startswith(("http://", "https://")):
                entry["qr_url"] = link
            items.append(entry)

    if not items:
        try:
            url = "https://news.google.com/rss/headlines/section/topic/TECHNOLOGY?hl=de&gl=DE&ceid=DE:de"
            async with session.get(url, timeout=aiohttp.ClientTimeout(total=2.5)) as resp:
                if resp.status == 200:
                    xml = await resp.text()
                    for m in re.finditer(r"<item>([\s\S]*?)</item>", xml):
                        t_m = re.search(r"<title>(?:<!\[CDATA\[)?(.*?)(?:\]\]>)?</title>", m.group(1))
                        s_m = re.search(r"<source[^>]*>(?:<!\[CDATA\[)?(.*?)(?:\]\]>)?</source>", m.group(1))
                        l_m = re.search(r"<link>(?:<!\[CDATA\[)?(.*?)(?:\]\]>)?</link>", m.group(1))
                        t = t_m.group(1).strip() if t_m else ""
                        s = s_m.group(1).strip() if s_m else "Google News"
                        lnk = l_m.group(1).strip() if l_m else ""
                        if t and t.lower() not in seen_titles:
                            seen_titles.add(t.lower())
                            entry = {
                                "category": "NEWS • TECH & KI",
                                "icon": "📰",
                                "title": t[:95],
                                "subtitle": s,
                                "accent": "#3B82F6",
                            }
                            if lnk.startswith(("http://", "https://")):
                                entry["qr_url"] = lnk
                            items.append(entry)
                        if len(items) >= 4:
                            break
        except Exception as exc:
            log.debug("Google News RSS fallback skipped: %s", exc)

    if items:
        _NEWS_CACHE.update(ts=now, data=items)
        return items
    return _NEWS_CACHE.get("data") or []
