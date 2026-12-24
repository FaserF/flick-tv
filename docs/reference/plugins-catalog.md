# Built-In Plugins Catalog

Synchronized with `plugins/repository.json` and `plugins/*/config.yaml` (all 9 built-in plugins bound uniformly via `PluginRuntimeBinder`).

| Plugin | Slug | Version | Engine | Built-in | Removable |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Media Hub** | `media-hub` | `1.0.0` | `native:media-hub` | Yes | No |
| **Jellyfin & Emby** | `jellyfin` | `1.0.0` | `native:cinema` | Yes | No |
| **Seerr** | `seerr` | `1.0.0` | `native:seerr` | Yes | No |
| **Home Assistant** | `homeassistant` | `1.0.0` | `native:homeassistant` | Yes | No |
| **Antigravity Agents** | `antigravity` | `1.0.0` | `native:antigravity` | Yes | No |
| **Streaming Hub** | `streaming-hub` | `1.0.0` | `native:streaming-hub` | Yes | No |
| **Messaging Hub** | `messaging-hub` | `1.0.0` | `native:messaging-hub` | Yes | No |
| **Native App Store** | `app-store` | `1.0.0` | `native:app-store` | Yes | No |
| **Google Home & Gemini** | `google-home` | `1.0.0` | `native:google-home` | Yes | No |

All 9 built-in plugins participate in `PluginFleetSyncEngine` account sync (`/api/v1/launcher/plugins/sync`) alongside third-party GitHub plugins, AI-generated Rhino JS bundles, and Media Hub / Hermes Hub audio extensions.
