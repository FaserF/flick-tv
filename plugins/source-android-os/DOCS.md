# Android OS Notifications Plugin Documentation

Normalizes Android StatusBarNotification events into NotificationEnvelope v2 with reply and cross-device dismiss sync.

- **Kind:** `notification_source`
- **Availability:** `default_on` (`default_enabled: true`)
- **Platforms:** `android_phone`, `android_tv`
- **Facets:** `notification_source`

## Hooks (`plugin.js`)

- `onNotificationSourcePoll(ctx)`: Translates incoming source payloads into normalized `NotificationEnvelope` v2 items.
- `onNotificationSourceAct(action, ctx)`: Dispatches source-specific notification actions safely.
- `onNotificationSourceDismiss(item, ctx)`: Translates dismissal events back to the originating source.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `true` | Poll and normalize Android system notifications into the unified mesh. |
| `include_silent` | `bool` | `false` | Forward low-importance silent notifications alongside active alerts. |
| `forward_reply_actions` | `bool` | `true` | Expose inline reply actions from Android messaging notifications. |
| `group_by_package` | `bool` | `true` | Use the source package name as the default notification group key. |
| `sync_dismiss` | `bool` | `true` | Broadcast manual dismissals back to Android StatusBarNotification. |

## Secrets

None.
