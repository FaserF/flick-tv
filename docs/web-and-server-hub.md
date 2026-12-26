# Web PWA & Unified Server Hub

The **Smart Home Launcher Super-App Hub** combines a **React 19 + TypeScript + Vite PWA** (`web/`) with a supervised multi-process Python backend (`server/`) packaged as a multi-arch Docker image (`ghcr.io/faserf/smarthome-launcher-hub:latest`) and a Home Assistant Add-on (`media-hub`).

---

## Process Architecture (`server/entrypoint.py`)

`python3 -m server.entrypoint` supervises three processes with exponential-backoff restart (or runs in thin-proxy mode when `HUB_UPSTREAM_URL` is set):

| Process | Module | Default Bind | Responsibility |
| :--- | :--- | :--- | :--- |
| **Unified Gateway** | `server.gateway` (`aiohttp`) | `0.0.0.0:8198` | Serves `web/dist` (HA Ingress compatible), `/api/health`, HTTP streaming & WebSocket reverse proxy |
| **Media Hub Engine** | `server.media_hub.main:app` (`FastAPI`/`uvicorn`) | `127.0.0.1:8199` | Music, Cinema, Video, Shorts, Live TV EPG, Lyrics, SponsorBlock, Cast, Together Rooms, Handoff, Backups, Plugin Sync, MCP tools |
| **Hermes Hub Engine** | `server.hermes_hub.main` (`aiohttp`) | `127.0.0.1:8091` | Hermes Chat, Agents, Conductor, A2A, Smart Home, Routines, Comms/Webhooks, WebPush/WebRTC Calls, News, Telemetry, Optional Finance/OCR/Shop |

### Gateway Route Prefixes (`server/gateway.py`)

- **Routed to `media_hub` (`:8199`):** `/api/mcp`, `/api/media/*`, `/api/playback/*`, `/api/extensions/*`, `/api/v1/{status,extensions,auth,playback,audio,library,home,history,search,collection,stream,resolve,lyrics,stats,mixes,queue,playlists,scrobble,sleep-timer,content-filter,radio,user,cache,pass,vault,ecosystem,sync,video,shorts,cinema,guides,settings}/*`, `/api/v1/launcher/backups`, `/api/v1/launcher/plugins/sync`, `/api/cast/*`, `/api/together/*`, `/api/backups/*`, `/api/tv/*`, `/api/handoff/*`.
- **Routed to `hermes_hub` (`:8091`):** All other `/api/*`, `/a2a/*`, and `/ws/*` routes.
- **Health endpoint:** `GET /api/health` returns gateway status and active feature flags.
- **Upstream errors:** Disabled modules return `503`; unreachable upstreams return `502` (never fake `200 OK`).

---

## React 19 Web PWA & Telegram Mini App (`web/`)

Built with **React 19**, **TypeScript**, **Vite**, **Tailwind CSS v4**, and `@faserf/addon-ui` with `base: "./"` so it runs cleanly under Home Assistant Ingress, standalone browsers, or as a Telegram Mini App.

### Primary Views (`web/src/components/`)

