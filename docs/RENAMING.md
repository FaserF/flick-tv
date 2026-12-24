# Renaming the Project (Single Source of Truth)

Runtime branding, service identifiers, mDNS labels, PWA manifest fields, HTML
titles, and default ports are centralized so renaming the project later stays
small and predictable.

## 1. Edit the Canonical Identity File

Update [`app-identity.json`](../app-identity.json) at the repository root:

- `displayName` — UI header, HTML `<title>`, PWA `name`, Cast receiver title, mDNS label
- `shortName` — PWA `short_name`
- `subtitle` / `description` — Hub subtitle and manifest description
- `slug` — Canonical service/network alias (e.g. `smarthome-hub`)
- `serviceId` — `/api/health` `service` identifier
- `imageRepo` — Container registry path (e.g. `ghcr.io/<owner>/<repo>-hub`)
- `repoSlug` — GitHub `<owner>/<repo>`
- `packageId` — Android application package ID
- `mdnsService` — LAN discovery service type
- `defaultHost`, `defaultPort`, `mediaInternalPort`, `hermesInternalPort` — Default bind addresses/ports

Both Python (`server/config.py`) and the Web PWA (`web/vite.config.ts` →
`web/src/config/appIdentity.ts`) read directly from `app-identity.json`.

## 2. Optional Runtime Overrides (No Rebuild Required)

Set environment variables on Docker Compose / Kubernetes / HA Add-on:

- `APP_DISPLAY_NAME`, `APP_SHORT_NAME`, `APP_SUBTITLE`, `APP_DESCRIPTION`
- `APP_SLUG`, `APP_SERVICE_ID`, `APP_IMAGE_REPO`, `APP_REPO_SLUG`
- `APP_PACKAGE_ID`, `APP_MDNS_SERVICE`

## 3. Sync Static / External References

When changing the name permanently across repositories, update:

1. `web/public/manifest.webmanifest` (`name`, `short_name`) — enforced by `server/tests/test_unified_config.py`.
2. `.github/workflows/docker.yml` — GHCR image name.
3. `web/src/i18n/{en,de}.json` — `app.title` / `app.subtitle` if localized strings differ.
4. `hassio-addons/media-hub/config.yaml` — HA add-on `name`, `slug`, `image`, `url`.
5. Docker Compose stack (`image:`, `container_name:`, network `aliases:`).

## 4. Thin-Proxy Mode (Optional HA Add-on)

Set `HUB_UPSTREAM_URL` (or HA Add-on option `upstream_hub_url`) to run the
container solely as an Ingress-safe HTTP/WebSocket reverse proxy targeting a
central hub instance without spawning local engines or a second database.
