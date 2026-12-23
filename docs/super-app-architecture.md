# Smart Home Launcher — Unified Super-App Architecture

Smart Home Launcher consolidates all launcher, media, smart home, and AI hub surfaces into a single public source of truth (`FaserF/smarthome-launcher`).

## Components

| Surface | Path | Runtime / Build |
|---|---|---|
| **Android TV & Phone Launcher** | `app/`, `core/`, `feature/` | Kotlin + Jetpack Compose, per-ABI APKs (`build.yml`) |
| **Windows Desktop App** | `desktop/app/` | Compose Desktop + libmpv + JNA (`windows-desktop` job in `build.yml`) |
| **Unified Web App & Telegram Mini App** | `web/` | React 19 + TypeScript + Vite + Tailwind v4 PWA (`base: "./"` for HA Ingress) |
| **Unified Hub Backend** | `server/` | `gateway.py` (`:8198`) routing `media_hub` (FastAPI `:8199`) & `hermes_hub` (aiohttp `:8091`) |
| **Multi-Arch Docker Image** | `Dockerfile` | `ghcr.io/faserf/smarthome-launcher-hub:latest` (`linux/amd64`, `linux/arm64`) |
| **Home Assistant Add-on** | `FaserF/hassio-addons/media-hub` | Thin wrapper pulling the GHCR image, keeping slug `media-hub` |

## Feature Flags (Backend & Add-on)

All domains are controlled via environment variables (or HA Add-on options):

| Env Var | Default | Description |
|---|---|---|
| `HUB_ENABLE_MEDIA` | `true` | Music, Cinema, Live TV, Cast, Together Rooms, Extensions & Backups |
| `HUB_ENABLE_HERMES` | `true` | Hermes Chat, Agents, Conductor, A2A, Smart Queue, Topology & Telemetry |
| `HUB_ENABLE_WEBHOOKS` | `true` | Inbound automation webhooks |
| `HUB_ENABLE_CALLS` | `true` | WebPush VAPID notifications & WebRTC voice calls |
| `HUB_ENABLE_FINANCE` | `false` | Opt-in finance, trading webhooks & tax classification |
| `HUB_ENABLE_OCR` | `false` | Opt-in document OCR bridge |
| `HUB_ENABLE_SHOP` | `false` | Opt-in shop publishing workflow |

## Internationalization (EN Default + DE Informal)

Every surface uses EN as the default language with live switching (`system` / `en` / `de`, resolving to `de` for German OS locales and `en` otherwise):

- **Android & Desktop:** Standard Android `strings.xml` format (`res/values{,-de}/strings.xml`, `desktop/app/src/main/resources/i18n/values{,-de}/strings.xml`)
- **Web PWA:** `web/src/i18n/{en,de}.json`
- **HA Add-on:** `translations/{en,de}.yaml`
- **Enforcement:** Centralized `FaserF/repo-template/scripts/check_i18n.py` via `reusable-linter.yml@v8`

## Cutover Checklist

1. Build & test `web/` (`npm install && npx tsc --noEmit && npm run build && npm test`) and `server/` (`pytest server/tests`).
2. Push `FaserF/smarthome-launcher` to trigger `build.yml` (Android + Windows) and `docker.yml` (GHCR multi-arch image).
3. Update `FaserF/hassio-addons/media-hub` on Home Assistant and verify `/api/health` and Ingress UI.
4. Repoint external reverse proxy / tunnel hostname to the HA Add-on (`:8198`) and verify with Playwright E2E in EN and DE.
5. Move any private compose stacks, MCPs, and secret-sync scripts to your private infra repo (`FaserF/wiki-docs`), then archive `FaserF/Jarvis`.
