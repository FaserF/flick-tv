# Wellbeing & Eye Care Reminders Plugin Documentation

Delivers screen-time, break, hydration, eye-care, and bedtime reminders through the unified notification mesh.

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
| `enabled` | `bool` | `true` | Publish launcher wellbeing and eye-care cues to the notification hub. |
| `include_screen_time` | `bool` | `true` | Surface daily screen-time threshold reminders. |
| `include_break_reminders` | `bool` | `true` | Surface eye-care, posture, and hydration break prompts. |
| `include_bedtime_cues` | `bool` | `true` | Surface evening wind-down and warm-spectrum cues. |
| `quiet_snooze_minutes` | `int` | `15` | Default snooze duration when deferring a wellbeing reminder. |

## Secrets

None.
