# Built-In Plugins Catalog (Schema v2.0)

All **58 official modular plugins** (`10` `hybrid`, `10` `virtual_app`, `10` `interface`, `8` `system_feature`, plus `10` `notification_source`, `6` `update_source`, and `4` `autonomous_assistant`).
Lifecycle split: **1 core OS** (`app-store`, `core_protected: true`, `removable: false`), **47 default-on** (`default_enabled: true`, `removable: true`), and **10 opt-in** (`availability: "opt_in"`, `default_enabled: false`, `removable: true`).

| Plugin | Slug | Kind | Availability | Platforms | Removable | Description |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Media Hub** | `media-hub` | `hybrid` | `default_on` | android_tv, android_phone, windows, web | Yes | 100% native multi-provider Music Hub (Spotify, YouTube Music, SoundCloud, Radio, synced lyrics, SponsorBlock). |
| **Jellyfin & Emby** | `jellyfin` | `hybrid` | `default_on` | android_tv, android_phone, windows, web | Yes | Native V3 libmpv Cinema client with multi-server Jellyfin and Emby vault, Live TV EPG, offline sync, and HDR/DV. |
| **Seerr** | `seerr` | `virtual_app` | `default_on` | android_tv, android_phone, windows, web | Yes | Discover movies and series with 1-click and advanced 4K or per-season requests tied to connected libraries. |
| **Home Assistant** | `homeassistant` | `hybrid` | `default_on` | android_tv, android_phone, windows, web | Yes | Smart home dashboard, MQTT discovery bridge, and LAN/VPN companion remote integration. |
| **Antigravity Agents** | `antigravity` | `hybrid` | `opt_in` | android_tv, android_phone, windows, web | Yes | Opt-in agent control center, native chat, smart quota failover, Android 17 AVF node control, and Zero-G companion. |
| **Streaming Hub** | `streaming-hub` | `hybrid` | `default_on` | android_tv, android_phone, windows | Yes | Unified hub for Disney+, Prime Video, and Netflix with Watch Next integration, MediaSession continuity, and TMDB discovery. |
| **Messaging Hub** | `messaging-hub` | `hybrid` | `default_on` | android_tv, android_phone, windows | Yes | Unified WhatsApp, Telegram, and Signal inbox with inline reply, privacy blur, Kids-profile blocking, and optional TDLib mode. |
| **Native App Store** | `app-store` | `virtual_app` | `core_os` | android_tv, android_phone, windows, web | No (core) | Core-protected unified App Store combining Google Play intents, F-Droid, GitHub Releases, WinGet, and plugin distribution. |
| **Google Home & Gemini** | `google-home` | `hybrid` | `default_on` | android_tv, android_phone, windows | Yes | Google Home structures, devices, Matter commissioning, companion relay, and Gemini for Home natural-language control. |
| **Video Hub** | `video-hub` | `hybrid` | `default_on` | android_tv, android_phone, windows, web | Yes | 4-tier Video Bridge (SmartTube, Morphe YT, ReVanced YT, Official YT) with TV preview channels and signed-in search. |
| **Shorts Hub** | `shorts-hub` | `virtual_app` | `default_on` | android_tv, android_phone, windows, web | Yes | Native vertical feed for Shorts, Reels, and TikTok with configurable focus limits and wellbeing guardrails. |
| **Hermes AI** | `hermes-ai` | `hybrid` | `default_on` | android_tv, android_phone, windows, web | Yes | AI command center with chat threads, Agora council, hybrid RAG memory, news briefings, and smart queue control. |
| **Routine Studio** | `routines` | `virtual_app` | `default_on` | android_tv, android_phone, windows, web | Yes | Visual schedule builder for smart home routines, Quick Settings triggers, and multi-device scenes. |
| **TV Remote** | `tv-remote` | `virtual_app` | `default_on` | android_phone, windows, web | Yes | Dual-transport TV remote over companion WebSocket and Wireless ADB with D-pad, touchpad, keyboard, and app launcher. |
| **Private DNS** | `private-dns` | `hybrid` | `default_on` | android_tv, android_phone, windows | Yes | Automated DNS-over-TLS switcher reacting to SSID, VPN state, and metered networks with Quick Settings tile. |
| **Cloud Phone** | `virtual-android` | `virtual_app` | `default_on` | android_tv, android_phone, windows, web | Yes | Opt-in remote virtual Android screen stream, app launcher, and notification bridge across devices. |
| **Integrations Hub** | `integrations-hub` | `virtual_app` | `default_on` | android_tv, android_phone, windows, web | Yes | Unified dashboard aggregating status cards and quick actions from all installed interface connector plugins. |
| **Updates Hub** | `updates-hub` | `virtual_app` | `default_on` | android_tv, android_phone, windows, web | Yes | Central update tracker for launcher releases, installed plugins, audio extensions, and fleet devices. |
| **MQTT Bridge** | `mqtt-bridge` | `interface` | `default_on` | android_tv, android_phone, windows, web | Yes | Home Assistant MQTT Auto-Discovery publisher exposing device sensors, switches, and media controls. |
| **Tailscale** | `tailscale` | `interface` | `default_on` | android_tv, android_phone, windows, web | Yes | Mesh VPN status monitor, peer overview, exit-node indicator, and on-demand toggle connector. |
| **Paperless-ngx** | `paperless` | `interface` | `default_on` | android_phone, windows, web | Yes | OCR document archive search, upload connector, and OS Share Sheet target for PDFs and images. |
| **ShieldDNS** | `shielddns` | `interface` | `default_on` | android_tv, android_phone, windows, web | Yes | DNS ad-blocking status connector with 5m/15m temporary pause controls and query counter card. |
| **AegisBot** | `aegisbot` | `interface` | `default_on` | android_phone, windows, web | Yes | Moderation filter, checklist, and bot health connector for automated chat and household workflows. |
| **DBF Transit** | `dbf-transit` | `interface` | `default_on` | android_tv, android_phone, windows, web | Yes | Live public transit departure boards, favorite station shelves, and Glance widget provider. |
| **Finance Hub** | `finance-hub` | `interface` | `default_on` | android_phone, windows, web | Yes | Portfolio X-Ray, accounts, cashflow, and savings connector backed by authenticated hub endpoints. |
| **OpenWrt & WoL** | `openwrt` | `interface` | `default_on` | android_tv, android_phone, windows, web | Yes | Router status, LAN/Wi-Fi diagnostics, and one-tap Wake-on-LAN magic packet connector. |
| **Morphe** | `morphe` | `interface` | `opt_in` | android_tv, android_phone, web | Yes | Android video patcher and client handoff bridge supporting the Video Hub fallback chain. |
| **OmniRoute** | `omniroute` | `interface` | `default_on` | android_tv, android_phone, windows, web | Yes | Configurable LLM routing gateway connector for summarization, fallback chat, and smart launcher suggestions. |
| **Web Apps (Generic PWA Host)** | `pwa-apps` | `system_feature` | `default_on` | android_tv, android_phone, windows, web | Yes | Generic PWA app host installing and launching any web app as a first-class launcher icon or TV tile across all 4 platforms. |
| **Ambilight Spatial** | `ambilight-spatial` | `system_feature` | `default_on` | android_tv, windows | Yes | Opt-in screen-to-LED spatial color extraction synced to Home Assistant light segments with daily rate budgeting. |
| **Eye Care & Wellbeing** | `eye-care-wellbeing` | `system_feature` | `default_on` | android_tv, android_phone, windows | Yes | Adaptive Kelvin shift, dimming curve, break reminders, and automatic HDR/Cinema pause guard. |
| **Soundscapes** | `soundscapes` | `system_feature` | `default_on` | android_tv, android_phone, windows, web | Yes | Ambient audio generator for focus, rain, cafe, and sleep noise mixes integrated with the Music Hub. |
| **Cast & Handoff** | `cast-handoff` | `system_feature` | `default_on` | android_tv, android_phone, windows, web | Yes | AES-256-GCM encrypted cross-device Cast receiver/sender, Universal Handoff, NFC tap, and Clipboard Sync. |
| **Notification Blocker** | `notification-blocker` | `system_feature` | `default_on` | android_phone | Yes | Per-app notification suppression rules, quiet hours, and AI digest routing for Android phones. |
| **Kids Profiles** | `kids-profiles` | `system_feature` | `default_on` | android_tv, android_phone | Yes | PIN-protected child profiles, app allowlists, screen-time quotas, and Messaging Hub privacy suppression. |
| **OmniDesk & Peripherals** | `omnidesk-peripherals` | `system_feature` | `opt_in` | windows, web | Yes | Windows desktop workspace automation, XInput controller mapping, display profile switcher, and peripheral controls. |
| **SwitchCraft** | `switchcraft` | `virtual_app` | `opt_in` | windows, web | Yes | Windows installer analysis, silent-switch discovery, Intune packaging, and VirusTotal scanning companion. |
| **NexScore** | `nexscore` | `virtual_app` | `opt_in` | android_tv, android_phone, windows, web | Yes | All-in-one tabletop scoreboards (incl. Volleyball DVV/BVV/Beach PDF reports), AI-bot digital card games, party decks, Sudoku campaign, and 5-digit Hub multiplayer. |

