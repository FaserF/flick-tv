<!-- readme:header-start -->
<!-- ha-marketplace:exclude-start -->
<p align="center">
  <img src="https://opengraph.githubassets.com/1/FaserF/smarthome-launcher" alt="smarthome-launcher Banner" width="100%">
</p>
<!-- ha-marketplace:exclude-end -->

# Smart Home Launcher

<!-- ha-marketplace:exclude-start -->
[![CI](https://github.com/FaserF/smarthome-launcher/actions/workflows/ci.yml/badge.svg)](https://github.com/FaserF/smarthome-launcher/actions/workflows/ci.yml)
[![GitHub Release](https://img.shields.io/github/v/release/FaserF/smarthome-launcher?style=flat-square)](https://github.com/FaserF/smarthome-launcher/releases)
[![License](https://img.shields.io/github/license/FaserF/smarthome-launcher.svg?style=flat-square)](LICENSE)
[![Hermes Agent](https://img.shields.io/badge/managed_by-Hermes_Fleet_AI-blue.svg)](https://github.com/apps/faserf-hermes-agent)
<!-- ha-marketplace:exclude-end -->

## Quick Links

| | | | |
| :--- | :--- | :--- | :--- |
| [Repository](https://github.com/FaserF/smarthome-launcher) | [Architecture](ARCHITECTURE.md) | [Ecosystem Docs](https://wiki.fabiseitz.de/en/home) | [Issues](https://github.com/FaserF/smarthome-launcher/issues) |
| [Security](SECURITY.md) | [Releases](https://github.com/FaserF/smarthome-launcher/releases) | [Support](#-support-this-project) | [License](LICENSE) |
<!-- readme:header-end -->

<!-- readme:auto-start -->

## Overview

Unified adaptive Android **Home Launcher, Remote Control Suite, Media Hub & Hermes AI App Hub** for both **Smartphones (Android 16/17 M3 Expressive)** and **Android TV (10-ft D-Pad, zero live blur)**.

- **Type:** Multi-module Android app (`de.fabiseitz.launcher`)
- **Flavors:** `standard` and `fullFleet` (CI-signed release APKs)
- **Internal Wiki:** [https://wiki.fabiseitz.de/en/home](https://wiki.fabiseitz.de/en/home)

## Key Features

### 1. Universal Virtual Apps & Official Sub-App Shortcuts

- Ships **Core 4** standalone launcher icon aliases (`activity-alias` with `DONT_KILL_APP`):
  - **Settings** (`.LauncherSettingsAlias`)
  - **Remote Control** (`.RemoteControlLauncherAlias`)
  - **Media Hub** (`.MediaHubLauncherAlias`)
  - **Hermes** (`.HermesLauncherAlias`)
- Static (`res/xml/shortcuts.xml`) + dynamic (`ShortcutManagerCompat`) shortcuts pointing to `faserf-app://<id>`, plus 1-tap `requestPinShortcut` for any 3rd-party launcher.
- Standalone launches exit cleanly back to the calling launcher on Back.

### 2. Unified Adaptive Settings UI/UX

- Single declarative `SettingsSchema` rendered natively per form factor via `de.faserf:settings-ui`:
  - **Phone (Pixel 11 Pro M3 Expressive):** Edge-to-edge layout, collapsible `LargeTopAppBar`, persistent search pill, segmented rounded cards (`28.dp` outer / `4.dp` inner / `2.dp` gap), predictive Back.
  - **Android TV (Google TV Streamer):** Right-anchored `420.dp` quick-settings overlay → 2-pane split view (`300.dp` breadcrumb/preview + inverse focus pill list with `3.dp` focus border & deterministic `FocusRequester` restoration).
- Canonical top-level order:
  1. Android OS Settings (default focus + Wi-Fi, Display & Sound, Remotes, Screensaver chips)
  2. Launcher
  3. Remote Control (Tellyscope)
  4. Media Hub (Revera)
  5. Hermes & Virtual Apps
  6. Updates & About

### 3. 1:1 Tellyscope Remote Control (Clean-Room MIT)

- Powered by `de.faserf:tv-remote-core` with dual transport: Companion WebSocket fast-path (`_faserf-tv._tcp` `:8765`) + Wireless ADB (`dadb` + TLS 6-digit pairing + loopback `127.0.0.1:5555` self-management on TV).
- Safety Rule 1 enforced: built-in system packages are ONLY disabled via `pm disable-user --user 0`; `pm uninstall --user 0` is restricted to confirmed `-3` user apps.
- Includes multi-TV book, `adb_keys` access control with SHA-256 fingerprints, APK/bundle pre-install inspection, FaserF #1 Home launcher switcher, file manager, D-Pad/touchpad/pointer/gamepad, quick streaming dock, tweaks, guarded shell, and built-in `/ws/cast` Phone → TV casting (`PhoneCastService` + `TvCastReceiverActivity` `MediaCodec` receiver).

### 4. Hermes AI Hub & 13 Interactive Virtual Apps

- Powered by `de.faserf:hermes-virtual-apps` and `de.faserf:ecosystem-core` (`HermesDomainClient`) with offline cache fallback and mutation outbox gated by `HermesEnergyPolicy` (`0%` idle background drain).
- All 13 adaptive Phone + TV apps: Chats, Monitor, AGY Headless, Automations, News & Briefings, Code Agents (`paseo`), Team Agora, Knowledge & Memory, Wealth & Finance, GameSeerr (`gameseerr`), Shop Studio (`shop_studio`), OmniDesk (`omnidesk`), and Web/PWA Host.

## Build & Prerequisites

- JDK 21 (CI) / JDK 17 target, Android SDK 35 (`minSdk = 26`, `compileSdk = 35`)
- Optional sibling checkout of `FaserF/repo-template` at `../repo-template` for composite `includeBuild` (used automatically in CI; standalone builds resolve `de.faserf:*:8.4.0` from GitHub Packages).

```bash
git clone https://github.com/FaserF/smarthome-launcher.git
cd smarthome-launcher
./gradlew testStandardDebugUnitTest assembleStandardRelease
```

## Connectors & Shared Packages

| Package | Role |
| :--- | :--- |
| `de.faserf:compose-designsystem:8.4.0` | Color/TV tokens, 4-tier glass (`TV_TONAL_GLASS`), `faserfFocus` |
| `de.faserf:ecosystem-core:8.4.0` | Auth/PKCE, logging, MQTT discovery, `HermesDomainClient` |
| `de.faserf:media-core:8.4.0` | Shared Media Hub playback models & adapters |
| `de.faserf:virtual-apps-core:8.4.0` | Registry (Core 4 + 13 Hermes apps), `ShortcutManagerCompat` bridge, adaptive grids |
| `de.faserf:settings-ui:8.4.0` | Pixel 11 Pro & Google TV Streamer adaptive settings shells |
| `de.faserf:tv-remote-core:8.4.0` | Clean-room MIT Tellyscope dual-transport remote & debloat suite |
| `de.faserf:hermes-virtual-apps:8.4.0` | All 13 interactive adaptive Hermes Compose virtual apps |
| `de.faserf:updater-core` / `updater-ui:8.4.0` | OTA GitHub Release update checker & installer |

<!-- readme:auto-end -->

<!-- readme:support-start -->
## Support This Project

> Maintained independently in free time — bug hunting, new features, and testing on real hardware.

[![GitHub Sponsors](https://img.shields.io/badge/Sponsor%20on%20GitHub-%23EA4AAA?style=for-the-badge&logo=github-sponsors&logoColor=white)](https://github.com/sponsors/FaserF)
[![PayPal](https://img.shields.io/badge/Donate%20via%20PayPal-%2300457C?style=for-the-badge&logo=paypal&logoColor=white)](https://paypal.me/FaserF)
<!-- readme:support-end -->

<!-- readme:footer-start -->
## License

Distributed under the [MIT License](LICENSE).
<!-- readme:footer-end -->
