"""Google News App-grade personalized News Engine, Full Coverage clusters, & offline article sync."""

from __future__ import annotations

import asyncio
import hashlib
import html
import logging
import os
import re
import time
import xml.etree.ElementTree as ET
from email.utils import parsedate_to_datetime
from typing import Any
from urllib.parse import quote_plus

import aiohttp
from aiohttp import web

from .auth import request_user
from .config import DATA_DIR
from .config_overlay import env_or_overlay
from .personalization import get_enriched_profile
from .pg_state import read_namespace_map, register_state_file, write_namespace_map
from .tv_screensaver import _fetch_dwd_weather, _fetch_s6_departures
from .tv_screensaver_news import _parse_mcphub_news_payload
from .upstream import upstream

log = logging.getLogger("hub.news_engine")
news_routes = web.RouteTableDef()

SAVED_NEWS_FILE = os.path.join(DATA_DIR, "saved_news.json")
register_state_file("saved_news", SAVED_NEWS_FILE)
_FEED_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}
_FEED_TTL = 120.0
_STOP_WORDS = {
    "und",
    "oder",
    "aber",
    "dass",
    "für",
    "über",
    "nach",
    "mehr",
    "neue",
    "neues",
    "beim",
    "mit",
    "eine",
    "the",
    "and",
    "for",
    "with",
    "from",
    "that",
    "this",
    "into",
    "over",
    "after",
    "about",
    "what",
    "will",
}
_CATEGORY_TOPICS: dict[str, tuple[str, str]] = {
    "headlines": ("WORLD", "Top Stories"),
    "tech": ("TECHNOLOGY", "Tech & AI"),
    "finance": ("BUSINESS", "Finance & Markets"),
}


def _strip_html(raw: str) -> str:
    txt = re.sub(r"<[^>]+>", " ", raw or "")
    return " ".join(html.unescape(txt).split()).strip()


def _parse_ts(raw_pub: str) -> int:
    if not raw_pub:
        return int(time.time())
    try:
        return int(parsedate_to_datetime(raw_pub).timestamp())
    except (ValueError, TypeError):
        return int(time.time())


def _tokenize_title(title: str) -> set[str]:
    words = re.findall(r"[a-zA-ZäöüÄÖÜß0-9]{4,}", title.lower())
    return {w for w in words if w not in _STOP_WORDS}


def _story_id(url: str, title: str) -> str:
    return hashlib.sha256(f"{url}|{title}".encode()).hexdigest()[:16]


def parse_google_rss_xml(xml_text: str, topic_label: str, reason: str, limit: int = 12) -> list[dict[str, Any]]:
    """Parse Google News RSS XML safely into structured article cards."""
    stories: list[dict[str, Any]] = []
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError:
        return []
    for item in root.findall(".//item"):
        title = _strip_html(item.findtext("title") or "")
        link = (item.findtext("link") or "").strip()
        pub = (item.findtext("pubDate") or "").strip()
        src_el = item.find("source")
        src = (src_el.text or "").strip() if src_el is not None else "Google News"
        if " - " in title and src in ("", "Google News"):
            head, tail = title.rsplit(" - ", 1)
            title, src = head.strip(), tail.strip()
        desc = _strip_html(item.findtext("description") or "")
        thumb = ""
        for child in item:
            if child.tag.endswith("content") and child.attrib.get("url"):
                thumb = child.attrib["url"]
                break
        if not thumb:
            img_m = re.search(r'<img[^>]+src="([^"]+)"', item.findtext("description") or "")
            if img_m:
                thumb = img_m.group(1)
        if title and link:
            stories.append(
                {
                    "id": _story_id(link, title),
                    "title": title,
                    "url": link,
                    "source": src or "Google News",
                    "published": pub,
                    "published_ts": _parse_ts(pub),
                    "snippet": desc[:240] if desc and desc != title else "",
                    "thumbnail": thumb,
                    "topic": topic_label,
                    "reason": reason,
                }
            )
        if len(stories) >= limit:
            break
    return stories


async def _fetch_stream(
    session: aiohttp.ClientSession,
    *,
    mcp_tool: str,
    mcp_args: dict[str, Any],
    rss_url: str,
    topic_label: str,
    reason: str,
) -> list[dict[str, Any]]:
    """Fetch stories via MCPHub `google-news` first, falling back cleanly to Google News RSS."""
    try:
        res = await asyncio.wait_for(upstream.mcphub_call_tool("google-news", mcp_tool, mcp_args), timeout=3.0)
        parsed = _parse_mcphub_news_payload(res)
        if parsed:
            out: list[dict[str, Any]] = []
            for st in parsed:
                title = str(st.get("title") or "").strip()
                link = str(st.get("link") or st.get("url") or "").strip()
                if not title or not link:
                    continue
                pub = str(st.get("published") or st.get("pubDate") or "").strip()
                out.append(
                    {
                        "id": _story_id(link, title),
                        "title": title,
                        "url": link,
                        "source": str(st.get("source") or "Google News").strip(),
                        "published": pub,
                        "published_ts": _parse_ts(pub),
                        "snippet": _strip_html(str(st.get("summary") or st.get("description") or ""))[:240],
                        "thumbnail": str(st.get("image") or st.get("thumbnail") or "").strip(),
                        "topic": topic_label,
                        "reason": reason,
                    }
                )
            if out:
                return out
    except Exception as exc:
        log.debug("MCP google-news stream %s fallback to RSS: %s", topic_label, exc)

    try:
        async with session.get(rss_url, timeout=aiohttp.ClientTimeout(total=4.0)) as resp:
            if resp.status == 200:
                xml = await resp.text(errors="replace")
                return parse_google_rss_xml(xml, topic_label=topic_label, reason=reason)
    except Exception as exc:
        log.debug("RSS fallback failed for %s: %s", topic_label, exc)
    return []


