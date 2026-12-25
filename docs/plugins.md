# SmartHome Launcher Plugins & Unified Store

SmartHome Launcher (`GPL-3.0-only`) includes a Home Assistant-style plugin system (`schema_version: "1.0"`)
shared across Android TV, Android smartphones/tablets, Windows Desktop, React Web SPA, and Media Hub / Hermes Hub
via the `de.faserf:plugin-core:10.0.0` (Android) / `10.1.0` (Desktop) runtime.

---

## Repository Layout (`plugins/<slug>/`)

```text
plugins/
├── repository.json                # Monorepo index (channels, 9 built-in plugins, extensions path)
├── audio-extensions/
│   └── index.json                 # First-party audio source & bridge catalog
└── <slug>/
    ├── config.yaml                # Metadata, capabilities, permissions, options, schema, secrets
    ├── DOCS.md                    # User configuration guide
    ├── README.md                  # Short overview
    ├── icon.svg                   # Vector icon
    └── translations/
        ├── en.yaml                # English labels & descriptions
        └── de.yaml                # Formal German ("Sie") labels & descriptions (100% key parity)
```

---

## Official Built-In Plugins (All 9 Bound via `PluginRuntimeBinder`)

All 9 official plugins ship with `builtin: true` and `removable: false`. Users can configure,
enable/disable, export/import JSON configs, reset to defaults, or apply AI customization overrides.

| Slug | Engine | Purpose |
|---|---|---|
| `media-hub` | `native:media-hub` | Native multi-provider Music Hub (Spotify, YT Music, SoundCloud, Radio, lyrics, SponsorBlock) |
| `jellyfin` | `native:cinema` | Multi-server Jellyfin & Emby Cinema vault, V3 `libmpv`/Media3 playback, Live TV EPG, offline sync |
| `seerr` | `native:seerr` | Movie/TV discovery and 1-click or advanced 4K / per-season requests |
| `homeassistant` | `native:homeassistant` | Smart home dashboard, MQTT discovery, and companion remote port |
| `antigravity` | `native:antigravity` | Agent control center, native chat, smart quota failover, Android 17 AVF node control |
| `streaming-hub` | `native:streaming-hub` | Unified Disney+, Prime Video, Netflix hub with regional watch providers & Watch-Next |
| `messaging-hub` | `native:messaging-hub` | Unified WhatsApp & Telegram inbox, contacts enrichment, encrypted 50-message ring buffer |
| `app-store` | `native:app-store` | Unified Store Hub (F-Droid, GitHub Releases, WinGet, multi-APK installer, `fullFleet` `gplayapi`) |
| `google-home` | `native:google-home` | `Merged / Google Home / Home Assistant` smart home hub, Matter commissioning & Gemini for Home |

---

## Embedded Rhino JVM JS Sandbox (`plugin-core:10.0.0` / `10.1.0`) & Node 24 Server Host

Third-party GitHub and AI-generated plugins execute real JavaScript on **every** platform:

- **Android & Windows Desktop:** Pure-JVM **Mozilla Rhino `1.7.15`** in interpreted mode (`optimizationLevel = -1`, DEX-safe) with strict `ClassShutter` blocking all Java/Kotlin/Android classes, instruction-count quota (`250,000`), `5 s` wall-clock timeout, domain-allowlisted `http.fetch`, and per-slug scoped `storage`.
- **Server Audio Extensions (`hermes_music`):** Isolated **Node.js 24 LTS** `node:vm` runner (`server/plugins/music/runtime/sandbox_host.mjs`) bundled inside the container runtime image.
- Installed third-party and AI bundles persist locally on disk under `thirdPartyStorageDir/<slug>/` and reload on startup.

---

## Bidirectional Launcher ↔ Media Hub Sync via Launcher Login

`PluginFleetSyncEngine` keeps all installed/uninstalled plugins, options, audio extensions, and versions synchronized across Android TV, Android Phone, Windows Desktop, React Web SPA, and Media Hub / Hermes Hub using the authenticated Launcher Login (`GET/POST /api/v1/launcher/plugins/sync`):

- **Highest SemVer always wins:** Newer versions roll out automatically whenever no new `allowed_domains` are requested.
- **Synced permission approval:** Domain escalations prompt once; once approved, `approvedDomains` syncs across all devices.
- **Tombstone uninstalls:** Uninstalling on any device or Media Hub writes an LWW tombstone that uninstalls everywhere.
- **E2EE secrets:** Plugin secrets are encrypted client-side with **AES-256-GCM** using an `HKDF-SHA256` key derived from the Launcher Login token (`PluginSecretCrypto`).

---

## Validation

```bash
python3 scripts/validate-plugins.py --self-test
python3 scripts/validate-plugins.py
```

## Related Documentation

- [Built-In Plugins Catalog](reference/plugins-catalog.md) — Auto-generated listing of all 9 built-in plugins
- [Integrations & Interfaces](integrations-and-interfaces.md) — All 9 ecosystem connectors & E2EE sync security
- [Web PWA & Unified Server Hub](web-and-server-hub.md) — Server-side Node.js 24 sandbox & sync endpoints
