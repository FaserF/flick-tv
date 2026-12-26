# SPDX-License-Identifier: GPL-3.0-only
"""Profile assembly, preference updates, and tie-ranked leaderboards for NexScore gamification."""

from __future__ import annotations

import time
from datetime import UTC, datetime, timedelta
from typing import Any

from .gamification_catalog import (
    AVATAR_FRAMES,
    UNLOCKABLE_TITLES,
    AchievementDef,
    compute_unlocked_frames,
    compute_unlocked_titles,
)
from .sync_store import NexScoreSyncStore

MAX_DAILY_LEVEL_UPS = 3


def bump_session_stats(
    stats: dict[str, Any],
    *,
    game_id: str,
    category: str,
    won: bool,
    is_room: bool,
    is_host: bool,
    player_count: int,
    daily_streak: Any,
) -> dict[str, Any]:
    """Increment cumulative per-session counters and distinct game tracking."""
    stats["games_played"] = int(stats.get("games_played", 0) or 0) + 1
    stats[f"game_{game_id}_played"] = int(stats.get(f"game_{game_id}_played", 0) or 0) + 1
    if won:
        stats["wins"] = int(stats.get("wins", 0) or 0) + 1
        stats[f"game_{game_id}_wins"] = int(stats.get(f"game_{game_id}_wins", 0) or 0) + 1
    if category in ("party", "digital", "scoreboard"):
        stats[f"{category}_games"] = int(stats.get(f"{category}_games", 0) or 0) + 1
    elif category == "sudoku" and won:
        stats["sudoku_solved"] = int(stats.get("sudoku_solved", 0) or 0) + 1
        if daily_streak is not None:
            stats["sudoku_daily_streak_best"] = max(
                int(stats.get("sudoku_daily_streak_best", 0) or 0),
                int(daily_streak),
            )
    if is_room:
        stats["rooms_played"] = int(stats.get("rooms_played", 0) or 0) + 1
        if is_host:
            stats["rooms_hosted"] = int(stats.get("rooms_hosted", 0) or 0) + 1
    if player_count >= 2:
        stats["multiplayer_games"] = int(stats.get("multiplayer_games", 0) or 0) + 1
    seen = set(stats.get("games_seen") or [])
    seen.add(game_id)
    stats["games_seen"] = sorted(seen)
    stats["distinct_games"] = len(seen)
    return stats


def advance_daily_quests(
    profile: dict[str, Any],
    quests: list[dict[str, Any]],
    *,
    game_id: str,
    category: str,
    won: bool,
    is_room: bool,
    is_host: bool,
    player_count: int,
) -> list[dict[str, Any]]:
    """Advance daily quest progress counters and grant XP for newly completed quests."""
    dq = profile["daily_quests"]
    progress = dict(dq.get("progress") or {})
    progress["games_played"] = int(progress.get("games_played", 0) or 0) + 1
    if won:
        progress["wins"] = int(progress.get("wins", 0) or 0) + 1
    if category in ("party", "digital", "scoreboard"):
        key = f"{category}_games"
        progress[key] = int(progress.get(key, 0) or 0) + 1
    if category == "sudoku" and won:
        progress["sudoku_solved"] = int(progress.get("sudoku_solved", 0) or 0) + 1
    if is_room:
        progress["rooms_played"] = int(progress.get("rooms_played", 0) or 0) + 1
        if is_host:
            progress["rooms_hosted"] = int(progress.get("rooms_hosted", 0) or 0) + 1
    if player_count >= 2:
        progress["multiplayer_games"] = int(progress.get("multiplayer_games", 0) or 0) + 1
    today_games = set(progress.get("games_today") or [])
    today_games.add(game_id)
    progress["games_today"] = sorted(today_games)
    progress["distinct_games_today"] = len(today_games)
    dq["progress"] = progress

    completed_ids = list(dq.get("completed") or [])
    completed_now: list[dict[str, Any]] = []
    stats = profile["stats"]
    for quest in quests:
        if quest["id"] in completed_ids:
            continue
        if int(progress.get(quest["target_stat"], 0) or 0) >= int(quest["target_value"]):
            completed_ids.append(quest["id"])
            profile["xp"] = int(profile.get("xp", 0) or 0) + int(quest["exp_reward"])
            stats["quests_completed"] = int(stats.get("quests_completed", 0) or 0) + 1
            completed_now.append(dict(quest))
    dq["completed"] = completed_ids
    return completed_now


