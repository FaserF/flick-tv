<p align="center">
  <img src="https://opengraph.githubassets.com/1/FaserF/smarthome-launcher" alt="Smart Home Launcher Banner" width="100%">
</p>

# Smart Home Launcher

> **Mini-OS Control Center for everything at home — built modularly with 58 official plugins.**

One open-source (`GPL-3.0-only`) **Mini-OS Super-App** uniting **Android TV**, **Android Phones & Tablets**, **Windows Desktop (`.exe`)**, **Web PWA / Telegram Mini App**, and a **Docker / Home Assistant Hub**. Everything except the core shell runs as one of **58 official modular plugins** (`schema_version: "2.0"`) — **`1` core OS** (`app-store`), **`47` default-on**, and **`10` opt-in** (across `10` hybrid, `10` virtual_app, `10` interface, `8` system_feature, `10` notification_source, `6` update_source, and `4` autonomous_assistant plugins, including the **Generic PWA App Host (`pwa-apps`)**).

[![CI](https://img.shields.io/github/actions/workflow/status/FaserF/smarthome-launcher/ci.yml?label=CI&style=flat-square)](https://github.com/FaserF/smarthome-launcher/actions/workflows/ci.yml)
[![Build](https://img.shields.io/github/actions/workflow/status/FaserF/smarthome-launcher/build.yml?label=Android%20%26%20Desktop&style=flat-square)](https://github.com/FaserF/smarthome-launcher/actions/workflows/build.yml)
[![GitHub Release](https://img.shields.io/github/v/release/FaserF/smarthome-launcher?style=flat-square)](https://github.com/FaserF/smarthome-launcher/releases)
[![License](https://img.shields.io/badge/license-GPL--3.0--only-blue?style=flat-square)](https://github.com/FaserF/smarthome-launcher/blob/main/LICENSE)

[Website & Docs](https://faserf.github.io/smarthome-launcher/) · [Plugin Store](https://faserf.github.io/smarthome-launcher/store/) · [Open in App (/my/)](https://faserf.github.io/smarthome-launcher/my/?redirect=store) · [Live Demo](https://faserf.github.io/smarthome-launcher/demo/) · [Showcase](#-showcase) · [Why It's More Than a Launcher](#-everything-in-one-hub) · [25 Virtual Apps](#-25-virtual-apps) · [Interfaces](#-interfaces--connectors) · [Native Android](#-native-android-capabilities) · [Quickstart](#-quickstart) · [Downloads](#-downloads)

> [!NOTE]
> **Configurable & Standalone-Ready (`GPL-3.0-only`):** Runs completely standalone out of the box with zero hardcoded personal hosts or entities, or connects to your own Home Assistant, Media Hub, and AI stack via first-run Setup Wizards, 3 built-in presets, and a one-time bootstrap config. Clean, universal Pull Requests are welcome.

---

## Showcase

Sanitized captures with zero personal data: real **Android 15 Phone** captures via ADB (`1080×2400`, unconfigured state), **Android TV** (`1920×1080`), and **React Web Hub** (dark demo data).

### Android TV (10-ft D-Pad) & Web Hub

| TV Home & Dock | TV Home Assistant Drawer | Web Hub Overview | Web Media Hub |
| :---: | :---: | :---: | :---: |
| ![TV Home](docs/assets/screenshots/tv-home.webp) | ![TV Home Assistant](docs/assets/screenshots/tv-home-assistant.webp) | ![Web Overview](docs/assets/screenshots/web-overview-dark.webp) | ![Web Media](docs/assets/screenshots/web-media-dark.webp) |

### Android Phone (Material 3 Expressive · ADB Captures)

| Launcher Home | Unified Settings | Store & Plugins | Hermes Virtual Apps |
| :---: | :---: | :---: | :---: |
| ![Phone Home](docs/assets/screenshots/phone-home.png) | ![Phone Settings](docs/assets/screenshots/phone-settings.png) | ![Phone Store & Plugins](docs/assets/screenshots/phone-store-plugins.png) | ![Phone Hermes Apps](docs/assets/screenshots/phone-hermes-apps.png) |

| Integrations Hub | TV Remote & ADB | Unified Media Hub | Native Music Hub |
| :---: | :---: | :---: | :---: |
| ![Phone Integrations](docs/assets/screenshots/phone-integrations.png) | ![Phone TV Remote](docs/assets/screenshots/phone-tv-remote.png) | ![Phone Media](docs/assets/screenshots/phone-media.png) | ![Phone Music](docs/assets/screenshots/phone-music.png) |

---

## Architecture

```mermaid
flowchart TB
  subgraph Clients["Clients (Unified Liquid-Glass Design System)"]
    TV["Android TV / Google TV\n10-ft D-Pad · arm64 / tv-armv7"]
    Phone["Android Phone / Tablet\nM3 Expressive · arm64 / fullFleet"]
    Win["Windows Desktop (.exe)\nCompose + libmpv-2.dll + XInput"]
    Web["Web PWA / Telegram Mini App\nReact 19 + Vite · HA Ingress"]
  end
  subgraph Hub["Unified Hub Backend (Docker / HA Add-on · :8198)"]
    GW["gateway.py (:8198)"]
    MH["media_hub (FastAPI :8199)"]
    HH["hermes_hub (aiohttp :8091)"]
  end
  subgraph Home["Home, Network & Ecosystem Interfaces"]
    HA["Home Assistant (MQTT · REST · WS) & Google Home / Matter"]
    Media["Jellyfin / Emby · Seerr · Live TV EPG · SmartTube / YT"]
    Net["Tailscale · OpenWrt/WoL · ShieldDNS · Private DNS · Cloud Phone"]
    Ops["Paperless · DBF · Finance · Mail · AegisBot · WhatsApp / Telegram / Signal"]
  end
  Clients <-->|"REST · WS · AES-256-GCM Cast"| GW
  GW --> MH
  GW --> HH
  Clients <-->|"MQTT · REST · WS · ADB :5555 / :8765"| Home
  Hub <--> Home
```

---

## Everything in One Hub

| Pillar | What's Built In |
| :--- | :--- |
| **Smart Home & Matter** | Home Assistant **MQTT Auto-Discovery**, live **REST** entity drawer with room/domain filters & optimistic toggles, **WebSocket Protocol 1** notifications & header status, **Google Home & Gemini** (`Merged / Google Home / Home Assistant` switcher + Matter commissioning relay), **Routine Studio**, **Ambilight** screen-to-LED sync, and **Eye Care**. |
| **Cinema (`libmpv`)** | Isolated `:player` process, pinned native V3 `libmpv` + Go Noto fonts, **HDR10/HLG/Dolby Vision** (Profile 5/7/8), **AFR & resolution matching**, **13 GLSL shaders** (Anime4K, ArtCNN, NVScaler), HDMI/eARC audio passthrough, multi-server **Jellyfin & Emby** vault (UDP `7359`, Quick Connect), **Live TV 2D EPG**, **Seerr** 4K/per-season requests, Trickplay, Skip Intro/Credits & offline `WorkManager` downloads. |
| **Music & Video** | 100% native **Music Hub** across Spotify, YouTube Music, Jellyfin/Emby, SoundCloud & Radio (gapless dual-deck, synced karaoke lyrics, SponsorBlock, Android Auto). **4-tier Video Bridge** (`SmartTube → Morphe YT → ReVanced YT → Official YT`), **Streaming Hub** (TMDB/Seerr Watch-Next), and **Shorts Hub** (Shorts/Reels/TikTok with focus limits). |
| **Cross-Device Control** | **AES-256-GCM Encrypted Cast** (`_faserf-cast._tcp.` `:48640`, ECDH + 6-digit SAS), dual-transport **TV Remote** (`:8765` WebSocket + Wireless ADB with Safety Rule 1 debloat & APK sideload), **Universal Handoff & Clipboard Sync** (incl. NFC `faserf-handoff://tap`), and **Phone Link** (screen stream, calls, SMS, files, photos). |
| **Messaging & AI** | Unified **WhatsApp / Telegram / Signal** inbox (optional TDLib, contacts enrichment, encrypted 50-msg ring buffer, TV privacy blur, Kids blocking), **Hermes AI Command Center**, **Antigravity Agents** (quota failover, Android 17 AVF), **Pixel AI / AppFunctions**, **AI Notification Hub**, and **Coding Fleet** (Paseo/OpenCode). |
| **Store & Plugin Platform** | Unified **Store Hub** (`F-Droid`, `GitHub Releases`, `WinGet`, Play intents / opt-in `gplayapi`), **58 official built-in plugins** (`57` soft-uninstallable, `app-store` core-protected; incl. 16 notification/update sources & 4 autonomous assistants), **Generic PWA Host (`pwa-apps`)**, **4 runnable reference examples**, embedded **Mozilla Rhino `1.7.15`** + **Node.js 24** (`node:vm`) sandboxes, and E2EE **AES-256-GCM** `PluginFleetSyncEngine`. |

---

## Modular Plugin Platform (58 Official Built-In · 4 Platforms)

SmartHome Launcher separates its lightweight **Mini-OS Kernel** from **58 official `schema_version: "2.0"` plugins** (`38` primary + `16` notification/update sources + `4` autonomous assistants; lifecycle: `1` core OS `app-store`, `47` default-on, and `10` opt-in). Only `app-store` is core-protected (`removable: false`); the other **57** plugins can be soft-uninstalled and restored anytime.

| Kind | Count | Included Plugins |
| :--- | :---: | :--- |
| **`hybrid`** | 10 | `media-hub`, `jellyfin`, `homeassistant`, `antigravity`, `streaming-hub`, `messaging-hub`, `google-home`, `video-hub`, `hermes-ai`, `private-dns` |
| **`virtual_app`** | 10 | `seerr`, `app-store` (core OS), `shorts-hub`, `routines`, `tv-remote`, `virtual-android`, `integrations-hub`, `updates-hub`, `switchcraft` (opt-in), `nexscore` (opt-in) |
| **`interface`** | 10 | `mqtt-bridge`, `tailscale`, `paperless`, `shielddns`, `aegisbot`, `dbf-transit`, `finance-hub`, `openwrt`, `morphe` (opt-in), `omniroute` |
| **`system_feature`** | 8 | `pwa-apps` (Generic PWA App Host), `ambilight-spatial`, `eye-care-wellbeing`, `soundscapes`, `cast-handoff`, `notification-blocker`, `kids-profiles`, `omnidesk-peripherals` (opt-in) |

| Platform | ID | Tailored & Opt-In Plugins |
| :--- | :--- | :--- |
| **Android TV** | `android_tv` | `ambilight-spatial`, `kids-profiles`, `morphe` (opt-in), `nexscore` (opt-in), `pwa-apps`, media & smart-home hubs |
| **Android Phone** | `android_phone` | `notification-blocker`, `kids-profiles`, `morphe` (opt-in), `nexscore` (opt-in), `tv-remote`, `pwa-apps` |
| **Windows Desktop** | `windows` | `omnidesk-peripherals` (opt-in), `switchcraft` (opt-in), `nexscore` (opt-in), `ambilight-spatial`, `tv-remote`, `pwa-apps` |
| **Web PWA / Hub** | `web` | `pwa-apps`, `media-hub`, `jellyfin`, `hermes-ai`, `nexscore` (opt-in), `switchcraft` (opt-in relay), `morphe` (opt-in relay), `omnidesk-peripherals` (opt-in relay) |

Start building plugins: [Plugin Architecture](docs/plugin-architecture.md) · [Developer Guide](docs/plugin-developer-guide.md) · [SPI v2.0 Reference](docs/plugin-spi-reference.md) · [4 Examples](plugins/examples/) · `scripts/scaffold-plugin.py`.

---

## 25 Virtual Apps

All 25 Virtual Apps (`13 Core` + `12 Hermes Domain`) work as native drawer icons, TV 16:9 banners, Android shortcuts, and deep links (`faserf-app://`). Full reference: [docs/features-and-virtual-apps.md](docs/features-and-virtual-apps.md).

- **Core (13):** `Settings` · `Remote` · `Media` (Cinema + Video + Streaming + Live TV) · `Music` · `Shorts` · `Hermes` · `Agents` · `Plugins` · `Updates` · `Store` · `Messages` · `Google Home` · `Cloud Phone`
- **Hermes Domain (12):** `Chats` · `Monitor` · `Routines` · `News` · `Coding` · `Agora` · `Memory` · `Finance` · `GameSeerr` · `Shop Studio` · `OmniDesk` · `Web Apps`

---

## Interfaces & Connectors

All **9 home/network/cloud connectors** live under `:feature:integrations` with zero hardcoded credentials. Full reference: [docs/integrations-and-interfaces.md](docs/integrations-and-interfaces.md).

| Connector | Purpose |
| :--- | :--- |
| **Tailscale** | VPN status, peer list, on-demand toggle & Glance widget |
| **OpenWrt + WoL** | Router status & one-tap Wake-on-LAN magic packets |
| **ShieldDNS / Private DNS** | Ad-block status, `5m`/`15m` pause, SSID/VPN/metered DoT auto-switch |
| **Paperless-ngx** | OCR archive search/upload + Android Share Sheet target (`PDF`/images) |
| **DBF Departures** | Live public transit departure boards & Glance widget |
| **FinanceHub** | Portfolio X-Ray, accounts, cashflow & savings analytics |
| **MailHub** | Unified mail status & badge enrichment |
| **AegisBot** | Moderation filters, checklists & bot status |
| **Cloud Phone** | Opt-in remote virtual Android screen, apps & notifications |

---

## Native Android Capabilities

Full matrix: [docs/native-android-capabilities.md](docs/native-android-capabilities.md).

- **8 Quick Settings Tiles:** Routine 1–3, Private DNS, Music Recognition, AOD Mode, Tailscale On-Demand, Media Wallpaper
- **6 Glance Widgets:** Hermes Ambient Hub, Media Now Playing, Tailscale, DBF Departures, Private DNS, Antigravity Agents
- **Ambient & System UI:** TV Ambient DreamService, Charging Ambient DreamService, Live Lyrics Wallpaper, Lockscreen Artwork (`FLAG_LOCK`), Ambilight Capture
- **OS Deep Integration:** Digital Assistant (`VoiceInteractionService`), Power Menu Device Controls (`ControlsProviderService`), Android Auto (`MediaLibraryService`), Android AppFunctions, Paperless Share Sheet, Shizuku/Root/AVF, NFC Handoff (`faserf-handoff://tap`)
- **Verified App Links:** `open.spotify.com`, `music.youtube.com`, `youtube.com`, `youtu.be`, `instagram.com`, `tiktok.com`, `t.me`, `wa.me`

---

## Downloads

Pre-built signed binaries are published on [GitHub Releases](https://github.com/FaserF/smarthome-launcher/releases) with `SHA256SUMS.txt` and 16 KB ELF alignment verification:

| Artifact | Target | Notes |
| :--- | :--- | :--- |
| `SmartHomeLauncher-v*-arm64.apk` | Android TV + Phone (`arm64-v8a`) | **Recommended** dual TV/Phone APK |
| `SmartHomeLauncher-v*-arm64-fullfleet.apk` | Android (`arm64-v8a`) | Optional: SMS/Call automation & `gplayapi` Store backend |
| `SmartHomeLauncher-v*-tv-armv7.apk` | Legacy 32-bit Android TV | `leanback required="true"`, phone-only services stripped |
| `SmartHomeLauncher-windows-x64.exe` / `-portable.zip` | Windows 10/11 (`x64` / `arm64`) | Bundled `libmpv-2.dll`, `XInput`, DPAPI vault & Cast |
| `ghcr.io/faserf/smarthome-launcher-hub:latest` | Docker (`amd64`, `arm64`) | Unified Gateway (`:8198`), Media Hub, Hermes Hub & Web PWA |

---

## Quickstart

### 1. Android TV / Phone (Runtime Config via ADB)

Install the APK from Releases, then inject your endpoints dynamically (never hardcoded):

```bash
adb shell am broadcast \
  -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  -a de.fabiseitz.launcher.CONFIG_CMD \
  --es cmd apply_json \
  --es json '{"mqtt_host":"<broker-ip>","mqtt_port":1883,"ha_url":"http://<ha-host>:8123"}'
```

### 2. Unified Web PWA & Backend Hub (Docker · Friend Quickstart)

```bash
mkdir -p ./data/import
cp runtime-config/server-config.example.yaml ./data/import/server-config.yaml
# Optional: edit ./data/import/server-config.yaml to pick a preset or integration URLs
docker compose -f docker-compose.example.yml up -d
```

- **Standalone Mode:** Starts with zero external services required; `HUB_SESSION_SECRET` is auto-generated and persisted at `/data/.session_secret`.
- **3 Built-in Presets:** `minimal_standalone` (local controls only), `default` (Media Hub, Smart Home, webhooks), and `faserf_default` (full ecosystem with Hermes AI, agents, and automation templates). See `runtime-config/server-config.faserf.example.yaml` for a full placeholder reference.
- **One-Time Bootstrap Config:** Drop `server-config.{yaml,yml,json}` into `/data/import/`. On startup the server imports it once and moves it to `/data/import/processed/<stem>.<timestamp>.imported.<ext>` (or `.failed.<ext>` + `.failed.error.txt`).
- **First-Run Setup Wizard:** Open `http://127.0.0.1:8198` to choose a preset, instance name, locale, auth mode, and optional integration URLs (re-openable anytime from **Settings**).

### 3. Build from Source

```bash
./gradlew --no-daemon testStandardDebugUnitTest testFullFleetDebugUnitTest
./gradlew --no-daemon -PtvOnly=false -PtargetAbi=arm64-v8a assembleStandardRelease
./gradlew --no-daemon :app-desktop:test :app-desktop:jar
cd web && npm install && npx tsc --noEmit && npm run build && npm test
pytest server/tests
```

---

## Documentation

| Guide | Contents |
| :--- | :--- |
| [Docs Hub](docs/index.md) | Complete categorized documentation index |
| [Features & Virtual Apps](docs/features-and-virtual-apps.md) | All 25 Virtual Apps, navigation surfaces, deep links & App Links |
| [Integrations & Interfaces](docs/integrations-and-interfaces.md) | All 9 connectors, HA MQTT/REST/WS, Cast, Phone Link, AI & security |
| [Native Android Capabilities](docs/native-android-capabilities.md) | QS Tiles, Glance Widgets, DreamServices, Assistant, Auto, Flavors |
| [Web PWA & Server Hub](docs/web-and-server-hub.md) | React 19 PWA, Gateway `:8198`, feature flags, Node 24 sandbox & Docker |
| [Cinema, Music, Video & Cast](docs/cinema-music-video-cast.md) | `libmpv` pipeline, shaders, HDR/DV, Music Hub, Video Bridge & Cast |
| [Plugins & Catalog](docs/plugins.md) | 58 official plugins ([catalog](docs/reference/plugins-catalog.md)), [Architecture](docs/plugin-architecture.md), [Developer Guide](docs/plugin-developer-guide.md), [SPI v2.0](docs/plugin-spi-reference.md) |
| [Windows Desktop](docs/windows-desktop.md) | Compose Desktop, `libmpv-2.dll`, HDR/display matching, DPAPI & packaging |
| [Setup Guide](SETUP.md) | Installation, profiles, wallpapers, Home Assistant, themes & backups |
| [Architecture](ARCHITECTURE.md) | All 23 local Gradle modules, shared packages & security policy |
| [ADB Settings Reference](docs/adb-settings.md) | `FaserfConfigReceiver` commands & tuning keys |
| [HA Protocol](docs/home-assistant-protocol.md) · [Examples](docs/home-assistant-examples.md) | WebSocket Protocol 1, notifications & dashboard templates |
| [Screensaver & Wallpapers](docs/screensaver-and-dynamic-wallpaper.md) | Dynamic media wallpapers, dimming & rich widgets |
| [Kids Profiles](docs/kids-profiles.md) · [Themes](docs/themes.md) · [Backup](docs/backup.md) | Household setup, JSON themes & backup archives |

---

## Autonomous Agent Commands & Contributing

Interact with `faserf-hermes-agent[bot]` in issues and pull requests:

- `@faserf-hermes-agent review` — Automated code review
- `@faserf-hermes-agent resolve` — Autonomous investigation and fix PR
- `@faserf-hermes-agent help` — Supported commands

Before submitting a PR (see [CONTRIBUTING.md](CONTRIBUTING.md)), run `python3 scripts/check-privacy.py`, `python3 scripts/check-branding.py`, and `python3 scripts/validate-plugins.py`.

## Support & License

If you find this project useful: [![GitHub Sponsors](https://img.shields.io/badge/Sponsor%20on-GitHub-%23EA4AAA?style=flat-square&logo=github-sponsors&logoColor=white)](https://github.com/sponsors/FaserF) · [![PayPal](https://img.shields.io/badge/Donate%20via-PayPal-%2300457C?style=flat-square&logo=paypal&logoColor=white)](https://paypal.me/FaserF)

Licensed under **[GPL-3.0-only](https://github.com/FaserF/smarthome-launcher/blob/main/LICENSE)** (see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)). Built on upstream [alphasixtyfive/flick-tv](https://github.com/alphasixtyfive/flick-tv) and maintained by [@FaserF](https://github.com/FaserF).
