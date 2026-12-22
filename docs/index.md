# Smart Home Launcher Documentation

Welcome to **Smart Home Launcher** (`de.fabiseitz.launcher`) — a unified Android TV & Google TV launcher integrating Home Assistant MQTT Auto-Discovery, Hermes Agent, Revera Media Hub, Jellyfin/IPTV, Seerr, SmartTube, and Plezy.

## Navigation Tabs

- **For you:** Live Hero Continue Watching (Watch Next + Preview Channels), dynamic 12-app dock, and `All Apps`.
- **Movies & TV:** Native Jellyfin Continue Watching, Jellyfin IPTV Live TV + EPG, Seerr discovery/requests, SmartTube, and Plezy.
- **Home Assistant:** Interactive HA entities, scenes, status summary, and one-click HA Kiosk Dashboard launcher.
- **Hermes:** Device vitals (RAM/storage/Android version), download/APK inspector, and screensaver controls (`HermesTvDreamService` — HA WebView kiosk default with 30s ambient fallback).
- **Apps:** Full installed + virtual app grid with `Pin to Home` / `Move to All Apps`.

## Dynamic 12-App Default Layout

| Slot | Default App (Fallback Order) |
|---|---|
| 1 | Launcher Virtual App (3-way: Android System Settings, Hermes Agent, Launcher Settings) |
| 2 | SmartTube → YouTube |
| 3 | Plezy → Jellyfin → Emby → Plex → Netflix |
| 4 | Spotify |
| 5 | Disney+ |
| 6 | Prime Video |
| 7 | Google Play Store Virtual App |
| 8 | ZDF |
| 9 | ARD |
| 10 | Twitch |
| 11 | SoundCloud |
| 12 | YouTube Music |

All remaining apps appear under **All Apps** by default and can be pinned/unpinned anytime.

## Setup

Install the signed APK from [GitHub Actions](https://github.com/FaserF/smarthome-launcher/actions/workflows/build.yml) or Releases, grant overlay / notification listener / usage stats / accessibility permissions, and configure runtime credentials dynamically (zero hardcoding):

```bash
adb shell am broadcast -a de.fabiseitz.launcher.CONFIG_CMD \
  -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  --es cmd apply_json \
  --es json '{"mqtt_host":"<broker-ip>","mqtt_port":1883,"ha_url":"http://<ha-host>:8123"}'
```

## MQTT Auto-Discovery & 4 Managed Updates

Publishes a single unified Home Assistant device with `notify` (overlay + native Notification Center), `media_player`, `remote`, `text`, `button`, `sensor`, `binary_sensor`, and 4 actionable `update` entities:

1. **Android TV OS Update** (`update/{id}_update_os`)
2. **Launcher Update** (`update/{id}_update_launcher` — signed GitHub Releases self-update)
3. **SmartTube Update** (`update/{id}_update_smarttube`)
4. **Google Play Store Updates** (`update/{id}_update_play_store` — aggregated batch updater)

## Logging & Diagnostics

Follows the `FaserF/repo-template` v8 unified redacted logging contract (`FaserfLogger`):

```bash
adb shell am broadcast -a de.fabiseitz.launcher.CONFIG_CMD \
  -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  --es cmd dump_logs
```

## Credits

Built on MIT-licensed upstream [alphasixtyfive/flick-tv](https://github.com/alphasixtyfive/flick-tv). Maintained by [@FaserF](https://github.com/FaserF).
