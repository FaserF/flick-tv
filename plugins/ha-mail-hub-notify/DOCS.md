# Mail Hub Notifications Plugin Documentation

Smart email-to-notification translator for HA Mail Hub with thread coalescing, newsletter classification, and keepalive alerts.

- **Kind:** `notification_source`
- **Availability:** `opt_in` (`default_enabled: false`)
- **Platforms:** `android_phone`, `android_tv`, `windows`, `web`
- **Facets:** `notification_source`

## Hooks (`plugin.js`)

- `onNotificationSourcePoll(ctx)`: Translates incoming source payloads into normalized `NotificationEnvelope` v2 items.
- `onNotificationSourceAct(action, ctx)`: Dispatches source-specific notification actions safely.
- `onNotificationSourceDismiss(item, ctx)`: Translates dismissal events back to the originating source.

## Configuration Options

| Key | Type | Default | Description |
|---|---|---|---|
| `enabled` | `bool` | `false` | Translate HA Mail Hub emails and keepalive sensors into notifications. |
| `coalesce_threads` | `bool` | `true` | Group multiple replies with the same normalized subject into one card. |
| `classify_newsletters` | `bool` | `true` | Detect newsletters from headers and unsubscribe heuristics. |
| `mute_newsletters` | `bool` | `false` | Suppress detected newsletter emails from active notifications. |
| `promote_keepalive_alerts` | `bool` | `true` | Elevate overdue or failing mail keepalive alerts to priority 5. |

## Secrets

None.