## Opt-In Plugins — Schema v2.0 Metadata

| Slug | `preset_defaults` | `platform_capabilities` | `companion_requirements` |
| :--- | :--- | :--- | :--- |
| `morphe` | `minimal_standalone: false`, `default: false`, `faserf_default: true` | `android_tv: native`, `android_phone: native`, `web: remote_relay` | None |
| `omnidesk-peripherals` | `minimal_standalone: false`, `default: false`, `faserf_default: true` | `windows: native`, `web: remote_relay` | `local_windows_sidecar` |
| `switchcraft` | `minimal_standalone: false`, `default: false`, `faserf_default: true` | `windows: native`, `web: remote_relay` | `local_windows_agent` |
| `nexscore` | `minimal_standalone: false`, `default: false`, `faserf_default: true` | `android_tv: native`, `android_phone: native`, `windows: native`, `web: native` | None |

## Reference Example Plugins (`plugins/examples/`)

| Slug | Kind | JS Hooks |
| :--- | :--- | :--- |
| `hello-virtual-app` | `virtual_app` | `onVirtualAppPage`, `onHomeShelves` |
| `custom-audio-provider` | `audio_provider` | `onAudioSearch`, `onAudioResolveStream` |
| `custom-media-connector` | `media_provider` | `onMediaBrowse`, `onMediaResolveStream`, `onSearch` |
| `custom-rest-interface` | `interface` | `onConnectorCards`, `onAction` |
