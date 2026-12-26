# SPDX-License-Identifier: GPL-3.0-only
"""Morphe / AutoMorph backend package integrated into Smart Home Launcher Hub."""

from .core_loader import get_morphe_config, is_morphe_enabled, load_morphe_core
from .routes import build_morphe_router

__all__ = [
    "build_morphe_router",
    "get_morphe_config",
    "is_morphe_enabled",
    "load_morphe_core",
]
