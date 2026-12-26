# System & Live Updates Plugin Documentation

Publishes OTA/plugin updates, connectivity diagnostics, and ongoing progress items as Live Updates.

- **Kind:** `notification_source`
- **Availability:** `default_on` (`default_enabled: true`)
- **Platforms:** `android_phone`, `android_tv`, `windows`, `web`
- **Facets:** `notification_source`

## Hooks (`plugin.js`)

- `onNotificationSourcePoll(ctx)`: Translates incoming source payloads into normalized `NotificationEnvelope` v2 items.
- `onNotificationSourceAct(action, ctx)`: Dispatches source-specific notification actions safely.
- `onNotificationSourceDismiss(item, ctx)`: Translates dismissal events back to the originating source.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Forward launcher updates, connectivity alerts, and progress cards. |
| `include_updates` | `bool` | `true` | Surface launcher, plugin, and extension update notifications. |
| `include_connectivity` | `bool` | `true` | Surface mesh, VPN, and companion link status changes. |
| `include_progress_cards` | `bool` | `true` | Surface ongoing download, build, and sync progress indicators. |
| `promote_live_updates` | `bool` | `true` | Elevate ongoing progress notifications to Android Live Updates. |

## Secrets

None.
