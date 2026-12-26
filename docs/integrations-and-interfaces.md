# Integrations, Connectors & Interfaces

Smart Home Launcher acts as a **central protocol & interface hub** for the home. Every connector, media bridge, smart-home protocol, and remote transport can be configured independently at runtime — credentials are never hardcoded and are encrypted per platform.

---

## All 9 Built-In Ecosystem Connectors (`IntegrationsRegistryFactory.kt`)

| Connector | Transport / API | Key Capabilities | Widgets / OS Hooks |
| :--- | :--- | :--- | :--- |
| **Tailscale** | Local VPN state monitor + optional Tailscale API | Peer status, subnet/exit-node visibility, one-tap VPN toggle | `TailscaleGlanceWidget`, `TailscaleOnDemandTileService` |
| **DBF Departures** | Direct transit API (`dbfBaseUrl`) | Live departure boards & favorite stations (`dbfFavoriteStations`) | `DbfGlanceWidget`, dedicated `DbfDeparturesScreen` |
| **FinanceHub** | Authenticated HA panel bridge (`HaPanelAuthBridge`) | Portfolio X-Ray, accounts, cashflow & savings summaries | Accessible via `Integrations` & `Finance` Virtual App |
| **MailHub** | Authenticated HA panel bridge (`HaPanelAuthBridge`) | Unified mail inbox status & badge enrichment | Optional badge integration with Cloud Phone |
| **OpenWrt** | HA panel bridge + UDP Wake-on-LAN (`wolMac`) | Router status, LAN/Wi-Fi overview & Wake-on-LAN magic packet | One-tap `Wake-on-LAN` in Integrations Hub |
| **ShieldDNS** | Direct API / HA bridge + `PrivateDnsController` | Ad-block status, temporary pause (`5m` / `15m`), DoT hostname control | Shares controller with Private DNS tile & widget |
| **AegisBot** | Direct API / HA bridge | Moderation filters, checklists & bot status | Available in Integrations Hub |
| **Paperless-ngx** | Direct REST client (`paperlessUrl` + token) | OCR archive search, upload & PDF/image tagging | **`PaperlessShareActivity`** OS Share Sheet target |
| **Cloud Phone (Virtual Android)** | REST API + HA bridge (opt-in) | Remote Android screen stream, apps & notification bridge | Enabled when `virtualAndroidEnabled` or URL is set |

---

## Smart Home & IoT Interfaces

### Home Assistant (3 Simultaneous Transports)

1. **MQTT Auto-Discovery (`:feature:ha-mqtt-bridge`):** `HaMqttBridgeService` publishes device telemetry, sensors, switches, and media controls directly to Home Assistant via MQTT discovery.
2. **REST Entity API:** Live TV drawer and Phone/Web smart-home views with room/domain filters, optimistic toggles, scene/script triggers, and HLS camera playback.
3. **Authenticated WebSocket Protocol 1:** Pairing via 6-digit code (`flick_tv/connect` compatibility) for real-time TV notifications (with optional images & up to 2 action buttons), launcher/profile management, and header status text (`flick_tv/home_text`). See [Home Assistant Protocol](home-assistant-protocol.md) and [Examples](home-assistant-examples.md).

### Google Home, Matter & Gemini for Home (`:feature:google-home`)

- Unified **`Merged | Google Home | Home Assistant`** source switcher across TV, Phone, and Desktop.
- Structure/room/device view with Matter commissioning relay for TV and Desktop.
- **Gemini for Home** natural-language input (Ask / Mic / Live / Camera Lens) and **Home Brief** summary card.

### Ambilight & Eye Care (`:core:ambilight-core`)

- Opt-in screen-capture (`ScreenCaptureService`) spatial color extraction mapped to Home Assistant LED segment strips (`ambilight_layout`, ΔE thresholds, daily rate budget, pre-sync state restore).
- Adaptive Eye Care stages (Kelvin shift, dim %, break reminders, 2-hour Cinema/HDR pause).

---

## Media, Video & Streaming Interfaces

| Interface | Protocol / Backend | Highlights |
| :--- | :--- | :--- |
| **Jellyfin & Emby** | Multi-server encrypted vault, UDP LAN discovery (`7359`), Quick Connect | Native `libmpv` playback (`:player` process), HDR10/HLG/Dolby Vision, AFR, 13 GLSL shaders (Anime4K, ArtCNN, NVScaler), audio passthrough, Live TV 2D EPG, offline `WorkManager` downloads |
| **Seerr** | REST API linked to Jellyfin/Emby | Trending, Popular, Watchlist, local library matching, 1-click & advanced 4K/per-season requests |
| **Music Hub** | `media_hub` FastAPI + Jellyfin/Emby range streams | 100% native Spotify, YouTube Music, Jellyfin/Emby, SoundCloud & Radio; dual-deck gapless playback, synced lyrics, SponsorBlock, Android Auto |
| **4-Tier Video Bridge** | Android intents + `VideoContentProvider` + TV Preview Channels | Priority: `SmartTube → Morphe YouTube → ReVanced YouTube → Official YouTube` with signed-in search and `finish_on_ended=true` trailers |
| **Streaming Hub** | TMDB / Seerr regional watch providers + `TvContractCompat` | Unified Disney+, Prime Video & Netflix discovery, Watch-Next sync, persisted `MediaSession` continuity |
| **Shorts Hub** | Native vertical player + wellbeing rules | YouTube Shorts, Instagram Reels & TikTok deep-link routing with focus limits |

