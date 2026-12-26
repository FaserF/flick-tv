"""Tests for the modular Update Engine v2 REST API and HA loop prevention."""

from __future__ import annotations

from aiohttp import web
from aiohttp.test_utils import AioHTTPTestCase
from faserf_update_core import (
    CATEGORY_APPS,
    CATEGORY_HOME_ASSISTANT,
    ManagedUpdateItem,
    UpdateActionResult,
    UpdateCategoryMeta,
    UpdateEngine,
    UpdateProviderCapabilities,
)

from server.hermes_hub import update_engine_api


class _FakeProvider:
    def __init__(self, pid: str, origin: str, items: list[ManagedUpdateItem]) -> None:
        self.provider_id = pid
        self.display_name = pid
        self.origin = origin
        self.categories = [UpdateCategoryMeta(id=CATEGORY_APPS, label="Apps")]
        self._items = items

    def capabilities(self) -> UpdateProviderCapabilities:
        return UpdateProviderCapabilities(can_install=True, can_skip=True, supports_backup=True, supports_release_notes=True)

    async def check_updates(self, context: dict) -> list[ManagedUpdateItem]:
        return list(self._items)

    async def install_update(self, item: ManagedUpdateItem, *, backup: bool | None = None, version: str | None = None) -> UpdateActionResult:
        return UpdateActionResult(ok=True, message=f"installed:{item.id}:backup={backup}")

    async def skip_update(self, item: ManagedUpdateItem) -> UpdateActionResult:
        return UpdateActionResult(ok=True, message=f"skipped:{item.id}")

    async def clear_skip(self, item: ManagedUpdateItem) -> UpdateActionResult:
        return UpdateActionResult(ok=True, message=f"cleared:{item.id}")

    async def cancel_update(self, item: ManagedUpdateItem) -> UpdateActionResult:
        return UpdateActionResult(ok=True)

    async def refresh_item(self, item: ManagedUpdateItem) -> ManagedUpdateItem | None:
        return item

    async def fetch_release_notes(self, item: ManagedUpdateItem) -> str | None:
        return "## Full Changelog\n- Item A"


class TestUpdateEngineApi(AioHTTPTestCase):
    async def get_application(self) -> web.Application:
        engine = UpdateEngine()
        engine.register_provider(
            _FakeProvider(
                "update-source-apps",
                "server",
                [ManagedUpdateItem("smarttube", "hub", "Hub", "SmartTube", category=CATEGORY_APPS, has_update=True)],
            )
        )
        engine.register_provider(
            _FakeProvider(
                "update-source-homeassistant",
                "homeassistant",
                [
                    ManagedUpdateItem(
                        "update.ha_core",
                        "ha",
                        "Home Assistant",
                        "HA Core",
                        category=CATEGORY_HOME_ASSISTANT,
                        origin="homeassistant",
                        has_update=True,
                        supports_backup=True,
                        supports_release_notes=True,
                    )
                ],
            )
        )
        await engine.check_all({})
        update_engine_api.set_update_engine(engine)

        app = web.Application()
        app.router.add_routes(update_engine_api.update_engine_routes)
        return app

    async def test_items_and_ha_loop_exclusion(self) -> None:
        from unittest.mock import patch

        unauth_resp = await self.client.get("/api/v1/updates/items")
        assert unauth_resp.status == 401

        with patch.object(update_engine_api, "request_user", return_value="owner"):
            resp = await self.client.get("/api/v1/updates/items")
            assert resp.status == 200
            data = await resp.json()
            assert {i["id"] for i in data["items"]} == {"smarttube", "update.ha_core"}

            export_resp = await self.client.get("/api/v1/updates/items?exclude_ha=true")
            assert export_resp.status == 200
            export_data = await export_resp.json()
            assert [i["id"] for i in export_data["items"]] == ["smarttube"]

    async def test_release_notes_and_unauthenticated_install_guard(self) -> None:
        from unittest.mock import patch

        unauth_notes = await self.client.get("/api/v1/updates/items/update.ha_core/release-notes")
        assert unauth_notes.status == 401

        with patch.object(update_engine_api, "request_user", return_value="owner"):
            notes_resp = await self.client.get("/api/v1/updates/items/update.ha_core/release-notes")
            assert notes_resp.status == 200
            notes = await notes_resp.json()
            assert "Full Changelog" in notes["release_notes"]

        unauth_resp = await self.client.post("/api/v1/updates/items/update.ha_core/install", json={"backup": True})
        assert unauth_resp.status == 401