def now_utc(now: datetime | None = None) -> datetime:
    """Normalize a datetime to timezone-aware UTC."""
    if now is None:
        return datetime.now(UTC)
    return now.replace(tzinfo=UTC) if now.tzinfo is None else now.astimezone(UTC)


def season_key(dt: datetime) -> str:
    """Return calendar quarter season identifier such as ``2026-Q4``."""
    return f"{dt.year}-Q{((dt.month - 1) // 3) + 1}"


def default_profile(player_id: str, display_name: str = "") -> dict[str, Any]:
    """Return the initial gamification record structure for a player."""
    return {
        "id": player_id,
        "player_id": player_id,
        "display_name": display_name or player_id,
        "xp": 0,
        "level": 1,
        "stats": {},
        "play_streak": {"current": 0, "best": 0, "last_date": ""},
        "win_streak": {"current": 0, "best": 0, "last_win_at": ""},
        "unlocked_achievements": {},
        "processed_session_ids": [],
        "daily_quests": {"date": "", "ids": [], "previous_ids": [], "completed": [], "progress": {}},
        "recent_xp_events": [],
        "privacy": {
            "gamification_enabled": True,
            "leaderboard_opted_in": True,
            "show_stats": True,
        },
        "cosmetics": {
            "selected_title": "rookie",
            "selected_frame": "classic",
            "selected_avatar": "standard",
        },
        "level_tracking_date": "",
        "day_start_level": 1,
        "level_ups_today": 0,
        "last_retroactive_check_date": "",
        "created_at": now_utc().isoformat(),
        "updated_at_ms": int(time.time() * 1000),
    }


def apply_tie_ranks(entries: list[dict[str, Any]], key_fn: Any) -> list[dict[str, Any]]:
    """Assign competition ranks (``1, 1, 3``) to sorted leaderboard rows."""
    prev_val = None
    rank = 1
    for idx, entry in enumerate(entries):
        val = key_fn(entry)
        if val != prev_val:
            rank = idx + 1
        prev_val = val
        entry["rank"] = rank
    return entries


