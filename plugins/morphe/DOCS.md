# Morphe

Android video patcher and client handoff bridge supporting the Video Hub fallback chain. Optional in-process patching runs inside the single SmartHome Launcher Hub container when opted in.

- **Kind:** `interface`
- **Availability:** `opt_in` (disabled by default; enabled in `faserf_default`)
- **Platforms:** `android_tv` (`native`), `android_phone` (`native`), `web` (`remote_relay`)
- **Facets:** `connector_interface`, `media_provider`

## Prerequisites & Companion Requirements

None required for client handoff. Optional server-side patching uses the embedded Java runtime (`default-jre-headless`) and `faserf-morphe-core` inside the single hub container.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `false` | Enables or disables the Morphe plugin. |
| `prefer_in_chain` | `bool` | `true` | Prioritizes Morphe in the Video Hub fallback chain. |
| `storage_mode` | `list(local\|r2\|private_github)` | `local` | Artifact storage backend (`local`, `r2`, or `private_github`). |
| `release_repo` | `str` | `""` | Optional GitHub `owner/repo` used when `storage_mode` is `private_github`. |
| `enable_auto_deploy` | `bool` | `false` | Automatically publishes newly built artifacts to the configured feed. |

## Secrets

| Key | Description |
|---|---|
| `feed_token` | Bearer token protecting the private Morphe release feed and upload endpoints. |

## Presets

| Preset | Enabled by Default |
|---|---|
| `minimal_standalone` | `false` |
| `default` | `false` |
| `faserf_default` | `true` |
