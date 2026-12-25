# SPDX-License-Identifier: GPL-3.0-only
"""Live lyrics fetchers (LRCLIB, NetEase, LyricsPlus, BetterLyrics, PaxSenix TTML, KuGou, lrc.red) & parsers."""

from __future__ import annotations

import json
import logging
import os
import re
from typing import Any

import httpx

from .lyrics_providers import (
    betterlyrics_fetch as _betterlyrics_fetch,
    detect_duet_lane,
    kugou_fetch as _kugou_fetch,
    lrcred_fetch as _lrcred_fetch,
    lyricsplus_fetch,
    parse_ruby_annotations,
    parse_ttml,
    paxsenix_ttml_fetch,
)
from .lyrics_romanize import romanize

_LOGGER = logging.getLogger("media_hub.lyrics_sources")
_USER_AGENT = "SmartHomeLauncher-MediaHub/1.0"
_LINE_TAG_RE = re.compile(r"\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]")
_WORD_TAG_RE = re.compile(r"<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>([^<]*)")
_YRC_LINE_RE = re.compile(r"^\[(\d+),(\d+)](.+)$")
_YRC_WORD_RE = re.compile(r"\((\d+),(\d+),\d+\)([^(]*)")


def _to_ms(min_s: str, sec_s: str, frac_s: str | None) -> int:
    total = int(min_s) * 60_000 + int(sec_s) * 1_000
    if not frac_s:
        return total
    if len(frac_s) == 1:
        return total + int(frac_s) * 100
    if len(frac_s) == 2:
        return total + int(frac_s) * 10
    return total + int(frac_s[:3])


def interpolate_words(text: str, start_ms: int, end_ms: int) -> list[dict[str, Any]]:
    tokens = [t for t in text.strip().split() if t]
    if not tokens:
        return []
    total_ms = max(len(tokens) * 50, end_ms - start_ms)
    total_chars = max(1, sum(len(t) for t in tokens))
    cursor = start_ms
    out: list[dict[str, Any]] = []
    for idx, token in enumerate(tokens):
        share = max(40, int((len(token) / total_chars) * total_ms))
        w_end = max(cursor + 40, end_ms) if idx == len(tokens) - 1 else min(end_ms, cursor + share)
        out.append({"text": token, "start_ms": cursor, "end_ms": w_end})
        cursor = w_end
    return out


def parse_lrc(raw: str, offset_ms: int = 0) -> list[dict[str, Any]]:
    shift = max(-10_000, min(10_000, int(offset_ms)))
    entries: list[tuple[int, str, list[dict[str, Any]]]] = []
    for raw_line in (raw or "").splitlines():
        line = raw_line.strip()
        if not line:
            continue
        tags = list(_LINE_TAG_RE.finditer(line))
        if not tags:
            continue
        body = _LINE_TAG_RE.sub("", line).strip()
        w_matches = list(_WORD_TAG_RE.finditer(body))
        words: list[dict[str, Any]] = []
        if w_matches:
            for idx, wm in enumerate(w_matches):
                w_start = max(0, _to_ms(wm.group(1), wm.group(2), wm.group(3)) + shift)
                w_end = (
                    max(w_start + 80, _to_ms(w_matches[idx + 1].group(1), w_matches[idx + 1].group(2), w_matches[idx + 1].group(3)) + shift)
                    if idx + 1 < len(w_matches)
                    else w_start + 350
                )
                w_txt = wm.group(4).strip()
                if w_txt:
                    words.append({"text": w_txt, "start_ms": w_start, "end_ms": w_end})
        clean = " ".join(w["text"] for w in words) if words else body
        if not clean:
            continue
        for tag in tags:
            ts = max(0, _to_ms(tag.group(1), tag.group(2), tag.group(3)) + shift)
            entries.append((ts, clean, words))
    entries.sort(key=lambda e: e[0])
    out: list[dict[str, Any]] = []
    for idx, (start, text, words) in enumerate(entries):
        end = max(start + 400, entries[idx + 1][0]) if idx + 1 < len(entries) else start + 4_000
        clean_ruby_text, ruby_entries = parse_ruby_annotations(text)
        lane, display_text = detect_duet_lane(clean_ruby_text)
        final_words = words if words else interpolate_words(display_text, start, end)
        out.append(
            {
                "start_ms": start,
                "end_ms": end,
                "original": display_text,
                "romanization": romanize(display_text),
                "translation": "",
                "lane": lane,
                "ruby": ruby_entries,
                "syllables": final_words,
            }
        )
    return out