def build_profile_response(
    *,
    player_id: str,
    profile: dict[str, Any],
    quests: list[dict[str, Any]],
    registry: dict[str, AchievementDef],
    curr_min: int,
    next_min: int,
    max_achievable_level: int,
    today_str: str,
) -> dict[str, Any]:
    """Assemble the serialized REST profile response."""
    xp = int(profile.get("xp", 0) or 0)
    level = int(profile.get("level", 1) or 1)
    needed = max(1, next_min - curr_min)
    progress_pct = min(100, max(0, int(((xp - curr_min) / needed) * 100)))
    unlocked_map = dict(profile.get("unlocked_achievements") or {})
    unlocked_ids = set(unlocked_map.keys())
    stats = dict(profile.get("stats") or {})
    dq = dict(profile.get("daily_quests") or {})
    dq_progress = dict(dq.get("progress") or {})
    dq_completed = set(dq.get("completed") or [])

    achievements_out: list[dict[str, Any]] = []
    for ach in registry.values():
        entry = ach.to_dict()
        entry["unlocked"] = ach.id in unlocked_ids
        entry["unlocked_at"] = unlocked_map.get(ach.id)
        if ach.stat_key and ach.threshold:
            val = int(stats.get(ach.stat_key, 0) or 0)
            entry["current_value"] = val
            entry["progress_pct"] = min(100, int((val / ach.threshold) * 100))
        achievements_out.append(entry)

    quest_out = [
        {
            **q,
            "current_value": int(dq_progress.get(q["target_stat"], 0) or 0),
            "completed": q["id"] in dq_completed,
            "progress_pct": min(100, int((int(dq_progress.get(q["target_stat"], 0) or 0) / q["target_value"]) * 100)),
        }
        for q in quests
    ]

    return {
        "player_id": player_id,
        "display_name": profile.get("display_name") or player_id,
        "xp": xp,
        "level": level,
        "max_achievable_level": max_achievable_level,
        "level_progress": {
            "current_min_xp": curr_min,
            "next_level_xp": next_min,
            "progress_pct": progress_pct,
            "level_ups_today": int(profile.get("level_ups_today", 0) or 0),
            "daily_cap": MAX_DAILY_LEVEL_UPS,
        },
        "play_streak": dict(profile.get("play_streak") or {}),
        "win_streak": dict(profile.get("win_streak") or {}),
        "stats": stats,
        "privacy": dict(profile.get("privacy") or {}),
        "cosmetics": dict(profile.get("cosmetics") or {}),
        "daily_quests": quest_out,
        "daily_quests_date": today_str,
        "unlocked_count": len(unlocked_ids),
        "total_achievements": len(registry),
        "achievements": achievements_out,
        "unlocked_titles": compute_unlocked_titles(level, unlocked_ids, stats),
        "all_titles_count": len(UNLOCKABLE_TITLES),
        "unlocked_frames": compute_unlocked_frames(level, unlocked_ids, stats),
        "all_frames_count": len(AVATAR_FRAMES),
    }


def apply_preferences_update(profile: dict[str, Any], updates: dict[str, Any]) -> tuple[dict[str, Any], dict[str, Any]]:
    """Validate and apply privacy/cosmetic updates with CUSM cascade on ``gamification_enabled``."""
    if not isinstance(updates, dict):
        raise TypeError("Preferences payload must be a JSON object")
    privacy = dict(profile.get("privacy") or {})
    cosmetics = dict(profile.get("cosmetics") or {})

    if "gamification_enabled" in updates:
        privacy["gamification_enabled"] = bool(updates["gamification_enabled"])
        if not privacy["gamification_enabled"]:
            privacy["leaderboard_opted_in"] = False
    if "leaderboard_opted_in" in updates and privacy.get("gamification_enabled", True):
        privacy["leaderboard_opted_in"] = bool(updates["leaderboard_opted_in"])
    if "show_stats" in updates:
        privacy["show_stats"] = bool(updates["show_stats"])

    level = int(profile.get("level", 1) or 1)
    unlocked_ids = set((profile.get("unlocked_achievements") or {}).keys())
    stats = dict(profile.get("stats") or {})
    if "selected_title" in updates:
        valid_titles = {t["id"] for t in compute_unlocked_titles(level, unlocked_ids, stats)}
        chosen = str(updates["selected_title"])
        if chosen not in valid_titles:
            raise ValueError(f"Title '{chosen}' is not unlocked")
        cosmetics["selected_title"] = chosen
    if "selected_frame" in updates:
        valid_frames = {f["id"] for f in compute_unlocked_frames(level, unlocked_ids, stats)}
        chosen = str(updates["selected_frame"])
        if chosen not in valid_frames:
            raise ValueError(f"Frame '{chosen}' is not unlocked")
        cosmetics["selected_frame"] = chosen
    if "selected_avatar" in updates:
        cosmetics["selected_avatar"] = str(updates["selected_avatar"])[:64]

    profile["privacy"] = privacy
    profile["cosmetics"] = cosmetics
    return privacy, cosmetics


