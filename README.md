# Smart Home Launcher

<!-- ha-marketplace:exclude-start -->
[![Android CI](https://github.com/FaserF/smarthome-launcher/actions/workflows/build.yml/badge.svg)](https://github.com/FaserF/smarthome-launcher/actions/workflows/build.yml)
[![Docs](https://github.com/FaserF/smarthome-launcher/actions/workflows/pages.yml/badge.svg)](https://faserf.github.io/smarthome-launcher/)
[![Hermes Agent](https://img.shields.io/badge/managed_by-Hermes_Fleet_AI-blue.svg)](https://github.com/apps/faserf-hermes-agent)
[![GitHub Release](https://img.shields.io/github/v/release/FaserF/smarthome-launcher?style=flat-square)](https://github.com/FaserF/smarthome-launcher/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)
<!-- ha-marketplace:exclude-end -->

A fast, modular Android TV & Google TV launcher (`de.fabiseitz.launcher`) with a Google TV-style 5-tab interface (`For you`, `Movies & TV`, `Home Assistant`, `Hermes`, `Apps`), Home Assistant MQTT Auto-Discovery, dual notifications, on-device local ADB loopback, 4 managed updaters, Hermes Agent ambient `DreamService`, hybrid Media Hub integration (Jellyfin, Jellyfin IPTV, Seerr, SmartTube, Plezy), and centralized `repo-template` v8 logging.

---

## Features

- **Google TV-style 5-tab shell:** `For you` (Live Hero Continue Watching + dynamic 12-app dock + `All Apps`), `Movies & TV` (Jellyfin, IPTV, Seerr, SmartTube, Plezy), `Home Assistant` (controls, scenes, dashboards), `Hermes` (system inspector, APK/file browser, screensaver), and `Apps` (Pin to Home / Move to All Apps).
- **Dynamic 12-app default layout:** Automatically resolves only installed apps in order (Launcher virtual app → SmartTube/YouTube → Plezy/Jellyfin/Emby/Plex/Netflix → Spotify → Disney+ → Prime Video → Google Play Store virtual app → ZDF → ARD → Twitch → SoundCloud → YouTube Music), with every other app placed in `All Apps`.
- **Full Home Assistant MQTT Auto-Discovery:** Replaces legacy `androidtv` (ADB) & `androidtv_remote` with `notify` (overlay + native Android TV Notification Center), `media_player`, `remote`, 4 actionable `update` entities (`os`, `launcher`, `smarttube`, aggregated `play_store`), `text`, `button`, `sensor`, and `binary_sensor`.
- **On-device local ADB loopback (`dadb`):** Unattended `pm install -r`, key events, text entry, and Wake-on-LAN MAC discovery on `127.0.0.1:5555`.
- **Centralized `repo-template` v8 ecosystem & logging:** Unified redacted JSON logger (`FaserfLogger`), HA Auth (OIDC/PKCE + TV QR pairing), mutual MQTT/mDNS discovery, and signed APK CI builds with Baseline Profiles & 16 KB alignment.

---

## Installation & Usage

```bash
git clone https://github.com/FaserF/smarthome-launcher.git
cd smarthome-launcher
```

Full documentation: [faserf.github.io/smarthome-launcher](https://faserf.github.io/smarthome-launcher/)

---

## Autonomous Agent Commands

- `@faserf-hermes-agent review` — Request an automated code review on PRs.
- `@faserf-hermes-agent resolve` — Request autonomous bugfix PR generation.
- `@faserf-hermes-agent help` — Display supported commands.

---

## Credits & Upstream Attribution

- Built on top of the MIT-licensed upstream launcher [alphasixtyfive/flick-tv](https://github.com/alphasixtyfive/flick-tv).
- UX inspired by Google TV and Projectivy Launcher.
- See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for full notices.

## Contributing

Contributions, issues, and feature requests are welcome via [GitHub Issues](https://github.com/FaserF/smarthome-launcher/issues).

## License

Distributed under the [MIT License](LICENSE).