def parse_yrc(raw: str, offset_ms: int = 0) -> list[dict[str, Any]]:
    shift = max(-10_000, min(10_000, int(offset_ms)))
    out: list[dict[str, Any]] = []
    for raw_line in (raw or "").splitlines():
        m = _YRC_LINE_RE.match(raw_line.strip())
        if not m:
            continue
        start = max(0, int(m.group(1)) + shift)
        dur = max(100, int(m.group(2)))
        words: list[dict[str, Any]] = []
        for wm in _YRC_WORD_RE.finditer(m.group(3)):
            ws = max(0, int(wm.group(1)) + shift)
            wd = max(40, int(wm.group(2)))
            txt = wm.group(3)
            if txt.strip():
                words.append({"text": txt, "start_ms": ws, "end_ms": ws + wd})
        text = "".join(w["text"] for w in words).strip()
        if text:
            clean_ruby_text, ruby_entries = parse_ruby_annotations(text)
            lane, display_text = detect_duet_lane(clean_ruby_text)
            out.append(
                {
                    "start_ms": start,
                    "end_ms": start + dur,
                    "original": display_text,
                    "romanization": romanize(display_text),
                    "translation": "",
                    "lane": lane,
                    "ruby": ruby_entries,
                    "syllables": words,
                }
            )
    out.sort(key=lambda x: x["start_ms"])
    return out


def export_lrc(lines: list[dict[str, Any]], *, title: str = "", artist: str = "", offset_ms: int = 0) -> str:
    parts: list[str] = []
    if title:
        parts.append(f"[ti:{title}]")
    if artist:
        parts.append(f"[ar:{artist}]")
    if offset_ms:
        parts.append(f"[offset:{max(-10_000, min(10_000, int(offset_ms)))}]")
    for ln in lines:
        txt = str(ln.get("original") or ln.get("text") or "").strip()
        if not txt:
            continue
        ts = max(0, int(ln.get("start_ms") or 0))
        mins = ts // 60_000
        secs = (ts % 60_000) // 1_000
        cs = (ts % 1_000) // 10
        parts.append(f"[{mins:02d}:{secs:02d}.{cs:02d}]{txt}")
    return "\n".join(parts) + ("\n" if parts else "")


async def lrclib_fetch(title: str, artist: str, duration_s: float = 0.0, *, client: httpx.AsyncClient | None = None) -> dict[str, Any] | None:
    if not title.strip():
        return None
    owns = client is None
    http = client or httpx.AsyncClient(timeout=8.0, headers={"User-Agent": _USER_AGENT})
    try:
        params: dict[str, Any] = {"track_name": title, "artist_name": artist}
        if duration_s > 0:
            params["duration"] = round(duration_s)
        resp = await http.get("https://lrclib.net/api/get", params=params)
        if resp.status_code == 404:
            return None
        resp.raise_for_status()
        data = resp.json()
        synced = str(data.get("syncedLyrics") or "")
        plain = str(data.get("plainLyrics") or "")
        lines = parse_lrc(synced) if synced else []
        if not lines and not plain:
            return None
        return {"provider": "lrclib", "lines": lines, "plain": plain}
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("LRCLIB fetch failed for %r: %s", title, exc)
        return None
    finally:
        if owns:
            await http.aclose()


