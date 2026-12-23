# SmartHome Launcher Plugins & Store

SmartHome Launcher (`GPL-3.0-only`) includes a Home Assistant-style plugin system (`schema_version: "1.0"`)
shared across Android TV, Android smartphones/tablets, and Windows Desktop via the clean-room MIT
`de.faserf:plugin-core` runtime.

---

## Repository Layout (`plugins/<slug>/`)

```text
plugins/
├── repository.json                # Monorepo index (channels, official plugins, extensions path)
├── audio-extensions/
│   └── index.json                 # First-party audio source & bridge catalog
└── <slug>/
    ├── config.yaml                # Metadata, capabilities, permissions, options, schema, secrets
    ├── DOCS.md                    # User configuration guide
    ├── README.md                  # Short overview
    ├── icon.svg                   # Vector icon
    └── translations/
        ├── en.yaml                # English labels & descriptions
        └── de.yaml                # German labels & descriptions (100% key parity)
```

---

## Official Built-In Plugins

All 4 official plugins ship with `builtin: true` and `removable: false`. Users can configure,
enable/disable, export/import non-secret JSON configs, reset to defaults, or apply AI customization
overrides — uninstalling them is locked.

| Slug | Engine | Purpose | Vault Secrets |
|---|---|---|---|
| `media-hub` | `native:media-hub` | 100% native multi-provider Music Hub (Spotify, YouTube Music, SoundCloud, Radio, lyrics, SponsorBlock) | `api_token` |
| `jellyfin` | `native:cinema` | Multi-server Jellyfin & Emby Cinema vault, V3 `libmpv` playback, Live TV EPG, offline sync, Music library | `server_tokens` |
| `seerr` | `native:seerr` | Movie/TV discovery and 1-click or advanced 4K / per-season requests | `api_key` |
| `homeassistant` | `native:homeassistant` | Smart home dashboard, MQTT discovery, and companion remote port | `access_token`, `mqtt_password` |

Non-secret configuration persists under `plugins_config/<slug>.json`. Secrets are delegated to the
platform secret vault (Android `EncryptedSharedPreferences`, Windows DPAPI) and omitted from
default JSON exports.

---

## Audio Extensions (`plugins/audio-extensions/index.json`)

The **Audio Extensions** tab surfaces curated first-party audio sources and companion bridges
(Spotify, YouTube Music, SoundCloud, Internet Radio, Synced Lyrics, SponsorBlock) alongside
headless `MediaHubApi` `/api/v1/extensions*` discovery and custom extension repository URLs.

---

## Third-Party GitHub Plugin Repositories

Users can install HA-style third-party plugins by adding any `https://github.com/<owner>/<repo>` URL
in the **GitHub Plugins** tab:

- Repository metadata is read from `repository.json` and `<slug>/{config.yaml,ui.json,plugin.js,DOCS.md}`
  (or SHA-256 verified release archives with zip-slip protection).
- Updates compute a **permission escalation diff** before applying new domains or capabilities.
- Plugin scripts run in a **sandboxed runtime**: `http.fetch` is restricted to `allowed_domains`,
  storage is scoped per slug, timeouts/payload sizes are capped, and `eval`, `Function`, reflection,
  and process execution are rejected.

---

## AI Plugin Studio

The **AI Plugin Studio** tab connects to an OpenAI-compatible `/v1/chat/completions` endpoint
(Hermes/OmniRoute default or custom URL/API key) to:

1. **Customize** existing plugins into validated `PluginPersonalizationOverride` rules.
2. **Generate** new sandboxed plugins (`config.yaml`, `plugin.js`, `ui.json`, `DOCS.md`,
   `translations/en.yaml`) with live Compose UI DSL preview, 1-click local install, and `.zip` export.

---

## Validation

Run the zero-dependency validator locally and in CI:

```bash
python3 scripts/validate-plugins.py --self-test
python3 scripts/validate-plugins.py
```

It verifies `repository.json`, `audio-extensions/index.json`, required plugin files, SVG XML
validity, `builtin`/`removable` invariants, `options`/`schema` parity, and EN/DE translation parity.
