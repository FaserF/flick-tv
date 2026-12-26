# Features & Virtual Apps Catalog

**Smart Home Launcher** (`de.fabiseitz.launcher`, `GPL-3.0-only`) is a **Mini-OS Control Center & Super-App Hub** spanning **25 registered Virtual Apps**, **38 modular official plugins** (`1` core OS, `33` default-on, `4` opt-in: `omnidesk-peripherals`, `switchcraft`, `morphe`, `nexscore`), **9 home/network/cloud connectors**, Generic PWA Host (`pwa-apps`), and **native OS services** across Android TV, Android smartphones/tablets, Windows Desktop, and the React Web PWA.

> **Source of truth:** `VirtualAppRegistry.kt` (`de.faserf:virtual-apps-core`), `EcosystemDeepLinkRouter.kt`, and `EcosystemOverlay.kt`.

---

## Platform Surfaces

| Surface | Shell & Interaction | Core Capabilities |
| :--- | :--- | :--- |
| **Android TV / Google TV** | 10-ft D-Pad, `TV_TONAL_GLASS`, Floating Glass Pill bar | Home dock, Smart Feed, Movies & TV, Home Assistant drawer, Hermes AI, Apps, Cinema (`libmpv`), Music, Video, Profiles & Kids Mode, Ambilight, Screensaver |
| **Android Phone / Tablet** | Material 3 Expressive, Adaptive Glass, Predictive Back | Home launcher, Universal Search, all 25 Virtual Apps, Phone Link, TV Remote, Cast Sender, NFC Handoff, QS Tiles, Glance Widgets, Live Wallpaper |
| **Windows Desktop (`.exe`)** | Compose Desktop, persistent rail, Force 10-ft TV Mode, `XInput` | Native `libmpv-2.dll` Cinema, Music, Store/WinGet, Streaming, Messaging, Google Home, Agents, Hermes, TV Remote, DPAPI vault, bidirectional Cast |
| **Web PWA / Telegram Mini App** | React 19 + TypeScript + Vite + Tailwind v4 (`base: "./"`) | HA Ingress dashboard, Overview, Media/Cinema/Video/Radio, Smart Home, Routine Studio, Hermes, Comms, Antigravity, Plugins Sync, Phone Link, Cast Receiver |

---

## All 25 Virtual Apps (`13 Core` + `12 Hermes Domain`)

Virtual Apps behave like native installed apps inside the launcher drawer, home dock, Android Shortcuts, and Activity Aliases (with bespoke adaptive icons on phones and 16:9 dark-glass banners on Android TV).

### Core Virtual Apps (13)

| ID | Title | Virtual Package | Deep Link | Form Factors | Offline | Notes & Legacy Aliases |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `settings` | **Settings** | `de.faserf.virtual.settings` | `faserf-app://settings` | Phone + TV | Yes | Unified adaptive settings (OS, Launcher, ~49 Cinema options, Video Bridge, Cast, Servers, Plugins, Credits). Alias: `central_settings` |
| `tv_remote` | **Remote** | `de.faserf.virtual.tvremote` | `faserf-app://tv_remote` | Phone (+ TV host) | Yes | Dual-transport TV companion (`:8765` WS + Wireless ADB): D-Pad/Touchpad/Keyboard, Apps, Cast/Files/APK sideload, Safety Rule 1 debloat & tweaks. Aliases: `remote_devices`, `remote` |
| `media` | **Media** | `de.faserf.virtual.media` | `faserf-app://media` | Phone + TV | Yes | Unified hub combining **Cinema (`libmpv`)**, **Video (4-tier YT bridge)**, **Streaming Hub**, **Live TV EPG**, **Seerr**, and **Offline Downloads**. Requires `media_hub`. Aliases: `cinema`, `video`, `streaming_hub`, `media_hub` |
| `music` | **Music** | `de.faserf.virtual.music` | `faserf-app://music` | Phone + TV | No | 100% native multi-provider audio (Spotify, YT Music, Jellyfin/Emby, SoundCloud, Radio) with dual-deck playback, synced karaoke lyrics, SponsorBlock, and Cast Queue. Requires `media_hub` |
| `shorts` | **Shorts** | `de.faserf.virtual.shorts` | `faserf-app://shorts` | Phone | No | Vertical feed for YouTube Shorts, Instagram Reels, and TikTok with focus/wellbeing limits. Aliases: `shorts_hub`, `reels`, `short_video` |
| `hermes` | **Hermes** | `de.faserf.virtual.hermes` | `faserf-app://hermes` | Phone + TV | Yes | Command Center & launcher for all 12 Hermes domain apps, quick AI chips, and device vitals |
| `agents` | **Agents** | `de.faserf.virtual.hermes.agy` | `faserf-app://agents` | Phone + TV | No | Antigravity fleet control center, native chat, smart quota failover, Android 17 AVF node control, and Zero-G companion. Requires `home_assistant`. Aliases: `agy_headless`, `agy`, `antigravity` |
| `integrations` | **Plugins** | `de.faserf.virtual.integrations` | `faserf-app://integrations` | Phone + TV | Yes | Connected servers, home/network/cloud connectors, plugins, and extensions |
| `updates` | **Updates** | `de.faserf.virtual.updates` | `faserf-app://updates` | Hidden alias | Yes | Fleet & launcher updates, release notes, and channel manager (`defaultHiddenInLauncher = true`) |
| `store` | **Store** | `de.faserf.virtual.store` | `faserf-app://store` | Phone + TV | Yes | Unified Store Hub: **F-Droid**, **GitHub Releases**, **Play intents / opt-in `gplayapi`**, **WinGet**, **Official Plugins**, **Audio Extensions**, **GitHub JS Plugins**, and **AI Studio** |
| `messaging_hub` | **Messages** | `de.faserf.virtual.messaginghub` | `faserf-app://messaging-hub` | Phone + TV | Yes | Unified WhatsApp, Telegram (incl. optional TDLib), and Signal inbox with inline reply, contacts enrichment, encrypted 50-message ring buffer, TV privacy blur, and Kids blocking |
| `google_home` | **Google Home** | `de.faserf.virtual.googlehome` | `faserf-app://google-home` | Phone + TV | No | `Merged / Google Home / Home Assistant` source switcher, rooms/devices, Matter commissioning relay, Gemini for Home, and Home Brief |
| `virtual_android` | **Cloud Phone** | `de.faserf.virtual.android` | `faserf-app://virtual-android` | Phone | No | Remote virtual/cloud Android screen stream, installed apps, and notification bridge (`enabledByDefault = false`, hidden until configured) |