async def lrclib_search(query: str, *, client: httpx.AsyncClient | None = None) -> list[dict[str, Any]]:
    if not query.strip():
        return []
    owns = client is None
    http = client or httpx.AsyncClient(timeout=8.0, headers={"User-Agent": _USER_AGENT})
    try:
        resp = await http.get("https://lrclib.net/api/search", params={"q": query})
        resp.raise_for_status()
        items = resp.json()
        if not isinstance(items, list):
            return []
        return [
            {
                "id": it.get("id"),
                "title": str(it.get("trackName") or ""),
                "artist": str(it.get("artistName") or ""),
                "album": str(it.get("albumName") or ""),
                "duration_s": it.get("duration") or 0,
                "has_synced": bool(it.get("syncedLyrics")),
                "synced_lyrics": str(it.get("syncedLyrics") or ""),
                "plain_lyrics": str(it.get("plainLyrics") or ""),
            }
            for it in items[:20]
            if isinstance(it, dict)
        ]
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("LRCLIB search failed for %r: %s", query, exc)
        return []
    finally:
        if owns:
            await http.aclose()


async def netease_fetch(title: str, artist: str, *, client: httpx.AsyncClient | None = None) -> dict[str, Any] | None:
    query = f"{artist} {title}".strip()
    if not query:
        return None
    owns = client is None
    http = client or httpx.AsyncClient(timeout=8.0, headers={"User-Agent": _USER_AGENT})
    try:
        s_resp = await http.get(
            "https://music.163.com/api/search/get/web",
            params={"s": query, "type": 1, "limit": 5},
        )
        s_resp.raise_for_status()
        songs = ((s_resp.json() or {}).get("result") or {}).get("songs") or []
        if not songs:
            return None
        song_id = songs[0].get("id")
        if not song_id:
            return None
        l_resp = await http.get(
            "https://music.163.com/api/song/lyric",
            params={"id": song_id, "lv": 1, "yv": 1, "tv": -1},
        )
        l_resp.raise_for_status()
        l_data = l_resp.json() or {}
        yrc_raw = str((l_data.get("yrc") or {}).get("lyric") or "")
        lrc_raw = str((l_data.get("lrc") or {}).get("lyric") or "")
        lines = parse_yrc(yrc_raw) if yrc_raw else (parse_lrc(lrc_raw) if lrc_raw else [])
        if not lines:
            return None
        return {"provider": "netease", "lines": lines, "plain": ""}
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("NetEase lyrics failed for %r: %s", query, exc)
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
) -> dict[str, Any] | None:
    return await _betterlyrics_fetch(title, artist, duration_s, base_url=base_url, client=client, parse_lrc_fn=parse_lrc)


async def kugou_fetch(
    title: str,
    artist: str,
    duration_s: float = 0.0,
    *,
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any] | None:
    return await _kugou_fetch(title, artist, duration_s, client=client, parse_lrc_fn=parse_lrc)


async def lrcred_fetch(
    title: str,
    artist: str,
    duration_s: float = 0.0,
    *,
    base_url: str = "",
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any] | None:
    return await _lrcred_fetch(title, artist, duration_s, base_url=base_url, client=client, parse_lrc_fn=parse_lrc)


