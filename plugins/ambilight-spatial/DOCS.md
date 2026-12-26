# Ambilight Spatial Plugin Documentation

Enabled by default (`default_enabled: true`); screen-to-LED spatial color extraction synced to Home Assistant light segments with daily rate budgeting.

- **Kind:** `system_feature`
- **Platforms:** `android_tv`, `windows`
- **Facets:** `connector_interface`

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `True` | Enable Ambilight |
| `fps_limit` | `int(1,60)` | `15` | Capture FPS Limit |

## Secrets

None.