### Hermes Domain Virtual Apps (12)

| ID | Title | Virtual Package | Category | Offline | Required Capability | Purpose |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `chats` | **Chats** | `de.faserf.virtual.hermes.chats` | Assistant | Yes | — | Main & specialist AI chat threads synced with Telegram |
| `monitor` | **Monitor** | `de.faserf.virtual.hermes.monitor` | Fleet | No | — | Live services, Docker/Komodo stacks, schedules & health. Alias: `control_center` |
| `automations` | **Routines** | `de.faserf.virtual.hermes.automations` | Fleet | Yes | `home_assistant` | Visual Routine Studio, scenes & cross-device schedules. Aliases: `routines`, `routine_studio`, `automation` |
| `news` | **News** | `de.faserf.virtual.hermes.news` | Knowledge | Yes | — | Personalized feed, reader view & daily briefing. Alias: `briefings_news` |
| `coding_fleet` | **Coding** | `de.faserf.virtual.hermes.coding` | Fleet | No | `paseo` | Remote Paseo/OpenCode coding sessions, PRs & CI checks |
| `team_agora` | **Agora** | `de.faserf.virtual.hermes.agora` | Assistant | No | — | Specialist agents, Council threads & Kanban tasks |
| `knowledge_memory` | **Memory** | `de.faserf.virtual.hermes.memory` | Knowledge | Yes | — | Hybrid RAG search, notes & action receipts |
| `finance` | **Finance** | `de.faserf.virtual.hermes.finance` | Lifestyle | No | — | Portfolio X-Ray, cashflow & savings analytics |
| `gameseerr` | **GameSeerr** | `de.faserf.virtual.hermes.gameseerr` | Lifestyle | No | `gameseerr` | Discover PC/Switch games & 1-tap requests. Alias: `game_seerr` |
| `shop_studio` | **Shop Studio** | `de.faserf.virtual.hermes.shop` | Lifestyle | No | `shop_studio` | Digital product drafts & publish queue |
| `omnidesk` | **OmniDesk** | `de.faserf.virtual.hermes.omnidesk` | Fleet | Yes | `omnidesk` | 8000 Hz keyboard control, Desk Glow & Ambilight tuning |
| `pwa_host` | **Web Apps** | `de.faserf.virtual.hermes.pwa` | Web | Yes | — | Self-hosted web panels & pinned PWA shortcuts |

---

## Navigation Surfaces & Overlays

### Android TV Navigation

