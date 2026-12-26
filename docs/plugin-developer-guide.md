# Plugin Developer Guide

Build, test, validate, and publish a `schema_version: "2.0"` SmartHome Launcher plugin that runs across
**Android TV**, **Android Phone**, **Windows Desktop**, and **Web / Hub Server**.

---

## 1. Scaffold a New Plugin

Use the zero-dependency generator [`scripts/scaffold-plugin.py`](../scripts/scaffold-plugin.py):

```bash
python3 scripts/scaffold-plugin.py \
  --slug weather-board \
  --name "Weather Board" \
  --kind virtual_app \
  --platforms android_tv,android_phone,windows,web \
  --facets virtual_app,home_shelves \
  --output ./my-plugins
```

Generated bundle layout:

```text
my-plugins/weather-board/
├── config.yaml            # Schema v2.0 manifest (kind, platforms, facets, options, schema, secrets)
├── plugin.js              # Sandboxed JavaScript SPI implementation
├── icon.svg               # Vector icon (valid SVG with <svg> root)
├── DOCS.md                # User configuration guide
├── README.md              # Short repository overview
└── translations/
    ├── en.yaml            # English configuration & secret labels
    └── de.yaml            # German labels (100% leaf-key parity required)
```

Omit `--slug` / `--name` to run interactively.

---

## 2. Implement Your Facet Hooks (`plugin.js`)

Implement only the hooks declared in `facets`. Example combining `virtual_app` and `home_shelves`:

```javascript
// SPDX-License-Identifier: GPL-3.0-only
function onVirtualAppPage(ctx) {
  var region = (ctx && ctx.region) ? String(ctx.region) : 'Default';
  return {
    title: 'Weather Board — ' + region,
    blocks: [
      { type: 'hero', heading: '21°C Clear', subtitle: 'Updated via schema v2.0 SPI' },
      { type: 'list', items: [{ id: 'today', title: 'High 23°C / Low 14°C', subtitle: 'Zero rain expected' }] }
    ]
  };
}

function onHomeShelves() {
  return [
    {
      id: 'weather-summary',
      title: 'Weather',
      items: [{ id: 'now', title: '21°C Clear', subtitle: 'Weather Board' }]
    }
  ];
}
```

Explore all 4 runnable reference plugins under `plugins/examples/`:

- `hello-virtual-app` — `onVirtualAppPage`, `onHomeShelves`
- `custom-audio-provider` — `onAudioSearch`, `onAudioResolveStream`
- `custom-media-connector` — `onMediaBrowse`, `onMediaResolveStream`, `onSearch`
- `custom-rest-interface` — `onConnectorCards`, `onAction`

---

## 3. Sandbox Rules (Rhino 1.7.15 & Node.js 24)

Third-party and example plugins run inside strict dual sandboxes:

| Runtime | Target Surfaces | Key Constraints |
| :--- | :--- | :--- |
| **Mozilla Rhino `1.7.15`** | Android TV, Android Phone, Windows Desktop | Interpreted mode (`optimizationLevel = -1`, DEX-safe), `ClassShutter` blocks all Java/Kotlin/Android classes, `250,000` instruction cap, `5 s` wall-clock timeout |
| **Node.js 24 `node:vm`** | Server Hub & Audio Extensions | Isolated VM context with no filesystem, shell, or unrestricted global network access |

**Compatibility tips:**

- Write **ES5-compatible JavaScript** (`var`, `function () {}`, `Array.prototype.map/filter`) for guaranteed parity
  between Rhino `1.7.15` and Node.js 24.
- Return plain JSON-serializable objects, arrays, strings, numbers, and booleans from every hook.
- Declare every outbound host in `allowed_domains` inside `config.yaml` (empty list = no network access).
- Keep options and secrets defined strictly through `options`, `schema`, and `secrets` so the UI and E2EE vault
  render and encrypt them automatically.

---

## 4. Validate Locally

Run the repository validator and hygiene checks:

```bash
python3 scripts/validate-plugins.py --self-test
python3 scripts/validate-plugins.py
python3 scripts/scaffold-plugin.py --self-test
python3 scripts/check-branding.py
python3 scripts/check-privacy.py
```

Checklist before publishing:

- `schema_version: "2.0"` matches both `repository.json` and `config.yaml`.
- Every key in `options` matches `schema` 1:1.
- Every key in `translations/en.yaml` exists in `translations/de.yaml` (100% parity).
- `icon.svg` parses as valid XML with an `<svg>` root element.
- No personal domains, RFC1918/Tailscale IPs, secrets, or forbidden upstream brand tokens appear anywhere.
- `core_protected: true` is reserved exclusively for `app-store`.
- If `availability: "opt_in"`, set `default_enabled: false` and declare `preset_defaults` for all 3 presets (`minimal_standalone`, `default`, `faserf_default`).
- Optional `platform_capabilities` maps each surface to `native`, `remote_relay`, or `unsupported`; optional `companion_requirements` lists required local sidecars/agents (e.g. `local_windows_agent`, `local_windows_sidecar`).

---

## 5. Publish a Third-Party Plugin Repository

Host one or more plugins in any public GitHub repository with a root `repository.json`:

```json
{
  "name": "My Community Plugins",
  "url": "https://github.com/example/smarthome-plugins",
  "maintainer": "example",
  "schema_version": "2.0",
  "channels": ["stable"],
  "audio_extensions_index": "audio-extensions/index.json",
  "plugins": [
    {
      "slug": "weather-board",
      "name": "Weather Board",
      "version": "0.1.0",
      "description": "Local forecast virtual app and home shelf.",
      "path": "weather-board",
      "engine": "js:weather-board",
      "kind": "virtual_app",
      "category": "community",
      "virtual_app_id": "weather_board",
      "platforms": ["android_tv", "android_phone", "windows", "web"],
      "platform_capabilities": {
        "android_tv": "native",
        "android_phone": "native",
        "windows": "native",
        "web": "native"
      },
      "companion_requirements": [],
      "facets": ["virtual_app", "home_shelves"],
      "builtin": false,
      "availability": "default_on",
      "default_enabled": true,
      "preset_defaults": {
        "minimal_standalone": true,
        "default": true,
        "faserf_default": true
      },
      "core_protected": false,
      "removable": true,
      "channel": "stable"
    }
  ]
}
```

Users add your repository URL inside **App Store → GitHub Plugins**. On install, SmartHome Launcher prompts once
for any requested `allowed_domains`, validates the bundle, persists it under `thirdPartyStorageDir/<slug>/`,
and syncs it across paired devices via `PluginFleetSyncEngine`.
