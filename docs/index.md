# Smart Home Launcher Documentation

> **Not just a launcher — a unified Home Control Center & Super-App Hub.**

**Smart Home Launcher** (`de.fabiseitz.launcher`, `GPL-3.0-only`) consolidates **smart home control, media playback, music, video, messaging, AI agents, network/cloud connectors, cross-device casting, TV remote, Phone Link, and native Android OS services** into one ecosystem spanning **Android TV**, **Android Phones & Tablets**, **Windows Desktop (`.exe`)**, **React Web PWA / Telegram Mini App**, and a **Docker / Home Assistant Hub**.

> **Project Notice (Personal & Vibe-Coded):** Built for Fabian's own private smart home. Fork and customize it freely with your own AI under **GPL-3.0-only**. **No support and no feature requests** are offered — clean, universal Pull Requests are accepted.

---

## Documentation Map

### Start Here

- [Setup Guide (`SETUP.md`)](../SETUP.md) — Install on Android TV, Phone, Windows Desktop, or Docker; runtime ADB config, profiles, wallpapers, Home Assistant, themes & backups
- [Architecture Overview (`ARCHITECTURE.md`)](../ARCHITECTURE.md) — All 21 local modules, shared packages, Mermaid diagram & security policy
- [Unified Super-App Architecture](super-app-architecture.md) — Surface layout, `HUB_ENABLE_*` flags, i18n & cutover checklist

### Complete Feature & Interface Catalogs

- [Features & All 25 Virtual Apps](features-and-virtual-apps.md) — 13 Core + 12 Hermes domain apps, navigation tabs, TV dock, overlays, deep links & verified App Links
- [Integrations & Interfaces](integrations-and-interfaces.md) — All 9 ecosystem connectors (`Tailscale`, `OpenWrt/WoL`, `ShieldDNS`, `Paperless-ngx`, `DBF`, `FinanceHub`, `MailHub`, `AegisBot`, `Cloud Phone`), Home Assistant MQTT/REST/WS, Google Home & Matter, Cast, Phone Link, Messaging & AI APIs
- [Native Android Capabilities](native-android-capabilities.md) — 8 Quick Settings Tiles, 6 Glance Widgets, 2 DreamServices, Live Wallpaper, Digital Assistant, Device Controls, Android Auto, AppFunctions, Share Sheet, Shizuku & Per-ABI packaging

### Media, Plugins & Platforms

- [Cinema, Music, Video & Encrypted Cast](cinema-music-video-cast.md) — Native `libmpv` (`:player` process), HDR/DV, AFR, 13 GLSL shaders, multi-provider Music, 4-tier Video Bridge & AES-256-GCM Cast
- [Plugins Standard & Store Hub](plugins.md) — Unified Store, 9 built-in plugins, Mozilla Rhino `1.7.15` & Node.js 24 sandboxes, E2EE Fleet Sync
- [Built-In Plugins Catalog](reference/plugins-catalog.md) — Auto-generated reference of all 9 built-in plugins
- [Windows Desktop (`:app-desktop`)](windows-desktop.md) — Compose Desktop, `libmpv-2.dll`, HDR/display matching, `XInput`, DPAPI & installers
- [Web PWA & Unified Server Hub](web-and-server-hub.md) — React 19 PWA, Telegram Mini App, HA Ingress, `gateway.py` (`:8198`), `media_hub` (`:8199`), `hermes_hub` (`:8091`), Docker & flags
- [Streaming & FFmpeg Offload Guide](STREAMING_OFFLOAD.md) — Offloading remux/transcoding outside Home Assistant Core

### Smart Home, Customization & Operations

- [Home Assistant Examples](home-assistant-examples.md) — Quick start, TV notifications, camera streams & dashboard examples
- [Home Assistant Protocol](home-assistant-protocol.md) — Authenticated WebSocket Protocol 1 specification
- [Screensaver & Dynamic Wallpapers](screensaver-and-dynamic-wallpaper.md) — `DreamService`, `FLAG_LOCK`, native `WallpaperService`, auto-dimming & rich widgets
- [ADB Settings Reference](adb-settings.md) — `FaserfConfigReceiver` commands & tuning keys
- [Kids Profiles & Streaming Accounts](kids-profiles.md) — PIN lockouts, allowlists & practical household setup
- [Themes](themes.md) — Built-in & custom JSON theme palettes (`graphite.theme.json`)
- [Backup & Restore](backup.md) — Archive format, privacy exclusions & migration
- [Renaming Guide](RENAMING.md) — Single source of truth (`app-identity.json`)
- [Screenshots Guide](screenshots/README.md) — Privacy-safe ADB `virtual` & TV screenshot workflow

---

## Ecosystem Snapshot

| Dimension | Count / Scope |
| :--- | :--- |
| **Client & Server Surfaces** | 5 (Android TV, Android Phone, Windows Desktop, Web PWA / Telegram Mini App, Docker / HA Add-on) |
| **Virtual Apps** | **25** (`13 Core` + `12 Hermes Domain`) |
| **Official Built-In Plugins** | **9** (non-removable, configurable, E2EE fleet-synced) |
| **Home / Network Connectors** | **9** (Tailscale, DBF, FinanceHub, MailHub, OpenWrt/WoL, ShieldDNS, AegisBot, Paperless-ngx, Cloud Phone) |
| **Native Android QS Tiles / Widgets** | **8** Quick Settings Tiles · **6** Glance Widget Providers · **2** DreamServices · **1** Live Wallpaper |
| **Sandboxed Plugin Runtimes** | Pure-JVM Mozilla Rhino `1.7.15` (Android/Desktop) + Node.js 24 `node:vm` (Server) |

---

## Quick Downloads & Setup

- `SmartHomeLauncher-v*-arm64.apk` — **Recommended** dual Android TV + Phone build (`arm64-v8a`)
- `SmartHomeLauncher-v*-arm64-fullfleet.apk` — Optional SMS/Call automation & `gplayapi` Store build
- `SmartHomeLauncher-v*-tv-armv7.apk` — Legacy 32-bit Android TV (`leanback required="true"`)
- `SmartHomeLauncher-windows-x64.exe` / `-portable.zip` — Windows Desktop with bundled `libmpv-2.dll`
- `ghcr.io/faserf/smarthome-launcher-hub:latest` — Multi-arch Docker image (`:8198`)

```bash
adb shell am broadcast -a de.fabiseitz.launcher.CONFIG_CMD \
  -n de.fabiseitz.launcher/app.flick.tv.FaserfConfigReceiver \
  --es cmd apply_json \
  --es json '{"mqtt_host":"<broker-ip>","mqtt_port":1883,"ha_url":"http://<ha-host>:8123"}'
```

## License & Credits

Licensed under **GPL-3.0-only** ([LICENSE](../LICENSE), [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)). Built on upstream [alphasixtyfive/flick-tv](https://github.com/alphasixtyfive/flick-tv) and maintained by [@FaserF](https://github.com/FaserF).
