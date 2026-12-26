# Plugin SPI Reference (`schema_version: "2.0"`)

Complete contract for `plugins/repository.json`, `<slug>/config.yaml`, `PluginKind`, `PluginPlatform`,
all **6 Provider Facets**, and their sandboxed JavaScript hooks.

---

## 1. Schema Versions

| Version | Status | Lifecycle Defaults |
| :--- | :--- | :--- |
| `"1.0"` | Legacy (supported by validator) | Built-in plugins required `removable: false`. |
| `"2.0"` | Current standard | Adds `kind`, `platforms`, `facets`, `default_enabled`, `availability`, `preset_defaults`, `platform_capabilities`, `companion_requirements`, `core_protected`, `category`, `virtual_app_id`. Only `app-store` sets `core_protected: true, removable: false`. |

---

## 2. Manifest Fields (`config.yaml` & `repository.json`)

| Field | Type | Required (v2.0) | Description |
| :--- | :--- | :---: | :--- |
| `slug` | `string` | Yes | Lowercase kebab-case identifier matching directory name (`^[a-z0-9][a-z0-9-]{1,62}[a-z0-9]$`). |
| `name` | `string` | Yes | Display name shown in App Store and Settings. |
| `version` | `string` | Yes | Semantic version (`MAJOR.MINOR.PATCH`); highest SemVer wins in Fleet Sync. |
| `schema_version` | `"1.0" \| "2.0"` | Yes | Manifest contract version (`"2.0"` for all new plugins). |
| `kind` | `PluginKind` | Yes | Primary plugin classification (see section 3). |
| `platforms` | `PluginPlatform[]` | Yes | Non-empty unique subset of supported client surfaces (see section 4). |
| `facets` | `Facet[]` | Yes | Zero or more provider facets implemented by this plugin (see section 5). |
| `builtin` | `bool` | Yes | `true` for the 58 official plugins (`1` core OS + `47` default-on + `10` opt-in); `false` for community/example plugins. |
| `availability` | `"default_on" \| "opt_in"` | Optional (default `"default_on"`) | Controls preset rollout. `default_on` requires `default_enabled: true`; `opt_in` requires `preset_defaults` covering all 3 presets. |
| `default_enabled` | `bool` | Yes | Initial enabled state (`true` for core OS + 33 default-on; `false` for the 4 opt-in plugins: `morphe`, `omnidesk-peripherals`, `switchcraft`, `nexscore`). |
| `preset_defaults` | `map<preset, bool>` | Required if `availability: "opt_in"` | Per-preset enablement covering `minimal_standalone`, `default`, and `faserf_default` with boolean values. |
| `platform_capabilities` | `map<platform, cap>` | Optional | Per-platform execution mode (`native`, `remote_relay`, or `unsupported`) keyed by `PluginPlatform`. |
| `companion_requirements` | `string[]` | Optional | Non-empty host/agent IDs required for full functionality (e.g. `local_windows_agent`, `local_windows_sidecar`). |
| `core_protected` | `bool` | Yes | Prevents uninstallation. `true` **only** for `app-store`. |
| `removable` | `bool` | Yes | Must be `false` when `core_protected: true`; `true` for the other 37 official & community plugins. |
| `category` | `string` | Recommended | Store grouping (e.g. `media`, `smart_home`, `ai`, `connectivity`, `wellbeing`). |
| `virtual_app_id` | `string` | Optional | Maps the plugin to a launcher Virtual App ID (empty string if none). |
| `engine` | `string` | Yes | `native:<id>` for built-in plugins or `js:<slug>` for sandboxed JS plugins. |
| `requires_plugins` | `string[]` | Optional | Dependency slugs that must exist in the repository index. |
| `permissions` | `string[]` | Yes | Declared host permissions (e.g. `network`, `secret_storage`, `notifications`). |
| `allowed_domains` | `string[]` | Yes | Strict outbound domain allowlist enforced by the JS sandbox. |
| `options` / `schema` | `map` | Yes | Keys must match 1:1. Types: `bool`, `str`, `url`, `int(min,max)`, `list(a\|b)`. |
| `secrets` | `string[]` | Yes | Secret keys encrypted client-side with AES-256-GCM / HKDF-SHA256. |

