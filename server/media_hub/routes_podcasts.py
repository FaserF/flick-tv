# SPDX-License-Identifier: GPL-3.0-only
"""Clean-room Podcast RSS/Atom proxy, parser, subscriptions, progress sync & OPML API."""

from __future__ import annotations

import ipaddress
import json
import logging
import os
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

import httpx
from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import PlainTextResponse
from pydantic import BaseModel

_LOGGER = logging.getLogger("media_hub.podcasts")
_SUBS_FILE = "podcast_subscriptions.json"
_PROGRESS_FILE = "podcast_progress.json"


def _local_name(tag: str) -> str:
    return tag.split("}", 1)[1] if "}" in tag else tag


def _child_text(el: ET.Element, name: str) -> str:
    target = name.lower()
    for child in el:
        if _local_name(child.tag).lower() == target:
            return (child.text or "").strip()
    return ""


def _parse_duration_sec(raw: str) -> int:
    text = raw.strip()
    if not text:
        return 0
    if text.isdigit():
        return int(text)
    parts = [int(p) for p in text.split(":") if p.isdigit()]
    if len(parts) == 3:
        return parts[0] * 3600 + parts[1] * 60 + parts[2]
    if len(parts) == 2:
        return parts[0] * 60 + parts[1]
    return parts[0] if len(parts) == 1 else 0


def _is_safe_https_url(raw: str) -> bool:
    try:
        parsed = urlparse((raw or "").strip())
    except ValueError:
        return False
    if parsed.scheme.lower() != "https" or not parsed.hostname:
        return False
    host = parsed.hostname.lower()
    if host in {"localhost", "127.0.0.1", "::1"} or host.endswith(".local"):
        return False
    try:
        ip = ipaddress.ip_address(host)
        if ip.is_private or ip.is_loopback or ip.is_link_local or ip.is_reserved:
            return False
    except ValueError:
        pass
    return True


def _find_image(el: ET.Element) -> str:
    for child in el:
        if _local_name(child.tag).lower() == "image":
            href = (child.attrib.get("href") or "").strip()
            if href:
                return href
            url_txt = _child_text(child, "url")
            if url_txt:
                return url_txt
    return ""


def _find_enclosure(el: ET.Element) -> str:
    for child in el:
        lname = _local_name(child.tag).lower()
        if lname == "enclosure":
            url = (child.attrib.get("url") or "").strip()
            if url:
                return url
        if lname == "link":
            rel = (child.attrib.get("rel") or "").lower()
            ctype = (child.attrib.get("type") or "").lower()
            if rel == "enclosure" or ctype.startswith("audio/"):
                href = (child.attrib.get("href") or "").strip()
                if href:
                    return href
    return ""


def parse_podcast_feed_xml(xml_text: str, feed_url: str) -> dict[str, Any]:
    """Parse RSS 2.0 or Atom XML into a normalized podcast feed dictionary."""
    if "<!DOCTYPE" in xml_text.upper() or "<!ENTITY" in xml_text.upper():
        raise ValueError("DOCTYPE/ENTITY declarations are disallowed")
    root = ET.fromstring(xml_text.strip())
    root_name = _local_name(root.tag).lower()

    if root_name == "feed":
        title = _child_text(root, "title") or "Untitled Podcast"
        description = _child_text(root, "subtitle")
        artwork = _child_text(root, "logo") or _child_text(root, "icon")
        author = ""
        for ch in root:
            if _local_name(ch.tag).lower() == "author":
                author = _child_text(ch, "name") or (ch.text or "").strip()
                break
        episodes: list[dict[str, Any]] = []
        for idx, entry in enumerate(root):
            if _local_name(entry.tag).lower() != "entry":
                continue
            audio_url = _find_enclosure(entry)
            if not audio_url:
                continue
            episodes.append(
                {
                    "id": _child_text(entry, "id") or audio_url,
                    "feed_url": feed_url,
                    "title": _child_text(entry, "title") or f"Episode {idx + 1}",
                    "description": _child_text(entry, "summary") or _child_text(entry, "content"),
                    "audio_url": audio_url,
                    "duration_s": _parse_duration_sec(_child_text(entry, "duration")),
                    "published_at": _child_text(entry, "published") or _child_text(entry, "updated"),
                    "artwork_url": _find_image(entry) or artwork,
                }
            )
        return {
            "feed_url": feed_url,
            "title": title,
            "author": author,
            "description": description,
            "artwork_url": artwork,
            "episodes": episodes,
        }

    channel = next((c for c in root if _local_name(c.tag).lower() == "channel"), root)
    title = _child_text(channel, "title") or "Untitled Podcast"
    author = _child_text(channel, "author")
    description = _child_text(channel, "description")
    artwork = _find_image(channel)
    episodes = []
    for idx, item in enumerate(channel):
        if _local_name(item.tag).lower() != "item":
            continue
        audio_url = _find_enclosure(item)
        if not audio_url:
            continue
        episodes.append(
            {
                "id": _child_text(item, "guid") or audio_url,
                "feed_url": feed_url,
                "title": _child_text(item, "title") or f"Episode {idx + 1}",
                "description": _child_text(item, "description") or _child_text(item, "summary"),
                "audio_url": audio_url,
                "duration_s": _parse_duration_sec(_child_text(item, "duration")),
                "published_at": _child_text(item, "pubDate"),
                "artwork_url": _find_image(item) or artwork,
            }
        )
    return {
        "feed_url": feed_url,
        "title": title,
        "author": author,
        "description": description,
        "artwork_url": artwork,
        "episodes": episodes,
    }


