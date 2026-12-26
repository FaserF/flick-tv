# SPDX-License-Identifier: GPL-3.0-only
"""Canonical 3-preset registry mirroring core/faserf-common LauncherPreset.kt.

Zero secrets, zero private URLs, zero personal names/cities, and zero IPs.
"""

from __future__ import annotations

from copy import deepcopy
from typing import Any

PRESET_IDS: tuple[str, ...] = ("minimal_standalone", "default", "faserf_default")

_MINIMAL_AUTOMATIONS: list[dict[str, Any]] = [
    {
        "id": "night_battery_saver",
        "name": "Night Battery Saver (22:30)",
        "enabled": True,
        "deviceType": "android",
        "category": "energy",
        "requiresHa": False,
        "triggers": [{"type": "time", "params": {"time": "22:30"}}],
        "actions": [{"type": "battery_saver", "params": {"enable": "true"}}],
    },
    {
        "id": "gaming_dnd_mute",
        "name": "Gaming DND & Distraction Mute",
        "enabled": True,
        "deviceType": "android",
        "category": "focus",
        "requiresHa": False,
        "triggers": [{"type": "event", "params": {"eventName": "game_launched"}}],
        "actions": [{"type": "dnd_mode", "params": {"enable": "true"}}],
    },
]

_DEFAULT_AUTOMATIONS: list[dict[str, Any]] = [
    {
        "id": "morning_alarm_wakeup",
        "name": "Morning Alarm Wakeup",
        "enabled": True,
        "deviceType": "hybrid",
        "category": "routine",
        "requiresHa": True,
        "triggers": [{"type": "alarm_clock", "params": {"event": "ringing"}}],
        "actions": [
            {"type": "ha_call", "params": {"service": "cover.set_cover_position", "entity_id": "cover.living_room_blinds", "position": 35}},
            {"type": "ha_call", "params": {"service": "light.turn_on", "entity_id": "light.bedroom_lamp", "brightness_pct": 35}},
        ],
    },
    {
        "id": "home_away_ringer_ha",
        "name": "Home / Away Ringer & Presence Sync",
        "enabled": True,
        "deviceType": "android",
        "category": "presence",
        "requiresHa": True,
        "triggers": [{"type": "wifi_presence", "params": {}}],
        "actions": [
            {"type": "ringer_mode", "params": {"home": "silent", "away": "vibrate"}},
            {"type": "ha_call", "params": {"service": "input_boolean.turn_on", "entity_id": "input_boolean.home_mode"}},
        ],
    },
    {
        "id": "cinema_lighting_sync",
        "name": "Cinema / Media Lighting Sync",
        "enabled": True,
        "deviceType": "hybrid",
        "category": "media",
        "requiresHa": True,
        "triggers": [{"type": "ha_state", "params": {"entity_id": "media_player.living_room_tv", "state": "playing"}}],
        "actions": [
            {"type": "ha_call", "params": {"service": "light.turn_on", "entity_id": "light.tv_backlight", "brightness_pct": 30}},
        ],
    },
    {
        "id": "doorbell_distinct_chime",
        "name": "Doorbell Distinct Chime",
        "enabled": True,
        "deviceType": "android",
        "category": "home",
        "requiresHa": True,
        "triggers": [{"type": "ha_state", "params": {"entity_id": "binary_sensor.front_doorbell", "state": "on"}}],
        "actions": [{"type": "play_custom_sound", "params": {"preset": "doorbell_chime", "bypass_silent": True}}],
    },
]

