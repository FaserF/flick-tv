# SPDX-License-Identifier: GPL-3.0-only
"""Configurable async stream resolution waterfall for media-hub (WS3 + PixelMusic parity)."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Literal

from .lossless_sources import resolve_jiosaavn, resolve_monochrome

SourceTier = Literal[
    "offline_cache",
    "local_library",
    "monochrome_lossless",
    "lossless_relay",
    "mediahub_extension",
    "jiosaavn_aac",
    "ytm_fallback",
]

DEFAULT_WATERFALL_ORDER: tuple[SourceTier, ...] = (
    "offline_cache",
    "local_library",
    "monochrome_lossless",
    "lossless_relay",
    "mediahub_extension",
    "jiosaavn_aac",
    "ytm_fallback",
)


@dataclass(slots=True)
class SourceCandidate:
    tier: SourceTier
    provider: str
    stream_url: str
    codec: str = "opus"
    bitrate_kbps: int = 160
    lossless: bool = False


def resolve_stream_waterfall(
    candidates: list[SourceCandidate],
    *,
    prefer_lossless: bool = True,
    order: tuple[SourceTier, ...] = DEFAULT_WATERFALL_ORDER,
) -> SourceCandidate | None:
    """Select the highest-priority stream candidate matching the configured waterfall."""
    usable = [c for c in candidates if c.stream_url.strip()]
    if not usable:
        return None
    rank = {tier: idx for idx, tier in enumerate(order)}

    def _sort_key(c: SourceCandidate) -> tuple[int, int, int]:
        tier_rank = rank.get(c.tier, len(order))
        lossless_bonus = 0 if (prefer_lossless and c.lossless) else 1
        return (tier_rank, lossless_bonus, -c.bitrate_kbps)

    usable.sort(key=_sort_key)
    return usable[0]


async def resolve_waterfall_async(
    track: dict[str, object],
    *,
    extension_candidate: SourceCandidate | None = None,
    monochrome_enabled: bool = True,
    jiosaavn_enabled: bool = True,
    prefer_lossless: bool = True,
    saavn_quality: str = "320",
) -> SourceCandidate | None:
    """Resolve best playable stream across Monochrome (lossless FLAC), extensions, and JioSaavn."""
    title = str(track.get("title") or "").strip()
    artist = str(track.get("artist") or "").strip()
    raw_dur = track.get("duration_s") or track.get("duration") or 0
    try:
        duration_sec = float(raw_dur) if float(raw_dur) > 0 else None
    except (TypeError, ValueError):
        duration_sec = None

    candidates: list[SourceCandidate] = []
    if extension_candidate and extension_candidate.stream_url.strip():
        candidates.append(extension_candidate)

    if monochrome_enabled and prefer_lossless and title:
        mono = await resolve_monochrome(title, artist, duration_sec)
        if mono:
            candidates.append(
                SourceCandidate(
                    tier="monochrome_lossless",
                    provider=mono.provider,
                    stream_url=mono.stream_url,
                    codec=mono.codec,
                    bitrate_kbps=mono.bitrate_kbps,
                    lossless=mono.lossless,
                )
            )

    chosen = resolve_stream_waterfall(candidates, prefer_lossless=prefer_lossless)
    if chosen and chosen.tier == "monochrome_lossless":
        return chosen

    if jiosaavn_enabled and title and (not chosen or not chosen.lossless):
        saavn = await resolve_jiosaavn(title, artist, duration_sec, quality=saavn_quality)
        if saavn:
            candidates.append(
                SourceCandidate(
                    tier="jiosaavn_aac",
                    provider=saavn.provider,
                    stream_url=saavn.stream_url,
                    codec=saavn.codec,
                    bitrate_kbps=saavn.bitrate_kbps,
                    lossless=False,
                )
            )

    return resolve_stream_waterfall(candidates, prefer_lossless=prefer_lossless)