def _cluster_and_score_stories(
    stories: list[dict[str, Any]],
    *,
    topic_weights: dict[str, float],
    muted_sources: list[str],
) -> list[dict[str, Any]]:
    """Deduplicate, score by user topic weights + recency, and group Full Coverage clusters."""
    muted = {m.lower() for m in muted_sources}
    filtered = [s for s in stories if str(s.get("source") or "").lower() not in muted]
    seen_urls: set[str] = set()
    unique: list[dict[str, Any]] = []
    for st in filtered:
        key = f"{st['url']}|{st['title'].lower()}"
        if key not in seen_urls:
            seen_urls.add(key)
            weight = float(topic_weights.get(st["topic"], 1.0))
            age_hours = max(0.0, (time.time() - st.get("published_ts", 0)) / 3600.0)
            st["score"] = round(weight * 2.5 - min(age_hours, 48.0) * 0.08, 3)
            st["_tokens"] = _tokenize_title(st["title"])
            unique.append(st)

    unique.sort(key=lambda s: s["score"], reverse=True)
    clusters: list[dict[str, Any]] = []
    for st in unique:
        tokens = st.pop("_tokens")
        matched = None
        for lead in clusters:
            lead_tok = lead.get("_tokens") or set()
            shared = len(tokens & lead_tok)
            if shared >= 3 or (tokens and lead_tok and shared / max(1, min(len(tokens), len(lead_tok))) >= 0.5):
                matched = lead
                break
        if matched is not None:
            if len(matched["related"]) < 4 and st["title"].lower() != matched["title"].lower():
                matched["related"].append(
                    {
                        "id": st["id"],
                        "title": st["title"],
                        "url": st["url"],
                        "source": st["source"],
                        "published": st["published"],
                    }
                )
        else:
            st["related"] = []
            st["_tokens"] = tokens
            clusters.append(st)

    for c in clusters:
        c.pop("_tokens", None)
    return clusters[:36]


async def _build_briefing_banner(session: aiohttp.ClientSession, region: str) -> dict[str, Any]:
    """Assemble calm local weather, next calendar event, and commute line if configured."""
    loc_cfg = str(env_or_overlay("WEATHER_LOCATION", "weather_location", "")).strip()
    if not loc_cfg and region.lower() in ("", "germany"):
        return {"location": region or "Global"}
    weather_res, s6_res = await asyncio.gather(
        asyncio.wait_for(_fetch_dwd_weather(), timeout=2.5),
        asyncio.wait_for(_fetch_s6_departures(session), timeout=2.5),
        return_exceptions=True,
    )
    weather = weather_res if isinstance(weather_res, dict) else {}
    s6 = s6_res if isinstance(s6_res, dict) else {}
    return {
        "location": str(weather.get("location") or region),
        "weather_formatted": str(weather.get("formatted") or ""),
        "weather_subtitle": str(weather.get("subtitle") or ""),
        "next_event": str(weather.get("next_calendar_event") or ""),
        "commute_summary": str(s6.get("summary") or ""),
    }


def _locale_params(lang: str) -> tuple[str, str, str]:
    if lang.startswith("en"):
        return "en", "US", "US:en"
    return "de", "DE", "DE:de"