def parse_opml(xml_text: str) -> list[dict[str, str]]:
    if "<!DOCTYPE" in xml_text.upper() or "<!ENTITY" in xml_text.upper():
        raise ValueError("DOCTYPE/ENTITY declarations are disallowed")
    root = ET.fromstring(xml_text.strip())
    items: list[dict[str, str]] = []
    for el in root.iter():
        if _local_name(el.tag).lower() != "outline":
            continue
        xml_url = (el.attrib.get("xmlUrl") or "").strip()
        if not xml_url:
            continue
        title = (el.attrib.get("title") or el.attrib.get("text") or xml_url).strip()
        items.append(
            {
                "title": title[:160],
                "feed_url": xml_url,
                "html_url": (el.attrib.get("htmlUrl") or "").strip(),
            }
        )
    return items


def export_opml(subscriptions: list[dict[str, Any]], title: str = "Media Hub Podcasts") -> str:
    def _esc(val: str) -> str:
        return (
            val.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace('"', "&quot;")
        )

    lines = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        '<opml version="2.0">',
        f"  <head><title>{_esc(title)}</title></head>",
        "  <body>",
    ]
    for sub in subscriptions:
        s_title = _esc(str(sub.get("title") or sub.get("feed_url") or "Podcast"))
        s_url = _esc(str(sub.get("feed_url") or ""))
        html = str(sub.get("html_url") or "")
        html_attr = f' htmlUrl="{_esc(html)}"' if html else ""
        lines.append(f'    <outline type="rss" text="{s_title}" title="{s_title}" xmlUrl="{s_url}"{html_attr} />')
    lines.extend(["  </body>", "</opml>"])
    return "\n".join(lines)


def _data_path(filename: str) -> Path:
    return Path(os.getenv("DATA_DIR", "/data")) / filename


def _read_json(path: Path, default: Any) -> Any:
    if not path.is_file():
        return default
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        _LOGGER.debug("Could not read %s: %s", path, exc)
        return default


def _write_json(path: Path, payload: Any) -> None:
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
    except OSError as exc:
        _LOGGER.warning("Could not save %s: %s", path, exc)


class PodcastSubscribePayload(BaseModel):
    feed_url: str
    title: str = ""
    author: str = ""
    artwork_url: str = ""
    html_url: str = ""


class PodcastProgressPayload(BaseModel):
    episode_id: str
    feed_url: str = ""
    position_ms: int
    duration_ms: int = 0
    completed: bool | None = None


class PodcastOpmlImportPayload(BaseModel):
    opml: str


