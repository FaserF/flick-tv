# SPDX-License-Identifier: GPL-3.0-only
"""Zero-account lossless & high-bitrate audio resolvers (Monochrome FLAC, JioSaavn AAC)."""

from __future__ import annotations

import base64
import html
import logging
from dataclasses import dataclass
from typing import Any

import httpx

from . import title_matcher

_LOGGER = logging.getLogger("media_hub.lossless_sources")

MONOCHROME_BASE_URL = "https://tracks.monochrome.st"
SAAVN_BASE_URL = "https://www.jiosaavn.com/api.php"
_SAAVN_DES_KEY = b"38346591"
_USER_AGENT = "SmartHomeLauncher-MediaHub/1.0"


@dataclass(slots=True)
class ResolvedStream:
    tier: str
    provider: str
    stream_url: str
    codec: str
    bitrate_kbps: int
    lossless: bool
    title: str = ""
    artist: str = ""
    duration_sec: float | None = None
    container: str = ""
    manifest_mime: str = ""


def inspect_lossless_manifest(data: Any) -> dict[str, Any]:
    """Inspect Monochrome/DASH/ALAC manifest responses for container & remux metadata."""
    if not isinstance(data, dict):
        return {"stream_url": "", "codec": "flac", "container": "flac", "manifest_mime": "", "needs_remux": False}
    nested = data.get("data") if isinstance(data.get("data"), dict) else data
    manifest_mime = str(nested.get("manifestMimeType") or nested.get("mimeType") or "").strip()
    raw_codec = str(nested.get("codec") or nested.get("audioQuality") or "").strip().lower()
    stream_url = _extract_stream_url(nested)

    is_dash = "dash+xml" in manifest_mime.lower() or stream_url.lower().endswith(".mpd")
    is_alac = "alac" in raw_codec or (stream_url.lower().endswith(".m4a") and "alac" in stream_url.lower())
    codec = "alac" if is_alac else ("flac" if ("flac" in raw_codec or not is_dash) else "flac")
    container = "mpd" if is_dash else ("m4a" if is_alac else "flac")
    return {
        "stream_url": stream_url,
        "codec": codec,
        "container": container,
        "manifest_mime": manifest_mime,
        "needs_remux": is_dash or is_alac,
    }


def decrypt_saavn_url(encrypted_url: str, quality: str = "320") -> str:
    """Decrypt JioSaavn encrypted_media_url (DES-ECB, PKCS#7) and select bitrate suffix."""
    raw = (encrypted_url or "").strip()
    if not raw:
        return ""
    try:
        from cryptography.hazmat.decrepit.ciphers.algorithms import TripleDES
        from cryptography.hazmat.primitives.ciphers import Cipher, modes
        from cryptography.hazmat.primitives.padding import PKCS7

        key24 = _SAAVN_DES_KEY * 3
        cipher = Cipher(TripleDES(key24), modes.ECB())
        decryptor = cipher.decryptor()
        padded = decryptor.update(base64.b64decode(raw)) + decryptor.finalize()
        unpadder = PKCS7(64).unpadder()
        plain = (unpadder.update(padded) + unpadder.finalize()).decode("utf-8", errors="replace")
    except Exception as exc:  # noqa: BLE001
        _LOGGER.debug("Failed to decrypt JioSaavn media URL: %s", exc)
        return ""
    suffix = {"96": "_96.mp4", "160": "_160.mp4", "320": "_320.mp4"}.get(quality, "_320.mp4")
    return plain.replace("_96.mp4", suffix).replace("_160.mp4", suffix).replace("_320.mp4", suffix)


async def resolve_monochrome(
    title: str,
    artist: str,
    duration_sec: float | None = None,
    *,
    base_url: str = MONOCHROME_BASE_URL,
    client: httpx.AsyncClient | None = None,
) -> ResolvedStream | None:
    """Search Monochrome for a matching lossless FLAC stream gated by title_matcher."""
    query = f"{artist} {title}".strip()
    if not query:
        return None
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=8.0, headers={"User-Agent": _USER_AGENT})
    try:
        resp = await http.get(f"{base_url.rstrip('/')}/search/", params={"s": query})
        resp.raise_for_status()
        data = resp.json()
        items = _extract_items(data)
        best: tuple[float, dict[str, Any]] | None = None
        for item in items:
            c_title = str(item.get("title") or "")
            c_artist = _extract_artist(item)
            c_dur = float(item.get("duration") or 0) or None
            verdict = title_matcher.evaluate(title, artist, duration_sec, c_title, c_artist, c_dur)
            if not verdict.accepted:
                continue
            score = verdict.title_score + verdict.artist_score
            if best is None or score > best[0]:
                best = (score, item)
        if not best:
            return None
        track = best[1]
        direct_url = str(track.get("stream_url") or track.get("url") or "").strip()
        tid = str(track.get("id") or "").strip()
        if not direct_url and tid:
            t_resp = await http.get(f"{base_url.rstrip('/')}/track/", params={"id": tid, "quality": "LOSSLESS"})
            t_resp.raise_for_status()
            t_data = t_resp.json()
            direct_url = _extract_stream_url(t_data)
        if not direct_url:
            return None
        return ResolvedStream(
            tier="monochrome_lossless",
            provider="monochrome",
            stream_url=direct_url,
            codec="flac",
            bitrate_kbps=1411,
            lossless=True,
            title=str(track.get("title") or title),
            artist=_extract_artist(track) or artist,
            duration_sec=float(track.get("duration") or 0) or duration_sec,
        )
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("Monochrome lookup failed for %r: %s", query, exc)
        return None
    finally:
        if owns_client:
            await http.aclose()


