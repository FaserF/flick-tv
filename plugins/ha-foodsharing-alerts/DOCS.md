# Foodsharing Alerts Plugin Documentation

Translates Home Assistant Foodsharing baskets, pickup slots, and bell notifications into actionable alerts.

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
| `enabled` | `bool` | `false` | Translate Foodsharing baskets, pickups, and bells from Home Assistant. |
| `include_baskets` | `bool` | `true` | Emit notifications for newly available food baskets. |
| `include_pickups` | `bool` | `true` | Emit notifications for upcoming or open store pickup slots. |
| `include_bells` | `bool` | `true` | Emit notifications for Foodsharing bell and message alerts. |
| `priority_pickups` | `bool` | `true` | Elevate store pickup notifications to priority 4. |

## Secrets

None.
