# Virtual Sub-Apps & Subdomain PWA Guide

Every **Smart Home Launcher** Virtual App (**13 Core** + **12 Hermes Domain**) and **3 optional Plugin Sub-Apps** (`nexscore`, `switchcraft`, `morphe`) operates as a **first-class standalone Sub-App** across **Android 18 Beta 1**, **Android TV**, and **Subdomain-Aware Web PWAs**.

> **Single Source of Truth (SSoT):** `FaserF/repo-template/contracts/virtual-subapps.v1.json` (mirrored at `server/subapps_catalog.json`), consumed by `de.faserf:virtual-apps-core`, `de.faserf:notify-android`, `@faserf/pwa-core`, and `server/subapps.py`.

---

## Complete Sub-App Catalog (25 + 3 Optional)

| ID | Title | Subdomain Slug | `<activity-alias>` | Notification Channel | Live Updates | Bubbles |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `settings` | Settings | `settings` | Yes (Core) | `vapp_settings` | — | — |
| `tv_remote` | Remote | `remote` | Yes (Core) | `vapp_tv_remote` | — | — |
| `media` | Media | `media` | Yes (Core) | `vapp_media` | Yes | — |
| `music` | Music | `music` | Yes (Core) | `vapp_music` | Yes | — |
| `shorts` | Shorts | `shorts` | Yes (Core) | `vapp_shorts` | — | — |
| `hermes` | Hermes | `hermes` | Yes (Core) | `vapp_hermes` | — | Yes |
| `agents` | Agents | `agents` | Yes (Core) | `vapp_agents` | — | — |
| `integrations` | Plugins | `plugins` | Yes (Core) | `vapp_integrations` | — | — |
| `updates` | Updates | `updates` | Yes (Core) | `vapp_updates` | Yes | — |
| `store` | Store | `store` | Yes (Core) | `vapp_store` | — | — |
| `messaging_hub` | Messages | `messages` | Yes (Core) | `vapp_messaging_hub` | — | Yes |
| `google_home` | Google Home | `home` | Yes (Core) | `vapp_google_home` | — | — |
| `virtual_android` | Cloud Phone | `cloudphone` | Yes (Core) | `vapp_virtual_android` | — | — |
| `chats` | Chats | `chats` | Shortcut/Recents | `vapp_chats` | — | Yes |
| `monitor` | Monitor | `monitor` | Shortcut/Recents | `vapp_monitor` | Yes | — |
| `automations` | Routines | `routines` | Shortcut/Recents | `vapp_automations` | — | — |
| `news` | News | `news` | Shortcut/Recents | `vapp_news` | — | — |
| `coding_fleet` | Coding | `coding` | Shortcut/Recents | `vapp_coding_fleet` | Yes | — |
| `team_agora` | Agora | `agora` | Shortcut/Recents | `vapp_team_agora` | — | — |
| `knowledge_memory` | Memory | `memory` | Shortcut/Recents | `vapp_knowledge_memory` | — | — |
| `finance` | Finance | `finance` | Shortcut/Recents | `vapp_finance` | — | — |
| `gameseerr` | GameSeerr | `gameseerr` | Shortcut/Recents | `vapp_gameseerr` | — | — |
| `shop_studio` | Shop Studio | `shop` | Shortcut/Recents | `vapp_shop_studio` | — | — |
| `omnidesk` | OmniDesk | `omnidesk` | Shortcut/Recents | `vapp_omnidesk` | — | — |
| `pwa_host` | Web Apps | `webapps` | Shortcut/Recents | `vapp_pwa_host` | — | — |
| `nexscore` | NexScore | `nexscore` | Plugin | `vapp_nexscore` | — | — |
| `switchcraft` | SwitchCraft | `switchcraft` | Plugin | `vapp_switchcraft` | — | — |
| `morphe` | Morphe | `morphe` | Plugin | `vapp_morphe` | — | — |

---

## Subdomain PWA Configuration

The single gateway (`server/gateway.py`) and single Vite build serve **dynamic per-subdomain** `/manifest.webmanifest`, `/subapp-icon/<id>.svg`, `/sw.js`, and `<head>` metadata (`window.__FASERF_SUBAPP__`, `<title>`, `theme-color`).

### Environment Variables

