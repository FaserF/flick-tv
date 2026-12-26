# SPDX-License-Identifier: GPL-3.0-only
"""NexScore Hub native backend package integrated into Smart Home Launcher Hub."""

from .core import (
    DECK_IDS,
    DEFAULT_NEXSCORE_OPTIONS,
    get_decks_dir,
    get_nexscore_data_dir,
    get_nexscore_options,
    is_nexscore_enabled,
    is_nexscore_gamification_enabled,
    list_decks,
    load_deck,
)
from .gamification import EXP_FACTOR, NexScoreGamificationService
from .rooms import NexScoreRoomManager
from .routes import build_nexscore_router
from .sync_store import SYNC_COLLECTIONS, NexScoreSyncStore, merge_gamification_records
from .volleyball_pdf import VALID_RULESETS, generate_volleyball_pdf

__all__ = [
    "DECK_IDS",
    "DEFAULT_NEXSCORE_OPTIONS",
    "EXP_FACTOR",
    "SYNC_COLLECTIONS",
    "VALID_RULESETS",
    "NexScoreGamificationService",
    "NexScoreRoomManager",
    "NexScoreSyncStore",
    "build_nexscore_router",
    "generate_volleyball_pdf",
    "get_decks_dir",
    "get_nexscore_data_dir",
    "get_nexscore_options",
    "is_nexscore_enabled",
    "is_nexscore_gamification_enabled",
    "list_decks",
    "load_deck",
    "merge_gamification_records",
]
