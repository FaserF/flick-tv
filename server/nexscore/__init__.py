# SPDX-License-Identifier: GPL-3.0-only
"""NexScore Hub native backend package integrated into Smart Home Launcher Hub."""

from .core import (
    DECK_IDS,
    get_decks_dir,
    get_nexscore_data_dir,
    is_nexscore_enabled,
    list_decks,
    load_deck,
)
from .rooms import NexScoreRoomManager
from .routes import build_nexscore_router
from .sync_store import SYNC_COLLECTIONS, NexScoreSyncStore
from .volleyball_pdf import VALID_RULESETS, generate_volleyball_pdf

__all__ = [
    "DECK_IDS",
    "SYNC_COLLECTIONS",
    "VALID_RULESETS",
    "NexScoreRoomManager",
    "NexScoreSyncStore",
    "build_nexscore_router",
    "generate_volleyball_pdf",
    "get_decks_dir",
    "get_nexscore_data_dir",
    "is_nexscore_enabled",
    "list_decks",
    "load_deck",
]
