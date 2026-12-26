"""Distraction-free Google News article reader extractor & AI 3-bullet summarizer."""

from __future__ import annotations

import asyncio
import html
import logging
import re
import time
from html.parser import HTMLParser
from typing import Any
from urllib.parse import quote, urljoin

import aiohttp
from aiohttp import web

from .config import SUMMARY_MODEL
from .security import is_safe_url
from .upstream import upstream

log = logging.getLogger("hub.news_reader")
news_reader_routes = web.RouteTableDef()

_ARTICLE_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}
_ARTICLE_TTL = 600.0
_SKIP_TAGS = {"script", "style", "nav", "footer", "aside", "noscript", "svg", "form", "button"}
_BLOCK_TAGS = {"p", "h2", "h3", "blockquote", "li"}
_BOILERPLATE_HINTS = (
    "cookie",
    "datenschutz",
    "privacy policy",
    "accept all",
    "alle akzeptieren",
    "subscribe now",
    "anmelden um weiterzulesen",
    "javascript is disabled",
)


class _ArticleHtmlParser(HTMLParser):
    """Lightweight HTML parser extracting clean article metadata and readable paragraphs."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.title = ""
        self.site_name = ""
        self.hero_image = ""
        self.published = ""
        self.paragraphs: list[str] = []
        self._skip_depth = 0
        self._in_title = False
        self._in_article = False
        self._active_tag: str | None = None
        self._buf: list[str] = []
        self._title_buf: list[str] = []
        self._redirect_candidates: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        t = tag.lower()
        attr_map = {k.lower(): (v or "") for k, v in attrs}
        if t in _SKIP_TAGS:
            self._skip_depth += 1
            return
        if t == "article":
            self._in_article = True
        elif t == "title" and not self.title:
            self._in_title = True
        elif t == "meta":
            prop = (attr_map.get("property") or attr_map.get("name") or "").lower()
            content = attr_map.get("content", "").strip()
            if content:
                if prop in ("og:title", "twitter:title"):
                    self.title = content
                elif prop in ("og:site_name", "application-name"):
                    self.site_name = content
                elif prop in ("og:image", "twitter:image") and content.startswith(("http://", "https://")):
                    self.hero_image = self.hero_image or content
                elif prop in ("article:published_time", "pubdate", "date"):
                    self.published = self.published or content
        elif t == "a":
            href = attr_map.get("href", "").strip()
            if href.startswith("http") and "news.google.com" not in href:
                self._redirect_candidates.append(href)
        elif t in _BLOCK_TAGS and self._skip_depth == 0:
            self._active_tag = t
            self._buf.clear()

    def handle_endtag(self, tag: str) -> None:
        t = tag.lower()
        if t in _SKIP_TAGS and self._skip_depth > 0:
            self._skip_depth -= 1
            return
        if t == "article":
            self._in_article = False
        elif t == "title":
            self._in_title = False
            if not self.title:
                self.title = " ".join("".join(self._title_buf).split())
        elif t == self._active_tag:
            text = " ".join("".join(self._buf).split()).strip()
            self._active_tag = None
            self._buf.clear()
            if self._is_useful_block(text):
                self.paragraphs.append(text)

    def handle_data(self, data: str) -> None:
        if self._skip_depth > 0:
            return
        if self._in_title:
            self._title_buf.append(data)
        if self._active_tag:
            self._buf.append(data)

    @staticmethod
    def _is_useful_block(text: str) -> bool:
        if len(text) < 35:
            return False
        low = text.lower()
        return not any(hint in low for hint in _BOILERPLATE_HINTS)


async def _fetch_html_safe(url: str) -> tuple[str, str]:
    """Fetch HTML while checking SSRF rules on every redirect hop."""
    current = url.strip()
    headers = {
        "User-Agent": (
            "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 "
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        ),
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Accept-Language": "de-DE,de;q=0.9,en-US;q=0.8,en;q=0.7",
    }
    timeout = aiohttp.ClientTimeout(total=8.0)
    async with aiohttp.ClientSession(timeout=timeout, headers=headers) as session:
        for _ in range(5):
            ok, reason = is_safe_url(current, allow_tailnet=True)
            if not ok:
                raise ValueError(f"Blocked unsafe URL: {reason}")
            async with session.get(current, allow_redirects=False) as resp:
                if resp.status in (301, 302, 303, 307, 308):
                    loc = resp.headers.get("Location", "")
                    if not loc:
                        break
                    current = urljoin(current, loc)
                    continue
                text = await resp.text(errors="replace")
                return current, text[:600_000]
    return current, ""


async def extract_reader_article(url: str, fallback_title: str = "") -> dict[str, Any]:
    """Extract clean readable paragraphs & metadata from an article URL safely."""
    clean_url = url.strip()
    cached = _ARTICLE_CACHE.get(clean_url)
    if cached and (time.time() - cached[0] < _ARTICLE_TTL):
        return cached[1]

    final_url, raw_html = await _fetch_html_safe(clean_url)
    parser = _ArticleHtmlParser()
    parser.feed(raw_html)

    # Resolve Google News JS/meta link page if minimal HTML landed on news.google.com
    if "news.google.com" in final_url and len(parser.paragraphs) < 2 and parser._redirect_candidates:
        next_url = parser._redirect_candidates[0]
        ok, _ = is_safe_url(next_url, allow_tailnet=True)
        if ok:
            final_url, raw_html = await _fetch_html_safe(next_url)
            parser = _ArticleHtmlParser()
            parser.feed(raw_html)

    deduped: list[str] = []
    seen: set[str] = set()
    for p in parser.paragraphs:
        norm = re.sub(r"\s+", " ", html.unescape(p)).strip()
        key = norm[:90].lower()
        if key not in seen:
            seen.add(key)
            deduped.append(norm)
        if len(deduped) >= 45:
            break

    word_count = sum(len(p.split()) for p in deduped)
    read_mins = max(1, round(word_count / 210)) if word_count else 1
    out = {
        "ok": True,
        "url": final_url or clean_url,
        "title": parser.title or fallback_title or "Article",
        "source": parser.site_name or "",
        "published": parser.published,
        "hero_image": parser.hero_image,
        "reading_minutes": read_mins,
        "word_count": word_count,
        "paragraphs": deduped,
        "reader_available": len(deduped) > 0,
    }
    if len(_ARTICLE_CACHE) >= 100:
        _ARTICLE_CACHE.clear()
    _ARTICLE_CACHE[clean_url] = (time.time(), out)
    return out


@news_reader_routes.get("/api/v1/news/article")
async def api_get_news_article(request: web.Request) -> web.Response:
    """Return extracted clean Reader Mode article payload for a story URL."""
    url = str(request.query.get("url") or "").strip()
    title = str(request.query.get("title") or "").strip()
    ok, reason = is_safe_url(url, allow_tailnet=True)
    if not ok:
        return web.json_response({"error": f"Invalid URL: {reason}"}, status=400)
    try:
        data = await extract_reader_article(url, fallback_title=title)
        return web.json_response(data)
    except ValueError as exc:
        return web.json_response({"error": str(exc)}, status=400)
    except Exception as exc:
        log.warning("Reader extraction fallback for %s: %s", url, exc)
        return web.json_response(
            {
                "ok": True,
                "url": url,
                "title": title or "Article",
                "paragraphs": [],
                "reading_minutes": 1,
                "reader_available": False,
                "fallback_browser_url": url,
            }
        )


@news_reader_routes.post("/api/v1/news/summarize")
async def api_summarize_news_article(request: web.Request) -> web.Response:
    """Generate a crisp 3-bullet summary strictly grounded in extracted article text."""
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)

    url = str(body.get("url") or "").strip()
    title = str(body.get("title") or "").strip()
    lang = str(body.get("language") or "de").strip().lower()
    raw_paras = body.get("paragraphs")
    paragraphs = [str(p).strip() for p in raw_paras if str(p).strip()] if isinstance(raw_paras, list) else []
    text = str(body.get("text") or "").strip()

    if not paragraphs and not text and url:
        ok, _ = is_safe_url(url, allow_tailnet=True)
        if not ok:
            return web.json_response({"error": "unsafe url"}, status=400)
        try:
            extracted = await extract_reader_article(url, fallback_title=title)
            paragraphs = list(extracted.get("paragraphs") or [])
            title = title or str(extracted.get("title") or "")
        except Exception as exc:
            log.debug("Summarize extraction skipped for %s: %s", url, exc)

    context_body = "\n".join(paragraphs[:14])[:4500] or text[:4500]
    if not context_body:
        return web.json_response(
            {
                "ok": True,
                "title": title,
                "bullets": [
                    (
                        "Volltext konnte nicht direkt geladen werden — öffne den Originalartikel."
                        if lang.startswith("de")
                        else "Full text unavailable offline — open the original link for details."
                    )
                ],
                "ask_prompt": f"Fasse mir aktuelle Hintergründe zu diesem Thema zusammen: {title} ({quote(url, safe=':/?=&')})",
            }
        )

    sys_prompt = (
        "Summarize the provided news article faithfully into exactly 3 concise bullet points "
        f"in {'German' if lang.startswith('de') else 'English'}. "
        "Do not invent facts beyond the provided text. Return plain lines without markdown numbering."
    )
    user_prompt = f"Title: {title}\n\nArticle:\n{context_body}"
    bullets: list[str] = []
    try:
        raw = await asyncio.wait_for(upstream.llm(SUMMARY_MODEL, sys_prompt, user_prompt, max_tokens=260), timeout=8.0)
        bullets = [ln.lstrip("-•*123456789. ").strip() for ln in raw.splitlines() if ln.strip()][:3]
    except Exception as exc:
        log.debug("LLM news summary fallback: %s", exc)
        bullets = [p[:220] for p in paragraphs[:3]] or [context_body[:220]]

    return web.json_response(
        {
            "ok": True,
            "title": title,
            "bullets": bullets,
            "ask_prompt": (
                f"Ordne diesen Artikel kritisch ein und beantworte Rückfragen dazu: {title} ({url})"
                if lang.startswith("de")
                else f"Analyze this news story and help me explore the context: {title} ({url})"
            ),
        }
    )
