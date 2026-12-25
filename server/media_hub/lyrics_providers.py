# SPDX-License-Identifier: GPL-3.0-only
"""Clean-room extended lyrics providers (LyricsPlus, BetterLyrics, PaxSenix TTML, KuGou, lrc.red) + duet/ruby."""

from __future__ import annotations

import base64
import logging
import os
import re
import xml.etree.ElementTree as ET
from typing import Any

import httpx

from .lyrics_romanize import romanize

_LOGGER = logging.getLogger("media_hub.lyrics_providers")
_USER_AGENT = "SmartHomeLauncher-MediaHub/1.0"

_RUBY_HTML_RE = re.compile(r"<ruby>\s*([^<]+?)\s*<rt>\s*([^<]+?)\s*</rt>\s*</ruby>", re.IGNORECASE)
_RUBY_ANGLE_RE = re.compile(r"([\u4e00-\u9fff\u3040-\u30ff]+)\u300a([^\u300b]+)\u300b")
_RUBY_PAREN_RE = re.compile(r"([\u4e00-\u9fff]+)\(([\u3040-\u30ff\u0100-\u024fa-zA-Z0-9\s]+)\)")
_DUET_PREFIX_RE = re.compile(r"^(v1|v2|bg|lead|duet|backing)\s*:\s*(.+)$", re.IGNORECASE)
_TTML_TIME_RE = re.compile(r"^(?:(\d+):)?(\d{1,2}):(\d{2})(?:[.,](\d{1,3}))?$")
_TTML_SEC_RE = re.compile(r"^(\d+(?:\.\d+)?)(ms|s)$", re.IGNORECASE)


def parse_ruby_annotations(text: str) -> tuple[str, list[dict[str, str]]]:
    """Extract CJK ruby annotations (HTML <ruby>, Kanji《kana》, Kanji(reading)) and return clean text."""
    ruby: list[dict[str, str]] = []
    cleaned = text or ""

    def _collect(match: re.Match[str]) -> str:
        base = match.group(1).strip()
        reading = match.group(2).strip()
        if base and reading:
            ruby.append({"base": base, "reading": reading})
        return base

    cleaned = _RUBY_HTML_RE.sub(_collect, cleaned)
    cleaned = _RUBY_ANGLE_RE.sub(_collect, cleaned)
    cleaned = _RUBY_PAREN_RE.sub(_collect, cleaned)
    return cleaned.strip(), ruby


def detect_duet_lane(text: str, agent: str = "", role: str = "") -> tuple[str, str]:
    """Classify a lyric line into primary, secondary (duet), or background lane."""
    raw = (text or "").strip()
    low_role = (role or "").strip().lower()
    low_agent = (agent or "").strip().lower()
    lane = "primary"
    if "bg" in low_role or "background" in low_role:
        lane = "background"
    elif low_agent in ("v2", "v3", "v4", "secondary", "duet", "singer2"):
        lane = "secondary"
    elif low_agent in ("bg", "background"):
        lane = "background"

    m = _DUET_PREFIX_RE.match(raw)
    if m:
        tag = m.group(1).lower()
        raw = m.group(2).strip()
        if tag in ("v2", "duet"):
            lane = "secondary"
        elif tag in ("bg", "backing"):
            lane = "background"
        else:
            lane = "primary"
    elif lane == "primary" and raw.startswith("(") and raw.endswith(")") and len(raw) > 2:
        lane = "background"
    return lane, raw


def _parse_ttml_time(raw: str | None) -> int:
    val = (raw or "").strip()
    if not val:
        return 0
    sm = _TTML_SEC_RE.match(val)
    if sm:
        num = float(sm.group(1))
        return int(round(num if sm.group(2).lower() == "ms" else num * 1000.0))
    tm = _TTML_TIME_RE.match(val)
    if tm:
        hrs = int(tm.group(1) or 0)
        mins = int(tm.group(2))
        secs = int(tm.group(3))
        frac = tm.group(4) or ""
        ms = int(frac.ljust(3, "0")[:3]) if frac else 0
        return hrs * 3_600_000 + mins * 60_000 + secs * 1_000 + ms
    try:
        return int(round(float(val) * 1000.0))
    except ValueError:
        return 0


