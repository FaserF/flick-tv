# Built-In Plugins Catalog (Schema v2.0)

All **36 official built-in plugins** (`18` Virtual App / Hybrid, `10` Interface / Connector, `8` OS System Feature).
Every plugin has `builtin: true` and `default_enabled: true`. Only `app-store` is core-protected (`removable: false`);
the other **35** plugins can be soft-uninstalled (`removable: true`) and restored anytime from the Store.

| Plugin | Slug | Kind | Platforms | Removable | Description |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Media Hub** | `media-hub` | `hybrid` | android_tv, android_phone, windows, web | Yes | 100% native multi-provider Music Hub (Spotify, YouTube Music, SoundCloud, Radio, synced lyrics, SponsorBlock). |
| **Jellyfin & Emby** | `jellyfin` | `hybrid` | android_tv, android_phone, windows, web | Yes | Native V3 libmpv Cinema client with multi-server Jellyfin and Emby vault, Live TV EPG, offline sync, and HDR/DV. |
| **Seerr** | `seerr` | `virtual_app` | android_tv, android_phone, windows, web | Yes | Discover movies and series with 1-click and advanced 4K or per-season requests tied to connected libraries. |
| **Home Assistant** | `homeassistant` | `hybrid` | android_tv, android_phone, windows, web | Yes | Smart home dashboard, MQTT discovery bridge, and LAN/VPN companion remote integration. |
| **Antigravity Agents** | `antigravity` | `hybrid` | android_tv, android_phone, windows, web | Yes | Opt-in agent control center, native chat, smart quota failover, Android 17 AVF node control, and Zero-G companion. |
| **Streaming Hub** | `streaming-hub` | `hybrid` | android_tv, android_phone, windows | Yes | Unified hub for Disney+, Prime Video, and Netflix with Watch Next integration, MediaSession continuity, and TMDB discovery. |
| **Messaging Hub** | `messaging-hub` | `hybrid` | android_tv, android_phone, windows | Yes | Unified WhatsApp, Telegram, and Signal inbox with inline reply, privacy blur, Kids-profile blocking, and optional TDLib mode. |
| **Native App Store** | `app-store` | `virtual_app` | android_tv, android_phone, windows, web | No (core) | Core-protected unified App Store combining Google Play intents, F-Droid, GitHub Releases, WinGet, and plugin distribution. |
| **Google Home & Gemini** | `google-home` | `hybrid` | android_tv, android_phone, windows | Yes | Google Home structures, devices, Matter commissioning, companion relay, and Gemini for Home natural-language control. |
| **Video Hub** | `video-hub` | `hybrid` | android_tv, android_phone, windows, web | Yes | 4-tier Video Bridge (SmartTube, Morphe YT, ReVanced YT, Official YT) with TV preview channels and signed-in search. |
| **Shorts Hub** | `shorts-hub` | `virtual_app` | android_tv, android_phone, windows, web | Yes | Native vertical feed for Shorts, Reels, and TikTok with configurable focus limits and wellbeing guardrails. |
| **Hermes AI** | `hermes-ai` | `hybrid` | android_tv, android_phone, windows, web | Yes | AI command center with chat threads, Agora council, hybrid RAG memory, news briefings, and smart queue control. |
| **Routine Studio** | `routines` | `virtual_app` | android_tv, android_phone, windows, web | Yes | Visual schedule builder for smart home routines, Quick Settings triggers, and multi-device scenes. |
| **TV Remote** | `tv-remote` | `virtual_app` | android_phone, windows, web | Yes | Dual-transport TV remote over companion WebSocket and Wireless ADB with D-pad, touchpad, keyboard, and app launcher. |
| **Private DNS** | `private-dns` | `hybrid` | android_tv, android_phone, windows | Yes | Automated DNS-over-TLS switcher reacting to SSID, VPN state, and metered networks with Quick Settings tile. |
| **Cloud Phone** | `virtual-android` | `virtual_app` | android_tv, android_phone, windows, web | Yes | Opt-in remote virtual Android screen stream, app launcher, and notification bridge across devices. |
| **Integrations Hub** | `integrations-hub` | `virtual_app` | android_tv, android_phone, windows, web | Yes | Unified dashboard aggregating status cards and quick actions from all installed interface connector plugins. |
| **Updates Hub** | `updates-hub` | `virtual_app` | android_tv, android_phone, windows, web | Yes | Central update tracker for launcher releases, installed plugins, audio extensions, and fleet devices. |
| **MQTT Bridge** | `mqtt-bridge` | `interface` | android_tv, android_phone, windows, web | Yes | Home Assistant MQTT Auto-Discovery publisher exposing device sensors, switches, and media controls. |
| **Tailscale** | `tailscale` | `interface` | android_tv, android_phone, windows, web | Yes | Mesh VPN status monitor, peer overview, exit-node indicator, and on-demand toggle connector. |
| **Paperless-ngx** | `paperless` | `interface` | android_phone, windows, web | Yes | OCR document archive search, upload connector, and OS Share Sheet target for PDFs and images. |
| **ShieldDNS** | `shielddns` | `interface` | android_tv, android_phone, windows, web | Yes | DNS ad-blocking status connector with 5m/15m temporary pause controls and query counter card. |
| **AegisBot** | `aegisbot` | `interface` | android_phone, windows, web | Yes | Moderation filter, checklist, and bot health connector for automated chat and household workflows. |
| **DBF Transit** | `dbf-transit` | `interface` | android_tv, android_phone, windows, web | Yes | Live public transit departure boards, favorite station shelves, and Glance widget provider. |
| **Finance Hub** | `finance-hub` | `interface` | android_phone, windows, web | Yes | Portfolio X-Ray, accounts, cashflow, and savings connector backed by authenticated hub endpoints. |
| **OpenWrt & WoL** | `openwrt` | `interface` | android_tv, android_phone, windows, web | Yes | Router status, LAN/Wi-Fi diagnostics, and one-tap Wake-on-LAN magic packet connector. |
| **Morphe** | `morphe` | `interface` | android_tv, android_phone | Yes | Android video patcher and client handoff bridge supporting the Video Hub fallback chain. |
| **OmniRoute** | `omniroute` | `interface` | android_tv, android_phone, windows, web | Yes | Configurable LLM routing gateway connector for summarization, fallback chat, and smart launcher suggestions. |
| **Web Apps (Generic PWA Host)** | `pwa-apps` | `system_feature` | android_tv, android_phone, windows, web | Yes | Generic PWA app host installing and launching any web app as a first-class launcher icon or TV tile across all 4 platforms. |
| **Ambilight Spatial** | `ambilight-spatial` | `system_feature` | android_tv, windows | Yes | Opt-in screen-to-LED spatial color extraction synced to Home Assistant light segments with daily rate budgeting. |
| **Eye Care & Wellbeing** | `eye-care-wellbeing` | `system_feature` | android_tv, android_phone, windows | Yes | Adaptive Kelvin shift, dimming curve, break reminders, and automatic HDR/Cinema pause guard. |
| **Soundscapes** | `soundscapes` | `system_feature` | android_tv, android_phone, windows, web | Yes | Ambient audio generator for focus, rain, cafe, and sleep noise mixes integrated with the Music Hub. |
| **Cast & Handoff** | `cast-handoff` | `system_feature` | android_tv, android_phone, windows, web | Yes | AES-256-GCM encrypted cross-device Cast receiver/sender, Universal Handoff, NFC tap, and Clipboard Sync. |
| **Notification Blocker** | `notification-blocker` | `system_feature` | android_phone | Yes | Per-app notification suppression rules, quiet hours, and AI digest routing for Android phones. |
| **Kids Profiles** | `kids-profiles` | `system_feature` | android_tv, android_phone | Yes | PIN-protected child profiles, app allowlists, screen-time quotas, and Messaging Hub privacy suppression. |
| **OmniDesk & Peripherals** | `omnidesk-peripherals` | `system_feature` | windows | Yes | Windows desktop workspace automation, XInput controller mapping, display profile switcher, and peripheral controls. |

## Reference Example Plugins (`plugins/examples/`)

| Slug | Kind | JS Hooks |
| :--- | :--- | :--- |
| `hello-virtual-app` | `virtual_app` | `onVirtualAppPage`, `onHomeShelves` |
| `custom-audio-provider` | `audio_provider` | `onAudioSearch`, `onAudioResolveStream` |
| `custom-media-connector` | `media_provider` | `onMediaBrowse`, `onMediaResolveStream`, `onSearch` |
| `custom-rest-interface` | `interface` | `onConnectorCards`, `onAction` |