| Variable | Example | Purpose |
| :--- | :--- | :--- |
| `SUBAPP_BASE_DOMAIN` | `example.com` | Resolves `<slug>.example.com` automatically for all 28 Sub-Apps |
| `SUBAPP_DOMAINS_JSON` | `{"hermes":"ai.example.com"}` | Per-Sub-App hostname overrides |
| `SUBAPP_SSO_COOKIE_DOMAIN` | `.example.com` | Opt-in parent-domain SSO cookie (`Domain=.example.com; SameSite=Lax; HttpOnly`) |
| `SUBAPP_LAUNCHER_ORIGIN` | `https://hub.example.com` | Back-link shown in the Sub-App Switcher menu |

### `server-config.yaml` Equivalent

```yaml
subapps:
  base_domain: "example.com"
  sso_cookie_domain: ".example.com"
  launcher_origin: "https://hub.example.com"
  domains:
    hermes: "ai.example.com"
    messaging_hub: "chat.example.com"
```

---

## Reverse Proxy & Wildcard DNS Recipes

All Sub-App subdomains forward to the **same** gateway upstream (`http://127.0.0.1:8198`) and **must** preserve `X-Forwarded-Host` and `X-Forwarded-Proto`.

### Cloudflare DNS + Tunnel

1. Create a wildcard CNAME/A record: `*.example.com` -> your tunnel/server.
2. In Cloudflare Zero Trust Tunnel, route `*.example.com` -> `http://hub-gateway:8198` (with `httpHostHeader` left unset so the original host is preserved).

### Caddy

```caddyfile
*.example.com, example.com {
    reverse_proxy 127.0.0.1:8198 {
        header_up X-Forwarded-Host {host}
        header_up X-Forwarded-Proto {scheme}
    }
}
```

### Traefik (Docker Labels)

```yaml
labels:
  - "traefik.enable=true"
  - "traefik.http.routers.hub-subapps.rule=Host(`example.com`) || HostRegexp(`{sub:[a-z0-9-]+}.example.com`)"
  - "traefik.http.routers.hub-subapps.entrypoints=websecure"
  - "traefik.http.routers.hub-subapps.tls.certresolver=letsencrypt"
  - "traefik.http.services.hub-subapps.loadbalancer.server.port=8198"
```

### Nginx

```nginx
server {
    listen 443 ssl http2;
    server_name example.com *.example.com;

    location / {
        proxy_pass http://127.0.0.1:8198;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection "upgrade";
    }
}
```

### Security & Home Assistant Ingress Notes

- **Cross-subdomain SSO:** `SUBAPP_SSO_COOKIE_DOMAIN` only rewrites `hub_session` cookies; leave it unset if subdomains run untrusted origins. Always terminate TLS (`HTTPS`) when enabling parent-domain cookies.
- **Home Assistant Ingress:** Paths matching `/api/hassio_ingress/<token>/...` always stay in `launcher-hub` mode so HA Ingress navigation is never hijacked.
- **Standalone Chrome:** Sub-App subdomains render `SubAppShellChrome` with `display_override: ["window-controls-overlay", "standalone"]`, scoped Web Push tags (`vapp:<id>:<tag>`), and an optional App Switcher popover to jump to sibling Sub-Apps or the main Launcher Hub.

---

## Android 18 Beta 1 & Android TV Behavior

- **Deduplicated Recents (`VirtualAppHostActivity`, `maxRecents="25"`):** Launches use `FLAG_ACTIVITY_NEW_DOCUMENT | FLAG_ACTIVITY_NEW_TASK` (without `FLAG_ACTIVITY_MULTIPLE_TASK`). Re-launching an active Sub-App focuses its existing Recents card and updates its UI via `onNewIntent()`.
- **System App Drawer Aliases:** All **13 Core Virtual Apps** expose `<activity-alias>` entries targeting `.VirtualAppHostActivity` (toggleable in Sub-App Info). The **12 Hermes Domain Apps** use Recents cards + pinned/dynamic shortcuts.
- **TV Standalone Toggle:** On Android TV, `tvStandaloneVirtualAppsEnabled` (default `true`) switches between standalone Recents tasks and fast in-launcher overlays; system aliases and notifications always open standalone tasks.
- **Per-App Notifications & Badges:** `VirtualAppNotificationRegistry` registers `group_vapp_core` and `group_vapp_hermes` with dedicated `vapp_<id>` channels, `LocusIdCompat("locus:vapp_<id>")`, Android 16–18 Promoted Live Updates (`ProgressStyle`), Bubbles, and live unread badge counts.
- **Android 18 Platform Polish:** Explicit URI grants on share intents (`attachExplicitUriGrant`), Clip-Reveal / Desktop Windowing freeform launch options, process-death `savedInstanceState` restore, LTPO 120 Hz spring bursts, and the built-in **Sub-App Info Sheet** (OS Notification Channel link, alias toggle, pin shortcut, clear state).