def _local_tag(tag: str) -> str:
    return tag.rsplit("}", 1)[-1].lower() if "}" in tag else tag.lower()


def _attr_by_suffix(elem: ET.Element, suffix: str) -> str:
    for key, val in elem.attrib.items():
        if key == suffix or key.endswith(f"}}{suffix}") or key.endswith(f":{suffix}"):
            return str(val or "")
    return ""


def parse_ttml(raw_xml: str, offset_ms: int = 0) -> list[dict[str, Any]]:
    """Parse Apple Music / PaxSenix TTML XML lyrics with word spans, duet lanes, and CJK ruby."""
    xml_text = (raw_xml or "").strip()
    if not xml_text or "<!entity" in xml_text.lower() or "<!doctype" in xml_text.lower():
        return []
    shift = max(-10_000, min(10_000, int(offset_ms)))
    try:
        root = ET.fromstring(xml_text)
    except ET.ParseError as exc:
        _LOGGER.debug("TTML parse error: %s", exc)
        return []

    out: list[dict[str, Any]] = []
    for elem in root.iter():
        if _local_tag(elem.tag) != "p":
            continue
        start = max(0, _parse_ttml_time(_attr_by_suffix(elem, "begin")) + shift)
        end = max(start + 200, _parse_ttml_time(_attr_by_suffix(elem, "end")) + shift)
        agent = _attr_by_suffix(elem, "agent")
        role = _attr_by_suffix(elem, "role")

        syllables: list[dict[str, Any]] = []
        bg_parts: list[str] = []
        ruby_entries: list[dict[str, str]] = []
        main_tokens: list[str] = []

        for child in elem:
            if _local_tag(child.tag) != "span":
                continue
            c_role = _attr_by_suffix(child, "role").lower()
            c_ruby = _attr_by_suffix(child, "ruby").lower()
            raw_txt = "".join(child.itertext()).strip()
            if not raw_txt:
                continue
            if c_ruby == "text":
                if main_tokens:
                    ruby_entries.append({"base": main_tokens[-1], "reading": raw_txt})
                continue
            if "x-bg" in c_role or "bg" in c_role:
                bg_parts.append(raw_txt)
                continue
            clean_tok, tok_ruby = parse_ruby_annotations(raw_txt)
            ruby_entries.extend(tok_ruby)
            if not clean_tok:
                continue
            main_tokens.append(clean_tok)
            w_begin = _attr_by_suffix(child, "begin")
            w_end = _attr_by_suffix(child, "end")
            if w_begin:
                ws = max(0, _parse_ttml_time(w_begin) + shift)
                we = max(ws + 40, _parse_ttml_time(w_end) + shift) if w_end else ws + 250
                syllables.append({"text": clean_tok, "start_ms": ws, "end_ms": we})

        raw_line = " ".join(main_tokens) if main_tokens else "".join(elem.itertext()).strip()
        clean_line, inline_ruby = parse_ruby_annotations(raw_line)
        ruby_entries.extend(inline_ruby)
        lane, final_text = detect_duet_lane(clean_line, agent=agent, role=role)
        if not final_text:
            continue
        entry: dict[str, Any] = {
            "start_ms": start,
            "end_ms": end,
            "original": final_text,
            "romanization": romanize(final_text),
            "translation": "",
            "lane": lane,
            "agent": agent or ("v2" if lane == "secondary" else "v1"),
            "ruby": ruby_entries,
            "syllables": syllables,
        }
        if bg_parts:
            entry["background"] = " ".join(bg_parts)
        out.append(entry)
    out.sort(key=lambda x: x["start_ms"])
    return out


