# Home Assistant Notifications Plugin Documentation

Translates Home Assistant persistent notifications, repair issues, and critical alarms into unified mesh items.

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
| `enabled` | `bool` | `true` | Normalize Home Assistant persistent notifications and repair issues. |
| `include_persistent` | `bool` | `true` | Forward Home Assistant persistent_notification items. |
| `include_repairs` | `bool` | `true` | Forward active Home Assistant repair dashboard warnings. |
| `promote_critical` | `bool` | `true` | Elevate smoke, leak, security, and error events to priority 5. |
| `sync_dismiss` | `bool` | `true` | Call persistent_notification.dismiss when an item is dismissed. |

## Secrets

None.
