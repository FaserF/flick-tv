# Smart Home Launcher Documentation

> **Project Notice (Personal & Vibe-Coded):** This project is **vibe-coded** and built for Fabian's own private Smart Home at home. You are welcome to freely use it, fork it, and let your own AI customize or extend it — **no support and no feature requests are offered**; only clean, universal Pull Requests are accepted.

Welcome to **Smart Home Launcher** (`de.fabiseitz.launcher`, `GPL-3.0-only`) — a universal All-in-One launcher for **Android TV / Google TV**, **Android Smartphones**, and **Windows Desktop** integrating Home Assistant MQTT Auto-Discovery, Hermes Agent, Cinema (`libmpv`), Native Multi-Provider Music Hub, and a 4-tier Video Bridge.

## Core-6 Virtual Apps

- **Settings (`faserf-app://settings`):** Unified adaptive settings covering OS, Launcher, ~49 V3 Cinema settings, Subtitles, Video Bridge priority, Servers & Cast paired devices, **Store & Plugins** (`faserf-app://store`), Music Hub, Hermes, and GPL-3.0 Credits.
- **Remote Control (`faserf-app://tv_remote`):** Dual-transport TV companion (`:8765` WebSocket + Wireless ADB / loopback `127.0.0.1:5555`), Safety Rule 1 debloat, files, and tweaks.
- **Cinema (`faserf-app://cinema`):** Native `libmpv` playback (`:player` process), multi-server Jellyfin & Emby vault, Live TV 2D EPG, Seerr 4K/per-season requests, Trickplay, Skip Intro/Credits, and offline downloads.
- **Music (`faserf-app://music`):** 100% native multi-provider audio across Spotify, YouTube Music, Jellyfin/Emby, SoundCloud, and Radio with gapless dual-deck playback, synced lyrics, SponsorBlock auto-skip, and Cast Queue.
- **Video (`faserf-app://video`):** 4-tier priority bridge (`SmartTube → Morphe YouTube → ReVanced YouTube → Official YouTube`) with Preview Channels, signed-in instant search, and `finish_on_ended=true` trailers.
- **Hermes (`faserf-app://hermes`):** Command Center and 13 interactive adaptive virtual apps.

## TV Navigation Tabs

- **For you:** Smart Feed, dynamic home dock, `Continue watching`, and `For You` recommendations.
- **Movies & TV:** Hero Spotlight with Jellyfin/Emby Continue Watching, Seerr trending & requests, and native Cinema playback.
- **Home Assistant:** Live REST entity grid with room/domain filters, optimistic toggles, and HA Kiosk Dashboard launcher.
- **Screensaver & Dynamic Wallpapers:** [Dynamic Media Wallpapers, Auto-Dimming & Rich Widgets](screensaver-and-dynamic-wallpaper.md) (`DreamService`, `FLAG_LOCK`, native `WallpaperService`, Quick Settings Tile, and configurable power-saving dimming).
- **Hermes AI:** Command Center with quick chips and compact device vitals strip.
- **Apps:** Installed + virtual app grid (raw managed YouTube/SmartTube/Spotify/YouTube Music icons auto-hidden when native hubs are active).

## Dynamic Default App Layout (TV)

| Slot | Default App (Fallback Order) |
|---|---|
| 1 | Settings Virtual App |
| 2 | Cinema Virtual App → Jellyfin → Emby → Netflix |
| 3 | Music Virtual App |
| 4 | Video Virtual App |
| 5 | Disney+ |
| 6 | Prime Video |
| 7 | Google Play Store Virtual App |
| 8 | ZDF |
| 9 | ARD |
| 10 | Twitch |
| 11 | SoundCloud |
| 12 | Hermes Virtual App |

## Downloads

- `SmartHomeLauncher-<version>-arm64.apk` — **Recommended**: Phones, Tablets & modern Android TV (64-bit `arm64-v8a`).
- `SmartHomeLauncher-<version>-arm64-fullfleet.apk` — **Optional**: Same as above plus SMS/Call fleet automation permissions.
- `SmartHomeLauncher-<version>-tv-armv7.apk` — **Legacy TV**: 32-bit `armeabi-v7a` Android TV-only build (`leanback required="true"`).
- `SmartHomeLauncher-windows-x64.exe` / `-portable.zip` — Windows Desktop build with bundled `libmpv-2.dll`.

## Setup

Install the signed APK from [GitHub Actions](https://github.com/FaserF/smarthome-launcher/actions/workflows/build.yml) or Releases, then configure runtime credentials dynamically:

```bash
adb shell am broadcast -a de.fabiseitz.launcher.CONFIG_CMD \
  -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  --es cmd apply_json \
  --es json '{"mqtt_host":"<broker-ip>","mqtt_port":1883,"ha_url":"http://<ha-host>:8123"}'
```

## License & Credits

Licensed under **GPL-3.0-only** (see [LICENSE](../LICENSE) and [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)). Built on upstream [alphasixtyfive/flick-tv](https://github.com/alphasixtyfive/flick-tv) and maintained by [@FaserF](https://github.com/FaserF).
