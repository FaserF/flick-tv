# SmartHome Launcher Plugins & Unified Store

SmartHome Launcher (`GPL-3.0-only`) is built on a **Mini-OS Kernel + Modular Plugin** architecture
(`schema_version: "2.0"`) spanning **Android TV**, **Android Phones & Tablets**, **Windows Desktop**,
and **Web PWA / Hub Server**.

All **36 official built-in plugins** ship with `builtin: true` and `default_enabled: true`. Only
`app-store` is core-protected (`core_protected: true`, `removable: false`); the other **35** plugins
are modular (`removable: true`) and can be soft-uninstalled and restored anytime from the Store.

---

## Repository Layout (`plugins/`)

```text
plugins/
├── repository.json                # Schema v2.0 index (36 built-in plugins, channels, extensions)
├── audio-extensions/
│   └── index.json                 # First-party audio source & bridge catalog
├── examples/                      # 4 runnable schema v2.0 reference plugins (plugin.js + manifest)
│   ├── hello-virtual-app/
│   ├── custom-audio-provider/
│   ├── custom-media-connector/
│   └── custom-rest-interface/
└── <slug>/
    ├── config.yaml                # v2.0 metadata, kind, platforms, facets, options, schema, secrets
    ├── DOCS.md                    # User configuration guide
    ├── README.md                  # Short overview
    ├── icon.svg                   # Vector icon
    └── translations/
        ├── en.yaml                # English labels & descriptions
        └── de.yaml                # German labels & descriptions (100% key parity)
```

---

## Official Plugin Groups (36 Built-In)

| Group | Count | Highlights |
| :--- | :---: | :--- |
| **Virtual App / Hybrid** | 18 | `media-hub`, `jellyfin`, `seerr`, `homeassistant`, `antigravity`, `streaming-hub`, `messaging-hub`, `app-store` (**core-protected**), `google-home`, `video-hub`, `shorts-hub`, `hermes-ai`, `routines`, `tv-remote`, `private-dns`, `virtual-android`, `integrations-hub`, `updates-hub` |
| **External Interface / Connector** | 10 | `mqtt-bridge`, `tailscale`, `paperless`, `shielddns`, `aegisbot`, `dbf-transit`, `finance-hub`, `openwrt`, `morphe`, `omniroute` |
| **OS System Feature** | 8 | `pwa-apps` (Generic PWA App Host — all 4 platforms), `ambilight-spatial`, `eye-care-wellbeing`, `soundscapes`, `cast-handoff`, `notification-blocker`, `kids-profiles`, `omnidesk-peripherals` |

See the complete table in [Built-In Plugins Catalog](reference/plugins-catalog.md).

---

## 4-Platform Support Matrix

| Surface | ID | Notes |
| :--- | :--- | :--- |
| **Android TV / Google TV** | `android_tv` | 10-ft D-Pad leanback experience (`ambilight-spatial`, `kids-profiles`, `pwa-apps`, media & home hubs) |
| **Android Phone / Tablet** | `android_phone` | Material 3 Expressive (`notification-blocker`, `tv-remote`, `kids-profiles`, `pwa-apps`) |
| **Windows Desktop** | `windows` | Compose Desktop + `libmpv-2.dll` (`omnidesk-peripherals`, `ambilight-spatial`, `pwa-apps`) |
| **Web PWA / Hub Server** | `web` | React 19 PWA & HA Ingress (`pwa-apps`, media, smart home, AI, and connector plugins) |

---

## Embedded Sandboxes & Fleet Sync

- **Android & Windows Desktop:** Pure-JVM **Mozilla Rhino `1.7.15`** in interpreted mode (`optimizationLevel = -1`)
  with strict `ClassShutter`, `250,000` instruction cap, `5 s` timeout, and domain-allowlisted `http.fetch`.
- **Server Host:** Isolated **Node.js 24 LTS** `node:vm` runner (`server/plugins/music/runtime/sandbox_host.mjs`).
- **Bidirectional Fleet Sync:** `PluginFleetSyncEngine` synchronizes versions (highest SemVer wins), options,
  domain approvals, soft-uninstall LWW tombstones, and **AES-256-GCM** / **HKDF-SHA256** E2EE secrets via
  `GET/POST /api/v1/launcher/plugins/sync`.

---

## Validation & Scaffolding

```bash
python3 scripts/validate-plugins.py --self-test
python3 scripts/validate-plugins.py
python3 scripts/scaffold-plugin.py --self-test
```

## Developer & Architecture Documentation

- [Plugin Architecture](plugin-architecture.md) — Mini-OS kernel, 36 plugins, tombstones & E2EE secrets
- [Plugin Developer Guide](plugin-developer-guide.md) — Scaffolding, sandbox rules, testing & publishing
- [Plugin SPI v2.0 Reference](plugin-spi-reference.md) — Schema fields, `PluginKind`, `PluginPlatform` & 6 facets
- [Built-In Plugins Catalog](reference/plugins-catalog.md) — Full listing of all 36 built-in plugins & 4 examples
- [Integrations & Interfaces](integrations-and-interfaces.md) — Connector APIs & transport security
- [Web PWA & Unified Server Hub](web-and-server-hub.md) — Server-side Node.js 24 sandbox & sync endpoints