async def lyricsplus_fetch(
    title: str,
    artist: str,
    album: str = "",
    duration_s: float = 0.0,
    *,
    base_url: str = "",
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any] | None:
    """Fetch word/syllable-synced lyrics from a LyricsPlus-compatible endpoint."""
    if not title.strip():
        return None
    root_url = (base_url or os.getenv("LYRICSPLUS_BASE_URL", "https://lyricsplus.prjktla.workers.dev")).rstrip("/")
    owns = client is None
    http = client or httpx.AsyncClient(timeout=8.0, headers={"User-Agent": _USER_AGENT})
    try:
        params: dict[str, Any] = {"title": title, "artist": artist}
        if album:
            params["album"] = album
        if duration_s > 0:
            params["duration"] = round(duration_s)
        resp = await http.get(f"{root_url}/v2/lyrics/get", params=params)
        if resp.status_code == 404:
            return None
        resp.raise_for_status()
        data = resp.json()
        raw_lyrics = data.get("lyrics") if isinstance(data, dict) else None
        if not isinstance(raw_lyrics, list) or not raw_lyrics:
            return None
        lines: list[dict[str, Any]] = []
        for item in raw_lyrics:
            if not isinstance(item, dict):
                continue
            start_ms = max(0, int(item.get("time") or 0))
            dur_ms = max(200, int(item.get("duration") or 2000))
            raw_txt = str(item.get("text") or "").strip()
            elem = item.get("element") if isinstance(item.get("element"), dict) else {}
            agent = str(elem.get("singer") or item.get("singer") or "")
            clean_txt, ruby = parse_ruby_annotations(raw_txt)
            lane, final_txt = detect_duet_lane(clean_txt, agent=agent)
            syls: list[dict[str, Any]] = []
            for sw in item.get("syllabus") or item.get("words") or []:
                if isinstance(sw, dict) and str(sw.get("text") or "").strip():
                    ws = max(0, int(sw.get("time") or start_ms))
                    wd = max(40, int(sw.get("duration") or 200))
                    syls.append({"text": str(sw["text"]).strip(), "start_ms": ws, "end_ms": ws + wd})
            if final_txt:
                lines.append(
                    {
                        "start_ms": start_ms,
                        "end_ms": start_ms + dur_ms,
                        "original": final_txt,
                        "romanization": romanize(final_txt),
                        "translation": "",
                        "lane": lane,
                        "agent": agent or ("v2" if lane == "secondary" else "v1"),
                        "ruby": ruby,
                        "syllables": syls,
                    }
                )
        return {"provider": "lyricsplus", "lines": lines, "plain": ""} if lines else None
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("LyricsPlus fetch failed for %r: %s", title, exc)
        return None
    finally:
        if owns:
            await http.aclose()


async def betterlyrics_fetch(
    title: str,
    artist: str,
    duration_s: float = 0.0,
    *,
    base_url: str = "",
    client: httpx.AsyncClient | None = None,
    parse_lrc_fn: Any = None,
) -> dict[str, Any] | None:
    """Fetch TTML or LRC synced lyrics from a BetterLyrics-compatible endpoint."""
    if not title.strip():
        return None
    root_url = (base_url or os.getenv("BETTERLYRICS_BASE_URL", "https://lyrics-api.boidu.dev")).rstrip("/")
    owns = client is None
    http = client or httpx.AsyncClient(timeout=8.0, headers={"User-Agent": _USER_AGENT})
    try:
        params: dict[str, Any] = {"s": title, "a": artist}
        if duration_s > 0:
            params["d"] = round(duration_s)
        resp = await http.get(f"{root_url}/getLyrics", params=params)
        if resp.status_code == 404:
            return None
        resp.raise_for_status()
        data = resp.json() if isinstance(resp.json(), dict) else {}
        ttml = str(data.get("ttml") or "")
        if ttml:
            lines = parse_ttml(ttml)
            if lines:
                return {"provider": "betterlyrics", "lines": lines, "plain": ""}
        lrc_raw = str(data.get("lrc") or data.get("syncedLyrics") or "")
        if lrc_raw and callable(parse_lrc_fn):
            lines = parse_lrc_fn(lrc_raw)
            if lines:
                return {"provider": "betterlyrics", "lines": lines, "plain": ""}
        return None
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("BetterLyrics fetch failed for %r: %s", title, exc)
        return None
    finally:
        if owns:
            await http.aclose()


