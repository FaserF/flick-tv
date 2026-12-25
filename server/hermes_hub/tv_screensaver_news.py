"""Configurable Google News fetcher for the Android TV Ambient Screensaver."""

from __future__ import annotations

import asyncio
import html
import json
import logging
import os
import re
import time
from typing import Any
from urllib.parse import quote_plus

import aiohttp

from .upstream import upstream

log = logging.getLogger("hub.tv_screensaver")
_NEWS_CACHE: dict[str, Any] = {"ts": 0.0, "data": []}
_NEWS_TTL = 180.0


def _locale_params() -> tuple[str, str, str]:
    raw = os.environ.get("TV_NEWS_LOCALE", "de-DE").strip().replace("_", "-")
    parts = raw.split("-", 1)
    lang = (parts[0] or "de").lower()
    country = (parts[1] if len(parts) > 1 and parts[1] else ("DE" if lang == "de" else "US")).upper()
    hl = "en-US" if lang == "en" and country == "US" else lang
    return hl, country, f"{country}:{lang}"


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


async def _fetch_rss_stream(
    session: aiohttp.ClientSession,
    url: str,
    category: str,
    icon: str,
    accent: str,
    limit: int = 3,
) -> list[dict[str, str]]:
    out: list[dict[str, str]] = []
    try:
        async with session.get(url, timeout=aiohttp.ClientTimeout(total=3.0)) as resp:
            if resp.status != 200:
                return out
            xml = await resp.text()
            for m in re.finditer(r"<item>([\s\S]*?)</item>", xml):
                block = m.group(1)
                t_m = re.search(r"<title>(?:<!\[CDATA\[)?(.*?)(?:\]\]>)?</title>", block)
                s_m = re.search(r"<source[^>]*>(?:<!\[CDATA\[)?(.*?)(?:\]\]>)?</source>", block)
                l_m = re.search(r"<link>(?:<!\[CDATA\[)?(.*?)(?:\]\]>)?</link>", block)
                title = html.unescape(t_m.group(1).strip()) if t_m else ""
                src = html.unescape(s_m.group(1).strip()) if s_m else "Google News"
                link = l_m.group(1).strip() if l_m else ""
                if title and f" - {src}" in title:
                    title = title.rsplit(f" - {src}", 1)[0].strip()
                if not title:
                    continue
                entry: dict[str, str] = {
                    "category": category,
                    "icon": icon,
                    "title": title[:95],
                    "subtitle": src,
                    "accent": accent,
                }
                if link.startswith(("http://", "https://")):
                    entry["qr_url"] = link
                out.append(entry)
                if len(out) >= limit:
                    break
    except (aiohttp.ClientError, TimeoutError) as exc:
        log.debug("Google News RSS fallback skipped (%s): %s", category, exc)
    return out


async def fetch_personalized_google_news(session: aiohttp.ClientSession) -> list[dict[str, str]]:
    """Fetch configurable Google News streams via MCPHub with direct RSS fallback."""
    now = time.time()
    if _NEWS_CACHE["data"] and (now - _NEWS_CACHE["ts"] < _NEWS_TTL):
        return _NEWS_CACHE["data"]

    topics_raw = os.environ.get("TV_NEWS_TOPICS", "technology,business").strip()
    topics = [t.strip().lower() for t in topics_raw.split(",") if t.strip()]
    custom_query = os.environ.get("TV_NEWS_CUSTOM_QUERY", "").strip()

    streams: list[tuple[str, str, str, dict[str, Any], str]] = []
    for topic in topics[:3]:
        icon, accent = (
            ("📰", "#3B82F6") if topic == "technology"
            else ("📈", "#10B981") if topic == "business"
            else ("🌍", "#A78BFA") if topic == "world"
            else ("✨", "#06B6D4")
        )
        streams.append((f"NEWS • {topic.upper()}", icon, "google_news_topic", {"topic": topic, "limit": 3}, accent))
    if custom_query:
        streams.append(("NEWS • CUSTOM", "⚡", "google_news_search", {"query": custom_query, "limit": 2}, "#F59E0B"))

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
                "subtitle": f"{src} • {pub}".strip(" •") or "Google News",
                "accent": accent,
            }
            if link.startswith(("http://", "https://")):
                entry["qr_url"] = link
            items.append(entry)

    if not items:
        hl, gl, ceid = _locale_params()
        rss_tasks = [
            _fetch_rss_stream(
                session,
                f"https://news.google.com/rss/headlines/section/topic/{t.upper()}?hl={hl}&gl={gl}&ceid={ceid}",
                f"NEWS • {t.upper()}",
                "📰" if t == "technology" else "📈",
                "#3B82F6" if t == "technology" else "#10B981",
                limit=3,
            )
            for t in topics[:2]
        ]
        if custom_query:
            rss_tasks.append(
                _fetch_rss_stream(
                    session,
                    f"https://news.google.com/rss/search?q={quote_plus(custom_query)}&hl={hl}&gl={gl}&ceid={ceid}",
                    "NEWS • CUSTOM",
                    "⚡",
                    "#F59E0B",
                    limit=2,
                )
            )
        for batch in await asyncio.gather(*rss_tasks, return_exceptions=True):
            if isinstance(batch, list):
                for entry in batch:
                    key = entry["title"].lower()
                    if key not in seen_titles:
                        seen_titles.add(key)
                        items.append(entry)

    if items:
        _NEWS_CACHE["ts"] = now
        _NEWS_CACHE["data"] = items[:8]
    return items[:8]
