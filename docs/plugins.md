# SmartHome Launcher Plugins & Unified Store

[![Open Store in SmartHome Launcher](https://img.shields.io/badge/Open%20Store-Smart%20Home%20Launcher-0284c7?style=for-the-badge)](https://faserf.github.io/smarthome-launcher/my/?redirect=store)

> **Live Marketplace:** Browse all **58 plugins**, audio extensions, SDK examples, changelogs, and configuration schemas at **[faserf.github.io/smarthome-launcher/store/](https://faserf.github.io/smarthome-launcher/store/)**.
> **Universal App Links (`/my/`):** Share deep links that open in Android, Windows Desktop, or your self-hosted Web PWA via **[faserf.github.io/smarthome-launcher/my/](https://faserf.github.io/smarthome-launcher/my/)**.

SmartHome Launcher (`GPL-3.0-only`) is built on a **Mini-OS Kernel + Modular Plugin** architecture
(`schema_version: "2.0"`) spanning **Android TV**, **Android Phones & Tablets**, **Windows Desktop**,
and **Web PWA / Hub Server**.

All **58 official modular plugins** (`38` primary + `10` `notification_source` + `6` `update_source` + `4` `autonomous_assistant`) ship with `builtin: true`. Only `app-store` is core-protected
(`core_protected: true`, `removable: false`, `default_enabled: true`); **47** plugins are default-on
(`default_enabled: true`, `removable: true`); and **10** plugins are opt-in (`availability: "opt_in"`,
`default_enabled: false`, `removable: true`): `antigravity`, `ha-foodsharing-alerts`, `ha-kadermanager-events`,
`ha-mail-hub-notify`, `ha-mydealz-deals`, `morphe`, `nexscore`, `omnidesk-peripherals`, `switchcraft`, and `update-source-morphe`.

---

## Repository Layout (`plugins/`)

```text
plugins/
├── repository.json                # Schema v2.0 index (58 official plugins, channels, extensions)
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

## Official Plugin Groups (58 Official Plugins)

| Kind | Count | Included Plugins |
| :--- | :---: | :--- |
| **`hybrid`** | 10 | `media-hub`, `jellyfin`, `homeassistant`, `antigravity`, `streaming-hub`, `messaging-hub`, `google-home`, `video-hub`, `hermes-ai`, `private-dns` |
| **`virtual_app`** | 10 | `seerr`, `app-store` (**core OS**), `shorts-hub`, `routines`, `tv-remote`, `virtual-android`, `integrations-hub`, `updates-hub`, `switchcraft` (**opt-in**), `nexscore` (**opt-in**) |
| **`interface`** | 10 | `mqtt-bridge`, `tailscale`, `paperless`, `shielddns`, `aegisbot`, `dbf-transit`, `finance-hub`, `openwrt`, `morphe` (**opt-in**), `omniroute` |
| **`system_feature`** | 8 | `pwa-apps` (Generic PWA App Host), `ambilight-spatial`, `eye-care-wellbeing`, `soundscapes`, `cast-handoff`, `notification-blocker`, `kids-profiles`, `omnidesk-peripherals` (**opt-in**) |

### Lifecycle Split

- **Core OS (`1`):** `app-store` (`core_protected: true`, `removable: false`)
- **Default-On (`47`):** `default_enabled: true`, `removable: true`
- **Opt-In (`10`):** `antigravity`, `ha-foodsharing-alerts`, `ha-kadermanager-events`, `ha-mail-hub-notify`, `ha-mydealz-deals`, `morphe`, `nexscore`, `omnidesk-peripherals`, `switchcraft`, `update-source-morphe` (`availability: "opt_in"`, `default_enabled: false`)

See the complete table in [Built-In Plugins Catalog](reference/plugins-catalog.md).

---

## 4-Platform Support Matrix

| Surface | ID | Notes |
| :--- | :--- | :--- |
| **Android TV / Google TV** | `android_tv` | 10-ft D-Pad leanback experience (`ambilight-spatial`, `kids-profiles`, `morphe` opt-in, `nexscore` opt-in, `pwa-apps`, media & home hubs) |
| **Android Phone / Tablet** | `android_phone` | Material 3 Expressive (`notification-blocker`, `tv-remote`, `kids-profiles`, `morphe` opt-in, `nexscore` opt-in, `pwa-apps`) |
| **Windows Desktop** | `windows` | Compose Desktop + `libmpv-2.dll` (`omnidesk-peripherals` opt-in, `switchcraft` opt-in, `nexscore` opt-in, `ambilight-spatial`, `pwa-apps`) |
| **Web PWA / Hub Server** | `web` | React 19 PWA & HA Ingress (`pwa-apps`, `nexscore` opt-in, remote-relay UIs for `switchcraft`/`morphe`/`omnidesk-peripherals`, media, smart home & AI) |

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

- [Plugin Architecture](plugin-architecture.md) — Mini-OS kernel, 38 plugins, tombstones & E2EE secrets
- [Plugin Developer Guide](plugin-developer-guide.md) — Scaffolding, sandbox rules, testing & publishing
- [Plugin SPI v2.0 Reference](plugin-spi-reference.md) — Schema fields, `availability`, `preset_defaults`, `platform_capabilities`, `companion_requirements` & 6 facets
- [Built-In Plugins Catalog](reference/plugins-catalog.md) — Full listing of all 38 official plugins & 4 examples
- [Integrations & Interfaces](integrations-and-interfaces.md) — Connector APIs & transport security
- [Web PWA & Unified Server Hub](web-and-server-hub.md) — Server-side Node.js 24 sandbox & sync endpoints