async def paxsenix_ttml_fetch(
    title: str,
    artist: str,
    duration_s: float = 0.0,
    *,
    base_url: str = "",
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any] | None:
    """Fetch Apple Music TTML lyrics via PaxSenix-compatible clean-room endpoint."""
    if not title.strip():
        return None
    root_url = (base_url or os.getenv("PAXSENIX_LYRICS_URL", "https://lyrics.paxsenix.org")).rstrip("/")
    owns = client is None
    http = client or httpx.AsyncClient(timeout=8.0, headers={"User-Agent": _USER_AGENT})
    try:
        params: dict[str, Any] = {"t": title, "a": artist}
        if duration_s > 0:
            params["d"] = round(duration_s)
        resp = await http.get(f"{root_url}/apple-music/lyrics", params=params)
        if resp.status_code == 404:
            return None
        resp.raise_for_status()
        ctype = resp.headers.get("content-type", "").lower()
        ttml_xml = resp.text if "xml" in ctype or resp.text.lstrip().startswith("<") else str((resp.json() or {}).get("ttml") or "")
        lines = parse_ttml(ttml_xml)
        return {"provider": "paxsenix_ttml", "lines": lines, "plain": ""} if lines else None
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("PaxSenix TTML fetch failed for %r: %s", title, exc)
        return None
    finally:
        if owns:
            await http.aclose()


async def kugou_fetch(
    title: str,
    artist: str,
    duration_s: float = 0.0,
    *,
    client: httpx.AsyncClient | None = None,
    parse_lrc_fn: Any = None,
) -> dict[str, Any] | None:
    """Fetch LRC lyrics from KuGou public search/download endpoints."""
    keyword = f"{artist} - {title}".strip(" -")
    if not keyword:
        return None
    owns = client is None
    http = client or httpx.AsyncClient(timeout=8.0, headers={"User-Agent": _USER_AGENT})
    try:
        params: dict[str, Any] = {"ver": 1, "man": "yes", "client": "pc", "keyword": keyword}
        if duration_s > 0:
            params["duration"] = int(round(duration_s * 1000))
        s_resp = await http.get("https://lyrics.kugou.com/search", params=params)
        s_resp.raise_for_status()
        cands = (s_resp.json() or {}).get("candidates") or []
        if not cands or not isinstance(cands[0], dict):
            return None
        cand = cands[0]
        d_resp = await http.get(
            "https://lyrics.kugou.com/download",
            params={
                "ver": 1,
                "client": "pc",
                "id": cand.get("id", ""),
                "accesskey": cand.get("accesskey", ""),
                "fmt": "lrc",
                "charset": "utf8",
            },
        )
        d_resp.raise_for_status()
        b64 = str((d_resp.json() or {}).get("content") or "")
        if not b64:
            return None
        raw_lrc = base64.b64decode(b64).decode("utf-8", errors="replace")
        lines = parse_lrc_fn(raw_lrc) if callable(parse_lrc_fn) else []
        return {"provider": "kugou", "lines": lines, "plain": ""} if lines else None
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("KuGou lyrics fetch failed for %r: %s", keyword, exc)
        return None
    finally:
        if owns:
            await http.aclose()


async def lrcred_fetch(
    title: str,
    artist: str,
    duration_s: float = 0.0,
    *,
    base_url: str = "",
    client: httpx.AsyncClient | None = None,
    parse_lrc_fn: Any = None,
) -> dict[str, Any] | None:
    """Fetch synced LRC lyrics from lrc.red."""
    if not title.strip():
        return None
    root_url = (base_url or os.getenv("LRCRED_BASE_URL", "https://lrc.red")).rstrip("/")
    owns = client is None
    http = client or httpx.AsyncClient(timeout=8.0, headers={"User-Agent": _USER_AGENT})
    try:
        params: dict[str, Any] = {"title": title, "artist": artist}
        if duration_s > 0:
            params["duration"] = round(duration_s)
        resp = await http.get(f"{root_url}/api/lyrics", params=params)
        if resp.status_code == 404:
            return None
        resp.raise_for_status()
        ctype = resp.headers.get("content-type", "").lower()
        if "json" in ctype:
            body = resp.json() or {}
            raw_lrc = str(body.get("lrc") or body.get("syncedLyrics") or "")
            plain = str(body.get("plain") or body.get("plainLyrics") or "")
        else:
            raw_lrc = resp.text
            plain = ""
        lines = parse_lrc_fn(raw_lrc) if (raw_lrc and callable(parse_lrc_fn)) else []
        if not lines and not plain:
            return None
        return {"provider": "lrcred", "lines": lines, "plain": plain}
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("lrc.red fetch failed for %r: %s", title, exc)
        return None
    finally:
        if owns:
            await http.aclose()
