# SPDX-License-Identifier: GPL-3.0-only
"""CUSM-derived NexScore gamification engine (XP curve, caps, quests, streaks, achievements)."""

from __future__ import annotations

import hashlib
import logging
import math
import time
from datetime import datetime
from typing import Any

from .gamification_catalog import (
    DAILY_QUEST_TEMPLATES,
    DIGITAL_GAME_IDS,
    PARTY_GAME_IDS,
    SCOREBOARD_GAME_IDS,
    SUDOKU_GAME_IDS,
    AchievementDef,
    build_achievement_registry,
    get_total_available_exp,
)
from .gamification_views import (
    MAX_DAILY_LEVEL_UPS,
    advance_daily_quests,
    apply_preferences_update,
    build_profile_response,
    bump_session_stats,
    compute_leaderboard,
    default_profile,
    now_utc,
    season_key,
)
from .sync_store import NexScoreSyncStore

_LOGGER = logging.getLogger("nexscore.gamification")

EXP_FACTOR = 250
MIN_SESSION_DURATION_S = 30
MAX_PROCESSED_SESSIONS = 2000
MAX_RECENT_XP_EVENTS = 500
_SUDOKU_BASE_XP: dict[str, int] = {
    "easy": 35,
    "mini": 35,
    "medium": 60,
    "hard": 95,
    "killer": 120,
    "expert": 150,
}
_PLACEMENT_BONUS: dict[int, int] = {1: 60, 2: 30, 3: 15}


def _is_bot(entry: dict[str, Any]) -> bool:
    return bool(entry.get("is_bot") or entry.get("isBot"))


def _game_category(game_id: str) -> str:
    gid = game_id.strip().lower()
    if gid in PARTY_GAME_IDS:
        return "party"
    if gid in SUDOKU_GAME_IDS or gid.startswith("sudoku"):
        return "sudoku"
    if gid in DIGITAL_GAME_IDS:
        return "digital"
    if gid in SCOREBOARD_GAME_IDS:
        return "scoreboard"
    return "generic"