_FASERF_EXTRA_AUTOMATIONS: list[dict[str, Any]] = [
    {
        "id": "incoming_call_alert",
        "name": "Incoming Call Alert & Media Pause",
        "enabled": True,
        "deviceType": "hybrid",
        "category": "comms",
        "requiresHa": True,
        "triggers": [{"type": "event", "params": {"eventName": "incoming_call"}}],
        "actions": [
            {"type": "ha_call", "params": {"service": "media_player.media_pause", "entity_id": "media_player.living_room_tv"}},
        ],
    },
    {
        "id": "smart_charging_otp",
        "name": "Smart Charging Sync & 2FA OTP Clipboard",
        "enabled": True,
        "deviceType": "android",
        "category": "utility",
        "requiresHa": True,
        "triggers": [{"type": "event", "params": {"eventName": "sms_security_code"}}],
        "actions": [
            {"type": "clipboard", "params": {}},
            {"type": "ha_call", "params": {"endpoint": "/api/states/sensor.phone_charging", "payload": {"state": "charging"}}},
        ],
    },
    {
        "id": "lost_phone_ring",
        "name": "Lost Phone Unmute & Ring",
        "enabled": True,
        "deviceType": "android",
        "category": "utility",
        "requiresHa": False,
        "triggers": [{"type": "event", "params": {"eventName": "sms_find_phone"}}],
        "actions": [{"type": "audio_unmute", "params": {"stream": "ring"}}],
    },
    {
        "id": "auto_private_dns_switch",
        "name": "Auto Private-DNS Switch",
        "enabled": True,
        "deviceType": "android",
        "category": "network",
        "requiresHa": False,
        "triggers": [{"type": "network_change", "params": {}}],
        "actions": [{"type": "private_dns_mode", "params": {"home": "off", "away": "hostname"}}],
    },
]

_FASERF_AUTOMATIONS: list[dict[str, Any]] = [
    *_DEFAULT_AUTOMATIONS,
    *_MINIMAL_AUTOMATIONS,
    *_FASERF_EXTRA_AUTOMATIONS,
]

