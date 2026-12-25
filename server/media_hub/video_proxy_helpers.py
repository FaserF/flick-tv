# SPDX-License-Identifier: GPL-3.0-only
"""YouTube CDN proxy (SSRF-allowlisted, Range-aware), DASH MPD builder, Atom RSS feeds, and helpers."""

from __future__ import annotations

import asyncio
import ipaddress
import logging
import re
import xml.etree.ElementTree as ET
from typing import Any
from urllib.parse import quote, urljoin, urlparse
from xml.sax.saxutils import escape as xml_escape

import httpx
from fastapi import HTTPException, Request
from fastapi.responses import Response, StreamingResponse

_LOGGER = logging.getLogger("media_hub.video_proxy")
_WATCH_BASE = "https://www.youtube.com/watch?v="
_CHANNEL_ID_RE = re.compile(r"^UC[A-Za-z0-9_-]{20,26}$")
_VIDEO_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
_CODEC_ALIASES = {"av1": "av01", "av01": "av01", "vp9": "vp09", "vp09": "vp09", "h264": "avc1", "avc1": "avc1"}
_ALLOWED_PROXY_SUFFIXES = (".googlevideo.com", ".ytimg.com", ".ggpht.com", ".youtube.com")
_ALLOWED_PROXY_EXACT = frozenset({"googlevideo.com", "ytimg.com", "ggpht.com", "youtube.com", "www.youtube.com", "youtu.be"})
_PROXY_RESP_HEADERS = ("content-type", "content-length", "content-range", "accept-ranges", "etag", "cache-control")
_ATOM_NS = {
    "atom": "http://www.w3.org/2005/Atom",
    "yt": "http://www.youtube.com/xml/schemas/2015",
    "media": "http://search.yahoo.com/mrss/",
}


def extract_video_id(raw: str) -> str:
    clean = raw.strip()
    if _VIDEO_ID_RE.match(clean):
        return clean
    m = re.search(r"(?:v=|youtu\.be/|/shorts/|/embed/)([A-Za-z0-9_-]{11})", clean)
    return m.group(1) if m else ""


def _is_ip_literal(host: str) -> bool:
    try:
        ipaddress.ip_address(host)
        return True
    except ValueError:
        return False


def is_allowed_video_proxy_url(raw_url: str) -> bool:
    """Validate that a proxy target URL is strictly HTTPS on an allowlisted YouTube/Google Video CDN host."""
    try:
        parsed = urlparse(raw_url.strip())
    except ValueError:
        return False
    if parsed.scheme.lower() != "https" or not parsed.netloc or parsed.username or parsed.password:
        return False
    host = (parsed.hostname or "").strip().lower().rstrip(".")
    if not host or host == "localhost" or host.endswith(".local") or _is_ip_literal(host):
        return False
    if parsed.port not in (None, 443):
        return False
    return host in _ALLOWED_PROXY_EXACT or any(host.endswith(suffix) for suffix in _ALLOWED_PROXY_SUFFIXES)


