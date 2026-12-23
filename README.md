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
| [Repository](https://github.com/FaserF/smarthome-launcher) | [Architecture](ARCHITECTURE.md) | [Third-Party Notices](THIRD_PARTY_NOTICES.md) | [Issues](https://github.com/FaserF/smarthome-launcher/issues) |
| [Super-App Docs](docs/super-app-architecture.md) | [Releases](https://github.com/FaserF/smarthome-launcher/releases) | [Security](SECURITY.md) | [License](LICENSE) |
<!-- readme:header-end -->

<!-- readme:auto-start -->

## Overview

Unified adaptive **Home Launcher, Cinema Player (libmpv), Native Multi-Provider Music Hub, 4-Tier Video Bridge, TV Remote Suite & Hermes AI App Hub** for **Android TV (10-ft D-Pad)**, **Android Smartphones (M3 Expressive)**, **Windows Desktop (`SmartHomeLauncher.exe`)**, **Web PWA / Telegram Mini App (`web/`)**, and **Home Assistant Add-on (`media-hub`)**.

- **Type:** Multi-module Android + Compose Desktop app (`de.fabiseitz.launcher`)
- **Per-ABI Form-Factor APKs:**
  - `armeabi-v7a`: strictly **Android TV-only** optimized (`-PtvOnly=true -PtargetAbi=armeabi-v7a`)
  - `arm64-v8a` / `x86_64` / universal: **Android TV + Smartphone/Tablet** (`-PtvOnly=false`)
- **License:** `GPL-3.0-only` (see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md))

## Key Features

### 1. Core-6 Universal Virtual Apps & Entrypoints

- Ships **Core 6** standalone launcher icon aliases (`activity-alias` with `DONT_KILL_APP`):
  - **Settings** (`.LauncherSettingsAlias`, `faserf-app://settings`)
  - **Remote Control** (`.RemoteControlLauncherAlias`, `faserf-app://tv_remote`)
  - **Cinema** (`.CinemaLauncherAlias`, `faserf-app://cinema`; legacy `media_hub` forwards here)
  - **Music** (`.MusicLauncherAlias`, `faserf-app://music`)
  - **Video** (`.VideoLauncherAlias`, `faserf-app://video`)
  - **Hermes** (`.HermesLauncherAlias`, `faserf-app://hermes`)
- Static (`res/xml/shortcuts.xml`) + dynamic (`ShortcutManagerCompat`) shortcuts and 1-tap pinning.

### 2. Cinema Super-App (`:core:cinema-engine` + `:feature:cinema`)

- Native **libmpv** playback engine in an isolated `:player` process with 16 KB ELF alignment, GLSL shaders (Anime4K, ArtCNN, NVScaler), AFR & resolution matching, Dolby Vision/HDR tone mapping, HDMI passthrough, Auto-PiP, Trickplay previews, Skip Intro/Credits, and offline downloads via `WorkManager`.
- Multi-server **Jellyfin + Emby** vault with LAN discovery, Quick Connect, failover URLs, PIN profiles, Live TV 2D EPG, MDBList/IMDb/RT/TMDb ratings, and Seerr 4K/per-season requests.

### 3. 100% Native Music Hub (`:feature:media-hub-ecosystem`)

- Unified multi-provider audio across **Spotify, YouTube Music, Jellyfin & Emby, SoundCloud, and Radio** with zero external Spotify or YouTube Music app launches.
- Dual-deck gapless playback, SponsorBlock auto-skip, synced lyrics, sleep timer, queue management, and centralized Cast Queue support.

### 4. 4-Tier Video Bridge (`:feature:video-hub`)

- Strict priority order: **SmartTube → Morphe YouTube → ReVanced YouTube → Official YouTube**.
- Preview Channels feeds, signed-in instant search via `VideoContentProvider`, `finish_on_ended=true` trailer routing, and automatic hiding of raw managed Video/Music icons from the home grid.

### 5. Centralized Encrypted Cast (`de.faserf:cast-core:8.6.0`)

- Cross-device `_faserf-cast._tcp.` casting between **Android Phone, Android TV, and Windows Desktop** using ECDH pairing with 6-digit visual confirmation and AES-256-GCM encrypted RFC-6455 WebSocket framing.

### 6. Unified Adaptive Settings & Windows Desktop

- Exposes ~49 V3 `CinemaSettings`, subtitle customization, Video 4-tier priority selector + `"Open <Active Video Backend> Setup & Sign-In"`, Cast paired-devices manager, JSON import/export, and bundled GPL-3.0 credits dialog.
- Windows Desktop (`:app-desktop`) builds `SmartHomeLauncher-windows-x64.exe` / `.zip` using JNA-backed `libmpv-2.dll`, display refresh/HDR matching with crash recovery, XInput gamepads, DPAPI secret store, and `JmDNS` Cast.

### 7. Unified Web PWA, Hub Backend & HA Add-on

- **Web PWA (`web/`):** React 19 + TypeScript + Vite + Tailwind v4 PWA (`base: "./"` for Home Assistant Ingress) with Overview, Media, Smart Home, Hermes, Comms, and Settings views plus Telegram Mini App auth (`X-Telegram-Init-Data`).
- **Hub Backend (`server/`):** Unified Python gateway (`server/gateway.py` on `:8198`) supervising `media_hub` (FastAPI `:8199`) and `hermes_hub` (aiohttp `:8091`) with opt-in feature flags (`HUB_ENABLE_FINANCE`, `HUB_ENABLE_OCR`, `HUB_ENABLE_SHOP`).
- **Container & HA Add-on:** Multi-arch Docker image `ghcr.io/faserf/smarthome-launcher-hub:latest` (`linux/amd64`, `linux/arm64`) consumed by the thin `FaserF/hassio-addons/media-hub` v2.0.0 wrapper. See [docs/super-app-architecture.md](docs/super-app-architecture.md).

### 8. Universal Internationalization (EN + DE)

- **English (`en`) default** with informal **German (`de`, *Deutsch*)** and live switching (`system` / `en` / `de`) across Android (`res/values{,-de}/strings.xml`), Compose Desktop (`resources/i18n/values{,-de}/strings.xml`), Web PWA (`web/src/i18n/{en,de}.json`), and the HA Add-on (`translations/{en,de}.yaml`).
- Parity, placeholders, UTF-8, and informal-German rules are enforced centrally via `FaserF/repo-template/scripts/check_i18n.py`.

## Build & Prerequisites

- JDK 21 (CI) / JVM 17 target, Android SDK 35 (`minSdk = 26`, `compileSdk = 35`)
- Optional sibling checkout of `FaserF/repo-template` at `../repo-template` for composite `includeBuild` (used automatically in CI; standalone builds resolve `de.faserf:*:8.6.0` from GitHub Packages).

```bash
git clone https://github.com/FaserF/smarthome-launcher.git
cd smarthome-launcher
./gradlew testStandardDebugUnitTest -PtvOnly=true -PtargetAbi=armeabi-v7a assembleStandardRelease
./gradlew -PtvOnly=false -PtargetAbi=arm64-v8a assembleStandardRelease
```

## Shared Packages (`de.faserf:*:8.6.0`)

| Package | Role |
| :--- | :--- |
| `de.faserf:compose-designsystem:8.6.0` | Color/TV tokens, 4-tier glass (`TV_TONAL_GLASS`), `faserfFocus` |
| `de.faserf:ecosystem-core:8.6.0` | Auth/PKCE, logging, MQTT discovery, `HermesDomainClient` |
| `de.faserf:cinema-protocol-core:8.6.0` | Multi-server Jellyfin/Emby, Seerr, ratings, ~49 `CinemaSettings`, deep links |
| `de.faserf:cast-core:8.6.0` | Encrypted `_faserf-cast._tcp.` sender, receiver & discovery contracts |
| `de.faserf:video-bridge-core:8.6.0` | 4-tier Video bridge resolver, feed reader, search parser & intents |
| `de.faserf:media-core:8.6.0` | Native multi-provider Music API, lyrics & SponsorBlock segments |
| `de.faserf:virtual-apps-core:8.6.0` | Core-6 + 13 Hermes manifests, `ShortcutManagerCompat` bridge, grids |
| `de.faserf:settings-ui:8.6.0` | Adaptive Phone M3 Expressive & TV split-view settings shells |
| `de.faserf:tv-remote-core:8.6.0` | Clean-room MIT dual-transport TV remote & debloat suite |
| `de.faserf:hermes-virtual-apps:8.6.0` | 13 interactive adaptive Hermes Compose virtual apps |
| `de.faserf:updater-core` / `updater-ui:8.6.0` | ABI- & platform-aware OTA release checker & installer |

<!-- readme:auto-end -->

<!-- readme:support-start -->
## Support This Project

> Maintained independently in free time — bug hunting, new features, and testing on real hardware.

[![GitHub Sponsors](https://img.shields.io/badge/Sponsor%20on%20GitHub-%23EA4AAA?style=for-the-badge&logo=github-sponsors&logoColor=white)](https://github.com/sponsors/FaserF)
[![PayPal](https://img.shields.io/badge/Donate%20via%20PayPal-%2300457C?style=for-the-badge&logo=paypal&logoColor=white)](https://paypal.me/FaserF)
<!-- readme:support-end -->

<!-- readme:footer-start -->
## License

Distributed under the [GNU General Public License v3.0 (GPL-3.0-only)](LICENSE). See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
<!-- readme:footer-end -->
