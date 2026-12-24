# SPDX-License-Identifier: GPL-3.0-only
"""Lightweight Jellyfin subset mock server for Windows CI and offline E2E runs."""

from __future__ import annotations

from aiohttp import web

MOCK_USER_ID = "e2e-jf-user-0001"
MOCK_TOKEN = "e2e-jf-token-0001"
_JF_USERS = "/" + "Users"

MOCK_ITEMS = [
    {
        "Id": "jf-movie-1",
        "Name": "Sample Movie",
        "Type": "Movie",
        "ProductionYear": 2026,
        "RunTimeTicks": 1200000000,
        "Overview": "Synthetic E2E movie item with English and CJK subtitles.",
        "MediaStreams": [
            {"Type": "Video", "Codec": "h264", "Width": 640, "Height": 360},
            {"Type": "Audio", "Codec": "aac", "Language": "eng"},
            {"Type": "Subtitle", "Codec": "subrip", "Language": "eng", "DisplayTitle": "English"},
            {"Type": "Subtitle", "Codec": "subrip", "Language": "zho", "DisplayTitle": "Chinese (CJK)"},
        ],
    },
    {
        "Id": "jf-ep-1",
        "Name": "Sample Episode S01E01",
        "SeriesName": "Sample Series",
        "Type": "Episode",
        "IndexNumber": 1,
        "ParentIndexNumber": 1,
        "RunTimeTicks": 600000000,
    },
    {
        "Id": "jf-track-1",
        "Name": "Test Track",
        "Album": "Test Album",
        "Artists": ["Test Artist"],
        "Type": "Audio",
        "RunTimeTicks": 20000000,
    },
]


def build_jellyfin_mock_app() -> web.Application:
    app = web.Application()

    async def public_info(_req: web.Request) -> web.Response:
        return web.json_response(
            {
                "Id": "e2e-jellyfin-server",
                "ServerName": "E2E Mock Jellyfin",
                "Version": "10.10.0",
                "StartupWizardCompleted": True,
            }
        )

    async def authenticate(req: web.Request) -> web.Response:
        body = await req.json()
        username = str(body.get("Username") or "")
        password = str(body.get("Pw") or "")
        if password == "wrong-password" or not username:
            return web.json_response({"error": "Invalid credentials"}, status=401)
        return web.json_response(
            {
                "User": {"Id": MOCK_USER_ID, "Name": username},
                "AccessToken": MOCK_TOKEN,
                "ServerId": "e2e-jellyfin-server",
            }
        )

    async def views(_req: web.Request) -> web.Response:
        return web.json_response(
            {
                "Items": [
                    {"Id": "lib-movies", "Name": "Movies", "CollectionType": "movies"},
                    {"Id": "lib-shows", "Name": "Shows", "CollectionType": "tvshows"},
                    {"Id": "lib-music", "Name": "Music", "CollectionType": "music"},
                ],
                "TotalRecordCount": 3,
            }
        )

    async def items(req: web.Request) -> web.Response:
        include_types = req.query.get("IncludeItemTypes", "")
        search_term = req.query.get("SearchTerm", "").lower()
        filtered = list(MOCK_ITEMS)
        if include_types:
            wanted = {t.strip().lower() for t in include_types.split(",") if t.strip()}
            filtered = [i for i in filtered if i["Type"].lower() in wanted]
        if search_term:
            filtered = [i for i in filtered if search_term in i["Name"].lower()]
        return web.json_response({"Items": filtered, "TotalRecordCount": len(filtered)})

    async def item_detail(req: web.Request) -> web.Response:
        item_id = req.match_info["item_id"]
        for item in MOCK_ITEMS:
            if item["Id"] == item_id:
                return web.json_response(item)
        return web.json_response({"error": "Not found"}, status=404)

    async def playback_info(req: web.Request) -> web.Response:
        item_id = req.match_info["item_id"]
        return web.json_response(
            {
                "PlaySessionId": f"e2e-session-{item_id}",
                "MediaSources": [
                    {
                        "Id": item_id,
                        "Protocol": "Http",
                        "Container": "mp4",
                        "DirectStreamUrl": f"/Videos/{item_id}/stream?static=true",
                    }
                ],
            }
        )

    async def live_tv_channels(_req: web.Request) -> web.Response:
        return web.json_response(
            {
                "Items": [{"Id": "ch-1", "Name": "E2E News HD", "Number": "1", "Type": "TvChannel"}],
                "TotalRecordCount": 1,
            }
        )

    async def stream_stub(_req: web.Request) -> web.Response:
        return web.Response(body=b"\x00\x00\x00\x18ftypmp42", content_type="video/mp4")

    app.router.add_get("/System/Info/Public", public_info)
    app.router.add_post(f"{_JF_USERS}/AuthenticateByName", authenticate)
    app.router.add_get(f"{_JF_USERS}/{{user_id}}/Views", views)
    app.router.add_get(f"{_JF_USERS}/{{user_id}}/Items", items)
    app.router.add_get(f"{_JF_USERS}/{{user_id}}/Items/{{item_id}}", item_detail)
    app.router.add_get("/Items/{item_id}", item_detail)
    app.router.add_post("/Items/{item_id}/PlaybackInfo", playback_info)
    app.router.add_get("/LiveTv/Channels", live_tv_channels)
    app.router.add_get("/Videos/{item_id}/stream", stream_stub)
    app.router.add_get("/Audio/{item_id}/stream", stream_stub)
    return app