async def build_personalized_news_feed(
    user_id: str | None,
    category: str = "for_you",
    force: bool = False,
    query: str = "",
) -> dict[str, Any]:
    """Build categorized or personalized For-You news feed with Full Coverage clusters."""
    uid = str(user_id or "default")
    cat = category.lower().strip() or "for_you"
    q_clean = query.strip()[:100]
    profile = await get_enriched_profile(uid)
    hl, gl, ceid = _locale_params(profile["language"])
    cache_key = f"{uid}:{cat}:{hl}:{profile['region']}:{q_clean.lower()}"
    cached = _FEED_CACHE.get(cache_key)
    if not force and cached and (time.time() - cached[0] < _FEED_TTL):
        return cached[1]

    streams: list[tuple[str, dict[str, Any], str, str, str]] = []
    if q_clean:
        streams.append(
            (
                "google_news_search",
                {"query": q_clean, "limit": 20},
                f"https://news.google.com/rss/search?q={quote_plus(q_clean)}&hl={hl}&gl={gl}&ceid={ceid}",
                q_clean,
                f"Search: {q_clean}",
            )
        )
    elif cat in _CATEGORY_TOPICS:
        g_topic, label = _CATEGORY_TOPICS[cat]
        streams.append(
            (
                "google_news_topic",
                {"topic": g_topic.lower(), "limit": 14},
                f"https://news.google.com/rss/headlines/section/topic/{g_topic}?hl={hl}&gl={gl}&ceid={ceid}",
                label,
                label,
            )
        )
    elif cat == "local":
        q = profile["region"] or os.getenv("DEFAULT_NEWS_REGION", "Germany")
        streams.append(
            (
                "google_news_search",
                {"query": q, "limit": 14},
                f"https://news.google.com/rss/search?q={quote_plus(q)}&hl={hl}&gl={gl}&ceid={ceid}",
                "Local",
                f"Local • {q}",
            )
        )
    else:
        streams.append(
            (
                "google_news_topic",
                {"topic": "technology", "limit": 8},
                f"https://news.google.com/rss/headlines/section/topic/TECHNOLOGY?hl={hl}&gl={gl}&ceid={ceid}",
                "AI & Tech",
                "Top Tech & AI",
            )
        )
        for item in profile["topics"][:4]:
            topic_name = item["topic"]
            streams.append(
                (
                    "google_news_search",
                    {"query": topic_name, "limit": 7},
                    f"https://news.google.com/rss/search?q={quote_plus(topic_name)}&hl={hl}&gl={gl}&ceid={ceid}",
                    topic_name,
                    item.get("source_hint") or "Followed topic",
                )
            )

    async with aiohttp.ClientSession() as session:
        stream_tasks = [
            _fetch_stream(session, mcp_tool=t, mcp_args=a, rss_url=rss, topic_label=lbl, reason=rsn)
            for t, a, rss, lbl, rsn in streams
        ]
        results = await asyncio.gather(*stream_tasks, return_exceptions=True)
        briefing = await _build_briefing_banner(session, profile["region"])

    merged: list[dict[str, Any]] = []
    for res in results:
        if isinstance(res, list):
            merged.extend(res)

    articles = _cluster_and_score_stories(
        merged,
        topic_weights=profile["topic_weights"],
        muted_sources=profile["muted_sources"],
    )
    payload = {
        "ok": True,
        "category": cat,
        "generated_at": int(time.time()),
        "region": profile["region"],
        "briefing": briefing,
        "topics": profile["topics"][:10],
        "articles": articles,
    }
    _FEED_CACHE[cache_key] = (time.time(), payload)
    return payload


def _read_saved_store() -> dict[str, list[dict[str, Any]]]:
    return read_namespace_map("saved_news", SAVED_NEWS_FILE)


def _write_saved_store(data: dict[str, list[dict[str, Any]]]) -> None:
    write_namespace_map("saved_news", SAVED_NEWS_FILE, data)


@news_routes.get("/api/v1/news/feed")
async def api_get_news_feed(request: web.Request) -> web.Response:
    """Serve personalized For-You or category Google News feed with Full Coverage clusters."""
    uid = request_user(request)
    cat = str(request.query.get("category") or "for_you").strip()
    force = str(request.query.get("refresh") or "").lower() in ("1", "true")
    query = str(request.query.get("q") or "").strip()
    return web.json_response(await build_personalized_news_feed(uid, category=cat, force=force, query=query))


@news_routes.get("/api/v1/news/saved")
async def api_get_saved_news(request: web.Request) -> web.Response:
    """Return user's synced offline saved articles."""
    uid = str(request_user(request) or "default")
    items = _read_saved_store().get(uid) or []
    return web.json_response({"ok": True, "articles": items})


@news_routes.post("/api/v1/news/saved")
async def api_save_news_article(request: web.Request) -> web.Response:
    """Bookmark an article (and optional Reader Mode paragraphs) for offline sync."""
    uid = str(request_user(request) or "default")
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict) or not str(body.get("url") or "").strip():
        return web.json_response({"error": "url required"}, status=400)
    store = _read_saved_store()
    existing = [a for a in (store.get(uid) or []) if a.get("url") != body.get("url")]
    entry = {**body, "saved_at": int(time.time())}
    store[uid] = [entry, *existing][:100]
    _write_saved_store(store)
    return web.json_response({"ok": True, "articles": store[uid]})


@news_routes.delete("/api/v1/news/saved")
async def api_delete_saved_news(request: web.Request) -> web.Response:
    """Remove a saved article by url or id."""
    uid = str(request_user(request) or "default")
    url = str(request.query.get("url") or "").strip()
    aid = str(request.query.get("id") or "").strip()
    store = _read_saved_store()
    store[uid] = [a for a in (store.get(uid) or []) if a.get("url") != url and (not aid or a.get("id") != aid)]
    _write_saved_store(store)
    return web.json_response({"ok": True, "articles": store[uid]})