async def resolve_jiosaavn(
    title: str,
    artist: str,
    duration_sec: float | None = None,
    *,
    quality: str = "320",
    base_url: str = SAAVN_BASE_URL,
    client: httpx.AsyncClient | None = None,
) -> ResolvedStream | None:
    """Search JioSaavn for a matching AAC-LC stream (96/160/320 kbps) gated by title_matcher."""
    query = f"{artist} {title}".strip()
    if not query:
        return None
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=8.0, headers={"User-Agent": _USER_AGENT})
    try:
        resp = await http.get(
            base_url,
            params={
                "__call": "search.getResults",
                "_format": "json",
                "_marker": "0",
                "api_version": "4",
                "ctx": "web6dot0",
                "q": query,
                "n": "10",
            },
        )
        resp.raise_for_status()
        data = resp.json()
        items = data.get("results") if isinstance(data, dict) else []
        if not isinstance(items, list):
            return None
        best: tuple[float, dict[str, Any], str] | None = None
        for item in items:
            if not isinstance(item, dict):
                continue
            more = item.get("more_info") if isinstance(item.get("more_info"), dict) else {}
            c_title = html.unescape(str(item.get("title") or item.get("song") or ""))
            c_artist = html.unescape(str(more.get("singers") or item.get("subtitle") or item.get("primary_artists") or ""))
            c_dur_raw = more.get("duration") or item.get("duration") or 0
            try:
                c_dur = float(c_dur_raw) if float(c_dur_raw) > 0 else None
            except (TypeError, ValueError):
                c_dur = None
            verdict = title_matcher.evaluate(title, artist, duration_sec, c_title, c_artist, c_dur)
            if not verdict.accepted:
                continue
            enc = str(more.get("encrypted_media_url") or item.get("encrypted_media_url") or "")
            url = decrypt_saavn_url(enc, quality=quality) if enc else str(item.get("media_url") or "")
            if not url:
                continue
            score = verdict.title_score + verdict.artist_score
            if best is None or score > best[0]:
                best = (score, item, url)
        if not best:
            return None
        chosen, stream_url = best[1], best[2]
        more = chosen.get("more_info") if isinstance(chosen.get("more_info"), dict) else {}
        kbps = int(quality) if quality.isdigit() else 320
        return ResolvedStream(
            tier="jiosaavn_aac",
            provider="jiosaavn",
            stream_url=stream_url,
            codec="aac",
            bitrate_kbps=kbps,
            lossless=False,
            title=html.unescape(str(chosen.get("title") or title)),
            artist=html.unescape(str(more.get("singers") or artist)),
            duration_sec=float(more.get("duration") or 0) or duration_sec,
        )
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("JioSaavn lookup failed for %r: %s", query, exc)
        return None
    finally:
        if owns_client:
            await http.aclose()


def _extract_items(data: Any) -> list[dict[str, Any]]:
    if isinstance(data, list):
        return [x for x in data if isinstance(x, dict)]
    if isinstance(data, dict):
        for key in ("data", "items", "tracks", "results"):
            val = data.get(key)
            if isinstance(val, list):
                return [x for x in val if isinstance(x, dict)]
            if isinstance(val, dict) and isinstance(val.get("items"), list):
                return [x for x in val["items"] if isinstance(x, dict)]
    return []


def _extract_artist(item: dict[str, Any]) -> str:
    artist = item.get("artist")
    if isinstance(artist, dict):
        return str(artist.get("name") or "")
    if isinstance(artist, str):
        return artist
    artists = item.get("artists")
    if isinstance(artists, list):
        names = [str(a.get("name") if isinstance(a, dict) else a) for a in artists]
        return ", ".join(n for n in names if n)
    return ""


def _extract_stream_url(data: Any) -> str:
    if isinstance(data, dict):
        for key in ("url", "stream_url", "OriginalTrackUrl"):
            val = data.get(key)
            if isinstance(val, str) and val.startswith("http"):
                return val
        nested = data.get("data")
        if isinstance(nested, dict):
            return _extract_stream_url(nested)
        if isinstance(data.get("manifest"), str):
            try:
                import json

                dec = base64.b64decode(data["manifest"]).decode("utf-8", errors="ignore")
                parsed = json.loads(dec)
                urls = parsed.get("urls") if isinstance(parsed, dict) else None
                if isinstance(urls, list) and urls and isinstance(urls[0], str):
                    return urls[0]
            except (ValueError, TypeError):
                return ""
    return ""
