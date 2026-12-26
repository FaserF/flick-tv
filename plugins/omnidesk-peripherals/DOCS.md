# OmniDesk & Peripherals

Windows desktop workspace automation, XInput controller mapping, display profile switcher, and peripheral controls.

- **Kind:** `system_feature`
- **Availability:** `opt_in` (disabled by default; enabled in `faserf_default`)
- **Platforms:** `windows` (`native`), `web` (`remote_relay`)
- **Facets:** `virtual_app`, `connector_interface`

## Prerequisites & Companion Requirements

- `local_windows_sidecar` — required for native hardware, XInput, and display-profile actions. The `web` surface operates via `remote_relay`.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `false` | Enables or disables the OmniDesk plugin. |
| `enable_xinput` | `bool` | `true` | Enables XInput controller mapping on Windows. |

## Secrets

None.

## Presets

| Preset | Enabled by Default |
|---|---|
| `minimal_standalone` | `false` |
| `default` | `false` |
| `faserf_default` | `true` |
