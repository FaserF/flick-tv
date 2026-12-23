# Smart Home Launcher Documentation

Welcome to **Smart Home Launcher** (`de.fabiseitz.launcher`) — a universal All-in-One launcher for **Android TV / Google TV (Android 11+)** and **Android Smartphones (Android 12–17+)** integrating Home Assistant MQTT Auto-Discovery, Hermes Agent, Revera Media Hub, Jellyfin/IPTV, Seerr, SmartTube, and Plezy.

## TV Navigation Tabs

- **For you:** Live Smart Feed (HA-first briefing, optional Hermes Hub & OmniRoute AI, scannable QR modals), dynamic 13-app dock, `Continue watching` with source app badges + `% · min left` + progress bars, Projectivy-style active-row zoom, and 12s idle fade.
- **Movies & TV:** Dynamic **Cinema Hero Spotlight** with single-scroll Leanback rows for Jellyfin Continue Watching, Seerr trending & 1-click requests, Live TV / IPTV, inline Revera Audio/DJ Mix controls, and native TV players.
- **Home Assistant:** Live REST API entity grid with room/domain filters (`Active`, `Lights`, `Switches`, `Scenes`, `All`), optimistic toggles, QR Sign-In, and HA Kiosk Dashboard launcher.
- **Hermes AI:** TV-first Command Center with 1-click prompt chips (`Evening Briefing`, `Lights Status`, `Fleet Health`, `Movie Pick`, `Start Screensaver`), readable glass response panel, and compact vitals strip (`CPU`, `RAM`, `Free`, `Network`).
- **Apps:** Full installed + virtual app grid with `All`, `Pinned on Home`, `Virtual Apps`, and `In All Apps` filters.

### TV Remote Shortcuts (Projectivy-Style)

- **`HOME` while in Launcher:** Switches to `For you` and focuses the first app in `Your apps`.
- **Double-`BACK` inside a row:** Scrolls back to index `0` of the focused row.
- **Double-`BACK` at row index `0`:** Launches the screensaver (`HermesTvDreamService` via `Somnambulator`).

## Smartphone Shell (Pixel 17-Style)

- Edge-to-edge WindowInsets with Android 12+ Material You dynamic Monet colors and 120+ Hz refresh rate support.
- Multi-page `HorizontalPager` workspace with Page `0` hosting native Android `AppWidgetHost` widgets (`+ Add Widget` picker & long-press remove).
- Curated 5-slot Hotseat (`Phone`, `Messages`, `Chrome`, `Camera`, `Media Hub`), customizable via long-press.
- Swipe-up All Apps drawer with search, smart suggested row, alphabet fast-scroller, and long-press actions (`Add/Remove Home`, `Pin/Remove Dock`, `App info`, `Uninstall`).
- Built-in **`TV Remote`** virtual app (`virtual.faserf.tvremote`), opt-in phone-to-TV notification forwarding, and URL handoff.

## Dynamic Default App Layout (TV)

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
| 13 | Media Hub Virtual App |

All remaining apps appear under **All Apps** by default and can be pinned/unpinned anytime.

## Setup

Install the signed APK from [GitHub Actions](https://github.com/FaserF/smarthome-launcher/actions/workflows/build.yml) or Releases, grant overlay / notification listener / usage stats / accessibility permissions, and configure runtime credentials dynamically (zero hardcoding):

```bash
adb shell am broadcast -a de.fabiseitz.launcher.CONFIG_CMD \
  -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  --es cmd apply_json \
  --es json '{"mqtt_host":"<broker-ip>","mqtt_port":1883,"ha_url":"http://<ha-host>:8123"}'
```

## Wallpapers

Unified launcher & screensaver wallpaper store supports `All`, `Bing`, `Unsplash`, `Wikimedia`, `NASA`, `Pexels`, `Reddit`, `Local`, `URL`, and dynamic `Seerr` recommendations.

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
  --es cmd dump_log_counts
```

## Credits

Built on MIT-licensed upstream [alphasixtyfive/flick-tv](https://github.com/alphasixtyfive/flick-tv). UX inspired by Google TV, Pixel Launcher, and Projectivy Launcher. Maintained by [@FaserF](https://github.com/FaserF).