def build_synthetic_dash_mpd(
    video_id: str,
    formats: list[dict[str, Any]],
    audio_tracks: list[dict[str, Any]],
    *,
    duration_ms: int = 0,
    subtitles: list[dict[str, Any]] | None = None,
    proxy_prefix: str = "/api/v1/video/proxy?url=",
) -> str:
    """Generate a synthetic MPEG-DASH MPD manifest proxying adaptive streams through Media Hub."""
    video_reps = [
        f for f in formats
        if isinstance(f, dict)
        and not f.get("is_audio_only")
        and str(f.get("url") or "").startswith("https://")
        and int(f.get("height") or 0) > 0
        and str(f.get("mime_type") or "").startswith("video/")
    ]
    audio_reps = [a for a in audio_tracks if isinstance(a, dict) and str(a.get("url") or "").startswith("https://")]
    if not video_reps and not audio_reps:
        return ""
    dur_s = max(1.0, round(duration_ms / 1000.0, 3)) if duration_ms > 0 else 1.0
    lines = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        (
            '<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" '
            f'mediaPresentationDuration="PT{dur_s}S" minBufferTime="PT2S" '
            'profiles="urn:mpeg:dash:profile:isoff-on-demand:2011">'
        ),
        '  <Period id="0">',
    ]
    video_by_mime: dict[str, list[dict[str, Any]]] = {}
    for fmt in video_reps:
        video_by_mime.setdefault(str(fmt.get("mime_type") or "video/mp4").split(";")[0].strip(), []).append(fmt)

    for idx, (mime, group) in enumerate(video_by_mime.items()):
        lines.append(f'    <AdaptationSet id="v{idx}" contentType="video" mimeType="{xml_escape(mime)}" segmentAlignment="true">')
        for rep_i, fmt in enumerate(group):
            rep_id = xml_escape(str(fmt.get("format_id") or f"v_{idx}_{rep_i}"))
            width, height = int(fmt.get("width") or 0), int(fmt.get("height") or 0)
            fps = int(round(float(fmt.get("fps") or 30.0))) or 30
            bw = max(64_000, int(round(float(fmt.get("tbr") or 1000.0) * 1000)))
            codec = str(fmt.get("vcodec") or "").strip()
            codec_attr = f' codecs="{xml_escape(codec)}"' if codec and codec != "none" else ""
            dim_attr = f' width="{width}" height="{height}"' if width > 0 and height > 0 else f' height="{height}"'
            raw_url = str(fmt["url"])
            base_url = f"{proxy_prefix}{quote(raw_url, safe='')}" if is_allowed_video_proxy_url(raw_url) else raw_url
            lines.append(f'      <Representation id="{rep_id}"{codec_attr}{dim_attr} frameRate="{fps}" bandwidth="{bw}">')
            lines.append(f"        <BaseURL>{xml_escape(base_url)}</BaseURL>")
            lines.append("      </Representation>")
        lines.append("    </AdaptationSet>")

    for idx, track in enumerate(audio_reps):
        mime = str(track.get("mime_type") or "audio/mp4").split(";")[0].strip()
        lang = xml_escape(str(track.get("language") or "und"))
        rep_id = xml_escape(str(track.get("format_id") or f"a_{idx}"))
        bw = max(32_000, int(round(float(track.get("bitrate_kbps") or 128) * 1000)))
        raw_url = str(track["url"])
        base_url = f"{proxy_prefix}{quote(raw_url, safe='')}" if is_allowed_video_proxy_url(raw_url) else raw_url
        role_val = "main" if track.get("is_original") or track.get("is_default") else "alternate"
        lines.append(f'    <AdaptationSet id="a{idx}" contentType="audio" mimeType="{xml_escape(mime)}" lang="{lang}">')
        lines.append(f'      <Role schemeIdUri="urn:mpeg:dash:role:2011" value="{role_val}"/>')
        lines.append(f'      <Representation id="{rep_id}" bandwidth="{bw}">')
        lines.append(f"        <BaseURL>{xml_escape(base_url)}</BaseURL>")
        lines.append("      </Representation>")
        lines.append("    </AdaptationSet>")

    for idx, sub in enumerate((subtitles or [])[:12]):
        if not isinstance(sub, dict) or not str(sub.get("url") or "").startswith("https://"):
            continue
        lang = xml_escape(str(sub.get("lang") or "und"))
        sub_url = str(sub["url"])
        base_url = f"{proxy_prefix}{quote(sub_url, safe='')}" if is_allowed_video_proxy_url(sub_url) else sub_url
        lines.append(f'    <AdaptationSet id="t{idx}" contentType="text" mimeType="text/vtt" lang="{lang}">')
        lines.append(f'      <Representation id="sub_{idx}" bandwidth="1000"><BaseURL>{xml_escape(base_url)}</BaseURL></Representation>')
        lines.append("    </AdaptationSet>")

    lines.extend(["  </Period>", "</MPD>"])
    return "\n".join(lines)