def build_podcasts_router(get_user: Any) -> APIRouter:
    router = APIRouter(prefix="/api/v1/podcasts", tags=["podcasts"])
    user_auth = [Depends(get_user)]

    @router.get("/feed", dependencies=user_auth)
    async def fetch_feed(url: str) -> dict[str, Any]:
        if not _is_safe_https_url(url):
            raise HTTPException(status_code=400, detail="Only public HTTPS feed URLs are permitted")
        try:
            async with httpx.AsyncClient(timeout=12.0, follow_redirects=True) as client:
                resp = await client.get(url, headers={"User-Agent": "MediaHubPodcast/1.0"})
                resp.raise_for_status()
                xml_text = resp.text
        except httpx.HTTPError as exc:
            raise HTTPException(status_code=502, detail=f"Failed to fetch feed: {type(exc).__name__}") from exc
        try:
            feed = parse_podcast_feed_xml(xml_text, url)
        except (ET.ParseError, ValueError) as exc:
            raise HTTPException(status_code=422, detail=f"Invalid RSS/Atom feed: {exc}") from exc
        progress = _read_json(_data_path(_PROGRESS_FILE), {})
        if isinstance(progress, dict):
            for ep in feed["episodes"]:
                state = progress.get(ep["id"])
                if isinstance(state, dict):
                    ep["position_ms"] = int(state.get("position_ms") or 0)
                    ep["completed"] = bool(state.get("completed") or False)
        return feed

    @router.get("/subscriptions", dependencies=user_auth)
    async def list_subscriptions() -> dict[str, Any]:
        subs = _read_json(_data_path(_SUBS_FILE), [])
        return {"subscriptions": subs if isinstance(subs, list) else []}

    @router.post("/subscriptions", dependencies=user_auth)
    async def add_subscription(payload: PodcastSubscribePayload) -> dict[str, Any]:
        if not _is_safe_https_url(payload.feed_url) and not payload.feed_url.startswith("ytmusic:playlist:"):
            raise HTTPException(status_code=400, detail="Only public HTTPS feeds or ytmusic:playlist: URIs are permitted")
        path = _data_path(_SUBS_FILE)
        existing = _read_json(path, [])
        subs = [s for s in (existing if isinstance(existing, list) else []) if s.get("feed_url") != payload.feed_url]
        entry = payload.model_dump()
        entry["title"] = entry["title"].strip() or payload.feed_url
        subs.insert(0, entry)
        _write_json(path, subs)
        return {"ok": True, "subscription": entry, "subscriptions": subs}

    @router.delete("/subscriptions", dependencies=user_auth)
    async def remove_subscription(feed_url: str) -> dict[str, Any]:
        path = _data_path(_SUBS_FILE)
        existing = _read_json(path, [])
        subs = [s for s in (existing if isinstance(existing, list) else []) if s.get("feed_url") != feed_url]
        _write_json(path, subs)
        return {"ok": True, "subscriptions": subs}

    @router.get("/progress", dependencies=user_auth)
    async def get_progress() -> dict[str, Any]:
        data = _read_json(_data_path(_PROGRESS_FILE), {})
        return {"progress": data if isinstance(data, dict) else {}}

    @router.post("/progress", dependencies=user_auth)
    async def save_progress(payload: PodcastProgressPayload) -> dict[str, Any]:
        path = _data_path(_PROGRESS_FILE)
        raw = _read_json(path, {})
        data = raw if isinstance(raw, dict) else {}
        pos = max(0, payload.position_ms)
        dur = max(0, payload.duration_ms)
        completed = payload.completed if payload.completed is not None else (dur > 0 and pos >= int(dur * 0.95))
        entry = {"feed_url": payload.feed_url, "position_ms": pos, "duration_ms": dur, "completed": completed}
        data[payload.episode_id] = entry
        _write_json(path, data)
        return {"ok": True, "episode_id": payload.episode_id, **entry}

    @router.post("/opml/import", dependencies=user_auth)
    async def import_opml(payload: PodcastOpmlImportPayload) -> dict[str, Any]:
        try:
            imported = parse_opml(payload.opml)
        except (ET.ParseError, ValueError) as exc:
            raise HTTPException(status_code=422, detail=f"Invalid OPML: {exc}") from exc
        safe = [s for s in imported if _is_safe_https_url(s["feed_url"])]
        path = _data_path(_SUBS_FILE)
        existing = _read_json(path, [])
        by_url = {str(s.get("feed_url")): s for s in (existing if isinstance(existing, list) else []) if isinstance(s, dict)}
        for sub in safe:
            by_url[sub["feed_url"]] = {
                "feed_url": sub["feed_url"],
                "title": sub["title"],
                "author": "",
                "artwork_url": "",
                "html_url": sub.get("html_url", ""),
            }
        subs = list(by_url.values())
        _write_json(path, subs)
        return {"ok": True, "imported": len(safe), "subscriptions": subs}

    @router.get("/opml/export", dependencies=user_auth)
    async def export_opml_route() -> PlainTextResponse:
        subs = _read_json(_data_path(_SUBS_FILE), [])
        xml_out = export_opml(subs if isinstance(subs, list) else [])
        return PlainTextResponse(
            xml_out,
            media_type="text/x-opml; charset=utf-8",
            headers={"content-disposition": 'attachment; filename="podcasts.opml"'},
        )

    return router