See [Cinema, Music, Video & Cast](cinema-music-video-cast.md) for pipeline details.

---

## Messaging, Communications & Calls

- **Messaging Hub (`:feature:messaging-hub`):** Unified inbox across **WhatsApp**, **Telegram** (with optional standalone TDLib mode), and **Signal** with inline reply, `READ_CONTACTS` enrichment, encrypted 50-message ring buffer, TV privacy blur, and Kids-profile blocking.
- **Notifications:** Dual notification listener bridge (`LauncherNotificationListenerService`), notification blocker, AI clustering/digest hub, and WebPush VAPID notifications.
- **Voice & Calls:** WebRTC voice calls and Phone Link incoming-call banner (`fullFleet` flavor adds optional SMS/call automation triggers).

---

## Cross-Device Control, Cast & Continuity

| Protocol | Discovery / Port | Security | Capabilities |
| :--- | :--- | :--- | :--- |
| **FaserF Cast (`cast-core`)** | DNS-SD `_faserf-cast._tcp.` · TCP `48640` (fallback) | ECDH (`secp256r1` / `X25519`) + 6-digit SAS + **AES-256-GCM** | Phone ↔ TV ↔ Desktop video, Live TV & Music Queue casting; bidirectional queue & track control |
| **TV Companion Server** | LAN WebSocket `:8765` | Paired session token | Low-latency D-Pad, touchpad, pointer, gamepad, keyboard, app launcher, screenshot, screen-off audio |
| **Windows Remote Agent** | Streamable-HTTP MCP `:8000/mcp` (2025-03-26) + Companion v2 `:8765` / `/ws/remote` + Hub proxy `/api/v1/remote/windows/{host_id}/...` | Paired Bearer token + 3-tier policy (`TIER_0_READ`, `TIER_1_INTERACTIVE`, `TIER_2_PRIVILEGED`: `DISABLED`, `LOCAL_PROMPT`, `PAIRED_TOKEN`, `TELEGRAM_APPROVAL`) + SSRF host allowlist | SSH-less 23-tool `windows-mcp` replacement: vitals, screenshot, input, windows, processes, files, guarded shell, clipboard, Windows Toasts, system lock/mute/power, and audit trail |
| **Wireless ADB** | TCP `:5555` / loopback `127.0.0.1:5555` | ADB pairing / `DUMP` permission | Protected-package debloat (undo/restore), APK/split-APK sideload, file browser, animation scale, guarded shell |
| **Universal Handoff & Clipboard Sync** | Hub WebSocket + NFC (`faserf-handoff://tap`) | Authenticated session + WAN approval prompt | Resume media or virtual apps across Phone, TV, Desktop & Web; proximity handoff suggestions |
| **Phone Link** | `PhoneLinkService` + `MediaProjection` | Explicit consent + paired hub | Screen streaming, notifications, photos, files, SMS & call bridge to Desktop/Web |

---

## AI, Agent & Automation Interfaces

- **Hermes Hub (`hermes_hub`, `:8091`):** Chat threads, specialist Council (`Agora`), Kanban, hybrid RAG `Memory`, News briefings, Smart Queue, Topology, and Telemetry.
- **Antigravity Agents (`:feature:antigravity`):** Agent monitoring, native chat, smart quota failover, Android 17 AVF node control, and Zero-G companion.
- **Pixel AI / OmniRoute (`:feature:pixel-ai`):** Local + OmniRoute fallback AI engine, app predictions, suggestion bar, and Android AppFunctions.
- **Coding Fleet (Paseo / OpenCode):** Remote coding session management, PRs & CI check status.
- **Automation & Webhooks:** Inbound automation webhooks, MCP tool endpoints (`/api/mcp`), A2A endpoints (`/a2a/*`), and `Routine Studio` visual schedules.

---

## Security & Secret Storage Policy

| Platform | Secret Storage | Transport / Auth Controls |
| :--- | :--- | :--- |
| **Android** | `EncryptedSharedPreferences` + Android Keystore | `DUMP`-guarded `FaserfConfigReceiver`; redacted JSON logs (`*_token`, `*_password`, `*_api_key` masked) |
| **Windows Desktop** | Windows **DPAPI** (`Crypt32Util`) under `%APPDATA%\FaserF\SmartHomeLauncher\secrets\` | Hardened `faserf-app://` URI argument parsing; no plaintext tokens on disk |
| **Unified Server Hub** | Infisical / environment variables | Bearer/HMAC webhook & media auth, `TRUSTED_PROXY_CIDRS` validation, real `502`/`503` upstream errors |
| **Plugin Fleet Sync** | **AES-256-GCM** with `HKDF-SHA256` key from Launcher Login token | Client-side E2EE before calling `/api/v1/launcher/plugins/sync` |
| **Public Repo Guard** | `scripts/check-privacy.py` & `scripts/check-branding.py` | Blocks private IPs, secrets, local home paths, and personal emails |

---

## Related Documentation

- [Plugins Standard & Catalog](plugins.md) — All 38 official plugins (`1` core OS, `33` default-on, `4` opt-in) & sandbox runtimes
- [Windows Desktop & Remote Agent](windows-desktop.md) — `:8000/mcp`, Companion v2 `:8765`, 3-tier policy & 23-tool matrix
- [Web PWA & Server Hub](web-and-server-hub.md) — Gateway routing, Docker image & feature flags
- [Home Assistant Protocol](home-assistant-protocol.md) — WebSocket Protocol 1 reference
- [ADB Settings Reference](adb-settings.md) — `FaserfConfigReceiver` commands & tuning keys
