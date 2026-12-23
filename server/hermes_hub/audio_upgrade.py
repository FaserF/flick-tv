"""Automatic JA-only audio detection & Dual/EN audio upgrade grabber for Sonarr imports."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import re
import time
from pathlib import Path
from typing import Any

import aiohttp

from .telegram_notify import send_telegram

log = logging.getLogger("jarvis-hub.audio_upgrade")
TOPIC_MEDIA = int(os.environ.get("TELEGRAM_TOPIC_MEDIA", "305747"))

SONARR_INTERNAL_URL = os.environ.get("SONARR_INTERNAL_URL", "http://sonarr:8989").rstrip("/")
SONARR_API_KEY = os.environ.get("SONARR_API_KEY", "").strip()
HUB_DATA_DIR = Path(os.environ.get("HUB_DATA_DIR", "/data"))
QUEUE_PATH = HUB_DATA_DIR / "ja_audio_upgrade_queue.json"

JA_LANGS = {"jpn", "ja", "jap", "japanese"}
DUAL_RE = re.compile(r"\b(dual[-_. ]?audio|multi[-_. ]?audio|ja\+en|jpn\+eng|eng\+jpn)\b", re.I)
ENG_RE = re.compile(r"\b(english[-_. ]?dub|eng[-_. ]?dub|dubbed|english|eng|dub)\b", re.I)
SUB_ONLY_RE = re.compile(r"\b(english[-_. ]?sub|eng[-_. ]?sub|engsub|subbed)\b", re.I)
AV1_RE = re.compile(r"\bav1\b", re.I)
GERMAN_ONLY_RE = re.compile(r"\b(german|deutsch|ger)\b", re.I)

_RECENT_COOLDOWN_SEC = 12 * 3600
_RECENT_HANDLED: dict[tuple[str, int, int], float] = {}
_BG_TASKS: set[asyncio.Task[Any]] = set()


def parse_audio_languages(raw: Any) -> set[str]:
    """Normalize Sonarr mediaInfo.audioLanguages (list or delimited string) to lowercase tokens."""
    if not raw:
        return set()
    if isinstance(raw, list):
        tokens = [str(x).strip().lower() for x in raw if str(x).strip()]
    else:
        tokens = [t.strip().lower() for t in re.split(r"[,/|;]+", str(raw)) if t.strip()]
    return {t for t in tokens if t and t != "und"}


def is_ja_only_media_info(media_info: dict[str, Any] | None) -> bool:
    """Return True if Sonarr mediaInfo reports strictly Japanese audio track(s)."""
    if not isinstance(media_info, dict):
        return False
    langs = parse_audio_languages(media_info.get("audioLanguages"))
    return bool(langs) and langs.issubset(JA_LANGS)


def score_sonarr_release(rel: dict[str, Any]) -> tuple[int, str]:
    """Score a Sonarr /api/v3/release candidate for Dual Audio (JA+EN) or EN replacement."""
    if str(rel.get("protocol") or "").lower() != "usenet":
        return -1, ""
    if rel.get("rejected"):
        return -1, ""
    title = str(rel.get("title") or "")
    if not title or not rel.get("guid") or not rel.get("indexerId"):
        return -1, ""

    rel_langs = {str(lang.get("name") or "").lower() for lang in (rel.get("languages") or []) if isinstance(lang, dict)}
    has_en_lang = "english" in rel_langs
    has_ja_lang = "japanese" in rel_langs

    if (has_en_lang and has_ja_lang) or (
        DUAL_RE.search(title) and not (GERMAN_ONLY_RE.search(title) and not ENG_RE.search(title))
    ):
        score = 1000
        tier = "dual"
    elif (has_en_lang or ENG_RE.search(title)) and not SUB_ONLY_RE.search(title) and not GERMAN_ONLY_RE.search(title):
        score = 500
        tier = "eng"
    else:
        return -1, ""

    if AV1_RE.search(title):
        score -= 200
    if "1080" in title:
        score += 50
    elif "720" in title:
        score += 20
    return score, tier


def _enqueue_for_host_worker(entry: dict[str, Any]) -> bool:
    """Append a JA-only episode to the host-mounted queue for Prowlarr/audio-mux fallback."""
    try:
        QUEUE_PATH.parent.mkdir(parents=True, exist_ok=True)
        existing: list[dict[str, Any]] = []
        if QUEUE_PATH.exists():
            raw = json.loads(QUEUE_PATH.read_text(encoding="utf-8"))
            if isinstance(raw, list):
                existing = raw
        key = (entry.get("series"), entry.get("season"), entry.get("episode"))
        if any((x.get("series"), x.get("season"), x.get("episode")) == key for x in existing):
            return False
        existing.append(entry)
        tmp = QUEUE_PATH.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(existing, indent=2), encoding="utf-8")
        os.replace(tmp, QUEUE_PATH)
        return True
    except Exception as exc:
        log.warning("Failed to write JA audio upgrade queue: %s", exc)
        return False


async def _grab_dual_via_sonarr(session: aiohttp.ClientSession, ep_id: int) -> str | None:
    """Query Sonarr interactive search for episodeId and grab the best 1080p Dual Audio Usenet release."""
    if not SONARR_API_KEY or ep_id <= 0:
        return None
    headers = {"X-Api-Key": SONARR_API_KEY}
    try:
        async with session.get(
            f"{SONARR_INTERNAL_URL}/api/v3/release",
            params={"episodeId": str(ep_id)},
            headers=headers,
            timeout=aiohttp.ClientTimeout(total=45),
        ) as resp:
            if resp.status != 200:
                log.warning("Sonarr release lookup HTTP %s for ep %s", resp.status, ep_id)
                return None
            releases = await resp.json()
    except Exception as exc:
        log.warning("Sonarr release lookup failed for ep %s: %s", ep_id, exc)
        return None

    best: tuple[int, int, dict[str, Any]] | None = None
    for rel in releases if isinstance(releases, list) else []:
        sc, tier = score_sonarr_release(rel)
        if tier == "dual" and "1080" in str(rel.get("title") or "") and sc > 0:
            cand = (sc, int(rel.get("size") or 0), rel)
            if best is None or (cand[0], cand[1]) > (best[0], best[1]):
                best = cand

    if not best:
        return None

    chosen = best[2]
    try:
        async with session.post(
            f"{SONARR_INTERNAL_URL}/api/v3/release",
            headers={**headers, "Content-Type": "application/json"},
            json={"guid": chosen["guid"], "indexerId": chosen["indexerId"]},
            timeout=aiohttp.ClientTimeout(total=20),
        ) as resp:
            if resp.status in (200, 201):
                return str(chosen.get("title") or "")
            log.warning("Sonarr release grab HTTP %s for %s", resp.status, chosen.get("title"))
    except Exception as exc:
        log.warning("Sonarr release grab failed: %s", exc)
    return None


def extract_ja_only_episodes(payload: dict[str, Any]) -> list[dict[str, Any]]:
    """Extract JA-only imported episode records from a Sonarr Download/Import/Upgrade payload."""
    event_type = str(payload.get("eventType") or "")
    if event_type not in ("Download", "Import", "Upgrade"):
        return []

    series_title = str((payload.get("series") or {}).get("title") or "").strip()
    if not series_title:
        return []

    ep_files: list[dict[str, Any]] = []
    if isinstance(payload.get("episodeFile"), dict):
        ep_files.append(payload["episodeFile"])
    for ef in payload.get("episodeFiles") or []:
        if isinstance(ef, dict):
            ep_files.append(ef)

    ja_files = [ef for ef in ep_files if is_ja_only_media_info(ef.get("mediaInfo"))]
    if not ja_files:
        return []

    episodes = [e for e in (payload.get("episodes") or []) if isinstance(e, dict)]
    sample_path = str(ja_files[0].get("path") or "")
    out: list[dict[str, Any]] = []
    for ep in episodes:
        sn = ep.get("seasonNumber")
        en = ep.get("episodeNumber")
        if sn is None or en is None or int(sn) <= 0:
            continue
        out.append(
            {
                "series": series_title,
                "season": int(sn),
                "episode": int(en),
                "episode_id": int(ep.get("id") or 0),
                "path": sample_path,
                "queued_at": int(time.time()),
            }
        )
    return out


async def handle_ja_only_import(payload: dict[str, Any]) -> dict[str, int]:
    """Auto-grab 1080p Dual Audio via Sonarr or queue for Prowlarr/audio-mux on JA-only imports."""
    candidates = extract_ja_only_episodes(payload)
    if not candidates:
        return {"detected": 0, "grabbed": 0, "queued_mux": 0}

    now = time.time()
    fresh: list[dict[str, Any]] = []
    for c in candidates:
        key = (c["series"], c["season"], c["episode"])
        if now - _RECENT_HANDLED.get(key, 0.0) < _RECENT_COOLDOWN_SEC:
            continue
        _RECENT_HANDLED[key] = now
        fresh.append(c)

    if not fresh:
        return {"detected": len(candidates), "grabbed": 0, "queued_mux": 0}

    grabbed_titles: list[str] = []
    queued_mux = 0
    async with aiohttp.ClientSession() as session:
        for item in fresh:
            grabbed = await _grab_dual_via_sonarr(session, item["episode_id"])
            if grabbed:
                grabbed_titles.append(f"{item['series']} S{item['season']:02d}E{item['episode']:02d}")
            elif _enqueue_for_host_worker(item):
                queued_mux += 1

    if grabbed_titles or queued_mux:
        lines = ["🔊 <b>Auto JA-Only Audio Upgrade</b>"]
        if grabbed_titles:
            lines.append(f"<b>Dual 1080p Grabbed:</b> {', '.join(grabbed_titles[:5])}")
        if queued_mux:
            lines.append(f"<b>Queued for Prowlarr/Audio-Mux:</b> {queued_mux} Episode(n)")
        try:
            send_telegram("\n".join(lines), thread_id=TOPIC_MEDIA)
        except Exception as exc:
            log.warning("Telegram audio-upgrade alert failed: %s", exc)

    return {"detected": len(fresh), "grabbed": len(grabbed_titles), "queued_mux": queued_mux}


def schedule_ja_only_check(payload: dict[str, Any]) -> bool:
    """Schedule non-blocking JA-only audio upgrade check if payload contains JA-only episode(s)."""
    if not extract_ja_only_episodes(payload):
        return False
    task = asyncio.create_task(handle_ja_only_import(payload))
    _BG_TASKS.add(task)
    task.add_done_callback(_BG_TASKS.discard)
    return True