async def proxy_video_stream(request: Request, url: str) -> Response:
    """Stream an allowlisted YouTube CDN asset with Range header pass-through and CORS headers."""
    target = url.strip()
    if not is_allowed_video_proxy_url(target):
        raise HTTPException(status_code=403, detail="Proxy target host is not in the YouTube CDN allowlist.")
    req_headers = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/134.0.0.0 Safari/537.36"}
    if request.headers.get("range"):
        req_headers["Range"] = request.headers["range"]

    client = httpx.AsyncClient(timeout=httpx.Timeout(connect=10.0, read=60.0, write=10.0, pool=10.0), follow_redirects=False)
    try:
        current_url = target
        upstream: httpx.Response | None = None
        for _ in range(4):
            resp = await client.send(client.build_request(request.method, current_url, headers=req_headers), stream=True)
            if resp.status_code in (301, 302, 303, 307, 308) and resp.headers.get("location"):
                next_url = urljoin(current_url, resp.headers["location"])
                await resp.aclose()
                if not is_allowed_video_proxy_url(next_url):
                    await client.aclose()
                    raise HTTPException(status_code=403, detail="Redirect target host is not in the YouTube CDN allowlist.")
                current_url = next_url
                continue
            upstream = resp
            break
        if upstream is None:
            await client.aclose()
            raise HTTPException(status_code=502, detail="Too many redirects from upstream video CDN.")
    except HTTPException:
        raise
    except httpx.HTTPError as exc:
        await client.aclose()
        raise HTTPException(status_code=502, detail=f"Video CDN proxy error: {exc}") from exc

    out_headers: dict[str, str] = {
        "Accept-Ranges": "bytes",
        "Access-Control-Allow-Origin": "*",
        "Access-Control-Expose-Headers": "Content-Range, Content-Length, Accept-Ranges",
    }
    for key in _PROXY_RESP_HEADERS:
        if key in upstream.headers:
            out_headers[key.title()] = upstream.headers[key]

    media_type = upstream.headers.get("content-type", "application/octet-stream")
    if request.method == "HEAD":
        status = upstream.status_code
        await upstream.aclose()
        await client.aclose()
        return Response(status_code=status, headers=out_headers, media_type=media_type)

    async def _iter_chunks():
        try:
            async for chunk in upstream.aiter_bytes(65536):
                yield chunk
        finally:
            await upstream.aclose()
            await client.aclose()

    return StreamingResponse(_iter_chunks(), status_code=upstream.status_code, headers=out_headers, media_type=media_type)


def parse_youtube_atom_feed(xml_text: str, *, kind: str = "subscriptions") -> list[dict[str, Any]]:
    """Parse a YouTube Channel Atom RSS feed XML string into normalized video feed entries."""
    if not xml_text or "<!DOCTYPE" in xml_text.upper() or "<!ENTITY" in xml_text.upper():
        return []
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError as exc:
        _LOGGER.debug("Invalid YouTube Atom RSS XML: %s", exc)
        return []
    out: list[dict[str, Any]] = []
    for entry in root.findall("atom:entry", _ATOM_NS):
        vid = (entry.findtext("yt:videoId", default="", namespaces=_ATOM_NS) or "").strip()
        title = (entry.findtext("atom:title", default="", namespaces=_ATOM_NS) or "").strip()
        if len(vid) != 11 or not title:
            continue
        cid = (entry.findtext("yt:channelId", default="", namespaces=_ATOM_NS) or "").strip()
        author = (entry.findtext("atom:author/atom:name", default="", namespaces=_ATOM_NS) or "").strip()
        published = (entry.findtext("atom:published", default="", namespaces=_ATOM_NS) or "").strip()
        thumb_el = entry.find("media:group/media:thumbnail", _ATOM_NS)
        thumb = (thumb_el.attrib.get("url", "").strip() if thumb_el is not None else "") or f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg"
        out.append({
            "id": vid, "video_id": vid, "title": title, "channel_name": author, "channel_id": cid,
            "thumbnail_url": thumb, "duration_ms": 0, "published_at": published, "published_text": published,
            "is_live": False, "watch_url": f"{_WATCH_BASE}{vid}", "kind": kind, "source": "youtube_rss",
        })
    return out