PRESETS: dict[str, dict[str, Any]] = {
    "minimal_standalone": {
        "id": "minimal_standalone",
        "title": "Minimal Standalone",
        "features": {
            "media": False,
            "hermes": False,
            "webhooks": False,
            "calls": False,
            "finance": False,
            "ocr": False,
            "shop": False,
        },
        "plugin_defaults": {
            "omnidesk-peripherals": False,
            "switchcraft": False,
            "morphe": False,
            "nexscore": False,
        },
        "client_defaults": {
            "common": {
                "active_preset": "minimal_standalone",
                "hide_unavailable_features": True,
                "topic_prefix": "smarthome",
                "media_hub_native_enabled": False,
                "hermes_hub_enabled": False,
                "agy_plugin_enabled": False,
                "virtual_android_enabled": False,
                "streaming_hub_enabled": False,
                "messaging_hub_enabled": False,
                "google_home_enabled": False,
                "app_store_enabled": True,
            },
            "tv": {"tv_home_tab_enabled": False, "tv_media_tab_enabled": False, "tv_hermes_tab_enabled": False},
            "phone": {"forward_phone_notifications": False},
            "desktop": {"omnidesk_enabled": False, "lighting_room_profile": "living_room"},
            "web": {"hide_unavailable_features": True},
        },
        "smarthome_entities": {},
        "automations": _MINIMAL_AUTOMATIONS,
    },
    "default": {
        "id": "default",
        "title": "Default",
        "features": {
            "media": True,
            "hermes": False,
            "webhooks": True,
            "calls": False,
            "finance": False,
            "ocr": False,
            "shop": False,
        },
        "plugin_defaults": {
            "omnidesk-peripherals": False,
            "switchcraft": False,
            "morphe": False,
            "nexscore": False,
        },
        "client_defaults": {
            "common": {
                "active_preset": "default",
                "hide_unavailable_features": False,
                "topic_prefix": "smarthome",
                "media_hub_native_enabled": True,
                "hermes_hub_enabled": False,
                "agy_plugin_enabled": False,
                "virtual_android_enabled": False,
                "streaming_hub_enabled": True,
                "messaging_hub_enabled": False,
                "google_home_enabled": True,
                "app_store_enabled": True,
            },
            "tv": {"tv_home_tab_enabled": True, "tv_media_tab_enabled": True, "tv_hermes_tab_enabled": False},
            "phone": {"forward_phone_notifications": False},
            "desktop": {"omnidesk_enabled": False, "lighting_room_profile": "living_room"},
            "web": {"hide_unavailable_features": False},
        },
        "smarthome_entities": {
            "living_room_light": "light.living_room",
            "living_room_climate": "climate.living_room",
            "tv_remote": "remote.living_room_tv",
            "weather": "weather.home",
        },
        "automations": _DEFAULT_AUTOMATIONS,
    },
    "faserf_default": {
        "id": "faserf_default",
        "title": "FaserF Default",
        "features": {
            "media": True,
            "hermes": True,
            "webhooks": True,
            "calls": True,
            "finance": True,
            "ocr": True,
            "shop": True,
        },
        "plugin_defaults": {
            "omnidesk-peripherals": True,
            "switchcraft": True,
            "morphe": True,
            "nexscore": True,
            "ha-mydealz-deals": True,
            "ha-foodsharing-alerts": True,
            "ha-mail-hub-notify": True,
            "ha-kadermanager-events": True,
        },
        "client_defaults": {
            "common": {
                "active_preset": "faserf_default",
                "hide_unavailable_features": False,
                "topic_prefix": "faserf",
                "ha_dashboard_path": "dashboard-home",
                "ha_screensaver_path": "dashboard-tv-screensaver",
                "use_ha_webview_dream": True,
                "media_hub_native_enabled": True,
                "media_hub_mini_player_enabled": True,
                "media_hub_screensaver_lyrics_enabled": True,
                "media_hub_cover_ambilight_enabled": True,
                "cinema_icon_enabled": True,
                "video_icon_enabled": True,
                "shorts_icon_enabled": True,
                "hide_managed_media_icons": True,
                "hermes_hub_enabled": True,
                "hermes_icon_enabled": True,
                "omniroute_model": "auto/fast",
                "omniroute_fallback_enabled": True,
                "pixel_ai_prefer_local": True,
                "agy_plugin_enabled": True,
                "virtual_android_enabled": True,
                "streaming_hub_enabled": True,
                "messaging_hub_enabled": True,
                "messaging_tv_privacy_mode": True,
                "google_home_enabled": True,
                "google_home_gemini_voice_enabled": True,
                "google_home_source_mode": "merged",
                "app_store_enabled": True,
                "update_include_ha_fleet": True,
                "crossfade_s": 2,
                "gapless_preload": True,
                "sponsorblock_enabled": True,
                "dynamic_color_enabled": True,
                "dbf_walk_time_minutes": 5,
                "dbf_auto_location_enabled": True,
            },
            "tv": {
                "tv_home_tab_enabled": True,
                "tv_media_tab_enabled": True,
                "tv_hermes_tab_enabled": True,
                "tv_widgets_tab_enabled": True,
                "smarttube_pkg": "org.smarttube.stable",
                "video_backend_preference": "SMARTTUBE",
                "jellyfin_client_package": "org.jellyfin.androidtv",
                "custom_tv_input_names_enabled": True,
            },
            "phone": {
                "video_backend_preference": "MORPHE_YOUTUBE",
                "phone_remote_haptics": True,
                "forward_phone_notifications": True,
                "forwarded_app_allowlist": (
                    "com.whatsapp,org.telegram.messenger,org.thoughtcrime.securesms,"
                    "chat.rocket.android,io.homeassistant.companion.android"
                ),
            },
            "desktop": {"omnidesk_enabled": True, "lighting_room_profile": "living_room"},
            "web": {"hide_unavailable_features": False},
        },
        "smarthome_entities": {
            "living_room_light": "light.floor_lamp_main",
            "tv_backlight": "light.tv_backlight",
            "couch_leds": "light.couch_leds",
            "living_room_climate": "climate.living_room",
            "tv_remote": "remote.living_room_tv",
            "media_player": "media_player.living_room_tv",
            "weather": "weather.home",
            "power_watts": "sensor.home_power_watts",
            "primary_pc_power": "input_boolean.workstation_power",
            "doorbell": "binary_sensor.front_doorbell",
            "washing_machine": "sensor.washing_machine_mode",
            "commute": "sensor.commute_departures",
        },
        "automations": _FASERF_AUTOMATIONS,
    },
}


def normalize_preset_id(raw: str | None) -> str:
    norm = (raw or "").strip().lower()
    return norm if norm in PRESETS else "default"


def get_preset(preset_id: str | None) -> dict[str, Any]:
    return deepcopy(PRESETS[normalize_preset_id(preset_id)])