> [!IMPORTANT]
> Write block YAML (not inline flow maps/lists) in `config.yaml` and `translations/*.yaml` so the
> zero-dependency validator (`scripts/validate-plugins.py`) parses every file deterministically.

---

## 3. `PluginKind` Enum

| Value | Purpose | Typical Facets |
| :--- | :--- | :--- |
| `virtual_app` | Standalone Virtual App screen or launcher hub | `virtual_app`, `home_shelves` |
| `audio_provider` | Music, radio, podcast, or soundscape audio source | `audio_provider`, `search_provider` |
| `media_provider` | Video, movie, series, or Live TV catalog provider | `media_provider`, `search_provider` |
| `interface` | External service or home-network connector | `connector_interface` |
| `system_feature` | OS-level feature (PWA host, Ambilight, Eye Care, Kids Profiles) | Any or `[]` |
| `hybrid` | Combines a Virtual App UI with provider or connector facets | `virtual_app` + others |

---

## 4. `PluginPlatform` Enum

| Value | Target Surface |
| :--- | :--- |
| `android_tv` | Android TV / Google TV (10-ft D-Pad leanback UI) |
| `android_phone` | Android smartphones & tablets (Material 3 Expressive) |
| `windows` | Windows 10/11 Desktop (Compose Desktop + `libmpv-2.dll`) |
| `web` | React 19 Web PWA, Telegram Mini App & Home Assistant Ingress |

---

## 5. The 6 Provider Facets & JS Hooks

| Facet | JS Hook Function(s) | Input Parameters | Expected Return Shape |
| :--- | :--- | :--- | :--- |
| `virtual_app` | `onVirtualAppPage(ctx)` | `{ displayName?, region?, route? }` | `{ title: string, blocks: Block[] }` |
| `home_shelves` | `onHomeShelves()` | none | `Array<{ id, title, items: ShelfItem[] }>` |
| `audio_provider` | `onAudioSearch(query)`<br>`onAudioResolveStream(trackId)` | `query: string`<br>`trackId: string` | `Track[]`<br>`{ trackId, url, mimeType, quality? }` |
| `media_provider` | `onMediaBrowse(folderId)`<br>`onMediaResolveStream(itemId)` | `folderId: string`<br>`itemId: string` | `{ folderId, items: MediaItem[] }`<br>`{ itemId, url, mimeType }` |
| `connector_interface` | `onConnectorCards()`<br>`onAction(actionId, payload)` | none<br>`actionId: string, payload: object` | `Card[]` with `{ id, title, status, actions }`<br>`{ ok: bool, ... }` |
| `search_provider` | `onSearch(query)` | `query: string` | `Array<{ id, title, source?, type? }>` |

### Translation Key Parity (`translations/{en,de}.yaml`)

- Every key in `options` requires `configuration.<key>.name` (and recommended `.description`).
- Every entry in `secrets` requires `secrets.<key>.name` (and recommended `.description`).
- Leaf key sets of `en.yaml` and `de.yaml` must match **100%**.

---

## 6. Validation Commands

```bash
python3 scripts/validate-plugins.py --self-test
python3 scripts/validate-plugins.py
```

`validate-plugins.py` checks `repository.json`, all **58 official plugins** (`1` core OS, `47` default-on, `10` opt-in), all **4 reference examples**
under `plugins/examples/` (including required JS hook functions), SVG validity, YAML option/schema parity,
`availability`/`preset_defaults`/`platform_capabilities`/`companion_requirements` contracts,
`core_protected`/`removable` invariants, and EN/DE translation parity.