async def fetch_subscriptions_feed(
    *,
    channel_ids: list[str] | None = None,
    oauth_token: str = "",
    jellyfin_url: str = "",
    jellyfin_api_key: str = "",
    limit: int = 24,
) -> list[dict[str, Any]]:
    """Aggregate subscriptions via YouTube Channel Atom RSS feeds + optional OAuth / youtube-jellyfin bridge."""
    safe_limit = max(1, min(limit, 60))
    resolved_channels: list[str] = [c.strip() for c in (channel_ids or []) if _CHANNEL_ID_RE.match(c.strip())]
    bridge_items: list[dict[str, Any]] = []

    async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
        if oauth_token.strip():
            try:
                resp = await client.get(
                    "https://www.googleapis.com/youtube/v3/subscriptions",
                    params={"part": "snippet", "mine": "true", "maxResults": 50},
                    headers={"Authorization": f"Bearer {oauth_token.strip()}"},
                )
                if resp.status_code == 200:
                    for item in (resp.json() or {}).get("items") or []:
                        cid = str((((item or {}).get("snippet") or {}).get("resourceId") or {}).get("channelId") or "").strip()
                        if _CHANNEL_ID_RE.match(cid) and cid not in resolved_channels:
                            resolved_channels.append(cid)
            except (httpx.HTTPError, ValueError) as exc:
                _LOGGER.debug("YouTube OAuth subscriptions lookup failed: %s", exc)

        jf_base = jellyfin_url.strip().rstrip("/")
        if jf_base and jellyfin_api_key.strip():
            headers = {"X-Emby-Token": jellyfin_api_key.strip()}
            for suffix in ("/api/youtubePlugin/channels", "/api/youtubePlugin/subscriptions"):
                try:
                    resp = await client.get(f"{jf_base}{suffix}", headers=headers)
                    if resp.status_code != 200:
                        continue
                    raw = resp.json()
                    entries = raw if isinstance(raw, list) else (raw.get("channels") or raw.get("items") or [] if isinstance(raw, dict) else [])
                    for entry in entries:
                        if not isinstance(entry, dict):
                            continue
                        cid = str(entry.get("channel_id") or entry.get("channelId") or entry.get("id") or "").strip()
                        if _CHANNEL_ID_RE.match(cid) and cid not in resolved_channels:
                            resolved_channels.append(cid)
                        vid = str(entry.get("video_id") or entry.get("videoId") or "").strip()
                        if len(vid) == 11 and str(entry.get("title") or "").strip():
                            bridge_items.append({
                                "id": vid, "video_id": vid, "title": str(entry["title"]).strip(),
                                "channel_name": str(entry.get("channel_name") or entry.get("channelName") or "").strip(),
                                "channel_id": cid,
                                "thumbnail_url": str(entry.get("thumbnail_url") or f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg"),
                                "duration_ms": int(entry.get("duration_ms") or 0),
                                "published_at": str(entry.get("published_at") or ""),
                                "is_live": False, "watch_url": f"{_WATCH_BASE}{vid}",
                                "kind": "subscriptions", "source": "youtube_jellyfin",
                            })
                    break
                except (httpx.HTTPError, ValueError) as exc:
                    _LOGGER.debug("youtube-jellyfin bridge %s failed: %s", suffix, exc)

        async def _fetch_rss(cid: str) -> list[dict[str, Any]]:
            try:
                resp = await client.get(f"https://www.youtube.com/feeds/videos.xml?channel_id={quote(cid)}")
                return parse_youtube_atom_feed(resp.text, kind="subscriptions") if resp.status_code == 200 else []
            except httpx.HTTPError as exc:
                _LOGGER.debug("YouTube Atom RSS failed for %s: %s", cid, exc)
                return []

        if resolved_channels:
            for batch in await asyncio.gather(*(_fetch_rss(cid) for cid in resolved_channels[:25])):
                bridge_items.extend(batch)

    dedup: dict[str, dict[str, Any]] = {}
    for item in bridge_items:
        vid = str(item.get("video_id") or "")
        if vid and vid not in dedup:
            dedup[vid] = item
    return sorted(dedup.values(), key=lambda x: str(x.get("published_at") or ""), reverse=True)[:safe_limit]


def pick_best_piped_stream(payload: dict[str, Any]) -> tuple[str, str]:
    hls = str(payload.get("hls") or "").strip()
    if hls.startswith(("http://", "https://")):
        return hls, "application/x-mpegURL"
    streams = payload.get("videoStreams")
    if isinstance(streams, list):
        muxed = [s for s in streams if isinstance(s, dict) and not s.get("videoOnly", True) and str(s.get("url") or "").startswith(("http://", "https://"))]
        if muxed:
            muxed.sort(key=lambda s: int(s.get("height") or 0), reverse=True)
            return str(muxed[0]["url"]), str(muxed[0].get("mimeType") or "video/mp4")
    return "", ""


def normalize_piped_item(item: dict[str, Any], kind: str) -> dict[str, Any] | None:
    vid, title = extract_video_id(str(item.get("url") or "")), str(item.get("title") or "").strip()
    if not vid or not title:
        return None
    dur = int(item.get("duration") or 0)
    return {
        "id": vid, "video_id": vid, "title": title,
        "channel_name": str(item.get("uploaderName") or "").strip(),
        "thumbnail_url": str(item.get("thumbnail") or f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg"),
        "duration_ms": max(0, dur) * 1000, "is_live": dur < 0,
        "watch_url": f"{_WATCH_BASE}{vid}", "kind": kind, "source": "piped",
    }


def extract_piped_tracks(data: dict[str, Any]) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    vids, auds = [], []
    for s in data.get("videoStreams") or []:
        if isinstance(s, dict) and str(s.get("url") or "").startswith(("http://", "https://")):
            vids.append({
                "format_id": str(s.get("itag") or ""), "url": str(s["url"]).strip(),
                "mime_type": str(s.get("mimeType") or "video/mp4"), "height": int(s.get("height") or 0),
                "width": int(s.get("width") or 0), "fps": float(s.get("fps") or 0.0),
                "tbr": round(float(s.get("bitrate") or 0) / 1000, 1), "vcodec": str(s.get("codec") or ""),
                "acodec": "none" if s.get("videoOnly", True) else "mp4a",
                "is_muxed": not bool(s.get("videoOnly", True)), "is_audio_only": False,
            })
    for s in data.get("audioStreams") or []:
        if isinstance(s, dict) and str(s.get("url") or "").startswith(("http://", "https://")):
            is_orig = bool(s.get("audioTrackType") == "ORIGINAL")
            auds.append({
                "format_id": str(s.get("itag") or ""), "url": str(s["url"]).strip(),
                "language": str(s.get("audioTrackLocale") or "und"),
                "label": str(s.get("audioTrackName") or s.get("quality") or "Default"),
                "mime_type": str(s.get("mimeType") or "audio/mp4"),
                "bitrate_kbps": round(float(s.get("bitrate") or 0) / 1000),
                "is_original": is_orig, "is_default": is_orig,
            })
    return vids, auds


def filter_video_streams(formats: list[dict[str, Any]], max_height: int, codec: str) -> list[dict[str, Any]]:
    vids = [f for f in formats if isinstance(f, dict) and not f.get("is_audio_only") and int(f.get("height") or 0) <= max_height]
    want = _CODEC_ALIASES.get(codec.strip().lower(), "")
    vids.sort(
        key=lambda f: (want in str(f.get("vcodec") or "").lower() if want else False, int(f.get("height") or 0), float(f.get("tbr") or 0.0)),
        reverse=True,
    )
    return vids


def normalize_comments(raw_comments: list[dict[str, Any]], *, sort: str, include_replies: bool) -> list[dict[str, Any]]:
    by_id: dict[str, dict[str, Any]] = {}
    roots: list[dict[str, Any]] = []
    for c in raw_comments:
        if not isinstance(c, dict):
            continue
        cid, likes = str(c.get("id") or ""), int(c.get("likes") or c.get("like_count") or 0)
        pub, pinned = str(c.get("published_at") or c.get("published_text") or ""), bool(c.get("pinned", False))
        item = {
            "id": cid, "author": str(c.get("author") or ""),
            "author_avatar": str(c.get("author_avatar") or ""), "authorAvatarUrl": str(c.get("author_avatar") or ""),
            "text": str(c.get("text") or ""), "likes": likes, "like_count": likes, "likeCountText": str(likes),
            "published_at": pub, "published_text": pub, "publishedText": pub, "published": pub,
            "pinned": pinned, "isPinned": pinned,
            "is_creator": bool(c.get("is_creator", False)), "isCreator": bool(c.get("is_creator", False)),
            "reply_count": int(c.get("reply_count") or 0), "replyCount": int(c.get("reply_count") or 0), "replies": [],
        }
        parent = str(c.get("parent") or "root")
        if cid:
            by_id[cid] = item
        if parent != "root" and parent in by_id:
            if include_replies:
                by_id[parent]["replies"].append(item)
            by_id[parent]["reply_count"] = max(by_id[parent]["reply_count"], len(by_id[parent]["replies"]))
            by_id[parent]["replyCount"] = by_id[parent]["reply_count"]
        else:
            roots.append(item)
    if sort.strip().lower() in ("new", "newest", "recent"):
        roots.sort(key=lambda x: str(x.get("published_at") or ""), reverse=True)
    else:
        roots.sort(key=lambda x: (bool(x.get("pinned")), int(x.get("likes") or 0)), reverse=True)
    return roots
