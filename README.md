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
| [Security](SECURITY.md) | [Releases](https://github.com/FaserF/smarthome-launcher/releases) | [Support](#-support-this-project) | [License](LICENSE) |
| [Cinema / Music / Video / Cast](docs/cinema-music-video-cast.md) | [Windows Desktop](docs/windows-desktop.md) | [Plugins & AI Studio](docs/plugins.md) | [Docs Index](docs/index.md) |
<!-- readme:header-end -->

<!-- readme:auto-start -->

## Overview

Unified adaptive **Home Launcher, Cinema Player (libmpv/Media3), Native Multi-Provider Music Hub, 4-Tier Video Bridge, TV Remote Suite, Unified Store & Plugin Sync, Streaming/Messaging/Google Home Hubs & Hermes AI App Hub** for **Android TV (10-ft D-Pad)**, **Android Smartphones (M3 Expressive)**, **Windows Desktop (`SmartHomeLauncher.exe`)**, **FastAPI Server**, and **React Web SPA**.

- **Type:** Multi-module Android + Compose Desktop + FastAPI + React app (`de.fabiseitz.launcher`)
- **Per-ABI Form-Factor APKs:**
  - `armeabi-v7a`: strictly **Android TV-only** optimized (`-PtvOnly=true -PtargetAbi=armeabi-v7a`)
  - `arm64-v8a` / `x86_64` / universal: **Android TV + Smartphone/Tablet** (`-PtvOnly=false`)
  - `standard` stays lean (`<= 64 MiB` OTA, no `gplayapi` or native TDLib binaries); `fullFleet` enables `gplayapi` (`3.4.0`) and power-user integrations.
- **License:** `GPL-3.0-only` (see [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md))

## Prerequisites

- **JDK 21** (JVM 17 target), **Android SDK 35** (`minSdk = 26`, `compileSdk = 35`) for Android & Windows Desktop builds.
- **Python 3.14+** and **Node.js 24 LTS+** for the unified FastAPI server, audio extension sandbox, and React Web SPA.
- Optional sibling checkout of `FaserF/repo-template` at `../repo-template` (auto-substituted via `includeBuild`; standalone builds resolve `de.faserf:*:10.0.0` on Android, with `app-control-core` and Desktop modules pinned to `10.1.0`, from GitHub Packages).

## Quickstart

```bash
git clone https://github.com/FaserF/smarthome-launcher.git
cd smarthome-launcher
# Optional sibling composite checkout for local shared-package development:
# git clone https://github.com/FaserF/repo-template.git ../repo-template

./gradlew --no-daemon testStandardDebugUnitTest testFullFleetDebugUnitTest
./gradlew --no-daemon -PtvOnly=true -PtargetAbi=armeabi-v7a assembleStandardRelease
./gradlew --no-daemon -PtvOnly=false -PtargetAbi=arm64-v8a assembleStandardRelease assembleFullFleetRelease
./gradlew --no-daemon :app-desktop:test
```

## Key Features

### 1. Core Universal Virtual Apps & Entrypoints

- Launcher icon aliases (`activity-alias`, enabled by default):
  - **Settings** (`.LauncherSettingsAlias`, `faserf-app://settings`)
  - **Remote Control** (`.RemoteControlLauncherAlias`, `faserf-app://tv_remote`)
  - **Cinema** (`.CinemaLauncherAlias`, `faserf-app://cinema`)
  - **Music** (`.MusicLauncherAlias`, `faserf-app://music`)
  - **Video** (`.VideoLauncherAlias`, `faserf-app://video`)
  - **Hermes** (`.HermesLauncherAlias`, `faserf-app://hermes`)
  - **Store & Plugins** (`.StoreLauncherAlias`, `faserf-app://store`)
  - **Streaming Hub** (`.StreamingLauncherAlias`, `faserf-app://streaming-hub`)
  - **Messages** (`.MessagingLauncherAlias`, `faserf-app://messaging-hub`)
  - **Google Home & Gemini** (`.GoogleHomeLauncherAlias`, `faserf-app://google-home`)
- All `faserf-app://` deep links preserve paths and query parameters consistently across Android TV, Phone, shortcuts, and preview channels.

### 2. Cinema Super-App (`:core:cinema-engine` + `:feature:cinema` + Desktop)

- Hybrid **libmpv / Media3** playback engine with 16 KB ELF alignment, GLSL shaders (Anime4K, ArtCNN, NVScaler), AFR/HDR/DV, HDMI passthrough, Auto-PiP, Trickplay, Skip Intro/Credits, and network-aware quality/bitrate presets (`cellularQualityPreset`, `remoteQualityPreset`, `preferDirectPlay`, `musicBitratePreset`, `musicCellularBitratePreset`).
- Multi-server **Jellyfin + Emby** vault, Live TV 2D EPG, Seerr 4K/per-season requests, offline downloads, and cross-server search on Android **and** Windows Desktop.

### 3. Unified Store Hub & Bidirectional Plugin Sync (`faserf-app://store`)

- Single hub combining **Apps & Updates | Launcher Plugins | Audio Extensions | AI Studio** (intercepts the Play Store tile with an explicit *"Open in Google Play"* action).
- Multi-APK / Split-APK installer (`.apks`/`.xapk`/`.apkm` safe ZIP extraction + `PackageInstaller.Session` / Shizuku / Root multi-write commits) and live F-Droid search (`search.f-droid.org`).
- **9 non-removable built-in plugins:** `media-hub`, `jellyfin`, `seerr`, `homeassistant`, `antigravity`, `streaming-hub`, `messaging-hub`, `app-store`, `google-home` — all bound uniformly through `PluginRuntimeBinder`.
- **Sandboxed Execution:** Embedded pure-JVM **Mozilla Rhino** engine (interpreted mode, `ClassShutter`, instruction/time quota, `allowed_domains` fetch guard) on Android & Desktop, plus isolated Node 24 `node:vm` `sandbox_host.mjs` on the server.
- **Bidirectional Login Sync (`PluginFleetSyncEngine`):** Keeps installed/uninstalled plugins (LWW tombstones), **highest SemVer versions**, options, and **AES-256-GCM E2EE-encrypted secrets** synchronized across Android TV, Phone, Windows Desktop, Web SPA, and Media Hub via Launcher Login (`/api/v1/launcher/plugins/sync`).

### 4. Streaming, Messaging, Google Home & Existing Modules

- **Streaming Hub:** Regional TMDB/Seerr watch-provider resolution, `TvContractCompat` Watch-Next, and persisted `MediaSession` continuity.
- **Messaging Hub:** Unified WhatsApp & Telegram inbox, `READ_CONTACTS` runtime enrichment, encrypted 50-message ring buffer, TV privacy blur & Kids-profile block, and dual-transport relay (`HA MQTT` + `Hermes Hub`).
- **Google Home & Gemini:** `Merged | Google Home | Home Assistant` source switcher, full HA Area/Trait service dispatch (no 24-entity cap), Matter commissioning relay, `RECORD_AUDIO` guard, and Gemini/OmniRoute LLM escalation.
- **PrivateDns, Pixel AI, Integrations, Antigravity & Spatial Ambilight:** Auto-switch DNS rule editor + QS `TileService` + Shizuku grant; `LocalAiEngine` OmniRoute fallback + real app icons; HA `hassTokens` WebView auth + Paperless scan action + metrics; Shizuku AVF onboarding; live synced lyrics wallpaper.

## Configuration

All runtime settings live in encrypted storage (`EncryptedSharedPreferences` on Android, DPAPI on Windows) and sync safely across devices via `RemoteSettingsSyncBridge` (secret keys redacted). Server configuration uses environment variables (`HA_URL`, `HA_TOKEN`, `WEBHOOK_HMAC_SECRET`, `TRUSTED_PROXY_CIDRS`, `OMNIROUTE_URL`, `OMNIROUTE_API_KEY`).

## Ecosystem Connectors

| Connector | Purpose |
| :--- | :--- |
| **Home Assistant** | MQTT discovery bridge, full Area/Trait smart-home control, Companion (`:8765`), authenticated custom panels |
| **Media Hub & Hermes Hub** | FastAPI backend, bidirectional `/api/v1/launcher/plugins/sync`, Node 24 music extension host, React Web SPA |
| **Jellyfin / Emby / Seerr** | Multi-server Cinema library, Live TV EPG, offline downloads, 4K/per-season requests |
| **Tailscale / ShieldDNS / Paperless / DBF / OpenWrt / AegisBot** | Native integration connectors, Glance widgets, and authenticated embedded dashboards |
| **Antigravity (`agy`) & OmniRoute** | Agent control center, smart quota failover, Android 17 AVF node control, and cloud LLM fallback |

## Shared Packages (`FaserF/repo-template/android-packages`, `10.0.0` / `10.1.0`)

| Package | Role |
| :--- | :--- |
| `de.faserf:plugin-core` | Rhino JVM JS sandbox, `PluginFleetSyncEngine`, `PluginSecretCrypto`, YAML parser |
| `de.faserf:streaming-hub-core` | Regional watch-provider discovery & deep-link builder |
| `de.faserf:messaging-hub-core` | Cross-device messaging models, privacy policy & relay codec |
| `de.faserf:app-store-core` | F-Droid (`search.f-droid.org`), GitHub Releases & curated catalog |
| `de.faserf:google-home-core` | Structures, traits, Gemini for Home & Matter contracts |
| `de.faserf:compose-designsystem`, `ecosystem-core`, `cinema-protocol-core`, `cast-core`, `video-bridge-core`, `media-core`, `virtual-apps-core`, `settings-ui`, `tv-remote-core`, `hermes-virtual-apps`, `automation-core`, `updater-core/-ui/-shizuku/-root`, `agy-core`, `integration-core`, `privatedns-core`, `pixel-ai-core` | Shared cross-platform libraries |

## Troubleshooting

- **Plugin sync not updating:** Verify Launcher Login (`mediaHubToken`) and check `/api/v1/launcher/plugins/sync` reachability.
- **Standalone APK build cannot resolve `de.faserf:*:10.0.0` / `10.1.0`:** Check out `FaserF/repo-template` at `../repo-template` (auto-substituted via `includeBuild`) or set `GITHUB_ACTOR` / `PACKAGES_READ_TOKEN`.
- **Embedded HA panel asks for login:** Confirm `ha_url` and `ha_token` are saved; `HaPanelAuthBridge` injects `localStorage.hassTokens` automatically.
- **Server audio extension sandbox fails:** Ensure Node.js 24 LTS is installed (bundled in `Dockerfile` runtime stage).
- **Privacy or branding checks fail locally:** Run `python3 scripts/check-privacy.py` and `python3 scripts/check-branding.py`.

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