| View | File | Capabilities |
| :--- | :--- | :--- |
| **Overview** | `OverviewView.tsx` | System status, active sessions, paired devices, setup state & quick actions |
| **First-Run Setup Wizard** | `SetupWizardModal.tsx` | Preset picker (`minimal_standalone`, `default`, `faserf_default`), instance name, locale, auth mode & optional integration URLs (re-openable from Settings) |
| **Media Suite** | `MediaView.tsx` | Unified tabs: Home, Library, Search, Live Radio, Cinema (Jellyfin/Emby + Seerr + Live TV EPG + Watch Party), Video Hub, Audio Lab, Karaoke Lyrics, Listening Stats, Cast Modal, Provider Vault |
| **Smart Home** | `SmartHomeView.tsx` | Room/domain entity controls, scenes & scripts, TV Remote card (`TvRemoteCard.tsx`) |
| **Routine Studio** | `RoutineStudioView.tsx` | Visual trigger/condition/action editor (`routines/RoutineVisualEditor.tsx`) |
| **Hermes AI** | `HermesView.tsx` | Multi-thread AI chat & specialist workspaces |
| **Comms** | `CommsView.tsx` | Notifications, unified messages & WebRTC call controls |
| **Antigravity** | `AntigravityView.tsx` | Agent monitoring & showcase card |
| **Plugins & Sync** | `PluginsSyncView.tsx` | All 38 modular plugins (incl. opt-in badges), audio extensions & fleet sync management |
| **Generic PWA Apps** | `PwaAppsPanel.tsx` | Install, pin, and launch arbitrary web apps as first-class tiles across all 4 platforms |
| **Morphe (Opt-In)** | `MorpheAppsPanel.tsx` | Video patcher status, catalog, build runs & Android relay handoff (`MORPHE_ENABLED`) |
| **SwitchCraft (Opt-In)** | `switchcraft/SwitchCraftView.tsx` | Windows installer analyzer, silent switches, Intune/Exchange, WinGet & Windows relay (`SWITCHCRAFT_ENABLED`) |
| **NexScore (Opt-In)** | `nexscore/NexScoreView.tsx` | Tabletop scoreboards (incl. Volleyball PDF reports), AI-bot card games, party decks, Sudoku & 5-digit Hub multiplayer (`NEXSCORE_ENABLED`) |
| **Suite Apps** | `miniapps/SuiteAppsView.tsx` | Quick access to Hermes domain apps inside the browser |
| **Phone Link** | `phonelink/WebPhoneLinkPanel.tsx` | Remote phone notifications, files, photos & screen preview |
| **Settings** | `SettingsView.tsx` | Theme, language (`EN`/`DE`), hide/gray unavailable standalone features toggle, Setup Wizard launcher, media/provider & hub settings |
| **Global Shell** | `GlobalCommandPalette.tsx` (`Ctrl`/`Cmd+K`), `ContinuityDockBar`, `ActiveHandoffBar`, `ProximityHandoffBanner`, `WanApprovalDialog`, `cast-receiver.html` | Instant search/navigation, cross-device handoff, clipboard sync & Web Cast receiver |

---

## Node.js 24 Audio Extension Sandbox

The runtime container bundles **Node.js 24 LTS** so third-party and AI-generated audio extensions execute inside an isolated `node:vm` sandbox (`server/plugins/music/runtime/sandbox_host.mjs`), matching the Android/Desktop pure-JVM **Mozilla Rhino `1.7.15`** sandbox.

Bidirectional sync between Launcher clients and Media Hub runs through `GET/POST /api/v1/launcher/plugins/sync` with AES-256-GCM encrypted plugin secrets (HKDF-SHA256 key derived from the Launcher Login token).

---

## Environment Variables & Feature Flags (`server/config.py`)

| Env Var | Default | Purpose |
| :--- | :--- | :--- |
| `HUB_HOST` | `0.0.0.0` | Gateway listen host |
| `HUB_PORT` | `8198` | External HTTP/WebSocket port |
| `MEDIA_HUB_INTERNAL_PORT` | `8199` | Internal FastAPI `media_hub` port |
| `HERMES_HUB_INTERNAL_PORT` | `8091` | Internal `aiohttp` `hermes_hub` port |
| `HUB_STATIC_DIR` | `/srv/web/dist` | Built React SPA directory |
| `DATA_DIR` | `/data` | Persistent runtime state directory |
| `HUB_UPSTREAM_URL` | `""` | Enable thin-proxy mode pointing to a central hub |
| `STREAM_GATEWAY_URL` | `""` | Optional external stream gateway URL |
| `LOG_LEVEL` | `INFO` | Python logging level |
| `HUB_ENABLE_MEDIA` | `true` | Music, Cinema, Live TV, Cast, Together Rooms, Extensions & Backups |
| `HUB_ENABLE_HERMES` | `true` | Hermes Chat, Agents, Conductor, A2A, Smart Queue, Topology & Telemetry |
| `HUB_ENABLE_WEBHOOKS` | `true` | Inbound automation webhooks |
| `HUB_ENABLE_CALLS` | `true` | WebPush VAPID notifications & WebRTC voice calls |
| `HUB_ENABLE_FINANCE` | `false` | Opt-in finance, trading webhooks & tax classification |
| `HUB_ENABLE_OCR` | `false` | Opt-in document OCR bridge |
| `HUB_ENABLE_SHOP` | `false` | Opt-in shop publishing workflow |
| `SWITCHCRAFT_ENABLED` | `false` | Opt-in SwitchCraft installer analysis, WinGet, Intune & Windows relay routes (`/api/v1/switchcraft/*`) |
| `MORPHE_ENABLED` | `false` | Opt-in Morphe video patcher catalog, build runs & deploy routes (`/api/v1/morphe/*`) |
| `NEXSCORE_ENABLED` | `false` | Opt-in NexScore scoreboards, party decks, sync & multiplayer room routes (`/api/v1/nexscore/*`) |