def compute_leaderboard(
    store: NexScoreSyncStore,
    *,
    requester_profile: dict[str, Any] | None,
    mode: str = "alltime",
    game_id: str | None = None,
    requester_id: str | None = None,
    now: datetime | None = None,
) -> dict[str, Any]:
    """Compute tie-ranked leaderboard across 5 modes with CUSM GDPR reciprocity."""
    now_dt = now_utc(now)
    raw_mode = str(mode or "alltime").strip().lower()
    target_game = (game_id or "").strip().lower() or None
    if raw_mode.startswith("game:"):
        target_game = raw_mode.split(":", 1)[1].strip() or target_game
        raw_mode = "game"
    if raw_mode not in {"alltime", "season", "recent30d", "efficiency", "game"}:
        raise ValueError(f"Unsupported leaderboard mode: {mode}")

    if requester_profile is not None:
        req_priv = requester_profile.get("privacy") or {}
        if not req_priv.get("gamification_enabled", True) or not req_priv.get("leaderboard_opted_in", True):
            return {
                "leaderboard_visible": False,
                "mode": raw_mode,
                "game_id": target_game,
                "reason": "Opt in to gamification and leaderboards to view rankings.",
                "rankings": [],
            }

    cutoff_30d = now_dt - timedelta(days=30)
    cur_season = season_key(now_dt)
    rows: list[dict[str, Any]] = []

    for rec in store.list_records("gamification", include_deleted=False):
        priv = rec.get("privacy") or {}
        if not priv.get("gamification_enabled", True) or not priv.get("leaderboard_opted_in", True):
            continue
        pid = str(rec.get("player_id") or rec.get("id") or "")
        xp = int(rec.get("xp", 0) or 0)
        level = int(rec.get("level", 1) or 1)
        stats = rec.get("stats") or {}
        events = rec.get("recent_xp_events") or []
        cosmetics = rec.get("cosmetics") or {}
        score: float = float(xp)

        if raw_mode == "season":
            score = float(sum(int(e.get("xp", 0) or 0) for e in events if e.get("season") == cur_season))
        elif raw_mode == "recent30d":
            total_recent = 0
            for e in events:
                try:
                    ts = datetime.fromisoformat(str(e.get("ts", "")))
                    if ts.tzinfo is None:
                        ts = ts.replace(tzinfo=UTC)
                    if ts >= cutoff_30d:
                        total_recent += int(e.get("xp", 0) or 0)
                except ValueError:
                    continue
            score = float(total_recent)
        elif raw_mode == "efficiency":
            games = max(1, int(stats.get("games_played", 0) or 0))
            wins = int(stats.get("wins", 0) or 0)
            score = round(level * 50 + (xp / games) + (wins / games) * 100, 1)
        elif raw_mode == "game":
            if not target_game:
                raise ValueError("game_id is required for game leaderboard mode")
            played = int(stats.get(f"game_{target_game}_played", 0) or 0)
            wins = int(stats.get(f"game_{target_game}_wins", 0) or 0)
            if played <= 0 and wins <= 0:
                continue
            score = float(wins * 100 + played * 10)

        rows.append(
            {
                "player_id": pid,
                "display_name": rec.get("display_name") or pid,
                "level": level,
                "xp": xp,
                "score": score,
                "achievements_count": len(rec.get("unlocked_achievements") or {}),
                "selected_title": cosmetics.get("selected_title", "rookie"),
                "selected_frame": cosmetics.get("selected_frame", "classic"),
                "is_me": bool(requester_id and pid == requester_id),
            }
        )

    if raw_mode == "alltime":
        rows.sort(key=lambda r: (-int(r["level"]), -int(r["xp"]), str(r["display_name"])))
        apply_tie_ranks(rows, lambda r: (int(r["level"]), int(r["xp"])))
    else:
        rows.sort(key=lambda r: (-float(r["score"]), -int(r["level"]), str(r["display_name"])))
        apply_tie_ranks(rows, lambda r: (float(r["score"]), int(r["level"])))

    return {
        "leaderboard_visible": True,
        "mode": raw_mode,
        "game_id": target_game,
        "season": cur_season if raw_mode == "season" else None,
        "rankings": rows,
    }