async def translate_lyrics_batch(
    lines: list[str] | list[dict[str, Any]],
    target_lang: str,
    *,
    source_lang: str = "auto",
    omniroute_url: str = "",
    api_key: str = "",
    model: str = "auto/fast",
    libretranslate_url: str = "",
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any]:
    """Translate a whole-song batch of lyric lines via OmniRoute or LibreTranslate with graceful fallback."""
    clean_lines = [
        str(line.get("original") or line.get("text") or "") if isinstance(line, dict) else str(line)
        for line in lines
    ]
    lang = target_lang.strip() or "en"
    base_url = (omniroute_url or os.getenv("OMNIROUTE_URL", "")).strip().rstrip("/")
    eff_key = (api_key or os.getenv("OMNIROUTE_API_KEY", "")).strip()
    lt_url = (libretranslate_url or os.getenv("LIBRETRANSLATE_URL", "")).strip().rstrip("/")

    if not clean_lines or (not base_url and not lt_url):
        return {
            "ok": True,
            "translated": False,
            "fallback": True,
            "target_lang": lang,
            "lines": clean_lines,
            "provider": "none",
        }

    owns = client is None
    http = client or httpx.AsyncClient(timeout=15.0)
    try:
        if base_url:
            prompt = (
                f"Translate each lyric line into {lang}. "
                f"Return strictly a JSON array of exactly {len(clean_lines)} translated strings, preserving order.\n"
                + json.dumps(clean_lines, ensure_ascii=False)
            )
            endpoint = base_url if base_url.endswith("/chat/completions") else f"{base_url}/chat/completions"
            headers = {"Content-Type": "application/json"}
            if eff_key:
                headers["Authorization"] = f"Bearer {eff_key}"
            try:
                resp = await http.post(
                    endpoint,
                    headers=headers,
                    json={
                        "model": model or "auto/fast",
                        "temperature": 0.1,
                        "messages": [{"role": "user", "content": prompt}],
                    },
                )
                resp.raise_for_status()
                data = resp.json()
                raw_content = str((((data or {}).get("choices") or [{}])[0].get("message") or {}).get("content") or "").strip()
                if raw_content.startswith("```"):
                    raw_content = raw_content.strip("`").lstrip("json").strip()
                parsed = json.loads(raw_content)
                if isinstance(parsed, list) and len(parsed) == len(clean_lines):
                    return {
                        "ok": True,
                        "translated": True,
                        "fallback": False,
                        "target_lang": lang,
                        "lines": [str(item) for item in parsed],
                        "provider": "omniroute",
                    }
            except (httpx.HTTPError, ValueError, KeyError, IndexError, TypeError) as exc:
                _LOGGER.debug("OmniRoute lyrics translation failed for lang=%s: %s", lang, exc)

        if lt_url:
            lt_endpoint = lt_url if lt_url.endswith("/translate") else f"{lt_url}/translate"
            try:
                resp = await http.post(
                    lt_endpoint,
                    json={"q": clean_lines, "source": source_lang or "auto", "target": lang, "format": "text"},
                )
                resp.raise_for_status()
                body = resp.json() or {}
                translated = body.get("translatedText")
                if isinstance(translated, list) and len(translated) == len(clean_lines):
                    return {
                        "ok": True,
                        "translated": True,
                        "fallback": False,
                        "target_lang": lang,
                        "lines": [str(item) for item in translated],
                        "provider": "libretranslate",
                    }
                if isinstance(translated, str) and len(clean_lines) == 1:
                    return {
                        "ok": True,
                        "translated": True,
                        "fallback": False,
                        "target_lang": lang,
                        "lines": [translated],
                        "provider": "libretranslate",
                    }
            except (httpx.HTTPError, ValueError, TypeError) as exc:
                _LOGGER.debug("LibreTranslate lyrics fallback for lang=%s: %s", lang, exc)
    finally:
        if owns:
            await http.aclose()

    return {
        "ok": True,
        "translated": False,
        "fallback": True,
        "target_lang": lang,
        "lines": clean_lines,
        "provider": "fallback",
    }


__all__ = [
    "betterlyrics_fetch",
    "detect_duet_lane",
    "export_lrc",
    "interpolate_words",
    "kugou_fetch",
    "lrclib_fetch",
    "lrclib_search",
    "lrcred_fetch",
    "lyricsplus_fetch",
    "netease_fetch",
    "parse_lrc",
    "parse_ruby_annotations",
    "parse_ttml",
    "parse_yrc",
    "paxsenix_ttml_fetch",
    "translate_lyrics_batch",
]
