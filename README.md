# Smart Home Launcher

<!-- ha-marketplace:exclude-start -->
[![Android CI](https://github.com/FaserF/smarthome-launcher/actions/workflows/build.yml/badge.svg)](https://github.com/FaserF/smarthome-launcher/actions/workflows/build.yml)
[![Docs](https://github.com/FaserF/smarthome-launcher/actions/workflows/pages.yml/badge.svg)](https://faserf.github.io/smarthome-launcher/)
[![Hermes Agent](https://img.shields.io/badge/managed_by-Hermes_Fleet_AI-blue.svg)](https://github.com/apps/faserf-hermes-agent)
[![GitHub Release](https://img.shields.io/github/v/release/FaserF/smarthome-launcher?style=flat-square)](https://github.com/FaserF/smarthome-launcher/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)
<!-- ha-marketplace:exclude-end -->

A fast, universal All-in-One Android launcher (`de.fabiseitz.launcher`) for **Android TV / Google TV (Android 11+)** and **Android Smartphones (Android 12–17+)** — combining a Google TV-style 5-tab TV shell, a Pixel 17-style smartphone shell with native `AppWidgetHost` widgets, Material You (M3 Expressive) + Glassmorphism, Home Assistant MQTT Auto-Discovery, dual notifications, on-device local ADB loopback, 4 managed updaters, Hermes Agent ambient `DreamService`, hybrid Media Hub integration (Jellyfin, IPTV, Seerr, SmartTube, Plezy), and centralized `repo-template` v8 logging.

---

## Features

- **Universal TV & Smartphone Shells:**
  - **Android TV (60 Hz):** Google TV-style 5-tab shell (`For you`, `Movies & TV`, `Home Assistant`, `Hermes`, `Apps`), Projectivy-style active-row zoom (`1.04x` / `0.95x`), 12s idle fade, `HOME` → first app shortcut, and double-`BACK` → row start / screensaver.
  - **Android Smartphone (120+ Hz):** Pixel 17-style shell with edge-to-edge WindowInsets, Material You dynamic Monet colors, borderless adaptive icons, multi-page `HorizontalPager`, native `AppWidgetHost` widget page + picker, curated 5-slot Hotseat (`Phone`, `Messages`, `Chrome`, `Camera`, `Media Hub`), swipe-up All Apps drawer with alphabet fast-scroller, and long-press Pin/Hotseat/App Info/Uninstall actions.
- **TV `For you` & Smart Feed:** Home Assistant-first live briefing (weather, active lights/alerts) with optional Hermes Hub & OmniRoute AI suggestions, scannable QR action modals, dynamic 13-app default dock + `All Apps`, and `Continue watching` cards showing source app badges, `% · min left`, and progress bars.
- **Cinema Hero Spotlight (`Movies & TV`):** Single-scroll Leanback carousels for Jellyfin Continue Watching, Seerr trending & 1-click requests (with direct HTTP fallbacks), Live TV / IPTV, inline Revera Audio/DJ Mix controls (crossfade, DJ AutoMix, gapless, normalize), and native TV players.
- **Live Home Assistant & Hermes AI Tabs:** Auto-fetched HA entity grid with room/domain filters (`Active`, `Lights`, `Switches`, `Scenes`, `All`), 1-click optimistic toggles, Kiosk Dashboard launcher, plus TV-first `Hermes AI` prompt chips, readable response card, and live device vitals.
- **Phone ↔ TV Continuity & Unified Auth:** Built-in `TV Remote` virtual app (`virtual.faserf.tvremote`), opt-in phone-to-TV notification forwarding, URL handoff, and unified QR / Home Assistant SSO login.
- **Unified Wallpaper Ecosystem:** Shared launcher & screensaver wallpaper pool (`Bing`, `Unsplash`, `Wikimedia`, `NASA`, `Pexels`, `Reddit`, `Local`, `URL`, and dynamic `Seerr` recommendations).
- **Full Home Assistant MQTT Auto-Discovery & 4 Updaters:** Replaces legacy `androidtv` (ADB) & `androidtv_remote` with `notify` (overlay + native Notification Center), `media_player`, `remote`, 4 actionable `update` entities (`os`, `launcher`, `smarttube`, aggregated `play_store`), `text`, `button`, `sensor`, and `binary_sensor`.
- **On-device local ADB loopback (`dadb`):** Unattended `pm install -r`, key events, text entry, and Wake-on-LAN MAC discovery on `127.0.0.1:5555`.
- **Centralized `repo-template` v8 ecosystem & logging:** Unified redacted JSON logger (`FaserfLogger`), HA Auth (OIDC/PKCE + TV QR pairing), mutual MQTT/mDNS discovery, shared M3 Expressive design tokens, and signed APK CI builds with Baseline Profiles & 16 KB alignment.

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
- UX inspired by Google TV, Pixel Launcher, and Projectivy Launcher.
- See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for full notices.

## Contributing

Contributions, issues, and feature requests are welcome via [GitHub Issues](https://github.com/FaserF/smarthome-launcher/issues).

## License

Distributed under the [MIT License](LICENSE).
