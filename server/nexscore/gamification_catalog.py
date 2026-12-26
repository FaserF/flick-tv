# SPDX-License-Identifier: GPL-3.0-only
"""Catalog of NexScore achievements, daily quests, titles, and avatar frames."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any

SCOREBOARD_GAMES: tuple[tuple[str, str], ...] = (
    ("volleyball", "Volleyball"),
    ("doppelkopf", "Doppelkopf"),
    ("skat", "Skat"),
    ("schafkopf", "Schafkopf"),
    ("wizard", "Wizard"),
    ("uno", "UNO"),
    ("kniffel", "Kniffel"),
    ("phase10", "Phase 10"),
    ("romme", "Rommé"),
    ("darts", "Darts"),
    ("qwixx", "Qwixx"),
)

DIGITAL_GAMES: tuple[tuple[str, str], ...] = (
    ("blackjack", "Blackjack"),
    ("texas_holdem", "Texas Hold'em"),
    ("durak", "Durak"),
    ("schwimmen", "Schwimmen"),
    ("mau_mau", "Mau-Mau"),
    ("liars_dice", "Liar's Dice"),
    ("yatzy_digital", "Digital Yatzy"),
)

PARTY_DECK_GAMES: tuple[tuple[str, str], ...] = (
    ("sipdeck", "SipDeck"),
    ("buzztap", "BuzzTap"),
    ("wayquest", "WayQuest"),
    ("factquest", "FactQuest"),
)

SUDOKU_VARIANTS: tuple[tuple[str, str], ...] = (
    ("sudoku_classic", "Classic Sudoku"),
    ("sudoku_mini", "Mini Sudoku"),
    ("sudoku_killer", "Killer Sudoku"),
    ("sudoku_coop", "Co-op Sudoku"),
)

PARTY_GAME_IDS: frozenset[str] = frozenset(gid for gid, _ in PARTY_DECK_GAMES)
DIGITAL_GAME_IDS: frozenset[str] = frozenset(gid for gid, _ in DIGITAL_GAMES)
SCOREBOARD_GAME_IDS: frozenset[str] = frozenset(gid for gid, _ in SCOREBOARD_GAMES)
SUDOKU_GAME_IDS: frozenset[str] = frozenset({"sudoku", *(gid for gid, _ in SUDOKU_VARIANTS)})

_ROMANS: tuple[str, ...] = ("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X")


def roman_numeral(index: int) -> str:
    """Return Roman numeral for 1..10, falling back to decimal string."""
    if 1 <= index <= len(_ROMANS):
        return _ROMANS[index - 1]
    return str(index)


def _difficulty_for_tier(tier_idx: int, total_tiers: int) -> tuple[str, str, int]:
    ratio = tier_idx / max(1, total_tiers)
    if ratio <= 0.3:
        return "Easy", "Easy", 100 + (tier_idx - 1) * 50
    if ratio <= 0.6:
        return "Medium", "Medium", 200 + (tier_idx - 1) * 75
    if ratio < 1.0:
        return "Hard", "Hard", 350 + (tier_idx - 1) * 100
    return "Legendary", "Legendary", 600 + total_tiers * 100


@dataclass(frozen=True)
class AchievementDef:
    """Immutable definition of a NexScore achievement."""

    id: str
    title: str
    description: str
    category: str
    difficulty: str
    rarity: str
    exp_reward: int
    threshold: int | None = None
    stat_key: str | None = None
    game_id: str | None = None
    secret: bool = False

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "title": self.title,
            "description": self.description,
            "category": self.category,
            "difficulty": self.difficulty,
            "rarity": self.rarity,
            "exp_reward": self.exp_reward,
            "threshold": self.threshold,
            "stat_key": self.stat_key,
            "game_id": self.game_id,
            "secret": self.secret,
        }


DAILY_QUEST_TEMPLATES: tuple[dict[str, Any], ...] = (
    {"id": "q_play_2", "title": "Warm-Up Round", "description": "Play 2 games today.", "target_stat": "games_played", "target_value": 2, "exp_reward": 60},
    {"id": "q_play_4", "title": "Game Night Hero", "description": "Play 4 games today.", "target_stat": "games_played", "target_value": 4, "exp_reward": 110},
    {"id": "q_win_1", "title": "First Victory", "description": "Win 1 game today.", "target_stat": "wins", "target_value": 1, "exp_reward": 80},
    {"id": "q_win_3", "title": "Hat Trick", "description": "Win 3 games today.", "target_stat": "wins", "target_value": 3, "exp_reward": 160},
    {"id": "q_distinct_2", "title": "Variety Player", "description": "Play 2 different games today.", "target_stat": "distinct_games_today", "target_value": 2, "exp_reward": 90},
    {"id": "q_party_1", "title": "Party Starter", "description": "Finish 1 party deck session today.", "target_stat": "party_games", "target_value": 1, "exp_reward": 70},
    {"id": "q_party_2", "title": "Deck Master", "description": "Finish 2 party deck sessions today.", "target_stat": "party_games", "target_value": 2, "exp_reward": 120},
    {"id": "q_digital_1", "title": "Card Shark", "description": "Play 1 digital card/dice game today.", "target_stat": "digital_games", "target_value": 1, "exp_reward": 70},
    {"id": "q_digital_2", "title": "Table Regular", "description": "Play 2 digital card/dice games today.", "target_stat": "digital_games", "target_value": 2, "exp_reward": 125},
    {"id": "q_scoreboard_1", "title": "Scorekeeper", "description": "Log 1 scoreboard match today.", "target_stat": "scoreboard_games", "target_value": 1, "exp_reward": 75},
    {"id": "q_sudoku_1", "title": "Puzzle Break", "description": "Solve 1 Sudoku puzzle today.", "target_stat": "sudoku_solved", "target_value": 1, "exp_reward": 85},
    {"id": "q_room_play_1", "title": "Connected Play", "description": "Play 1 Hub multiplayer room session.", "target_stat": "rooms_played", "target_value": 1, "exp_reward": 90},
    {"id": "q_room_host_1", "title": "Lobby Captain", "description": "Host 1 Hub multiplayer room today.", "target_stat": "rooms_hosted", "target_value": 1, "exp_reward": 100},
    {"id": "q_multi_2", "title": "Social Night", "description": "Complete 2 multiplayer games today.", "target_stat": "multiplayer_games", "target_value": 2, "exp_reward": 105},
)

UNLOCKABLE_TITLES: tuple[dict[str, Any], ...] = (
    {"id": "rookie", "label": "Table Rookie", "rarity": "Easy", "min_level": 1},
    {"id": "challenger", "label": "Game Night Regular", "rarity": "Easy", "min_level": 2},
    {"id": "scorekeeper", "label": "Keeper of Points", "rarity": "Easy", "min_level": 3},
    {"id": "strategist", "label": "Pocket Strategist", "rarity": "Easy", "min_level": 5},
    {"id": "card_tamer", "label": "Card Tamer", "rarity": "Medium", "min_level": 7},
    {"id": "deck_curator", "label": "Deck Curator", "rarity": "Medium", "min_level": 9},
    {"id": "lobby_host", "label": "Lobby Architect", "rarity": "Medium", "min_level": 11},
    {"id": "grandmaster", "label": "Tabletop Tactician", "rarity": "Hard", "min_level": 14},
    {"id": "champion", "label": "House Champion", "rarity": "Hard", "min_level": 18},
    {"id": "apex", "label": "NexScore Legend", "rarity": "Legendary", "min_level": 25},
    {"id": "night_owl", "label": "Midnight Dealer", "rarity": "Medium", "achievement_id": "night_owl"},
    {"id": "early_bird", "label": "Dawn Puzzler", "rarity": "Medium", "achievement_id": "early_bird"},
    {"id": "comeback_kid", "label": "Comeback Artist", "rarity": "Hard", "achievement_id": "comeback_kid"},
    {"id": "full_house", "label": "Full House Host", "rarity": "Medium", "achievement_id": "full_house"},
    {"id": "cross_platform", "label": "Bridge Builder", "rarity": "Hard", "achievement_id": "cross_platform"},
    {"id": "sudoku_flawless", "label": "Flawless Mind", "rarity": "Legendary", "achievement_id": "sudoku_expert_flawless"},
    {"id": "sudoku_sprinter", "label": "Grid Sprinter", "rarity": "Hard", "achievement_id": "sudoku_time_attack"},
    {"id": "sudoku_devotee", "label": "Daily Solver", "rarity": "Hard", "achievement_id": "sudoku_daily_streak_7"},
    {"id": "streak_hunter", "label": "Streak Hunter", "rarity": "Medium", "stat_key": "win_streak_best", "min_value": 3},
    {"id": "unstoppable", "label": "Unstoppable Force", "rarity": "Legendary", "stat_key": "win_streak_best", "min_value": 8},
    {"id": "veteran", "label": "Centurion", "rarity": "Hard", "stat_key": "games_played", "min_value": 100},
    {"id": "social_spark", "label": "Party Spark", "rarity": "Easy", "stat_key": "party_games", "min_value": 5},
    {"id": "quest_runner", "label": "Quest Runner", "rarity": "Medium", "stat_key": "quests_completed", "min_value": 10},
    {"id": "host_pro", "label": "Master Host", "rarity": "Hard", "stat_key": "rooms_hosted", "min_value": 15},
)

AVATAR_FRAMES: tuple[dict[str, Any], ...] = (
    {"id": "classic", "label": "Classic Slate", "rarity": "Easy", "min_level": 1},
    {"id": "cobalt", "label": "Cobalt Ring", "rarity": "Easy", "min_level": 2},
    {"id": "emerald", "label": "Emerald Felt", "rarity": "Easy", "min_level": 4},
    {"id": "amber", "label": "Amber Dice", "rarity": "Medium", "min_level": 6},
    {"id": "violet", "label": "Nebula Pulse", "rarity": "Medium", "min_level": 9},
    {"id": "crimson", "label": "High Roller", "rarity": "Hard", "min_level": 13},
    {"id": "gold", "label": "Champion Gold", "rarity": "Hard", "min_level": 17},
    {"id": "obsidian", "label": "Grandmaster Crown", "rarity": "Legendary", "min_level": 24},
    {"id": "midnight", "label": "Midnight Aura", "rarity": "Medium", "achievement_id": "night_owl"},
    {"id": "sunrise", "label": "Sunrise Glow", "rarity": "Medium", "achievement_id": "early_bird"},
    {"id": "matrix", "label": "Grid Perfection", "rarity": "Legendary", "achievement_id": "sudoku_expert_flawless"},
    {"id": "crowd", "label": "Full House Border", "rarity": "Medium", "achievement_id": "full_house"},
)


def build_achievement_registry() -> dict[str, AchievementDef]:
    """Build the full NexScore achievement registry across global, per-game, Sudoku, and specials."""
    registry: dict[str, AchievementDef] = {}

    def _add(ach: AchievementDef) -> None:
        registry[ach.id] = ach

    # 1. Global tiered achievements (I..X / I..V)
    global_configs: tuple[dict[str, Any], ...] = (
        {"stat_key": "games_played", "base_id": "games_played", "title": "Tabletop Voyager", "desc": "Complete {t} recorded game sessions.", "category": "Global", "thresholds": (1, 5, 10, 25, 50, 100, 200, 350, 500, 1000)},
        {"stat_key": "wins", "base_id": "wins", "title": "Victory Collector", "desc": "Win {t} recorded game sessions.", "category": "Global", "thresholds": (1, 3, 10, 25, 50, 100, 175, 250, 400, 750)},
        {"stat_key": "win_streak_best", "base_id": "win_streak", "title": "Hot Hand", "desc": "Reach a win streak of {t}.", "category": "Streaks", "thresholds": (2, 3, 5, 8, 12)},
        {"stat_key": "play_streak_best", "base_id": "play_streak", "title": "Consistent Player", "desc": "Maintain a play streak of {t} days.", "category": "Streaks", "thresholds": (2, 5, 7, 14, 30)},
        {"stat_key": "rooms_played", "base_id": "rooms_played", "title": "Hub Traveler", "desc": "Play in {t} Hub multiplayer rooms.", "category": "Multiplayer", "thresholds": (1, 5, 15, 30, 75)},
        {"stat_key": "rooms_hosted", "base_id": "rooms_hosted", "title": "Game Night Host", "desc": "Host {t} Hub multiplayer rooms.", "category": "Multiplayer", "thresholds": (1, 5, 15, 30, 75)},
        {"stat_key": "distinct_games", "base_id": "distinct_games", "title": "All-Rounder", "desc": "Play {t} distinct NexScore games.", "category": "Exploration", "thresholds": (3, 5, 10, 15, 20)},
        {"stat_key": "quests_completed", "base_id": "quests_completed", "title": "Daily Achiever", "desc": "Complete {t} daily quests.", "category": "Quests", "thresholds": (1, 5, 15, 35, 75)},
    )
    for cfg in global_configs:
        thresholds: tuple[int, ...] = cfg["thresholds"]
        for idx, th in enumerate(thresholds, start=1):
            difficulty, rarity, reward = _difficulty_for_tier(idx, len(thresholds))
            _add(
                AchievementDef(
                    id=f"{cfg['base_id']}_{idx}",
                    title=f"{cfg['title']} {roman_numeral(idx)}",
                    description=cfg["desc"].format(t=th),
                    category=cfg["category"],
                    difficulty=difficulty,
                    rarity=rarity,
                    exp_reward=reward,
                    threshold=th,
                    stat_key=cfg["stat_key"],
                )
            )

    # 2. Scoreboards (11)
    for gid, label in SCOREBOARD_GAMES:
        _add(AchievementDef(id=f"sb_{gid}_play", title=f"{label} Debut", description=f"Finish a {label} scoreboard match.", category="Scoreboards", difficulty="Easy", rarity="Easy", exp_reward=100, threshold=1, stat_key=f"game_{gid}_played", game_id=gid))
        _add(AchievementDef(id=f"sb_{gid}_win5", title=f"{label} Champion", description=f"Win 5 {label} matches.", category="Scoreboards", difficulty="Hard", rarity="Hard", exp_reward=300, threshold=5, stat_key=f"game_{gid}_wins", game_id=gid))

    # 3. Digital card/dice games (7)
    for gid, label in DIGITAL_GAMES:
        _add(AchievementDef(id=f"dg_{gid}_play", title=f"{label} Contender", description=f"Complete a {label} session.", category="Digital", difficulty="Easy", rarity="Easy", exp_reward=100, threshold=1, stat_key=f"game_{gid}_played", game_id=gid))
        _add(AchievementDef(id=f"dg_{gid}_win5", title=f"{label} Shark", description=f"Win 5 {label} sessions.", category="Digital", difficulty="Hard", rarity="Hard", exp_reward=320, threshold=5, stat_key=f"game_{gid}_wins", game_id=gid))

    # 4. Party decks (4)
    for gid, label in PARTY_DECK_GAMES:
        _add(AchievementDef(id=f"pd_{gid}_play", title=f"{label} Icebreaker", description=f"Play a {label} party deck session.", category="Party Decks", difficulty="Easy", rarity="Easy", exp_reward=90, threshold=1, stat_key=f"game_{gid}_played", game_id=gid))
        _add(AchievementDef(id=f"pd_{gid}_host5", title=f"{label} Life of the Party", description=f"Complete 5 {label} sessions.", category="Party Decks", difficulty="Medium", rarity="Medium", exp_reward=220, threshold=5, stat_key=f"game_{gid}_played", game_id=gid))

    # 5. Sudoku (4 variants + daily streak + no-mistake expert + time attack)
    for gid, label in SUDOKU_VARIANTS:
        _add(AchievementDef(id=f"{gid}_solve", title=f"{label} Solver", description=f"Solve a {label} puzzle.", category="Sudoku", difficulty="Easy", rarity="Easy", exp_reward=120, threshold=1, stat_key=f"game_{gid}_wins", game_id=gid))
    _add(AchievementDef(id="sudoku_daily_streak_7", title="Weekly Grid", description="Reach a 7-day Sudoku daily streak.", category="Sudoku", difficulty="Hard", rarity="Hard", exp_reward=400, threshold=7, stat_key="sudoku_daily_streak_best", game_id="sudoku"))
    _add(AchievementDef(id="sudoku_daily_streak_30", title="Monthly Grid Master", description="Reach a 30-day Sudoku daily streak.", category="Sudoku", difficulty="Legendary", rarity="Legendary", exp_reward=1200, threshold=30, stat_key="sudoku_daily_streak_best", game_id="sudoku"))
    _add(AchievementDef(id="sudoku_expert_flawless", title="Flawless Expert", description="Solve an Expert Sudoku with zero mistakes.", category="Sudoku", difficulty="Legendary", rarity="Legendary", exp_reward=800, game_id="sudoku"))
    _add(AchievementDef(id="sudoku_time_attack", title="Time Attack Sprinter", description="Beat Sudoku Time Attack under 3 minutes.", category="Sudoku", difficulty="Hard", rarity="Hard", exp_reward=450, game_id="sudoku"))

    # 6. Special & Easter-egg achievements
    _add(AchievementDef(id="night_owl", title="Night Owl", description="Finish a session between 00:00 and 04:00.", category="Special", difficulty="Medium", rarity="Medium", exp_reward=250, secret=True))
    _add(AchievementDef(id="early_bird", title="Early Bird", description="Finish a session between 05:00 and 07:00.", category="Special", difficulty="Medium", rarity="Medium", exp_reward=250, secret=True))
    _add(AchievementDef(id="comeback_kid", title="Comeback Kid", description="Win a match after trailing behind.", category="Special", difficulty="Hard", rarity="Hard", exp_reward=350, secret=True))
    _add(AchievementDef(id="full_house", title="Full House", description="Complete a session with 6 or more players.", category="Special", difficulty="Medium", rarity="Medium", exp_reward=300))
    _add(AchievementDef(id="cross_platform", title="Cross-Platform Crew", description="Play a room spanning multiple device platforms.", category="Special", difficulty="Hard", rarity="Hard", exp_reward=350))
    _add(AchievementDef(id="max_level_reach", title="Legend of NexScore", description="Reach Level 25 or higher.", category="Special", difficulty="Legendary", rarity="Legendary", exp_reward=1500))

    return registry


def get_total_available_exp(registry: dict[str, AchievementDef]) -> int:
    """Return total EXP grantable from all registered achievements."""
    return sum(ach.exp_reward for ach in registry.values())


def _is_unlocked(spec: dict[str, Any], level: int, unlocked_ids: set[str], stats: dict[str, Any]) -> bool:
    if "min_level" in spec:
        return level >= int(spec["min_level"])
    if "achievement_id" in spec:
        return str(spec["achievement_id"]) in unlocked_ids
    if "stat_key" in spec and "min_value" in spec:
        return int(stats.get(str(spec["stat_key"]), 0) or 0) >= int(spec["min_value"])
    return False


def compute_unlocked_titles(level: int, unlocked_ids: set[str], stats: dict[str, Any]) -> list[dict[str, Any]]:
    """Return all unlocked title entries for the given player state."""
    return [dict(spec) for spec in UNLOCKABLE_TITLES if _is_unlocked(spec, level, unlocked_ids, stats)]


def compute_unlocked_frames(level: int, unlocked_ids: set[str], stats: dict[str, Any]) -> list[dict[str, Any]]:
    """Return all unlocked avatar frame entries for the given player state."""
    return [dict(spec) for spec in AVATAR_FRAMES if _is_unlocked(spec, level, unlocked_ids, stats)]