class NexScoreGamificationService:
    """Thread-safe gamification engine backed by ``NexScoreSyncStore``."""

    EXP_FACTOR = EXP_FACTOR

    def __init__(self, sync_store: NexScoreSyncStore) -> None:
        self._store = sync_store
        self._registry: dict[str, AchievementDef] = build_achievement_registry()
        self._total_available_exp: int = get_total_available_exp(self._registry)

    def get_achievement(self, ach_id: str) -> AchievementDef | None:
        return self._registry.get(ach_id)

    def get_all_achievements(self) -> list[AchievementDef]:
        return list(self._registry.values())

    def calculate_level(self, xp: int) -> int:
        """Quadratic level progression: ``level = 1 + int(sqrt(xp / 250))``."""
        if xp <= 0:
            return 1
        return 1 + int(math.sqrt(xp / self.EXP_FACTOR))

    def get_level_thresholds(self, level: int) -> tuple[int, int]:
        """Return ``(current_level_min_xp, next_level_min_xp)``."""
        current_min = 0 if level <= 1 else int(((level - 1) ** 2) * self.EXP_FACTOR)
        next_min = int((max(1, level) ** 2) * self.EXP_FACTOR)
        return current_min, next_min

    def get_max_achievable_level(self) -> int:
        """Compute max achievable level dynamically from registered achievement XP."""
        return self.calculate_level(self._total_available_exp)

    def _load_profile(self, player_id: str, display_name: str = "") -> dict[str, Any]:
        pid = str(player_id or "").strip()
        stored = self._store.get_record("gamification", pid)
        profile = default_profile(pid, display_name)
        if stored and not bool(stored.get("deleted", False)):
            for key, val in stored.items():
                if isinstance(val, dict) and isinstance(profile.get(key), dict):
                    merged = dict(profile[key])
                    merged.update(val)
                    profile[key] = merged
                else:
                    profile[key] = val
        if display_name and not profile.get("display_name"):
            profile["display_name"] = display_name
        profile["id"] = pid
        profile["player_id"] = pid
        return profile

    def _save_profile(self, profile: dict[str, Any]) -> dict[str, Any]:
        profile["updated_at_ms"] = int(time.time() * 1000)
        return self._store.put_record("gamification", profile["player_id"], profile)

    def _refresh_daily_level_cap(self, profile: dict[str, Any], today_str: str) -> tuple[int, bool]:
        if profile.get("level_tracking_date") != today_str:
            true_level = self.calculate_level(int(profile.get("xp", 0) or 0))
            current_level = max(int(profile.get("level", 1) or 1), true_level)
            profile["level"] = current_level
            profile["level_tracking_date"] = today_str
            profile["day_start_level"] = current_level
            profile["level_ups_today"] = 0
        day_start = int(profile.get("day_start_level", profile.get("level", 1)) or 1)
        max_today = day_start + MAX_DAILY_LEVEL_UPS
        ups_today = max(0, int(profile.get("level", 1) or 1) - day_start)
        profile["level_ups_today"] = ups_today
        return max_today, ups_today >= MAX_DAILY_LEVEL_UPS

    def _apply_level_with_cap(self, profile: dict[str, Any], today_str: str) -> tuple[int, bool]:
        max_today, _ = self._refresh_daily_level_cap(profile, today_str)
        raw_level = self.calculate_level(int(profile.get("xp", 0) or 0))
        visible_level = min(raw_level, max_today)
        profile["level"] = max(int(profile.get("level", 1) or 1), visible_level)
        day_start = int(profile.get("day_start_level", profile["level"]) or 1)
        profile["level_ups_today"] = max(0, profile["level"] - day_start)
        return profile["level"], raw_level > visible_level

    def get_or_generate_daily_quests(
        self,
        player_id: str,
        profile: dict[str, Any],
        *,
        now: datetime | None = None,
    ) -> list[dict[str, Any]]:
        """Generate 2 deterministic MD5-seeded daily quests avoiding yesterday's IDs."""
        today_str = now_utc(now).strftime("%Y-%m-%d")
        dq = dict(profile.get("daily_quests") or {})
        by_id = {q["id"]: q for q in DAILY_QUEST_TEMPLATES}
        if dq.get("date") == today_str and isinstance(dq.get("ids"), list) and len(dq["ids"]) == 2:
            existing = [by_id[qid] for qid in dq["ids"] if qid in by_id]
            if len(existing) == 2:
                return existing

        previous_ids = set(dq.get("ids") or dq.get("previous_ids") or [])
        candidates = [q for q in DAILY_QUEST_TEMPLATES if q["id"] not in previous_ids]
        if len(candidates) < 2:
            candidates = list(DAILY_QUEST_TEMPLATES)

        seed = int(hashlib.md5(f"{player_id}:{today_str}".encode(), usedforsecurity=False).hexdigest(), 16)
        q1 = candidates[seed % len(candidates)]
        remaining = [q for q in candidates if q["id"] != q1["id"]]
        q2 = remaining[(seed // len(candidates)) % len(remaining)]
        dq.update({"previous_ids": list(previous_ids), "date": today_str, "ids": [q1["id"], q2["id"]], "completed": [], "progress": {}})
        profile["daily_quests"] = dq
        return [q1, q2]

    def compute_session_xp(
        self,
        *,
        game_id: str,
        rank: int | None,
        won: bool,
        player_count: int,
        play_streak: int,
        win_streak: int,
        difficulty: str | None = None,
    ) -> dict[str, Any]:
        """Compute deterministic XP breakdown for a single participant."""
        category = _game_category(game_id)
        if category == "party":
            base_xp = 30
        elif category == "sudoku":
            base_xp = _SUDOKU_BASE_XP.get(str(difficulty or "medium").strip().lower(), 60)
        else:
            base_xp = 40

        resolved_rank = 1 if (rank is None and won) else rank
        placement_bonus = _PLACEMENT_BONUS.get(resolved_rank, 0) if resolved_rank else 0
        multiplayer_scale = 1.30 if player_count >= 4 else (1.15 if player_count >= 2 else 1.0)
        streak_mult = 1.0 + min(0.5, max(0, play_streak - 1) * 0.05)
        win_streak_bonus = 10 * min(5, max(0, win_streak - 1)) if won and win_streak >= 2 else 0
        total = round((base_xp + placement_bonus) * multiplayer_scale * streak_mult) + win_streak_bonus
        return {
            "category": category,
            "base_xp": base_xp,
            "placement_bonus": placement_bonus,
            "multiplayer_scale": multiplayer_scale,
            "play_streak_multiplier": round(streak_mult, 2),
            "win_streak_bonus": win_streak_bonus,
            "total_xp": total,
        }

    def _update_streaks(self, profile: dict[str, Any], *, won: bool, today_str: str, now_dt: datetime) -> tuple[int, int]:
        ps = dict(profile.get("play_streak") or {"current": 0, "best": 0, "last_date": ""})
        last_date = str(ps.get("last_date") or "")
        if last_date == today_str:
            p_cur = max(1, int(ps.get("current", 1) or 1))
        elif last_date:
            try:
                delta = (now_dt.date() - datetime.strptime(last_date, "%Y-%m-%d").date()).days
                p_cur = int(ps.get("current", 0) or 0) + 1 if delta == 1 else 1
            except ValueError:
                p_cur = 1
        else:
            p_cur = 1
        ps.update({"current": p_cur, "best": max(int(ps.get("best", 0) or 0), p_cur), "last_date": today_str})
        profile["play_streak"] = ps

        ws = dict(profile.get("win_streak") or {"current": 0, "best": 0, "last_win_at": ""})
        if won:
            w_cur = int(ws.get("current", 0) or 0) + 1
            ws.update({"current": w_cur, "best": max(int(ws.get("best", 0) or 0), w_cur), "last_win_at": now_dt.isoformat()})
        else:
            w_cur = 0
            ws["current"] = 0
        profile["win_streak"] = ws

        stats = profile.setdefault("stats", {})
        stats["play_streak_best"] = max(int(stats.get("play_streak_best", 0) or 0), int(ps["best"]))
        stats["win_streak_best"] = max(int(stats.get("win_streak_best", 0) or 0), int(ws["best"]))
        return p_cur, w_cur

    def _check_achievements(self, profile: dict[str, Any], *, special_triggers: set[str], now_iso: str) -> list[dict[str, Any]]:
        unlocked: dict[str, Any] = dict(profile.get("unlocked_achievements") or {})
        stats: dict[str, Any] = profile.get("stats") or {}
        newly: list[dict[str, Any]] = []
        for ach in self._registry.values():
            if ach.id in unlocked:
                continue
            matched = (
                int(stats.get(ach.stat_key, 0) or 0) >= ach.threshold
                if ach.stat_key and ach.threshold is not None
                else ach.id in special_triggers
            )
            if matched:
                unlocked[ach.id] = now_iso
                profile["xp"] = int(profile.get("xp", 0) or 0) + ach.exp_reward
                newly.append(ach.to_dict())
        max_ach = self._registry.get("max_level_reach")
        if max_ach and self.calculate_level(int(profile.get("xp", 0) or 0)) >= 25 and max_ach.id not in unlocked:
            unlocked[max_ach.id] = now_iso
            profile["xp"] = int(profile.get("xp", 0) or 0) + max_ach.exp_reward
            newly.append(max_ach.to_dict())
        profile["unlocked_achievements"] = unlocked
        return newly

    def _record_xp_event(self, profile: dict[str, Any], *, now_iso: str, game_id: str, xp: int, season: str) -> None:
        if xp <= 0:
            return
        events = list(profile.get("recent_xp_events") or [])
        events.append({"ts": now_iso, "game_id": game_id, "xp": int(xp), "season": season})
        profile["recent_xp_events"] = events[-MAX_RECENT_XP_EVENTS:]

    def evaluate_session(self, session: dict[str, Any], *, now: datetime | None = None) -> dict[str, Any]:
        """Evaluate a completed game session, persist monotonic updates, and return per-player awards."""
        if not isinstance(session, dict):
            raise TypeError("Session payload must be a JSON object")
        session_id = str(session.get("id") or session.get("session_id") or "").strip()
        if not session_id:
            raise ValueError("Session payload requires 'id'")

        duration_raw = session.get("duration_s", session.get("durationSeconds"))
        if duration_raw is not None:
            try:
                if float(duration_raw) < MIN_SESSION_DURATION_S:
                    return {"ok": True, "session_id": session_id, "skipped": True, "reason": "session_too_short", "awards_by_player": {}}
            except (TypeError, ValueError) as exc:
                _LOGGER.debug("Ignoring invalid session duration_s=%r: %s", duration_raw, exc)

        raw_players = session.get("players") or session.get("participants") or []
        if not isinstance(raw_players, list):
            raise TypeError("Session 'players' must be a list")

        now_dt = now_utc(now)
        today_str = now_dt.strftime("%Y-%m-%d")
        now_iso = now_dt.isoformat()
        season = season_key(now_dt)
        game_id = str(session.get("game_id") or session.get("gameType") or session.get("game") or "generic").strip().lower()
        difficulty = session.get("difficulty")
        is_room = bool(session.get("is_room") or session.get("room_code"))
        host_id = str(session.get("host_id") or "")
        platforms = session.get("platforms") if isinstance(session.get("platforms"), list) else []
        eval_hour = int(session["client_hour"]) if session.get("client_hour") is not None else now_dt.hour
        player_count = len(raw_players)
        awards_by_player: dict[str, Any] = {}

        for p_entry in raw_players:
            if not isinstance(p_entry, dict) or _is_bot(p_entry):
                continue
            pid = str(p_entry.get("id") or p_entry.get("player_id") or "").strip()
            if not pid:
                continue
            profile = self._load_profile(pid, str(p_entry.get("name") or p_entry.get("display_name") or ""))
            if not bool(profile["privacy"].get("gamification_enabled", True)):
                awards_by_player[pid] = {"skipped": True, "reason": "gamification_disabled"}
                continue
            processed = list(profile.get("processed_session_ids") or [])
            if session_id in processed:
                awards_by_player[pid] = {"skipped": True, "reason": "duplicate_session"}
                continue

            _, is_level_capped = self._refresh_daily_level_cap(profile, today_str)
            won = bool(p_entry.get("won", p_entry.get("rank") == 1))
            rank_val = p_entry.get("rank")
            play_streak, win_streak = self._update_streaks(profile, won=won, today_str=today_str, now_dt=now_dt)
            xp_before, lvl_before = int(profile.get("xp", 0) or 0), int(profile.get("level", 1) or 1)
            breakdown = self.compute_session_xp(
                game_id=game_id,
                rank=int(rank_val) if rank_val is not None else None,
                won=won,
                player_count=player_count,
                play_streak=play_streak,
                win_streak=win_streak,
                difficulty=str(difficulty) if difficulty else None,
            )
            profile["xp"] = xp_before + (0 if is_level_capped else breakdown["total_xp"])
            is_host = bool(p_entry.get("is_host") or (host_id and pid == host_id))
            profile["stats"] = bump_session_stats(
                dict(profile.get("stats") or {}),
                game_id=game_id,
                category=breakdown["category"],
                won=won,
                is_room=is_room,
                is_host=is_host,
                player_count=player_count,
                daily_streak=session.get("daily_streak"),
            )
            quests = self.get_or_generate_daily_quests(pid, profile, now=now_dt)
            quests_now = advance_daily_quests(
                profile, quests, game_id=game_id, category=breakdown["category"], won=won, is_room=is_room, is_host=is_host, player_count=player_count
            )

            specials: set[str] = set()
            if 0 <= eval_hour < 4:
                specials.add("night_owl")
            if 5 <= eval_hour < 7:
                specials.add("early_bird")
            if player_count >= 6:
                specials.add("full_house")
            if won and bool(p_entry.get("comeback") or p_entry.get("was_behind")):
                specials.add("comeback_kid")
            if bool(session.get("cross_platform")) or len({str(x).lower() for x in platforms if x}) >= 2:
                specials.add("cross_platform")
            if breakdown["category"] == "sudoku" and won:
                if str(difficulty or "").lower() == "expert" and int(p_entry.get("mistakes", session.get("mistakes", 1)) or 0) == 0:
                    specials.add("sudoku_expert_flawless")
                if bool(session.get("time_attack")) or (duration_raw is not None and float(duration_raw) <= 180):
                    specials.add("sudoku_time_attack")

            new_ach = self._check_achievements(profile, special_triggers=specials, now_iso=now_iso)
            new_lvl, cap_active = self._apply_level_with_cap(profile, today_str)
            gained = int(profile["xp"]) - xp_before
            self._record_xp_event(profile, now_iso=now_iso, game_id=game_id, xp=gained, season=season)
            processed.append(session_id)
            profile["processed_session_ids"] = processed[-MAX_PROCESSED_SESSIONS:]
            self._save_profile(profile)
            awards_by_player[pid] = {
                "xp_gained": gained,
                "xp_total": int(profile["xp"]),
                "breakdown": breakdown,
                "level_before": lvl_before,
                "level_after": new_lvl,
                "level_capped": cap_active,
                "play_streak": play_streak,
                "win_streak": win_streak,
                "unlocked_achievements": new_ach,
                "completed_quests": quests_now,
            }
        return {"ok": True, "session_id": session_id, "skipped": False, "awards_by_player": awards_by_player}

    def run_retroactive_check(self, player_id: str, *, now: datetime | None = None) -> tuple[dict[str, Any], list[dict[str, Any]]]:
        """Backfill missed sessions from ``sessions.json`` and check locked achievements (max 1x/UTC day)."""
        now_dt = now_utc(now)
        today_str = now_dt.strftime("%Y-%m-%d")
        profile = self._load_profile(player_id)
        if profile.get("last_retroactive_check_date") == today_str:
            return profile, []
        newly_unlocked: list[dict[str, Any]] = []
        for sess in self._store.list_records("sessions", include_deleted=False):
            players = sess.get("players") or sess.get("participants") or []
            if any(str(p.get("id") or p.get("player_id") or "") == player_id for p in players if isinstance(p, dict)):
                award = (self.evaluate_session(sess, now=now_dt).get("awards_by_player") or {}).get(player_id) or {}
                newly_unlocked.extend(award.get("unlocked_achievements") or [])
        profile = self._load_profile(player_id)
        newly_unlocked.extend(self._check_achievements(profile, special_triggers=set(), now_iso=now_dt.isoformat()))
        self._apply_level_with_cap(profile, today_str)
        profile["last_retroactive_check_date"] = today_str
        self._save_profile(profile)
        return profile, newly_unlocked

    def get_profile(self, player_id: str, *, now: datetime | None = None) -> dict[str, Any]:
        """Return full gamification profile including thresholds, quests, achievements, titles, and frames."""
        now_dt = now_utc(now)
        profile, _ = self.run_retroactive_check(player_id, now=now_dt)
        quests = self.get_or_generate_daily_quests(player_id, profile, now=now_dt)
        self._save_profile(profile)
        curr_min, next_min = self.get_level_thresholds(int(profile.get("level", 1) or 1))
        return build_profile_response(
            player_id=player_id,
            profile=profile,
            quests=quests,
            registry=self._registry,
            curr_min=curr_min,
            next_min=next_min,
            max_achievable_level=self.get_max_achievable_level(),
            today_str=now_dt.strftime("%Y-%m-%d"),
        )

    def update_preferences(self, player_id: str, updates: dict[str, Any]) -> dict[str, Any]:
        """Update privacy/cosmetic preferences with CUSM cascade on ``gamification_enabled``."""
        profile = self._load_profile(player_id)
        privacy, cosmetics = apply_preferences_update(profile, updates)
        self._save_profile(profile)
        return {"ok": True, "player_id": player_id, "privacy": privacy, "cosmetics": cosmetics}

    def get_leaderboard(
        self,
        *,
        mode: str = "alltime",
        game_id: str | None = None,
        requester_id: str | None = None,
        now: datetime | None = None,
    ) -> dict[str, Any]:
        """Return tie-ranked leaderboard across 5 modes with CUSM GDPR reciprocity."""
        req_profile = self._load_profile(requester_id) if requester_id else None
        return compute_leaderboard(
            self._store,
            requester_profile=req_profile,
            mode=mode,
            game_id=game_id,
            requester_id=requester_id,
            now=now,
        )