Identity overrides (`APP_DISPLAY_NAME`, `APP_SHORT_NAME`, `APP_SLUG`, `APP_SERVICE_ID`, `APP_IMAGE_REPO`, `APP_REPO_SLUG`, `APP_PACKAGE_ID`, `APP_MDNS_SERVICE`) read from `app-identity.json` by default. See [Renaming Guide](RENAMING.md).

---

## Standalone Mode, 3 Presets & One-Time Bootstrap

The hub runs cleanly with **zero external backends required** and grays out unconfigured integrations instead of crashing (users can optionally hide unavailable entries via **Settings → Hide unavailable features** / `shl.hideUnavailableFeatures`).

| Preset | Purpose | Opt-In Plugins (`morphe`, `omnidesk-peripherals`, `switchcraft`, `nexscore`) |
| :--- | :--- | :---: |
| `minimal_standalone` | Local launcher, PWA host & core controls without external services | Off |
| `default` | Media Hub, Smart Home & webhooks ready for home servers | Off |
| `faserf_default` | Full ecosystem including Hermes AI, agents, automation templates & opt-in modules | On |

### One-Time Bootstrap Config (`/data/import/`)

Drop `server-config.yaml` (or `.yml` / `.json`) into `./data/import/` (mapped to `/data/import/` inside the container). On startup the server imports it once and archives it to `/data/import/processed/<stem>.<timestamp>.imported.<ext>` (or `.failed.<ext>` with `.failed.error.txt`).

- **Client bootstrap endpoint:** `GET /api/v1/client-bootstrap` returns the active `preset`, `capabilities`, `client_defaults`, `smarthome_entities`, and `automation_templates`.
- **Setup Wizard endpoints:** `GET/POST /api/v1/setup` persists `setup_completed`, `preset`, `instance_name`, `default_locale`, auth mode, and optional integration URLs.

---

## Deployment & Local Development

### Single-Docker Quickstart (`docker-compose.example.yml`)

```bash
mkdir -p ./data/import
cp runtime-config/server-config.example.yaml ./data/import/server-config.yaml
# Optional: edit preset or integration URLs before first start
docker compose -f docker-compose.example.yml up -d
```

`HUB_SESSION_SECRET` is auto-generated and persisted at `/data/.session_secret` if unset. Open `http://127.0.0.1:8198` to run the **First-Run Setup Wizard**.

Or run directly with `docker run`:

```bash
docker run -d --name smarthome-launcher-hub \
  -p 8198:8198 \
  -v smarthome-hub-data:/data \
  -e HUB_ENABLE_MEDIA=true \
  -e HUB_ENABLE_HERMES=true \
  ghcr.io/faserf/smarthome-launcher-hub:latest
```

Verify health:

```bash
curl -fsS http://127.0.0.1:8198/api/health
```

### Local Development

```bash
# Web PWA
cd web && npm install && npx tsc --noEmit && npm run build && npm test

# Backend tests
pytest server/tests

# Start full supervised hub
python3 -m server.entrypoint
```

> **Security:** Protect external endpoints with Bearer/HMAC tokens and configure `TRUSTED_PROXY_CIDRS` behind reverse proxies. Never expose unauthenticated ports directly to the public internet.

---

## Related Documentation

- [Architecture Overview](../ARCHITECTURE.md)
- [Super-App Architecture & Cutover](super-app-architecture.md)
- [Streaming & FFmpeg Offload Guide](STREAMING_OFFLOAD.md)
- [Integrations & Interfaces](integrations-and-interfaces.md)
