"""Route aggregator for legacy Hermes media sync and music API compatibility."""

from __future__ import annotations

from aiohttp import web

from .media_sync import media_sync_routes
from .music_catalog import music_catalog_routes
from .music_engine import music_routes
from .music_ext_updater import music_ext_updater_routes
from .music_extensions import music_ext_routes
from .music_features import music_features_routes
from .music_library import music_library_routes
from .music_tv_sync import music_tv_routes

ALL_MEDIA_MUSIC_ROUTE_TABLES: tuple[web.RouteTableDef, ...] = (
    media_sync_routes,
    music_catalog_routes,
    music_routes,
    music_ext_updater_routes,
    music_ext_routes,
    music_features_routes,
    music_library_routes,
    music_tv_routes,
)


def register_media_music_routes(app: web.Application) -> None:
    """Register all 44 media sync and music compatibility routes on ``app``."""
    for table in ALL_MEDIA_MUSIC_ROUTE_TABLES:
        app.router.add_routes(table)
