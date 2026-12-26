"""Persistent Hub updater settings, background check scheduler, and changelog aggregator."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
from pathlib import Path
from typing import Any

from aiohttp import ClientError

from .updates import _fetch_releases, _is_newer_version

log = logging.getLogger("hub.update_scheduler")

ALLOWED_CHANNELS = ("stable", "beta", "dev")
ALLOWED_INTERVAL_HOURS = (0, 4, 6, 12, 24)
ALLOWED_POLICIES = ("check_notify", "background_download", "auto_install")
ALLOWED_NOTIFY_MODES = ("os_and_badge", "in_app_only", "silent")

DEFAULT_SETTINGS: dict[str, Any] = {
    "channel": "stable",
    "check_interval_hours": 24,
    "auto_update_policy": "check_notify",
    "silent_install": True,
    "notify_mode": "os_and_badge",
    "defer_during_playback": True,
    "custom_repo": "",
    "skipped_version": "",
    "snoozed_until": 0,
}

_SCHEDULER_TASK: asyncio.Task[None] | None = None
_SETTINGS_PATH_OVERRIDE: Path | None = None


def set_settings_path_override(path: Path | None) -> None:
    """Allow tests to isolate settings persistence."""
    global _SETTINGS_PATH_OVERRIDE
    _SETTINGS_PATH_OVERRIDE = path


def _settings_path() -> Path:
    if _SETTINGS_PATH_OVERRIDE is not None:
        return _SETTINGS_PATH_OVERRIDE
    data_dir = os.getenv("HUB_DATA_DIR", "").strip()
    if data_dir:
        return Path(data_dir) / "update_settings.json"
    return Path(os.path.dirname(os.path.dirname(__file__))) / "data" / "update_settings.json"


def _normalize_channel(value: Any) -> str:
    raw = str(value or "stable").strip().lower()
    if raw in ("beta", "rc", "prerelease"):
        return "beta"
    if raw in ("dev", "nightly", "alpha"):
        return "dev"
    return "stable"


def _normalize_interval(value: Any, fallback: int = 24) -> int:
    try:
        hrs = int(value)
    except (TypeError, ValueError):
        return fallback
    return hrs if hrs in ALLOWED_INTERVAL_HOURS else fallback


def get_update_settings() -> dict[str, Any]:
    path = _settings_path()
    data = dict(DEFAULT_SETTINGS)
    if path.is_file():
        try:
            loaded = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                data.update({k: v for k, v in loaded.items() if k in DEFAULT_SETTINGS})
        except (OSError, ValueError) as exc:
            log.warning("Failed reading update settings from %s: %s", path, exc)
    data["channel"] = _normalize_channel(data.get("channel"))
    data["check_interval_hours"] = _normalize_interval(data.get("check_interval_hours"), 24)
    if data.get("auto_update_policy") not in ALLOWED_POLICIES:
        data["auto_update_policy"] = "check_notify"
    if data.get("notify_mode") not in ALLOWED_NOTIFY_MODES:
        data["notify_mode"] = "os_and_badge"
    data["silent_install"] = bool(data.get("silent_install", True))
    data["defer_during_playback"] = bool(data.get("defer_during_playback", True))
    data["custom_repo"] = str(data.get("custom_repo") or "").strip()
    data["skipped_version"] = str(data.get("skipped_version") or "").strip()
    try:
        data["snoozed_until"] = int(data.get("snoozed_until") or 0)
    except (TypeError, ValueError):
        data["snoozed_until"] = 0
    return data


def update_settings(patch: dict[str, Any]) -> dict[str, Any]:
    """Persist updater settings; switching channel to `dev` auto-sets interval to `4h`."""
    current = get_update_settings()
    prev_channel = current["channel"]
    if "channel" in patch:
        next_channel = _normalize_channel(patch["channel"])
        current["channel"] = next_channel
        if next_channel == "dev" and prev_channel != "dev" and "check_interval_hours" not in patch:
            current["check_interval_hours"] = 4
    if "check_interval_hours" in patch:
        current["check_interval_hours"] = _normalize_interval(
            patch["check_interval_hours"],
            current["check_interval_hours"],
        )
    if "auto_update_policy" in patch and str(patch["auto_update_policy"]) in ALLOWED_POLICIES:
        current["auto_update_policy"] = str(patch["auto_update_policy"])
    if "notify_mode" in patch and str(patch["notify_mode"]) in ALLOWED_NOTIFY_MODES:
        current["notify_mode"] = str(patch["notify_mode"])
    if "silent_install" in patch:
        current["silent_install"] = bool(patch["silent_install"])
    if "defer_during_playback" in patch:
        current["defer_during_playback"] = bool(patch["defer_during_playback"])
    if "custom_repo" in patch:
        current["custom_repo"] = str(patch["custom_repo"] or "").strip()
    if "skipped_version" in patch:
        current["skipped_version"] = str(patch["skipped_version"] or "").strip().lstrip("vV")
    if "snoozed_until" in patch:
        try:
            current["snoozed_until"] = int(patch["snoozed_until"] or 0)
        except (TypeError, ValueError):
            current["snoozed_until"] = 0

    path = _settings_path()
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(current, indent=2, sort_keys=True), encoding="utf-8")
    except OSError as exc:
        log.warning("Failed persisting update settings to %s: %s", path, exc)
    return current


def matches_channel(tag: str, prerelease: bool, channel: str) -> bool:
    low = str(tag or "").lower()
    is_dev = "-dev" in low or "nightly" in low or "-alpha" in low
    is_beta = "-beta" in low or "-rc" in low
    ch = _normalize_channel(channel)
    if ch == "stable":
        return not prerelease and not is_dev and not is_beta
    if ch == "beta":
        return not is_dev
    return True


def categorize_markdown_lines(markdown: str) -> dict[str, list[str]]:
    cats: dict[str, list[str]] = {"breaking": [], "highlights": [], "features": [], "fixes": [], "other": []}
    heading = ""
    for raw in str(markdown or "").splitlines():
        line = raw.strip()
        if not line:
            continue
        if line.startswith("#"):
            heading = line.lstrip("#").strip().lower()
            continue
        if not line.startswith(("- ", "* ", "• ")):
            continue
        item = line[2:].strip()
        low = item.lower()
        if "breaking" in heading or low.startswith("breaking"):
            cats["breaking"].append(item)
        elif "highlight" in heading:
            cats["highlights"].append(item)
        elif "fix" in heading or "bug" in heading or low.startswith("fix"):
            cats["fixes"].append(item)
        elif "feat" in heading or "added" in heading or "new" in heading or low.startswith("feat"):
            cats["features"].append(item)
        else:
            cats["other"].append(item)
    return {k: v for k, v in cats.items() if v}


def aggregate_changelog(
    releases: list[dict[str, Any]],
    from_version: str,
    to_version: str = "",
    channel: str = "stable",
) -> dict[str, Any]:
    entries: list[dict[str, Any]] = []
    merged: dict[str, list[str]] = {"breaking": [], "highlights": [], "features": [], "fixes": [], "other": []}
    md_parts: list[str] = []

    for rel in releases:
        if rel.get("draft"):
            continue
        tag = str(rel.get("tag_name") or "").strip()
        if not tag or not matches_channel(tag, bool(rel.get("prerelease")), channel):
            continue
        ver = tag.lstrip("vV")
        if from_version and not _is_newer_version(ver, from_version):
            continue
        if to_version and _is_newer_version(ver, to_version):
            continue
        body = str(rel.get("body") or "").strip()
        sections = categorize_markdown_lines(body)
        for k, vals in sections.items():
            merged[k].extend(vals)
        entries.append(
            {
                "tag": tag,
                "version": ver,
                "published_at": str(rel.get("published_at") or "")[:10],
                "url": str(rel.get("html_url") or ""),
                "sections": sections,
                "markdown": body,
            }
        )
        md_parts.append(f"## {tag}\n\n{body}")

    return {
        "entries": entries,
        "categories": {k: v for k, v in merged.items() if v},
        "markdown": "\n\n---\n\n".join(md_parts),
    }


async def fetch_aggregated_changelog(
    repo: str,
    from_version: str,
    to_version: str = "",
    channel: str = "stable",
) -> dict[str, Any]:
    releases = await _fetch_releases(repo)
    return aggregate_changelog(releases, from_version=from_version, to_version=to_version, channel=channel)


async def _scheduler_loop(engine_getter: Any) -> None:
    await asyncio.sleep(30)
    while True:
        cfg = get_update_settings()
        hours = int(cfg.get("check_interval_hours", 24))
        if hours <= 0:
            await asyncio.sleep(300)
            continue
        try:
            engine = await engine_getter()
            items = await engine.check_all(
                {
                    "device_id": "hub_server",
                    "device_name": "SmartHome Hub",
                    "channel": cfg["channel"],
                    "force": False,
                }
            )
            now_ms = int(time.time() * 1000)
            snoozed = cfg["snoozed_until"] > now_ms
            skipped = cfg["skipped_version"].lower()
            for item in items:
                data = item.to_dict() if hasattr(item, "to_dict") else dict(item)
                if not data.get("has_update"):
                    continue
                latest = str(data.get("latest_version") or "").lstrip("vV")
                if snoozed or (skipped and latest.lower() == skipped):
                    continue
                if hasattr(engine, "_emit"):
                    engine._emit({"type": "update_available", "item": data, "channel": cfg["channel"]})
        except asyncio.CancelledError:
            raise
        except (ClientError, OSError, RuntimeError, ValueError, TimeoutError) as exc:
            log.warning("Scheduled update check failed: %s", exc)
        await asyncio.sleep(max(1, hours) * 3600)


def start_update_scheduler(engine_getter: Any) -> None:
    global _SCHEDULER_TASK
    if _SCHEDULER_TASK is not None and not _SCHEDULER_TASK.done():
        return
    _SCHEDULER_TASK = asyncio.create_task(_scheduler_loop(engine_getter))


async def stop_update_scheduler() -> None:
    global _SCHEDULER_TASK
    if _SCHEDULER_TASK is None:
        return
    task = _SCHEDULER_TASK
    _SCHEDULER_TASK = None
    task.cancel()
    try:
        await task
    except asyncio.CancelledError:
        pass