- **Top Bar:** `Start · Media · Music · Home · Hermes · Widgets` (direct full-screen overlays, Liquid-Glass pill styling)
- **Home Tabs:** `For You` (Smart Feed, dock, Continue Watching), `Movies & TV` (Hero spotlight, Jellyfin/Emby, Seerr), `Home Assistant` (live entity drawer with room/domain filters), `Hermes AI` (command center + vitals), `Apps` (installed + virtual app grid with managed-icon hiding)

### Dynamic Default TV Dock Layout (12 Slots)

| Slot | Default App / Fallback Order | Slot | Default App / Fallback Order |
| :--- | :--- | :--- | :--- |
| 1 | Settings Virtual App | 7 | Google Play Store Virtual App |
| 2 | Media/Cinema → Jellyfin → Emby → Netflix | 8 | ZDF |
| 3 | Music Virtual App | 9 | ARD |
| 4 | Video Virtual App | 10 | Twitch |
| 5 | Disney+ | 11 | SoundCloud |
| 6 | Prime Video | 12 | Hermes Virtual App |

> **Managed Icon Suppression:** When native hubs (`Media`, `Music`, `Video`) are active, raw backend app icons (YouTube, SmartTube, Spotify, YouTube Music) are automatically suppressed from the TV app grid to avoid duplicates.

### Utility & System Overlays (`EcosystemOverlay.kt`)

Beyond the 25 Virtual Apps, the launcher hosts dedicated adaptive overlays:

- **Setup Wizard** & **QR SSO Login** (OIDC / Launcher Login pairing)
- **Wallpaper & Style** (Material You palettes, built-in 4K wallpapers, custom photo folders, dimming, slideshow)
- **Home Channels Manager** (configure Android TV preview channels and home rows)
- **Routine Studio** (visual trigger/condition/action automation builder)
- **Notification Blocker** & **AI Notification Hub** (clustered digests, snoozes, smart filtering)
- **PWA Manager**, **HA Hybrid App**, & **HA App Builder**
- **Issue Reporter / Diagnostics** (redacted logs & structured diagnostics)
- **Tailscale Screen** & **DBF Departures Screen** (dedicated native UIs)
- **App Updated / Update Available** modals (SHA-256 & signing-certificate verified OTA)

---

## Deep Links & Verified App Links

### Custom URL Schemes (`AndroidManifest.xml` & `EcosystemDeepLinkRouter.kt`)

| Scheme | Example | Target |
| :--- | :--- | :--- |
| `faserf-app://` | `faserf-app://play?type=movie&tmdb=...` | Primary router for all 25 Virtual Apps, `play`, `live`, `feed`, `search`, `routines`, `notification-blocker`, `ai-notifications`, `issue-reporter`, `updates` |
| `smarthome-launcher://` | `smarthome-launcher://settings` | Alternate launcher surface alias |
| `homeassistant://` | `homeassistant://` | Opens Settings / Home Assistant pairing |
| `faserf-handoff://tap` | `faserf-handoff://tap?...` | NFC & cross-device continuity handoff trigger |
| `faserf-vapp://` | `faserf-vapp://...` | Virtual App shortcut launch scheme |
| `mediahub://` / `orpheon://pass` | `mediahub://...` | Legacy Media Hub & pass receiver links |
| `hermes://` / `hermeslink://` | `hermes://...` | Hermes Hub & cross-device links |
| `de.fabiseitz.launcher://` | — | Package-scoped launcher intent scheme |

### Verified HTTP(S) App Links

The router intercepts supported public media and messaging links directly on Android:

- **Music:** `open.spotify.com`, `music.youtube.com`
- **Video:** `youtube.com`, `www.youtube.com`, `m.youtube.com`, `youtu.be`
- **Shorts:** `instagram.com`, `www.instagram.com`, `tiktok.com`, `www.tiktok.com`, `vm.tiktok.com`, `vt.tiktok.com`, `m.tiktok.com`
- **Messaging:** `t.me`, `wa.me`

---

## Related Documentation

- [Virtual Sub-Apps & Subdomain PWA Guide](virtual-subapps-pwa.md) — Subdomain PWAs, wildcard DNS/proxy configs, SSO cookies, Android 18 Beta 1 Recents, Live Updates & Bubbles
- [Integrations & Interfaces](integrations-and-interfaces.md) — All 9 connectors, Home Assistant, Cast, Phone Link, APIs
- [Native Android Capabilities](native-android-capabilities.md) — QS Tiles, Glance Widgets, DreamServices, Assistant, Shizuku
- [Cinema, Music, Video & Cast](cinema-music-video-cast.md) — Playback engines, shaders, HDR/DV, Audio & Video Bridge
- [Plugins & Store Hub](plugins.md) — 38 official plugins (`1` core OS, `33` default-on, `4` opt-in), Rhino/Node 24 sandboxes & fleet sync
